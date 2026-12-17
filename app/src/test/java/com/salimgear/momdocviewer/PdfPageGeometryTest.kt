package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 사진 → PDF page layout: A4 portrait/landscape and aspect-fit placement. */
class PdfPageGeometryTest {

    @Test
    fun portraitPhotosUseA4Portrait() {
        val plan = PdfPageGeometry.pagePlan(1000, 1400)
        assertEquals(595f, plan.pageWidth, 0.01f)
        assertEquals(842f, plan.pageHeight, 0.01f)
        assertTrue(plan.fit.left >= 0f)
        assertTrue(plan.fit.top >= 0f)
        assertTrue(plan.fit.left + plan.fit.width <= plan.pageWidth + 0.01f)
        assertTrue(plan.fit.top + plan.fit.height <= plan.pageHeight + 0.01f)
    }

    @Test
    fun widePhotosUseA4Landscape() {
        val plan = PdfPageGeometry.pagePlan(3000, 1000)
        assertEquals(842f, plan.pageWidth, 0.01f)
        assertEquals(595f, plan.pageHeight, 0.01f)
        // 3000x1000 inside 842x595 with 18pt margins: width-bound.
        assertEquals(806f, plan.fit.width, 0.5f)
        assertEquals(268.7f, plan.fit.height, 1f)
    }

    @Test
    fun keepsTheAspectRatio() {
        val plan = PdfPageGeometry.pagePlan(1200, 900)
        val ratio = plan.fit.width / plan.fit.height
        assertEquals(1200f / 900f, ratio, 0.001f)
    }

    @Test
    fun sampleSizeHalvesUntilUnderTheTarget() {
        assertEquals(1, PdfPageGeometry.sampleSize(800, 600, 1000))
        assertEquals(2, PdfPageGeometry.sampleSize(4000, 3000, 1000))
        assertEquals(4, PdfPageGeometry.sampleSize(8000, 6000, 1000))
    }
}
