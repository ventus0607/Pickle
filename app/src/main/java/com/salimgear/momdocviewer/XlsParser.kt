package com.salimgear.momdocviewer

import java.io.File

/**
 * Reads legacy Excel `.xls` files (BIFF8, Excel 97-2003) straight from the OLE2 container.
 *
 * Old office files are still everywhere in 실무 (HWP + Excel 97), and Android has no built-in
 * reader, so the BIFF record stream is decoded here: workbook globals (sheet list, shared
 * strings, cell formats, date system) and each worksheet's cell records
 * (`NUMBER` / `RK` / `MULRK` / `LABELSST` / `LABEL` / `BOOLERR` / `FORMULA` + cached `STRING`),
 * merged cells, column widths and basic cell styling.
 *
 * Numbers are shown through [ExcelNumberFormat], so `₩1,250,000` and `2024-01-05` look the way
 * Excel shows them instead of raw serials.
 */
object XlsParser {

    data class Result(val html: String, val sheetCount: Int, val truncated: Boolean)

    class UnsupportedXlsException(message: String) : Exception(message)

    fun toHtml(file: File, displayName: String): Result {
        val sheets = parse(file)
        val body = if (sheets.isEmpty()) {
            "<p>이 엑셀 파일에는 표시할 시트가 없어요.</p>\n"
        } else {
            SheetHtml.build(sheets).bodyHtml
        }
        return Result(DocHtml.build(body), sheets.size, sheets.isEmpty())
    }

    fun parse(file: File): List<SheetHtml.Sheet> {
        val bytes = file.readBytes()
        if (!Ole2File.isCompoundFile(bytes.copyOfRange(0, minOf(8, bytes.size)))) {
            // Some old exports are a raw BIFF stream without the OLE2 wrapper.
            return parseWorkbook(bytes, null)
        }
        val ole = try {
            Ole2File(bytes)
        } catch (_: Exception) {
            return emptyList()
        }
        val workbook = ole.stream("Workbook") ?: ole.stream("Book") ?: return emptyList()
        return parseWorkbook(workbook, ole)
    }

    // ---------------------------------------------------------------------------------------

    private data class Boundsheet(val name: String, val offset: Int, val type: Int)

    private data class XfFormat(val numFmtId: Int, val bold: Boolean, val align: String?)

    private class WorkbookState {
        val sheets = ArrayList<Boundsheet>()
        val sharedStrings = ArrayList<String>()
        val formats = HashMap<Int, String>()
        val xfs = ArrayList<XfFormat>()
        val fonts = ArrayList<Boolean>()
        var date1904 = false
    }

