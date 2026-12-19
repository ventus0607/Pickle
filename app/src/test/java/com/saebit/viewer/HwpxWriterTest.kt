package com.saebit.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/**
 * v2.1.0 — 사진·스캔 글자 추출(OCR) 결과를 한글(.hwpx)로 만드는 [HwpxWriter],
 * OCR 배치 분석 [OcrLayout], 스캔 보정 계산 [ScanFilterMath] 검증.
 */
class HwpxWriterTest {

    private fun template(): ByteArray =
        javaClass.classLoader!!.getResourceAsStream("hwpx_skeleton.hwpx")!!.use { it.readBytes() }

    @Test
    fun writesStandardHwpxAndParserReadsItBack() {
        val doc = HwpDocument(
            title = "글자 추출 테스트",
            blocks = listOf(
                HwpBlock.Para("개인면허 양도·양수 일정표", HwpParaStyle.TITLE),
                HwpBlock.Para("문의처: 02-858-0775 <새빛컨설팅> & 안내"),
                HwpBlock.Para("", HwpParaStyle.BODY),
                HwpBlock.Table(
                    rows = listOf(
                        listOf("날짜", "업무", "비고"),
                        listOf("2026-12-20", "계약", "대표자"),
                        listOf("2026-12-22", "등기", "양수인")
                    ),
                    headerRow = true
                ),
                HwpBlock.Para("두 번째 쪽 내용입니다", HwpParaStyle.HEADLINE, pageBreak = true),
                HwpBlock.Para("영문 ABC 123 도 그대로 보존")
            )
        )
        val bytes = HwpxWriter.writeBytes(doc, ByteArrayInputStream(template()))

        // 1) ZIP 규격: mimetype 이 압축 없이(STОRED) 첫 항목으로
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            val first = zis.nextEntry!!
            assertEquals("mimetype", first.name)
            assertEquals(ZipEntry.STORED, first.method)
            assertEquals(HwpxWriter.MIMETYPE, zis.readBytes().toString(Charsets.US_ASCII))
        }

