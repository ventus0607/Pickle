package com.salimgear.momdocviewer

/**
 * v1.7.3 — zoom rules for the full-screen photo check ("돋보기") view.
 *
 * Kept free of Android types so the fit / clamp / double-tap rules can be unit tested on the host
 * JVM; [ZoomPhotoView] only draws what these functions decide.
 */
object PhotoZoomMath {

    /** How far past the fitted size a pinch may go (6× the fitted photo). */
    const val MAX_ZOOM = 6f

    /** Jump applied by a double tap. */
    const val DOUBLE_TAP_ZOOM = 2.5f

    /**
     * Scale that shows a [contentW]×[contentH] photo whole inside a [viewW]×[viewH] window.
     * Returns 1f for sizes that cannot be measured yet (zero/negative), so callers never divide
     * by zero before the first layout pass.
     */
    fun fitScale(contentW: Int, contentH: Int, viewW: Int, viewH: Int): Float {
        if (contentW <= 0 || contentH <= 0 || viewW <= 0 || viewH <= 0) return 1f
        return minOf(viewW.toFloat() / contentW, viewH.toFloat() / contentH)
    }

    /** Keeps a pinch result between the fitted size and [MAX_ZOOM]× that size. */
    fun clampScale(scale: Float, fit: Float): Float {
        val lo = if (fit > 0f) fit else 0.01f
        val hi = lo * MAX_ZOOM
        return if (scale.isNaN()) lo else scale.coerceIn(lo, hi)
    }

    /**
     * Where the photo's left (or top) edge lands inside the window.
     * A photo smaller than the window is centred; a bigger one is pinned to the edges so no
     * empty space can be dragged into view.
     */
    fun clampOffset(offset: Float, content: Float, window: Float): Float {
        if (content <= window) return (window - content) / 2f
        val min = window - content
        return if (offset.isNaN()) min else offset.coerceIn(min, 0f)
    }

    /** Next scale after a double tap: back to the fitted size when zoomed in, else in closer. */
    fun doubleTapScale(current: Float, fit: Float): Float {
        val lo = if (fit > 0f) fit else 0.01f
        return if (current > lo * 1.05f) lo else clampScale(lo * DOUBLE_TAP_ZOOM, lo)
    }
}
