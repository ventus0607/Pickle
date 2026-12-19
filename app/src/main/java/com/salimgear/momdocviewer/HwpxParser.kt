package com.salimgear.momdocviewer

import android.content.Context
import android.net.Uri
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Converts a HWPX (Hancom Office Writer XML zip package) document into the shared A4 HTML page
 * from [DocHtml].
 *
 * v1.2 reads the document's own style tables from `Contents/header.xml`:
 *  - charPr  : font size (height/100 pt), text colour, highlight (shadeColor), bold, italic,
 *              underline, strike-through
 *  - paraPr  : alignment, line spacing, before/after spacing, left margin / indent
 *  - borderFill : cell borders (type / width / colour) and cell background colour
 * and renders:
 *  - tables with colSpan/rowSpan, column widths from cellSz, cell margins, vertical alignment
 *  - inline pictures (`<hp:pic>`) from the BinData folder embedded via the `Contents/content.hpf` manifest
 *  - hyperlinks (`<hp:hyperlink>` and HYPERLINK fields) plus plain-text URLs inline as blue
 *    underlined anchors
 *
 * The XML is parsed with the platform DOM parser (available on Android and the host JVM) so
 * [parseZip] can be unit tested without an Android device.
 */
object HwpxParser {

    data class Result(val html: String, val links: List<DocLink>, val hasContent: Boolean)

    private val SECTION_REGEX = Regex("""contents/section(\d+)\.xml""", RegexOption.IGNORE_CASE)
    private val URL_IN_PARAM = Regex("""(?i)(?:https?://|www\.|mailto:|tel:)[^\s"'<>]+""")
    private const val MAX_XML_BYTES = 40 * 1024 * 1024
    private const val MAX_BIN_BYTES = 16 * 1024 * 1024

    fun parse(context: Context, uri: Uri, displayName: String): Result {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("파일을 열 수 없어요")
        return input.use { parseZip(it, displayName) }
    }

