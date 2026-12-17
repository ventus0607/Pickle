package com.salimgear.momdocviewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot
import kotlin.math.max

/**
 * One page of the PDF viewer (v1.7).
 *
 * Draws the high-resolution PdfRenderer bitmap and layers the new interactive features on
 * top of the same normalized page coordinates:
 *  - 찾기 결과 표시 (all hits soft yellow, current hit warm orange)
 *  - 펜 자유곡선 (pen mode: finger draws check marks / underlines / circles)
 *  - 길게 눌러 글자 선택 + 양쪽 핸들로 구역 조절 + 복사 (native text layer from PDFBox glyphs)
 *
 * Touch contract with [ZoomablePdfLayout]: normal one-finger drags are left to the parent
 * (panning). Only while dragging a selection handle (or right after a long-press) does the
 * page ask the parent not to intercept. In pen mode the parent ignores one-finger drags.
 */
class PdfPageView(context: Context) : View(context) {

    interface Listener {
        fun onPenStrokeFinished(view: PdfPageView, stroke: PenStroke)
        fun onSelectionChanged(view: PdfPageView?, text: String?)
    }

    var pageIndex: Int = 0
    var pageText: PdfPageText? = null
        set(value) {
            field = value
            clearSelectionInternal(notify = false)
            invalidate()
        }
    var listener: Listener? = null

    var penMode: Boolean = false
        set(value) {
            field = value
            if (!value) {
                activeStroke = null
                dragHandle = HANDLE_NONE
            }
            invalidate()
        }
    var penColor: String = PenStrokeStore.DEFAULT_COLOR
    var penWidthNorm: Float = 0.0045f

    private var bitmap: Bitmap? = null
    private val strokes = ArrayList<PenStroke>()
    private var activeStroke: PenStroke? = null

    private var searchRects: List<PdfRect> = emptyList()
    private var currentSearchRects: List<PdfRect> = emptyList()

    var selectionStart: Int = -1
        private set
    var selectionEnd: Int = -1
        private set

