package com.salimgear.momdocviewer

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Converts a Word document (`.docx`, OOXML) into the shared A4 HTML page from [DocHtml].
 *
 * Supported: headings, paragraph alignment / spacing / indentation, bold / italic / underline /
 * strike-through / text colour / highlight / font size, bullet and numbered lists, tables with
 * merged cells and column widths, hyperlinks (`w:hyperlink`, `HYPERLINK` fields) and inline
 * pictures (embedded as data URIs so they render offline).
 *
 * `.doc` (Word 97 binary) is a different container and is not supported; the viewer explains how
 * to re-save it as `.docx` or PDF.
 */
object DocxParser {

    data class Result(val html: String, val hasContent: Boolean)

    private const val MAX_IMAGE_BYTES = 8 * 1024 * 1024

    fun toHtml(file: File, displayName: String): Result {
        ZipFile(file).use { zip ->
            val documentEntry = zip.getEntry("word/document.xml")
                ?: throw IllegalArgumentException("Word 문서 구조가 아니에요")
            val rels = readRels(zip)
            val styles = readStyles(zip)
            val numbering = readNumbering(zip)
            val media = HashMap<String, String>()

            val doc = zip.getInputStream(documentEntry).use { parseXml(it) }
                ?: throw IllegalArgumentException("Word 문서를 읽지 못했어요")
            val body = doc.documentElement?.let { childElement(it, "body") } ?: return Result("", false)

            val renderer = Renderer(zip, rels, styles, numbering, media)
            val html = StringBuilder(16 * 1024)
            renderer.renderBlocks(body, html, inCell = false, depth = 0)
            val bodyHtml = html.toString()
            val hasText = bodyHtml.contains("<p") || bodyHtml.contains("<table")
            return Result(DocHtml.build(bodyHtml), hasText)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Relationships / styles / numbering
    // ---------------------------------------------------------------------------------------

    private fun readRels(zip: ZipFile): Map<String, String> {
        val entry = zip.getEntry("word/_rels/document.xml.rels") ?: return emptyMap()
        val doc = zip.getInputStream(entry).use { parseXml(it) } ?: return emptyMap()
        val out = HashMap<String, String>()
        val nodes = doc.documentElement?.getElementsByTagNameNS("*", "Relationship") ?: return out
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val id = el.getAttribute("Id")
            val target = el.getAttribute("Target")
            if (id.isNotEmpty() && target.isNotEmpty()) out[id] = target
        }
        return out
    }

    data class StyleInfo(
        val name: String,
        val basedOn: String?,
        val sizePt: Float?,
        val bold: Boolean,
        val color: String?,
        val numId: String? = null
    )

    private fun readStyles(zip: ZipFile): Map<String, StyleInfo> {
        val entry = zip.getEntry("word/styles.xml") ?: return emptyMap()
        val doc = zip.getInputStream(entry).use { parseXml(it) } ?: return emptyMap()
        val out = HashMap<String, StyleInfo>()
        val nodes = doc.documentElement?.getElementsByTagNameNS("*", "style") ?: return out
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val id = el.getAttribute("w:styleId").ifBlank { el.getAttribute("styleId") }
            if (id.isEmpty()) continue
            val name = childElement(el, "name")?.let {
                it.getAttribute("w:val").ifBlank { it.getAttribute("val") }
            } ?: id
            val basedOn = childElement(el, "basedOn")?.let {
                it.getAttribute("w:val").ifBlank { it.getAttribute("val") }
            }?.takeIf { it.isNotEmpty() }
            val rPr = childElement(el, "rPr")
            val sizePt = rPr?.let { childElement(it, "sz") }?.let {
                (it.getAttribute("w:val").ifBlank { it.getAttribute("val") })
                    .toFloatOrNull()?.div(2f)
            }
            val bold = rPr?.let { childElement(it, "b") }?.let { onOff(it) } ?: false
            val color = rPr?.let { childElement(it, "color") }?.let { colorOf(it) }
            // List numbering of Word's built-in styles ("List Bullet") lives on the style, not
            // on the paragraph, so it has to be read here.
            val numId = childElement(el, "pPr")
                ?.let { childElement(it, "numPr") }
                ?.let { childElement(it, "numId") }
                ?.let { it.getAttribute("w:val").ifBlank { it.getAttribute("val") } }
                ?.takeIf { it.isNotEmpty() }
            out[id] = StyleInfo(name, basedOn, sizePt, bold, color, numId)
        }
        return out
    }

