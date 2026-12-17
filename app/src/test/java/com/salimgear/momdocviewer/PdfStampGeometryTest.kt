package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Test

/** v1.7.2 stamp placement geometry burned into PDF pages via PDFBox. */
class PdfStampGeometryTest {

    @Test
    fun displayBoxUsesPageAspectForHeight() {
        // 400 x 800 page, stamp 50% of width, image aspect (h/w) 0.5
        val box = PdfStampGeometry.displayBox(
            cx = 0.5f, cy = 0.5f, widthNorm = 0.5f, imageAspect = 0.5f,
            displayWidth = 400f, displayHeight = 800f
        )
        assertEquals(0.25f, box.left, 0.0001f)
        assertEquals(0.75f, box.right, 0.0001f)
        // height = 0.5*400*0.5 = 100pt -> 100/800 = 0.125 of page height
        assertEquals(0.4375f, box.top, 0.0001f)
        assertEquals(0.5625f, box.bottom, 0.0001f)
    }

    @Test
    fun unrotatedPageMatrixPlacesImageInPdfPoints() {
        val m = PdfStampGeometry.imageMatrix(
            cx = 0.5f, cy = 0.5f, widthNorm = 0.5f, imageAspect = 0.5f,
            rotation = 0, pageW = 400f, pageH = 800f, x0 = 0f, y0 = 0f
        )
        // [a, b, c, d, e, f]; M(0,0) = display bottom-left -> PDF (100, 350)
        assertEquals(200f, m[0], 0.001f)
        assertEquals(0f, m[1], 0.001f)
        assertEquals(0f, m[2], 0.001f)
        assertEquals(100f, m[3], 0.001f)
        assertEquals(100f, m[4], 0.001f)
        assertEquals(350f, m[5], 0.001f)
    }

    @Test
    fun rotatedNinetyPageMapsCornersViaDisplayCoordinates() {
        // Same physical page (400 x 800) with /Rotate 90 -> displayed 800 x 400
        val m = PdfStampGeometry.imageMatrix(
            cx = 0.5f, cy = 0.5f, widthNorm = 0.5f, imageAspect = 1f,
            rotation = 90, pageW = 400f, pageH = 800f, x0 = 0f, y0 = 0f
        )
        fun map(p: Float, q: Float): Pair<Float, Float> =
            (m[0] * p + m[2] * q + m[4]) to (m[1] * p + m[3] * q + m[5])

        // display width 800 -> stamp 400pt wide, centred at display (400, 200)
        val bl = map(0f, 0f)
        val br = map(1f, 0f)
        val tl = map(0f, 1f)
        assertEquals(400f, bl.first, 0.001f)
        assertEquals(200f, bl.second, 0.001f)
        assertEquals(400f, br.first, 0.001f)
        assertEquals(600f, br.second, 0.001f)
        assertEquals(0f, tl.first, 0.001f)
        assertEquals(200f, tl.second, 0.001f)
    }

    @Test
    fun rotationIsNormalizedAndOffsetBoxIsHonoured() {
        assertEquals(270, PdfStampGeometry.normalizeRotation(-90))
        assertEquals(90, PdfStampGeometry.normalizeRotation(450))
        val shifted = PdfStampGeometry.imageMatrix(
            cx = 0.5f, cy = 0.5f, widthNorm = 0.5f, imageAspect = 0.5f,
            rotation = 0, pageW = 400f, pageH = 800f, x0 = 10f, y0 = 20f
        )
        assertEquals(110f, shifted[4], 0.001f)
        assertEquals(370f, shifted[5], 0.001f)
    }
}