    private val density = resources.displayMetrics.density
    private val handleRadius = 8.5f * density
    private val handleStem = 14f * density
    private val handleHitSlop = 28f * density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val hitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(140, 255, 235, 59)
    }
    private val currentHitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(166, 255, 167, 38)
    }
    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(76, 21, 101, 192)
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#0B57D0")
    }
    private val handleRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        strokeWidth = 2f * density
    }
    private val handleStemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#0B57D0")
        strokeWidth = 2.5f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val path = Path()
    private val tmpRect = RectF()

    private var dragHandle = HANDLE_NONE
    private var holdingSelection = false
    private var gestureConsumedDown = false

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onLongPress(e: MotionEvent) {
            if (penMode) return
            if (selectWordAt(e.x, e.y)) {
                holdingSelection = true
                parent?.requestDisallowInterceptTouchEvent(true)
            }
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (penMode) return false
            if (selectionStart >= 0) {
                clearSelection()
                return true
            }
            return false
        }
    })

    fun setBitmap(bmp: Bitmap) {
        bitmap = bmp
        requestLayout()
        invalidate()
    }

    fun setStrokes(list: List<PenStroke>) {
        strokes.clear()
        strokes.addAll(list)
        invalidate()
    }

    fun setSearchRects(all: List<PdfRect>, current: List<PdfRect>) {
        searchRects = all
        currentSearchRects = current
        invalidate()
    }

    fun hasSelection(): Boolean = selectionStart >= 0 && selectionEnd > selectionStart

    fun selectedText(): String? {
        val page = pageText ?: return null
        if (!hasSelection()) return null
        val s = selectionStart.coerceIn(0, page.text.length)
        val e = selectionEnd.coerceIn(s, page.text.length)
        if (e <= s) return null
        return page.text.substring(s, e)
    }

    fun clearSelection() {
        clearSelectionInternal(notify = true)
    }

    private fun clearSelectionInternal(notify: Boolean) {
        if (selectionStart < 0 && selectionEnd < 0) return
        selectionStart = -1
        selectionEnd = -1
        dragHandle = HANDLE_NONE
        holdingSelection = false
        invalidate()
        if (notify) listener?.onSelectionChanged(null, null)
    }

    // ---------------------------------------------------------------------------------------
    // Measurement / drawing
    // ---------------------------------------------------------------------------------------

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        val bmp = bitmap
        val h = if (bmp != null && bmp.width > 0) {
            (w.toLong() * bmp.height / bmp.width).toInt().coerceAtLeast(1)
        } else {
            w
        }
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val bmp = bitmap
        if (bmp != null) {
            tmpRect.set(0f, 0f, w.toFloat(), h.toFloat())
            canvas.drawBitmap(bmp, null, tmpRect, bitmapPaint)
        }

        // 찾기 결과: 모든 일치(노랑) 위에 현재 일치(주황)
        for (r in searchRects) {
            tmpRect.set(r.left * w, r.top * h, r.right * w, r.bottom * h)
            canvas.drawRect(tmpRect, hitPaint)
        }
        for (r in currentSearchRects) {
            tmpRect.set(r.left * w, r.top * h, r.right * w, r.bottom * h)
            canvas.drawRect(tmpRect, currentHitPaint)
        }

        // 펜 자유곡선
        for (s in strokes) drawStroke(canvas, s, w, h)
        activeStroke?.let { drawStroke(canvas, it, w, h) }

        // 글자 선택 영역 + 양쪽 핸들
        val page = pageText
        if (page != null && hasSelection()) {
            val rects = PdfTextSearch.rectsForRange(page, selectionStart, selectionEnd)
            for (r in rects) {
                tmpRect.set(r.left * w, r.top * h, r.right * w, r.bottom * h)
                canvas.drawRect(tmpRect, selectionPaint)
            }
            val handles = handlePositions(rects, w, h)
            if (handles != null) {
                val (sx, sy, ex, ey) = handles
                val startRect = rects.first()
                val endRect = rects.last()
                canvas.drawLine(sx, startRect.bottom * h, sx, sy, handleStemPaint)
                canvas.drawLine(ex, endRect.bottom * h, ex, ey, handleStemPaint)
                canvas.drawCircle(sx, sy, handleRadius, handlePaint)
                canvas.drawCircle(sx, sy, handleRadius, handleRingPaint)
                canvas.drawCircle(ex, ey, handleRadius, handlePaint)
                canvas.drawCircle(ex, ey, handleRadius, handleRingPaint)
            }
        }
    }

    private fun drawStroke(canvas: Canvas, s: PenStroke, w: Int, h: Int) {
        if (s.points.isEmpty()) return
        val color = parseColor(s.color)
        val widthPx = max(1.3f * density, s.width * w)
        if (s.points.size == 1) {
            val p = s.points[0]
            dotPaint.color = color
            canvas.drawCircle(p.x * w, p.y * h, widthPx / 2f, dotPaint)
            return
        }
        strokePaint.color = color
        strokePaint.strokeWidth = widthPx
        path.reset()
        var first = true
        for (p in s.points) {
            val x = p.x * w
            val y = p.y * h
            if (first) {
                path.moveTo(x, y)
                first = false
            } else {
                path.lineTo(x, y)
            }
        }
        canvas.drawPath(path, strokePaint)
    }

    private fun handlePositions(rects: List<PdfRect>, w: Int, h: Int): FloatArray? {
        if (rects.isEmpty()) return null
        val first = rects.first()
        val last = rects.last()
        val maxY = (h - handleRadius).coerceAtLeast(handleRadius)
        val startY = (first.bottom * h + handleStem + handleRadius).coerceAtMost(maxY)
        val endY = (last.bottom * h + handleStem + handleRadius).coerceAtMost(maxY)
        return floatArrayOf(
            first.left * w,
            startY,
            last.right * w,
            endY
        )
    }

    // ---------------------------------------------------------------------------------------
    // Touch
    // ---------------------------------------------------------------------------------------

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (penMode) {
            handlePenTouch(event)
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestureConsumedDown = false
                if (hasSelection()) {
                    val which = hitHandle(event.x, event.y)
                    if (which != HANDLE_NONE) {
                        dragHandle = which
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                }
                gestureDetector.onTouchEvent(event)
                gestureConsumedDown = true
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragHandle != HANDLE_NONE) {
                    updateHandleDrag(event.x, event.y)
                    return true
                }
                if (gestureConsumedDown) gestureDetector.onTouchEvent(event)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragHandle != HANDLE_NONE) {
                    dragHandle = HANDLE_NONE
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                if (holdingSelection) {
                    holdingSelection = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                if (gestureConsumedDown) gestureDetector.onTouchEvent(event)
                return true
            }
        }
        return true
    }

    private fun hitHandle(px: Float, py: Float): Int {
        val page = pageText ?: return HANDLE_NONE
        val rects = PdfTextSearch.rectsForRange(page, selectionStart, selectionEnd)
        val pos = handlePositions(rects, width, height) ?: return HANDLE_NONE
        if (hypot((px - pos[0]).toDouble(), (py - pos[1]).toDouble()) <= handleHitSlop) return HANDLE_START
        if (hypot((px - pos[2]).toDouble(), (py - pos[3]).toDouble()) <= handleHitSlop) return HANDLE_END
        return HANDLE_NONE
    }

    private fun selectWordAt(px: Float, py: Float): Boolean {
        val page = pageText ?: return false
        if (page.glyphs.isEmpty()) return false
        val nx = (px / width.coerceAtLeast(1)).coerceIn(0f, 1f)
        val ny = (py / height.coerceAtLeast(1)).coerceIn(0f, 1f)
        val glyph = nearestGlyph(page, nx, ny, 0.07f) ?: return false
        val range = PdfSelection.wordRange(page.text, glyph.textIndex) ?: return false
        selectionStart = range.first
        selectionEnd = range.last + 1
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
        listener?.onSelectionChanged(this, selectedText())
        return true
    }

    private fun updateHandleDrag(px: Float, py: Float) {
        val page = pageText ?: return
        if (!hasSelection()) return
        val nx = (px / width.coerceAtLeast(1)).coerceIn(0f, 1f)
        val ny = (py / height.coerceAtLeast(1)).coerceIn(0f, 1f)
        val glyph = nearestGlyph(page, nx, ny, 0.3f) ?: return
        when (dragHandle) {
            HANDLE_START -> {
                selectionStart = glyph.textIndex.coerceIn(0, selectionEnd - 1)
            }
            HANDLE_END -> {
                selectionEnd = (glyph.textIndex + glyph.text.length).coerceIn(selectionStart + 1, page.text.length)
            }
        }
        invalidate()
        listener?.onSelectionChanged(this, selectedText())
    }

    private fun nearestGlyph(page: PdfPageText, nx: Float, ny: Float, maxDist: Float): PdfGlyph? {
        var best: PdfGlyph? = null
        var bestDist = Float.MAX_VALUE
        for (g in page.glyphs) {
            val r = g.rect
            val dx = when {
                nx < r.left -> r.left - nx
                nx > r.right -> nx - r.right
                else -> 0f
            }
            val dy = when {
                ny < r.top -> r.top - ny
                ny > r.bottom -> ny - r.bottom
                else -> 0f
            }
            val d = dx * dx + dy * dy
            if (d < bestDist) {
                bestDist = d
                best = g
            }
        }
        if (best == null || bestDist > maxDist * maxDist) return null
        return best
    }

    // --- pen ---------------------------------------------------------------------------------

    private fun handlePenTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startStroke(event.x, event.y)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // Second finger: pinch zoom is starting in the parent; drop the unfinished stroke.
                activeStroke = null
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount == 1 && activeStroke != null) {
                    appendStrokePoint(event.x, event.y)
                }
            }
            MotionEvent.ACTION_UP -> finishStroke()
            MotionEvent.ACTION_CANCEL -> {
                activeStroke = null
                invalidate()
            }
        }
    }

    private fun startStroke(px: Float, py: Float) {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val nx = (px / w).coerceIn(0f, 1f)
        val ny = (py / h).coerceIn(0f, 1f)
        activeStroke = PenStroke(pageIndex, penColor, penWidthNorm, mutableListOf(PenPoint(nx, ny)))
        invalidate()
    }

    private fun appendStrokePoint(px: Float, py: Float) {
        val s = activeStroke ?: return
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val nx = (px / w).coerceIn(0f, 1f)
        val ny = (py / h).coerceIn(0f, 1f)
        val last = s.points.lastOrNull() ?: return
        val minDist = (1.4f * density) / w
        if (hypot((nx - last.x).toDouble(), (ny - last.y).toDouble()) < minDist) return
        if (s.points.size >= PenStroke.MAX_POINTS_PER_STROKE) return
        val list = s.points as MutableList<PenPoint>
        list.add(PenPoint(nx, ny))
        invalidate()
    }

    private fun finishStroke() {
        val s = activeStroke
        activeStroke = null
        if (s == null || s.points.isEmpty()) {
            invalidate()
            return
        }
        val copy = PenStroke(s.page, s.color, s.width, ArrayList(s.points))
        strokes.add(copy)
        listener?.onPenStrokeFinished(this, copy)
        invalidate()
    }

    private fun parseColor(hex: String): Int {
        return try {
            Color.parseColor(hex)
        } catch (_: Exception) {
            Color.parseColor(PenStrokeStore.DEFAULT_COLOR)
        }
    }

    companion object {
        private const val HANDLE_NONE = 0
        private const val HANDLE_START = 1
        private const val HANDLE_END = 2
    }
}
