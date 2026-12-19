package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v2.0.0 — 도장·서명 사진의 흰 배경 제거 / 대비 보정 옵션. */
class StampImageV2Test {

    private fun argb(a: Int, r: Int, g: Int, b: Int) =
        (a shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun whiteBackgroundIsRemovedByDefault() {
        val pixels = intArrayOf(
            argb(255, 255, 255, 255), // paper
            argb(255, 30, 30, 30),    // black ink
            argb(255, 190, 40, 40)    // red seal
        )
        val out = StampImage.prepare(pixels, removeBackground = true, boostContrast = false)
        assertEquals(0, out[0])
        assertEquals(pixels[1], out[1])
        assertEquals(pixels[2], out[2])
    }

    @Test
    fun contrastOptionDarkensInkButKeepsTransparency() {
        val mid = argb(255, 200, 200, 200)
        val white = argb(255, 255, 255, 255)
        val out = StampImage.prepare(intArrayOf(mid, white), removeBackground = true, boostContrast = true)
        // paper stays fully transparent
        assertEquals(0, out[1])
        // ink is still opaque but darker (200 → ~179)
        assertEquals(255, (out[0] ushr 24) and 0xFF)
        val r = (out[0] ushr 16) and 0xFF
        assertTrue("darkened r=$r", r in 175..185)
    }

    @Test
    fun originalOptionKeepsOpaqueBackground() {
        val white = argb(255, 255, 255, 255)
        val black = argb(255, 20, 20, 20)
        val out = StampImage.prepare(intArrayOf(white, black), removeBackground = false, boostContrast = false)
        assertEquals(white, out[0])
        assertEquals(black, out[1])
    }

    @Test
    fun enhanceInkLeavesWhiteBlackAndTransparentAlone() {
        val white = argb(255, 255, 255, 255)
        val black = argb(255, 0, 0, 0)
        val clear = 0
        val out = StampImage.enhanceInk(intArrayOf(white, black, clear))
        assertEquals(white, out[0])
        assertEquals(black, out[1])
        assertEquals(0, out[2])
    }

    @Test
    fun gainIsClampedAndReturnsNewArray() {
        val input = intArrayOf(argb(255, 220, 220, 220))
        val out = StampImage.enhanceInk(input, gain = 50f)
        // clamped gain 4 → 255 - 35*4 = 115
        assertEquals(115, (out[0] ushr 16) and 0xFF)
        assertEquals(argb(255, 220, 220, 220), input[0])
    }
}
