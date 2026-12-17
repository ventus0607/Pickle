package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * `.xls` (BIFF8 / OLE2) reader.
 *
 * `sample-old.xls` is produced with xlwt and contains two sheets, Korean text in the shared
 * string table, `#,##0` and `YYYY-MM-DD` number formats and a merged title row — the practical
 * minimum for the documents 새빛컨설팅 receives from older government offices.
 */
class XlsParserTest {

    private fun sample(): File {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("sample-old.xls")) {
            "missing test resource: sample-old.xls"
        }
        val tmp = File.createTempFile("sample-old", ".xls")
        stream.use { input -> tmp.outputStream().use { out -> input.copyTo(out) } }
        tmp.deleteOnExit()
        return tmp
    }

    @Test
    fun opensTheOle2ContainerAndListsSheets() {
        val file = sample()
        assertTrue(Ole2File.isCompoundFile(file))
        val ole = Ole2File(file.readBytes())
        assertTrue(ole.streamNames().any { it.equals("Workbook", ignoreCase = true) })
        val sheets = XlsParser.parse(file)
        assertEquals(2, sheets.size)
        assertEquals("거래처", sheets[0].name)
        assertEquals("달성률", sheets[1].name)
    }

    @Test
    fun readsSharedStringsNumbersAndDates() {
        val html = XlsParser.toHtml(sample(), "sample-old.xls").html
        assertTrue(html.contains("2026년 거래처 현황"))
        assertTrue(html.contains("새빛전기"))
        assertTrue(html.contains("김수용"))
        assertTrue(html.contains("12,500,000"))
        assertTrue(html.contains("2026-03-04"))
        assertTrue(html.contains("85.6%"))
        assertTrue(html.contains("93.2%"))
    }

    @Test
    fun keepsMergedCellsAndBoldHeader() {
        val sheets = XlsParser.parse(sample())
        val merges = sheets[0].merges
        assertTrue(merges.any { it.rowFirst == 0 && it.rowLast == 0 && it.colFirst == 0 && it.colLast == 3 })
        val html = XlsParser.toHtml(sample(), "sample-old.xls").html
        assertTrue(html.contains("colspan=\"4\""))
        assertTrue(html.contains("class=\"b\""))
    }

    @Test
    fun decodesRkNumbers() {
        // 1234.0 encoded as an integer RK: (1234 << 2) | 0x02
        assertEquals(1234.0, XlsParser.decodeRk((1234 shl 2) or 0x02), 0.0001)
        // 12.5 encoded as 1250 with the /100 flag: ((1250 << 2) | 0x03)
        assertEquals(12.5, XlsParser.decodeRk((1250 shl 2) or 0x03), 0.0001)
    }
}
