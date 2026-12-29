package myicsee.app.camera

import myicsee.app.camera.OnvifMediaCodec.DEVICE
import myicsee.app.camera.OnvifMediaCodec.Direction
import myicsee.app.camera.OnvifMediaCodec.GENERIC
import myicsee.app.camera.OnvifMediaCodec.MEDIA
import myicsee.app.camera.OnvifMediaCodec.Operation
import myicsee.app.camera.OnvifMediaCodec.PTZ
import myicsee.app.camera.OnvifMediaCodec.Profile
import myicsee.app.camera.OnvifMediaCodec.SOAP
import myicsee.app.camera.OnvifMediaCodec.Step
import myicsee.app.camera.OnvifMediaCodec.TT
import myicsee.app.camera.OnvifMediaCodec.VELOCITY
import myicsee.app.camera.OnvifMediaCodec.credential
import myicsee.app.camera.OnvifMediaCodec.esc
import myicsee.app.camera.OnvifMediaCodec.token
import myicsee.core.SnapshotPolicy
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.IOException
import java.io.StringReader
import java.net.InetAddress
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.ArrayDeque
import java.util.Base64
import javax.xml.parsers.SAXParserFactory

private const val MAX_LABEL = 80
private const val MAX_FIELD = 128
private const val MAX_PROFILES = 16
private const val MAX_PRESETS = 32
private const val MAX_DIMENSION = 8192
private const val MAX_STREAM_URI = 512

/** Strict bounded ONVIF Media1 and typed PTZ SOAP codec. Keep the existing JVM entry points. */
@Suppress("TooManyFunctions")
internal object OnvifMediaCodec {
    const val MAX_XML = 65536
    const val SOAP = OnvifDiscoveryCodec.SOAP
    const val DEVICE = "http://www.onvif.org/ver10/device/wsdl"
    const val MEDIA = "http://www.onvif.org/ver10/media/wsdl"
    const val TT = "http://www.onvif.org/ver10/schema"
    const val PTZ = "http://www.onvif.org/ver20/ptz/wsdl"
    const val GENERIC = "http://www.onvif.org/ver10/tptz/PanTiltSpaces/TranslationGenericSpace"
    const val VELOCITY = "http://www.onvif.org/ver10/tptz/PanTiltSpaces/VelocityGenericSpace"

    private val forbidden = Regex("[\\p{C}\\p{Zl}\\p{Zp}]")
    private val placeholder = Regex("""^(https?://|rtsp://)(0\.0\.0\.0|localhost)(?=[:/])""")

    enum class Operation(
        val action: String,
    ) {
        SERVICES("$DEVICE/GetServices"),
        CAPABILITIES("$DEVICE/GetCapabilities"),
        PROFILES("$MEDIA/GetProfiles"),
        STREAM("$MEDIA/GetStreamUri"),
        SNAPSHOT("$MEDIA/GetSnapshotUri"),
        PTZ_CAPABILITIES("$DEVICE/GetCapabilities"),
        OPTIONS("$PTZ/GetConfigurationOptions"),
        PRESETS("$PTZ/GetPresets"),
        NEW_PRESET("$PTZ/SetPreset"),
        GOTO("$PTZ/GotoPreset"),
        RELATIVE("$PTZ/RelativeMove"),
        PULSE("$PTZ/ContinuousMove"),
        HOLD("$PTZ/ContinuousMove"),
        STOP("$PTZ/Stop"),
        ;

        fun continuous() = this == PULSE || this == HOLD
    }

    enum class Direction { LEFT, RIGHT, UP, DOWN }

    // The enum values themselves are the named ONVIF step constants.
    @Suppress("MagicNumber")
    enum class Step(
        @JvmField val value: Double,
    ) {
        SMALL(0.05),
        MEDIUM(0.10),
        LARGE(0.20),
        PULSE(0.40),
    }

