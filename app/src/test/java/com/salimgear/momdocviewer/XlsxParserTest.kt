package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** `.xlsx` reader: sheets, merged cells, dates, currency, percent formats and column widths. */
class XlsxParserTest {

    private fun sample(): File {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("sample-sheet.xlsx")) {
            "missing test resource: sample-sheet.xlsx"
        }
        val tmp = File.createTempFile("sample-sheet", ".xlsx")
        stream.use { input -> tmp.outputStream().use { out -> input.copyTo(out) } }
        tmp.deleteOnExit()
        return tmp
    }

    @Test
    fun readsEverySheetWithItsName() {
        val sheets = XlsxParser.parse(sample())
        assertEquals(2, sheets.size)
        assertEquals("매출내역", sheets[0].name)
        assertEquals("달성률", sheets[1].name)
    }

    @Test
    fun rendersMergedTitleAndHeader() {
        val html = XlsxParser.toHtml(sample(), "sample-sheet.xlsx").html
        assertTrue(html.contains("2026년 12월 매출 정리"))
        assertTrue(html.contains("colspan=\"5\""))
        assertTrue(html.contains(">날짜<"))
        assertTrue(html.contains(">금액<"))
    }

    @Test
    fun formatsDatesCurrencyAndPercentLikeExcel() {
        val html = XlsxParser.toHtml(sample(), "sample-sheet.xlsx").html
        assertTrue(html.contains("2026-12-01"))
        assertTrue(html.contains("1,250,000원"))
        assertTrue(html.contains("85.6%"))
        assertTrue(html.contains("12.50"))
        assertFalse(html.contains("46023")) // the raw date serial must never leak
    }

    @Test
    fun showsASheetIndexForWorkbooksWithSeveralSheets() {
        val html = XlsxParser.toHtml(sample(), "sample-sheet.xlsx").html
        assertTrue(html.contains("class=\"sheet-index\""))
        assertTrue(html.contains("#sheet-1"))
        assertTrue(html.contains("#sheet-2"))
        // DocHtml splits the sheets onto separate A4 pages, so two .sheet blocks remain.
        assertEquals(2, Regex("<div class=\"sheet\"").findAll(html).count())
    }

    @Test
    fun readsSharedStringTableAndCachedFormulaValues() {
        val stream = checkNotNull(
            javaClass.classLoader?.getResourceAsStream("sample-excel-saved.xlsx")
        ) { "missing test resource: sample-excel-saved.xlsx" }
        val tmp = File.createTempFile("sample-excel-saved", ".xlsx")
        stream.use { input -> tmp.outputStream().use { out -> input.copyTo(out) } }
        tmp.deleteOnExit()
        val html = XlsxParser.toHtml(tmp, "sample-excel-saved.xlsx").html
        assertTrue(html.contains("2026년 정산 내역"))
        assertTrue(html.contains("홍길동"))
        assertTrue(html.contains("김수용"))
        assertTrue(html.contains("2026-12-03"))
        assertTrue(html.contains("1,250,000원"))
        // The formula cell shows its cached value, not the formula text.
        assertTrue(html.contains("1,630,000원"))
    }

    @Test
    fun cellReferencesAreDecoded() {
        assertEquals(0, XlsxParser.columnOf("A1"))
        assertEquals(25, XlsxParser.columnOf("Z9"))
        assertEquals(27, XlsxParser.columnOf("AB3"))
        assertEquals(0 to 0, XlsxParser.cellRef("A1"))
        val merge = XlsxParser.parseMerge("B2:D4")
        assertEquals(1, merge?.rowFirst)
        assertEquals(3, merge?.rowLast)
        assertEquals(1, merge?.colFirst)
        assertEquals(3, merge?.colLast)
        assertEquals(null, XlsxParser.parseMerge("A1:A1"))
    }
}
