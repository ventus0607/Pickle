package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * v2.0.0 — 최신 한글(.hwpx) 표 보기 강화.
 *
 * `sample-license-checklist.hwpx` 는 실제로 쓰인 공사업 실무 신고 서식 체크리스트 HWPX(10쪽 분량,
 * 8개 표, 262개 셀, 23개 병합 셀)다. 문단·제목·표(colspan/rowspan/열 너비/테두리/배경)·쪽 나눔이
 * 실제 파일에서 깨지지 않는지 확인한다.
 */
class HwpxRealChecklistTest {

    private fun parseReal(): HwpxParser.Result {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("sample-license-checklist.hwpx")) {
            "missing test resource: sample-license-checklist.hwpx"
        }
        return stream.use { HwpxParser.parseZip(it, "sample-license-checklist.hwpx") }
    }

    private fun sheetHtml(html: String): List<String> =
        Regex("<div class=\"sheet\"[^>]*>(.*?)</div>", RegexOption.DOT_MATCHES_ALL)
            .findAll(html).map { it.groupValues[1] }.toList()

    @Test
    fun realChecklistOpensWithEverySectionAndTitle() {
        val result = parseReal()
        assertTrue(result.hasContent)
        val html = result.html
        val text = DocHtml.stripTags(html)
        for (title in listOf(
            "새빛컨설팅 실무 서식 팩",
            "1. 신규등록 체크리스트",
            "2. 변경신고 체크리스트",
            "3. 휴업 · 폐업 · 재개업 체크리스트",
            "4. 양도양수 · 분할합병 · 개인→법인전환 체크리스트",
            "5. 위임장",
            "6. 사실확인서",
            "7. 근거 법령"
        )) {
            assertTrue("missing title: $title", text.contains(title))
        }
        // 제목·섹션 글자 크기와 색이 charPr 에서 그대로 살아 있다
        assertTrue(html.contains("font-size:15pt"))
        assertTrue(html.contains("font-size:13pt;color:#0F1E3D"))
        // XML 특수문자는 이스케이프되고, 파서가 처리하지 못한 태그가 남지 않는다
        assertTrue(html.contains("&lt;개정 2026. 1. 2.&gt;"))
        assertFalse(html.contains("<hp:"))
    }

    @Test
    fun realChecklistSplitsSheetsOnPageBreak() {
        val html = parseReal().html
        val sheets = sheetHtml(html)
        assertTrue("expected several A4 sheets, got ${sheets.size}", sheets.size >= 8)
        assertTrue(DocHtml.stripTags(sheets[0]).contains("공사업 실무 신고 서식"))
        assertTrue(DocHtml.stripTags(sheets[1]).contains("1. 신규등록 체크리스트"))
        assertTrue(DocHtml.stripTags(sheets.last()).contains("7. 근거 법령"))
    }

    @Test
    fun realChecklistTablesKeepColumnWidthsMergesBordersAndColors() {
        val html = parseReal().html
        assertEquals(8, Regex("<table").findAll(html).count())
        assertTrue(html.contains("<table class=\"fixed\"><colgroup>"))
        // 6열 신규등록 표의 열 너비 비율
        assertTrue(html.contains("<col style=\"width:3.76%\">"))
        assertTrue(html.contains("<col style=\"width:26.86%\">"))
        // 병합 셀(위임장·사실확인서의 4열 병합 등)
        assertTrue(Regex("colspan=\"[2-4]\"").containsMatchIn(html))
        // 머리글 배경/글자색, 셀 테두리와 안쪽 여백
        assertTrue(html.contains("background-color:#0F1E3D"))
        assertTrue(html.contains("color:#FFFFFF"))
        assertTrue(html.contains("border-top:0.5px solid #0F1E3D"))
        assertTrue(html.contains("padding:4.8px 5.1px 4.8px 5.1px"))
        // 문서 쪽 여백 (pagePr margin 8504/5668/4252 HWPUNIT → px)
        assertTrue(html.contains("padding:75.6px 113.4px 56.7px 113.4px"))
        // 표 안의 모든 글자가 남아 있다
        val text = DocHtml.stripTags(html)
        for (word in listOf("전기공사업", "정보통신공사업", "소방시설공사업", "전문건설업", "기업진단보고서", "양도·양수 계약서", "법인 설립 등기", "2,000만원"))
            assertTrue("missing table text: $word", text.contains(word))
    }

    @Test
    fun rowSpanAndLineBreakRenderFromRawOwpl() {
        val header = """<?xml version="1.0" encoding="UTF-8"?>
            <hh:head xmlns:hh="http://www.hancom.co.kr/hwpml/2011/head">
              <hh:charProperties>
                <hh:charPr id="0" height="1000" textColor="#111827"/>
                <hh:charPr id="1" height="1400" textColor="#0F1E3D"><hh:bold/></hh:charPr>
              </hh:charProperties>
              <hh:paraProperties>
                <hh:paraPr id="0"><hh:align horizontal="LEFT"/></hh:paraPr>
              </hh:paraProperties>
              <hh:borderFills>
                <hh:borderFill id="1">
                  <hh:leftBorder type="SOLID" width="0.12 mm" color="#9CA3AF"/>
                  <hh:rightBorder type="SOLID" width="0.12 mm" color="#9CA3AF"/>
                  <hh:topBorder type="SOLID" width="0.12 mm" color="#9CA3AF"/>
                  <hh:bottomBorder type="SOLID" width="0.12 mm" color="#9CA3AF"/>
                </hh:borderFill>
              </hh:borderFills>
            </hh:head>"""
        val section = """<?xml version="1.0" encoding="UTF-8"?>
            <hs:sec xmlns:hs="http://www.hancom.co.kr/hwpml/2011/section" xmlns:hp="http://www.hancom.co.kr/hwpml/2011/paragraph">
              <hp:p paraPrIDRef="0" pageBreak="0"><hp:run charPrIDRef="1"><hp:t>표 제목</hp:t></hp:run></hp:p>
              <hp:p paraPrIDRef="0" pageBreak="0"><hp:run charPrIDRef="0"><hp:t>첫 줄</hp:t><hp:lineBreak/><hp:t>둘째 줄</hp:t></hp:run></hp:p>
              <hp:p paraPrIDRef="0" pageBreak="1"><hp:run charPrIDRef="0"><hp:tbl colCnt="2" borderFillIDRef="1">
                <hp:tr>
                  <hp:tc borderFillIDRef="1"><hp:subList vertAlign="CENTER"><hp:p paraPrIDRef="0"><hp:run charPrIDRef="0"><hp:t>세로 병합</hp:t></hp:run></hp:p></hp:subList><hp:cellAddr colAddr="0" rowAddr="0"/><hp:cellSpan colSpan="1" rowSpan="2"/><hp:cellSz width="10000" height="2000"/><hp:cellMargin left="380" right="380" top="360" bottom="360"/></hp:tc>
                  <hp:tc borderFillIDRef="1"><hp:subList><hp:p paraPrIDRef="0"><hp:run charPrIDRef="0"><hp:t>오른쪽 1</hp:t></hp:run></hp:p></hp:subList><hp:cellAddr colAddr="1" rowAddr="0"/><hp:cellSpan colSpan="1" rowSpan="1"/><hp:cellSz width="20000" height="1000"/></hp:tc>
                </hp:tr>
                <hp:tr>
                  <hp:tc borderFillIDRef="1"><hp:subList><hp:p paraPrIDRef="0"><hp:run charPrIDRef="0"><hp:t>오른쪽 2</hp:t></hp:run></hp:p></hp:subList><hp:cellAddr colAddr="1" rowAddr="1"/><hp:cellSpan colSpan="1" rowSpan="1"/><hp:cellSz width="20000" height="1000"/></hp:tc>
                </hp:tr>
              </hp:tbl><hp:t/></hp:run></hp:p>
            </hs:sec>"""
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zos ->
            zos.putNextEntry(ZipEntry("Contents/header.xml"))
            zos.write(header.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("Contents/section0.xml"))
            zos.write(section.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        val result = HwpxParser.parseZip(bytes.toByteArray().inputStream(), "raw.hwpx")
        assertTrue(result.hasContent)
        val html = result.html
        assertTrue(html.contains("<br>"))
        assertTrue(html.contains("둘째 줄"))
        assertTrue(html.contains("rowspan=\"2\""))
        assertTrue(html.contains("<p class=\"cp\""))
        // pageBreak="1" 문단부터 새 A4 카드로 나뉜다
        val sheets = sheetHtml(html)
        assertEquals(2, sheets.size)
        assertTrue(DocHtml.stripTags(sheets[0]).contains("첫 줄"))
        assertTrue(DocHtml.stripTags(sheets[1]).contains("세로 병합"))
    }
}
