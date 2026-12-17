package com.salimgear.momdocviewer

import kr.dogfoot.hwplib.`object`.HWPFile
import kr.dogfoot.hwplib.`object`.bodytext.control.Control
import kr.dogfoot.hwplib.`object`.bodytext.control.ControlColumnDefine
import kr.dogfoot.hwplib.`object`.bodytext.control.ControlField
import kr.dogfoot.hwplib.`object`.bodytext.control.ControlSectionDefine
import kr.dogfoot.hwplib.`object`.bodytext.control.ControlTable
import kr.dogfoot.hwplib.`object`.bodytext.control.ControlType
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.ControlArc
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.ControlCurve
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.ControlEllipse
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.ControlPicture
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.ControlPolygon
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.ControlRectangle
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.GsoControl
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.textbox.TextBox
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.textbox.TextVerticalAlignment
import kr.dogfoot.hwplib.`object`.bodytext.control.table.Cell
import kr.dogfoot.hwplib.`object`.bodytext.paragraph.Paragraph
import kr.dogfoot.hwplib.`object`.bodytext.paragraph.text.HWPChar
import kr.dogfoot.hwplib.`object`.bodytext.paragraph.text.HWPCharControlChar
import kr.dogfoot.hwplib.`object`.bodytext.paragraph.text.HWPCharControlExtend
import kr.dogfoot.hwplib.`object`.bodytext.paragraph.text.HWPCharControlInline
import kr.dogfoot.hwplib.`object`.bodytext.paragraph.text.HWPCharNormal
import kr.dogfoot.hwplib.`object`.docinfo.BorderFill
import kr.dogfoot.hwplib.`object`.docinfo.CharShape
import kr.dogfoot.hwplib.`object`.docinfo.DocInfo
import kr.dogfoot.hwplib.`object`.docinfo.ParaShape
import kr.dogfoot.hwplib.`object`.docinfo.borderfill.BorderType
import kr.dogfoot.hwplib.`object`.docinfo.borderfill.EachBorder
import kr.dogfoot.hwplib.`object`.docinfo.borderfill.fillinfo.PatternType
import kr.dogfoot.hwplib.`object`.docinfo.charshape.UnderLineSort
import kr.dogfoot.hwplib.`object`.docinfo.parashape.Alignment
import kr.dogfoot.hwplib.`object`.docinfo.parashape.LineSpaceSort
import kr.dogfoot.hwplib.`object`.etc.Color4Byte
import kr.dogfoot.hwplib.reader.HWPReader
import java.io.InputStream
import java.util.Locale

/**
 * Reads a HWP 5.0 binary document (.hwp, OLE2 compound file) using hwplib and converts its
 * body text, tables, images and hyperlinks into the shared A4 HTML page from [DocHtml].
 *
 * Pure JVM/Kotlin (no Android framework classes) so it can be unit tested on the host JVM.
 *
 * Formatting is read from the document's own style tables (DocInfo):
 *  - ParaShape: alignment, line spacing, before/after spacing, indents
 *  - CharShape: font size, text colour, bold, italic, underline, strike-through
 *  - BorderFill: cell borders and cell background colour
 *  - CharShape runs per character position (ParaCharShape position -> shape id pairs)
 *  - GSO pictures (BinData) embedded as data: URIs; GSO text boxes as nested blocks
 */
object HwpParser {

    enum class UnsupportedKind { PASSWORD, NOT_HWP }

    class UnsupportedHwpException(
        val kind: UnsupportedKind,
        cause: Throwable? = null
    ) : Exception(kind.name, cause)

    data class Result(val html: String, val links: List<DocLink>, val hasContent: Boolean)

