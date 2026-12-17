package com.salimgear.momdocviewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.net.Uri
import java.io.File

/**
 * 사진 여러 장 → PDF 1개.
 *
 * Photos chosen from the gallery are placed one per page, fitted (never stretched, never
 * cropped) inside an A4 page — landscape A4 for wide photos — and written as a normal PDF that
 * the viewer opens, shares and keeps in the recent list like any other document.
 */
object ImagesToPdf {

    data class Result(val file: File?, val pages: Int, val skipped: Int)

    fun create(
        context: Context,
        uris: List<Uri>,
        outFile: File,
        onProgress: ((done: Int, total: Int) -> Unit)? = null
    ): Result = createFromItems(
        context,
        uris.map { PhotoItem(it.toString()) },
        outFile,
        onProgress
    )

    /**
     * v1.7.2: photos in the user's chosen order, each turned [PhotoItem.quarterTurns] × 90°
     * clockwise on top of the camera's EXIF orientation before being fitted to an A4 page.
     */
    fun createFromItems(
        context: Context,
        items: List<PhotoItem>,
        outFile: File,
        onProgress: ((done: Int, total: Int) -> Unit)? = null
    ): Result {
        val document = PdfDocument()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        var pageNo = 0
        var skipped = 0
        try {
            for ((index, item) in items.withIndex()) {
                val decoded = loadBitmap(context, Uri.parse(item.uri), TARGET_WIDTH)
                val bitmap = decoded?.let { rotateQuarterTurns(it, item.normalizedTurns) }
                if (bitmap == null) {
                    skipped++
                    onProgress?.invoke(index + 1, items.size)
                    continue
                }
                try {
                    val plan = PdfPageGeometry.pagePlan(bitmap.width, bitmap.height)
                    val info = PdfDocument.PageInfo.Builder(
                        plan.pageWidth.toInt(),
                        plan.pageHeight.toInt(),
                        pageNo + 1
                    ).create()
                    val page = document.startPage(info)
                    val canvas: Canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    val fit = plan.fit
                    canvas.drawBitmap(
                        bitmap,
                        null,
                        RectF(fit.left, fit.top, fit.left + fit.width, fit.top + fit.height),
                        paint
                    )
                    document.finishPage(page)
                    pageNo++
                } finally {
                    bitmap.recycle()
                }
                onProgress?.invoke(index + 1, items.size)
            }
            if (pageNo == 0) return Result(null, 0, skipped)
            outFile.parentFile?.mkdirs()
            outFile.outputStream().use { document.writeTo(it) }
            return Result(outFile, pageNo, skipped)
        } catch (_: Exception) {
            return Result(null, pageNo, skipped)
        } finally {
            try {
                document.close()
            } catch (_: Exception) {
            }
        }
    }

    /** Decodes a gallery photo down to [targetWidth] and applies its EXIF orientation. */
    internal fun loadBitmap(context: Context, uri: Uri, targetWidth: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            } ?: return null
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            val sample = PdfPageGeometry.sampleSize(bounds.outWidth, bounds.outHeight, targetWidth)
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            } ?: return null
            rotateForExif(context, uri, decoded)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    /** Phone cameras store the picture sideways and fix it with an EXIF tag. */
    private fun rotateForExif(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        val flip = orientation == ExifInterface.ORIENTATION_FLIP_HORIZONTAL ||
            orientation == ExifInterface.ORIENTATION_FLIP_VERTICAL
        if (degrees == 0f && !flip) return bitmap
        return try {
            val matrix = Matrix()
            if (degrees != 0f) matrix.postRotate(degrees)
            if (flip) matrix.postScale(-1f, 1f)
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated != bitmap) bitmap.recycle()
            rotated
        } catch (_: Exception) {
            bitmap
        }
    }

    /** Turns [bitmap] clockwise in 90° steps (v1.7.2 photo preview rotation). */
    internal fun rotateQuarterTurns(bitmap: Bitmap, turns: Int): Bitmap {
        val t = ((turns % 4) + 4) % 4
        if (t == 0) return bitmap
        return try {
            val matrix = Matrix()
            matrix.postRotate(t * 90f)
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated != bitmap) bitmap.recycle()
            rotated
        } catch (_: Exception) {
            bitmap
        }
    }

    private const val TARGET_WIDTH = 1400
}
