package com.saebit.viewer

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * v2.2.0 — 픽셀 좌표 사각형. 오른쪽(right)·아래(bottom)는 여는 끝(exclusive)이다.
 */
data class OcrRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2

    fun expand(px: Int) = OcrRect(left - px, top - px, right + px, bottom + px)

    fun clampTo(w: Int, h: Int) = OcrRect(
        left.coerceIn(0, w), top.coerceIn(0, h),
        right.coerceIn(0, w), bottom.coerceIn(0, h)
    )

    fun contains(x: Int, y: Int): Boolean = x >= left && x < right && y >= top && y < bottom

    fun union(other: OcrRect) = OcrRect(
        min(left, other.left), min(top, other.top),
        max(right, other.right), max(bottom, other.bottom)
    )
}

/**
 * v2.2.0 — 사진에서 글자가 아닌 부분(그래프·도표·도장·그림)을 잘라 담은 그림 한 조각.
 * [left]..[bottom]은 OCR에 쓴 쪽 이미지([OcrPage])의 픽셀 좌표이고,
 * [bytes]는 그 영역을 PNG 등으로 인코딩한 실제 이미지 데이터다.
 */
class OcrFigure(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val pixelWidth: Int,
    val pixelHeight: Int,
    val bytes: ByteArray,
    val mime: String = "image/png"
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val rect: OcrRect get() = OcrRect(left, top, right, bottom)
}

/**
 * v2.2.0 — OCR 글자 상자 바깥에 있는 **비백색 시각 영역**(그래프·도표·도장·그림)을 찾아 크롭한다.
 *
 * 안드로이드 API를 쓰지 않는 순수 Kotlin(ARGB 픽셀 배열)이라 호스트 JVM 단위 테스트에서 그대로 검증한다.
 *  1. 종이(배경) 밝기를 추정해 글씨·선·색칠을 '잉크' 픽셀로 본다(색이 있는 도장·그래프도 포함).
 *  2. 일정 크기의 격자 칸으로 나눠 잉크가 있는 칸을 찾고, OCR 글자 상자(과 표 영역)가 덮은 칸은 뺀다.
 *  3. 남은 칸을 8방향으로 이어 붙이고(붙어 있는 조각은 가까우면 합침) 격자 조각 중
 *     너무 작거나 너무 엉성한 것(점 노이즈·밑줄·테두리선)을 뺀 뒤 정확한 픽셀 사각형으로 다듬는다.
 *  4. 너무 큰 영역(쪽 전체를 덮는 사진·그림자)은 표·본문으로 보고 거른다.
 */
object OcrFigureDetector {

    data class Options(
        /** 격자 칸 크기(px). 0이면 이미지 크기에서 자동으로 정한다. */
        val cellSize: Int = 0,
        /** OCR 글자 상자를 둘레로 얼마나 넓혀 잉크 칸에서 뺄지(px). 0이면 격자 칸 크기. */
        val textPadding: Int = 0,
        /** 떨어진 조각을 같은 그림으로 합칠 최대 간격(격자 칸 수). */
        val mergeGapCells: Int = 2,
        val minWidthRatio: Double = 0.04,
        val minHeightRatio: Double = 0.02,
        val minWidthPx: Int = 48,
        val minHeightPx: Int = 36,
        val minInkPixels: Int = 180,
        /** 사각형 안에서 잉크 픽셀이 차지하는 최소 비율. */
        val minDensity: Double = 0.02,
        /** 쪽 전체에서 이 비율보다 큰 영역은 그림이 아니라 배경 사진·그림자로 본다. */
        val maxAreaRatio: Double = 0.72,
        /** 영역 안에 OCR 글자 줄이 이만큼 넘게 들어 있으면 그림이 아니라 표 격자·서식 틀로 본다. */
        val maxTextLinesInside: Int = 3
    )

    /** 잉크가 있는 픽셀인가 (배경 종이가 아닌 픽셀). */
    private fun isInk(argb: Int, darkLimit: Int): Boolean {
        val a = (argb ushr 24) and 0xFF
        if (a < 32) return false
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val lum = (r * 299 + g * 587 + b * 114) / 1000
        val sat = max(r, max(g, b)) - min(r, min(g, b))
        return lum < darkLimit || sat > 40
    }

    /** 쪽 전체 픽셀에서 종이 밝기를 추정해 '글씨·선'으로 볼 밝기 한계를 정한다. */
    private fun estimateDarkLimit(argb: IntArray): Int {
        val hist = IntArray(64)
        val stride = max(1, argb.size / 200_000)
        var n = 0
        var i = 0
        while (i < argb.size) {
            val c = argb[i]
            if (((c ushr 24) and 0xFF) >= 32) {
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val lum = (r * 299 + g * 587 + b * 114) / 1000
                hist[(lum * 63 / 255).coerceIn(0, 63)]++
                n++
            }
            i += stride
        }
        if (n == 0) return 220
        // 종이는 쪽의 대부분을 차지하므로 70% 지점 밝기를 종이 밝기로 본다.
        val target = (n * 0.70).roundToInt()
        var acc = 0
        var paper = 31
        for (bin in 0..63) {
            acc += hist[bin]
            if (acc >= target) {
                paper = bin * 255 / 63
                break
            }
        }
        return (paper - 28).coerceIn(90, 220)
    }