    fun parse(input: InputStream, displayName: String): Result {
        val hwp: HWPFile = try {
            HWPReader.fromInputStream(input)
        } catch (t: Throwable) {
            throw UnsupportedHwpException(UnsupportedKind.NOT_HWP, t)
        } ?: throw UnsupportedHwpException(UnsupportedKind.NOT_HWP)

        val header = hwp.getFileHeader()
        if (header != null && header.hasPassword()) {
            throw UnsupportedHwpException(UnsupportedKind.PASSWORD)
        }

        val ctx = FormatContext(hwp)
        val out = StringBuilder()
        try {
            val bodyText = hwp.getBodyText()
            if (bodyText != null) {
                for (section in bodyText.getSectionList()) {
                    val count = section.getParagraphCount()
                    for (i in 0 until count) {
                        out.append(renderParagraphHtml(section.getParagraph(i), ctx, inCell = false))
                    }
                }
            }
        } catch (t: Throwable) {
            throw UnsupportedHwpException(UnsupportedKind.NOT_HWP, t)
        }

        val bodyHtml = out.toString()
        val html = DocHtml.build(bodyHtml, ctx.pageMargins ?: DocHtml.PageMargins.DEFAULT)
        val hasContent = ctx.hasText || bodyHtml.contains("<table") || bodyHtml.contains("<img") || ctx.links.isNotEmpty()
        return Result(html = html, links = ctx.links, hasContent = hasContent)
    }

    // ---------------------------------------------------------------------------------------
    // Document style tables
    // ---------------------------------------------------------------------------------------

    private class FormatContext(val hwp: HWPFile) {
        private val docInfo: DocInfo? = try { hwp.getDocInfo() } catch (_: Throwable) { null }
        private val charShapes: List<CharShape> = docInfo?.getCharShapeList() ?: emptyList()
        private val paraShapes: List<ParaShape> = docInfo?.getParaShapeList() ?: emptyList()
        private val borderFills: List<BorderFill> = docInfo?.getBorderFillList() ?: emptyList()
        private val binDataDefs: List<kr.dogfoot.hwplib.`object`.docinfo.BinData> =
            docInfo?.getBinDataList() ?: emptyList()
        private val embedded: List<kr.dogfoot.hwplib.`object`.bindata.EmbeddedBinaryData> =
            try { hwp.getBinData()?.getEmbeddedBinaryDataList() ?: emptyList() } catch (_: Throwable) { emptyList() }

        val links = ArrayList<DocLink>()
        private val linkSeen = HashSet<String>()
        var hasText = false
        var pageMargins: DocHtml.PageMargins? = null

        fun addLink(url: String, label: String) {
            val key = url.trimEnd('/').lowercase()
            if (linkSeen.add(key)) links.add(DocLink(url = url, label = label.ifBlank { DocHtml.displayLabel(url) }))
        }

        private val charCache = HashMap<Long, DocHtml.CharStyle>()
        private val paraCache = HashMap<Int, DocHtml.ParaStyle>()

        fun charStyle(id: Long): DocHtml.CharStyle {
            return charCache.getOrPut(id) {
                val cs = charShapes.getOrNull(id.toInt()) ?: return@getOrPut DocHtml.CharStyle()
                try {
                    val prop = cs.getProperty()
                    val sizePt = if (cs.getBaseSize() > 0) cs.getBaseSize() / 100f else DocHtml.DEFAULT_FONT_PT
                    DocHtml.CharStyle(
                        fontSizePt = sizePt,
                        color = colorOf(cs.getCharColor()),
                        bold = prop?.isBold() == true,
                        italic = prop?.isItalic() == true,
                        underline = prop?.getUnderLineSort() != null && prop.getUnderLineSort() != UnderLineSort.None,
                        strike = prop?.isStrikeLine() == true
                    )
                } catch (_: Throwable) {
                    DocHtml.CharStyle()
                }
            }
        }

