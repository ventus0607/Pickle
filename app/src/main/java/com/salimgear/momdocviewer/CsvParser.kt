package com.salimgear.momdocviewer

import java.io.File

/**
 * CSV / TSV reader for KakaoTalk and mail attachments.
 *
 * Handles comma, tab and semicolon separated files, quoted fields with embedded separators and
 * line breaks (`""` escapes a quote), CRLF/LF line endings, and the file's own encoding through
 * [TextDecoder] (UTF-8 and EUC-KR/CP949 both work).
 */
object CsvParser {

    data class Result(val html: String, val rows: Int, val columns: Int, val truncated: Boolean)

    private const val MAX_ROWS = 4000
    private const val MAX_COLUMNS = 80

    fun toHtml(file: File, displayName: String): Result {
        val decoded = TextDecoder.decode(file.readBytes())
        val text = decoded.text
        val delimiter = detectDelimiter(text)
        val rows = parse(text, delimiter)
        val sheet = toSheet(rows, displayName.substringBeforeLast('.', "표"))
        val built = SheetHtml.build(listOf(sheet))
        return Result(DocHtml.build(built.bodyHtml), rows.size, sheet.maxCol + 1, built.truncated)
    }

    /** Picks the separator that splits the first lines into the most consistent columns. */
    fun detectDelimiter(text: String): Char {
        val sample = text.lineSequence().take(8).toList()
        if (sample.isEmpty()) return ','
        val candidates = charArrayOf(',', '\t', ';', '|')
        var best = ','
        var bestScore = -1.0
        for (candidate in candidates) {
            val counts = sample.map { line -> countOutsideQuotes(line, candidate) }
            val nonZero = counts.filter { it > 0 }
            if (nonZero.isEmpty()) continue
            val avg = nonZero.average()
            val variance = nonZero.map { (it - avg) * (it - avg) }.average()
            val score = avg * nonZero.size - variance
            if (score > bestScore) {
                bestScore = score
                best = candidate
            }
        }
        return best
    }

    private fun countOutsideQuotes(line: String, delimiter: Char): Int {
        var count = 0
        var inQuotes = false
        for (c in line) {
            when {
                c == '"' -> inQuotes = !inQuotes
                c == delimiter && !inQuotes -> count++
            }
        }
        return count
    }

    /** RFC 4180 style parser. Never throws; unbalanced quotes simply end the field at EOF. */
    fun parse(text: String, delimiter: Char = ','): List<List<String>> {
        val rows = ArrayList<List<String>>()
        val row = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        val length = text.length

        fun endField() {
            row.add(field.toString())
            field.setLength(0)
        }

        fun endRow() {
            endField()
            if (row.any { it.isNotEmpty() }) rows.add(ArrayList(row))
            row.clear()
        }

        while (i < length) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < length && text[i + 1] == '"') {
                        field.append('"')
                        i += 2
                        continue
                    }
                    inQuotes = false
                    i++
                    continue
                }
                field.append(c)
                i++
            } else {
                when (c) {
                    '"' -> {
                        inQuotes = true
                        i++
                    }
                    delimiter -> {
                        endField()
                        i++
                    }
                    '\r' -> {
                        if (i + 1 < length && text[i + 1] == '\n') i++
                        endRow()
                        i++
                    }
                    '\n' -> {
                        endRow()
                        i++
                    }
                    else -> {
                        field.append(c)
                        i++
                    }
                }
            }
            if (rows.size > MAX_ROWS * 4) break // hard safety net for pathological files
        }
        if (field.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }

    fun toSheet(rows: List<List<String>>, name: String): SheetHtml.Sheet {
        val cells = ArrayList<SheetHtml.Cell>()
        val maxRow = minOf(rows.size, MAX_ROWS)
        var maxCol = 0
        for (r in 0 until maxRow) {
            val row = rows[r]
            val cols = minOf(row.size, MAX_COLUMNS)
            if (cols > maxCol) maxCol = cols
            for (c in 0 until cols) {
                val value = row[c]
                if (value.isEmpty()) continue
                val number = value.trim().toDoubleOrNull()
                cells.add(
                    SheetHtml.Cell(
                        row = r,
                        col = c,
                        text = value,
                        numeric = number != null,
                        bold = r == 0
                    )
                )
            }
        }
        return SheetHtml.Sheet(name = name, cells = cells)
    }
}
