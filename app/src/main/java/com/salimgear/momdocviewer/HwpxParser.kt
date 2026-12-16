package com.salimgear.momdocviewer

import android.content.Context
import android.net.Uri
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.util.zip.ZipInputStream

/**
 * Converts a HWPX (Hancom Office Writer XML zip package) document into a large-print,
 * high-contrast HTML page rendered by a WebView. Hyperlinks become tappable anchors.
 *
 * HWPX layout: Contents/section0.xml, Contents/section1.xml, ... with namespaces such as
 *   <hp:p><hp:run><hp:t>text</hp:t></hp:run></hp:p>
 *   <hp:tbl><hp:tr><hp:tc><hp:subList><hp:p>...</hp:p></hp:subList></hp:tc></hp:tr></hp:tbl>
 *   <hp:hyperlink url="https://...">...</hp:hyperlink>
 *   <hp:fieldBegin type="HYPERLINK"><hp:parameters><hp:param name="Path">https://...</hp:param></hp:parameters></hp:fieldBegin>...<hp:fieldEnd/>
 */
object HwpxParser {

    data class Result(val html: String, val links: List<DocLink>, val hasContent: Boolean)

    private val SECTION_REGEX = Regex("""Contents/section(\d+)\.xml""", RegexOption.IGNORE_CASE)
    private val URL_IN_PARAM = Regex("""(?i)(?:https?://|www\.|mailto:|tel:)[^\s"'<>]+""")
    private val MAX_ENTRY_BYTES = 40 * 1024 * 1024

    fun parse(context: Context, uri: Uri, displayName: String): Result {
        val sections = ArrayList<Pair<Int, ByteArray>>()

        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("파일을 열 수 없어요")
        input.use { raw ->
            ZipInputStream(BufferedInputStream(raw)).use { zis ->
                var entry = zis.nextEntry
                var guard = 0
                while (entry != null && guard < 5000) {
                    guard++
                    val name = (entry.name ?: "").replace('\\', '/').trimStart('/')
                    if (!entry.isDirectory) {
                        val match = SECTION_REGEX.find(name)
                        if (match != null && match.range.first == 0 && match.range.last == name.length - 1) {
                            val index = match.groupValues[1].toIntOrNull() ?: 0
                            val bytes = readLimited(zis, MAX_ENTRY_BYTES)
                            if (bytes != null) sections.add(index to bytes)
                        }
                    }
                    entry = zis.nextEntry
                }
            }
        }

        sections.sortBy { it.first }
        val writer = HtmlWriter()
        for ((_, bytes) in sections) {
            try {
                parseSection(bytes, writer)
            } catch (_: Exception) {
                // Keep going with the other sections.
            }
        }

        val bodyHtml = writer.body.toString()
        val html = buildHtml(displayName, bodyHtml, writer.links)
        val hasContent = writer.hasText || bodyHtml.contains("<table") || writer.links.isNotEmpty()
        return Result(html = html, links = writer.links, hasContent = hasContent)
    }

