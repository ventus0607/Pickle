package com.salimgear.momdocviewer

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs

/**
 * v1.7.3 — full-screen pinch-zoom photo view behind PhotoOrderActivity's 돋보기 button.
 *
 * The photo is first fitted inside the window, then two fingers pinch up to
 * [PhotoZoomMath.MAX_ZOOM]× and drag; one tap with two fingers does nothing, a double tap jumps
 * in and back out. The maths live in [PhotoZoomMath] so they are unit tested.
 */
class ZoomPhotoView(context: Context) : View(context) {

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()

    private var bitmap: Bitmap? = null
    private var fitScale = 1f
    private var scale = 1f
    private var offsetX = 0f
    private var offsetY = 0f

    @SuppressLint("ClickableViewAccessibility")
    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (bitmap == null) return false
                val next = PhotoZoomMath.clampScale(scale * detector.scaleFactor, fitScale)
                if (next == scale) return true
                val factor = next / scale
                // Keep the point between the fingers under the fingers while zooming.
                offsetX = detector.focusX - (detector.focusX - offsetX) * factor
                offsetY = detector.focusY - (detector.focusY - offsetY) * factor
                scale = next
                clampOffsets()
                invalidate()
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (scaleDetector.isInProgress) return false
                offsetX -= distanceX
                offsetY -= distanceY
                clampOffsets()
                invalidate()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (bitmap == null) return false
                val target = PhotoZoomMath.doubleTapScale(scale, fitScale)
                if (abs(target - scale) < 0.001f) return true
                val factor = target / scale
                offsetX = e.x - (e.x - offsetX) * factor
                offsetY = e.y - (e.y - offsetY) * factor
                scale = target
                clampOffsets()
                invalidate()
                return true
            }
        }
    )

    fun setPhoto(bmp: Bitmap) {
        bitmap = bmp
        resetView()
    }

    fun clearPhoto() {
        bitmap = null
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resetView()
    }

    private fun resetView() {
        val bmp = bitmap
        if (bmp == null || width <= 0 || height <= 0) {
            invalidate()
            return
        }
        fitScale = PhotoZoomMath.fitScale(bmp.width, bmp.height, width, height)
        scale = fitScale
        offsetX = PhotoZoomMath.clampOffset(0f, bmp.width * scale, width.toFloat())
        offsetY = PhotoZoomMath.clampOffset(0f, bmp.height * scale, height.toFloat())
        invalidate()
    }

    private fun clampOffsets() {
        val bmp = bitmap ?: return
        offsetX = PhotoZoomMath.clampOffset(offsetX, bmp.width * scale, width.toFloat())
        offsetY = PhotoZoomMath.clampOffset(offsetY, bmp.height * scale, height.toFloat())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        matrix.setScale(scale, scale)
        matrix.postTranslate(offsetX, offsetY)
        canvas.drawBitmap(bmp, matrix, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
