package com.salimgear.momdocviewer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** `.docx` (Word OOXML) reader: headings, styled runs, lists, merged table and inline image. */
class DocxParserTest {

    private fun sample(): File {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("sample-word.docx")) {
            "missing test resource: sample-word.docx"
        }
        val tmp = File.createTempFile("sample-word", ".docx")
        stream.use { input -> tmp.outputStream().use { out -> input.copyTo(out) } }
        tmp.deleteOnExit()
        return tmp
    }

    @Test
    fun rendersHeadingsParagraphsAndStyling() {
        val result = DocxParser.toHtml(sample(), "sample-word.docx")
        assertTrue(result.hasContent)
        val html = result.html
        assertTrue(html.contains("매출 보고서"))
        assertTrue(html.contains("1. 요약"))
        // Heading uses a larger bold run.
        assertTrue(html.contains("font-size:18pt;font-weight:700"))
        // Bold run from the paragraph.
        assertTrue(html.contains("font-weight:700"))
        // Blue italic run.
        assertTrue(html.contains("color:#0B57D0"))
        assertTrue(html.contains("font-style:italic"))
    }

    @Test
    fun convertsBulletAndNumberedLists() {
        val html = DocxParser.toHtml(sample(), "sample-word.docx").html
        assertTrue(html.contains("• "))
        assertTrue(html.contains("1. "))
        assertTrue(html.contains("신규 거래처 3곳과 계약했습니다."))
    }

    @Test
    fun convertsTableWithMergedCells() {
        val html = DocxParser.toHtml(sample(), "sample-word.docx").html
        assertTrue(html.contains("<table class=\"docx\">"))
        assertTrue(html.contains("전기공사업 등록"))
        assertTrue(html.contains("colspan=\"2\""))
    }

    @Test
    fun embedsPicturesAsDataUris() {
        val html = DocxParser.toHtml(sample(), "sample-word.docx").html
        assertTrue(html.contains("<img class=\"pic\""))
        assertTrue(html.contains("src=\"data:image/png;base64,"))
        assertFalse(html.contains("word/media/image1.png\""))
    }
}
