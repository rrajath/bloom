package com.rrajath.grove.sync.remote.webdav

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2
import java.io.InputStream
import javax.xml.parsers.SAXParserFactory

/** One `<response>` of a PROPFIND answer. A property the server didn't report as found is null. */
internal data class DavResource(
    val href: String,
    val isCollection: Boolean,
    val etag: String?,
    val lastModified: String?,
    val size: Long?,
)

/**
 * Reads a 207 body. Throws [NotWebDavException] unless it is one complete `multistatus` document in
 * which every resource was readable: a resource left out would look deleted to the caller.
 */
internal fun parseMultistatus(body: InputStream): List<DavResource> {
    val handler = MultistatusHandler()
    try {
        val reader = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
        reader.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
        reader.contentHandler = handler
        reader.errorHandler = handler
        reader.entityResolver = handler
        reader.parse(InputSource(body))
    } catch (_: SAXException) {
        throw NotWebDavException("malformed or incomplete XML")
    }
    return handler.resources
}

private const val DAV = "DAV:"

private class MultistatusHandler : DefaultHandler2() {
    val resources = mutableListOf<DavResource>()

    private val path = ArrayDeque<String>()
    private val text = StringBuilder()

    private var href: String? = null
    private var found = HashMap<String, String>()
    private var propstat = HashMap<String, String>()
    private var propstatOk = false

    /** No WebDAV server sends a DOCTYPE; HTML pages and entity-expansion attacks do. */
    override fun startDTD(name: String?, publicId: String?, systemId: String?): Unit =
        throw SAXException("DOCTYPE not allowed")

    override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
        val name = if (uri == DAV) localName else "other"
        if (path.isEmpty() && name != "multistatus") throw SAXException("Not a multistatus")
        path.addLast(name)
        text.setLength(0)
        when {
            at("multistatus", "response") -> {
                href = null
                found = HashMap()
            }
            at("response", "propstat") -> {
                propstat = HashMap()
                propstatOk = false
            }
            at("resourcetype", "collection") -> propstat["collection"] = ""
        }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        text.append(ch, start, length)
    }

    override fun endElement(uri: String, localName: String, qName: String) {
        val value = text.toString().trim()
        when {
            at("response", "href") -> href = value
            // A status on the resource itself, not on its properties, reports a failure.
            at("response", "status") -> if (!isOk(value)) throw SAXException("A resource couldn't be read")
            at("propstat", "status") -> propstatOk = isOk(value)
            path.last() in WANTED && at("prop", path.last()) && path.getOrNull(path.size - 3) == "propstat" -> propstat[path.last()] = value
            at("response", "propstat") -> if (propstatOk) found += propstat
            at("multistatus", "response") -> resources += resource()
        }
        path.removeLast()
        text.setLength(0)
    }

    private fun resource() = DavResource(
        href = href?.takeIf { it.isNotEmpty() } ?: throw SAXException("A response without href"),
        isCollection = "collection" in found,
        etag = found["getetag"]?.takeIf { it.isNotEmpty() },
        lastModified = found["getlastmodified"]?.takeIf { it.isNotEmpty() },
        size = found["getcontentlength"]?.toLongOrNull(),
    )

    /** Whether the current element is a [name] directly in a [parent]. Runs several times per element. */
    private fun at(parent: String, name: String) =
        path.size >= 2 && path[path.size - 1] == name && path[path.size - 2] == parent

    /** `HTTP/1.1 200 OK` */
    private fun isOk(status: String) = status.split(' ').getOrNull(1)?.startsWith("2") == true

    private companion object {
        val WANTED = setOf("getetag", "getlastmodified", "getcontentlength")
    }
}