    @Suppress("LongParameterList")
    class Profile
        @JvmOverloads
        constructor(
            @JvmField val token: String,
            @JvmField val name: String,
            @JvmField val encoding: String,
            @JvmField val width: Int,
            @JvmField val height: Int,
            @JvmField val ptzConfig: String,
            @JvmField val sourceToken: String = "",
            @JvmField val defaultVelocity: Boolean = false,
        ) {
            fun pixels(): Long = if (width > 0 && height > 0) width.toLong() * height else Long.MAX_VALUE
        }

    class Preset(
        @JvmField val token: String,
        @JvmField val name: String,
    )

    @JvmStatic fun action(op: Operation) = op.action

    @JvmStatic
    fun esc(s: String) =
        s
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

    @JvmStatic fun credential(s: String?) = s != null && s.length <= MAX_FIELD && !forbidden.containsMatchIn(s)

    @JvmStatic fun token(s: String?) = !s.isNullOrEmpty() && credential(s)

    @JvmStatic
    fun digest(
        nonce: ByteArray,
        created: String,
        password: String,
    ): String {
        // ONVIF UsernameToken PasswordDigest requires this algorithm and concatenation order.
        val sha = MessageDigest.getInstance("SHA-1")
        sha.update(nonce)
        sha.update(created.toByteArray())
        sha.update(password.toByteArray())
        return Base64.getEncoder().encodeToString(sha.digest())
    }

    @JvmStatic
    @JvmOverloads
    @Throws(Exception::class)
    @Suppress("LongParameterList")
    fun request(
        op: Operation,
        profile: String?,
        user: String?,
        password: String?,
        preset: String? = null,
        direction: Direction? = null,
        step: Step? = null,
        speed: PanSpeed = PanSpeed.NORMAL,
    ): ByteArray {
        if (user == null || password == null) throw IOException("Invalid credentials")
        val missingName = user.isEmpty() && password.isNotEmpty()
        if (!credential(user) || !credential(password) || missingName) throw IOException("Invalid credentials")
        val movement = MotorVector(direction, step, speed)
        val body = SoapWriter.body(op, profile, preset, movement)
        return SoapWriter.envelope(body, user, password)
    }

    @JvmStatic
    @Throws(CameraAccessDenied::class, OnvifFailure.Unsupported::class)
    fun checkAccessFault(bytes: ByteArray) {
        try {
            response(bytes, SOAP, "Fault")
        } catch (rejected: CameraAccessDenied) {
            throw rejected
        } catch (missing: OnvifFailure.Unsupported) {
            throw missing
        } catch (_: Exception) {
            // The caller rejects all other HTTP 500 responses as transport errors.
        }
    }

    // Some devices return a listening address. Substitute only literal placeholders before
    // normal endpoint validation. Never resolve a name supplied by the device.
    private fun cameraUri(
        value: String,
        host: String?,
    ): String {
        if (ConnectLan.parsePrivateV4(host) == null) throw IOException("Service endpoint denied")
        return value.replaceFirst(placeholder, "\$1$host")
    }

    private fun verified(
        raw: String,
        host: String?,
    ): String {
        if (raw.isEmpty()) throw OnvifFailure.Unsupported()
        return OnvifDiscoveryCodec.endpoint(cameraUri(raw, host), ConnectLan.parsePrivateV4(host))
            ?: throw IOException("Service endpoint denied")
    }

    @JvmStatic
    @Throws(Exception::class)
    fun serviceEndpoint(
        bytes: ByteArray,
        host: String?,
        service: String,
    ): String {
        if (service != MEDIA && service != PTZ) throw IOException("Unexpected service")
        val list = response(bytes, DEVICE, "GetServicesResponse")
        var found: String? = null
        for (entry in list.children) {
            if (!entry.matches(DEVICE, "Service") || entry.value(DEVICE, "Namespace") != service) continue
            val candidate = verified(entry.value(DEVICE, "XAddr"), host)
            if (found != null && found != candidate) throw IOException("Ambiguous service")
            found = candidate
        }
        return found ?: throw OnvifFailure.Unsupported()
    }

