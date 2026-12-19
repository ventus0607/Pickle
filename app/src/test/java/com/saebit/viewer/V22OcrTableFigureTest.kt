package com.saebit.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream


/**
 * 단위 테스트용 작은 PNG 디코더 (JVM ImageIO 는 안드로이드 테스트 컴파일 경로에 없다).
 * 8비트 RGB(2)·RGBA(6), 필터 0~4, 비인터레이스 PNG 를 ARGB IntArray 로 푼다.
 */
private object PngDecoder {
    class Decoded(val width: Int, val height: Int, val argb: IntArray)

    private fun i32(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or
            ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = Math.abs(p - a)
        val pb = Math.abs(p - b)
        val pc = Math.abs(p - c)
        return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
    }

    fun decode(bytes: ByteArray): Decoded? {
        if (bytes.size < 24 || (bytes[0].toInt() and 0xFF) != 0x89) return null
        var pos = 8
        var w = 0
        var h = 0
        var colorType = 0
        var bitDepth = 0
        val idat = ByteArrayOutputStream()
        while (pos + 8 <= bytes.size) {
            val len = i32(bytes, pos)
            val type = String(bytes, pos + 4, 4, Charsets.US_ASCII)
            val dataOff = pos + 8
            when (type) {
                "IHDR" -> {
                    w = i32(bytes, dataOff)
                    h = i32(bytes, dataOff + 4)
                    bitDepth = bytes[dataOff + 8].toInt() and 0xFF
                    colorType = bytes[dataOff + 9].toInt() and 0xFF
                }
                "IDAT" -> idat.write(bytes, dataOff, len)
                "IEND" -> break
            }
            pos = dataOff + len + 4
        }
        if (w <= 0 || h <= 0 || bitDepth != 8 || (colorType != 2 && colorType != 6)) return null
        val bpp = if (colorType == 6) 4 else 3
        val stride = w * bpp
        val rawLen = h * (stride + 1)
        val raw = ByteArray(rawLen)
        val inf = Inflater()
        try {
            inf.setInput(idat.toByteArray())
            var got = 0
            while (got < rawLen && !inf.finished()) {
                val n = inf.inflate(raw, got, rawLen - got)
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break
                got += n
            }
        } finally {
            inf.end()
        }
        val out = ByteArray(stride * h)
        for (y in 0 until h) {
            val filter = raw[y * (stride + 1)].toInt() and 0xFF
            val src = y * (stride + 1) + 1
            val dst = y * stride
            for (x in 0 until stride) {
                val v = raw[src + x].toInt() and 0xFF
                val a = if (x >= bpp) out[dst + x - bpp].toInt() and 0xFF else 0
                val b = if (y > 0) out[dst + x - stride].toInt() and 0xFF else 0
                val c = if (x >= bpp && y > 0) out[dst + x - stride - bpp].toInt() and 0xFF else 0
                val reconstructed = when (filter) {
                    1 -> v + a
                    2 -> v + b
                    3 -> v + (a + b) / 2
                    4 -> v + paeth(a, b, c)
                    else -> v
                }
                out[dst + x] = (reconstructed and 0xFF).toByte()
            }
        }
        val argb = IntArray(w * h)
        for (i in 0 until w * h) {
            val r = out[i * bpp].toInt() and 0xFF
            val g = out[i * bpp + 1].toInt() and 0xFF
            val b = out[i * bpp + 2].toInt() and 0xFF
            val a = if (bpp == 4) out[i * bpp + 3].toInt() and 0xFF else 255
            argb[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Decoded(w, h, argb)
    }
}

/**
 * v2.2.0 — 사진 속 표(Y행 묶음 + X열 정렬) · 그래프·도장 영역 검출/크롭 ·
 * `.hwpx` 표(hp:tbl)+그림(hp:pic/BinData) 생성과 [HwpxParser] 왕복 검증.
 */
class V22OcrTableFigureTest {

    // ---- 픽스처 -------------------------------------------------------------------------

    private fun resource(name: String): ByteArray =
        javaClass.classLoader!!.getResourceAsStream(name)!!.use { it.readBytes() }

    private fun template(): ByteArray = resource("hwpx_skeleton.hwpx")

    private data class Fixture(val page: OcrPage, val width: Int, val height: Int, val pixels: IntArray)

    /** `ocr-page-fixture.png`(합성 문서 사진)와 그 안의 글자 좌표(`.lines.txt`)를 읽는다. */
    private fun loadFixture(): Fixture {
        val png = resource("ocr-page-fixture.png")
        val img = PngDecoder.decode(png)
        assertNotNull("fixture png not readable", img)
        val w = img!!.width
        val h = img.height
        val pixels = img.argb

        val text = resource("ocr-page-fixture.lines.txt").toString(Charsets.UTF_8)
        val lines = ArrayList<OcrLineBox>()
        for (row in text.split("\n")) {
            if (row.isBlank()) continue
            val f = row.split("\t")
            val left = f[0].toInt()
            val top = f[1].toInt()
            val right = f[2].toInt()
            val bottom = f[3].toInt()
            val lineText = f[4]
            val words = f[5].split(";").map { wf ->
                val p = wf.split(":")
                OcrWord(p[0], p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt())
            }
            lines.add(OcrLineBox(lineText, words, left, top, right, bottom))
        }
        return Fixture(OcrPage(w, h, lines), w, h, pixels)
    }

    private fun readZip(bytes: ByteArray): LinkedHashMap<String, ByteArray> {
        val map = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                if (!e.isDirectory) map[e.name] = zis.readBytes()
                e = zis.nextEntry
            }
        }
        return map
    }

