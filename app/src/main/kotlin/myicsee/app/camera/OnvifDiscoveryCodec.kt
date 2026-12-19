package myicsee.app.camera

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import java.net.InetAddress
import java.net.URI
import java.net.URISyntaxException
import java.nio.ByteBuffer
import java.util.UUID
import javax.xml.parsers.SAXParserFactory

/** Bounded WS-Discovery response codec with no DNS or external XML resource resolution. */
internal object OnvifDiscoveryCodec {
    const val MAX_PACKET = 16384
    const val SOAP = "http://www.w3.org/2003/05/soap-envelope"
    const val ADDR = "http://schemas.xmlsoap.org/ws/2004/08/addressing"
    const val ADDR_2005 = "http://www.w3.org/2005/08/addressing"
    const val DISC = "http://schemas.xmlsoap.org/ws/2005/04/discovery"
    private const val MAX_URL = 512
    private const val MAX_PORT = 65535
    private const val MAX_ELEMENTS = 256
    private const val MAX_DEPTH = 16
    private const val MAX_ATTRIBUTES = 32
    private const val MAX_TEXT = 2048
    private const val MAX_ENDPOINTS = 8
    private val idFormat = Regex("urn:uuid:[0-9a-f-]{36}")
    private val whitespace = Regex("\\s+")
    private val hintFormat = Regex("(?i)https?://[a-z0-9._:-]+/onvif(/device_service)?/?")
    private val onvifPath = Regex("(?i)/onvif([/_].*)?")

    @JvmStatic fun messageId() = "urn:uuid:" + UUID.randomUUID()

    @JvmStatic fun probe(id: String?) = typedProbe(id, "dn", "network", "NetworkVideoTransmitter")

    @JvmStatic fun deviceProbe(id: String?) = typedProbe(id, "tds", "device", "Device")

    @JvmStatic fun generalProbe(id: String?) = typedProbe(id, "tds", "device", "")

    private fun typedProbe(
        id: String?,
        prefix: String,
        service: String,
        type: String,
    ): ByteArray {
        require(id != null && idFormat.matches(id)) { "Invalid message id" }
        val types = if (type.isEmpty()) "" else "<d:Types>$prefix:$type</d:Types>"
        return (
            """<?xml version="1.0" encoding="UTF-8"?>""" +
                """<s:Envelope xmlns:s="$SOAP" xmlns:a="$ADDR" xmlns:d="$DISC" """ +
                """xmlns:$prefix="http://www.onvif.org/ver10/$service/wsdl">""" +
                "<s:Header><a:MessageID>$id</a:MessageID>" +
                "<a:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</a:To>" +
                "<a:Action>$DISC/Probe</a:Action></s:Header>" +
                "<s:Body><d:Probe>$types</d:Probe></s:Body></s:Envelope>"
        ).toByteArray()
    }

    private fun validAuthority(
        uri: URI,
        source: String,
    ): Boolean {
        if (uri.scheme != "http" && uri.scheme != "https") return false
        if (uri.host != source) return false
        if (uri.rawUserInfo != null ||
            uri.rawQuery != null ||
            uri.rawFragment != null
        ) {
            return false
        }
        if (uri.port != -1 && uri.port !in 1..MAX_PORT) return false
        return uri.rawAuthority == if (uri.port == -1) source else "$source:${uri.port}"
    }

    @JvmStatic
    fun endpoint(
        value: String?,
        sender: InetAddress?,
    ): String? {
        if (value == null || value.length > MAX_URL || !ConnectLan.privateV4(sender)) return null
        val source = sender?.hostAddress ?: return null
        return try {
            val uri = URI(value)
            if (validAuthority(uri, source) && uri.hasValidServicePath()) uri.toASCIIString() else null
        } catch (_: URISyntaxException) {
            null
        }
    }

    @JvmStatic
    fun parse(
        packet: ByteArray?,
        length: Int,
        expectedId: String?,
        sender: InetAddress?,
    ): List<String> = parseReplies(packet, length, setOfNotNull(expectedId), sender)

    @JvmStatic
    @JvmOverloads
    @Suppress("LongParameterList") // Stable overloads for single, typed and general replies.
    fun parseReplies(
        packet: ByteArray?,
        length: Int,
        issued: Set<String>?,
        sender: InetAddress?,
        generalId: String? = null,
        hints: MutableSet<String>? = null,
    ): List<String> {
        if (packet == null || length !in 1..MAX_PACKET || length > packet.size) return emptyList()
        if (issued.isNullOrEmpty() || sender == null || !ConnectLan.privateV4(sender)) return emptyList()
        return try {
            val handler = Handler(sender)
            parseXml(packet, length, handler)
            handler.results(issued, generalId, hints)
        } catch (_: Exception) {
            // Different SAX providers report malformed packets using different exceptions.
            emptyList()
        }
    }