    private fun readLimited(input: java.io.InputStream, limit: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > limit) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun parseSection(xmlBytes: ByteArray, out: HtmlWriter) {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(InputStreamReader(ByteArrayInputStream(xmlBytes), Charsets.UTF_8))

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val tag = localName(parser.name)
                    when (tag) {
                        "p" -> out.writeMarkup(if (out.inTableCell > 0) "<p class=\"cp\">" else "<p>")
                        "tbl" -> out.writeMarkup("<table>")
                        "tr" -> out.writeMarkup("<tr>")
                        "tc" -> {
                            out.inTableCell++
                            val colspan = attrInt(parser, "colSpan")
                            val rowspan = attrInt(parser, "rowSpan")
                            val attrs = StringBuilder()
                            if (colspan > 1) attrs.append(" colspan=\"").append(colspan).append("\"")
                            if (rowspan > 1) attrs.append(" rowspan=\"").append(rowspan).append("\"")
                            out.writeMarkup("<td$attrs>")
                        }
                        "t" -> {
                            val text = readText(parser)
                            out.writeText(text)
                        }
                        "tab" -> out.writeMarkup("&nbsp;&nbsp;&nbsp;&nbsp;")
                        "lineBreak", "br" -> out.writeMarkup("<br>")
                        "pageBreak" -> out.writeMarkup("<hr class=\"pagebreak\">")
                        "hyperlink" -> {
                            val raw = attr(parser, "url") ?: attr(parser, "href")
                            out.startHyperlink(raw)
                        }
                        "fieldBegin" -> out.startField()
                        "fieldEnd" -> out.endField()
                        "param" -> {
                            val name = attr(parser, "name") ?: ""
                            val value = readText(parser)
                            out.onFieldParam(name, value)
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (localName(parser.name)) {
                        "p" -> out.writeMarkup("</p>\n")
                        "tc" -> {
                            if (out.inTableCell > 0) out.inTableCell--
                            out.writeMarkup("</td>")
                        }
                        "tr" -> out.writeMarkup("</tr>")
                        "tbl" -> out.writeMarkup("</table>\n")
                        "hyperlink" -> out.endHyperlink()
                    }
                }
                XmlPullParser.TEXT -> {
                    val text = parser.text
                    if (!text.isNullOrBlank()) out.writeText(text)
                }
            }
            event = parser.next()
        }
    }

    /** Reads the text of a simple element like <hp:t> or <hp:param> and leaves the parser on its END_TAG. */
    private fun readText(parser: XmlPullParser): String {
        return try {
            val text = parser.nextText()
            text ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    private fun localName(name: String?): String {
        if (name == null) return ""
        val idx = name.indexOf(':')
        return if (idx >= 0) name.substring(idx + 1) else name
    }

    private fun attr(parser: XmlPullParser, name: String): String? {
        for (i in 0 until parser.attributeCount) {
            val attrName = localName(parser.getAttributeName(i))
            if (attrName.equals(name, ignoreCase = true)) {
                return parser.getAttributeValue(i)
            }
        }
        return null
    }

    private fun attrInt(parser: XmlPullParser, name: String): Int {
        return attr(parser, name)?.trim()?.toIntOrNull() ?: 0
    }

    private fun buildHtml(displayName: String, bodyHtml: String, links: List<DocLink>): String {
        val sb = StringBuilder()
        sb.append("<!DOCTYPE html>\n<html lang=\"ko\">\n<head>\n")
        sb.append("<meta charset=\"utf-8\">\n")
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, minimum-scale=0.5, maximum-scale=4.0, user-scalable=yes\">\n")
        sb.append("<style>\n")
        sb.append(
            """
            html, body { margin:0; padding:0; background:#FFFFFF; color:#111111; }
            body { font-family: "Noto Sans KR", "Malgun Gothic", "Apple SD Gothic Neo", sans-serif;
                   font-size: 22px; line-height: 1.75; word-break: keep-all; overflow-wrap: break-word; }
            .wrap { padding: 18px 16px 44px 16px; }
            .docname { font-size: 16px; color: #4A5058; border-bottom: 2px solid #C8CDD5;
                       padding-bottom: 10px; margin-bottom: 16px; }
            .quicklinks { background: #E8F0FE; border: 3px solid #0B57D0; border-radius: 18px;
                          padding: 14px 12px 10px 12px; margin: 0 0 22px 0; }
            .ql-title { font-size: 20px; font-weight: 700; color: #073E99; margin: 0 4px 8px 4px; }
            a.qlink { display: block; background: #0B57D0; color: #FFFFFF !important; text-decoration: none;
                      font-weight: 700; font-size: 20px; line-height: 1.45; padding: 15px 16px;
                      border-radius: 14px; margin: 9px 0; box-sizing: border-box; }
            a.inlink { color: #0B57D0 !important; text-decoration: underline; font-weight: 700; }
            p { margin: 0 0 0.7em 0; min-height: 1.15em; }
            p.cp { margin: 0 0 0.35em 0; min-height: 1.1em; }
            table { border-collapse: collapse; width: 100%; margin: 10px 0 18px 0;
                    font-size: 0.9em; line-height: 1.55; }
            td, th { border: 1.5px solid #444444; padding: 8px 10px; vertical-align: top; }
            hr.pagebreak { border: none; border-top: 2px dashed #9AA1AC; margin: 26px 0; }
            """.trimIndent()
        )
        sb.append("\n</style>\n</head>\n<body>\n<div class=\"wrap\">\n")
        sb.append("<div class=\"docname\">📄 ").append(escapeHtml(displayName)).append("</div>\n")

        val uniqueLinks = ArrayList<DocLink>()
        val seen = HashSet<String>()
        for (link in links) {
            val key = link.url.trimEnd('/').lowercase()
            if (seen.add(key)) uniqueLinks.add(link)
        }
        if (uniqueLinks.isNotEmpty()) {
            sb.append("<div class=\"quicklinks\">\n")
            sb.append("<div class=\"ql-title\">🔗 문서 속 링크 바로가기 (누르면 열려요)</div>\n")
            for (link in uniqueLinks) {
                val label = link.label.ifBlank { displayLabel(link.url) }
                sb.append("<a class=\"qlink\" href=\"")
                    .append(escapeAttr(link.url))
                    .append("\">🔗 ")
                    .append(escapeHtml(label))
                    .append("</a>\n")
            }
            sb.append("</div>\n")
        }

        sb.append("<div class=\"content\">\n")
        if (bodyHtml.isBlank()) {
            sb.append("<p>문서 내용이 없어요.</p>\n")
        } else {
            sb.append(bodyHtml)
        }
        sb.append("\n</div>\n</div>\n</body>\n</html>")
        return sb.toString()
    }

    internal fun sanitizeUrl(raw: String?): String? {
        var s = raw?.trim() ?: return null
        if (s.isEmpty()) return null
        // Strip surrounding quotes/brackets occasionally found in field parameters
        s = s.trim('"', '\'', '<', '>')
        if (s.startsWith("www.", ignoreCase = true)) s = "https://$s"
        val lower = s.lowercase()
        return when {
            lower.startsWith("https://") -> s
            lower.startsWith("http://") -> s
            lower.startsWith("mailto:") -> s
            lower.startsWith("tel:") -> s
            else -> null
        }
    }

    private fun displayLabel(url: String): String {
        val trimmed = url.removePrefix("https://").removePrefix("http://").trimEnd('/')
        return if (trimmed.length > 70) trimmed.take(67) + "…" else trimmed
    }

    private fun escapeHtml(text: String): String {
        val sb = StringBuilder(text.length + 16)
        for (ch in text) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun escapeAttr(text: String): String = escapeHtml(text)

    private fun stripTags(html: String): String {
        return html.replace(Regex("<[^>]*>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private class FieldBuf {
        val sb = StringBuilder()
        var url: String? = null
    }

    private class LinkCapture(val url: String?) {
        val text = StringBuilder()
    }

    private class HtmlWriter {
        val body = StringBuilder()
        val links = ArrayList<DocLink>()
        private val fieldStack = ArrayDeque<FieldBuf>()
        private val linkStack = ArrayDeque<LinkCapture>()
        private val linkSeen = HashSet<String>()
        var inTableCell = 0
        var hasText = false

        fun writeText(text: String) {
            if (text.isEmpty()) return
            val escaped = escapeHtml(text)
            if (text.isNotBlank()) hasText = true
            val field = fieldStack.lastOrNull()
            if (field != null) {
                field.sb.append(escaped)
            } else {
                body.append(escaped)
                linkStack.lastOrNull()?.text?.append(text)
            }
        }

        fun writeMarkup(html: String) {
            val field = fieldStack.lastOrNull()
            if (field != null) field.sb.append(html) else body.append(html)
        }

        fun startHyperlink(rawUrl: String?) {
            val url = sanitizeUrl(rawUrl)
            if (url != null) {
                writeMarkup("<a class=\"inlink\" href=\"${escapeAttr(url)}\">")
            }
            linkStack.addLast(LinkCapture(url))
        }

        fun endHyperlink() {
            val cap = linkStack.removeLastOrNull() ?: return
            val url = cap.url ?: return
            writeMarkup("</a>")
            val label = cap.text.toString().trim().ifBlank { displayLabel(url) }
            addLink(url, label)
        }

        fun startField() {
            fieldStack.addLast(FieldBuf())
        }

        fun onFieldParam(name: String, value: String) {
            val field = fieldStack.lastOrNull() ?: return
            val key = name.lowercase()
            if (field.url == null &&
                (key.contains("url") || key.contains("path") || key.contains("href") ||
                    key.contains("command") || key.contains("link"))
            ) {
                val candidate = URL_IN_PARAM.find(value)?.value ?: value
                val sanitized = sanitizeUrl(candidate)
                if (sanitized != null) field.url = sanitized
            }
        }

        fun endField() {
            val field = fieldStack.removeLastOrNull() ?: return
            val url = field.url
            if (url == null) {
                writeMarkup(field.sb.toString())
                return
            }
            val inner = field.sb.toString()
            writeMarkup("<a class=\"inlink\" href=\"${escapeAttr(url)}\">")
            if (inner.isBlank()) {
                writeText(displayLabel(url))
            } else {
                writeMarkup(inner)
            }
            writeMarkup("</a>")
            val label = stripTags(inner).ifBlank { displayLabel(url) }
            addLink(url, label)
        }

        private fun addLink(url: String, label: String) {
            val key = url.trimEnd('/').lowercase()
            if (linkSeen.add(key)) {
                links.add(DocLink(url = url, label = label))
            }
        }
    }
}