    private fun readNumbering(zip: ZipFile): Map<String, Boolean> {
        // numId -> true when the first level uses bullets.
        val entry = zip.getEntry("word/numbering.xml") ?: return emptyMap()
        val doc = zip.getInputStream(entry).use { parseXml(it) } ?: return emptyMap()
        val out = HashMap<String, Boolean>()
        val nums = doc.documentElement?.getElementsByTagNameNS("*", "num") ?: return out
        val abstractFormats = HashMap<String, Boolean>()
        val abstracts = doc.documentElement?.getElementsByTagNameNS("*", "abstractNum") ?: return out
        for (i in 0 until abstracts.length) {
            val el = abstracts.item(i) as? Element ?: continue
            val id = el.getAttribute("w:abstractNumId").ifBlank { el.getAttribute("abstractNumId") }
            val lvl = childElement(el, "lvl")
            val fmt = lvl?.let { childElement(it, "numFmt") }?.let {
                it.getAttribute("w:val").ifBlank { it.getAttribute("val") }
            }
            if (id.isNotEmpty()) abstractFormats[id] = fmt == "bullet"
        }
        for (i in 0 until nums.length) {
            val el = nums.item(i) as? Element ?: continue
            val numId = el.getAttribute("w:numId").ifBlank { el.getAttribute("numId") }
            val abstractId = childElement(el, "abstractNumId")?.let {
                it.getAttribute("w:val").ifBlank { it.getAttribute("val") }
            }
            if (numId.isNotEmpty()) out[numId] = abstractFormats[abstractId] ?: true
        }
        return out
    }

    // ---------------------------------------------------------------------------------------
    // Rendering
    // ---------------------------------------------------------------------------------------