    private fun parseXml(
        packet: ByteArray,
        length: Int,
        handler: Handler,
    ) {
        val end = if (packet[length - 1].toInt() == 0) length - 1 else length
        val xml =
            Charsets.UTF_8
                .newDecoder()
                .decode(ByteBuffer.wrap(packet, 0, end))
                .toString()
                .removePrefix("\uFEFF")
        // Strict UTF-8 and no declarations, comments or CDATA, including on Android's SAX provider.
        if ("<!" in xml || '\u0000' in xml) throw SAXException("Invalid XML")
        val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
        factory.newSAXParser().xmlReader.apply {
            contentHandler = handler
            errorHandler = handler
            setEntityResolver { _, _ -> throw SAXException("External entity denied") }
            parse(InputSource(StringReader(xml)))
        }
    }

    private class Handler(
        private val sender: InetAddress,
    ) : DefaultHandler() {
        private val path = mutableListOf<String>()
        private val endpoints = linkedSetOf<String>()
        private val services = linkedSetOf<String>()
        private val text = StringBuilder()
        private var capture: String? = null
        private var addressing: String? = null
        private var relationId: String? = null
        private var action: String? = null
        private var elements = 0
        private var cameraHint = false

        private fun field(
            ns: String,
            name: String,
        ): String? {
            if ((ns == ADDR || ns == ADDR_2005) && path == listOf("$SOAP#Envelope", "$SOAP#Header")) {
                if (addressing != null && addressing != ns) throw SAXException("Mixed addressing")
                addressing = ns
                return name.takeIf { it == "RelatesTo" || it == "Action" }
            }
            if (ns == DISC &&
                path ==
                listOf(
                    "$SOAP#Envelope",
                    "$SOAP#Body",
                    "$DISC#ProbeMatches",
                    "$DISC#ProbeMatch",
                )
            ) {
                return name.takeIf { it == "XAddrs" || it == "Scopes" }
            }
            return null
        }

        override fun startElement(
            ns: String,
            name: String,
            q: String?,
            attrs: Attributes,
        ) {
            elements++
            if (capture != null) throw SAXException("Nested XML in value")
            if (elements > MAX_ELEMENTS || path.size >= MAX_DEPTH || attrs.length > MAX_ATTRIBUTES) {
                throw SAXException("XML bounds")
            }
            if (path.isEmpty() && (ns != SOAP || name != "Envelope")) throw SAXException("Not SOAP")
            capture = field(ns, name)
            path.add("$ns#$name")
        }

        override fun characters(
            ch: CharArray,
            start: Int,
            length: Int,
        ) {
            if (capture == null) return
            if (text.length + length > MAX_TEXT) throw SAXException("Text bounds")
            text.append(ch, start, length)
        }

        override fun endElement(
            ns: String,
            name: String,
            q: String?,
        ) {
            capture?.let { record(it, text.toString().trim { ch -> ch <= ' ' }) }
            text.clear()
            capture = null
            path.removeAt(path.lastIndex)
        }

        private fun record(
            field: String,
            value: String,
        ) {
            when (field) {
                "RelatesTo" -> {
                    if (relationId != null) throw SAXException("Duplicate relation")
                    relationId = value
                }
                "Action" -> {
                    if (action != null) throw SAXException("Duplicate action")
                    action = value
                }
                "XAddrs" -> value.split(whitespace).forEach(::address)
                "Scopes" -> if (value.split(whitespace).any(::isCamera)) cameraHint = true
            }
        }

        private fun isCamera(scope: String) =
            scope.startsWith("onvif://www.onvif.org/type/video_encoder") ||
                scope.startsWith("onvif://www.onvif.org/type/NetworkVideoTransmitter")

        private fun address(part: String) {
            if (part.length > MAX_URL) return
            if (hintFormat.matches(part)) cameraHint = true
            val valid = endpoint(part, sender) ?: return
            if (endpoints.size < MAX_ENDPOINTS) endpoints.add(valid)
            // Printer services in a general reply must not consume the ONVIF service budget.
            if (services.size < MAX_ENDPOINTS && onvifPath.matches(URI.create(valid).rawPath)) services.add(valid)
        }

        fun results(
            issued: Set<String>,
            generalId: String?,
            hints: MutableSet<String>?,
        ): List<String> {
            val relation = relationId ?: return emptyList()
            if (relation !in issued || action != "$DISC/ProbeMatches" || path.isNotEmpty()) return emptyList()
            val valid = if (generalId == relation) services else endpoints
            if (cameraHint && valid.isEmpty()) sender.hostAddress?.let { hints?.add(it) }
            return valid.toList()
        }

        override fun error(e: SAXParseException) = throw e

        override fun fatalError(e: SAXParseException) = throw e
    }
}

private fun URI.hasValidServicePath(): Boolean {
    val path = rawPath ?: return false
    if (path.length < 2 || !path.startsWith('/')) return false
    if ("//" in path || '%' in path) return false
    if (path.any { it !in '!'..'~' } || normalize().rawPath != path) return false
    return path.split('/').none { it == "." || it == ".." }
}