    private fun word(text: String, left: Int, top: Int, right: Int, bottom: Int) =
        OcrWord(text, left, top, right, bottom)

    // ---- 1) 픽스처 통합: 본문 + 표 + 그래프 + 도장 → .hwpx → HwpxParser 왕복 ------------

    @Test
    fun fixtureBitmapProducesTableFiguresAndParserRoundTrip() {
        val fx = loadFixture()

        // 1) 그래프·도장 영역 검출 + 크롭 + PNG 인코딩 (앱과 같은 코드 경로)
        val page = OcrFigureExtractor.extract(fx.width, fx.height, fx.pixels, fx.page)
        assertEquals("fixture should yield graph + red stamp", 2, page.figures.size)
        val graph = page.figures[0]
        val stamp = page.figures[1]
        // 그래프: 막대·꺾은선·축이 있는 아래쪽 영역
        assertTrue("graph rect $graph", graph.left in 100..140 && graph.right in 730..780)
        assertTrue("graph rect $graph", graph.top in 520..600 && graph.bottom in 830..890)
        // 도장: 오른쪽 아래 빨간 원
        assertTrue("stamp rect $stamp", stamp.left in 610..640 && stamp.right in 740..770)
        assertTrue("stamp rect $stamp", stamp.top in 1000..1040 && stamp.bottom in 1130..1160)
        for (fig in page.figures) {
            assertTrue(fig.bytes.size > 200)
            val decoded = PngDecoder.decode(fig.bytes)
            assertNotNull("cropped figure should be a readable PNG", decoded)
            assertEquals(fig.pixelWidth, decoded!!.width)
            assertEquals(fig.pixelHeight, decoded.height)
        }

        // 2) OCR 결과 화면에 보여 줄 요약 — 문단·표·그림 개수
        val summary = OcrLayout.summarizePage(page)
        assertEquals(1, summary.tables)
        assertEquals(2, summary.figures)
        assertEquals(4, summary.paragraphs) // 제목 + 본문 2줄 + 꼬리말 (그래프 제목은 그림 안)

        // 그림 안의 글자(그래프 제목)는 편집 상자 평문에서 빠진다
        assertFalse(page.plainText().contains("월별 계약 건수"))
        assertTrue(page.plainText().contains("2026년 전기공사업 일정 안내"))

        // 3) 문서 블록: Y 순서 (제목 → 본문 → 표 → 그래프 → 도장 → 꼬리말)
        val doc = OcrLayout.toDocument("글자 추출", listOf(page))
        val kinds = doc.blocks.map {
            when (it) {
                is HwpBlock.Para -> "P"
                is HwpBlock.Table -> "T"
                is HwpBlock.Image -> "I"
            }
        }.joinToString("")
        // 제목 → (빈 문단) → 본문 2줄 → 표 → 그림 2개 → 꼬리말
        assertTrue("block order $kinds", kinds.contains("TII") && kinds.endsWith("P"))
        val firstT = kinds.indexOf('T')
        val firstI = kinds.indexOf('I')
        assertTrue(firstT in 1 until firstI)
        assertEquals(1, doc.blocks.count { it is HwpBlock.Table })
        assertEquals(2, doc.blocks.count { it is HwpBlock.Image })

        val table = doc.blocks.first { it is HwpBlock.Table } as HwpBlock.Table
        assertEquals(4, table.rows.size)
        assertEquals(listOf("구분", "일정", "담당"), table.rows[0])
        assertEquals(listOf("서류 준비", "2026-12-22", "대표자"), table.rows[1])
        assertEquals(listOf("계약 체결", "2026-12-27", "양수인"), table.rows[2])
        assertEquals(listOf("등기 이전", "2027-01-05", "법무사"), table.rows[3])
        assertTrue("header row should be detected", table.headerRow)
        assertEquals(3, table.colWeights.size)
        // 실제 종이의 열 간격(280 / 210 / 마지막 열 ~238)을 따른다 — 글자 수 비례(2/8/3)가 아니다
        assertTrue("weights ${table.colWeights}", table.colWeights[0] in 250..310)
        assertTrue("weights ${table.colWeights}", table.colWeights[1] in 180..240)
        assertTrue("weights ${table.colWeights}", table.colWeights[2] in 190..260)

        // 표의 글자가 문단으로 중복되지 않는다
        val paras = doc.blocks.filterIsInstance<HwpBlock.Para>().map { it.text }
        assertFalse(paras.any { it == "구분" || it == "서류 준비" })
        // 그래프 제목·도장 안 글자는 문단으로 들어가지 않는다
        assertFalse(paras.any { it.contains("월별 계약 건수") })
        // 꼬리말은 남는다
        assertTrue(paras.any { it.contains("새빛컨설팅") })

        // 4) HWPX 생성 → ZIP 항목·manifest·section XML 확인
        val out = ByteArrayOutputStream()
        val res = HwpxWriter.write(doc, ByteArrayInputStream(template()), out)
        assertEquals(2, res.images)
        assertEquals(1, res.tables)
        assertEquals(5, res.paragraphs) // 빈 문단 1개 포함
        val zip = readZip(out.toByteArray())
        assertTrue(zip.containsKey("BinData/image1.png"))
        assertTrue(zip.containsKey("BinData/image2.png"))
        assertTrue(graph.bytes.contentEquals(zip["BinData/image1.png"]))
        assertTrue(stamp.bytes.contentEquals(zip["BinData/image2.png"]))
        val hpf = zip["Contents/content.hpf"]!!.toString(Charsets.UTF_8)
        assertTrue(hpf.contains("<opf:item id=\"image1\" href=\"BinData/image1.png\" media-type=\"image/png\" isEmbeded=\"1\"/>"))
        assertTrue(hpf.contains("<opf:item id=\"image2\" href=\"BinData/image2.png\" media-type=\"image/png\" isEmbeded=\"1\"/>"))
        val section = zip["Contents/section0.xml"]!!.toString(Charsets.UTF_8)
        assertTrue(section.contains("<hp:tbl"))
        assertTrue(section.contains("<hc:img binaryItemIDRef=\"image1\""))
        assertTrue(section.contains("<hc:img binaryItemIDRef=\"image2\""))
        val titleIdx = section.indexOf("2026년 전기공사업 일정 안내")
        val tblIdx = section.indexOf("<hp:tbl")
        val img1Idx = section.indexOf("binaryItemIDRef=\"image1\"")
        val img2Idx = section.indexOf("binaryItemIDRef=\"image2\"")
        val footIdx = section.indexOf("새빛컨설팅 · 02-858-0775")
        assertTrue("order title=$titleIdx tbl=$tblIdx img1=$img1Idx img2=$img2Idx foot=$footIdx",
            titleIdx in 0 until tblIdx && tblIdx < img1Idx && img1Idx < img2Idx && img2Idx < footIdx)

        // 5) HwpxParser 왕복 — 표·그림(data URI)·문단이 모두 살아 있다
        val parsed = HwpxParser.parseZip(ByteArrayInputStream(out.toByteArray()), "ocr.hwpx")
        assertTrue(parsed.hasContent)
        val html = parsed.html
        assertTrue(html.contains("<table"))
        assertTrue(html.contains("서류 준비"))
        assertTrue(html.contains("2027-01-05"))
        assertTrue(html.contains("2026년 전기공사업 일정 안내"))
        assertTrue(html.contains("새빛컨설팅"))
        val imgTag = "<img class=\"pic\" src=\"data:image/png;base64,"
        assertEquals(2, Regex(Regex.escape(imgTag)).findAll(html).count())
        val marker = "data:image/png;base64,"
        val firstStart = html.indexOf(marker) + marker.length
        val firstEnd = html.indexOf('"', firstStart)
        val decodedFirst = Base64.getDecoder().decode(html.substring(firstStart, firstEnd))
        assertTrue("parser should embed the exact graph PNG", graph.bytes.contentEquals(decodedFirst))
        // 그림이 들어간 문단은 쪽 나눔·표 등 다른 구조를 깨지 않는다
        val secondStart = html.indexOf(marker, firstEnd) + marker.length
        val secondEnd = html.indexOf('"', secondStart)
        val decodedSecond = Base64.getDecoder().decode(html.substring(secondStart, secondEnd))
        assertTrue(stamp.bytes.contentEquals(decodedSecond))
    }

