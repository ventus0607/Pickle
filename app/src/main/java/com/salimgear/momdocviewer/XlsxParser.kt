package com.salimgear.momdocviewer

import org.w3c.dom.Element
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.SAXParserFactory

/**
 * Reads `.xlsx` workbooks (Excel 2007+ = zip + OOXML) without any third-party library.
 *
 * What is kept so the sheet looks like it does in Excel:
 *  - every worksheet, in workbook order, with its real sheet name (tabs become a tappable index),
 *  - shared strings, inline strings, booleans, errors and formula results,
 *  - cell number formats (`#,##0`, `₩#,##0`, `0.0%`, `yyyy-mm-dd` …) through
 *    [ExcelNumberFormat] so dates and currency are not shown as raw serial numbers,
 *  - merged cells (`colspan` / `rowspan`), column widths, cell fill colour, bold fonts and
 *    horizontal alignment.
 *
 * The sheet body is parsed with SAX (streaming) so a 20 MB workbook does not have to fit in
 * memory as a DOM tree; the small header parts (workbook, styles) use DOM.
 */
object XlsxParser {

    data class Result(val html: String, val sheetCount: Int, val truncated: Boolean)

    private const val MAX_SHARED_STRING_BYTES = 24 * 1024 * 1024

    fun toHtml(file: File, displayName: String): Result {
        val sheets = parse(file)
        val built = SheetHtml.build(sheets)
        val body = if (sheets.isEmpty()) {
            "<p>이 엑셀 파일에는 표시할 시트가 없어요.</p>\n"
        } else {
            built.bodyHtml
        }
        return Result(DocHtml.build(body), sheets.size, built.truncated)
    }

    fun parse(file: File): List<SheetHtml.Sheet> {
        ZipFile(file).use { zip ->
            val workbook = parseWorkbook(zip) ?: return emptyList()
            val shared = readSharedStrings(zip)
            val styles = readStyles(zip)
            val out = ArrayList<SheetHtml.Sheet>()
            for (ref in workbook.sheets) {
                val entryName = workbook.resolve(ref.target) ?: continue
                val entry = zip.getEntry(entryName) ?: continue
                val sheet = zip.getInputStream(entry).use { input ->
                    readSheet(input, ref.name, styles, shared, workbook.date1904)
                }
                out.add(sheet)
            }
            return out
        }
    }

    // ---------------------------------------------------------------------------------------
    // Workbook / relationships / styles
    // ---------------------------------------------------------------------------------------

    private data class SheetRef(val name: String, val target: String)

    private data class WorkbookInfo(
        val sheets: List<SheetRef>,
        val date1904: Boolean
    ) {
        fun resolve(target: String): String? {
            val normalised = target.replace('\\', '/')
            return when {
                normalised.startsWith("/") -> normalised.trimStart('/')
                normalised.startsWith("xl/") -> normalised
                else -> "xl/" + normalised.removePrefix("./")
            }
        }
    }

    private fun parseWorkbook(zip: ZipFile): WorkbookInfo? {
        val entry = zip.getEntry("xl/workbook.xml") ?: return null
        val doc = zip.getInputStream(entry).use { parseXml(it) } ?: return null
        val root = doc.documentElement ?: return null
        val date1904 = root.getElementsByTagNameNS("*", "workbookPr")
            .item(0)?.let { (it as? Element)?.getAttribute("date1904") }
            ?.let { it == "1" || it.equals("true", true) } ?: false

        val rels = parseRels(zip)
        val sheets = ArrayList<SheetRef>()
        val sheetNodes = root.getElementsByTagNameNS("*", "sheet")
        for (i in 0 until sheetNodes.length) {
            val el = sheetNodes.item(i) as? Element ?: continue
            val name = el.getAttribute("name").ifBlank { "시트${i + 1}" }
            val rid = el.getAttribute("r:id").ifBlank { el.getAttribute("id") }
            val target = rels[rid] ?: "worksheets/sheet${i + 1}.xml"
            sheets.add(SheetRef(name, target))
        }
        return WorkbookInfo(sheets, date1904)
    }