        // 2) 항목 구성 확인
        val names = ArrayList<String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                names.add(e.name)
                e = zis.nextEntry
            }
        }
        for (required in listOf(
            "mimetype", "version.xml", "META-INF/container.xml", "Contents/content.hpf",
            "Contents/header.xml", "Contents/section0.xml", "Preview/PrvText.txt"
        )) {
            assertTrue("missing zip entry $required", required in names)
        }

        // 3) 우리 HwpxParser로 다시 열어 글자·표·쪽 나눔이 살아 있는지
        val result = HwpxParser.parseZip(ByteArrayInputStream(bytes), "test.hwpx")
        assertTrue("parser found no content", result.hasContent)
        val html = result.html
        assertTrue(html.contains("개인면허 양도·양수 일정표"))
        assertTrue(html.contains("새빛컨설팅"))
        assertTrue(html.contains("02-858-0775"))
        assertTrue(html.contains("<table"))
        assertTrue(html.contains("2026-12-20"))
        assertTrue(html.contains("양수인"))
        assertTrue(html.contains("영문 ABC 123 도 그대로 보존"))
        assertTrue("page break should split pages", Regex("<div class=\"sheet\"").findAll(html).count() >= 2)
        assertTrue(html.contains("두 번째 쪽 내용입니다"))
        // 제목은 19pt(1900) 굵게
        assertTrue(html.contains("font-weight:700") || html.contains("font-weight:bold") || html.contains("bold"))
    }

    @Test
    fun headerGetsOurCharParaAndBorderDefinitions() {
        val doc = HwpDocument("t", listOf(HwpBlock.Para("x")))
        val bytes = HwpxWriter.writeBytes(doc, ByteArrayInputStream(template()))
        var header = ""
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                if (e.name == "Contents/header.xml") header = zis.readBytes().toString(Charsets.UTF_8)
                e = zis.nextEntry
            }
        }
        assertTrue(header.contains("<hh:charPr id=\"${HwpxWriter.CHAR_BODY}\""))
        assertTrue(header.contains("<hh:charPr id=\"${HwpxWriter.CHAR_TITLE}\""))
        assertTrue(header.contains("<hh:paraPr id=\"${HwpxWriter.PARA_LEFT}\""))
        assertTrue(header.contains("<hh:borderFill id=\"${HwpxWriter.BF_OUTER}\""))
        // itemCnt 가 늘어난 정의 수와 맞는다
        val charCnt = Regex("<hh:charProperties itemCnt=\"(\\d+)\">").find(header)!!.groupValues[1].toInt()
        assertEquals(7 + 6, charCnt)
    }

    @Test
    fun emptyDocumentStillWritesValidPackage() {
        val bytes = HwpxWriter.writeBytes(HwpDocument("빈 문서", emptyList()), ByteArrayInputStream(template()))
        val result = HwpxParser.parseZip(ByteArrayInputStream(bytes), "empty.hwpx")
        assertTrue(result.hasContent) // 최소 문단 하나
    }

    // ---- OcrLayout --------------------------------------------------------------

    private fun word(text: String, left: Int, top: Int, right: Int, bottom: Int) =
        OcrWord(text, left, top, right, bottom)

    @Test
    fun detectorGroupsWideGapLinesIntoTable() {
        val row = { y: Int, a: String, b: String, c: String ->
            OcrLineBox(
                text = "$a $b $c",
                words = listOf(
                    word(a, 60, y, 140, y + 30),
                    word(b, 360, y, 420, y + 30),
                    word(c, 680, y, 760, y + 30)
                ),
                left = 60, top = y, right = 760, bottom = y + 30
            )
        }
        val paragraph = OcrLineBox(
            text = "아래 표는 일정을 정리한 것입니다",
            words = listOf(
                word("아래", 60, 200, 120, 228),
                word("표는", 126, 200, 180, 228),
                word("일정을", 186, 200, 250, 228),
                word("정리한", 256, 200, 320, 228),
                word("것입니다", 326, 200, 400, 228)
            ),
            left = 60, top = 200, right = 400, bottom = 228
        )
        val page = OcrPage(
            width = 800, height = 1000,
            lines = listOf(
                row(50, "날짜", "업무", "담당"),
                row(90, "12/20", "계약", "대표자"),
                row(130, "12/22", "등기", "양수인"),
                paragraph
            )
        )
        val doc = OcrLayout.toDocument("추출", listOf(page))
        val tables = doc.blocks.filterIsInstance<HwpBlock.Table>()
        assertEquals(1, tables.size)
        assertEquals(3, tables[0].rows.size)
        assertEquals(listOf("날짜", "업무", "담당"), tables[0].rows[0])
        assertEquals(listOf("12/20", "계약", "대표자"), tables[0].rows[1])
        assertTrue(doc.blocks.any { it is HwpBlock.Para && it.text.contains("일정을") })
    }

    @Test
    fun detectorMakesParagraphsAndPageBreakAndKeepsUserEdits() {
        val page1 = OcrPage(
            800, 1000,
            listOf(
                OcrLineBox("제 목", listOf(word("제", 80, 40, 120, 80), word("목", 128, 40, 168, 80)), 80, 40, 168, 80),
                OcrLineBox("첫 줄", listOf(word("첫", 80, 120, 120, 148), word("줄", 126, 120, 166, 148)), 80, 120, 166, 148),
                OcrLineBox("둘째 줄", listOf(word("둘째", 80, 154, 130, 182), word("줄", 136, 154, 176, 182)), 80, 154, 176, 182)
            )
        )
        val page2 = OcrPage(800, 1000, listOf(OcrLineBox("둘째 쪽", listOf(word("둘째", 80, 40, 130, 70), word("쪽", 136, 40, 176, 70)), 80, 40, 176, 70)))
        val doc = OcrLayout.toDocument("문서", listOf(page1, page2))
        val paras = doc.blocks.filterIsInstance<HwpBlock.Para>()
        assertEquals(HwpParaStyle.HEADLINE, paras.first().style)
        assertTrue(paras.any { it.pageBreak && it.text == "둘째 쪽" })

        val edited = OcrLayout.toDocument("문서", listOf(page1), mapOf(0 to "고친 첫 줄\n고친 둘째 줄"))
        val editedParas = edited.blocks.filterIsInstance<HwpBlock.Para>()
        assertEquals(listOf("고친 첫 줄", "고친 둘째 줄"), editedParas.map { it.text })
    }

    // ---- ScanFilterMath -----------------------------------------------------------

    @Test
    fun levelsLutStretchesRangeAndOtsuSeparatesPaperFromInk() {
        val lut = ScanFilterMath.levelsLut(50, 200)
        assertEquals(0, lut[50])
        assertEquals(255, lut[200])
        assertTrue(lut[125] in 120..135)
        assertEquals(0, lut[0])
        assertEquals(255, lut[255])

        val gray = IntArray(1000) { if (it < 400) 50 else 230 }
        val t = ScanFilterMath.otsuThreshold(gray)
        assertTrue("otsu threshold $t", t in 50..230)
        assertEquals(230, ScanFilterMath.histogramPercentile(gray, 0.9))
    }

    @Test
    fun deskewAngleFindsSlopedTextLines() {
        val w = 240
        val h = 140
        val gray = IntArray(w * h) { 245 }
        val slope = tan(5.0 * PI / 180.0)
        for (line in 0..3) {
            val base = 30 + line * 24
            for (x in 20 until 220) {
                val yc = (base + (x - 120) * slope).roundToInt()
                for (d in -1..1) {
                    val y = yc + d
                    if (y in 0 until h) gray[y * w + x] = 30
                }
            }
        }
        val angle = ScanFilterMath.deskewAngle(gray, w, h)
        assertTrue("expected about -5 degrees but was $angle", angle in -7.0..-3.0)

        val flat = IntArray(w * h) { 245 }
        for (line in 0..3) {
            val yc = 30 + line * 24
            for (x in 20 until 220) for (d in -1..1) if (yc + d in 0 until h) flat[(yc + d) * w + x] = 30
        }
        val flatAngle = ScanFilterMath.deskewAngle(flat, w, h)
        assertTrue("flat text should stay near 0 but was $flatAngle", flatAngle in -1.0..1.0)
    }

    @Test
    fun xmlEscapeKeepsTextSafe() {
        val out = HwpxWriter.escapeXml("a < b & c > d \"e\"")
        assertFalse(out.contains("<"))
        assertTrue(out.contains("&lt;"))
        assertTrue(out.contains("&amp;"))
        assertTrue(out.contains("&gt;"))
    }
}