    fun detect(
        width: Int,
        height: Int,
        argb: IntArray,
        textRects: List<OcrRect>,
        options: Options = Options()
    ): List<OcrRect> {
        if (width <= 0 || height <= 0 || argb.size < width * height) return emptyList()
        val cell = if (options.cellSize > 0) options.cellSize
        else max(4, min(width, height) / 200)
        val textPad = if (options.textPadding > 0) options.textPadding else cell
        val gw = (width + cell - 1) / cell
        val gh = (height + cell - 1) / cell
        val darkLimit = estimateDarkLimit(argb)

        // 1) 칸마다 잉크 픽셀 수
        val cellInk = IntArray(gw * gh)
        var y = 0
        while (y < height) {
            val gy = y / cell
            val yEnd = min(height, (gy + 1) * cell)
            while (y < yEnd) {
                val rowBase = y * width
                var x = 0
                while (x < width) {
                    if (isInk(argb[rowBase + x], darkLimit)) {
                        cellInk[(y / cell) * gw + x / cell]++
                    }
                    x++
                }
                y++
            }
        }

        // 2) OCR 글자 상자(표 영역 포함)가 덮은 칸은 뺀다
        val textMask = BooleanArray(gw * gh)
        for (raw in textRects) {
            val r = raw.expand(textPad)
            val x0 = (r.left / cell).coerceIn(0, gw - 1)
            val x1 = ((r.right - 1) / cell).coerceIn(0, gw - 1)
            val y0 = (r.top / cell).coerceIn(0, gh - 1)
            val y1 = ((r.bottom - 1) / cell).coerceIn(0, gh - 1)
            if (r.right <= 0 || r.bottom <= 0 || r.left >= width || r.top >= height) continue
            for (gy in y0..y1) for (gx in x0..x1) textMask[gy * gw + gx] = true
        }
        val mask = BooleanArray(gw * gh)
        for (i in mask.indices) mask[i] = cellInk[i] > 0 && !textMask[i]

        // 3) 8방향 연결 조각
        val label = IntArray(gw * gh) { -1 }
        val comps = ArrayList<Comp>()
        val stack = IntArray(gw * gh)
        for (start in mask.indices) {
            if (!mask[start] || label[start] >= 0) continue
            val id = comps.size
            var sp = 0
            stack[sp++] = start
            label[start] = id
            var minX = gw
            var minY = gh
            var maxX = -1
            var maxY = -1
            var cells = 0
            while (sp > 0) {
                val cur = stack[--sp]
                val cx = cur % gw
                val cy = cur / gw
                cells++
                if (cx < minX) minX = cx
                if (cx > maxX) maxX = cx
                if (cy < minY) minY = cy
                if (cy > maxY) maxY = cy
                for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = cx + dx
                    val ny = cy + dy
                    if (nx < 0 || ny < 0 || nx >= gw || ny >= gh) continue
                    val ni = ny * gw + nx
                    if (mask[ni] && label[ni] < 0) {
                        label[ni] = id
                        stack[sp++] = ni
                    }
                }
            }
            comps.add(Comp(minX, minY, maxX, maxY, cells))
        }

        // 아주 작은 조각(먼지·점 노이즈)은 합치기 전에 버린다.
        val seeds = comps.filter { it.cells >= 2 && it.inkPixels(cellInk, gw, cell) >= 24 }
        if (seeds.isEmpty()) return emptyList()

        // 4) 가까운 조각 합치기 (그래프 막대·축·글자 라벨처럼 조금 떨어진 부분을 한 그림으로)
        val parent = IntArray(seeds.size) { it }
        val rootBox = Array(seeds.size) { seeds[it] }
        fun find(a: Int): Int {
            var v = a
            while (parent[v] != v) {
                parent[v] = parent[parent[v]]
                v = parent[v]
            }
            return v
        }
        val gap = options.mergeGapCells
        var merged = true
        while (merged) {
            merged = false
            for (i in seeds.indices) {
                val ri = find(i)
                val boxA = rootBox[ri]
                for (j in i + 1 until seeds.size) {
                    val rj = find(j)
                    if (ri == rj) continue
                    val boxB = rootBox[rj]
                    if (boxA.gap(boxB) <= gap) {
                        parent[rj] = ri
                        rootBox[ri] = boxA.union(boxB)
                        merged = true
                        break
                    }
                }
                if (merged) break
            }
        }
        val groups = LinkedHashMap<Int, MutableList<Int>>()
        for (i in seeds.indices) groups.getOrPut(find(i)) { ArrayList() }.add(i)

