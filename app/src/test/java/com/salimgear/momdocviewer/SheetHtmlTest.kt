package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spreadsheet HTML: merged cells, numeric alignment, sheet index and escaping. */
class SheetHtmlTest {

    private fun sheet(): SheetHtml.Sheet = SheetHtml.Sheet(
        name = "매출",
        cells = listOf(
            SheetHtml.Cell(0, 0, "항목", bold = true),
            SheetHtml.Cell(0, 1, "금액", bold = true),
            SheetHtml.Cell(1, 0, "A4 <용지>"),
            SheetHtml.Cell(1, 1, "1,250,000", numeric = true),
            SheetHtml.Cell(2, 0, "합계", background = "#FFE0E0"),
            SheetHtml.Cell(2, 1, "1,250,000", numeric = true)
        ),
        merges = listOf(SheetHtml.Merge(2, 2, 0, 0)),
        colWidths = listOf(18f, 14f)
    )

    @Test
    fun rendersTableWithHeaderAndNumbers() {
        val built = SheetHtml.build(listOf(sheet()))
        val html = built.bodyHtml
        assertTrue(html.contains("<table class=\"sheet\">"))
        assertTrue(html.contains("class=\"b\""))
        assertTrue(html.contains("class=\"n\""))
        assertTrue(html.contains("항목"))
        assertTrue(html.contains("1,250,000"))
        assertTrue(html.contains("background:#FFE0E0"))
        assertTrue(html.contains("<colgroup>"))
        assertTrue(html.contains("3행 × 2열"))
        assertEquals(false, built.truncated)
    }

    @Test
    fun escapesCellText() {
        val html = SheetHtml.build(listOf(sheet())).bodyHtml
        assertTrue(html.contains("A4 &lt;용지&gt;"))
        assertTrue(!html.contains("A4 <용지>"))
    }

    @Test
    fun addsAnIndexOnlyForSeveralSheets() {
        val one = SheetHtml.build(listOf(sheet())).bodyHtml
        assertTrue(!one.contains("sheet-index"))
        val two = SheetHtml.build(
            listOf(sheet(), sheet().copy(name = "재고"))
        ).bodyHtml
        assertTrue(two.contains("sheet-index"))
        assertTrue(two.contains("#sheet-2"))
        assertTrue(two.contains("class=\"pagebreak\""))
    }

    @Test
    fun mergesProduceSpansAndHidesCoveredCells() {
        val sheet = SheetHtml.Sheet(
            name = "병합",
            cells = listOf(
                SheetHtml.Cell(0, 0, "제목"),
                SheetHtml.Cell(0, 1, "숨김"),
                SheetHtml.Cell(1, 0, "가"),
                SheetHtml.Cell(1, 1, "나")
            ),
            merges = listOf(SheetHtml.Merge(0, 0, 0, 1))
        )
        val html = SheetHtml.build(listOf(sheet)).bodyHtml
        assertTrue(html.contains("colspan=\"2\""))
        assertTrue(!html.contains("숨김"))
    }

    @Test
    fun truncatesVeryLargeSheets() {
        val cells = (0 until 60).map { SheetHtml.Cell(it, 0, "값$it") }
        val built = SheetHtml.build(
            listOf(SheetHtml.Sheet("큰 표", cells)),
            SheetHtml.Limits(maxRows = 10)
        )
        assertTrue(built.truncated)
        assertTrue(built.bodyHtml.contains("앞부분만"))
    }
}
