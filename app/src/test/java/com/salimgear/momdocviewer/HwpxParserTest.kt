package com.salimgear.momdocviewer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Host-JVM tests for the HWPX parser (DOM based, runs without Android).
 *
 * `sample-format.hwpx` is a small synthetic package created for this repository following the
 * HWPX (OWPML) layout: header.xml with charPr / paraPr / borderFill definitions, section0.xml
 * with a centered title, styled runs, a merged table, a picture and a HYPERLINK field, and a
 * 1x1 PNG in BinData referenced from content.hpf.
 */
class HwpxParserTest {

    private fun parseSample(): HwpxParser.Result {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("sample-format.hwpx")) {
            "missing test resource: sample-format.hwpx"
        }
        return stream.use { HwpxParser.parseZip(it, "sample-format.hwpx") }
    }

    @Test
    fun rendersA4SheetAndInlineLinksOnly() {
        val result = parseSample()
        assertTrue(result.hasContent)
        val html = result.html
        assertTrue(html.contains("class=\"sheet\""))
        assertTrue(html.contains("width: 794px"))
        assertTrue(html.contains("width=830"))
        assertTrue(html.contains("user-scalable=yes"))
        assertFalse(html.contains("quicklinks"))
        assertFalse(html.contains("qlink"))
        assertFalse(html.contains("문서 속 링크 바로가기"))

        // Plain-text www URL becomes an inline blue underlined anchor with https:// href
        assertTrue(
            html.contains("<a class=\"inlink\" href=\"https://www.sunmna.com\">www.sunmna.com</a>")
        )
        // HYPERLINK field around styled run text
        assertTrue(html.contains("<a class=\"inlink\" href=\"https://example.com/a\">"))
        assertTrue(html.contains("링크 글자"))
        assertTrue(result.links.any { it.url == "https://example.com/a" && it.label == "링크 글자" })
        assertTrue(result.links.any { it.url == "https://www.sunmna.com" })
    }

    @Test
    fun appliesParagraphAndCharacterFormatting() {
        val html = parseSample().html
        // Centered title paragraph: alignment + line spacing from paraPr 1
        assertTrue(html.contains("text-align:center;line-height:140%"))
        // Title run: 16pt, blue #2E74B5, bold, underline (charPr 1)
        assertTrue(
            html.contains(
                "<span style=\"font-size:16pt;color:#2E74B5;font-weight:700;text-decoration:underline;\">개인면허 양도.양수 일정표</span>"
            )
        )
        // Red italic strike-through 9pt with highlight background (charPr 2)
        assertTrue(
            html.contains(
                "<span style=\"font-size:9pt;color:#C00000;font-style:italic;text-decoration:line-through;background-color:#FFF2CC;\">취소선 빨강</span>"
            )
        )
        // Paragraph bottom spacing from margin next=300 HWPUNIT -> 4px
        assertTrue(html.contains("margin-bottom:4px"))
    }

    @Test
    fun rendersTableMergesWidthsBackgroundAndBorders() {
        val html = parseSample().html
        assertTrue(html.contains("<table class=\"fixed\"><colgroup>"))
        // Column widths 9000 / 11000 / 22520 -> 21.17% / 25.87% / 52.96%
        assertTrue(html.contains("<col style=\"width:21.17%\">"))
        assertTrue(html.contains("<col style=\"width:25.87%\">"))
        assertTrue(html.contains("<col style=\"width:52.96%\">"))
        assertTrue(html.contains("colspan=\"2\""))
        assertTrue(html.contains("background-color:#DCE6F1"))
        assertTrue(html.contains("border-top:0.5px solid #000000"))
        assertTrue(html.contains("예정날짜"))
        assertTrue(html.contains("비 용 등"))
        // Cell margins 510/141 HWPUNIT -> 6.8px / 1.9px padding
        assertTrue(html.contains("padding:1.9px 6.8px 1.9px 6.8px"))
        // A4 page margins from the section's pagePr (8504/5668/4252 HWPUNIT)
        assertTrue(html.contains("padding:75.6px 113.4px 56.7px 113.4px"))
    }

    @Test
    fun embedsPictureFromBinData() {
        val html = parseSample().html
        assertTrue(html.contains("<img class=\"pic\" src=\"data:image/png;base64,"))
        // 3000 HWPUNIT width -> 40px
        assertTrue(html.contains("style=\"width:40px\""))
    }
}