    /** Pure-JVM entry point: parses the HWPX zip bytes. */
    fun parseZip(input: InputStream, displayName: String): Result {
        val entries = LinkedHashMap<String, ByteArray>()
        val order = ArrayList<String>()
        ZipInputStream(BufferedInputStream(input)).use { zis ->
            var entry = zis.nextEntry
            var guard = 0
            while (entry != null && guard < 5000) {
                guard++
                val name = (entry.name ?: "").replace('\\', '/').trimStart('/')
                if (!entry.isDirectory) {
                    val lower = name.lowercase()
                    val wanted = lower == "contents/header.xml" || lower == "contents/content.hpf" ||
                        SECTION_REGEX.matches(lower) || lower.startsWith("bindata/")
                    if (wanted) {
                        val limit = if (lower.startsWith("bindata/")) MAX_BIN_BYTES else MAX_XML_BYTES
                        val bytes = readLimited(zis, limit)
                        if (bytes != null) {
                            entries[lower] = bytes
                            order.add(lower)
                        }
                    }
                }
                entry = zis.nextEntry
            }
        }

        val parser = SectionParser(entries)

        val headerBytes = entries["contents/header.xml"]
        parser.readHeader(parseXml(headerBytes))
        parser.readManifest(parseXml(entries["contents/content.hpf"]))

        val sections = order.filter { SECTION_REGEX.matches(it) }
            .sortedBy { SECTION_REGEX.find(it)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0 }

        val body = StringBuilder()
        for (key in sections) {
            val doc = parseXml(entries[key]) ?: continue
            try {
                parser.renderSection(doc.documentElement, body)
            } catch (_: Throwable) {
                // Keep going with the other sections.
            }
        }

        val bodyHtml = body.toString()
        val html = DocHtml.build(bodyHtml, parser.pageMargins ?: DocHtml.PageMargins.DEFAULT)
        val hasContent = parser.hasText || bodyHtml.contains("<table") || bodyHtml.contains("<img") ||
            parser.links.isNotEmpty()
        return Result(html = html, links = parser.links, hasContent = hasContent)
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray? {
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

    private fun parseXml(bytes: ByteArray?): Document? {
        if (bytes == null || bytes.isEmpty()) return null
        return try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = false
            try { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) } catch (_: Throwable) {}
            try { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) } catch (_: Throwable) {}
            try { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) } catch (_: Throwable) {}
            factory.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        } catch (_: Throwable) {
            null
        }
    }

    private fun localName(node: Node?): String {
        val name = node?.nodeName ?: return ""
        val i = name.indexOf(':')
        return if (i >= 0) name.substring(i + 1) else name
    }

    private fun childElements(el: Element): List<Element> {
        val out = ArrayList<Element>()
        var n = el.firstChild
        while (n != null) {
            if (n.nodeType == Node.ELEMENT_NODE) out.add(n as Element)
            n = n.nextSibling
        }
        return out
    }

    private fun attr(el: Element, name: String): String? {
        val v = el.getAttribute(name)
        return if (v == null || v.isEmpty()) null else v
    }

    private fun attrInt(el: Element, name: String, def: Int = 0): Int =
        attr(el, name)?.trim()?.toIntOrNull() ?: def

    private fun attrLong(el: Element, name: String, def: Long = 0L): Long =
        attr(el, name)?.trim()?.toLongOrNull() ?: def

    private fun hexOrNull(raw: String?): String? {
        val v = raw?.trim() ?: return null
        if (!v.startsWith("#") || v.length != 7) return null
        return v.uppercase(Locale.US)
    }

    // ---------------------------------------------------------------------------------------
    // Style tables
    // ---------------------------------------------------------------------------------------

    private data class BorderSide(val css: String)

    private class BorderFillDef(val borders: Map<String, String>, val fill: String?)

    private class FieldState(val url: String?) {
        val pieces = ArrayList<DocHtml.Piece>()
    }

    private class SectionParser(private val entries: Map<String, ByteArray>) {
        private val charStyles = HashMap<String, DocHtml.CharStyle>()
        private val paraStyles = HashMap<String, DocHtml.ParaStyle>()
        private val borderFills = HashMap<String, BorderFillDef>()
        private val manifest = HashMap<String, Pair<String, String?>>() // id -> (href, mediaType)

        val links = ArrayList<DocLink>()
        private val linkSeen = HashSet<String>()
        var hasText = false
        var pageMargins: DocHtml.PageMargins? = null

        private fun addLink(url: String, label: String) {
            val key = url.trimEnd('/').lowercase()
            if (linkSeen.add(key)) links.add(DocLink(url, label.ifBlank { DocHtml.displayLabel(url) }))
        }

        private fun charStyle(id: String): DocHtml.CharStyle = charStyles[id] ?: DocHtml.CharStyle()

        private fun paraStyle(id: String): DocHtml.ParaStyle = paraStyles[id] ?: DocHtml.ParaStyle()

        // ---- header.xml -------------------------------------------------------------------

        fun readHeader(doc: Document?) {
            val root = doc?.documentElement ?: return
            val all = root.getElementsByTagName("*")
            for (i in 0 until all.length) {
                val el = all.item(i) as? Element ?: continue
                when (localName(el)) {
                    "charPr" -> {
                        val id = attr(el, "id") ?: continue
                        charStyles[id] = parseCharPr(el)
                    }
                    "paraPr" -> {
                        val id = attr(el, "id") ?: continue
                        paraStyles[id] = parseParaPr(el)
                    }
                    "borderFill" -> {
                        val id = attr(el, "id") ?: continue
                        borderFills[id] = parseBorderFill(el)
                    }
                }
            }
        }

        private fun parseCharPr(el: Element): DocHtml.CharStyle {
            val height = attr(el, "height")?.toFloatOrNull() ?: 1000f
            val color = hexOrNull(attr(el, "textColor"))
            val shadeRaw = attr(el, "shadeColor")
            val shade = hexOrNull(shadeRaw)?.takeIf { it != "#FFFFFF" }
            var bold = false
            var italic = false
            var underline = false
            var strike = false
            for (c in childElements(el)) {
                when (localName(c)) {
                    "bold" -> bold = true
                    "italic" -> italic = true
                    "underline" -> {
                        val type = attr(c, "type")?.uppercase(Locale.US)
                        underline = type != null && type != "NONE"
                    }
                    "strikeout" -> {
                        val shape = attr(c, "shape")?.uppercase(Locale.US)
                        val type = attr(c, "type")?.uppercase(Locale.US)
                        strike = (shape != null && shape != "NONE") || (type != null && type != "NONE")
                    }
                }
            }
            return DocHtml.CharStyle(
                fontSizePt = if (height > 0f) height / 100f else DocHtml.DEFAULT_FONT_PT,
                color = color,
                bold = bold,
                italic = italic,
                underline = underline,
                strike = strike,
                background = shade
            )
        }

        private fun parseParaPr(el: Element): DocHtml.ParaStyle {
            var align: String? = null
            var lineHeight: String? = null
            var marginTop = 0f
            var marginBottom = 0f
            var leftMargin = 0f
            var indent = 0f

            val all = el.getElementsByTagName("*")
            for (i in 0 until all.length) {
                val c = all.item(i) as? Element ?: continue
                when (localName(c)) {
                    "align" -> if (align == null) {
                        align = when (attr(c, "horizontal")?.uppercase(Locale.US)) {
                            "CENTER" -> "center"
                            "RIGHT" -> "right"
                            "JUSTIFY" -> "justify"
                            "DISTRIBUTE" -> "justify"
                            "LEFT" -> "left"
                            else -> null
                        }
                    }
                    "lineSpacing" -> if (lineHeight == null) {
                        val type = attr(c, "type")?.uppercase(Locale.US)
                        val value = attr(c, "value")?.toFloatOrNull() ?: 0f
                        lineHeight = when {
                            type == "PERCENT" && value in 60f..400f -> "${value.toInt()}%"
                            type == "FIXED" && value > 0f -> DocHtml.px(value / 75f)
                            else -> null
                        }
                    }
                    "margin" -> {
                        for (m in childElements(c)) {
                            val v = attr(m, "value")?.toFloatOrNull() ?: continue
                            when (localName(m)) {
                                "prev" -> marginTop = (v / 75f).coerceIn(0f, 120f)
                                "next" -> marginBottom = (v / 75f).coerceIn(0f, 120f)
                                "left" -> leftMargin = (v / 75f).coerceIn(0f, 250f)
                                "intent" -> indent = (v / 75f).coerceIn(-200f, 200f)
                            }
                        }
                    }
                }
            }
            return DocHtml.ParaStyle(
                align = align,
                lineHeight = lineHeight,
                marginTopPx = marginTop,
                marginBottomPx = marginBottom,
                leftMarginPx = leftMargin,
                indentPx = indent
            )
        }

        private fun parseBorderFill(el: Element): BorderFillDef {
            val borders = HashMap<String, String>()
            var fill: String? = null
            for (c in childElements(el)) {
                val side = when (localName(c)) {
                    "leftBorder" -> "left"
                    "rightBorder" -> "right"
                    "topBorder" -> "top"
                    "bottomBorder" -> "bottom"
                    else -> null
                }
                if (side != null) {
                    borders[side] = borderCss(c)
                    continue
                }
                if (localName(c) == "fillBrush") {
                    val all = c.getElementsByTagName("*")
                    for (i in 0 until all.length) {
                        val b = all.item(i) as? Element ?: continue
                        if (localName(b) == "winBrush") {
                            val face = hexOrNull(attr(b, "faceColor"))
                            if (face != null && face != "#FFFFFF") fill = face
                        }
                    }
                }
            }
            return BorderFillDef(borders, fill)
        }

        private fun borderCss(el: Element): String {
            val type = attr(el, "type")?.uppercase(Locale.US) ?: "NONE"
            if (type == "NONE") return "none"
            val style = when (type) {
                "DOUBLE", "THIN_THICK", "THICK_THIN", "THIN_THICK_THIN" -> "double"
                "DASH", "LONG_DASH", "DASH_DOT", "DASH_DOT_DOT" -> "dashed"
                "DOT", "CIRCLE_DOT" -> "dotted"
                else -> "solid"
            }
            val mm = attr(el, "width")?.substringBefore("mm")?.trim()?.toFloatOrNull() ?: 0.12f
            var px = (mm * 96f / 25.4f).coerceIn(0.5f, 4f)
            if (style == "double") px = (px * 2f).coerceIn(2f, 5f)
            val color = hexOrNull(attr(el, "color")) ?: "#000000"
            return DocHtml.px(px) + " " + style + " " + color
        }

        // ---- content.hpf manifest ---------------------------------------------------------

        fun readManifest(doc: Document?) {
            val root = doc?.documentElement ?: return
            val all = root.getElementsByTagName("*")
            for (i in 0 until all.length) {
                val el = all.item(i) as? Element ?: continue
                if (localName(el) == "item") {
                    val id = attr(el, "id") ?: continue
                    val href = attr(el, "href") ?: continue
                    manifest[id] = Pair(href.trimStart('/'), attr(el, "media-type"))
                }
            }
        }

        private fun imageDataUri(binaryItemIDRef: String?): String? {
            if (binaryItemIDRef.isNullOrBlank()) return null
            val entry = manifest[binaryItemIDRef]
            val href = entry?.first ?: "BinData/$binaryItemIDRef"
            val bytes = entries[href.lowercase()] ?: entries["bindata/${href.substringAfterLast('/')}".lowercase()]
                ?: return null
            if (bytes.isEmpty()) return null
            val mime = entry?.second?.takeIf { it.startsWith("image/") } ?: when (href.substringAfterLast('.', "").lowercase()) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "bmp" -> "image/bmp"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                else -> return null
            }
            return "data:$mime;base64," + DocHtml.base64(bytes)
        }

        // ---- section0.xml -----------------------------------------------------------------

        fun renderSection(root: Element?, out: StringBuilder) {
            if (root == null) return
            readPageMargins(root)
            var emitted = false
            for (p in childElements(root)) {
                if (localName(p) == "p") {
                    // v2.0.0: 문단의 pageBreak="1" 을 A4 카드 구분선으로 옮겨 실제 쪽 나눔을 살린다.
                    val pageBreak = attr(p, "pageBreak") == "1"
                    val html = renderParagraph(p, inCell = false)
                    if (emitted && pageBreak) out.append("<hr class=\"pagebreak\">\n")
                    out.append(html)
                    if (html.isNotBlank()) emitted = true
                }
            }
        }

        private fun readPageMargins(root: Element) {
            if (pageMargins != null) return
            val all = root.getElementsByTagName("*")
            for (i in 0 until all.length) {
                val el = all.item(i) as? Element ?: continue
                if (localName(el) == "pagePr") {
                    for (c in childElements(el)) {
                        if (localName(c) == "margin") {
                            val m = DocHtml.PageMargins.fromHwpUnit(
                                attrLong(c, "left"), attrLong(c, "right"),
                                attrLong(c, "top"), attrLong(c, "bottom")
                            )
                            if (m != null) pageMargins = m
                            return
                        }
                    }
                }
            }
        }

        private fun renderParagraph(p: Element, inCell: Boolean): String {
            val para = paraStyle(attr(p, "paraPrIDRef") ?: "0")
            val sb = StringBuilder()
            val pieces = ArrayList<DocHtml.Piece>()
            val fieldStack = ArrayDeque<FieldState>()
            var hasVisual = false
            var hasMeta = false

            fun collectLinks(list: List<DocHtml.Piece>) {
                for (piece in DocHtml.mergePieces(list)) {
                    if (piece is DocHtml.Piece.Text) {
                        if (piece.href != null) {
                            DocHtml.sanitizeUrl(piece.href)?.let { addLink(it, piece.text.trim()) }
                        } else {
                            for (u in DocHtml.findUrlsInText(piece.text)) {
                                val url = DocHtml.sanitizeUrl(u) ?: continue
                                addLink(url, u)
                            }
                        }
                    }
                }
            }

            fun flush() {
                if (pieces.isEmpty()) return
                val list = pieces.toList()
                collectLinks(list)
                sb.append(DocHtml.renderParagraph(list, para, inCell))
                pieces.clear()
            }

            fun activeHref(override: String?): String? =
                override ?: fieldStack.lastOrNull()?.url

            fun addText(text: String, style: DocHtml.CharStyle, href: String?) {
                if (text.isEmpty()) return
                if (text.isNotBlank()) hasText = true
                val piece = DocHtml.Piece.Text(text, style, href)
                val field = fieldStack.lastOrNull()
                if (field != null && href == field.url) field.pieces.add(piece) else pieces.add(piece)
            }

            fun addBreak() {
                val field = fieldStack.lastOrNull()
                if (field != null) field.pieces.add(DocHtml.Piece.Break) else pieces.add(DocHtml.Piece.Break)
            }

            fun addRaw(html: String) {
                val field = fieldStack.lastOrNull()
                if (field != null) field.pieces.add(DocHtml.Piece.Raw(html)) else pieces.add(DocHtml.Piece.Raw(html))
            }

            fun beginField(el: Element) {
                var url: String? = null
                val all = el.getElementsByTagName("*")
                for (i in 0 until all.length) {
                    val c = all.item(i) as? Element ?: continue
                    val ln = localName(c).lowercase()
                    if (ln == "stringparam" || ln == "param" || ln == "integerparam") {
                        val name = (attr(c, "name") ?: "").lowercase()
                        val value = c.textContent ?: continue
                        if (url == null && (name.contains("path") || name.contains("url") ||
                                name.contains("href") || name.contains("command") || name.contains("link"))
                        ) {
                            val candidate = URL_IN_PARAM.find(value)?.value ?: value
                            url = DocHtml.sanitizeUrl(candidate)
                        }
                    }
                }
                fieldStack.addLast(FieldState(url))
            }

            fun endField() {
                val field = fieldStack.removeLastOrNull() ?: return
                if (field.url == null) {
                    pieces.addAll(field.pieces)
                } else {
                    for (piece in field.pieces) {
                        pieces.add(
                            if (piece is DocHtml.Piece.Text) piece.copy(href = piece.href ?: field.url)
                            else piece
                        )
                    }
                }
            }

            var walkHyperlinkVar: (Element, DocHtml.CharStyle, String?) -> Unit = { _, _, _ -> }
            var walkRunVar: (Element, DocHtml.CharStyle, String?) -> Unit = { _, _, _ -> }

            fun walkRunImpl(el: Element, style: DocHtml.CharStyle, overrideHref: String?) {
                for (c in childElements(el)) {
                    when (localName(c)) {
                        "t" -> addText(c.textContent ?: "", style, activeHref(overrideHref))
                        "tab" -> addText("\u00A0\u00A0\u00A0\u00A0", style, activeHref(overrideHref))
                        "lineBreak", "br" -> addBreak()
                        "pic" -> {
                            val html = imageHtml(c)
                            if (html != null) {
                                addRaw(html)
                                hasVisual = true
                            }
                        }
                        "tbl" -> {
                            flush()
                            sb.append(renderTable(c))
                            hasVisual = true
                        }
                        "hyperlink" -> {
                            val u = DocHtml.sanitizeUrl(attr(c, "url") ?: attr(c, "href"))
                            walkHyperlinkVar(c, style, u ?: activeHref(overrideHref))
                        }
                        "run" -> {
                            val s = charStyle(attr(c, "charPrIDRef") ?: "")
                            walkRunVar(c, s, overrideHref)
                        }
                        "ctrl" -> {
                            for (cc in childElements(c)) {
                                when (localName(cc)) {
                                    "fieldBegin" -> beginField(cc)
                                    "fieldEnd" -> endField()
                                    "secPr", "colPr", "header", "footer" -> hasMeta = true
                                    else -> {}
                                }
                            }
                        }
                        "fieldBegin" -> beginField(c)
                        "fieldEnd" -> endField()
                        "secPr" -> hasMeta = true
                        "p" -> {
                            // Rare nested paragraph inside a run: render as a sibling paragraph.
                            flush()
                            sb.append(renderParagraph(c, inCell))
                        }
                        "linesegarray", "lineseg", "parameters" -> {}
                        else -> {
                            // Other inline objects without text; ignore.
                        }
                    }
                }
            }

            fun walkHyperlinkImpl(el: Element, style: DocHtml.CharStyle, href: String?) {
                val kids = childElements(el)
                if (kids.isEmpty()) {
                    addText(el.textContent ?: "", style, href)
                    return
                }
                for (c in kids) {
                    when (localName(c)) {
                        "run" -> walkRunVar(c, charStyle(attr(c, "charPrIDRef") ?: ""), href)
                        "t" -> addText(c.textContent ?: "", style, href)
                        "tab" -> addText("\u00A0\u00A0\u00A0\u00A0", style, href)
                        else -> walkHyperlinkVar(c, style, href)
                    }
                }
            }

            walkRunVar = { el, style, overrideHref -> walkRunImpl(el, style, overrideHref) }
            walkHyperlinkVar = { el, style, href -> walkHyperlinkImpl(el, style, href) }

            for (c in childElements(p)) {
                when (localName(c)) {
                    "run" -> walkRunImpl(c, charStyle(attr(c, "charPrIDRef") ?: ""), null)
                    "linesegarray" -> {}
                    "tbl" -> {
                        flush()
                        sb.append(renderTable(c))
                        hasVisual = true
                    }
                    else -> {}
                }
            }

            flush()

            if (!hasVisual && !hasMeta && sb.isEmpty()) {
                val style = para.css()
                val cls = if (inCell) " class=\"cp\"" else ""
                val css = if (style.isEmpty()) "" else " style=\"$style\""
                sb.append("<p$cls$css>&nbsp;</p>\n")
            }
            return sb.toString()
        }

        // ---- tables -----------------------------------------------------------------------

        private fun renderTable(tbl: Element): String {
            val sb = StringBuilder()
            val tableBf = attr(tbl, "borderFillIDRef")
            val rows = childElements(tbl).filter { localName(it) == "tr" }
            val tcList = ArrayList<Element>()
            for (tr in rows) for (tc in childElements(tr)) if (localName(tc) == "tc") tcList.add(tc)

            val colCnt = attrInt(tbl, "colCnt", 0).let { if (it > 0) it else maxCols(tcList) }
            val widths = LongArray(colCnt)
            for (tc in tcList) {
                val addr = childElements(tc).firstOrNull { localName(it) == "cellAddr" }
                val span = childElements(tc).firstOrNull { localName(it) == "cellSpan" }
                val sz = childElements(tc).firstOrNull { localName(it) == "cellSz" }
                val col = if (addr != null) attrInt(addr, "colAddr", -1) else -1
                val colSpan = if (span != null) attrInt(span, "colSpan", 1) else 1
                val w = if (sz != null) attrLong(sz, "width", 0L) else 0L
                if (col in 0 until colCnt && colSpan <= 1 && w > 0 && widths[col] == 0L) widths[col] = w
            }
            val haveAll = colCnt > 0 && widths.all { it > 0L }
            val total = widths.sum()

            if (haveAll && total > 0) {
                sb.append("<table class=\"fixed\"><colgroup>")
                for (w in widths) {
                    sb.append("<col style=\"width:")
                        .append(String.format(Locale.US, "%.2f", w * 100.0 / total)).append("%\">")
                }
                sb.append("</colgroup>\n")
            } else {
                sb.append("<table>\n")
            }

            for (tr in rows) {
                sb.append("<tr>")
                for (tc in childElements(tr)) {
                    if (localName(tc) == "tc") sb.append(renderCell(tc, tableBf))
                }
                sb.append("</tr>\n")
            }
            sb.append("</table>\n")
            return sb.toString()
        }

        private fun maxCols(cells: List<Element>): Int {
            var max = 0
            for (tc in cells) {
                val addr = childElements(tc).firstOrNull { localName(it) == "cellAddr" }
                val span = childElements(tc).firstOrNull { localName(it) == "cellSpan" }
                val col = if (addr != null) attrInt(addr, "colAddr", 0) else 0
                val cs = if (span != null) attrInt(span, "colSpan", 1).coerceAtLeast(1) else 1
                if (col + cs > max) max = col + cs
            }
            return max
        }

        private fun renderCell(tc: Element, tableBf: String?): String {
            val sb = StringBuilder()
            val attrs = StringBuilder()
            val style = StringBuilder()

            val kids = childElements(tc)
            val span = kids.firstOrNull { localName(it) == "cellSpan" }
            val colSpan = if (span != null) attrInt(span, "colSpan", 1) else 1
            val rowSpan = if (span != null) attrInt(span, "rowSpan", 1) else 1
            if (colSpan > 1) attrs.append(" colspan=\"").append(colSpan).append('"')
            if (rowSpan > 1) attrs.append(" rowspan=\"").append(rowSpan).append('"')

            val bfId = attr(tc, "borderFillIDRef") ?: tableBf
            val bf = bfId?.let { borderFills[it] }
            if (bf != null) {
                for (side in listOf("top", "right", "bottom", "left")) {
                    val v = bf.borders[side] ?: continue
                    style.append("border-").append(side).append(':').append(v).append(';')
                }
                if (bf.fill != null) style.append("background-color:").append(bf.fill).append(';')
            }

            val margin = kids.firstOrNull { localName(it) == "cellMargin" }
            if (margin != null) {
                val l = (attrLong(margin, "left") / 75f).coerceIn(0f, 24f)
                val r = (attrLong(margin, "right") / 75f).coerceIn(0f, 24f)
                val t = (attrLong(margin, "top") / 75f).coerceIn(0f, 24f)
                val b = (attrLong(margin, "bottom") / 75f).coerceIn(0f, 24f)
                if (l > 0.4f || r > 0.4f || t > 0.4f || b > 0.4f) {
                    style.append("padding:").append(DocHtml.px(t)).append(' ').append(DocHtml.px(r))
                        .append(' ').append(DocHtml.px(b)).append(' ').append(DocHtml.px(l)).append(';')
                }
            }

            val subList = kids.firstOrNull { localName(it) == "subList" }
            if (subList != null) {
                when (attr(subList, "vertAlign")?.uppercase(Locale.US)) {
                    "TOP" -> style.append("vertical-align:top;")
                    "CENTER" -> style.append("vertical-align:middle;")
                    "BOTTOM" -> style.append("vertical-align:bottom;")
                    else -> {}
                }
            }

            sb.append("<td").append(attrs)
            if (style.isNotEmpty()) sb.append(" style=\"").append(style).append('"')
            sb.append('>')

            var wrote = false
            if (subList != null) {
                for (p in childElements(subList)) {
                    if (localName(p) == "p") {
                        sb.append(renderParagraph(p, inCell = true))
                        wrote = true
                    }
                }
            }
            if (!wrote) sb.append("&nbsp;")
            sb.append("</td>")
            return sb.toString()
        }

        // ---- pictures ---------------------------------------------------------------------

        private fun imageHtml(pic: Element): String? {
            var ref: String? = null
            var width = 0L
            var height = 0L
            var orgWidth = 0L
            val all = pic.getElementsByTagName("*")
            for (i in 0 until all.length) {
                val el = all.item(i) as? Element ?: continue
                when (localName(el)) {
                    "img" -> if (ref == null) {
                        val r = attr(el, "binaryItemIDRef")
                        if (!r.isNullOrBlank()) ref = r
                    }
                    "sz" -> if (width <= 0L) {
                        width = attrLong(el, "width", 0L)
                        height = attrLong(el, "height", 0L)
                    }
                    "orgSz" -> if (orgWidth <= 0L) orgWidth = attrLong(el, "width", 0L)
                }
            }
            val uri = imageDataUri(ref) ?: return null
            val wUnits = if (width > 0L) width else orgWidth
            val style = if (wUnits > 0L) " style=\"width:" + DocHtml.px(wUnits / 75f) + "\"" else ""
            return "<img class=\"pic\" src=\"$uri\"$style alt=\"\">"
        }
    }
}