    // ---- 2) 표 검출 단위 --------------------------------------------------------------

    @Test
    fun tableDetectorMergesOverlappingLinesIntoRowsAndAlignsColumns() {
        // ML Kit가 표 한 줄을 칸마다 다른 Line으로 돌려준 경우(같은 Y, 다른 X) + 살짝 흔들린 X
        fun cellLine(text: String, l: Int, t: Int, r: Int, b: Int) =
            OcrLineBox(text, listOf(word(text, l, t, r, b)), l, t, r, b)
        val lines = listOf(
            cellLine("품목", 50, 40, 110, 64),
            cellLine("수량", 260, 42, 310, 64),
            cellLine("금액", 480, 41, 530, 64),
            cellLine("A4 용지", 52, 90, 130, 108),
            cellLine("12", 263, 92, 285, 108),
            cellLine("42,000", 482, 91, 545, 108),
            cellLine("토너", 48, 130, 100, 148),
            cellLine("3", 261, 132, 272, 148),
            cellLine("267,000", 478, 131, 552, 148)
        )
        val regions = OcrTableDetector.detect(lines, pageWidth = 800)
        assertEquals(1, regions.size)
        val region = regions[0]
        assertEquals(3, region.rows.size)
        assertEquals(listOf("품목", "수량", "금액"), region.rows[0])
        assertEquals(listOf("A4 용지", "12", "42,000"), region.rows[1])
        assertEquals(listOf("토너", "3", "267,000"), region.rows[2])
        assertEquals(3, region.columnWeights.size)
        assertEquals(9, region.lineIndices.size)
        assertTrue(region.left == 48 && region.right == 552 && region.top == 40 && region.bottom == 148)
    }