    private class Renderer(
        private val zip: ZipFile,
        private val rels: Map<String, String>,
        private val styles: Map<String, StyleInfo>,
        private val numbering: Map<String, Boolean>,
        private val media: HashMap<String, String>
    ) {
        private val counters = HashMap<String, Int>()

        fun renderBlocks(parent: Element, out: StringBuilder, inCell: Boolean, depth: Int) {
            var node = parent.firstChild
            while (node != null) {
                if (node is Element) {
                    when (node.localNameOrTag()) {
                        "p" -> out.append(renderParagraph(node, inCell))
                        "tbl" -> if (depth < 3) out.append(renderTable(node, depth)) else renderBlocks(node, out, inCell, depth + 1)
                        "sdt" -> childElement(node, "sdtContent")?.let { renderBlocks(it, out, inCell, depth) }
                        "tr", "tc" -> renderBlocks(node, out, inCell, depth)
                    }
                }
                node = node.nextSibling
            }
        }

        private fun renderParagraph(p: Element, inCell: Boolean): String {
            val pPr = childElement(p, "pPr")
            val styleId = pPr?.let { childElement(it, "pStyle") }?.let {
                it.getAttribute("w:val").ifBlank { it.getAttribute("val") }
            }
            val styleInfo = styleId?.let { lookupStyle(it) }
            val headingLevel = headingLevel(styleId, styleInfo)

            var align: String? = null
            var marginTopPx = 0f
            var marginBottomPx = 0f
            var leftMarginPx = 0f
            var indentPx = 0f
            var lineHeight: String? = null
            var listPrefix = ""

            if (pPr != null) {
                childElement(pPr, "jc")?.let {
                    align = when (it.getAttribute("w:val").ifBlank { it.getAttribute("val") }) {
                        "center" -> "center"
                        "right", "end" -> "right"
                        "both", "justify", "distribute" -> "justify"
                        else -> null
                    }
                }
                childElement(pPr, "spacing")?.let { spacing ->
                    val before = attrInt(spacing, "before")
                    val after = attrInt(spacing, "after")
                    val line = attrInt(spacing, "line")
                    val rule = spacing.getAttribute("w:lineRule").ifBlank { spacing.getAttribute("lineRule") }
                    marginTopPx = before / 15f
                    marginBottomPx = after / 15f
                    if (line > 0 && rule != "exact") lineHeight = "${line * 100 / 240}%"
                }
                childElement(pPr, "ind")?.let { ind ->
                    val left = attrInt(ind, "left").let { if (it == 0) attrInt(ind, "start") else it }
                    val firstLine = attrInt(ind, "firstLine")
                    val hanging = attrInt(ind, "hanging")
                    leftMarginPx = left / 15f
                    indentPx = if (firstLine != 0) firstLine / 15f else -hanging / 15f
                }
            }

            val numPr = pPr?.let { childElement(it, "numPr") }
            val numId = numPr?.let { childElement(it, "numId") }?.let {
                it.getAttribute("w:val").ifBlank { it.getAttribute("val") }
            }?.takeIf { it.isNotEmpty() } ?: styleInfo?.numId
            if (numId != null) {
                val ilvl = numPr?.let { childElement(it, "ilvl") }?.let {
                    it.getAttribute("w:val").ifBlank { it.getAttribute("val") }
                } ?: "0"
                val bullet = numbering[numId] ?: true
                val key = "$numId:$ilvl"
                listPrefix = if (bullet) {
                    "• "
                } else {
                    val next = (counters[key] ?: 0) + 1
                    counters[key] = next
                    "$next. "
                }
                if (leftMarginPx <= 0f) leftMarginPx = 18f
            }

            val pieces = ArrayList<DocHtml.Piece>()
            if (listPrefix.isNotEmpty()) {
                pieces.add(DocHtml.Piece.Text(listPrefix, DocHtml.CharStyle(bold = headingLevel != null)))
            }
            collectPieces(p, pieces, headingLevel)
            if (pieces.isEmpty()) return "<p>&nbsp;</p>\n"

            val paraStyle = DocHtml.ParaStyle(
                align = align,
                lineHeight = lineHeight,
                marginTopPx = marginTopPx,
                marginBottomPx = marginBottomPx,
                leftMarginPx = leftMarginPx,
                indentPx = indentPx
            )
            return DocHtml.renderParagraph(pieces, paraStyle, inCell)
        }

        private fun collectPieces(parent: Element, out: MutableList<DocHtml.Piece>, headingLevel: Int?) {
            var node = parent.firstChild
            while (node != null) {
                val element = node as? Element
                if (element != null) {
                    when (element.localNameOrTag()) {
                        "r" -> renderRun(element, headingLevel, out)
                        "hyperlink" -> {
                            val id = element.getAttribute("r:id").ifBlank { element.getAttribute("id") }
                            val href = resolveLink(id, element.getAttribute("w:anchor"))
                            renderChildrenWithLink(element, headingLevel, out, href)
                        }
                        "fldSimple" -> {
                            val instr = element.getAttribute("w:instr").ifBlank { element.getAttribute("instr") }
                            val href = Regex("""(?i)HYPERLINK\s+"?([^"\s]+)"?""").find(instr)
                                ?.groupValues?.getOrNull(1)
                                ?.let { DocHtml.sanitizeUrl(it) }
                            renderChildrenWithLink(element, headingLevel, out, href)
                        }
                        "ins", "smartTag", "sdt", "sdtContent" ->
                            collectPieces(element, out, headingLevel)
                        "bookmarkStart", "bookmarkEnd", "proofErr" -> {}
                    }
                }
                node = node.nextSibling
            }
        }

        private fun renderChildrenWithLink(
            parent: Element,
            headingLevel: Int?,
            out: MutableList<DocHtml.Piece>,
            href: String?
        ) {
            val temp = ArrayList<DocHtml.Piece>()
            collectPieces(parent, temp, headingLevel)
            for (piece in temp) {
                if (href != null && piece is DocHtml.Piece.Text) {
                    out.add(piece.copy(href = href))
                } else {
                    out.add(piece)
                }
            }
        }

        private fun renderRun(r: Element, headingLevel: Int?, out: MutableList<DocHtml.Piece>) {
            val rPr = childElement(r, "rPr")
            var sizePt: Float? = null
            var bold = false
            var italic = false
            var underline = false
            var strike = false
            var color: String? = null
            var highlight: String? = null

            if (rPr != null) {
                childElement(rPr, "sz")?.let {
                    sizePt = (it.getAttribute("w:val").ifBlank { it.getAttribute("val") }).toFloatOrNull()?.div(2f)
                }
                childElement(rPr, "b")?.let { bold = onOff(it) }
                childElement(rPr, "i")?.let { italic = onOff(it) }
                childElement(rPr, "u")?.let {
                    val v = it.getAttribute("w:val").ifBlank { it.getAttribute("val") }
                    underline = v.isEmpty() || !v.equals("none", true)
                }
                childElement(rPr, "strike")?.let { strike = onOff(it) } ?: run {
                    childElement(rPr, "dstrike")?.let { strike = onOff(it) }
                }
                childElement(rPr, "color")?.let { color = colorOf(it) }
                childElement(rPr, "highlight")?.let {
                    highlight = highlightColor(it.getAttribute("w:val").ifBlank { it.getAttribute("val") })
                }
                if (highlight == null) {
                    childElement(rPr, "shd")?.let {
                        val fill = it.getAttribute("w:fill").ifBlank { it.getAttribute("fill") }
                        if (fill.isNotEmpty() && !fill.equals("auto", true) && !fill.equals("FFFFFF", true)) {
                            highlight = "#$fill"
                        }
                    }
                }
            }

            if (headingLevel != null) {
                bold = true
                if (sizePt == null) sizePt = headingSizePt(headingLevel)
            }

            val style = DocHtml.CharStyle(
                fontSizePt = sizePt ?: DocHtml.DEFAULT_FONT_PT,
                color = color,
                bold = bold,
                italic = italic,
                underline = underline,
                strike = strike,
                background = highlight
            )

            var node = r.firstChild
            var buffer = StringBuilder()
            fun flush() {
                if (buffer.isNotEmpty()) {
                    out.add(DocHtml.Piece.Text(buffer.toString(), style))
                    buffer = StringBuilder()
                }
            }
            while (node != null) {
                if (node is Element) {
                    when (node.localNameOrTag()) {
                        "t" -> buffer.append(node.textContent ?: "")
                        "tab" -> buffer.append("    ")
                        "br", "cr" -> {
                            flush()
                            out.add(DocHtml.Piece.Break)
                        }
                        "noBreakHyphen" -> buffer.append('-')
                        "drawing", "pict" -> {
                            flush()
                            imageHtml(node)?.let { out.add(DocHtml.Piece.Raw(it)) }
                        }
                        "sym" -> buffer.append(symbolOf(node))
                        "fldChar", "instrText", "delText" -> {}
                    }
                }
                node = node.nextSibling
            }
            flush()
        }

        // -----------------------------------------------------------------------------------
        // Tables
        // -----------------------------------------------------------------------------------

        private data class GridCell(
            val el: Element,
            val col: Int,
            val colSpan: Int,
            val restart: Boolean,
            val merged: Boolean,
            val widthTwips: Int,
            val background: String?,
            val valign: String?
        )

        private fun renderTable(tbl: Element, depth: Int): String {
            val rows = ArrayList<List<GridCell>>()
            var node = tbl.firstChild
            while (node != null) {
                if (node is Element && node.localNameOrTag() == "tr") {
                    rows.add(readRow(node))
                }
                node = node.nextSibling
            }
            if (rows.isEmpty()) return ""

            val gridCols = childElement(tbl, "tblGrid")
                ?.let { grid ->
                    val widths = ArrayList<Int>()
                    var g = grid.firstChild
                    while (g != null) {
                        if (g is Element && g.localNameOrTag() == "gridCol") {
                            widths.add(attrInt(g, "w"))
                        }
                        g = g.nextSibling
                    }
                    widths
                } ?: emptyList()

            val sb = StringBuilder(2048)
            sb.append("<table class=\"docx\">")
            if (gridCols.isNotEmpty()) {
                sb.append("<colgroup>")
                gridCols.forEach { w ->
                    if (w > 0) sb.append("<col style=\"width:").append((w / 15).coerceIn(24, 600)).append("px\">")
                }
                sb.append("</colgroup>")
            }
            sb.append("<tbody>")
            rows.forEachIndexed { rowIndex, cells ->
                sb.append("<tr>")
                for (cell in cells) {
                    if (cell.merged) continue
                    var rowSpan = 1
                    if (cell.restart) {
                        for (r in rowIndex + 1 until rows.size) {
                            val below = rows[r].firstOrNull {
                                it.col == cell.col && it.colSpan == cell.colSpan
                            }
                            if (below != null && below.merged) rowSpan++ else break
                        }
                    }
                    sb.append("<td")
                    if (cell.colSpan > 1) sb.append(" colspan=\"").append(cell.colSpan).append('"')
                    if (rowSpan > 1) sb.append(" rowspan=\"").append(rowSpan).append('"')
                    val style = StringBuilder()
                    if (!cell.background.isNullOrEmpty()) style.append("background:").append(cell.background).append(';')
                    if (cell.valign != null) style.append("vertical-align:").append(cell.valign).append(';')
                    if (style.isNotEmpty()) sb.append(" style=\"").append(style).append('"')
                    sb.append('>')
                    val cellOut = StringBuilder()
                    renderBlocks(cell.el, cellOut, inCell = true, depth = depth + 1)
                    val content = cellOut.toString()
                    sb.append(content.ifEmpty { "&nbsp;" })
                    sb.append("</td>")
                }
                sb.append("</tr>")
            }
            sb.append("</tbody></table>\n")
            return sb.toString()
        }

        private fun readRow(tr: Element): List<GridCell> {
            val cells = ArrayList<GridCell>()
            var col = 0
            var node = tr.firstChild
            while (node != null) {
                if (node is Element && node.localNameOrTag() == "tc") {
                    val tcPr = childElement(node, "tcPr")
                    val gridSpan = tcPr?.let { childElement(it, "gridSpan") }
                        ?.let { attrInt(it, "val") }?.takeIf { it > 0 } ?: 1
                    val vMergeEl = tcPr?.let { childElement(it, "vMerge") }
                    val vMergeVal = vMergeEl?.let {
                        it.getAttribute("w:val").ifBlank { it.getAttribute("val") }
                    }
                    val vMerge = vMergeEl != null
                    val restart = vMerge && (vMergeVal.isNullOrEmpty() || vMergeVal == "restart")
                    val width = tcPr?.let { childElement(it, "tcW") }?.let { attrInt(it, "w") } ?: 0
                    val background = tcPr?.let { childElement(it, "shd") }?.let {
                        val fill = it.getAttribute("w:fill").ifBlank { it.getAttribute("fill") }
                        if (fill.isNotEmpty() && !fill.equals("auto", true)) "#$fill" else null
                    }
                    val valign = tcPr?.let { childElement(it, "vAlign") }?.let {
                        when (it.getAttribute("w:val").ifBlank { it.getAttribute("val") }) {
                            "center" -> "middle"
                            "bottom" -> "bottom"
                            else -> "top"
                        }
                    }
                    cells.add(
                        GridCell(
                            el = node,
                            col = col,
                            colSpan = gridSpan,
                            restart = restart,
                            merged = vMerge && !restart,
                            widthTwips = width,
                            background = background,
                            valign = valign
                        )
                    )
                    col += gridSpan
                }
                node = node.nextSibling
            }
            return cells
        }

        // -----------------------------------------------------------------------------------
        // Images / links / helpers
        // -----------------------------------------------------------------------------------

        private fun imageHtml(element: Element): String? {
            val blip = element.getElementsByTagNameNS("*", "blip").item(0) as? Element
            val imgData = element.getElementsByTagNameNS("*", "imagedata").item(0) as? Element
            val relId = blip?.getAttribute("r:embed")?.ifBlank { blip.getAttribute("embed") }
                ?: imgData?.getAttribute("r:id")?.ifBlank { imgData.getAttribute("id") }
            if (relId.isNullOrBlank()) return null
            val target = rels[relId] ?: return null
            val entryName = if (target.startsWith("/")) target.trimStart('/') else "word/" + target.removePrefix("./")
            val cached = media[entryName]
            val dataUri = cached ?: run {
                val entry = zip.getEntry(entryName) ?: return null
                if (entry.size <= 0 || entry.size > MAX_IMAGE_BYTES) return null
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                val mime = mimeOf(entryName)
                val uri = "data:$mime;base64," + DocHtml.base64(bytes)
                media[entryName] = uri
                uri
            }
            val extent = element.getElementsByTagNameNS("*", "extent").item(0) as? Element
            val cx = extent?.getAttribute("cx")?.toLongOrNull() ?: 0L
            val cy = extent?.getAttribute("cy")?.toLongOrNull() ?: 0L
            val style = if (cx > 0) {
                " style=\"width:${(cx / 9525).coerceIn(24, 740)}px;\"" // EMU -> px at 96dpi
            } else {
                ""
            }
            return "<img class=\"pic\"$style src=\"$dataUri\" alt=\"\">"
        }

        private fun symbolOf(el: Element): String {
            val code = el.getAttribute("w:char").ifBlank { el.getAttribute("char") }
            val value = code.toIntOrNull(16) ?: return ""
            return value.toChar().toString()
        }

        private fun resolveLink(relId: String, anchor: String): String? {
            if (!relId.isNullOrBlank()) {
                val target = rels[relId]
                if (target != null) {
                    val sanitised = DocHtml.sanitizeUrl(target)
                    if (sanitised != null) return sanitised
                }
            }
            if (!anchor.isNullOrBlank()) return null
            return null
        }

        /** Resolves a style id and merges in whatever its basedOn chain defines. */
        private fun lookupStyle(id: String): StyleInfo? {
            var merged = styles[id] ?: return null
            var guard = 0
            while (merged.basedOn != null && guard < 10) {
                val base = styles[merged.basedOn] ?: break
                merged = StyleInfo(
                    name = merged.name,
                    basedOn = base.basedOn,
                    sizePt = merged.sizePt ?: base.sizePt,
                    bold = merged.bold || base.bold,
                    color = merged.color ?: base.color,
                    numId = merged.numId ?: base.numId
                )
                guard++
            }
            return merged
        }

        private fun headingLevel(styleId: String?, info: StyleInfo?): Int? {
            val name = info?.name?.lowercase() ?: ""
            val id = styleId?.lowercase() ?: ""
            for (n in 1..6) {
                if (name == "heading $n" || name == "제목 $n" || id == "heading$n") return n
            }
            if (id == "title" || name == "title") return 1
            return null
        }

        private fun headingSizePt(level: Int): Float = when (level) {
            1 -> 18f
            2 -> 15f
            3 -> 13f
            4 -> 12f
            else -> 11f
        }
    }

