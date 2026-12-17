package com.salimgear.momdocviewer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.WebView
import org.json.JSONTokener
import java.io.File
import kotlin.math.ceil

/**
 * 문서 보기 화면의 **PDF 변환** button.
 *
 * The page is captured exactly as it is laid out on the A4 sheet in the WebView and written into
 * a real PDF (A4 pages, 595×842 pt): the document is scrolled one page at a time, each slice is
 * drawn onto a PDF page, and the original scroll position is restored afterwards. That works for
 * every format the app can show (한글 · 워드 · 엑셀 · CSV · TXT) without the system print dialog,
 * so the user can save the file or send it straight to KakaoTalk.
 */
object HtmlToPdf {

    private const val A4_WIDTH_PT = 595
    private const val A4_HEIGHT_PT = 842
    private const val SETTLE_MS = 150L
    private const val MAX_PAGES = 200

    private const val JS_MEASURE =
        "(function(){try{return document.documentElement.scrollHeight+','+window.innerWidth;" +
            "}catch(e){return '';}})()"

    fun export(webView: WebView, outFile: File, onDone: (File?) -> Unit) {
        val handler = Handler(Looper.getMainLooper())
        val viewW = webView.width
        val viewH = webView.height
        if (viewW <= 0 || viewH <= 0) {
            onDone(null)
            return
        }
        val originalScroll = webView.scrollY
        try {
            // A software layer makes WebView paint its content into a plain Canvas reliably
            // (with hardware acceleration the view may draw nothing into a Bitmap).
            webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        } catch (_: Exception) {
        }
        try {
            webView.evaluateJavascript(JS_MEASURE) { raw ->
                val decoded = decodeJsString(raw)
                val parts = decoded.split(',')
                val contentCss = parts.getOrNull(0)?.trim()?.toFloatOrNull()
                    ?: (webView.contentHeight.toFloat().takeIf { it > 0 } ?: return@evaluateJavascript)
                val innerWidth = parts.getOrNull(1)?.trim()?.toFloatOrNull() ?: viewW.toFloat()
                if (contentCss <= 0f || innerWidth <= 0f) {
                    onDone(null)
                    return@evaluateJavascript
                }
                handler.postDelayed({
                    capture(handler, webView, outFile, originalScroll, viewW, viewH, contentCss, innerWidth, onDone)
                }, 120)
            }
        } catch (_: Exception) {
            onDone(null)
        }
    }

    private fun capture(
        handler: Handler,
        webView: WebView,
        outFile: File,
        originalScroll: Int,
        viewW: Int,
        viewH: Int,
        contentCss: Float,
        innerWidth: Float,
        onDone: (File?) -> Unit
    ) {
        val scale = viewW / innerWidth
        val a4Ratio = A4_HEIGHT_PT.toFloat() / A4_WIDTH_PT.toFloat()
        val sliceCss = minOf(innerWidth * a4Ratio, viewH / scale).coerceAtLeast(1f)
        val pageCount = ceil(contentCss / sliceCss).toInt().coerceIn(1, MAX_PAGES)
        val slicePx = minOf(viewH, (sliceCss * scale).toInt().coerceAtLeast(1))
        val document = PdfDocument()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val bitmap = try {
            Bitmap.createBitmap(viewW, viewH, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) {
            onDone(null)
            return
        }
        var index = 0
        var sawContent = false

        fun finish(file: File?) {
            try {
                document.close()
            } catch (_: Exception) {
            }
            try {
                bitmap.recycle()
            } catch (_: Exception) {
            }
            try {
                webView.setLayerType(View.LAYER_TYPE_NONE, null)
                webView.scrollTo(0, originalScroll)
            } catch (_: Exception) {
            }
            onDone(file)
        }

        fun nextPage() {
            if (index >= pageCount || webView.width <= 0) {
                val target = try {
                    if (!sawContent) {
                        null
                    } else {
                        outFile.parentFile?.mkdirs()
                        outFile.outputStream().use { document.writeTo(it) }
                        if (outFile.isFile && outFile.length() > 0) outFile else null
                    }
                } catch (_: Exception) {
                    null
                }
                if (target == null) {
                    try {
                        outFile.delete()
                    } catch (_: Exception) {
                    }
                }
                finish(target)
                return
            }
            val scrollPx = (index * sliceCss * scale).toInt()
            webView.scrollTo(0, scrollPx)
            handler.postDelayed({
                try {
                    bitmap.eraseColor(Color.WHITE)
                    webView.draw(Canvas(bitmap))
                    if (!sawContent && hasInk(bitmap)) sawContent = true
                    val page = document.startPage(
                        PdfDocument.PageInfo.Builder(A4_WIDTH_PT, A4_HEIGHT_PT, index + 1).create()
                    )
                    page.canvas.drawBitmap(
                        bitmap,
                        Rect(0, 0, viewW, slicePx),
                        RectF(0f, 0f, A4_WIDTH_PT.toFloat(), A4_HEIGHT_PT.toFloat()),
                        paint
                    )
                    document.finishPage(page)
                } catch (_: Throwable) {
                    // Keep whatever was written; the result is checked below.
                }
                index++
                handler.post { nextPage() }
            }, SETTLE_MS)
        }

        nextPage()
    }

    /** True when the captured page has anything besides the white background. */
    private fun hasInk(bitmap: Bitmap): Boolean {
        val stepX = (bitmap.width / 40).coerceAtLeast(1)
        val stepY = (bitmap.height / 60).coerceAtLeast(1)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                val pixel = bitmap.getPixel(x, y)
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                if (r < 240 || g < 240 || b < 240) return true
                x += stepX
            }
            y += stepY
        }
        return false
    }

    private fun decodeJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return try {
            when (val value = JSONTokener(raw).nextValue()) {
                is String -> value
                null -> ""
                else -> value.toString()
            }
        } catch (_: Exception) {
            raw.trim('"')
        }
    }
}