        // 5) 픽셀 단위로 사각형을 다듬고 거른다
        val minW = max(options.minWidthPx, (width * options.minWidthRatio).roundToInt())
        val minH = max(options.minHeightPx, (height * options.minHeightRatio).roundToInt())
        val maxArea = width.toDouble() * height * options.maxAreaRatio
        val out = ArrayList<OcrRect>()
        for (g in groups.values) {
            var box: Comp? = null
            for (i in g) box = if (box == null) seeds[i] else box.union(seeds[i])
            if (box == null) continue
            val px0 = box.minX * cell
            val py0 = box.minY * cell
            val px1 = min(width, (box.maxX + 1) * cell)
            val py1 = min(height, (box.maxY + 1) * cell)
            var l = Int.MAX_VALUE
            var t = Int.MAX_VALUE
            var r = -1
            var b = -1
            var ink = 0
            for (py in py0 until py1) {
                val rowBase = py * width
                val gridRow = (py / cell) * gw
                for (px in px0 until px1) {
                    if (textMask[gridRow + px / cell]) continue
                    if (!isInk(argb[rowBase + px], darkLimit)) continue
                    ink++
                    if (px < l) l = px
                    if (px > r) r = px
                    if (py < t) t = py
                    if (py > b) b = py
                }
            }
            if (r < 0) continue
            val rect = OcrRect(l, t, r + 1, b + 1)
            val w = rect.width
            val h = rect.height
            if (w < minW || h < minH) continue
            if (ink < options.minInkPixels) continue
            if (ink.toDouble() / (w.toDouble() * h) < options.minDensity) continue
            if (w.toDouble() * h > maxArea) continue
            // 표의 격자선·서식 테두리처럼 글자 상자들을 감싸는 틀은 그림이 아니다.
            var linesInside = 0
            for (tr in textRects) if (rect.contains(tr.centerX, tr.centerY)) linesInside++
            if (linesInside > options.maxTextLinesInside) continue
            out.add(rect)
        }
        // 위 → 아래, 같은 줄이면 왼쪽 → 오른쪽
        out.sortWith(compareBy({ it.top }, { it.left }))
        return out
    }

    /** 결과를 [Rect]들로 돌려준다(편의). */
    fun detectRects(width: Int, height: Int, argb: IntArray, textRects: List<OcrRect>): List<OcrRect> =
        detect(width, height, argb, textRects)

    private class Comp(val minX: Int, val minY: Int, val maxX: Int, val maxY: Int, val cells: Int) {
        fun union(o: Comp) = Comp(
            min(minX, o.minX), min(minY, o.minY),
            max(maxX, o.maxX), max(maxY, o.maxY), cells + o.cells
        )

        fun gap(o: Comp): Int {
            val gx = max(0, max(minX, o.minX) - min(maxX, o.maxX))
            val gy = max(0, max(minY, o.minY) - min(maxY, o.maxY))
            return max(gx, gy)
        }
    }

    private fun Comp.inkPixels(cellInk: IntArray, gw: Int, cell: Int): Int {
        var sum = 0
        for (gy in minY..maxY) for (gx in minX..maxX) sum += cellInk[gy * gw + gx]
        return sum
    }

    /** 영역을 [pad]만큼 여유를 두고 잘라 ARGB 픽셀 배열로 돌려준다. 쪽 밖은 흰색으로 채운다. */
    fun crop(width: Int, height: Int, argb: IntArray, rect: OcrRect, pad: Int = 6): IntArray {
        return cropWithSize(width, height, argb, rect, pad).argb
    }

    data class Crop(val width: Int, val height: Int, val argb: IntArray)

    fun cropWithSize(width: Int, height: Int, argb: IntArray, rect: OcrRect, pad: Int = 6): Crop {
        val r = OcrRect(rect.left - pad, rect.top - pad, rect.right + pad, rect.bottom + pad).clampTo(width, height)
        val w = max(1, r.width)
        val h = max(1, r.height)
        val out = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        for (py in 0 until h) {
            val sy = r.top + py
            if (sy < 0 || sy >= height) continue
            for (px in 0 until w) {
                val sx = r.left + px
                if (sx < 0 || sx >= width) continue
                out[py * w + px] = argb[sy * width + sx]
            }
        }
        return Crop(w, h, out)
    }
}

/**
 * v2.2.0 — OCR 결과([OcrPage])에서 글자가 아닌 그림 영역을 찾아 크롭·PNG 인코딩해 [OcrPage.figures]에
 * 붙여 준다. [OcrReviewActivity]와 단위 테스트가 같은 코드를 쓴다.
 */
