package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.FileInputStream

/**
 * Host-JVM tests for the HWP 5.0 (.hwp) parser.
 *
 * `sample-table-hyperlink.hwp` is a synthetic document generated for this repository with
 * hwplib's BlankFileMaker: one paragraph with a hyperlink field and a plain-text URL, a 2x2
 * table, and a closing paragraph.
 *
 * If the environment variable MOMDOC_EXTERNAL_HWP points to a real .hwp file (e.g. a document
 * downloaded from Drive or mail), that file is parsed too - the file itself is never committed.
 */
class HwpParserTest {

    private fun openResource(name: String) =
        checkNotNull(javaClass.classLoader?.getResourceAsStream(name)) { "missing test resource: $name" }

    @Test
    fun parsesTextTableHyperlinkAndPlainUrl() {
        val result = openResource("sample-table-hyperlink.hwp").use { stream ->
            HwpParser.parse(stream, "샘플.hwp")
        }
        assertTrue("hasContent", result.hasContent)
        val html = result.html

        // Paragraph text
        assertTrue(html.contains("샘플 안내문: "))
        assertTrue(html.contains("표 아래 마무리 문장입니다."))

        // Inline hyperlink from a FIELD_HYPERLINK control (URL escaped with backslashes in HWP)
        assertTrue(
            html.contains(
                "<a class=\"inlink\" href=\"https://www.molit.go.kr/test?a=1&amp;b=2\">국토교통부 누리집</a>"
            )
        )
        assertTrue(
            result.links.any { it.url == "https://www.molit.go.kr/test?a=1&b=2" && it.label == "국토교통부 누리집" }
        )

        // Plain-text URL is linked inline where it appears (v1.2: no separate quick-link box)
        assertTrue(
            html.contains(
                "<a class=\"inlink\" href=\"https://www.molit.go.kr/info\">https://www.molit.go.kr/info</a>"
            )
        )
        assertTrue(result.links.any { it.url == "https://www.molit.go.kr/info" })
        assertFalse("quick-link box removed", html.contains("quicklinks"))
        assertFalse("quick-link box removed", html.contains("qlink"))
        assertFalse("quick-link box removed", html.contains("문서 속 링크 바로가기"))
        assertFalse("duplicate file-name header removed", html.contains("📄 샘플.hwp"))

        // Table structure and cell text
        assertTrue(html.contains("<table"))
        assertTrue(html.contains("class=\"cp\""))
        assertTrue(html.contains("항목"))
        assertTrue(html.contains("샘플컴퍼니"))
        assertTrue(html.contains("</table>"))

        // A4 sheet layout + pinch-zoom friendly viewport
        assertTrue(html.contains("user-scalable=yes"))
        assertTrue(html.contains("width=830"))
        assertTrue(html.contains("class=\"sheet\""))
        assertTrue(html.contains("width: 794px"))
        assertTrue(html.contains("table-layout: auto"))
    }

    @Test
    fun parsesHyperlinkCommandVariants() {
        assertEquals(
            "https://www.molit.go.kr/test?a=1&b=2",
            HwpParser.hyperlinkUrlFromCommand("https\\://www.molit.go.kr/test\\?a=1&b=2;1;0;0;")
        )
        assertEquals(
            "mailto:abc@example.com",
            HwpParser.hyperlinkUrlFromCommand("mailto\\:abc@example.com;1;0;0;")
        )
        assertEquals(
            "https://www.example.com",
            HwpParser.hyperlinkUrlFromCommand("www.example.com")
        )
        // Internal bookmark links and non-URL field commands are not clickable URLs.
        assertNull(HwpParser.hyperlinkUrlFromCommand("?bookmark;0;0;0;"))
        assertNull(HwpParser.hyperlinkUrlFromCommand("그냥문자열"))
        assertNull(HwpParser.hyperlinkUrlFromCommand(""))
        assertNull(HwpParser.hyperlinkUrlFromCommand(null))
    }

    @Test
    fun rejectsNonHwpBytes() {
        val bytes = "this is not an hwp file".toByteArray()
        try {
            HwpParser.parse(bytes.inputStream(), "not-hwp.hwp")
            fail("expected UnsupportedHwpException")
        } catch (e: HwpParser.UnsupportedHwpException) {
            assertEquals(HwpParser.UnsupportedKind.NOT_HWP, e.kind)
        }
    }

    @Test
    fun parsesExternalRealSampleWhenGiven() {
        val path = System.getenv("MOMDOC_EXTERNAL_HWP") ?: return
        val file = File(path)
        assertTrue("external sample missing: $path", file.isFile)
        val result = FileInputStream(file).use { HwpParser.parse(it, file.name) }
        assertTrue("hasContent", result.hasContent)
        assertTrue(result.html.contains("자격증 대여 관련 안내문"))
        assertTrue(result.html.contains("<table"))
        assertTrue(result.html.contains("class=\"sheet\""))
        // The real document has a centered 18pt title run and 11pt body runs
        assertTrue("expects centered title", result.html.contains("text-align:center"))
        assertTrue("expects title size 18pt", result.html.contains("font-size:18pt"))
        assertTrue("expects body size 11pt", result.html.contains("font-size:11pt"))
        assertTrue("expects 2-column table column width percentages", result.html.contains("<colgroup>"))
        // A4 page margins from the document's section definition
        assertTrue(result.html.contains("padding:"))
        assertFalse(result.html.isBlank())
        println("[HwpParserTest] external sample ok: html=${result.html.length} chars, links=${result.links.size}")
    }
}