    private fun parseWorkbook(workbook: ByteArray, ole: Ole2File?): List<SheetHtml.Sheet> {
        val state = WorkbookState()
        var version = 0x0600
        var pos = 0
        var record = nextRecord(workbook, pos)
        while (record != null) {
            pos = record.end
            when (record.id) {
                BIFF_BOF -> {
                    if (record.length >= 4) {
                        version = u16(workbook, record.dataOffset)
                    }
                }
                BIFF_BOUNDSHEET -> {
                    if (record.length >= 8) {
                        val offset = u32(workbook, record.dataOffset).toInt()
                        val type = workbook[record.dataOffset + 5].toInt() and 0xFF
                        val name = shortUnicodeString(workbook, record.dataOffset + 6, record.length - 6)
                        state.sheets.add(Boundsheet(name.ifBlank { "시트${state.sheets.size + 1}" }, offset, type))
                    }
                }
                BIFF_SST -> {
                    // Gather the record and every CONTINUE that belongs to it.
                    val segments = ArrayList<ByteArray>()
                    segments.add(workbook.copyOfRange(record.dataOffset, record.dataOffset + record.length))
                    var scan = record.end
                    while (true) {
                        val cont = nextRecord(workbook, scan) ?: break
                        if (cont.id != BIFF_CONTINUE) break
                        segments.add(
                            workbook.copyOfRange(cont.dataOffset, cont.dataOffset + cont.length)
                        )
                        scan = cont.end
                    }
                    readSst(segments, state.sharedStrings)
                    pos = scan
                }
                BIFF_FORMAT -> {
                    if (record.length >= 4) {
                        val id = u16(workbook, record.dataOffset)
                        val code = unicodeString(workbook, record.dataOffset + 2, record.length - 2)
                        if (code.isNotEmpty()) state.formats[id] = code
                    }
                }
                BIFF_FONT -> {
                    val bold = record.length >= 4 &&
                        (u16(workbook, record.dataOffset + 2) and 0x01) != 0
                    val weight = if (record.length >= 6) u16(workbook, record.dataOffset + 4) else 400
                    state.fonts.add(bold || weight >= 700)
                }
                BIFF_XF -> {
                    if (record.length >= 8) {
                        val ifnt = u16(workbook, record.dataOffset)
                        val ifmt = u16(workbook, record.dataOffset + 2)
                        val alignByte = workbook[record.dataOffset + 6].toInt() and 0xFF
                        val horizontal = alignByte and 0x07
                        val align = when (horizontal) {
                            1 -> "left"
                            2 -> "center"
                            3 -> "right"
                            6 -> "center"
                            else -> null
                        }
                        state.xfs.add(XfFormat(ifmt, ifnt < state.fonts.size && state.fonts[ifnt], align))
                    }
                }
                BIFF_DATEMODE -> {
                    if (record.length >= 2) state.date1904 = u16(workbook, record.dataOffset) == 1
                }
                BIFF_EOF -> {
                    if (record.id == BIFF_EOF && state.sheets.isNotEmpty()) break
                    break
                }
            }
            record = nextRecord(workbook, pos)
        }

        if (version < 0x0600 && state.sheets.isEmpty()) {
            throw UnsupportedXlsException("예전 엑셀(5.0 이전) 형식이에요")
        }

        val out = ArrayList<SheetHtml.Sheet>()
        for (sheet in state.sheets) {
            if (sheet.type != 0) continue // charts / macro sheets
            val parsed = try {
                readSheet(workbook, sheet, state)
            } catch (_: Exception) {
                null
            } ?: continue
            if (parsed.cells.isEmpty() && parsed.merges.isEmpty()) continue
            out.add(parsed)
        }
        if (out.isEmpty() && ole != null) {
            throw UnsupportedXlsException("엑셀 시트를 읽지 못했어요")
        }
        return out
    }

    // ---------------------------------------------------------------------------------------
    // Worksheet records
    // ---------------------------------------------------------------------------------------

    private class PendingFormula(val row: Int, val col: Int, val xf: Int)