        fun paraStyle(id: Int): DocHtml.ParaStyle {
            return paraCache.getOrPut(id) {
                val ps = paraShapes.getOrNull(id) ?: return@getOrPut DocHtml.ParaStyle()
                try {
                    val p1 = ps.getProperty1()
                    val align = when (p1?.getAlignment()) {
                        Alignment.Center -> "center"
                        Alignment.Right -> "right"
                        Alignment.Justify, Alignment.Distribute -> "justify"
                        Alignment.Left, Alignment.Divide -> "left"
                        else -> null
                    }
                    val lineSpace = ps.getLineSpace()
                    val lineHeight: String? = when (p1?.getLineSpaceSort()) {
                        LineSpaceSort.FixedValue -> if (lineSpace > 0) DocHtml.px(lineSpace / 75f) else null
                        LineSpaceSort.OnlyMargin -> null
                        else -> if (lineSpace in 60..400) "$lineSpace%" else null
                    }
                    DocHtml.ParaStyle(
                        align = align,
                        lineHeight = lineHeight,
                        marginTopPx = (ps.getTopParaSpace() / 75f).coerceIn(0f, 120f),
                        marginBottomPx = (ps.getBottomParaSpace() / 75f).coerceIn(0f, 120f),
                        leftMarginPx = (ps.getLeftMargin() / 75f).coerceIn(0f, 250f),
                        indentPx = (ps.getIndent() / 75f).coerceIn(0f, 120f)
                    )
                } catch (_: Throwable) {
                    DocHtml.ParaStyle()
                }
            }
        }

        /** HWP border/fill ids are 1-based. */
        fun borderFill(id: Int): BorderFill? {
            if (id <= 0) return null
            return borderFills.getOrNull(id - 1)
        }

        fun fillColor(bf: BorderFill?): String? {
            if (bf == null) return null
            return try {
                val info = bf.getFillInfo() ?: return null
                val type = info.getType() ?: return null
                if (type.getValue() == 0L) return null
                val pf = info.getPatternFill() ?: return null
                // PatternType.None with a back colour is a plain solid fill (the common case).
                val hex = colorOf(pf.getBackColor()) ?: return null
                if (hex == "#FFFFFF") null else hex
            } catch (_: Throwable) {
                null
            }
        }

        fun borderCss(bf: BorderFill?): String {
            if (bf == null) return ""
            val sb = StringBuilder()
            try {
                appendBorderSide(sb, "top", bf.getTopBorder())
                appendBorderSide(sb, "right", bf.getRightBorder())
                appendBorderSide(sb, "bottom", bf.getBottomBorder())
                appendBorderSide(sb, "left", bf.getLeftBorder())
            } catch (_: Throwable) {
            }
            return sb.toString()
        }

        private fun appendBorderSide(sb: StringBuilder, side: String, border: EachBorder?) {
            val type = border?.getType() ?: return
            if (type == BorderType.None) {
                sb.append("border-").append(side).append(":none;")
                return
            }
            val style = when (type) {
                BorderType.Double, BorderType.ThinThick, BorderType.ThickThin, BorderType.ThinThickThin -> "double"
                BorderType.Dash, BorderType.LongDash, BorderType.DashDot, BorderType.DashDotDot -> "dashed"
                BorderType.Dot, BorderType.CircleDot -> "dotted"
                else -> "solid"
            }
            val width = thicknessPx(border, style)
            val color = colorOf(border.getColor()) ?: "#000000"
            sb.append("border-").append(side).append(':').append(width).append(' ')
                .append(style).append(' ').append(color).append(';')
        }

        private fun thicknessPx(border: EachBorder, style: String): String {
            val mm: Float = when (border.getThickness()?.name) {
                "MM0_1" -> 0.1f
                "MM0_12" -> 0.12f
                "MM0_15" -> 0.15f
                "MM0_2" -> 0.2f
                "MM0_25" -> 0.25f
                "MM0_3" -> 0.3f
                "MM0_4" -> 0.4f
                "MM0_5" -> 0.5f
                "MM0_6" -> 0.6f
                "MM0_7" -> 0.7f
                "MM1_0" -> 1.0f
                "MM1_5" -> 1.5f
                "MM2_0" -> 2.0f
                "MM3_0" -> 3.0f
                "MM4_0" -> 4.0f
                "MM5_0" -> 5.0f
                else -> 0.15f
            }
            // 1mm = 96/25.4 CSS px; keep lines readable on screen (min 0.5px, max 4px).
            var px = (mm * 96f / 25.4f).coerceIn(0.5f, 4f)
            if (style == "double") px = (px * 2f).coerceIn(2f, 5f)
            return DocHtml.px(px)
        }

