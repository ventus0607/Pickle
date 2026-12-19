package com.saebit.viewer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * v2.1.0 — 카메라로 찍은 서류를 PDF로 만들 때 고르는 보정 필터.
 */
enum class ScanFilter(val label: String) {
    ORIGINAL("원본"),
    DOCUMENT("문서 선명"),
    GRAYSCAN("흑백 스캔");

    companion object {
        fun fromName(name: String?): ScanFilter =
            entries.firstOrNull { it.name == name } ?: ORIGINAL
    }
}

/**
 * 필터 계산의 순수 Kotlin 부분 — 안드로이드 클래스가 없어 단위 테스트로 검증한다.
 */
object ScanFilterMath {

    /** 밝기 히스토그램에서 상위 [fraction] (0~1) 위치의 값. */
    fun histogramPercentile(gray: IntArray, fraction: Double): Int {
        if (gray.isEmpty()) return 0
        val hist = IntArray(256)
        for (v in gray) hist[v.coerceIn(0, 255)]++
        val target = (gray.size * fraction.coerceIn(0.0, 1.0)).toInt().coerceAtLeast(1)
        var acc = 0
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= target) return v
        }
        return 255
    }

    /** [low]~[high] 구간을 0~255로 펴는 룩업 테이블. [gamma] < 1 이면 중간 밝기를 밝게. */
    fun levelsLut(low: Int, high: Int, gamma: Double = 1.0): IntArray {
        val lo = low.coerceIn(0, 254)
        val hi = high.coerceIn(lo + 1, 255)
        val span = (hi - lo).toDouble()
        return IntArray(256) { i ->
            val t = ((i - lo) / span).coerceIn(0.0, 1.0)
            val g = if (abs(gamma - 1.0) < 0.001) t else Math.pow(t, gamma)
            (g * 255.0).roundToInt().coerceIn(0, 255)
        }
    }

    /** Otsu 방법으로 글자(어두운 쪽)와 종이(밝은 쪽)를 가르는 문턱값. */
    fun otsuThreshold(gray: IntArray): Int {
        if (gray.isEmpty()) return 128
        val hist = IntArray(256)
        for (v in gray) hist[v.coerceIn(0, 255)]++
        val total = gray.size.toDouble()
        var sumAll = 0.0
        for (v in 0..255) sumAll += v * hist[v].toDouble()
        var sumB = 0.0
        var wB = 0.0
        var best = 0.0
        var threshold = 128
        for (t in 0..255) {
            wB += hist[t]
            if (wB == 0.0) continue
            val wF = total - wB
            if (wF == 0.0) break
            sumB += t * hist[t].toDouble()
            val mB = sumB / wB
            val mF = (sumAll - sumB) / wF
            val between = wB * wF * (mB - mF) * (mB - mF)
            if (between > best) {
                best = between
                threshold = t
            }
        }
        return threshold
    }

    /**
     * 글자 줄이 가장 또렷하게 나뉘는 회전 각도(도, -maxDeg..+maxDeg)를 찾는다.
     * 이진화한 글자 픽셀을 각도만큼 돌린 뒤 가로줄(행) 합의 분산이 최대가 되는 각도를 고른다.
     * 글자 픽셀이 너무 적으면 0.
     */
    fun deskewAngle(gray: IntArray, w: Int, h: Int, maxDeg: Double = 8.0, stepDeg: Double = 1.0): Double {
        if (w <= 4 || h <= 4 || gray.size < w * h) return 0.0
        val threshold = otsuThreshold(gray)
        val xs = ArrayList<Int>()
        val ys = ArrayList<Int>()
        val stride = maxOf(1, minOf(w, h) / 400)
        var total = 0
        for (y in 0 until h step stride) {
            for (x in 0 until w step stride) {
                val v = gray[y * w + x]
                if (v <= threshold) {
                    xs.add(x - w / 2)
                    ys.add(y - h / 2)
                    total++
                }
            }
        }
        if (total < 40) return 0.0
        var bestAngle = 0.0
        var bestScore = -1.0
        var angle = -maxDeg
        while (angle <= maxDeg + 1e-9) {
            val rad = Math.toRadians(angle)
            val s = sin(rad)
            val c = cos(rad)
            val rows = IntArray(h + 4)
            for (i in xs.indices) {
                val y2 = (xs[i] * s + ys[i] * c).roundToInt() + h / 2 + 2
                if (y2 in rows.indices) rows[y2]++
            }
            var score = 0.0
            for (r in rows) if (r > 0) score += r.toDouble() * r
            if (score > bestScore) {
                bestScore = score
                bestAngle = angle
            }
            angle += stepDeg
        }
        return bestAngle
    }
}

/**
 * 서류 사진에 실제로 필터를 입히는 부분.
 *
 * - [ScanFilter.DOCUMENT] : 기울기 자동 보정(±8°) → 종이/글자 밝기 범위 펴기 → 약한 샤프닝
 * - [ScanFilter.GRAYSCAN] : 기울기 자동 보정 → 흑백 → 적응형 이진화(그림자·조명 얼룩에도 글자가 살아남음)
 */
object ScanFilters {

    private const val MIN_DESKEW_DEGREE = 1.2