    private fun readSheet(
        workbook: ByteArray,
        sheet: Boundsheet,
        state: WorkbookState
    ): SheetHtml.Sheet? {
        if (sheet.offset <= 0 || sheet.offset >= workbook.size) return null
        val cells = ArrayList<SheetHtml.Cell>()
        val merges = ArrayList<SheetHtml.Merge>()
        val colWidths = ArrayList<Float>()
        var pendingFormula: PendingFormula? = null

        fun style(xf: Int): XfFormat? = state.xfs.getOrNull(xf)

        fun addNumber(row: Int, col: Int, xf: Int, value: Double) {
            val f = style(xf)
            val code = f?.let { state.formats[it.numFmtId] ?: ExcelNumberFormat.builtinFormat(it.numFmtId) }
            val text = ExcelNumberFormat.format(value, code, state.date1904)
            cells.add(
                SheetHtml.Cell(
                    row = row,
                    col = col,
                    text = text,
                    numeric = f?.align == null,
                    bold = f?.bold ?: false,
                    align = f?.align
                )
            )
        }

        fun addText(row: Int, col: Int, xf: Int, text: String) {
            if (text.isEmpty()) return
            val f = style(xf)
            cells.add(
                SheetHtml.Cell(
                    row = row,
                    col = col,
                    text = text,
                    bold = f?.bold ?: false,
                    align = f?.align
                )
            )
        }

        var pos = sheet.offset
        var record = nextRecord(workbook, pos)
        var guard = 0
        while (record != null && guard < 500_000) {
            guard++
            pos = record.end
            val base = record.dataOffset
            when (record.id) {
                BIFF_LABELSST -> if (record.length >= 10) {
                    val row = u16(workbook, base)
                    val col = u16(workbook, base + 2)
                    val xf = u16(workbook, base + 4)
                    val index = u32(workbook, base + 6).toInt()
                    addText(row, col, xf, state.sharedStrings.getOrNull(index) ?: "")
                }
                BIFF_LABEL -> if (record.length >= 9) {
                    val row = u16(workbook, base)
                    val col = u16(workbook, base + 2)
                    val xf = u16(workbook, base + 4)
                    val text = unicodeString(workbook, base + 6, record.length - 6)
                    addText(row, col, xf, text)
                }
                BIFF_NUMBER -> if (record.length >= 14) {
                    val row = u16(workbook, base)
                    val col = u16(workbook, base + 2)
                    val xf = u16(workbook, base + 4)
                    addNumber(row, col, xf, double(workbook, base + 6))
                }
                BIFF_RK -> if (record.length >= 10) {
                    val row = u16(workbook, base)
                    val col = u16(workbook, base + 2)
                    val xf = u16(workbook, base + 4)
                    addNumber(row, col, xf, decodeRk(u32(workbook, base + 6).toInt()))
                }
                BIFF_MULRK -> if (record.length >= 6) {
                    val row = u16(workbook, base)
                    val colFirst = u16(workbook, base + 2)
                    val count = (record.length - 6) / 6
                    for (i in 0 until count) {
                        val xf = u16(workbook, base + 4 + i * 6)
                        val rk = u32(workbook, base + 6 + i * 6).toInt()
                        addNumber(row, colFirst + i, xf, decodeRk(rk))
                    }
                }
                BIFF_BOOLERR -> if (record.length >= 8) {
                    val row = u16(workbook, base)
                    val col = u16(workbook, base + 2)
                    val xf = u16(workbook, base + 4)
                    val value = workbook[base + 6].toInt() and 0xFF
                    val isError = workbook[base + 7].toInt() and 0xFF
                    addText(row, col, xf, if (isError != 0) "#ERROR" else if (value != 0) "TRUE" else "FALSE")
                }
                BIFF_FORMULA -> if (record.length >= 14) {
                    val row = u16(workbook, base)
                    val col = u16(workbook, base + 2)
                    val xf = u16(workbook, base + 4)
                    val b6 = workbook[base + 12].toInt() and 0xFF
                    val b7 = workbook[base + 13].toInt() and 0xFF
                    if (b6 == 0xFF && b7 == 0xFF) {
                        // Result is not a number: STRING (0), BOOLEAN (1), ERROR (2), EMPTY (3).
                        val kind = workbook[base + 6].toInt() and 0xFF
                        when (kind) {
                            0 -> pendingFormula = PendingFormula(row, col, xf)
                            1 -> addText(row, col, xf, if ((workbook[base + 8].toInt() and 0xFF) != 0) "TRUE" else "FALSE")
                            2 -> addText(row, col, xf, "#ERROR")
                            else -> {}
                        }
                    } else {
                        addNumber(row, col, xf, double(workbook, base + 6))
                    }
                }
                BIFF_STRING -> {
                    val text = unicodeString(workbook, base, record.length)
                    val pending = pendingFormula
                    if (pending != null) {
                        addText(pending.row, pending.col, pending.xf, text)
                        pendingFormula = null
                    }
                }
                BIFF_MERGEDCELLS -> if (record.length >= 2) {
                    val count = u16(workbook, base)
                    for (i in 0 until count) {
                        val o = base + 2 + i * 8
                        if (o + 8 > base + record.length) break
                        val rowFirst = u16(workbook, o)
                        val rowLast = u16(workbook, o + 2)
                        val colFirst = u16(workbook, o + 4)
                        val colLast = u16(workbook, o + 6)
                        if (rowLast >= rowFirst && colLast >= colFirst) {
                            merges.add(SheetHtml.Merge(rowFirst, rowLast, colFirst, colLast))
                        }
                    }
                }
                BIFF_COLWIDTH -> if (record.length >= 6) {
                    val first = u16(workbook, base)
                    val last = u16(workbook, base + 2)
                    val width = u16(workbook, base + 4) / 256f
                    if (width > 0f) {
                        while (colWidths.size <= last) colWidths.add(width)
                        for (i in first..last) if (i < colWidths.size) colWidths[i] = width
                    }
                }
                BIFF_EOF -> break
            }
            record = nextRecord(workbook, pos)
        }

        return SheetHtml.Sheet(
            name = sheet.name,
            cells = cells,
            merges = merges,
            colWidths = colWidths
        )
    }

