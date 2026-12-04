package dev.omalauncher.widgets

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import javax.xml.parsers.ParserConfigurationException
import javax.xml.parsers.SAXParserFactory

internal object KwgtSvg {
    const val LIMIT = 256 * 1024
    private const val SVG = "http://www.w3.org/2000/svg"
    private val declaration = Regex("""<\?xml\s+version\s*=\s*("1\.0"|'1\.0')(\s+encoding\s*=\s*("[Uu][Tt][Ff]-8"|'[Uu][Tt][Ff]-8'))?(\s+standalone\s*=\s*("(yes|no)"|'(yes|no)'))?\s*\?>""")
    private val shapes = setOf("path", "rect", "circle", "ellipse", "line", "polyline", "polygon")
    private val presentation = setOf("fill", "stroke", "color", "fill-rule", "fill-opacity", "stroke-opacity", "stroke-width", "stroke-linecap", "stroke-linejoin", "stroke-miterlimit", "stroke-dasharray", "stroke-dashoffset", "opacity")
    private val geometry = setOf("x", "y", "cx", "cy", "r", "rx", "ry", "x1", "x2", "y1", "y2", "width", "height", "d", "points")
    private val attributes = geometry + presentation + setOf("viewBox", "version", "id", "transform")
    private const val DECIMAL = "[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?"
    private val numbers = Regex(DECIMAL)
    private val delimiters = Regex("[\\s,]+")
    private val graphicPath = Regex("[MmZzLlHhVvCcSsQqTtAa0-9eE+.,\\s-]+")
    private val color = Regex("#[0-9a-fA-F]{3,8}|[a-zA-Z]{1,24}")
    private val id = Regex("[A-Za-z_][A-Za-z0-9_.-]{0,80}")
    private val transform = Regex("(matrix|translate|scale|rotate|skewX|skewY)\\s*\\(([^()]*)\\)")

    fun accepts(data: ByteArray): Boolean {
        if (data.size !in 1..LIMIT) return false
        return try {
            val source = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString().removePrefix("\uFEFF")
            val body = source.substring(declaration.matchAt(source, 0)?.range?.last?.plus(1) ?: 0)
            if (body.contains("<!") || body.contains("<?") || body.contains('&')) return false
            val handler = IconHandler()
            val reader = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
            reader.contentHandler = handler
            reader.errorHandler = handler
            reader.entityResolver = handler
            reader.parse(InputSource(StringReader(body)))
            handler.seenRoot
        } catch (_: CharacterCodingException) {
            false
        } catch (_: ParserConfigurationException) {
            false
        } catch (_: SAXException) {
            false
        }
    }

    private class IconHandler : DefaultHandler() {
        var seenRoot = false
            private set
        private val elements = mutableListOf<String>()
        private var count = 0

        override fun resolveEntity(publicId: String?, systemId: String?): InputSource = throw SAXException("SVG must be self-contained")

        override fun startPrefixMapping(prefix: String, uri: String) {
            valid(prefix.isEmpty() && uri == SVG)
        }

        override fun startElement(uri: String, localName: String, qName: String, attrs: Attributes) {
            valid(uri == SVG && (qName.isEmpty() || qName == localName) && elements.size < 16 && ++count <= 1024 && attrs.length <= 24)
            when {
                elements.isEmpty() -> {
                    valid(!seenRoot && localName == "svg")
                    seenRoot = true
                    val width = attrs.getValue("width")?.let(::positiveDimension) ?: false
                    val height = attrs.getValue("height")?.let(::positiveDimension) ?: false
                    valid(attrs.getValue("viewBox") != null || width && height)
                }
                else -> valid(elements.last() !in shapes && (localName == "g" || localName in shapes))
            }
            for (index in 0 until attrs.length) {
                val name = attrs.getLocalName(index)
                valid(attrs.getURI(index).isEmpty() && name in attributes && checkAttribute(name, attrs.getValue(index).trim()))
            }
            elements += localName
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            elements.removeAt(elements.lastIndex)
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            valid((start until start + length).all { ch[it] in " \t\r\n" })
        }
    }

    private fun valid(condition: Boolean) {
        if (!condition) throw SAXException("Unsupported SVG icon")
    }

    private fun number(value: String) = value.length <= 32 && numbers.matches(value) && value.toDoubleOrNull()?.let { it in -8192.0..8192.0 } == true

    private fun positiveDimension(value: String): Boolean {
        val raw = value.trim().removeSuffix("px")
        return number(raw) && raw.toDouble() > 0
    }

    private fun numbersIn(value: String) = value.trim().split(delimiters)

    private fun checkAttribute(name: String, value: String): Boolean {
        if (value.isEmpty() || value.length > if (name == "d" || name == "points") 16384 else 512) return false
        return when (name) {
            "id" -> id.matches(value)
            "version" -> value == "1.1" || value == "1.0" || value == "2.0"
            "fill", "stroke", "color" -> color.matches(value) && (!value.startsWith('#') || value.length in setOf(4, 5, 7, 9))
            "fill-rule" -> value in setOf("nonzero", "evenodd", "inherit")
            "stroke-linecap" -> value in setOf("butt", "round", "square", "inherit")
            "stroke-linejoin" -> value in setOf("miter", "round", "bevel", "inherit")
            "width", "height" -> positiveDimension(value)
            "viewBox" -> numbersIn(value).let { it.size == 4 && it.all(::number) && it[2].toDouble() > 0 && it[3].toDouble() > 0 }
            "stroke-dasharray" -> value == "none" || numbersIn(value).let { it.size <= 32 && it.all(::number) }
            "points" -> numbersIn(value).let { it.size >= 4 && it.size % 2 == 0 && it.all(::number) }
            "d" -> graphicPath.matches(value) && value.first() in "Mm" && numbers.findAll(value).all { number(it.value) }
            "transform" -> checkTransforms(value)
            else -> number(value.removeSuffix("px"))
        }
    }

    private fun checkTransforms(value: String): Boolean {
        var cursor = 0
        for (match in transform.findAll(value)) {
            if (value.substring(cursor, match.range.first).trim().let { it != "" && it != "," }) return false
            val args = numbersIn(match.groupValues[2])
            val mode = match.groupValues[1]
            if (!args.all(::number) || !when (mode) {
                    "matrix" -> args.size == 6
                    "translate", "scale" -> args.size in 1..2
                    "rotate" -> args.size == 1 || args.size == 3
                    else -> args.size == 1
                }) return false
            cursor = match.range.last + 1
        }
        return cursor == value.length
    }
}