    @Test
    fun tableDetectorKeepsOneRowLineWithWideWordGaps() {
        fun row(y: Int, a: String, b: String, c: String) = OcrLineBox(
            "$a $b $c",
            listOf(word(a, 60, y, 140, y + 30), word(b, 360, y, 420, y + 30), word(c, 680, y, 760, y + 30)),
            60, y, 760, y + 30
        )
        val region = OcrTableDetector.detect(listOf(row(50, "날짜", "업무", "담당"), row(90, "12/20", "계약", "대표자"))).single()
        assertEquals(listOf("날짜", "업무", "담당"), region.rows[0])
        assertEquals(listOf("12/20", "계약", "대표자"), region.rows[1])
    }

    @Test
    fun wideSpacingWithoutRepeatedColumnAlignmentIsNotTable() {
        // 두 줄 모두 단어 사이가 넓지만 두 번째 단어의 X가 서로 달라 열 정렬이 반복되지 않는다.
        val l1 = OcrLineBox("가 나 다", listOf(word("가", 60, 100, 100, 128), word("나", 300, 100, 340, 128), word("다", 700, 100, 740, 128)), 60, 100, 740, 128)
        val l2 = OcrLineBox("라 마 바", listOf(word("라", 60, 140, 100, 168), word("마", 470, 140, 510, 168), word("바", 760, 140, 800, 168)), 60, 140, 800, 168)
        assertTrue(OcrTableDetector.detect(listOf(l1, l2)).isEmpty())
        // 보통 문단(단어 간격이 좁음)도 표가 아니다
        val p1 = OcrLineBox("아래 표는 일정을", listOf(word("아래", 60, 200, 110, 228), word("표는", 116, 200, 160, 228), word("일정을", 166, 200, 230, 228)), 60, 200, 230, 228)
        val p2 = OcrLineBox("정리한 것입니다", listOf(word("정리한", 60, 236, 130, 264), word("것입니다", 136, 236, 220, 264)), 60, 236, 220, 264)
        assertTrue(OcrTableDetector.detect(listOf(p1, p2)).isEmpty())
    }

