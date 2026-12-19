package com.saebit.viewer

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * v2.1.0 — 글자 추출(OCR) 결과를 **한글(.hwpx)** 파일로 만들어 주는 도구.
 *
 * 한컴오피스가 저장한 빈 문서 뼈대(`assets/hwpx_skeleton.hwpx` — `Skeleton.hwpx` 서식)를 바탕으로
 *  - `Contents/header.xml` 에 본문·제목·표용 글자 모양(charPr), 문단 모양(paraPr), 표 테두리
 *    (borderFill)를 덧붙이고
 *  - `Contents/section0.xml` 에 문단과 표를 OWPML(`hp:p` / `hp:tbl` / `hp:tc`)로 써 넣고
 *  - `mimetype`(`application/hwp+zip`)을 **압축하지 않고(ZIP_STORED) 맨 먼저** 넣어
 * 표준 HWPX ZIP 패키지로 저장한다.
 *
 * v2.2.0 — [HwpBlock.Image] 블록은 `BinData/imageN.png`로 ZIP에 넣고 `Contents/content.hpf` manifest에 올린 뒤
 * `Contents/section0.xml`에 `hp:pic`(`hc:img binaryItemIDRef`)로 본문 순서대로 쓴다.
 * 안드로이드 API를 쓰지 않는 순수 Kotlin이라 호스트 JVM 단위 테스트에서 [HwpxWriter]로 만든
 * 파일을 [HwpxParser]로 다시 열어 파싱·렌더링을 그대로 검증한다.
 */
object HwpxWriter {

    const val MIMETYPE = "application/hwp+zip"

    // 글자 모양 id — 뼈대(0~6)와 겹치지 않는 번호를 쓴다.
    const val CHAR_BODY = 100
    const val CHAR_TITLE = 101
    const val CHAR_HEADLINE = 102
    const val CHAR_CAPTION = 103
    const val CHAR_TABLE_HEAD = 104
    const val CHAR_TABLE_BODY = 105

    // 문단 모양 id
    const val PARA_LEFT = 100
    const val PARA_CENTER = 101
    const val PARA_RIGHT = 102
    const val PARA_CELL_CENTER = 103
    const val PARA_CELL_LEFT = 104

    // 표 테두리/배경 id — 뼈대의 1, 2 와 겹치지 않게.
    const val BF_GRID = 11
    const val BF_HEAD = 12
    const val BF_LABEL = 13
    const val BF_OUTER = 14

    private const val TEXT_W = 42520
    private const val PAGE_SAFE = 64000

    private val HEIGHT: Map<Int, Int> = mapOf(
        CHAR_BODY to 1000,
        CHAR_TITLE to 1900,
        CHAR_HEADLINE to 1300,
        CHAR_CAPTION to 850,
        CHAR_TABLE_HEAD to 950,
        CHAR_TABLE_BODY to 950
    )

    data class Result(val bytes: ByteArray, val paragraphs: Int, val tables: Int, val images: Int = 0)

    /** [template] (hwpx_skeleton.hwpx)를 읽어 [doc]를 [out]에 HWPX로 씁니다. */
    fun write(doc: HwpDocument, template: InputStream, out: OutputStream): Result {
        val entries = readZip(template)
        val order = entries.keys.toList()
        val header = patchHeader(entries["Contents/header.xml"]?.toString(Charsets.UTF_8) ?: error("뼈대에 header.xml 이 없어요"))
        val sectionTemplate = entries["Contents/section0.xml"]?.toString(Charsets.UTF_8) ?: error("뼈대에 section0.xml 이 없어요")
        val section = buildSection(sectionTemplate, doc)
        val images = doc.blocks.filterIsInstance<HwpBlock.Image>()
        val hpf = patchPackage(entries["Contents/content.hpf"]?.toString(Charsets.UTF_8), doc.title, images)
        val preview = doc.plainText().take(800)

        var paragraphs = 0
        var tables = 0
        var imageCount = 0
        for (b in doc.blocks) {
            if (b is HwpBlock.Para) paragraphs++
            if (b is HwpBlock.Table) tables++
            if (b is HwpBlock.Image) imageCount++
        }

        val zip = ZipOutputStream(out)
        // HWPX 규격: mimetype 은 압축 없이 첫 번째 항목으로.
        val mimeBytes = MIMETYPE.toByteArray(Charsets.US_ASCII)
        val mimeEntry = ZipEntry("mimetype").apply {
            method = ZipEntry.STORED
            size = mimeBytes.size.toLong()
            compressedSize = mimeBytes.size.toLong()
            val crc = CRC32()
            crc.update(mimeBytes)
            this.crc = crc.value
        }
        zip.putNextEntry(mimeEntry)
        zip.write(mimeBytes)
        zip.closeEntry()

        for (name in order) {
            if (name == "mimetype") continue
            val data: ByteArray = when (name) {
                "Contents/header.xml" -> header.toByteArray(Charsets.UTF_8)
                "Contents/section0.xml" -> section.toByteArray(Charsets.UTF_8)
                "Contents/content.hpf" -> hpf?.toByteArray(Charsets.UTF_8)
                    ?: entries[name] ?: ByteArray(0)
                "Preview/PrvText.txt" -> preview.toByteArray(Charsets.UTF_8)
                else -> entries[name] ?: ByteArray(0)
            }
            zip.putNextEntry(ZipEntry(name))
            zip.write(data)
            zip.closeEntry()
        }
        // v2.2.0 — 잘라 낸 그래프·그림을 BinData/ 에 넣는다.
        for ((i, img) in images.withIndex()) {
            val entryName = "BinData/image${i + 1}.${imageExt(img.mime)}"
            zip.putNextEntry(ZipEntry(entryName))
            zip.write(img.data)
            zip.closeEntry()
        }
        zip.finish()
        zip.flush()
        return Result(ByteArray(0), paragraphs, tables, imageCount)
    }