    fun apply(source: Bitmap, filter: ScanFilter): Bitmap {
        if (filter == ScanFilter.ORIGINAL) return source
        return try {
            var bitmap = source
            val gray = grayscale(bitmap)
            val angle = ScanFilterMath.deskewAngle(gray, bitmap.width, bitmap.height)
            if (abs(angle) >= MIN_DESKEW_DEGREE) {
                val rotated = rotate(bitmap, -angle)
                if (rotated != bitmap) bitmap = rotated
            }
            when (filter) {
                ScanFilter.DOCUMENT -> enhanceDocument(bitmap)
                ScanFilter.GRAYSCAN -> blackAndWhiteScan(bitmap)
                ScanFilter.ORIGINAL -> bitmap
            }
        } catch (_: OutOfMemoryError) {
            source
        } catch (_: Throwable) {
            source
        }
    }

    private fun grayscale(bitmap: Bitmap): IntArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val gray = IntArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            gray[i] = (r * 77 + g * 150 + b * 29) shr 8
        }
        return gray
    }

    /** 작은 각도만큼 돌리고 생긴 빈 모서리는 흰 종이색으로 채운다. */
    fun rotate(source: Bitmap, degrees: Double): Bitmap {
        return try {
            val w = source.width
            val h = source.height
            val matrix = Matrix().apply { postRotate(degrees.toFloat(), w / 2f, h / 2f) }
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            canvas.drawBitmap(source, matrix, paint)
            out
        } catch (_: Throwable) {
            source
        }
    }

    private fun enhanceDocument(bitmap: Bitmap): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val gray = IntArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            gray[i] = (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
        }
        val low = ScanFilterMath.histogramPercentile(gray, 0.02).coerceAtMost(90)
        val high = ScanFilterMath.histogramPercentile(gray, 0.93).coerceAtLeast(low + 40).coerceAtMost(250)
        val lut = ScanFilterMath.levelsLut(low, high, gamma = 0.92)
        // 색은 유지하되 밝기 기준으로 편다 — 채널마다 따로 펴면 색이 더 자연스럽게 살아난다.
        val rLut = IntArray(256); val gLut = IntArray(256); val bLut = IntArray(256)
        for (v in 0..255) {
            rLut[v] = lut[v]; gLut[v] = lut[v]; bLut[v] = lut[v]
        }
        val outPixels = IntArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            val a = (p ushr 24) and 0xFF
            val r = rLut[(p shr 16) and 0xFF]
            val g = gLut[(p shr 8) and 0xFF]
            val b = bLut[p and 0xFF]
            outPixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        sharpen(outPixels, w, h)
        return Bitmap.createBitmap(outPixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /** 가벼운 언샤프 마스크(가운데 5, 상하좌우 -1, 대각 -0.25 대신 단순 4이웃). */
    private fun sharpen(pixels: IntArray, w: Int, h: Int) {
        if (w < 3 || h < 3) return
        val src = pixels.copyOf()
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                val c = src[i]
                val up = src[i - w]
                val down = src[i + w]
                val left = src[i - 1]
                val right = src[i + 1]
                val r = clamp255(5 * ((c shr 16) and 0xFF) - ((up shr 16) and 0xFF) - ((down shr 16) and 0xFF) - ((left shr 16) and 0xFF) - ((right shr 16) and 0xFF))
                val g = clamp255(5 * ((c shr 8) and 0xFF) - ((up shr 8) and 0xFF) - ((down shr 8) and 0xFF) - ((left shr 8) and 0xFF) - ((right shr 8) and 0xFF))
                val b = clamp255(5 * (c and 0xFF) - (up and 0xFF) - (down and 0xFF) - (left and 0xFF) - (right and 0xFF))
                val blend = 0.55
                val rr = (((c shr 16) and 0xFF) * (1 - blend) + r * blend).roundToInt().coerceIn(0, 255)
                val gg = (((c shr 8) and 0xFF) * (1 - blend) + g * blend).roundToInt().coerceIn(0, 255)
                val bb = ((c and 0xFF) * (1 - blend) + b * blend).roundToInt().coerceIn(0, 255)
                pixels[i] = (c and 0xFF000000.toInt()) or (rr shl 16) or (gg shl 8) or bb
            }
        }
    }

    private fun clamp255(v: Int): Int = if (v < 0) 0 else if (v > 255) 255 else v

    /** 흑백 스캔 — Otsu 문턱값을 기준으로 어두운 글자를 검게, 종이를 하얗게. */
    private fun blackAndWhiteScan(bitmap: Bitmap): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val gray = IntArray(w * h)
        for (i in pixels.indices) {
            val p = pixels[i]
            gray[i] = (((p shr 16) and 0xFF) * 77 + ((p shr 8) and 0xFF) * 150 + (p and 0xFF) * 29) shr 8
        }
        val threshold = ScanFilterMath.otsuThreshold(gray)
        // 글자 주변만 검게 살리고 종이는 흰색으로 (약간 회색 여유)
        for (i in pixels.indices) {
            val g = gray[i]
            val v = when {
                g < threshold - 18 -> 0
                g > threshold + 26 -> 255
                else -> ((g - (threshold - 18)) * 255 / 44).coerceIn(0, 255)
            }
            pixels[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }
}
