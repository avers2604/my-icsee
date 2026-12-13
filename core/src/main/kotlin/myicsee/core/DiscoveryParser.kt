package myicsee.core

import java.io.StringReader
import java.net.URI
import java.nio.ByteBuffer
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

data class DiscoveredCamera(val address: String, val serviceUrl: String)

object DiscoveryParser {
    private const val NS = "http://schemas.xmlsoap.org/ws/2005/04/discovery"
    fun parse(packet: ByteArray, source: String): List<DiscoveredCamera> {
        if (packet.size !in 1..32768) return emptyList()
        if (source.split('.').let { it.size != 4 || it.any { part -> part.toIntOrNull() !in 0..255 } }) return emptyList()
        return try {
            val xml = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(packet)).toString().removePrefix("\uFEFF")
            // No DTD or external entities; force character input rather than trusting XML encoding.
            if (xml.contains("<!DOCTYPE", ignoreCase = true) || xml.contains('\u0000')) return emptyList()
            val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true; isExpandEntityReferences = false }
            val builder = factory.newDocumentBuilder()
            builder.setEntityResolver { _, _ -> throw SAXException("External entities disabled") }
            builder.setErrorHandler(DefaultHandler())
            val doc = builder.parse(InputSource(StringReader(xml)))
            val nodes = doc.getElementsByTagNameNS(NS, "XAddrs")
            (0 until nodes.length).asSequence().filter { i ->
                val parent = nodes.item(i).parentNode
                parent.localName == "ProbeMatch" && parent.namespaceURI == NS &&
                    parent.parentNode?.localName == "ProbeMatches" && parent.parentNode?.namespaceURI == NS
            }.flatMap { nodes.item(it).textContent.orEmpty().trim().split(Regex("\\s+")).asSequence() }
                .mapNotNull { raw ->
                    val uri = runCatching { URI(raw) }.getOrNull() ?: return@mapNotNull null
                    if (uri.scheme !in listOf("http", "https") || uri.host != source || uri.userInfo != null || uri.fragment != null || (uri.port != -1 && uri.port !in 1..65535)) null
                    else DiscoveredCamera(source, uri.toASCIIString())
                }.distinct().take(16).toList()
        } catch (_: Exception) { emptyList() }
    }
}
