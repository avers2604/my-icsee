package myicsee.core

import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import java.net.URI
import java.nio.ByteBuffer
import javax.xml.parsers.DocumentBuilderFactory

private const val ADDRESS_PARTS = 4
private const val BYTE_MAX = 255
private const val MAX_MATCHES = 16
private const val MAX_PAYLOAD = 32768
private const val PORT_MAX = 65535

data class DiscoveredCamera(
    val address: String,
    val serviceUrl: String,
)

object DiscoveryParser {
    private const val NS = "http://schemas.xmlsoap.org/ws/2005/04/discovery"

    fun parse(
        packet: ByteArray,
        source: String,
    ): List<DiscoveredCamera> {
        if (packet.size !in 1..MAX_PAYLOAD) return emptyList()
        if (source.split('.').let {
                it.size != ADDRESS_PARTS ||
                    it.any { part ->
                        part.toIntOrNull() !in 0..BYTE_MAX
                    }
            }
        ) {
            return emptyList()
        }
        return try {
            val xml =
                Charsets.UTF_8
                    .newDecoder()
                    .decode(ByteBuffer.wrap(packet))
                    .toString()
                    .removePrefix("\uFEFF")
            // No DTD or external entities; force character input rather than trusting XML encoding.
            if (xml.contains("<!DOCTYPE", ignoreCase = true) || xml.contains('\u0000')) return emptyList()
            extract(xml, source)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun extract(
        xml: String,
        source: String,
    ): List<DiscoveredCamera> {
        val factory =
            DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                isExpandEntityReferences =
                    false
            }
        val builder = factory.newDocumentBuilder()
        builder.setEntityResolver { _, _ -> throw SAXException("External entities disabled") }
        builder.setErrorHandler(DefaultHandler())
        val doc = builder.parse(InputSource(StringReader(xml)))
        val nodes = doc.getElementsByTagNameNS(NS, "XAddrs")
        return (0 until nodes.length)
            .asSequence()
            .filter { i ->
                val parent = nodes.item(i).parentNode
                parent.localName == "ProbeMatch" &&
                    parent.namespaceURI == NS &&
                    parent.parentNode?.localName == "ProbeMatches" &&
                    parent.parentNode?.namespaceURI == NS
            }.flatMap {
                nodes
                    .item(it)
                    .textContent
                    .orEmpty()
                    .trim()
                    .split(Regex("\\s+"))
                    .asSequence()
            }.mapNotNull { raw ->
                candidate(raw, source)
            }.distinct()
            .take(MAX_MATCHES)
            .toList()
    }

    private fun candidate(
        raw: String,
        source: String,
    ): DiscoveredCamera? {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        val invalidOrigin = uri.scheme !in listOf("http", "https") || uri.host != source
        val invalidAddress = uri.userInfo != null || uri.fragment != null
        if (invalidOrigin || invalidAddress) return null
        return if (uri.port != -1 && uri.port !in 1..PORT_MAX) null else DiscoveredCamera(source, uri.toASCIIString())
    }
}