        /** Builds a data: URI for the HWP BinData stream referenced by a picture control. */
        fun imageDataUri(binItemId: Int): String? {
            if (binItemId <= 0) return null
            val def = binDataDefs.firstOrNull { it.getBinDataID() == binItemId }
                ?: binDataDefs.getOrNull(binItemId - 1)
            val extFromDef = def?.getExtensionForEmbedding()?.trim()?.trimStart('.')?.lowercase() ?: ""
            val prefix = String.format(Locale.US, "bin%04d", binItemId)
            val stream = embedded.firstOrNull { data ->
                val n = data.getName()?.lowercase() ?: return@firstOrNull false
                n == "$prefix.$extFromDef" || n.startsWith(prefix)
            } ?: embedded.getOrNull(binItemId - 1) ?: return null
            val bytes = stream.getData() ?: return null
            if (bytes.isEmpty()) return null
            val name = stream.getName()?.lowercase() ?: ""
            val ext = when {
                extFromDef.isNotEmpty() -> extFromDef
                name.contains('.') -> name.substringAfterLast('.')
                else -> ""
            }
            val mime = when (ext) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "bmp" -> "image/bmp"
                "gif" -> "image/gif"
                "webp" -> "image/webp"
                else -> return null // wmf/emf/tiff are not displayable in WebView
            }
            return "data:$mime;base64," + DocHtml.base64(bytes)
        }
    }

    private fun colorOf(c: Color4Byte?): String? {
        if (c == null) return null
        return try {
            DocHtml.hexColor(c.getR().toInt(), c.getG().toInt(), c.getB().toInt())
        } catch (_: Throwable) {
            null
        }
    }

    // ---------------------------------------------------------------------------------------
    // Paragraph rendering
    // ---------------------------------------------------------------------------------------

    private fun renderParagraphHtml(paragraph: Paragraph, ctx: FormatContext, inCell: Boolean): String {
        val paraStyleId = try { paragraph.getHeader().getParaShapeId() } catch (_: Throwable) { 0 }
        val paraStyle = ctx.paraStyle(paraStyleId)

        val controls: List<Control>? = try { paragraph.getControlList() } catch (_: Throwable) { null }
        val pairs = try {
            paragraph.getCharShape()?.getPositonShapeIdPairList()?.sortedBy { it.getPosition() }
        } catch (_: Throwable) { null }
        val text = try { paragraph.getText() } catch (_: Throwable) { null }

        val sb = StringBuilder()
        val pieces = ArrayList<DocHtml.Piece>()
        var pendingHref: String? = null
        var controlIndex = 0
        var renderedTables = false
        var hasVisualBlock = false
        var hasMetaControl = false
        var shapePtr = 0
        var activeShapeId = pairs?.firstOrNull()?.getShapeId() ?: 0L

        fun flushPieces() {
            if (pieces.isNotEmpty()) {
                val list = pieces.toList()
                for (piece in DocHtml.mergePieces(list)) {
                    if (piece is DocHtml.Piece.Text) {
                        if (piece.href != null) {
                            DocHtml.sanitizeUrl(piece.href)?.let { ctx.addLink(it, piece.text.trim()) }
                        } else {
                            for (u in DocHtml.findUrlsInText(piece.text)) {
                                val url = DocHtml.sanitizeUrl(u) ?: continue
                                ctx.addLink(url, u)
                            }
                        }
                    }
                }
                sb.append(DocHtml.renderParagraph(list, paraStyle, inCell))
                pieces.clear()
            }
        }

        if (text != null) {
            val charList = text.getCharList()
            for (idx in 0 until charList.size) {
                if (pairs != null) {
                    while (shapePtr < pairs.size && pairs[shapePtr].getPosition() <= idx.toLong()) {
                        activeShapeId = pairs[shapePtr].getShapeId()
                        shapePtr++
                    }
                }
                val ch: HWPChar = charList[idx]
                when (ch) {
                    is HWPCharNormal -> {
                        val s = try { ch.getCh() } catch (_: Throwable) { "" }
                        if (s.isNotEmpty()) {
                            if (s.isNotBlank()) ctx.hasText = true
                            pieces.add(DocHtml.Piece.Text(s, ctx.charStyle(activeShapeId), pendingHref))
                        }
                    }
                    is HWPCharControlChar -> {
                        val code = try { ch.getCode() } catch (_: Throwable) { -1 }
                        when (code) {
                            9 -> pieces.add(
                                DocHtml.Piece.Text("\u00A0\u00A0\u00A0\u00A0", ctx.charStyle(activeShapeId), pendingHref)
                            )
                            10 -> pieces.add(DocHtml.Piece.Break)
                            else -> { /* 13 = paragraph break, others are invisible */ }
                        }
                    }
                    is HWPCharControlExtend -> {
                        val control = if (controls != null && controlIndex < controls.size) controls[controlIndex] else null
                        controlIndex++
                        when {
                            control is ControlField && isHyperlinkField(control, ch) -> {
                                val url = hyperlinkUrlFromCommand(
                                    try { control.getHeader().getCommand()?.toUTF16LEString() } catch (_: Throwable) { null }
                                )
                                if (url != null) pendingHref = url
                            }
                            control is ControlTable -> {
                                flushPieces()
                                sb.append(renderTableHtml(control, ctx))
                                renderedTables = true
                                hasVisualBlock = true
                            }
                            control is ControlSectionDefine -> {
                                hasMetaControl = true
                                try {
                                    val pd = control.getPageDef()
                                    if (pd != null) {
                                        DocHtml.PageMargins.fromHwpUnit(
                                            pd.getLeftMargin(), pd.getRightMargin(),
                                            pd.getTopMargin(), pd.getBottomMargin()
                                        )?.let { ctx.pageMargins = it }
                                    }
                                } catch (_: Throwable) {
                                }
                            }
                            control is ControlColumnDefine -> hasMetaControl = true
                            control is ControlPicture -> {
                                val html = pictureHtml(control, ctx)
                                if (html != null) {
                                    pieces.add(DocHtml.Piece.Raw(html))
                                    hasVisualBlock = true
                                }
                            }
                            control is GsoControl -> {
                                val boxHtml = textBoxHtml(control, ctx)
                                if (boxHtml != null) {
                                    flushPieces()
                                    sb.append(boxHtml)
                                    hasVisualBlock = true
                                }
                            }
                        }
                    }
                    is HWPCharControlInline -> {
                        if (ch.isHyperlinkEnd()) pendingHref = null
                    }
                }
            }
        }

        flushPieces()

        // Rare fallback: controls that had no matching extend char in the text stream.
        if (controls != null && controls.isNotEmpty()) {
            for (c in controls) {
                if (c is ControlTable && !renderedTables) {
                    sb.append(renderTableHtml(c, ctx))
                    hasVisualBlock = true
                }
                if (c is ControlSectionDefine && ctx.pageMargins == null) {
                    try {
                        val pd = c.getPageDef()
                        if (pd != null) {
                            DocHtml.PageMargins.fromHwpUnit(
                                pd.getLeftMargin(), pd.getRightMargin(),
                                pd.getTopMargin(), pd.getBottomMargin()
                            )?.let { ctx.pageMargins = it }
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        // Empty paragraph: keep the blank line, unless the paragraph only carries section metadata.
        if (!hasVisualBlock && !hasMetaControl && sb.isEmpty()) {
            val style = paraStyle.css()
            val cls = if (inCell) " class=\"cp\"" else ""
            val css = if (style.isEmpty()) "" else " style=\"$style\""
            sb.append("<p$cls$css>&nbsp;</p>\n")
        }
        return sb.toString()
    }

    private fun isHyperlinkField(control: ControlField, extendChar: HWPCharControlExtend): Boolean {
        val ctrlId = try { control.getHeader().getCtrlId() } catch (_: Throwable) { 0L }
        if (ctrlId == ControlType.FIELD_HYPERLINK.getCtrlId()) return true
        return try { extendChar.isHyperlinkStart() } catch (_: Throwable) { false }
    }

    // ---------------------------------------------------------------------------------------
    // Tables
    // ---------------------------------------------------------------------------------------

    private fun renderTableHtml(table: ControlTable, ctx: FormatContext): String {
        val sb = StringBuilder()
        val tableObj = try { table.getTable() } catch (_: Throwable) { null }
        val rows = try { table.getRowList() } catch (_: Throwable) { null }
        val colCount = tableObj?.getColumnCount() ?: 0

        // Column widths in HWPUNIT from cells that span a single column.
        val colWidths = LongArray(colCount)
        if (rows != null && colCount > 0) {
            for (row in rows) {
                val cells = try { row.getCellList() } catch (_: Throwable) { null } ?: continue
                for (cell in cells) {
                    try {
                        val lh = cell.getListHeader()
                        val c = lh.getColIndex()
                        if (lh.getColSpan() <= 1 && c in 0 until colCount && colWidths[c] == 0L) {
                            colWidths[c] = lh.getWidth()
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        val haveAllWidths = colCount > 0 && colWidths.all { it > 0L }
        val totalWidth = colWidths.sum()

        if (haveAllWidths && totalWidth > 0) {
            sb.append("<table class=\"fixed\"><colgroup>")
            for (w in colWidths) {
                sb.append("<col style=\"width:")
                    .append(String.format(Locale.US, "%.2f", w * 100.0 / totalWidth)).append("%\">")
            }
            sb.append("</colgroup>\n")
        } else {
            sb.append("<table>\n")
        }

        if (rows != null) {
            for (row in rows) {
                sb.append("<tr>")
                val cells = try { row.getCellList() } catch (_: Throwable) { null }
                if (cells != null) {
                    for (cell in cells) {
                        sb.append(renderCellHtml(cell, ctx))
                    }
                }
                sb.append("</tr>\n")
            }
        }
        sb.append("</table>\n")
        return sb.toString()
    }

    private fun renderCellHtml(cell: Cell, ctx: FormatContext): String {
        val sb = StringBuilder()
        val attrs = StringBuilder()
        val style = StringBuilder()
        try {
            val lh = cell.getListHeader()
            if (lh.getColSpan() > 1) attrs.append(" colspan=\"").append(lh.getColSpan()).append('"')
            if (lh.getRowSpan() > 1) attrs.append(" rowspan=\"").append(lh.getRowSpan()).append('"')

            val bf = ctx.borderFill(lh.getBorderFillId())
            val border = ctx.borderCss(bf)
            if (border.isNotEmpty()) style.append(border)
            ctx.fillColor(bf)?.let { style.append("background-color:").append(it).append(';') }

            // Cell margins (HWPUNIT) -> padding; HWP default inner margins are a few pixels.
            val pl = (lh.getLeftMargin() / 75f).coerceIn(0f, 24f)
            val pr = (lh.getRightMargin() / 75f).coerceIn(0f, 24f)
            val pt = (lh.getTopMargin() / 75f).coerceIn(0f, 24f)
            val pb = (lh.getBottomMargin() / 75f).coerceIn(0f, 24f)
            if (pl > 0.4f || pr > 0.4f || pt > 0.4f || pb > 0.4f) {
                style.append("padding:").append(DocHtml.px(pt)).append(' ').append(DocHtml.px(pr))
                    .append(' ').append(DocHtml.px(pb)).append(' ').append(DocHtml.px(pl)).append(';')
            }
            val vertical = try { lh.getProperty()?.getTextVerticalAlignment() } catch (_: Throwable) { null }
            when (vertical) {
                TextVerticalAlignment.Top -> style.append("vertical-align:top;")
                TextVerticalAlignment.Center -> style.append("vertical-align:middle;")
                TextVerticalAlignment.Bottom -> style.append("vertical-align:bottom;")
                else -> {}
            }
        } catch (_: Throwable) {
        }

        sb.append("<td").append(attrs)
        if (style.isNotEmpty()) sb.append(" style=\"").append(style).append('"')
        sb.append('>')

        var wrote = false
        try {
            val list = cell.getParagraphList()
            val count = list?.getParagraphCount() ?: 0
            for (i in 0 until count) {
                sb.append(renderParagraphHtml(list!!.getParagraph(i), ctx, inCell = true))
                wrote = true
            }
        } catch (_: Throwable) {
        }
        if (!wrote) sb.append("&nbsp;")
        sb.append("</td>")
        return sb.toString()
    }

    // ---------------------------------------------------------------------------------------
    // Pictures & text boxes
    // ---------------------------------------------------------------------------------------

    private fun pictureHtml(pic: ControlPicture, ctx: FormatContext): String? {
        return try {
            val scp = pic.getShapeComponentPicture() ?: return null
            val binId = scp.getPictureInfo()?.getBinItemID() ?: 0
            val uri = ctx.imageDataUri(binId) ?: return null
            val sc = pic.getShapeComponent()
            val wUnits = if (sc != null && sc.getWidthAtCurrent() > 0) sc.getWidthAtCurrent() else sc?.getWidthAtCreate() ?: 0
            if (wUnits <= 0) return null
            val widthPx = wUnits / 75f
            "<img class=\"pic\" src=\"$uri\" style=\"width:${DocHtml.px(widthPx)}\" alt=\"\">"
        } catch (_: Throwable) {
            null
        }
    }

    private fun textBoxHtml(gso: GsoControl, ctx: FormatContext): String? {
        val textBox: TextBox? = try {
            when (gso) {
                is ControlRectangle -> gso.getTextBox()
                is ControlEllipse -> gso.getTextBox()
                is ControlPolygon -> gso.getTextBox()
                is ControlArc -> gso.getTextBox()
                is ControlCurve -> gso.getTextBox()
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
        val list = try { textBox?.getParagraphList() } catch (_: Throwable) { null } ?: return null
        val count = try { list.getParagraphCount() } catch (_: Throwable) { 0 }
        if (count <= 0) return null
        val sb = StringBuilder("<div class=\"box\">")
        for (i in 0 until count) {
            sb.append(renderParagraphHtml(list.getParagraph(i), ctx, inCell = false))
        }
        sb.append("</div>\n")
        return sb.toString()
    }

    // ---------------------------------------------------------------------------------------
    // Hyperlink fields
    // ---------------------------------------------------------------------------------------

    /**
     * Parses the HWP hyperlink field command into a clickable URL.
     * Format: `<address with \\: \\; \\# \\\\ escapes>;<kind>;0;0;`
     *  - kind `1` (or absent): web / mail / external address
     *  - kind `0` and address starting with `?`: internal bookmark (not a URL) -> null
     */
    internal fun hyperlinkUrlFromCommand(command: String?): String? {
        if (command.isNullOrEmpty()) return null
        val address = StringBuilder()
        var kind: String? = null
        var i = 0
        while (i < command.length) {
            val c = command[i]
            if (c == '\\' && i + 1 < command.length) {
                address.append(command[i + 1])
                i += 2
                continue
            }
            if (c == ';') {
                kind = command.substring(i + 1).split(';').firstOrNull()
                break
            }
            address.append(c)
            i++
        }
        val raw = address.toString().trim()
        if (raw.isEmpty()) return null
        if (raw.startsWith("?")) return null
        if (kind == "0") return null
        return DocHtml.sanitizeUrl(raw)
    }
}
