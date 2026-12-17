package com.salimgear.momdocviewer

import java.util.Locale

/**
 * Turns spreadsheet rows into the A4 HTML page used by [DocHtml].
 *
 * The table is drawn with real `<table>` markup so the sheet keeps its merged cells
 * (colspan/rowspan), column widths, cell colours and right-aligned numbers. One sheet per page,
 * with a tappable sheet index at the top; wide sheets scroll sideways inside their page instead
 * of shrinking the text to nothing.
 *
 * Pure JVM code so [XlsxParser], [XlsParser] and [CsvParser] can all be unit tested.
 */
object SheetHtml {

    data class Cell(
        val row: Int,
        val col: Int,
        val text: String,
        val numeric: Boolean = false,
        val bold: Boolean = false,
        val background: String? = null,
        val color: String? = null,
        val align: String? = null
    )

    data class Merge(val rowFirst: Int, val rowLast: Int, val colFirst: Int, val colLast: Int)

    data class Sheet(
        val name: String,
        val cells: List<Cell>,
        val merges: List<Merge> = emptyList(),
        /** Column widths in Excel character units (8.43 = default), empty when unknown. */
        val colWidths: List<Float> = emptyList()
    ) {
        val maxRow: Int get() = maxOf(
            cells.maxOfOrNull { it.row } ?: 0,
            merges.maxOfOrNull { it.rowLast } ?: 0
        )

        val maxCol: Int get() = maxOf(
            cells.maxOfOrNull { it.col } ?: 0,
            merges.maxOfOrNull { it.colLast } ?: 0
        )
    }

    data class Limits(
        val maxRows: Int = 4000,
        val maxCols: Int = 130,
        val maxCells: Int = 120_000
    )

    data class Build(val bodyHtml: String, val truncated: Boolean, val cellCount: Int)

    fun build(sheets: List<Sheet>, limits: Limits = Limits()): Build {
        val sb = StringBuilder()
        var truncated = false
        var shownCells = 0
        val visible = sheets.filter { it.cells.isNotEmpty() || it.merges.isNotEmpty() }

        if (visible.size > 1) {
            sb.append("<div class=\"sheet-index\"><b>📑 시트 ")
                .append(visible.size).append("개</b><br>")
            visible.forEachIndexed { index, sheet ->
                if (index > 0) sb.append(" · ")
                sb.append("<a class=\"inlink\" href=\"#sheet-").append(index + 1).append("\">")
                    .append(DocHtml.escapeHtml("${index + 1}. ${sheet.name}"))
                    .append("</a>")
            }
            sb.append("</div>\n")
        }

        visible.forEachIndexed { index, sheet ->
            if (index > 0) sb.append("<hr class=\"pagebreak\">\n")
            val rows = (sheet.maxRow + 1).coerceAtLeast(1)
            val cols = (sheet.maxCol + 1).coerceAtLeast(1)
            if (rows > limits.maxRows || cols > limits.maxCols) truncated = true

            sb.append("<h2 class=\"sheet-title\" id=\"sheet-").append(index + 1).append("\">")
                .append(DocHtml.escapeHtml(sheet.name)).append("</h2>\n")
            sb.append("<div class=\"sheet-meta\">")
                .append(formatCount(rows)).append("행 × ").append(cols).append("열")
                .append("</div>\n")

            val rendered = renderSheet(sheet, limits, shownCells)
            shownCells += rendered.cellCount
            if (rendered.truncated) truncated = true
            sb.append(rendered.html)
        }

        if (truncated) {
            sb.append("<div class=\"sheet-warn\">표가 아주 커서 앞부분만 보여 드려요. ")
                .append("전체 내용은 PC에서 확인해 주세요.</div>\n")
        }
        if (visible.isEmpty()) {
            sb.append("<p>시트에 표시할 내용이 없어요.</p>\n")
        }
        return Build(sb.toString(), truncated, shownCells)
    }

    private data class Rendered(val html: String, val truncated: Boolean, val cellCount: Int)

