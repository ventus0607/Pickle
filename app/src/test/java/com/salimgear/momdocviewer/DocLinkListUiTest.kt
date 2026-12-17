package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** v1.7.3 '사진 속 링크 보기' list: which links appear and how each row reads. */
class DocLinkListUiTest {

    @Test
    fun keepsOneEntryPerAddressInFoundOrder() {
        val links = listOf(
            DocLink("https://saebitgrow.com/a", "saebitgrow.com/a"),
            DocLink("https://saebitgrow.com/b", "saebitgrow.com/b"),
            DocLink("http://SAEBITGROW.com/a/", "saebitgrow.com/a")
        )
        val unique = DocLinkListUi.unique(links)
        assertEquals(2, unique.size)
        assertEquals("https://saebitgrow.com/a", unique[0].url)
        assertEquals("https://saebitgrow.com/b", unique[1].url)
    }

    @Test
    fun singleLinkStaysSingle() {
        val unique = DocLinkListUi.unique(listOf(DocLink("https://a.com", "a.com")))
        assertEquals(1, unique.size)
        assertEquals("a.com", DocLinkListUi.title(unique[0]))
        assertEquals("https://a.com", DocLinkListUi.subtitle(unique[0]))
    }

    @Test
    fun blankAddressesAreDropped() {
        val unique = DocLinkListUi.unique(
            listOf(
                DocLink("   ", "빈 주소"),
                DocLink("https://a.com", ""),
                DocLink("", "")
            )
        )
        assertEquals(1, unique.size)
        assertEquals("https://a.com", unique[0].url)
        // No printed wording: the address itself is the title, so no second line.
        assertEquals("https://a.com", DocLinkListUi.title(unique[0]))
        assertNull(DocLinkListUi.subtitle(unique[0]))
    }

    @Test
    fun emptyLinkListStaysEmpty() {
        assertEquals(0, DocLinkListUi.unique(emptyList()).size)
        assertNull(DocLinkListUi.subtitle(DocLink("", "")))
    }
}
