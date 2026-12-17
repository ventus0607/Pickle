package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 형광펜 re-application on freshly generated document HTML. */
class HtmlHighlighterTest {

    @Test
    fun marksTheRequestedOccurrence() {
        val html = "<html><body><p>가나다 라마바 가나다</p></body></html>"
        val out = HtmlHighlighter.apply(html, listOf(HighlightRecord("가나다", 2)))
        assertTrue(out.contains("라마바 <mark class=\"hl\" style=\"background:#FFE97A\">가나다</mark>"))
        assertEquals(1, Regex("<mark ").findAll(out).count())
    }

    @Test
    fun marksAcrossStyledRunsAndEntities() {
        val html = "<p>계약금 <span style=\"font-weight:700\">1,250,000원</span> 과 A &amp; B</p>"
        val out = HtmlHighlighter.apply(
            html,
            listOf(HighlightRecord("1,250,000원", 1), HighlightRecord("A & B", 1))
        )
        assertTrue(out.contains("<mark class=\"hl\" style=\"background:#FFE97A\">1,250,000원</mark>"))
        assertTrue(out.contains("<mark class=\"hl\" style=\"background:#FFE97A\">A &amp; B</mark>"))
    }

    @Test
    fun ignoresMarksThatNoLongerExist() {
        val html = "<p>본문</p>"
        assertEquals(html, HtmlHighlighter.apply(html, listOf(HighlightRecord("없는 글자", 1))))
        assertEquals(html, HtmlHighlighter.apply(html, emptyList()))
    }

    @Test
    fun neverTouchesStyleOrHeadContent() {
        val html = "<html><head><style>.a{color:red}</style></head><body><p>본문</p></body></html>"
        val out = HtmlHighlighter.apply(html, listOf(HighlightRecord("color", 1)))
        assertFalse(out.contains("<mark class=\"hl\" style=\"background:#FFE97A\">color"))
    }

    @Test
    fun doesNotSplitTags() {
        val html = "<p><b>가</b>나다</p>"
        val out = HtmlHighlighter.apply(html, listOf(HighlightRecord("가나다", 1)))
        // A snippet split across tags cannot be highlighted; the HTML must stay untouched.
        assertEquals(html, out)
    }

    @Test
    fun recordsStoreRoundTrip() {
        val dir = File.createTempFile("notes", "").let { it.delete(); it.mkdirs(); it }
        dir.deleteOnExit()
        val store = DocNotesStore(dir)
        val key = "content://kakao/1234"
        store.addHighlight(key, "첫 번째\t강조", "#FFE97A")
        store.addHighlight(key, "첫 번째\t강조", "#FFE97A")
        store.setMemo(key, "메모 첫 줄\n메모 둘째 줄")

        val reopened = DocNotesStore(dir)
        val marks = reopened.highlights(key)
        assertEquals(2, marks.size)
        assertEquals(1, marks[0].occurrence)
        assertEquals(2, marks[1].occurrence)
        assertEquals("첫 번째\t강조", marks[0].snippet)
        assertEquals("메모 첫 줄\n메모 둘째 줄", reopened.memo(key))
        assertTrue(reopened.hasNotes(key))

        assertTrue(reopened.removeLastHighlight(key))
        assertEquals(1, reopened.highlights(key).size)
        reopened.clearHighlights(key)
        assertEquals(0, reopened.highlights(key).size)

        reopened.setMemo(key, "")
        assertEquals("", reopened.memo(key))
        assertFalse(reopened.hasNotes(key))
    }
}