    private fun renderSheet(sheet: Sheet, limits: Limits, alreadyShown: Int): Rendered {
        val maxRow = minOf(sheet.maxRow, limits.maxRows - 1)
        val maxCol = minOf(sheet.maxCol, limits.maxCols - 1)
        var truncated = sheet.maxRow > maxRow || sheet.maxCol > maxCol

        val cellMap = HashMap<Long, Cell>(sheet.cells.size * 2)
        for (cell in sheet.cells) {
            if (cell.row > maxRow || cell.col > maxCol) {
                truncated = true
                continue
            }
            cellMap[key(cell.row, cell.col)] = cell
        }

        // Merge spans that start inside the visible window; hide the cells they cover.
        val spanStart = HashMap<Long, Merge>()
        val covered = HashSet<Long>()
        for (merge in sheet.merges) {
            if (merge.rowFirst > maxRow || merge.colFirst > maxCol) continue
            val rowLast = minOf(merge.rowLast, maxRow)
            val colLast = minOf(merge.colLast, maxCol)
            if (rowLast < merge.rowFirst || colLast < merge.colFirst) continue
            val clipped = merge.copy(rowLast = rowLast, colLast = colLast)
            spanStart[key(clipped.rowFirst, clipped.colFirst)] = clipped
            for (r in clipped.rowFirst..clipped.rowLast) {
                for (c in clipped.colFirst..clipped.colLast) {
                    if (r == clipped.rowFirst && c == clipped.colFirst) continue
                    covered.add(key(r, c))
                }
            }
        }

        val sb = StringBuilder(64 * 1024)
        sb.append("<div class=\"sheet-wrap\"><table class=\"sheet\">")
        val widths = usableWidths(sheet, maxCol)
        if (widths != null) {
            sb.append("<colgroup>")
            widths.forEach { w ->
                sb.append("<col style=\"width:").append(String.format(Locale.US, "%.0f", w)).append("px\">")
            }
            sb.append("</colgroup>")
        }
        sb.append("<tbody>\n")

        var cellCount = 0
        var row = 0
        while (row <= maxRow) {
            if (alreadyShown + cellCount >= limits.maxCells) {
                truncated = true
                break
            }
            sb.append("<tr>")
            var col = 0
            // How far this row has content (used to avoid drawing thousands of empty cells).
            val rowEnd = rowContentEnd(sheet, cellMap, covered, row, maxCol)
            while (col <= maxCol) {
                val k = key(row, col)
                val span = spanStart[k]
                if (span != null) {
                    val cell = cellMap[k]
                    sb.append("<td")
                    if (span.colLast > col) sb.append(" colspan=\"").append(span.colLast - col + 1).append('"')
                    if (span.rowLast > row) sb.append(" rowspan=\"").append(span.rowLast - row + 1).append('"')
                    appendCellStyle(sb, cell)
                    sb.append('>').append(cellText(cell)).append("</td>")
                    cellCount++
                    col = span.colLast + 1
                    continue
                }
                if (k in covered) {
                    col++
                    continue
                }
                if (col > rowEnd) break
                val cell = cellMap[k]
                sb.append("<td")
                appendCellStyle(sb, cell)
                sb.append('>').append(cellText(cell)).append("</td>")
                if (cell != null) cellCount++
                col++
            }
            // Emit the span of a merge that starts before the row's last cell but extends beyond.
            sb.append("</tr>\n")
            row++
        }
        sb.append("</tbody></table></div>\n")
        return Rendered(sb.toString(), truncated, cellCount)
    }

    /** Column widths in px (Excel character units × 7 + padding), padded up to the last column. */
    private fun usableWidths(sheet: Sheet, maxCol: Int): List<Float>? {
        if (sheet.colWidths.isEmpty()) return null
        val out = ArrayList<Float>(maxCol + 1)
        for (i in 0..maxCol) {
            val w = sheet.colWidths.getOrNull(i) ?: 8.43f
            out.add((w * 7f + 8f).coerceIn(28f, 320f))
        }
        return out
    }

    private fun rowContentEnd(
        sheet: Sheet,
        cells: Map<Long, Cell>,
        covered: Set<Long>,
        row: Int,
        maxCol: Int
    ): Int {
        var end = -1
        for (c in 0..maxCol) {
            val k = key(row, c)
            if (cells.containsKey(k) || covered.contains(k)) end = c
        }
        // Merges that start on this row may reach further right.
        for (merge in sheet.merges) {
            if (merge.rowFirst == row) end = maxOf(end, minOf(merge.colLast, maxCol))
        }
        return end
    }

    private fun appendCellStyle(sb: StringBuilder, cell: Cell?) {
        if (cell == null) return
        val classes = ArrayList<String>(2)
        if (cell.numeric) classes.add("n")
        if (cell.bold) classes.add("b")
        if (classes.isNotEmpty()) sb.append(" class=\"").append(classes.joinToString(" ")).append('"')
        val style = StringBuilder()
        if (cell.background != null) style.append("background:").append(cell.background).append(';')
        if (cell.color != null) style.append("color:").append(cell.color).append(';')
        if (cell.align != null) style.append("text-align:").append(cell.align).append(';')
        if (style.isNotEmpty()) sb.append(" style=\"").append(style).append('"')
    }

    private fun cellText(cell: Cell?): String {
        val text = cell?.text ?: return "&nbsp;"
        if (text.isEmpty()) return "&nbsp;"
        return DocHtml.escapeHtml(text).replace("\r\n", "\n").replace("\n", "<br>")
    }

    private fun formatCount(value: Int): String =
        String.format(Locale.KOREA, "%,d", value)

    private fun key(row: Int, col: Int): Long = (row.toLong() shl 20) or (col.toLong() and 0xFFFFF)
}
