package com.salimgear.momdocviewer

import kotlin.math.min

/**
 * Geometry for turning photos into A4 PDF pages: which page orientation to use and where the
 * picture sits on the page so nothing is cropped or stretched.
 *
 * Pure Kotlin (no Android classes) so the layout is unit tested in [PdfPageGeometryTest].
 */
object PdfPageGeometry {

    const val A4_WIDTH_PT = 595f
    const val A4_HEIGHT_PT = 842f
    const val DEFAULT_MARGIN_PT = 18f

    data class Fit(val left: Float, val top: Float, val width: Float, val height: Float)

    data class PagePlan(val pageWidth: Float, val pageHeight: Float, val fit: Fit)

    /** Wide photos get a landscape A4 page (like a photo album print). */
    fun pagePlan(
        imageWidth: Int,
        imageHeight: Int,
        margin: Float = DEFAULT_MARGIN_PT
    ): PagePlan {
        val w = imageWidth.coerceAtLeast(1)
        val h = imageHeight.coerceAtLeast(1)
        val landscape = w > h * 1.15
        val pageW = if (landscape) A4_HEIGHT_PT else A4_WIDTH_PT
        val pageH = if (landscape) A4_WIDTH_PT else A4_HEIGHT_PT
        val usableW = (pageW - margin * 2).coerceAtLeast(1f)
        val usableH = (pageH - margin * 2).coerceAtLeast(1f)
        val scale = min(usableW / w, usableH / h)
        val drawW = w * scale
        val drawH = h * scale
        return PagePlan(
            pageWidth = pageW,
            pageHeight = pageH,
            fit = Fit(
                left = (pageW - drawW) / 2f,
                top = (pageH - drawH) / 2f,
                width = drawW,
                height = drawH
            )
        )
    }

    /** Sample size that keeps a decoded photo near [targetWidth] pixels wide. */
    fun sampleSize(sourceWidth: Int, sourceHeight: Int, targetWidth: Int): Int {
        var sample = 1
        var w = sourceWidth.coerceAtLeast(1)
        var h = sourceHeight.coerceAtLeast(1)
        while (w / 2 >= targetWidth && h / 2 >= targetWidth) {
            w /= 2
            h /= 2
            sample *= 2
        }
        return sample
    }
}