    private fun capability(
        bytes: ByteArray,
        host: String?,
        key: String,
    ): String {
        val body = response(bytes, DEVICE, "GetCapabilitiesResponse")
        val service = body.child(DEVICE, "Capabilities")?.child(TT, key) ?: throw OnvifFailure.Unsupported()
        return verified(service.value(TT, "XAddr"), host)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun mediaEndpoint(
        bytes: ByteArray,
        host: String?,
    ) = capability(bytes, host, "Media")

    @JvmStatic
    @Throws(Exception::class)
    fun ptzEndpoint(
        bytes: ByteArray,
        host: String?,
    ) = capability(bytes, host, "PTZ")

    @JvmStatic
    @Throws(Exception::class)
    fun profiles(bytes: ByteArray?): List<Profile> {
        val body = response(bytes, MEDIA, "GetProfilesResponse")
        val result = mutableListOf<Profile>()
        val seen = mutableSetOf<String>()
        for (node in body.children) {
            node.validId(MEDIA, "Profiles", seen)?.let { id ->
                node.profile(id, result.size + 1)?.let(result::add)
            }
            if (result.size >= MAX_PROFILES) break
        }
        return result.sortedWith(compareBy<Profile> { it.encoding != "H264" }.thenBy(Profile::pixels))
    }

    /** A substream can omit PTZ while its main stream has it. Do not select another lens. */
    @JvmStatic
    fun controlProfile(
        profiles: List<Profile>,
        token: String,
    ): Profile? {
        val selected = profiles.singleOrNull { it.token == token } ?: return null
        if (selected.ptzConfig.isNotEmpty()) return selected
        if (selected.sourceToken.isEmpty()) return null
        val matches = profiles.filter { it.ptzConfig.isNotEmpty() && it.sourceToken == selected.sourceToken }
        return matches.lastOrNull()?.takeIf { last -> matches.all { it.ptzConfig == last.ptzConfig } }
    }

    /** The conventional PTZ sibling path is allowed only on the same origin. */
    @JvmStatic
    fun manualPtzEndpoint(
        device: String?,
        peer: InetAddress?,
    ): String? {
        val uri = URI.create(OnvifDiscoveryCodec.endpoint(device, peer) ?: return null)
        if (uri.rawPath !in setOf("/onvif/device_service", "/onvif/device_service/")) return null
        return OnvifDiscoveryCodec.endpoint(uri.resolve("/onvif/ptz_service").toASCIIString(), peer)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun validateOptions(bytes: ByteArray) {
        ptzOptions(bytes)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun relativeSupported(
        bytes: ByteArray,
        step: Step,
    ) = step != Step.PULSE && ptzOptions(bytes).spaceSupported(step.value, "RelativePanTiltTranslationSpace", GENERIC)

    @JvmStatic
    @Throws(Exception::class)
    fun pulseSupported(bytes: ByteArray) = pulseSupported(bytes, PanSpeed.NORMAL)

    fun pulseSupported(
        bytes: ByteArray,
        speed: PanSpeed,
    ) = ptzOptions(bytes).continuousSupported(1, speed)

    @JvmStatic
    @Throws(Exception::class)
    fun holdSupported(bytes: ByteArray) = ptzOptions(bytes).continuousSupported(PtzPulse.HOLD_SECONDS)

    fun velocities(bytes: ByteArray): Map<PanSpeed, Operation> {
        val config = ptzOptions(bytes)
        return buildMap {
            for (speed in PanSpeed.entries) {
                when {
                    config.continuousSupported(PtzPulse.HOLD_SECONDS, speed) -> put(speed, Operation.HOLD)
                    config.continuousSupported(1, speed) -> put(speed, Operation.PULSE)
                }
            }
        }
    }

    fun createdPreset(bytes: ByteArray): String =
        response(bytes, PTZ, "SetPresetResponse").required(PTZ, "PresetToken").value().takeIf(::token)
            ?: throw IOException("No preset token")

    @JvmStatic
    @JvmOverloads
    @Throws(Exception::class)
    fun presets(
        bytes: ByteArray,
        strict: Boolean = false,
    ): List<Preset> {
        val body = response(bytes, PTZ, "GetPresetsResponse")
        val result = mutableListOf<Preset>()
        val seen = mutableSetOf<String>()
        for (node in body.children.filter { it.matches(PTZ, "Preset") }) {
            val id = node.validId(PTZ, "Preset", seen)
            if (strict && (id == null || result.size >= MAX_PRESETS)) throw IOException("Ambiguous presets")
            if (id != null) {
                val name = node.displayName("Preset ${result.size + 1}")
                result.add(Preset(id, name))
            }
            if (!strict && result.size >= MAX_PRESETS) break
        }
        return result
    }

    @JvmStatic
    @Throws(Exception::class)
    fun acknowledged(
        bytes: ByteArray,
        op: Operation,
    ) {
        val name =
            when (op) {
                Operation.PULSE, Operation.HOLD -> "ContinuousMoveResponse"
                Operation.RELATIVE -> "RelativeMoveResponse"
                Operation.GOTO -> "GotoPresetResponse"
                Operation.STOP -> "StopResponse"
                else -> throw IOException("Invalid response type")
            }
        response(bytes, PTZ, name)
    }

    @JvmStatic
    @Throws(Exception::class)
    fun snapshot(
        bytes: ByteArray,
        mediaEndpoint: String,
    ): String {
        val media = response(bytes, MEDIA, "GetSnapshotUriResponse").required(MEDIA, "MediaUri")
        return SnapshotPolicy.endpoint(media.required(TT, "Uri").value(), mediaEndpoint)
            ?: throw IOException("Snapshot endpoint denied")
    }

    @JvmStatic
    @Throws(Exception::class)
    fun stream(
        bytes: ByteArray,
        host: String?,
    ): String {
        val media = response(bytes, MEDIA, "GetStreamUriResponse").required(MEDIA, "MediaUri")
        val uri = cameraUri(media.required(TT, "Uri").value(), host)
        if (uri.length > MAX_STREAM_URI || !CameraProfile.validEndpoint(uri) || URI.create(uri).host != host) {
            throw IOException("Stream endpoint denied")
        }
        return uri
    }
}

private class MotorVector(
    val direction: Direction?,
    val step: Step?,
    val speed: PanSpeed,
)

private object SoapWriter {
    private const val NONCE_BYTES = 16
    private const val OASIS = "http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-"
    private const val WSSE = "${OASIS}wssecurity-secext-1.0.xsd"
    private const val WSU = "${OASIS}wssecurity-utility-1.0.xsd"
    private const val PASSWORD_TYPE = "${OASIS}username-token-profile-1.0#PasswordDigest"
    private const val NONCE_TYPE = "${OASIS}soap-message-security-1.0#Base64Binary"

    fun envelope(
        body: String,
        user: String,
        password: String,
    ): ByteArray {
        val auth = if (user.isEmpty()) "" else authentication(user, password)
        val xml =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<s:Envelope xmlns:s=\"$SOAP\" xmlns:tds=\"$DEVICE\" xmlns:trt=\"$MEDIA\" " +
                "xmlns:tptz=\"$PTZ\" xmlns:tt=\"$TT\" xmlns:wsse=\"$WSSE\" xmlns:wsu=\"$WSU\">" +
                "<s:Header>$auth</s:Header><s:Body>$body</s:Body></s:Envelope>"
        return xml.toByteArray()
    }

    private fun authentication(
        user: String,
        password: String,
    ): String {
        val nonce = ByteArray(NONCE_BYTES).apply { SecureRandom().nextBytes(this) }
        val created = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString()
        val digest = OnvifMediaCodec.digest(nonce, created, password)
        val encoded = Base64.getEncoder().encodeToString(nonce)
        return "<wsse:Security s:mustUnderstand=\"1\"><wsse:UsernameToken>" +
            "<wsse:Username>${esc(user)}</wsse:Username>" +
            "<wsse:Password Type=\"$PASSWORD_TYPE\">$digest</wsse:Password>" +
            "<wsse:Nonce EncodingType=\"$NONCE_TYPE\">$encoded</wsse:Nonce>" +
            "<wsu:Created>$created</wsu:Created></wsse:UsernameToken></wsse:Security>"
    }

    private fun checked(
        value: String?,
        label: String = "profile",
    ): String {
        if (value == null || !token(value)) throw IOException("Invalid $label")
        return esc(value)
    }

    fun body(
        op: Operation,
        profile: String?,
        preset: String?,
        movement: MotorVector,
    ): String =
        when (op) {
            Operation.SERVICES ->
                "<tds:GetServices><tds:IncludeCapability>false</tds:IncludeCapability></tds:GetServices>"
            Operation.CAPABILITIES -> "<tds:GetCapabilities><tds:Category>Media</tds:Category></tds:GetCapabilities>"
            Operation.PTZ_CAPABILITIES -> "<tds:GetCapabilities><tds:Category>PTZ</tds:Category></tds:GetCapabilities>"
            Operation.PROFILES -> "<trt:GetProfiles/>"
            Operation.OPTIONS ->
                "<tptz:GetConfigurationOptions><tptz:ConfigurationToken>${checked(profile, "configuration")}" +
                    "</tptz:ConfigurationToken></tptz:GetConfigurationOptions>"
            Operation.SNAPSHOT ->
                "<trt:GetSnapshotUri><trt:ProfileToken>${checked(profile)}</trt:ProfileToken></trt:GetSnapshotUri>"
            Operation.STREAM ->
                "<trt:GetStreamUri><trt:StreamSetup><tt:Stream>RTP-Unicast</tt:Stream>" +
                    "<tt:Transport><tt:Protocol>RTSP</tt:Protocol></tt:Transport></trt:StreamSetup>" +
                    "<trt:ProfileToken>${checked(profile)}</trt:ProfileToken></trt:GetStreamUri>"
            else -> ptzBody(op, checked(profile), preset, movement)
        }

    private fun ptzBody(
        op: Operation,
        profile: String,
        preset: String?,
        movement: MotorVector,
    ): String {
        val field = "<tptz:ProfileToken>$profile</tptz:ProfileToken>"
        return when (op) {
            Operation.PRESETS -> "<tptz:GetPresets>$field</tptz:GetPresets>"
            Operation.NEW_PRESET -> {
                if (preset == null || !PtzBookmarks.validName(preset)) throw IOException("Invalid name")
                "<tptz:SetPreset>$field<tptz:PresetName>${esc(preset)}</tptz:PresetName></tptz:SetPreset>"
            }
            Operation.GOTO ->
                "<tptz:GotoPreset>$field<tptz:PresetToken>${checked(preset, "preset")}" +
                    "</tptz:PresetToken></tptz:GotoPreset>"
            Operation.STOP ->
                "<tptz:Stop>$field<tptz:PanTilt>true</tptz:PanTilt><tptz:Zoom>false</tptz:Zoom></tptz:Stop>"
            Operation.RELATIVE, Operation.PULSE, Operation.HOLD -> move(op, field, movement)
            else -> throw IOException("Unsupported operation")
        }
    }

    private fun move(
        op: Operation,
        field: String,
        movement: MotorVector,
    ): String {
        val direction = movement.direction
        val step = movement.step
        if (direction == null || step == null || op.continuous() != (step == Step.PULSE)) {
            throw IOException("Invalid move")
        }
        val magnitude = if (op.continuous()) movement.speed.magnitude else step.value
        val x =
            when (direction) {
                Direction.LEFT -> -magnitude
                Direction.RIGHT -> magnitude
                else -> 0.0
            }
        val y =
            when (direction) {
                Direction.DOWN -> -magnitude
                Direction.UP -> magnitude
                else -> 0.0
            }
        val vector = "<tt:PanTilt x=\"$x\" y=\"$y\""
        if (!op.continuous()) {
            return "<tptz:RelativeMove>$field<tptz:Translation>$vector space=\"$GENERIC\"/>" +
                "</tptz:Translation></tptz:RelativeMove>"
        }
        val seconds = if (op == Operation.HOLD) PtzPulse.HOLD_SECONDS else 1
        return "<tptz:ContinuousMove>$field<tptz:Velocity>$vector space=\"$VELOCITY\"/>" +
            "</tptz:Velocity><tptz:Timeout>PT${seconds}S</tptz:Timeout></tptz:ContinuousMove>"
    }
}

private const val MAX_NODES = 1024
private const val MAX_DEPTH = 24
private const val MAX_ATTRIBUTES = 32
private const val MAX_TEXT = 4096
private const val MAX_FAULT_LEVELS = 4
private val authCode = Regex("([A-Za-z0-9_.-]+:)?(NotAuthorized|FailedAuthentication|InvalidSecurity)")
private val unsupportedCode =
    Regex(
        "([A-Za-z0-9_.-]+:)?(ActionNotSupported|OptionalActionNotImplemented|NoSuchService|NotImplemented)",
    )

private class SoapNode(
    private val ns: String,
    private val name: String,
    val id: String?,
) {
    val children = mutableListOf<SoapNode>()
    val text = StringBuilder()

    fun matches(
        namespace: String,
        local: String,
    ) = ns == namespace && name == local

    fun child(
        namespace: String,
        local: String,
    ): SoapNode? {
        var found: SoapNode? = null
        for (child in children) {
            if (child.matches(namespace, local)) {
                if (found != null) throw IOException("Duplicate element")
                found = child
            }
        }
        return found
    }

    fun required(
        namespace: String,
        local: String,
    ) = child(namespace, local) ?: throw IOException("Missing response element")

    fun value() = if (children.isEmpty()) text.toString().trim { it <= ' ' } else ""

    fun value(
        namespace: String,
        local: String,
    ) = child(namespace, local)?.value().orEmpty()

    fun validId(
        namespace: String,
        local: String,
        seen: MutableSet<String>,
    ): String? {
        if (!matches(namespace, local)) return null
        return id?.takeIf { token(it) && seen.add(it) }
    }

    fun displayName(fallback: String) = value(TT, "Name").takeIf { it.length <= MAX_LABEL && token(it) } ?: fallback
}

private class SoapTree : DefaultHandler() {
    private val stack = ArrayDeque<SoapNode>()
    private var count = 0
    var root: SoapNode? = null
        private set

    override fun startElement(
        uri: String,
        localName: String,
        qName: String?,
        attributes: Attributes,
    ) {
        count++
        if (count > MAX_NODES || stack.size >= MAX_DEPTH || attributes.length > MAX_ATTRIBUTES) {
            throw SAXException("XML bounds")
        }
        val node = SoapNode(uri, localName, attributes.getValue("", "token"))
        if (stack.isEmpty()) {
            if (root != null) throw SAXException("Root")
            root = node
        } else {
            stack.element().children.add(node)
        }
        stack.push(node)
    }

    override fun characters(
        ch: CharArray,
        start: Int,
        length: Int,
    ) {
        val content = stack.peek()?.text ?: return
        if (content.length + length > MAX_TEXT) throw SAXException("Text bounds")
        content.appendRange(ch, start, start + length)
    }

    override fun endElement(
        uri: String?,
        localName: String?,
        qName: String?,
    ) {
        stack.pop()
    }

    override fun error(e: SAXParseException): Unit = throw e

    override fun fatalError(e: SAXParseException): Unit = throw e

    override fun resolveEntity(
        publicId: String?,
        systemId: String?,
    ): InputSource = throw SAXException("External entity denied")
}

private fun soapXml(bytes: ByteArray?): String {
    if (bytes == null || bytes.size !in 1..OnvifMediaCodec.MAX_XML) throw IOException("XML bounds")
    val xml =
        Charsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
            .removePrefix("\uFEFF")
            .removeSuffix("\u0000")
    if ("<!" in xml || '\u0000' in xml) throw IOException("XML declaration denied")
    return xml
}

private fun response(
    bytes: ByteArray?,
    namespace: String,
    name: String,
): SoapNode {
    val xml = soapXml(bytes)
    val parser = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser()
    val tree = SoapTree()
    parser.xmlReader.apply {
        contentHandler = tree
        errorHandler = tree
        entityResolver = tree
        parse(InputSource(StringReader(xml)))
    }
    val envelope = tree.root
    if (envelope == null || !envelope.matches(SOAP, "Envelope")) throw IOException("Not SOAP")
    val body = envelope.required(SOAP, "Body")
    if (body.children.size != 1) throw IOException("Invalid SOAP body")
    body.child(SOAP, "Fault")?.let { rejectFault(it) }
    return body.required(namespace, name)
}

private fun rejectFault(fault: SoapNode): Nothing {
    var unsupported = false
    var code = fault.child(SOAP, "Code")
    repeat(MAX_FAULT_LEVELS) {
        val current = code ?: return@repeat
        val reason = current.value(SOAP, "Value")
        if (authCode.matches(reason)) throw CameraAccessDenied()
        if (unsupportedCode.matches(reason)) unsupported = true
        code = current.child(SOAP, "Subcode")
    }
    throw if (unsupported) OnvifFailure.Unsupported() else IOException("SOAP fault")
}

private fun SoapNode?.dimension(key: String) =
    this?.value(TT, key)?.toIntOrNull()?.takeIf { it in 1..MAX_DIMENSION } ?: 0

private fun SoapNode.profile(
    tokenId: String,
    index: Int,
): Profile? {
    val encoder = child(TT, "VideoEncoderConfiguration") ?: return null
    val encoding = encoder.value(TT, "Encoding").takeIf { it in setOf("H264", "H265", "JPEG", "MPEG4") }
    val resolution = encoder.child(TT, "Resolution")
    val ptz = child(TT, "PTZConfiguration")
    val source = child(TT, "VideoSourceConfiguration")?.value(TT, "SourceToken")
    return Profile(
        tokenId,
        displayName("Profile $index"),
        encoding ?: "?",
        resolution.dimension("Width"),
        resolution.dimension("Height"),
        ptz?.id?.takeIf(::token).orEmpty(),
        source?.takeIf(::token).orEmpty(),
        ptz?.value(TT, "DefaultContinuousPanTiltVelocitySpace") == VELOCITY,
    )
}

private fun ptzOptions(bytes: ByteArray) =
    response(bytes, PTZ, "GetConfigurationOptionsResponse").required(PTZ, "PTZConfigurationOptions")

private fun SoapNode.continuousSupported(
    seconds: Int,
    speed: PanSpeed = PanSpeed.NORMAL,
): Boolean {
    val timeout = child(TT, "PTZTimeout")
    if (timeout != null) {
        val min = Duration.parse(timeout.required(TT, "Min").value())
        val max = Duration.parse(timeout.required(TT, "Max").value())
        val requested = Duration.ofSeconds(seconds.toLong())
        if (min.isNegative || requested < min || requested > max) return false
    }
    return spaceSupported(speed.magnitude, "ContinuousPanTiltVelocitySpace", VELOCITY)
}

// Published examples use SpaceURI / Xrange while the schema uses URI / XRange.
private fun SoapNode.spaceField(
    primary: String,
    alternate: String,
): SoapNode? {
    val first = child(TT, primary)
    val second = child(TT, alternate)
    if (first != null && second != null) throw IOException("Ambiguous PTZ space")
    return first ?: second
}

private fun SoapNode.rangeCovers(value: Double): Boolean {
    val min = required(TT, "Min").value().toDoubleOrNull() ?: return false
    val max = required(TT, "Max").value().toDoubleOrNull() ?: return false
    val finite = min.isFinite() && max.isFinite()
    return finite && min <= -value && max >= value
}

private fun SoapNode.spaceSupported(
    magnitude: Double,
    kind: String,
    uri: String,
): Boolean =
    required(TT, "Spaces").children.any { space ->
        if (!space.matches(TT, kind)) return@any false
        if (space.spaceField("URI", "SpaceURI")?.value() != uri) return@any false
        val x = space.spaceField("XRange", "Xrange")
        val y = space.spaceField("YRange", "Yrange")
        x?.rangeCovers(magnitude) == true && y?.rangeCovers(magnitude) == true
    }
