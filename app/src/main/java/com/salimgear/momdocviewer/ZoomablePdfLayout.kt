package com.salimgear.momdocviewer

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.hypot

/**
 * Scroll/zoom container for the PDF page column.
 *
 * - Two-finger pinch: zoom from 1x ("fit screen width") up to 5x around the pinch focus.
 * - One-finger drag: move the page column in both directions while zoomed.
 * - The "더 크게 / 작게" buttons call [zoomStep].
 *
 * The single child (the page LinearLayout with page images and link buttons) is laid out at
 * the view's width and its natural height, then transformed with scale/translation. Android
 * transforms touch coordinates for transformed children, so the big link buttons stay
 * tappable at every zoom level, and a plain tap never gets stolen from them.
 */
class ZoomablePdfLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    var minScale = 1f
    var maxScale = 5f
    var scale = 1f
        private set

    /**
     * v1.7 펜 모드: one-finger drags belong to the page's pen canvas, not to panning. Pinch zoom
     * (two fingers) still works and interrupts a stroke. Text selection handles are unaffected.
     */
    var penMode = false
        set(value) {
            field = value
            if (value) {
                mode = MODE_NONE
                prevDist = 0f
            }
        }

    private var tx = 0f
    private var ty = 0f

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var mode = MODE_NONE
    private var lastX = 0f
    private var lastY = 0f
    private var prevDist = 0f
    private var prevFocusX = 0f
    private var prevFocusY = 0f

    init {
        clipChildren = true
    }

    /** Back to 1x, top aligned (called when a new PDF is opened). */
    fun resetZoom() {
        scale = 1f
        tx = 0f
        ty = 0f
        mode = MODE_NONE
        prevDist = 0f
        applyTransform()
    }

    /** Pans the content so the content-space point (current x, [contentY]) sits at the top of the view. */
    fun scrollToContentY(contentY: Float) {
        ty = -contentY * scale
        applyTransform()
    }

    /** Sets an absolute scale while keeping the content point under (focusX, focusY) fixed. */
    fun setScaleAround(newScale: Float, focusX: Float, focusY: Float) {
        val clamped = newScale.coerceIn(minScale, maxScale)
        if (clamped == scale) {
            applyTransform()
            return
        }
        val cx = (focusX - tx) / scale
        val cy = (focusY - ty) / scale
        scale = clamped
        tx = focusX - cx * scale
        ty = focusY - cy * scale
        applyTransform()
    }

    fun scaleBy(factor: Float, focusX: Float = width / 2f, focusY: Float = height / 2f) {
        if (factor.isNaN() || factor <= 0f) return
        setScaleAround(scale * factor, focusX, focusY)
    }

    /** Used by the big "더 크게 / 작게" buttons: direction > 0 zooms in. */
    fun zoomStep(direction: Int) {
        scaleBy(if (direction > 0) 1.3f else 1f / 1.3f)
    }

    private fun contentView(): View? = if (childCount > 0) getChildAt(0) else null

    private fun panBy(dx: Float, dy: Float) {
        tx += dx
        ty += dy
        applyTransform()
    }

    private fun applyTransform() {
        val child = contentView() ?: return
        val viewW = width.toFloat()
        val viewH = height.toFloat()
        if (child.measuredWidth <= 0 || child.measuredHeight <= 0 || viewW <= 0f || viewH <= 0f) return

        val contentW = child.measuredWidth * scale
        val contentH = child.measuredHeight * scale

        val minTx: Float
        val maxTx: Float
        if (contentW <= viewW) {
            minTx = (viewW - contentW) / 2f
            maxTx = minTx
        } else {
            minTx = viewW - contentW
            maxTx = 0f
        }
        val minTy: Float
        val maxTy: Float
        if (contentH <= viewH) {
            minTy = 0f
            maxTy = 0f
        } else {
            minTy = viewH - contentH
            maxTy = 0f
        }
        tx = tx.coerceIn(minTx, maxTx)
        ty = ty.coerceIn(minTy, maxTy)

        child.pivotX = 0f
        child.pivotY = 0f
        child.scaleX = scale
        child.scaleY = scale
        child.translationX = tx
        child.translationY = ty
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val child = contentView()
        if (child != null) {
            // Full view width, unbounded height: the page column scrolls/zooms as one canvas.
            val childWidthSpec = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
            val childHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            child.measure(childWidthSpec, childHeightSpec)
        }
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val child = contentView() ?: return
        child.layout(0, 0, child.measuredWidth, child.measuredHeight)
        applyTransform()
    }

    private fun canContentMove(): Boolean {
        val child = contentView() ?: return false
        val contentW = child.measuredWidth * scale
        val contentH = child.measuredHeight * scale
        return contentW > width + 1f || contentH > height + 1f
    }

    // --- touch handling --------------------------------------------------------------------

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = ev.x
                lastY = ev.y
                mode = MODE_NONE
                prevDist = 0f
                return false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (ev.pointerCount >= 2) {
                    startScale(ev)
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (ev.pointerCount >= 2) {
                    if (mode != MODE_SCALE) startScale(ev)
                    return true
                }
                if (mode == MODE_NONE && !penMode) {
                    val dx = ev.x - lastX
                    val dy = ev.y - lastY
                    if (hypot(dx.toDouble(), dy.toDouble()) > touchSlop && canContentMove()) {
                        mode = MODE_DRAG
                        lastX = ev.x
                        lastY = ev.y
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                mode = MODE_NONE
                prevDist = 0f
            }
        }
        return mode != MODE_NONE
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = ev.x
                lastY = ev.y
                mode = MODE_NONE
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (ev.pointerCount >= 2) startScale(ev)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (ev.pointerCount >= 2) {
                    if (mode != MODE_SCALE) startScale(ev)
                    handleScale(ev)
                } else if (mode == MODE_SCALE) {
                    // One finger lifted: continue as a drag from the current position.
                    mode = MODE_DRAG
                    lastX = ev.x
                    lastY = ev.y
                } else {
                    if (penMode) return true
                    if (mode == MODE_NONE) {
                        mode = MODE_DRAG
                        lastX = ev.x
                        lastY = ev.y
                        return true
                    }
                    val dx = ev.x - lastX
                    val dy = ev.y - lastY
                    lastX = ev.x
                    lastY = ev.y
                    panBy(dx, dy)
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // Switch back to one-finger drag anchored on the pointer that stays down.
                val remainIndex = if (ev.actionIndex == 0) 1 else 0
                if (ev.pointerCount > 1 && remainIndex < ev.pointerCount) {
                    lastX = ev.getX(remainIndex)
                    lastY = ev.getY(remainIndex)
                }
                mode = MODE_DRAG
                prevDist = 0f
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                mode = MODE_NONE
                prevDist = 0f
                return true
            }
        }
        return true
    }

    private fun startScale(ev: MotionEvent) {
        mode = MODE_SCALE
        prevDist = pointerDistance(ev)
        if (ev.pointerCount >= 2) {
            prevFocusX = (ev.getX(0) + ev.getX(1)) / 2f
            prevFocusY = (ev.getY(0) + ev.getY(1)) / 2f
        }
    }

    private fun pointerDistance(ev: MotionEvent): Float {
        if (ev.pointerCount < 2) return 0f
        val dx = ev.getX(0) - ev.getX(1)
        val dy = ev.getY(0) - ev.getY(1)
        return hypot(dx.toDouble(), dy.toDouble()).toFloat()
    }

    private fun handleScale(ev: MotionEvent) {
        if (ev.pointerCount < 2) return
        val dist = pointerDistance(ev)
        val fx = (ev.getX(0) + ev.getX(1)) / 2f
        val fy = (ev.getY(0) + ev.getY(1)) / 2f
        if (prevDist > 0f && dist > 0f) {
            val factor = dist / prevDist
            if (factor.isFinite() && factor != 1f) {
                // Keep the content point that was under the previous focus under the new focus.
                val cx = (prevFocusX - tx) / scale
                val cy = (prevFocusY - ty) / scale
                val newScale = (scale * factor).coerceIn(minScale, maxScale)
                scale = newScale
                tx = fx - cx * newScale
                ty = fy - cy * newScale
                applyTransform()
            }
        }
        prevDist = dist
        prevFocusX = fx
        prevFocusY = fy
    }

    companion object {
        private const val MODE_NONE = 0
        private const val MODE_DRAG = 1
        private const val MODE_SCALE = 2
    }
}