    // ---------------------------------------------------------------------------------------
    // Utilities
    // ---------------------------------------------------------------------------------------

    private fun highlightColor(value: String?): String? {
        if (value.isNullOrBlank() || value.equals("none", true)) return null
        return when (value.lowercase()) {
            "yellow" -> "#FFF275"
            "green" -> "#B6F2B6"
            "cyan" -> "#B3ECF2"
            "magenta" -> "#F7C6EF"
            "blue" -> "#C9DDFF"
            "red" -> "#FFC7C7"
            "darkyellow" -> "#E8D24A"
            "lightgray" -> "#EDEDED"
            "darkgray" -> "#C8C8C8"
            "black" -> "#444444"
            else -> null
        }
    }

    private fun colorOf(el: Element): String? {
        val value = el.getAttribute("w:val").ifBlank { el.getAttribute("val") }
        if (value.isBlank() || value.equals("auto", true)) return null
        val hex = value.trim().removePrefix("#")
        if (hex.length != 6 || !hex.all { it.isLetterOrDigit() }) return null
        if (hex.equals("000000", true)) return null
        return "#" + hex.uppercase()
    }

    private fun onOff(el: Element): Boolean {
        val raw = el.getAttribute("w:val").ifBlank { el.getAttribute("val") }
        if (raw.isBlank()) return true
        return !(raw.equals("false", true) || raw == "0" || raw.equals("off", true))
    }

    private fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        else -> "image/jpeg"
    }

    private fun attrInt(el: Element, name: String): Int {
        val direct = el.getAttribute("w:$name").ifBlank { el.getAttribute(name) }
        return direct.toIntOrNull() ?: 0
    }

    private fun Element.localNameOrTag(): String = localName ?: tagName.substringAfter(':')

    private fun childElement(parent: Element, name: String): Element? {
        var node = parent.firstChild
        while (node != null) {
            if (node is Element && node.localNameOrTag() == name) return node
            node = node.nextSibling
        }
        return null
    }

    private fun parseXml(input: java.io.InputStream): org.w3c.dom.Document? {
        return try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            factory.newDocumentBuilder().parse(input)
        } catch (_: Exception) {
            null
        }
    }

    private fun Node.localNameOrTag(): String {
        val element = this as? Element ?: return ""
        return element.localName ?: element.tagName.substringAfter(':')
    }
}
