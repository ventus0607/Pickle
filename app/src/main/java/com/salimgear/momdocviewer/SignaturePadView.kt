package com.salimgear.momdocviewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View

/**
 * A simple finger signature pad (v1.7.2). Draws dark ink on white paper while the user signs,
 * and renders a transparent-background PNG-ready bitmap for the stamp store.
 */
class SignaturePadView(context: Context) : View(context) {

    private val paths = ArrayList<Path>()
    private var current: Path? = null
    private val density = resources.displayMetrics.density
    private val inkWidth = 5.5f * density

    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#111111")
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = inkWidth
    }

    init {
        setBackgroundColor(Color.WHITE)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                current = Path().apply { moveTo(event.x, event.y) }
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val path = current ?: return true
                path.lineTo(event.x, event.y)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                current?.let { paths.add(it) }
                current = null
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (p in paths) canvas.drawPath(p, inkPaint)
        current?.let { canvas.drawPath(it, inkPaint) }
    }

    fun hasInk(): Boolean = paths.isNotEmpty() || current != null

    fun clear() {
        paths.clear()
        current = null
        invalidate()
    }

    /** Renders the signature on a transparent bitmap [outWidth] pixels wide. */
    fun renderSignature(outWidth: Int = 600): Bitmap? {
        if (!hasInk() || width <= 0 || height <= 0) return null
        val outHeight = (outWidth.toFloat() * height / width).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT)
        canvas.scale(outWidth.toFloat() / width, outHeight.toFloat() / height)
        val paint = Paint(inkPaint).apply { strokeWidth = inkWidth }
        for (p in paths) canvas.drawPath(p, paint)
        return bmp
    }
}
