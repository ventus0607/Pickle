package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Test

/** v1.7.3 full-screen 돋보기 view: fit / pinch clamp / edge clamp / double tap rules. */
class PhotoZoomMathTest {

    @Test
    fun fittedPhotoFillsTheWindowWithoutCropping() {
        // Portrait photo in a window of the same shape: 1:1.
        assertEquals(1f, PhotoZoomMath.fitScale(1000, 2000, 1000, 2000), 0.0001f)
        // Wide photo in a square window: width is the limit.
        assertEquals(0.5f, PhotoZoomMath.fitScale(2000, 1000, 1000, 1000), 0.0001f)
        // Landscape photo in a portrait window: width is still the limit.
        assertEquals(0.25f, PhotoZoomMath.fitScale(4000, 1000, 1000, 2000), 0.0001f)
    }

    @Test
    fun unmeasuredSizesFallBackToOne() {
        assertEquals(1f, PhotoZoomMath.fitScale(0, 100, 500, 500), 0.0001f)
        assertEquals(1f, PhotoZoomMath.fitScale(100, 100, 0, 0), 0.0001f)
        // A photo already smaller than the window is never shrunk further.
        assertEquals(0.25f, PhotoZoomMath.clampScale(0.01f, 0.25f), 0.0001f)
    }

    @Test
    fun pinchStopsAtFittedSizeAndAtSixTimes() {
        assertEquals(0.5f, PhotoZoomMath.clampScale(0.1f, 0.5f), 0.0001f)
        assertEquals(1f, PhotoZoomMath.clampScale(1f, 0.5f), 0.0001f)
        assertEquals(3f, PhotoZoomMath.clampScale(3f, 0.5f), 0.0001f)
        // 0.5 × MAX_ZOOM(6) = 3
        assertEquals(3f, PhotoZoomMath.clampScale(99f, 0.5f), 0.0001f)
        assertEquals(0.5f, PhotoZoomMath.clampScale(Float.NaN, 0.5f), 0.0001f)
    }

    @Test
    fun smallPhotoIsCentredAndBigPhotoIsPinnedToEdges() {
        // Photo narrower than the window: always centred, drag is ignored.
        assertEquals(100f, PhotoZoomMath.clampOffset(-999f, 300f, 500f), 0.0001f)
        assertEquals(100f, PhotoZoomMath.clampOffset(999f, 300f, 500f), 0.0001f)
        // Photo wider than the window: never drags past its left/right edge.
        assertEquals(0f, PhotoZoomMath.clampOffset(800f, 1200f, 500f), 0.0001f)
        assertEquals(-700f, PhotoZoomMath.clampOffset(-5000f, 1200f, 500f), 0.0001f)
        assertEquals(-100f, PhotoZoomMath.clampOffset(-100f, 1200f, 500f), 0.0001f)
    }

    @Test
    fun doubleTapZoomsInThenBackToFit() {
        val fit = 0.25f
        assertEquals(
            fit * PhotoZoomMath.DOUBLE_TAP_ZOOM,
            PhotoZoomMath.doubleTapScale(fit, fit),
            0.0001f
        )
        // Already zoomed in: the next double tap returns to the fitted view.
        assertEquals(fit, PhotoZoomMath.doubleTapScale(fit * 2.5f, fit), 0.0001f)
        assertEquals(fit, PhotoZoomMath.doubleTapScale(fit * PhotoZoomMath.MAX_ZOOM, fit), 0.0001f)
    }
}