    internal fun imageExt(mime: String): String = when (mime.lowercase(Locale.ROOT)) {
        "image/jpeg", "image/jpg" -> "jpg"
        "image/bmp" -> "bmp"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        else -> "png"
    }

    private fun imageMediaType(mime: String): String = when (mime.lowercase(Locale.ROOT)) {
        "image/jpeg", "image/jpg" -> "image/jpeg"
        "image/bmp" -> "image/bmp"
        "image/gif" -> "image/gif"
        "image/webp" -> "image/webp"
        else -> "image/png"
    }

    fun writeBytes(doc: HwpDocument, template: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        write(doc, template, out)
        return out.toByteArray()
    }

    fun writeFile(doc: HwpDocument, template: InputStream, file: File): Result {
        file.parentFile?.mkdirs()
        val out = ByteArrayOutputStream()
        val result = write(doc, template, out)
        val bytes = out.toByteArray()
        file.writeBytes(bytes)
        return result.copy(bytes = bytes)
    }

    private fun readZip(input: InputStream): LinkedHashMap<String, ByteArray> {
        val map = LinkedHashMap<String, ByteArray>()
        ZipInputStream(input).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                if (!e.isDirectory) {
                    map[e.name] = zis.readBytes()
                }
                e = zis.nextEntry
            }
        }
        return map
    }

    // ---------------------------------------------------------------------------------------
    // header.xml — 글자·문단 모양과 표 테두리 추가
    // ---------------------------------------------------------------------------------------

    private fun patchHeader(headerIn: String): String {
        var header = headerIn

        // 1) 굵은 제목용 글꼴(함초롬돋움 weight 9)을 글꼴 목록에 추가
        val boldFont = "<hh:font id=\"2\" face=\"함초롬돋움\" type=\"TTF\" isEmbedded=\"0\">" +
            "<hh:typeInfo familyType=\"FCAT_GOTHIC\" weight=\"9\" proportion=\"4\" contrast=\"0\" " +
            "strokeVariation=\"1\" armStyle=\"1\" letterform=\"1\" midline=\"1\" xHeight=\"1\"/></hh:font>"
        val fontRegex = Regex("<hh:fontface lang=\"([A-Z]+)\" fontCnt=\"(\\d+)\">(.*?)</hh:fontface>", RegexOption.DOT_MATCHES_ALL)
        header = fontRegex.replace(header) { m ->
            val lang = m.groupValues[1]
            val cnt = m.groupValues[2].toIntOrNull() ?: 1
            val body = m.groupValues[3]
            "<hh:fontface lang=\"$lang\" fontCnt=\"${cnt + 1}\">$body$boldFont</hh:fontface>"
        }

        // 2) charPr 추가
        val charPrs = listOf(
            charPr(CHAR_BODY, 1000, "#111827", 1, false),
            charPr(CHAR_TITLE, 1900, "#0B1B3A", 2, true),
            charPr(CHAR_HEADLINE, 1300, "#0B1B3A", 2, true),
            charPr(CHAR_CAPTION, 850, "#5B6472", 1, false),
            charPr(CHAR_TABLE_HEAD, 950, "#FFFFFF", 2, true),
            charPr(CHAR_TABLE_BODY, 950, "#111827", 1, false)
        ).joinToString("")
        header = addToRefList(header, "charProperties", "charPr", 6, charPrs)

        // 3) paraPr 추가
        val paraPrs = listOf(
            paraPr(PARA_LEFT, "LEFT", 160),
            paraPr(PARA_CENTER, "CENTER", 160),
            paraPr(PARA_RIGHT, "RIGHT", 160),
            paraPr(PARA_CELL_CENTER, "CENTER", 125),
            paraPr(PARA_CELL_LEFT, "LEFT", 125)
        ).joinToString("")
        header = addToRefList(header, "paraProperties", "paraPr", 5, paraPrs)

        // 4) borderFill 추가
        val borders = listOf(
            borderFill(BF_GRID, "0.12 mm", "#9CA3AF", null),
            borderFill(BF_HEAD, "0.12 mm", "#0B1B3A", "#0B1B3A"),
            borderFill(BF_LABEL, "0.12 mm", "#9CA3AF", "#F1F5F9"),
            borderFill(BF_OUTER, "0.3 mm", "#111827", null)
        ).joinToString("")
        header = addToRefList(header, "borderFills", "borderFill", 4, borders)
        return header
    }

    private fun addToRefList(header: String, listTag: String, itemTag: String, added: Int, xml: String): String {
        val open = Regex("<hh:$listTag itemCnt=\"(\\d+)\">")
        var result = header
        open.find(result)?.let { m ->
            val cnt = (m.groupValues[1].toIntOrNull() ?: 0) + added
            result = result.replaceRange(m.range, "<hh:$listTag itemCnt=\"$cnt\">")
        }
        val close = "</hh:$listTag>"
        val idx = result.indexOf(close)
        if (idx >= 0) {
            result = result.substring(0, idx) + xml + result.substring(idx)
        }
        return result
    }

    private fun charPr(id: Int, height: Int, color: String, font: Int, bold: Boolean): String {
        val face = "<hh:fontRef hangul=\"$font\" latin=\"$font\" hanja=\"$font\" japanese=\"$font\" " +
            "other=\"$font\" symbol=\"$font\" user=\"$font\"/>"
        val ratio = "<hh:ratio hangul=\"100\" latin=\"100\" hanja=\"100\" japanese=\"100\" other=\"100\" symbol=\"100\" user=\"100\"/>"
        val spacing = "<hh:spacing hangul=\"0\" latin=\"0\" hanja=\"0\" japanese=\"0\" other=\"0\" symbol=\"0\" user=\"0\"/>"
        val relsz = "<hh:relSz hangul=\"100\" latin=\"100\" hanja=\"100\" japanese=\"100\" other=\"100\" symbol=\"100\" user=\"100\"/>"
        val offset = "<hh:offset hangul=\"0\" latin=\"0\" hanja=\"0\" japanese=\"0\" other=\"0\" symbol=\"0\" user=\"0\"/>"
        val boldXml = if (bold) "<hh:bold/>" else ""
        return "<hh:charPr id=\"$id\" height=\"$height\" textColor=\"$color\" shadeColor=\"none\" " +
            "useFontSpace=\"0\" useKerning=\"0\" symMark=\"NONE\" borderFillIDRef=\"2\">" +
            face + ratio + spacing + relsz + offset + boldXml +
            "<hh:underline type=\"NONE\" shape=\"SOLID\" color=\"#000000\"/>" +
            "<hh:strikeout shape=\"NONE\" color=\"#000000\"/>" +
            "<hh:outline type=\"NONE\"/>" +
            "<hh:shadow type=\"NONE\" color=\"#C0C0C0\" offsetX=\"10\" offsetY=\"10\"/></hh:charPr>"
    }

    private fun paraPr(id: Int, align: String, lineSpacing: Int): String {
        val margin = "<hh:margin><hc:intent value=\"0\" unit=\"HWPUNIT\"/><hc:left value=\"0\" unit=\"HWPUNIT\"/>" +
            "<hc:right value=\"0\" unit=\"HWPUNIT\"/><hc:prev value=\"0\" unit=\"HWPUNIT\"/>" +
            "<hc:next value=\"0\" unit=\"HWPUNIT\"/></hh:margin>"
        val spacing = "<hh:lineSpacing type=\"PERCENT\" value=\"$lineSpacing\" unit=\"HWPUNIT\"/>"
        return "<hh:paraPr id=\"$id\" tabPrIDRef=\"0\" condense=\"0\" fontLineHeight=\"0\" snapToGrid=\"1\" " +
            "suppressLineNumbers=\"0\" checked=\"0\" textDir=\"LTR\">" +
            "<hh:align horizontal=\"$align\" vertical=\"BASELINE\"/>" +
            "<hh:heading type=\"NONE\" idRef=\"0\" level=\"0\"/>" +
            "<hh:breakSetting breakLatinWord=\"KEEP_WORD\" breakNonLatinWord=\"BREAK_WORD\" widowOrphan=\"0\" " +
            "keepWithNext=\"0\" keepLines=\"0\" pageBreakBefore=\"0\" lineWrap=\"BREAK\"/>" +
            "<hh:autoSpacing eAsianEng=\"0\" eAsianNum=\"0\"/>" +
            "<hp:switch><hp:case hp:required-namespace=\"http://www.hancom.co.kr/hwpml/2016/HwpUnitChar\">" +
            margin + spacing + "</hp:case><hp:default>" + margin + spacing + "</hp:default></hp:switch>" +
            "<hh:border borderFillIDRef=\"2\" offsetLeft=\"0\" offsetRight=\"0\" offsetTop=\"0\" offsetBottom=\"0\" " +
            "connect=\"0\" ignoreMargin=\"0\"/></hh:paraPr>"
    }

    private fun borderFill(id: Int, width: String, color: String, fill: String?): String {
        val border = "type=\"SOLID\" width=\"$width\" color=\"$color\""
        val fillXml = if (fill != null) {
            "<hc:fillBrush><hc:winBrush faceColor=\"$fill\" hatchColor=\"#999999\" alpha=\"0\"/></hc:fillBrush>"
        } else ""
        return "<hh:borderFill id=\"$id\" threeD=\"0\" shadow=\"0\" centerLine=\"NONE\" breakCellSeparateLine=\"0\">" +
            "<hh:slash type=\"NONE\" Crooked=\"0\" isCounter=\"0\"/>" +
            "<hh:backSlash type=\"NONE\" Crooked=\"0\" isCounter=\"0\"/>" +
            "<hh:leftBorder $border/><hh:rightBorder $border/><hh:topBorder $border/><hh:bottomBorder $border/>" +
            "<hh:diagonal type=\"SOLID\" width=\"0.1 mm\" color=\"#000000\"/>$fillXml</hh:borderFill>"
    }

    // ---------------------------------------------------------------------------------------
    // content.hpf — 제목 메타데이터
    // ---------------------------------------------------------------------------------------

    private fun patchPackage(hpf: String?, title: String, images: List<HwpBlock.Image> = emptyList()): String? {
        if (hpf == null) return null
        val safe = escapeXml(title.ifBlank { "글자 추출" })
        var out = try {
            Regex("<opf:title\\s*/>").replaceFirst(hpf, "<opf:title>$safe</opf:title>")
        } catch (_: Exception) {
            hpf
        }
        // v2.2.0 — BinData/ 에 넣은 그림을 패키지 목록(manifest)에 올린다.
        if (images.isNotEmpty()) {
            val items = StringBuilder()
            for ((i, img) in images.withIndex()) {
                val ext = imageExt(img.mime)
                items.append("<opf:item id=\"image").append(i + 1).append("\" href=\"BinData/image")
                    .append(i + 1).append('.').append(ext).append("\" media-type=\"")
                    .append(imageMediaType(img.mime)).append("\" isEmbeded=\"1\"/>")
            }
            val end = out.indexOf("</opf:manifest>")
            if (end >= 0) {
                out = out.substring(0, end) + items.toString() + out.substring(end)
            }
        }
        return out
    }

    // ---------------------------------------------------------------------------------------
    // section0.xml — 문단·표 배치
    // ---------------------------------------------------------------------------------------

    private class SectionBuilder(prefix: String, firstPara: String) {
        val sb = StringBuilder(prefix).append(firstPara)
        var y = 0
        var nextId = 1000
        var paragraphs = 0
        var tables = 0
        var images = 0

        fun nextId(): Int = nextId++

        fun addPara(
            text: String,
            style: HwpParaStyle,
            pageBreak: Boolean,
            forceFirstBreak: Boolean = false
        ) {
            val h = HEIGHT[style.charId] ?: 1000
            val trimmed = text.ifEmpty { " " }
            val lines = wrapText(trimmed, TEXT_W, style.charId)
            var first = true
            for (line in lines) {
                var pb = false
                if (first && (pageBreak || forceFirstBreak)) {
                    pb = true
                    y = 0
                } else if (y + h > PAGE_SAFE && y > 0) {
                    pb = true
                    y = 0
                }
                sb.append(paraXml(nextId(), line, style.charId, style.align, y, pb))
                y += h
                first = false
            }
            paragraphs++
        }

        fun addTable(
            rows: List<List<String>>,
            headerRow: Boolean,
            pageBreak: Boolean,
            colWeights: List<Int> = emptyList()
        ) {
            val clean = rows.map { r -> r.map { it.replace("\n", " ").trim() } }
                .filter { r -> r.any { it.isNotEmpty() } }
            if (clean.isEmpty()) return
            val cols = clean.maxOf { it.size }.coerceAtLeast(1)
            if (cols == 1) {
                // 한 열짜리 '표'는 그냥 줄로 쓴다.
                for ((ri, row) in clean.withIndex()) {
                    val text = row.firstOrNull().orEmpty()
                    if (text.isNotEmpty()) {
                        addPara(text, if (headerRow && ri == 0) HwpParaStyle.HEADLINE else HwpParaStyle.BODY,
                            pageBreak = pageBreak && ri == 0)
                    }
                }
                return
            }
            val padded = clean.map { r -> (0 until cols).map { c -> r.getOrElse(c) { "" } } }

            // 열 너비 — v2.2.0: OCR 좌표에서 잰 비율(colWeights)이 있으면 그 비율을, 없으면 글자 수 비례로.
            val weights = IntArray(cols) { c ->
                val given = colWeights.getOrNull(c) ?: 0
                if (given > 0) given.coerceIn(1, 100_000)
                else padded.maxOf { r -> r[c].length }.coerceIn(3, 30)
            }
            val totalW = weights.sum()
            val widths = IntArray(cols)
            var assigned = 0
            for (c in 0 until cols) {
                widths[c] = if (c == cols - 1) TEXT_W - assigned
                else Math.round(TEXT_W.toDouble() * weights[c] / totalW).toInt()
                assigned += widths[c]
            }

            val rowHeights = IntArray(padded.size) { r ->
                val charId = if (headerRow && r == 0) CHAR_TABLE_HEAD else CHAR_TABLE_BODY
                var maxLines = 1
                for (c in 0 until cols) {
                    maxLines = maxOf(maxLines, wrapText(padded[r][c], widths[c], charId).size)
                }
                val ch = HEIGHT[charId] ?: 950
                maxOf(800, maxLines * ch * 135 / 100 + 720)
            }
            val totalH = rowHeights.sum()
            var pb = pageBreak
            if (!pb && y + totalH > PAGE_SAFE && y > 0) pb = true
            if (pb) y = 0

            val tbl = StringBuilder()
            tbl.append("<hp:tbl id=\"").append(nextId()).append("\" zOrder=\"0\" numberingType=\"TABLE\" ")
                .append("textWrap=\"TOP_AND_BOTTOM\" textFlow=\"BOTH_SIDES\" lock=\"0\" dropcapstyle=\"None\" ")
                .append("pageBreak=\"CELL\" repeatHeader=\"1\" rowCnt=\"").append(padded.size)
                .append("\" colCnt=\"").append(cols).append("\" cellSpacing=\"0\" borderFillIDRef=\"")
                .append(BF_OUTER).append("\" noAdjust=\"0\">")
                .append("<hp:sz width=\"").append(TEXT_W).append("\" widthRelTo=\"ABSOLUTE\" height=\"")
                .append(totalH).append("\" heightRelTo=\"ABSOLUTE\" protect=\"0\"/>")
                .append("<hp:pos treatAsChar=\"1\" affectLSpacing=\"0\" flowWithText=\"1\" allowOverlap=\"0\" ")
                .append("holdAnchorAndSO=\"0\" vertRelTo=\"PARA\" horzRelTo=\"COLUMN\" vertAlign=\"TOP\" ")
                .append("horzAlign=\"LEFT\" vertOffset=\"0\" horzOffset=\"0\"/>")
                .append("<hp:outMargin left=\"0\" right=\"0\" top=\"0\" bottom=\"0\"/>")
                .append("<hp:inMargin left=\"380\" right=\"380\" top=\"360\" bottom=\"360\"/>")
            for (r in 0 until padded.size) {
                tbl.append("<hp:tr>")
                for (c in 0 until cols) {
                    val isHead = headerRow && r == 0
                    val charId2 = if (isHead) CHAR_TABLE_HEAD else CHAR_TABLE_BODY
                    val border = if (isHead) BF_HEAD else BF_GRID
                    val paraId = if (isHead) PARA_CELL_CENTER else PARA_CELL_LEFT
                    tbl.append(cellXml(padded[r][c], charId2, border, paraId, r, c, widths[c], rowHeights[r]))
                }
                tbl.append("</hp:tr>")
            }
            tbl.append("</hp:tbl><hp:t/>")

            sb.append("<hp:p id=\"").append(nextId()).append("\" paraPrIDRef=\"").append(PARA_LEFT)
                .append("\" styleIDRef=\"0\" pageBreak=\"").append(if (pb) 1 else 0)
                .append("\" columnBreak=\"0\" merged=\"0\"><hp:run charPrIDRef=\"").append(CHAR_BODY).append("\">")
                .append(tbl).append("</hp:run>")
                .append("<hp:linesegarray><hp:lineseg textpos=\"0\" vertpos=\"").append(y)
                .append("\" vertsize=\"").append(totalH).append("\" textheight=\"").append(totalH)
                .append("\" baseline=\"").append((totalH - 400).coerceAtLeast(100)).append("\" spacing=\"400\" horzpos=\"0\" horzsize=\"")
                .append(TEXT_W).append("\" flags=\"393216\"/></hp:linesegarray></hp:p>")
            y += totalH
            tables++
        }

        /**
         * v2.2.0 — 잘라 낸 그림(그래프·도표·도장)을 문단 안 `hp:pic`으로 넣는다.
         * 크기는 본문 폭 대비 widthRatio로 정하고, 쪽 높이를 넘지 않게 줄인다.
         */
        fun addImage(img: HwpBlock.Image, pageBreak: Boolean) {
            val n = ++images
            val imageId = "image$n"
            val ratio = img.widthRatio.coerceIn(0.15f, 1f)
            var w = Math.round(TEXT_W.toDouble() * ratio).toInt().coerceAtLeast(1200)
            var h = if (img.pixelWidth > 0 && img.pixelHeight > 0) {
                Math.round(w.toDouble() * img.pixelHeight / img.pixelWidth).toInt()
            } else {
                w * 3 / 4
            }
            if (h <= 0) h = w * 3 / 4
            val maxImageH = 56000
            if (h > maxImageH) {
                w = Math.max(1200, Math.round(w.toDouble() * maxImageH / h).toInt())
                h = maxImageH
            }
            var pb = pageBreak
            if (!pb && y + h > PAGE_SAFE && y > 0) pb = true
            if (pb) y = 0

            val picId = nextId()
            val pic = StringBuilder()
            pic.append("<hp:pic id=\"").append(picId).append("\" zOrder=\"0\" numberingType=\"PICTURE\" ")
                .append("textWrap=\"TOP_AND_BOTTOM\" textFlow=\"BOTH_SIDES\" lock=\"0\" dropcapstyle=\"None\" ")
                .append("href=\"\" groupLevel=\"0\" instid=\"").append(picId).append("\" reverse=\"0\">")
                .append("<hp:offset x=\"0\" y=\"0\"/>")
                .append("<hp:orgSz width=\"").append(w).append("\" height=\"").append(h).append("\"/>")
                .append("<hp:curSz width=\"0\" height=\"0\"/>")
                .append("<hp:flip horizontal=\"0\" vertical=\"0\"/>")
                .append("<hp:rotationInfo angle=\"0\" centerX=\"").append(w / 2).append("\" centerY=\"")
                .append(h / 2).append("\" rotateimage=\"1\"/>")
                .append("<hp:renderingInfo>")
                .append("<hc:transMatrix e1=\"1\" e2=\"0\" e3=\"0\" e4=\"0\" e5=\"1\" e6=\"0\"/>")
                .append("<hc:scaMatrix e1=\"1\" e2=\"0\" e3=\"0\" e4=\"0\" e5=\"1\" e6=\"0\"/>")
                .append("<hc:rotMatrix e1=\"1\" e2=\"0\" e3=\"0\" e4=\"0\" e5=\"1\" e6=\"0\"/>")
                .append("</hp:renderingInfo>")
                .append("<hc:img binaryItemIDRef=\"").append(imageId)
                .append("\" bright=\"0\" contrast=\"0\" effect=\"REAL_PIC\" alpha=\"0\"/>")
                .append("<hp:imgRect><hc:pt0 x=\"0\" y=\"0\"/><hc:pt1 x=\"").append(w)
                .append("\" y=\"0\"/><hc:pt2 x=\"").append(w).append("\" y=\"").append(h)
                .append("\"/><hc:pt3 x=\"0\" y=\"").append(h).append("\"/></hp:imgRect>")
                .append("<hp:imgClip left=\"0\" right=\"").append(w).append("\" top=\"0\" bottom=\"")
                .append(h).append("\"/>")
                .append("<hp:inMargin left=\"0\" right=\"0\" top=\"0\" bottom=\"0\"/>")
                .append("<hp:imgDim dimwidth=\"").append(w).append("\" dimheight=\"").append(h).append("\"/>")
                .append("<hp:effects/>")
                .append("<hp:sz width=\"").append(w).append("\" widthRelTo=\"ABSOLUTE\" height=\"")
                .append(h).append("\" heightRelTo=\"ABSOLUTE\" protect=\"0\"/>")
                .append("<hp:pos treatAsChar=\"1\" affectLSpacing=\"0\" flowWithText=\"1\" allowOverlap=\"0\" ")
                .append("holdAnchorAndSO=\"0\" vertRelTo=\"PARA\" horzRelTo=\"COLUMN\" vertAlign=\"TOP\" ")
                .append("horzAlign=\"CENTER\" vertOffset=\"0\" horzOffset=\"0\"/>")
                .append("<hp:outMargin left=\"0\" right=\"0\" top=\"0\" bottom=\"0\"/>")
                .append("</hp:pic><hp:t/>")

            sb.append("<hp:p id=\"").append(nextId()).append("\" paraPrIDRef=\"").append(PARA_CENTER)
                .append("\" styleIDRef=\"0\" pageBreak=\"").append(if (pb) 1 else 0)
                .append("\" columnBreak=\"0\" merged=\"0\"><hp:run charPrIDRef=\"").append(CHAR_BODY).append("\">")
                .append(pic).append("</hp:run>")
                .append("<hp:linesegarray><hp:lineseg textpos=\"0\" vertpos=\"").append(y)
                .append("\" vertsize=\"").append(h).append("\" textheight=\"").append(h)
                .append("\" baseline=\"").append((h - 400).coerceAtLeast(100)).append("\" spacing=\"0\" horzpos=\"0\" horzsize=\"")
                .append(TEXT_W).append("\" flags=\"393216\"/></hp:linesegarray></hp:p>")
            y += h
        }

        private fun cellXml(
            text: String,
            charId: Int,
            border: Int,
            paraId: Int,
            row: Int,
            col: Int,
            width: Int,
            height: Int
        ): String {
            val ch = HEIGHT[charId] ?: 950
            val lines = wrapText(text, width, charId)
            val paras = StringBuilder()
            var vert = 0
            for (i in lines.indices) {
                val ln = lines[i]
                paras.append("<hp:p id=\"").append(nextId()).append("\" paraPrIDRef=\"").append(paraId)
                    .append("\" styleIDRef=\"0\" pageBreak=\"0\" columnBreak=\"0\" merged=\"0\">")
                    .append("<hp:run charPrIDRef=\"").append(charId).append("\"><hp:t>")
                    .append(escapeXml(ln.ifEmpty { " " })).append("</hp:t></hp:run>")
                    .append("<hp:linesegarray><hp:lineseg textpos=\"0\" vertpos=\"").append(vert)
                    .append("\" vertsize=\"").append(ch).append("\" textheight=\"").append(ch)
                    .append("\" baseline=\"").append(ch * 85 / 100).append("\" spacing=\"").append(ch / 2)
                    .append("\" horzpos=\"0\" horzsize=\"").append(maxOf(1200, width - 760))
                    .append("\" flags=\"393216\"/></hp:linesegarray></hp:p>")
                vert += ch
            }
            return "<hp:tc name=\"\" header=\"0\" hasMargin=\"0\" protect=\"0\" editable=\"0\" dirty=\"1\" " +
                "borderFillIDRef=\"$border\">" +
                "<hp:subList id=\"\" textDirection=\"HORIZONTAL\" lineWrap=\"BREAK\" vertAlign=\"CENTER\" " +
                "linkListIDRef=\"0\" linkListNextIDRef=\"0\" textWidth=\"0\" textHeight=\"0\" hasTextRef=\"0\" hasNumRef=\"0\">" +
                paras + "</hp:subList>" +
                "<hp:cellAddr colAddr=\"$col\" rowAddr=\"$row\"/>" +
                "<hp:cellSpan colSpan=\"1\" rowSpan=\"1\"/>" +
                "<hp:cellSz width=\"$width\" height=\"$height\"/>" +
                "<hp:cellMargin left=\"380\" right=\"380\" top=\"360\" bottom=\"360\"/></hp:tc>"
        }

        private fun paraXml(id: Int, text: String, charId: Int, paraId: Int, vertpos: Int, pageBreak: Boolean): String {
            val h = HEIGHT[charId] ?: 1000
            return "<hp:p id=\"$id\" paraPrIDRef=\"$paraId\" styleIDRef=\"0\" pageBreak=\"${if (pageBreak) 1 else 0}\" " +
                "columnBreak=\"0\" merged=\"0\"><hp:run charPrIDRef=\"$charId\"><hp:t>${escapeXml(text)}</hp:t></hp:run>" +
                "<hp:linesegarray><hp:lineseg textpos=\"0\" vertpos=\"$vertpos\" vertsize=\"$h\" textheight=\"$h\" " +
                "baseline=\"${h * 85 / 100}\" spacing=\"${h / 2}\" horzpos=\"0\" horzsize=\"$TEXT_W\" flags=\"393216\"/>" +
                "</hp:linesegarray></hp:p>"
        }
    }

    private fun buildSection(sectionTemplate: String, doc: HwpDocument): String {
        val firstP = sectionTemplate.indexOf("<hp:p")
        val firstEnd = sectionTemplate.indexOf("</hp:p>")
        if (firstP < 0 || firstEnd < 0) return sectionTemplate
        val prefix = sectionTemplate.substring(0, firstP)
        val firstPara = sectionTemplate.substring(firstP, firstEnd + "</hp:p>".length)
        val builder = SectionBuilder(prefix, firstPara)

        if (doc.blocks.isEmpty()) {
            builder.addPara(doc.title.ifBlank { " " }, HwpParaStyle.BODY, pageBreak = false)
        }
        for (block in doc.blocks) {
            when (block) {
                is HwpBlock.Para -> {
                    val parts = block.text.replace("\r\n", "\n").replace('\r', '\n').split("\n")
                    if (parts.isEmpty()) {
                        builder.addPara(" ", block.style, block.pageBreak)
                    } else {
                        parts.forEachIndexed { i, part ->
                            builder.addPara(part, block.style, block.pageBreak && i == 0)
                        }
                    }
                }
                is HwpBlock.Table -> builder.addTable(block.rows, block.headerRow, block.pageBreak, block.colWeights)
                is HwpBlock.Image -> builder.addImage(block, block.pageBreak)
            }
        }
        builder.sb.append("</hs:sec>")
        return builder.sb.toString()
    }

    // ---------------------------------------------------------------------------------------
    // 글자 폭 계산으로 줄 나누기 (한글 1.0 / 영문·숫자 0.55)
    // ---------------------------------------------------------------------------------------

    private fun wrapText(text: String, width: Int, charId: Int): List<String> {
        val chH = HEIGHT[charId] ?: 1000
        val cap = maxOf(2.0, (width - 900) / chH.toDouble() / 1.14)
        val out = ArrayList<String>()
        for (seg in text.split("\n")) {
            if (seg.isEmpty()) {
                out.add("")
                continue
            }
            var cur = StringBuilder()
            var wsum = 0.0
            for (ch in seg) {
                val cw = if (ch.code < 0x2E80) 0.55 else 1.0
                if (wsum + cw > cap && cur.isNotEmpty()) {
                    out.add(cur.toString())
                    cur = StringBuilder()
                    wsum = 0.0
                }
                cur.append(ch)
                wsum += cw
            }
            if (cur.isNotEmpty()) out.add(cur.toString())
        }
        return if (out.isEmpty()) listOf("") else out
    }

    internal fun escapeXml(raw: String): String {
        val sb = StringBuilder(raw.length + 16)
        for (c in raw) {
            when {
                c == '&' -> sb.append("&amp;")
                c == '<' -> sb.append("&lt;")
                c == '>' -> sb.append("&gt;")
                c == '"' -> sb.append("&quot;")
                c == '\t' -> sb.append("    ")
                c == '\n' || c == '\r' -> sb.append(' ')
                c.code < 0x20 -> { /* XML 1.0 에서 금지된 제어문자 제거 */ }
                c.code == 0xFFFE || c.code == 0xFFFF -> { /* 제거 */ }
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }
}
