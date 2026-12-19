package com.saebit.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.Size
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID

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
        onProgress: ((done: Int, total: Int) -> Unit)? = null,
        filter: ScanFilter = ScanFilter.ORIGINAL
    ): Result {
        val document = PdfDocument()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        var pageNo = 0
        var skipped = 0
        try {
            for ((index, item) in items.withIndex()) {
                val decoded = loadBitmap(context, Uri.parse(item.uri), TARGET_WIDTH)
                val oriented = decoded?.let { rotateQuarterTurns(it, item.normalizedTurns) }
                // v2.1.0: 원본·문서 선명·흑백 스캔 보정(기울기 자동 보정 포함)
                var bitmap = oriented?.let { if (filter == ScanFilter.ORIGINAL) it else ScanFilters.apply(it, filter) }
                if (bitmap == null) {
                    skipped++
                    onProgress?.invoke(index + 1, items.size)
                    continue
                }
                if (oriented != null && bitmap !== oriented) {
                    try {
                        oriented.recycle()
                    } catch (_: Exception) {
                    }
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

    /**
     * Decodes a photo down to about [targetWidth] pixels wide and applies its EXIF orientation.
     *
     * v1.8.1 — 예전에는 `contentResolver.openInputStream` 한 갈래만 시도해서, 사진 선택기가 준
     * `content://` URI의 읽기 권한이 화면을 넘어가며 끊기거나(Android 13·14 사진 선택기),
     * 공급자가 스트림을 되감지 못하는 기기에서 **썸네일이 비고 `사진을 크게 불러오지 못했어요.`**
     * 토스트가 떴다. 이제는 아래 순서로 될 때까지 시도한다.
     *
     *  1. 앱이 복사해 둔 로컬 파일(`file://`)이면 파일에서 바로 디코드
     *  2. `openInputStream` → `BitmapFactory`
     *  3. `openFileDescriptor` → `BitmapFactory` (되감기를 지원하지 않는 공급자 대비)
     *  4. 임시 파일로 한 번 복사한 뒤 디코드 (스코프 저장소·HEIC·일회성 권한 대비)
     *  5. `ImageDecoder` (API 28+) — EXIF 방향을 스스로 적용
     *  6. `MediaStore` 썸네일 (API 29+) — 마지막 수단, 화질은 떨어지지만 빈 화면보다 낫다
     */
    internal fun loadBitmap(context: Context, uri: Uri, targetWidth: Int): Bitmap? {
        val width = if (targetWidth > 0) targetWidth else TARGET_WIDTH
        return try {
            decodeAny(context, uri, width)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeAny(context: Context, uri: Uri, targetWidth: Int): Bitmap? {
        val scheme = uri.scheme?.lowercase()
        PhotoFileNames.localPathOf(uri.toString())?.let { path ->
            val file = File(path)
            if (file.isFile) {
                decodeFile(file, targetWidth)?.let { return rotateForExif(file, it) }
            }
        }
        if (scheme != null && scheme !in ALLOWED_SCHEMES) return null

        decodeFromStream(context, uri, targetWidth)?.let { return rotateForExif(context, uri, it) }
        decodeFromDescriptor(context, uri, targetWidth)?.let { return rotateForExif(context, uri, it) }
        decodeViaTempFile(context, uri, targetWidth)?.let { return rotateForExif(context, uri, it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // ImageDecoder는 EXIF 방향을 스스로 돌려 주므로 여기서는 다시 돌리지 않는다.
            decodeWithImageDecoder(context, uri, targetWidth)?.let { return it }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            loadMediaThumbnail(context, uri, targetWidth)?.let { return it }
        }
        return null
    }

    private fun decodeFile(file: File, targetWidth: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val sample = sampleFor(bounds, targetWidth) ?: return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }

    private fun decodeFromStream(context: Context, uri: Uri, targetWidth: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val opened = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
                true
            } ?: return null
        } catch (_: Throwable) {
            return null
        }
        if (!opened) return null
        val sample = sampleFor(bounds, targetWidth) ?: return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeFromDescriptor(context: Context, uri: Uri, targetWidth: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
                BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, bounds)
            } ?: return null
        } catch (_: Throwable) {
            return null
        }
        val sample = sampleFor(bounds, targetWidth) ?: return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
                BitmapFactory.decodeFileDescriptor(fd.fileDescriptor, null, options)
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** 되감기가 안 되는 공급자·일회성 권한을 피해 가려고, 임시 파일로 한 번 복사해 읽는다. */
    private fun decodeViaTempFile(context: Context, uri: Uri, targetWidth: Int): Bitmap? {
        val temp = File(context.cacheDir, "photo-decode-${UUID.randomUUID()}.tmp")
        return try {
            val input: InputStream = context.contentResolver.openInputStream(uri) ?: return null
            input.use { source ->
                FileOutputStream(temp).use { sink -> source.copyTo(sink, 64 * 1024) }
            }
            if (temp.length() <= 0L) return null
            decodeFile(temp, targetWidth)
        } catch (_: Throwable) {
            null
        } finally {
            try {
                temp.delete()
            } catch (_: Exception) {
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeWithImageDecoder(context: Context, uri: Uri, targetWidth: Int): Bitmap? = try {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val sample = PdfPageGeometry.sampleSize(info.size.width, info.size.height, targetWidth)
            if (sample > 1) decoder.setTargetSampleSize(sample)
        }
    } catch (_: Throwable) {
        null
    }

    /** 마지막 수단 — MediaStore에게 작은 미리보기라도 달라고 한다. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun loadMediaThumbnail(context: Context, uri: Uri, targetWidth: Int): Bitmap? = try {
        val side = targetWidth.coerceIn(96, 1024)
        context.contentResolver.loadThumbnail(uri, Size(side, side), null)
    } catch (_: Throwable) {
        null
    }

    /** `inJustDecodeBounds` 결과가 쓸 만한지 보고 inSampleSize를 정한다. */
    private fun sampleFor(bounds: BitmapFactory.Options, targetWidth: Int): Int? {
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        return PdfPageGeometry.sampleSize(bounds.outWidth, bounds.outHeight, targetWidth)
    }

    /** Phone cameras store the picture sideways and fix it with an EXIF tag. */
    private fun rotateForExif(file: File, bitmap: Bitmap): Bitmap {
        val orientation = try {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        return applyExifOrientation(bitmap, orientation)
    }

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
        return applyExifOrientation(bitmap, orientation)
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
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

    private val ALLOWED_SCHEMES = setOf("content", "file", "android.resource")
}
