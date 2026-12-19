package com.salimgear.momdocviewer

import kotlin.math.roundToInt

/**
 * Pixel helpers for registered stamps / signatures (v1.7.2, v2.0.0).
 *
 * A stamp is often a photo or scan of a seal/signature on white paper. Blending the paper
 * background to transparent lets the stamp sit on a PDF without a white square covering the
 * text underneath. Pure integer math so it runs in host JVM unit tests as well.
 */
object StampImage {

    /** v2.0.0 photo options chosen in the stamp preview dialog. */
    const val PREP_WHITE = 0        // 흰 배경 지우기
    const val PREP_WHITE_CONTRAST = 1 // 흰 배경 지우기 + 진하게 (대비 보정)
    const val PREP_ORIGINAL = 2     // 원본 그대로

    /**
     * v2.0.0 — one call for the preview dialog / save path.
     *
     * @param removeBackground true → near-white paper becomes transparent ([removeNearWhite])
     * @param boostContrast true → ink is pushed darker and faded ink stronger ([enhanceInk])
     */
    fun prepare(
        pixels: IntArray,
        removeBackground: Boolean = true,
        boostContrast: Boolean = false,
        low: Int = 215,
        high: Int = 242
    ): IntArray {
        val base = if (removeBackground) removeNearWhite(pixels, low, high) else pixels.copyOf()
        return if (boostContrast) enhanceInk(base) else base
    }

    /**
     * v2.0.0 — 대비 보정: keeps the alpha (transparency) and stretches colour distance from
     * white, so light stamp ink becomes darker while paper highlights stay white.
     * gain 1.35 turns #C8C8C8 (200) into ~#B2B2B2 (178) and leaves pure white untouched.
     */
    fun enhanceInk(pixels: IntArray, gain: Float = 1.35f): IntArray {
        val g = gain.coerceIn(1f, 4f)
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val p = pixels[i]
            val a = (p ushr 24) and 0xFF
            if (a == 0) {
                out[i] = 0
                continue
            }
            val r = channel((p ushr 16) and 0xFF, g)
            val gr = channel((p ushr 8) and 0xFF, g)
            val b = channel(p and 0xFF, g)
            out[i] = (a shl 24) or (r shl 16) or (gr shl 8) or b
        }
        return out
    }

    private fun channel(v: Int, gain: Float): Int =
        (255f - (255f - v) * gain).roundToInt().coerceIn(0, 255)

    /**
     * Returns a copy of ARGB [pixels] where near-white paper becomes transparent.
     *
     * - brightness = smallest colour channel (a white sheet is bright in all three)
     * - brightness >= [high]: fully transparent
     * - brightness <= [low]: kept as it is
     * - in between: alpha fades out smoothly so anti-aliased edges stay soft
     */
    fun removeNearWhite(pixels: IntArray, low: Int = 215, high: Int = 242): IntArray {
        val safeHigh = high.coerceIn(1, 255)
        val safeLow = low.coerceIn(0, safeHigh - 1)
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val p = pixels[i]
            val a = (p ushr 24) and 0xFF
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val brightness = minOf(r, g, b)
            val newA = when {
                a == 0 -> 0
                brightness >= safeHigh -> 0
                brightness <= safeLow -> a
                else -> {
                    val keep = (safeHigh - brightness).toFloat() / (safeHigh - safeLow).toFloat()
                    (a * keep + 0.5f).toInt().coerceIn(0, 255)
                }
            }
            out[i] = if (newA == 0) 0 else (newA shl 24) or (r shl 16) or (g shl 8) or b
        }
        return out
    }
}
