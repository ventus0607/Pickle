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

    // ------------------------- v1.7.1 highlight geometry -------------------------

    /** sample-scaled-hwp.pdf: page 1은 A4 세로(595x842), page 2는 /Rotate 90이라 가로(842x595). */
    private fun loadScaledPages(): List<PdfPageText> {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("sample-scaled-hwp.pdf")) {
            "missing test resource: sample-scaled-hwp.pdf"
        }
        return stream.use { PdfTextExtractor.extractLayout(it) }
    }

    private fun PdfRect.widthPt(pageWidth: Float) = width * pageWidth
    private fun PdfRect.heightPt(pageHeight: Float) = height * pageHeight
    private fun PdfRect.topPt(pageHeight: Float) = top * pageHeight
    private fun PdfRect.leftPt(pageWidth: Float) = left * pageWidth

    /**
     * 한컴(HWP) 내보내기처럼 본문이 축소된 좌표계(q 0.25 ... cm) 안에 있고 Tf 크기만 4배인
     * PDF(화면의 제목은 30pt): 강조 상자가 글자 높이(30pt)에 맞아야 한다.
     * 고치기 전에는 TextPosition.fontSizeInPt(120)를 그대로 써서 높이가 132pt, 위로 105pt
     * 밀린 기둥 모양이 나왔다.
     */
    @Test
    fun hwpScaledHeadingHighlightFollowsTheDrawnGlyphSize() {
        val page = loadScaledPages()[0]
        val w = 595f
        val h = 842f
        val match = PdfTextSearch.findMatches(page, "재직증명서").first()
        val rect = match.rects.single()
        // 화면에 그려진 제목: 30pt, 기준선은 위에서 120pt.
        assertEquals(30f, rect.heightPt(h), 3f)
        assertEquals(120f - 0.88f * 30f, rect.topPt(h), 2.5f)
        assertEquals(72f, rect.leftPt(w), 1.5f)
        assertTrue("제목 폭이 글자 폭이어야 한다: ${rect.widthPt(w)}", rect.widthPt(w) in 130f..150f)
    }

    /**
     * 같은 문서의 작은 본문(화면 11pt)도 글자 높이에 맞아야 한다. 이 PDF의 폰트는
     * FontDescriptor /FontBBox가 실제 em의 약 2.7배로 적혀 있어(한글 폰트에서 흔한 모양)
     * TextPosition.heightDir도 31.8pt로 부풀어 있다 — 그래도 상자는 11pt 글자를 따라야 한다.
     */
    @Test
    fun bodyLineStaysTightWhenTheFontBBoxIsInflated() {
        val page = loadScaledPages()[0]
        val w = 595f
        val h = 842f
        val match = PdfTextSearch.findMatches(page, "주소").first()
        val rect = match.rects.single()
        assertEquals(11f, rect.heightPt(h), 1.5f)
        assertEquals(170f - 0.88f * 11f, rect.topPt(h), 2f)
        assertEquals(72f, rect.leftPt(w), 1.5f)
        // 세로로 부푼 상자(예전 증상)가 아니라는 것을 명시적으로 확인한다.
        assertTrue("높이가 글자 크기의 1.3배를 넘으면 안 된다: ${rect.heightPt(h)}", rect.heightPt(h) < 11f * 1.3f)
        // 크기가 제대로 잡히면 제목과 본문이 다른 줄로 갈린다.
        assertTrue(page.text, page.text.contains("재직증명서\n주소: 담양군 담양읍 무정로 251-38"))
    }

    /**
     * 표 왼쪽에 90° 돌려 세로로 쌓은 라벨("재직사항"). 글자 하나가 아니라 세로 기둥 전체를
     * 덮어야 하고, 가로 위치는 라벨이 있는 열(왼쪽 끝)이어야 한다.
     * 고치기 전에는 TextPosition.xDirAdj가 세로 좌표라 상자가 페이지 오른쪽 끝으로 밀렸다.
     */
    @Test
    fun verticalLabelHighlightsAlongItsColumn() {
        val page = loadScaledPages()[0]
        val w = 595f
        val h = 842f
        val match = PdfTextSearch.findMatches(page, "재직사항").first()
        val rect = match.rects.single()
        // 10pt 글자 네 개가 위로 쌓여 있으므로 높이는 글자 폭(약 9.2pt) x 4.
        assertEquals(4f * 9.2f, rect.heightPt(h), 3f)
        assertEquals(11f, rect.widthPt(w), 2f)
        assertEquals(60f - 0.88f * 10f, rect.leftPt(w), 2f)
        assertTrue("세로 라벨은 페이지 위쪽 1/4 안에 있어야 한다: ${rect.topPt(h)}", rect.topPt(h) in 190f..245f)
    }

    /**
     * /Rotate 90으로 돌려 놓은 쪽(가로 842x595): PdfRenderer가 그리는 화면 좌표로 강조가
     * 가야 한다. 원본 좌표로는 (x=72, y=200(위에서))에 찍힌 글자가, 화면에서는 가로 842pt 중
     * 642pt 지점에서 아래로 흐르는 세로 글줄이 된다.
     */
    @Test
    fun rotatedPageMapsHighlightsIntoTheDisplayedPage() {
        val page = loadScaledPages()[1]
        val w = 842f
        val h = 595f
        val match = PdfTextSearch.findMatches(page, "현장").first()
        val rect = match.rects.single()
        assertEquals(642f - 0.22f * 12f, rect.leftPt(w), 3f)
        // 90° 돌아간 글자의 기준선은 화면에서 가로로 놓이므로 상자의 위/아래는 글자 시작점 그대로다.
        assertEquals(72f, rect.topPt(h), 3f)
        // 12pt 글자의 전진 폭(0.92em) 두 개만큼만 세로로 길어야 한다.
        assertEquals(2f * 11.04f, rect.heightPt(h), 3f)
        assertEquals(12f * 1.1f, rect.widthPt(w), 2f)
    }
}