    // ---- 3) 그림 영역 검출·크롭 ----------------------------------------------------------

    private fun whitePage(w: Int, h: Int) = IntArray(w * h) { 0xFFFFFFFF.toInt() }

    private fun fillRect(argb: IntArray, w: Int, l: Int, t: Int, r: Int, b: Int, color: Int) {
        for (y in t until b) for (x in l until r) argb[y * w + x] = color
    }

    @Test
    fun figureDetectorFindsGraphAndStampButRejectsTextDividerAndNoise() {
        val w = 500
        val h = 700
        val argb = whitePage(w, h)
        // 글자 영역 (텍스트 상자 안)
        val textRect = OcrRect(30, 28, 260, 52)
        for (x in 30 until 260 step 6) fillRect(argb, w, x, 30, x + 4, 50, 0xFF111827.toInt())
        // 그래프: 막대 3개 + 축 (가로축이 막대를 이어 한 덩어리가 된다)
        fillRect(argb, w, 70, 200, 76, 382, 0xFF182030.toInt()) // y축
        fillRect(argb, w, 70, 378, 310, 382, 0xFF182030.toInt()) // x축
        for (i in 0..2) fillRect(argb, w, 100 + i * 80, 200 + i * 30, 150 + i * 80, 380, 0xFF2E6AC8.toInt())
        // 가는 구분선 (그림으로 잡히면 안 된다)
        fillRect(argb, w, 30, 450, 470, 452, 0xFF969CA8.toInt())
        // 빨간 도장
        for (y in 0 until h) for (x in 0 until w) {
            val d = Math.hypot((x - 380).toDouble(), (y - 560).toDouble())
            if (d in 44.0..48.0) argb[y * w + x] = 0xFFC8222E.toInt()
        }
        // 점 노이즈
        fillRect(argb, w, 40, 620, 43, 623, 0xFF5A5A5A.toInt())
        fillRect(argb, w, 460, 120, 463, 123, 0xFF5A5A5A.toInt())

        val found = OcrFigureDetector.detect(w, h, argb, listOf(textRect))
        assertEquals("expected graph and stamp only: $found", 2, found.size)
        val graph = found[0]
        val stamp = found[1]
        assertTrue("graph $graph", graph.left in 65..75 && graph.right in 300..340 && graph.top in 195..205 && graph.bottom in 375..385)
        assertTrue("stamp $stamp", stamp.left in 330..336 && stamp.right in 425..432 && stamp.top in 510..516 && stamp.bottom in 605..612)

        // 크롭: 여유(pad)를 붙이고 쪽 밖은 흰색
        val crop = OcrFigureDetector.cropWithSize(w, h, argb, graph, pad = 0)
        assertEquals(graph.width, crop.width)
        assertEquals(graph.height, crop.height)
        assertTrue("crop should contain the blue bar", crop.argb.any { it == 0xFF2E6AC8.toInt() })
        assertTrue("crop should contain paper white", crop.argb.any { it == 0xFFFFFFFF.toInt() })
        val padded = OcrFigureDetector.cropWithSize(w, h, argb, OcrRect(10, 10, 20, 20), pad = 4)
        assertEquals(18, padded.width)
        assertEquals(18, padded.height)
        assertEquals(0xFFFFFFFF.toInt(), padded.argb[0])
    }

