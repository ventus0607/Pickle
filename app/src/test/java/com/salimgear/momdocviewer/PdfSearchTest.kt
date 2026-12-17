package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfSearchTest {

    private val pages = listOf(
        "공고문 안내\n신청 서류 목록입니다.",
        "Nothing on this page about the program.",
        "첨부: 신청서류 양식과 신청 방법",
        "신청 서류 제출처"
    )

    @Test
    fun findsPagesIgnoringCaseAndWhitespace() {
        assertEquals(listOf(0), PdfSearch.findPages(pages, "안내"))
        assertEquals(listOf(1), PdfSearch.findPages(pages, "PROGRAM"))
        // "신청서류" matches both "신청 서류" and "신청서류"
        assertEquals(listOf(0, 2, 3), PdfSearch.findPages(pages, "신청서류"))
        assertEquals(listOf(0, 2, 3), PdfSearch.findPages(pages, "신청 서류"))
    }

    @Test
    fun emptyOrMissingQueryReturnsNoPages() {
        assertEquals(emptyList<Int>(), PdfSearch.findPages(pages, ""))
        assertEquals(emptyList<Int>(), PdfSearch.findPages(pages, "   "))
        assertEquals(emptyList<Int>(), PdfSearch.findPages(pages, "없는단어"))
        assertEquals(emptyList<Int>(), PdfSearch.findPages(emptyList(), "안내"))
    }

    @Test
    fun countsOccurrencesOnAPage() {
        assertEquals(2, PdfSearch.countMatches("신청 안내 • 신청 마감", "신청"))
        assertEquals(3, PdfSearch.countMatches("abc ABC Abc", "abc"))
        assertEquals(0, PdfSearch.countMatches("abc", ""))
        assertEquals(1, PdfSearch.countMatches("신청 서류 제출", "신청서류"))
    }
}