    // ---------------------------------------------------------------------------------------
    // Shared string table
    // ---------------------------------------------------------------------------------------

    private class Segments(val parts: List<ByteArray>) {
        var segment = 0
        var offset = 0

        private fun current(): ByteArray? = parts.getOrNull(segment)

        fun remaining(): Int {
            val p = current() ?: return 0
            return p.size - offset
        }

        fun ready(): Boolean {
            while (remaining() <= 0 && segment < parts.size - 1) {
                segment++
                offset = 0
            }
            return remaining() > 0
        }

        fun u8(): Int {
            if (!ready()) return 0
            return parts[segment][offset++].toInt() and 0xFF
        }

        fun u16(): Int {
            val lo = u8()
            val hi = u8()
            return lo or (hi shl 8)
        }

        fun u32(): Long {
            val a = u16().toLong()
            val b = u16().toLong()
            return a or (b shl 16)
        }

        fun skip(count: Int) {
            var left = count
            while (left > 0) {
                if (!ready()) return
                val take = minOf(left, remaining())
                offset += take
                left -= take
            }
        }

        /** Reads [cch] characters; a new segment starts with a fresh grbit byte. */
        fun chars(cch: Int, highStart: Boolean): String {
            val sb = StringBuilder(cch)
            var high = highStart
            var left = cch
            while (left > 0) {
                if (remaining() <= 0) {
                    if (segment >= parts.size - 1) break
                    segment++
                    offset = 0
                    high = (u8() and 0x01) != 0
                    continue
                }
                val bytesPerChar = if (high) 2 else 1
                val available = remaining() / bytesPerChar
                if (available <= 0) {
                    if (segment >= parts.size - 1) break
                    segment++
                    offset = 0
                    high = (u8() and 0x01) != 0
                    continue
                }
                val take = minOf(left, available)
                val p = parts[segment]
                if (high) {
                    for (i in 0 until take) {
                        val code = (p[offset].toInt() and 0xFF) or ((p[offset + 1].toInt() and 0xFF) shl 8)
                        sb.append(code.toChar())
                        offset += 2
                    }
                } else {
                    for (i in 0 until take) {
                        sb.append((p[offset].toInt() and 0xFF).toChar())
                        offset++
                    }
                }
                left -= take
            }
            return sb.toString()
        }
    }

    private fun readSst(segments: List<ByteArray>, out: MutableList<String>) {
        if (segments.isEmpty()) return
        val cursor = Segments(segments)
        cursor.u32() // total refs
        val unique = cursor.u32().toInt()
        var i = 0
        while (i < unique && i < MAX_SHARED_STRINGS) {
            if (!cursor.ready()) break
            val cch = cursor.u16()
            val flags = cursor.u8()
            val high = (flags and 0x01) != 0
            val extended = (flags and 0x04) != 0
            val rich = (flags and 0x08) != 0
            val runCount = if (rich) cursor.u16() else 0
            val extBytes = if (extended) cursor.u32().toInt() else 0
            out.add(cursor.chars(cch, high))
            if (runCount > 0) cursor.skip(runCount * 4)
            if (extBytes > 0) cursor.skip(extBytes)
            i++
        }
    }

    // ---------------------------------------------------------------------------------------
    // BIFF primitives
    // ---------------------------------------------------------------------------------------

    private data class Rec(val id: Int, val dataOffset: Int, val length: Int, val end: Int)