    private fun parseRels(zip: ZipFile): Map<String, String> {
        val entry = zip.getEntry("xl/_rels/workbook.xml.rels") ?: return emptyMap()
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

    private data class CellStyle(
        val numFmt: String?,
        val bold: Boolean,
        val color: String?,
        val background: String?,
        val align: String?
    )

    private class Styles(
        val cellXfs: List<CellStyle>,
        val date1904: Boolean
    ) {
        fun styleAt(index: Int): CellStyle? = cellXfs.getOrNull(index)
    }

    private fun readStyles(zip: ZipFile): Styles? {
        val entry = zip.getEntry("xl/styles.xml") ?: return null
        val doc = zip.getInputStream(entry).use { parseXml(it) } ?: return null
        val root = doc.documentElement ?: return null

        val customFormats = HashMap<Int, String>()
        val numFmtNodes = root.getElementsByTagNameNS("*", "numFmt")
        for (i in 0 until numFmtNodes.length) {
            val el = numFmtNodes.item(i) as? Element ?: continue
            val id = el.getAttribute("numFmtId").toIntOrNull() ?: continue
            val code = el.getAttribute("formatCode")
            if (code.isNotEmpty()) customFormats[id] = code
        }

        val fonts = ArrayList<Pair<Boolean, String?>>()
        val fontNodes = root.getElementsByTagNameNS("*", "font")
        for (i in 0 until fontNodes.length) {
            val fontEl = fontNodes.item(i) as? Element ?: continue
            val bold = fontEl.getElementsByTagNameNS("*", "b").length > 0
            val colorEl = fontEl.getElementsByTagNameNS("*", "color").item(0) as? Element
            val color = colorEl?.let { rgbOrNull(it.getAttribute("rgb")) }
            fonts.add(bold to color)
        }

        val fills = ArrayList<String?>()
        val fillNodes = root.getElementsByTagNameNS("*", "fill")
        for (i in 0 until fillNodes.length) {
            val fillEl = fillNodes.item(i) as? Element ?: continue
            val pattern = fillEl.getElementsByTagNameNS("*", "patternFill").item(0) as? Element
            val patternType = pattern?.getAttribute("patternType")?.lowercase().orEmpty()
            val fg = pattern?.let { it.getElementsByTagNameNS("*", "fgColor").item(0) } as? Element
            val rgb = fg?.let { rgbOrNull(it.getAttribute("rgb")) }
            fills.add(if (patternType.isEmpty() || patternType == "none") null else rgb)
        }

        val xfs = ArrayList<CellStyle>()
        val xfNodes = root.getElementsByTagNameNS("*", "cellXfs")
            .item(0)?.let { (it as? Element)?.getElementsByTagNameNS("*", "xf") }
        if (xfNodes != null) {
            for (i in 0 until xfNodes.length) {
                val xf = xfNodes.item(i) as? Element ?: continue
                val numFmtId = xf.getAttribute("numFmtId").toIntOrNull() ?: 0
                val fontId = xf.getAttribute("fontId").toIntOrNull() ?: 0
                val fillId = xf.getAttribute("fillId").toIntOrNull() ?: 0
                val align = (xf.getElementsByTagNameNS("*", "alignment").item(0) as? Element)
                    ?.getAttribute("horizontal")?.lowercase()?.takeIf { it.isNotEmpty() }
                val font = fonts.getOrNull(fontId)
                xfs.add(
                    CellStyle(
                        numFmt = customFormats[numFmtId] ?: ExcelNumberFormat.builtinFormat(numFmtId),
                        bold = font?.first ?: false,
                        color = font?.second,
                        background = fills.getOrNull(fillId),
                        align = when (align) {
                            "center", "centercontinuous", "distributed" -> "center"
                            "right" -> "right"
                            "left", "justify", "fill" -> "left"
                            else -> null
                        }
                    )
                )
            }
        }
        return Styles(xfs, false)
    }

    private fun rgbOrNull(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val hex = raw.trim().removePrefix("#")
        if (hex.length != 8 && hex.length != 6) return null
        val rgb = hex.takeLast(6)
        if (rgb.equals("FFFFFF", true) || rgb.equals("000000", true)) return null
        if (rgb.all { it == '0' }) return null
        return "#" + rgb.uppercase()
    }

    // ---------------------------------------------------------------------------------------
    // Shared strings
    // ---------------------------------------------------------------------------------------

    private fun readSharedStrings(zip: ZipFile): List<String> {
        val entry = zip.getEntry("xl/sharedStrings.xml") ?: return emptyList()
        val out = ArrayList<String>()
        var bytes = 0L
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = true
        runCatching {
            val parser = factory.newSAXParser()
            zip.getInputStream(entry).use { input ->
                parser.parse(
                    input,
                    object : DefaultHandler() {
                        private val text = StringBuilder()
                        private var inText = false

                        override fun startElement(
                            uri: String?, localName: String?, qName: String?, attrs: Attributes?
                        ) {
                            val name = localName ?: qName
                            when (name) {
                                "si" -> text.setLength(0)
                                "t" -> inText = true
                            }
                        }

                        override fun characters(ch: CharArray, start: Int, length: Int) {
                            if (!inText) return
                            bytes += length
                            if (bytes <= MAX_SHARED_STRING_BYTES) text.append(ch, start, length)
                        }

                        override fun endElement(uri: String?, localName: String?, qName: String?) {
                            val name = localName ?: qName
                            when (name) {
                                "t" -> inText = false
                                "si" -> out.add(text.toString())
                            }
                            if (name == "si" && bytes > MAX_SHARED_STRING_BYTES) {
                                // Too many strings: stop growing, keep what we have.
                                throw SharedStringLimit()
                            }
                        }
                    }
                )
            }
        }
        return out
    }

    private class SharedStringLimit : RuntimeException()

    // ---------------------------------------------------------------------------------------
    // Worksheet
    // ---------------------------------------------------------------------------------------

    private fun readSheet(
        input: java.io.InputStream,
        name: String,
        styles: Styles?,
        shared: List<String>,
        date1904: Boolean
    ): SheetHtml.Sheet {
        val handler = SheetHandler(name, styles, shared, date1904)
        try {
            val factory = SAXParserFactory.newInstance()
            factory.isNamespaceAware = true
            factory.newSAXParser().parse(input, handler)
        } catch (_: Exception) {
            // A damaged sheet still shows whatever was read before the error.
        }
        return handler.toSheet()
    }

    private class SheetHandler(
        private val name: String,
        private val styles: Styles?,
        private val shared: List<String>,
        private val date1904: Boolean
    ) : DefaultHandler() {

        private val cells = ArrayList<SheetHtml.Cell>()
        private val merges = ArrayList<SheetHtml.Merge>()
        private val colWidths = ArrayList<Float>()
        private val value = StringBuilder()
        private val inlineText = StringBuilder()

        private var rowIndex = -1
        private var colIndex = -1
        private var cellType = ""
        private var styleIndex = 0
        private var inValue = false
        private var inInlineText = false
        private var inFormula = false
        private var sawCell = false

        override fun startElement(uri: String?, localName: String?, qName: String?, attrs: Attributes?) {
            when (val tag = localName ?: qName) {
                "row" -> {
                    val r = attrs?.getValue("r")?.toIntOrNull()
                    rowIndex = if (r != null) r - 1 else rowIndex + 1
                    colIndex = -1
                }
                "c" -> {
                    sawCell = true
                    val ref = attrs?.getValue("r")
                    colIndex = if (ref != null) columnOf(ref) else colIndex + 1
                    cellType = attrs?.getValue("t")?.lowercase().orEmpty()
                    styleIndex = attrs?.getValue("s")?.toIntOrNull() ?: 0
                    value.setLength(0)
                    inlineText.setLength(0)
                }
                "v" -> inValue = true
                "f" -> inFormula = true
                "t" -> if (sawCell) inInlineText = true
                "mergeCell" -> {
                    val ref = attrs?.getValue("ref")
                    parseMerge(ref)?.let { merges.add(it) }
                }
                "col" -> {
                    val min = attrs?.getValue("min")?.toIntOrNull() ?: return
                    val max = attrs?.getValue("max")?.toIntOrNull() ?: min
                    val width = attrs?.getValue("width")?.toFloatOrNull()
                    if (width != null) {
                        while (colWidths.size < max) colWidths.add(width)
                    }
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            when {
                inInlineText -> inlineText.append(ch, start, length)
                inValue && !inFormula -> value.append(ch, start, length)
            }
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            when (val tag = localName ?: qName) {
                "v" -> inValue = false
                "f" -> inFormula = false
                "t" -> inInlineText = false
                "c" -> {
                    emitCell()
                    sawCell = false
                }
            }
        }

        private fun emitCell() {
            val row = rowIndex.coerceAtLeast(0)
            val col = colIndex.coerceAtLeast(0)
            val style = styles?.styleAt(styleIndex)
            val raw = value.toString()
            val inline = inlineText.toString()
            if (raw.isEmpty() && inline.isEmpty()) return

            var numeric = false
            val display: String = when (cellType.lowercase()) {
                "s" -> {
                    val idx = raw.trim().toIntOrNull() ?: -1
                    shared.getOrNull(idx) ?: ""
                }
                "inlinestr" -> inline
                "str" -> raw
                "b" -> if (raw.trim() == "1" || raw.trim().equals("true", true)) "TRUE" else "FALSE"
                "e" -> raw
                "d" -> raw
                else -> {
                    val number = raw.trim().toDoubleOrNull()
                    if (number == null) {
                        raw
                    } else {
                        numeric = true
                        val fmt = style?.numFmt
                        ExcelNumberFormat.format(number, fmt, date1904)
                    }
                }
            }
            if (display.isEmpty()) return
            cells.add(
                SheetHtml.Cell(
                    row = row,
                    col = col,
                    text = display,
                    numeric = numeric && style?.align == null,
                    bold = style?.bold ?: false,
                    background = style?.background,
                    color = style?.color,
                    align = style?.align
                )
            )
        }

        fun toSheet(): SheetHtml.Sheet = SheetHtml.Sheet(
            name = name,
            cells = cells,
            merges = merges,
            colWidths = colWidths
        )
    }

    // ---------------------------------------------------------------------------------------
    // Tiny helpers
    // ---------------------------------------------------------------------------------------

    /** "BC12" -> 54 (0-based column index). */
    fun columnOf(ref: String): Int {
        var col = 0
        var seen = false
        for (c in ref) {
            if (c in 'A'..'Z') {
                col = col * 26 + (c - 'A' + 1)
                seen = true
            } else if (c in 'a'..'z') {
                col = col * 26 + (c - 'a' + 1)
                seen = true
            } else if (seen) {
                break
            }
        }
        return (col - 1).coerceAtLeast(0)
    }

    /** "A1:C2" -> Merge(0,1,0,2). */
    fun parseMerge(ref: String?): SheetHtml.Merge? {
        if (ref.isNullOrBlank()) return null
        val parts = ref.split(':')
        val first = cellRef(parts[0]) ?: return null
        val last = if (parts.size > 1) cellRef(parts[1]) ?: first else first
        val rowFirst = minOf(first.first, last.first)
        val rowLast = maxOf(first.first, last.first)
        val colFirst = minOf(first.second, last.second)
        val colLast = maxOf(first.second, last.second)
        if (rowFirst == rowLast && colFirst == colLast) return null
        return SheetHtml.Merge(rowFirst, rowLast, colFirst, colLast)
    }

    /** "B7" -> 6 to 1. */
    fun cellRef(ref: String): Pair<Int, Int>? {
        if (ref.isBlank()) return null
        var col = 0
        var rowStart = -1
        for ((i, c) in ref.withIndex()) {
            if (c in 'A'..'Z' || c in 'a'..'z') {
                col = col * 26 + (c.uppercaseChar() - 'A' + 1)
            } else {
                rowStart = i
                break
            }
        }
        if (rowStart < 0) return null
        val row = ref.substring(rowStart).toIntOrNull() ?: return null
        if (row <= 0) return null
        return (row - 1) to (col - 1).coerceAtLeast(0)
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
}