    @Test
    fun pngEncoderWritesStandardReadablePng() {
        val pixels = intArrayOf(
            0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt(),
            0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFF123456.toInt()
        )
        val bytes = PngEncoder.encode(3, 2, pixels)
        assertEquals(3, PngEncoder.pngSize(bytes)!!.first)
        assertEquals(2, PngEncoder.pngSize(bytes)!!.second)
        val img = PngDecoder.decode(bytes)
        assertNotNull(img)
        assertEquals(3, img!!.width)
        assertEquals(2, img.height)
        for (i in pixels.indices) assertEquals(pixels[i], img.argb[i])
    }

    // ---- 4) 편집한 쪽에서도 그림 유지 ------------------------------------------------------

    private fun tinyFigure(left: Int, top: Int, right: Int, bottom: Int): OcrFigure {
        val crop = OcrFigureDetector.cropWithSize(
            4, 4, IntArray(16) { 0xFF2266AA.toInt() },
            OcrRect(0, 0, 4, 4), pad = 0
        )
        val png = PngEncoder.encode(crop.width, crop.height, crop.argb)
        return OcrFigure(left, top, right, bottom, crop.width, crop.height, png)
    }

    @Test
    fun editedPageKeepsFiguresAtOriginalOrder() {
        val line = { t: String, y: Int -> OcrLineBox(t, listOf(word(t, 40, y, 200, y + 24)), 40, y, 200, y + 24) }
        val figure = tinyFigure(100, 250, 300, 400)
        val page = OcrPage(
            width = 800, height = 1000,
            lines = listOf(line("위 글", 100), line("아래 글", 500)),
            figures = listOf(figure)
        )
        // 줄 수가 그대로면 그림이 원래 Y자리에 남는다
        val same = OcrLayout.toDocument("t", listOf(page), mapOf(0 to "위 글 고침\n아래 글 고침"))
        val kinds = same.blocks.map { if (it is HwpBlock.Image) "I" else "P" }.joinToString("")
        // 위 글 고침 → 그림 → 아래 글 고침 (원래 Y 위치 유지)
        assertEquals("PIP", kinds)
        assertEquals("위 글 고침", (same.blocks[0] as HwpBlock.Para).text)
        assertEquals("아래 글 고침", (same.blocks[2] as HwpBlock.Para).text)

        // 줄을 더하면 위치를 맞출 수 없으므로 글자 문단 뒤에 그림이 붙는다
        val changed = OcrLayout.toDocument("t", listOf(page), mapOf(0 to "한 줄\n두 줄\n세 줄"))
        assertEquals("PPPI", changed.blocks.map { if (it is HwpBlock.Image) "I" else "P" }.joinToString(""))
    }

    // ---- 5) 앱 배선 확인 -----------------------------------------------------------------

    @Test
    fun ocrReviewWiresFigureExtractionAndSummary() {
        val dir = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val review = File(dir, "java/com/saebit/viewer/OcrReviewActivity.kt").readText(Charsets.UTF_8)
        assertTrue(review.contains("OcrFigureExtractor.extract"))
        assertTrue(review.contains("OcrLayout.summarizePage"))
        assertTrue(review.contains("OcrLayout.summarize"))
        assertTrue(review.contains("ocr_page_summary"))
        assertTrue(review.contains("ocr_status_all"))
        assertTrue(review.contains("R.string.ocr_open") && review.contains("openFile(file)"))
        val strings = File(dir, "res/values/strings.xml").readText(Charsets.UTF_8)
        for (s in listOf("ocr_page_summary", "ocr_status_all", "새빛 뷰어로 열기", "문단 %4\$d · 표 %5\$d · 그림 %6\$d")) {
            assertTrue("strings missing $s", strings.contains(s))
        }
    }
}
