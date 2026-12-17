package com.salimgear.momdocviewer

/**
 * Pixel helpers for registered stamps / signatures (v1.7.2).
 *
 * A stamp is often a photo or scan of a seal/signature on white paper. Blending the paper
 * background to transparent lets the stamp sit on a PDF without a white square covering the
 * text underneath. Pure integer math so it runs in host JVM unit tests as well.
 */
object StampImage {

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
