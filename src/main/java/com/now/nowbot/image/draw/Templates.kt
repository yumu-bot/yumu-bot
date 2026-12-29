package com.now.nowbot.image.draw

import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.IOException
import java.io.StringReader
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.concurrent.ConcurrentHashMap
import javax.xml.parsers.DocumentBuilderFactory

object Templates {
    private val svgTemplates = ConcurrentHashMap<String, String>()
    private val external = SvgFileCache(::validateSvg)
    private val templateName = Regex("""(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_-]+\.[A-Za-z0-9]+""")

    fun read(name: String): String {
        require(templateName.matches(name)) { "invalid template name: $name" }
        if (!name.endsWith(".svg")) return load(name)
        return readExternal(name) ?: svgTemplates.computeIfAbsent(name, ::load)
    }

    private fun readExternal(name: String): String? {
        val directory = ImageAssets.defaultRoot()?.resolve("template") ?: return null
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) return null
        return try {
            val root = directory.toRealPath()
            val path = root.resolve(name).toRealPath()
            if (path.startsWith(root)) external.read(path) else null
        } catch (_: IOException) {
            null
        } catch (_: SAXException) {
            null
        }
    }

    private fun validateSvg(text: String) {
        val factory = DocumentBuilderFactory.newDefaultInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val parser = factory.newDocumentBuilder()
        parser.setErrorHandler(DefaultHandler())
        val root = parser.parse(InputSource(StringReader(text))).documentElement
        if (root.tagName != "svg") throw SAXException("template root is not svg")
    }

    private fun load(name: String): String {
        val stream = Templates::class.java.getResourceAsStream("/templates/draw/$name")
            ?: throw IllegalStateException("template not found: $name")
        return stream.use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
