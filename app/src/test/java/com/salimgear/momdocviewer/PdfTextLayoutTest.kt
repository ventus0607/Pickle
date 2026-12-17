package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.7 PDF search highlight + selectable text layer, tested with a real Korean PDF
 * (sample-korean.pdf generated with embedded Noto Sans CJK KR): the same document style as
 * 재직증명서(서남규).pdf ("담양군 담양읍 무정로 251-38").
 */
class PdfTextLayoutTest {

    private fun loadPages(): List<PdfPageText> {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("sample-korean.pdf")) {
            "missing test resource: sample-korean.pdf"
        }
        return stream.use { PdfTextExtractor.extractLayout(it) }
    }

    @Test
    fun extractsKoreanGlyphTextWithNormalizedRects() {
        val pages = loadPages()
        assertEquals(2, pages.size)
        val p1 = pages[0]
        val p2 = pages[1]
        println("PAGE1=" + p1.text.replace("\n", "\\n"))
        println("PAGE2=" + p2.text.replace("\n", "\\n"))
        assertTrue(p1.text, p1.text.contains("재직증명서"))
        assertTrue(p1.text, p1.text.contains("담양군 담양읍 무정로 251-38"))
        assertTrue(p2.text, p2.text.contains("현장소재지"))
        assertTrue(p2.text, p2.text.contains("담양군 담양읍 무정로 251-38"))
        for (g in p1.glyphs) {
            assertTrue("rect must be normalized: " + g.rect, g.rect.left in 0f..1f && g.rect.right in 0f..1f)
            assertTrue("rect must be normalized: " + g.rect, g.rect.top in 0f..1f && g.rect.bottom in 0f..1f)
            assertTrue(g.rect.left < g.rect.right)
            assertTrue(g.rect.top < g.rect.bottom)
        }
        // The 담양 line was drawn at baseline y=170pt on an 842pt page → normalized ~0.2.
        val match = PdfTextSearch.findMatches(p1, "담양", 0).first()
        val cy = match.rects.first().centerY
        assertTrue("centerY=$cy should be near the 담양 line", cy in 0.16f..0.24f)
        println("MATCH 담양 rect=" + match.rects + " text=" + match.text)
    }

    @Test
    fun findsEveryOccurrenceOnTheExactWords() {
        val pages = loadPages()
        val matches = PdfTextSearch.findAll(pages, "담양")
        // "담양군 담양읍" on page 1 and on page 2 → 4 occurrences, ordered.
        assertEquals(4, matches.size)
        assertEquals(listOf(0, 0, 1, 1), matches.map { it.page })
        assertEquals(listOf("담양", "담양", "담양", "담양"), matches.map { it.text })
        for (m in matches) {
            assertFalse(m.rects.isEmpty())
            for (r in m.rects) {
                assertTrue(r.left >= 0f && r.right <= 1f && r.top >= 0f && r.bottom <= 1f)
            }
        }
        // On the same line, the second "담양" (담양읍) is to the right of the first (담양군).
        val page1 = matches.filter { it.page == 0 }
        val firstLeft = page1[0].rects.first().left
        val secondLeft = page1[1].rects.first().left
        assertTrue("second 담양 should be right of first: $firstLeft vs $secondLeft", secondLeft > firstLeft + 0.02f)
        // Running text: the match on page 1 sits just after "주소: ".
        assertTrue(firstLeft > 0.1f && firstLeft < 0.4f)
        // Page 2 match is lower on the page (baseline 390pt vs 170pt).
        assertTrue(matches[2].rects.first().centerY > matches[0].rects.first().centerY + 0.2f)
    }

    @Test
    fun ignoresCaseWhitespaceAndTypographicHyphens() {
        val pages = loadPages()
        // Compact match: spaces removed from both query and page text.
        val compact = PdfTextSearch.findAll(pages, "담양군담양읍")
        assertEquals(2, compact.size)
        assertEquals(listOf(0, 1), compact.map { it.page })
        // The PDF stores U+2011 non-breaking hyphens in the date; a normal "-" still matches.
        val date = PdfTextSearch.findAll(pages, "2026-10-14")
        assertEquals(1, date.size)
        assertEquals(1, date[0].page)
        assertEquals("2026-10-14", date[0].text.replace('\u2011', '-'))
        assertTrue(PdfTextSearch.findAll(pages, "없는단어").isEmpty())
        assertTrue(PdfTextSearch.findAll(pages, "   ").isEmpty())
        assertTrue(PdfTextSearch.findAll(pages, "담양".uppercase()).isNotEmpty())
    }

    @Test
    fun matchSpanningTwoLinesReturnsRectForEachLine() {
        val page = PdfPageText(
            text = "첫 줄 신청\n서류 둘째 줄",
            glyphs = listOf(
                PdfGlyph("신", 4, 0, PdfRect(0.5f, 0.1f, 0.55f, 0.14f)),
                PdfGlyph("청", 5, 0, PdfRect(0.55f, 0.1f, 0.6f, 0.14f)),
                PdfGlyph("서", 7, 1, PdfRect(0.05f, 0.2f, 0.1f, 0.24f)),
                PdfGlyph("류", 8, 1, PdfRect(0.1f, 0.2f, 0.15f, 0.24f))
            ),
            lineCount = 2
        )
        val matches = PdfTextSearch.findMatches(page, "신청서류")
        assertEquals(1, matches.size)
        assertEquals(2, matches[0].rects.size)
        assertEquals(0.5f, matches[0].rects[0].left, 0.001f)
        assertEquals(0.15f, matches[0].rects[1].right, 0.001f)
    }

    @Test
    fun wordAndLineRangesForLongPressSelection() {
        val text = "현장소재지 : 담양군 담양읍 무정로 251-38\n둘째 줄"
        // Long-press inside 담양군 selects the whole word.
        assertEquals("담양군", text.substring(PdfSelection.wordRange(text, text.indexOf("양군"))!!.first, PdfSelection.wordRange(text, text.indexOf("양군"))!!.last + 1))
        val second = PdfSelection.wordRange(text, text.indexOf("담양읍"))!!
        assertEquals("담양읍", text.substring(second.first, second.last + 1))
        val number = PdfSelection.wordRange(text, text.indexOf("251"))!!
        assertEquals("251-38", text.substring(number.first, number.last + 1))
        // Pressing on the space after the colon walks to the next word.
        val onSpace = PdfSelection.wordRange(text, text.indexOf(": ") + 1)!!
        assertEquals("담양군", text.substring(onSpace.first, onSpace.last + 1))
        // Trailing whitespace has no word.
        assertEquals(null, PdfSelection.wordRange("abc   ", 5))
        val line = PdfSelection.lineRange(text, text.indexOf("무정로"))!!
        assertEquals("현장소재지 : 담양군 담양읍 무정로 251-38", text.substring(line.first, line.last + 1))
        assertNull(PdfSelection.wordRange("", 0))
    }
}