object OcrFigureExtractor {

    fun extract(width: Int, height: Int, argb: IntArray, page: OcrPage): OcrPage {
        if (width <= 0 || height <= 0) return page
        val textRects = ArrayList<OcrRect>()
        for (line in page.lines) {
            if (line.text.isNotBlank() && line.right > line.left && line.bottom > line.top) {
                textRects.add(OcrRect(line.left, line.top, line.right, line.bottom))
            }
        }
        // 표 안의 격자선·칸 칠은 그림이 아니라 표이므로 글자 영역에 넣어 그림 검출에서 뺀다.
        val sorted = page.lines.filter { it.text.isNotBlank() }
            .sortedWith(compareBy({ it.top }, { it.left }))
        for (table in OcrTableDetector.detect(sorted, page.width, page.height)) textRects.add(table.rect)

        val regions = OcrFigureDetector.detect(width, height, argb, textRects)
        if (regions.isEmpty()) return page

        val figures = ArrayList<OcrFigure>()
        for (region in regions) {
            val crop = OcrFigureDetector.cropWithSize(width, height, argb, region)
            if (crop.width <= 0 || crop.height <= 0) continue
            val bytes = PngEncoder.encode(crop.width, crop.height, crop.argb)
            figures.add(
                OcrFigure(
                    left = region.left,
                    top = region.top,
                    right = region.right,
                    bottom = region.bottom,
                    pixelWidth = crop.width,
                    pixelHeight = crop.height,
                    bytes = bytes,
                    mime = "image/png"
                )
            )
        }
        return if (figures.isEmpty()) page else page.copy(figures = figures)
    }
}

/**
 * v2.2.0 — 잘라 낸 그림을 PNG로 인코딩한다. 순수 Kotlin(Deflater)만 써서 안드로이드와 단위 테스트
 * 양쪽에서 같은 코드로 동작한다. (8비트 RGBA, 필터 없음)
 */
object PngEncoder {

    private val SIGNATURE = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    )

    fun encode(width: Int, height: Int, argb: IntArray): ByteArray {
        require(width > 0 && height > 0) { "PNG 크기가 잘못됐어요: $width x $height" }
        val out = ByteArrayOutputStream(64 * 1024)
        out.write(SIGNATURE)
        val ihdr = ByteArray(13)
        writeInt(ihdr, 0, width)
        writeInt(ihdr, 4, height)
        ihdr[8] = 8 // bit depth
        ihdr[9] = 6 // color type: RGBA
        ihdr[10] = 0
        ihdr[11] = 0
        ihdr[12] = 0
        chunk(out, "IHDR", ihdr)

        val stride = width * 4 + 1
        val raw = ByteArray(stride * height)
        var p = 0
        for (y in 0 until height) {
            raw[p++] = 0 // filter: None
            val row = y * width
            for (x in 0 until width) {
                val c = argb[row + x]
                raw[p++] = ((c ushr 16) and 0xFF).toByte()
                raw[p++] = ((c ushr 8) and 0xFF).toByte()
                raw[p++] = (c and 0xFF).toByte()
                raw[p++] = ((c ushr 24) and 0xFF).toByte()
            }
        }
        val deflater = Deflater(Deflater.BEST_SPEED)
        val compressed = ByteArrayOutputStream((raw.size / 4).coerceAtLeast(1024))
        try {
            deflater.setInput(raw)
            deflater.finish()
            val buf = ByteArray(64 * 1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) compressed.write(buf, 0, n)
            }
        } finally {
            deflater.end()
        }
        chunk(out, "IDAT", compressed.toByteArray())
        chunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        writeInt(out, data.size)
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        out.write(typeBytes)
        out.write(data)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        writeInt(out, crc.value.toInt())
    }

    private fun writeInt(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeInt(buf: ByteArray, off: Int, value: Int) {
        buf[off] = ((value ushr 24) and 0xFF).toByte()
        buf[off + 1] = ((value ushr 16) and 0xFF).toByte()
        buf[off + 2] = ((value ushr 8) and 0xFF).toByte()
        buf[off + 3] = (value and 0xFF).toByte()
    }

    /** PNG 파일의 IHDR에서 가로·세로 픽셀을 읽는다(테스트·검증용). */
    fun pngSize(bytes: ByteArray): Pair<Int, Int>? {
        if (bytes.size < 24) return null
        for (i in 0 until 8) if (bytes[i] != SIGNATURE[i]) return null
        fun i32(off: Int): Int =
            ((bytes[off].toInt() and 0xFF) shl 24) or ((bytes[off + 1].toInt() and 0xFF) shl 16) or
                ((bytes[off + 2].toInt() and 0xFF) shl 8) or (bytes[off + 3].toInt() and 0xFF)
        return Pair(i32(16), i32(20))
    }
}
