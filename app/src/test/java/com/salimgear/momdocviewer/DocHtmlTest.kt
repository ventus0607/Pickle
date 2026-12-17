package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocHtmlTest {

    @Test
    fun linkifiesPlainUrlsInlineWithHttpsForWww() {
        val lr = DocHtml.linkify("홈페이지 www.sunmna.com 로 오세요.")
        assertEquals(
            "홈페이지 <a class=\"inlink\" href=\"https://www.sunmna.com\">www.sunmna.com</a> 로 오세요.",
            lr.html
        )
        assertEquals(listOf("https://www.sunmna.com"), lr.urls)

        val lr2 = DocHtml.linkify("자세히: https://www.molit.go.kr/info?x=1. 끝")
        assertEquals(
            "자세히: <a class=\"inlink\" href=\"https://www.molit.go.kr/info?x=1\">https://www.molit.go.kr/info?x=1</a>. 끝",
            lr2.html
        )
    }

    @Test
    fun escapesHtmlWithoutUrls() {
        assertEquals("a &lt; b &amp; c", DocHtml.linkify("a < b & c").html)
        assertTrue(DocHtml.linkify("a < b & c").urls.isEmpty())
    }

    @Test
    fun buildsA4CardOnGrayBackgroundWithoutQuickLinks() {
        val html = DocHtml.build("<p>본문</p>\n", DocHtml.PageMargins.DEFAULT)
        assertTrue(html.contains("width=830"))
        assertTrue(html.contains("minimum-scale=0.1, maximum-scale=5.0, user-scalable=yes"))
        assertTrue(html.contains("background:#E7EAEE"))
        assertTrue(html.contains("width: 794px"))
        assertTrue(html.contains("min-height: 1123px"))
        assertTrue(html.contains("box-shadow"))
        assertTrue(html.contains("class=\"sheet\""))
        assertTrue(html.contains("table-layout: auto"))
        assertFalse(html.contains("quicklinks"))
        assertFalse(html.contains("qlink"))
        assertFalse(html.contains("문서 속 링크"))
    }

    @Test
    fun splitsPageBreaksIntoSheets() {
        val html = DocHtml.build("<p>1쪽</p>\n<hr class=\"pagebreak\">\n<p>2쪽</p>\n")
        assertEquals(2, Regex("class=\"sheet\"").findAll(html).count())
    }

    @Test
    fun base64EncoderMatchesKnownOutput() {
        assertEquals("SGVsbG8=", DocHtml.base64("Hello".toByteArray()))
        assertEquals("YQ==", DocHtml.base64("a".toByteArray()))
        assertEquals("YWI=", DocHtml.base64("ab".toByteArray()))
        assertEquals("YWJj", DocHtml.base64("abc".toByteArray()))
        assertEquals("", DocHtml.base64(ByteArray(0)))
    }
}