    private fun nextRecord(bytes: ByteArray, pos: Int): Rec? {
        if (pos < 0 || pos + 4 > bytes.size) return null
        val id = u16(bytes, pos)
        var length = u16(bytes, pos + 2)
        var dataOffset = pos + 4
        if (dataOffset + length > bytes.size) length = bytes.size - dataOffset
        if (length < 0) return null
        return Rec(id, dataOffset, length, dataOffset + length)
    }

    private fun u16(bytes: ByteArray, offset: Int): Int {
        if (offset + 2 > bytes.size) return 0
        return (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun u32(bytes: ByteArray, offset: Int): Long {
        if (offset + 4 > bytes.size) return 0L
        return (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)
    }

    fun double(bytes: ByteArray, offset: Int): Double =
        Double.fromBits(u64(bytes, offset))

    private fun u64(bytes: ByteArray, offset: Int): Long {
        if (offset + 8 > bytes.size) return 0L
        var value = 0L
        for (i in 7 downTo 0) {
            value = (value shl 8) or (bytes[offset + i].toLong() and 0xFF)
        }
        return value
    }

    /** BIFF "XLUnicodeString": 16-bit length, flags, then 1- or 2-byte characters. */
    fun unicodeString(bytes: ByteArray, offset: Int, available: Int): String {
        if (available < 3) return ""
        val cch = u16(bytes, offset)
        val flags = bytes[offset + 2].toInt() and 0xFF
        val high = (flags and 0x01) != 0
        var p = offset + 3
        val sb = StringBuilder(cch)
        for (i in 0 until cch) {
            if (high) {
                if (p + 1 >= offset + available) break
                sb.append(u16(bytes, p).toChar())
                p += 2
            } else {
                if (p >= offset + available) break
                sb.append((bytes[p].toInt() and 0xFF).toChar())
                p++
            }
        }
        return sb.toString()
    }

    /** BIFF "ShortXLUnicodeString" (8-bit length) used by BOUNDSHEET names. */
    private fun shortUnicodeString(bytes: ByteArray, offset: Int, available: Int): String {
        if (available < 2) return ""
        val cch = bytes[offset].toInt() and 0xFF
        val flags = bytes[offset + 1].toInt() and 0xFF
        val high = (flags and 0x01) != 0
        var p = offset + 2
        val sb = StringBuilder(cch)
        for (i in 0 until cch) {
            if (high) {
                if (p + 1 >= offset + available) break
                sb.append(u16(bytes, p).toChar())
                p += 2
            } else {
                if (p >= offset + available) break
                sb.append((bytes[p].toInt() and 0xFF).toChar())
                p++
            }
        }
        return sb.toString()
    }

    /** RK number: 30-bit integer or top-30-bits-of-a-double, optionally scaled by 1/100. */
    fun decodeRk(raw: Int): Double {
        val divided = (raw and 0x01) == 1
        val isInt = (raw and 0x02) == 2
        val value: Double = if (isInt) {
            (raw shr 2).toDouble()
        } else {
            // Upper 30 bits of an IEEE-754 double.
            val bits = (raw.toLong() and 0xFFFFFFFCL) shl 32
            Double.fromBits(bits)
        }
        return if (divided) value / 100.0 else value
    }

    private const val MAX_SHARED_STRINGS = 200_000

    private const val BIFF_BOF = 0x0809
    private const val BIFF_EOF = 0x000A
    private const val BIFF_BOUNDSHEET = 0x0085
    private const val BIFF_SST = 0x00FC
    private const val BIFF_CONTINUE = 0x003C
    private const val BIFF_FORMAT = 0x041E
    private const val BIFF_XF = 0x00E0
    private const val BIFF_FONT = 0x0031
    private const val BIFF_DATEMODE = 0x0022
    private const val BIFF_LABELSST = 0x00FD
    private const val BIFF_LABEL = 0x0204
    private const val BIFF_NUMBER = 0x0203
    private const val BIFF_RK = 0x027E
    private const val BIFF_MULRK = 0x00BD
    private const val BIFF_BOOLERR = 0x0205
    private const val BIFF_FORMULA = 0x0006
    private const val BIFF_STRING = 0x0207
    private const val BIFF_MERGEDCELLS = 0x00E5
    private const val BIFF_COLWIDTH = 0x007D
}
