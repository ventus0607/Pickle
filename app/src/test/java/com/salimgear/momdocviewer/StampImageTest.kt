package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.7.2 stamp registration: near-white paper becomes transparent. */
class StampImageTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int) =
        (a shl 24) or (r shl 16) or (g shl 8) or b

    @Test
    fun pureWhiteBecomesTransparentAndDarkInkStaysOpaque() {
        val white = argb(255, 255, 255, 255)
        val black = argb(255, 20, 20, 20)
        val red = argb(255, 200, 30, 30)
        val out = StampImage.removeNearWhite(intArrayOf(white, black, red))

        assertEquals(0, out[0])
        assertEquals(black, out[1])
        assertEquals(red, out[2])
    }

    @Test
    fun softEdgesFadeSmoothlyBetweenLowAndHigh() {
        val lowThreshold = argb(255, 215, 215, 215)
        val nearWhite = argb(255, 240, 240, 240)
        val mid = argb(255, 228, 228, 228)
        val out = StampImage.removeNearWhite(intArrayOf(lowThreshold, nearWhite, mid), low = 215, high = 242)

        // at/below low: fully kept
        assertEquals(255, (out[0] ushr 24) and 0xFF)
        // near high: almost gone (242-240=2 of 27)
        val nearAlpha = (out[1] ushr 24) and 0xFF
        assertTrue("near-alpha=$nearAlpha", nearAlpha in 1..30)
        // halfway: partial alpha
        val midAlpha = (out[2] ushr 24) and 0xFF
        assertTrue("mid-alpha=$midAlpha", midAlpha in 90..160)
        // colour channels of kept pixels are unchanged
        assertEquals(228, (out[2] ushr 16) and 0xFF)
    }

    @Test
    fun alreadyTransparentPixelsStayTransparent() {
        val out = StampImage.removeNearWhite(intArrayOf(0x00101010, 0))
        assertEquals(0, out[0])
        assertEquals(0, out[1])
    }

    @Test
    fun returnsNewArrayWithoutTouchingInput() {
        val input = intArrayOf(argb(255, 255, 255, 255))
        val out = StampImage.removeNearWhite(input)
        assertTrue(input[0] != out[0])
        assertEquals(argb(255, 255, 255, 255), input[0])
    }
}
