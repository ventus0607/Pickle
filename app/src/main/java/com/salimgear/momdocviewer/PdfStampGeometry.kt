package com.salimgear.momdocviewer

/**
 * Geometry for burning stamp placements into a PDF page with PDFBox (v1.7.2).
 *
 * All display coordinates are normalized to the *displayed* (rotated) page with a top-left
 * origin — exactly what [PdfPageView] draws on screen. [imageMatrix] turns a placement into the
 * 6-number affine transform handed to `PDPageContentStream.transform` before
 * `drawImage(image, 0, 0, 1, 1)`:
 *
 * - the drawn image's (0,0) corner is its bottom-left, (1,1) its top-right
 * - so `M(0,0)` = display bottom-left, `M(1,0)` = display bottom-right, `M(0,1)` = top-left
 *
 * Pure math, unit tested on the host JVM.
 */
object PdfStampGeometry {

    /** Normalized display box (top-left origin) of a stamp centred at (cx, cy). */
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float)

    fun displayBox(
        cx: Float,
        cy: Float,
        widthNorm: Float,
        imageAspect: Float,
        displayWidth: Float,
        displayHeight: Float
    ): Box {
        val wPts = widthNorm * displayWidth
        val hPts = wPts * imageAspect
        val halfW = if (displayWidth > 0f) (wPts / 2f) / displayWidth else 0f
        val halfH = if (displayHeight > 0f) (hPts / 2f) / displayHeight else 0f
        return Box(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
    }

    /** Maps display-normalized (top-left) coordinates to PDF user space; no clamping. */
    fun displayToPdf(
        nx: Float,
        ny: Float,
        rotation: Int,
        pageW: Float,
        pageH: Float,
        x0: Float,
        y0: Float
    ): Pair<Float, Float> = when (normalizeRotation(rotation)) {
        90 -> (x0 + ny * pageW) to (y0 + nx * pageH)
        180 -> (x0 + (1f - nx) * pageW) to (y0 + (1f - ny) * pageH)
        270 -> (x0 + (1f - ny) * pageW) to (y0 + (1f - nx) * pageH)
        else -> (x0 + nx * pageW) to (y0 + (1f - ny) * pageH)
    }

    /**
     * Affine matrix `[a, b, c, d, e, f]` for `transform` + `drawImage(image, 0, 0, 1, 1)`.
     *
     * @param pageW unrotated page width in PDF points (cropBox width)
     * @param pageH unrotated page height in PDF points
     */
    fun imageMatrix(
        cx: Float,
        cy: Float,
        widthNorm: Float,
        imageAspect: Float,
        rotation: Int,
        pageW: Float,
        pageH: Float,
        x0: Float,
        y0: Float
    ): FloatArray {
        val rot = normalizeRotation(rotation)
        val displayWidth = if (rot == 90 || rot == 270) pageH else pageW
        val displayHeight = if (rot == 90 || rot == 270) pageW else pageH
        val box = displayBox(cx, cy, widthNorm, imageAspect, displayWidth, displayHeight)
        val (blx, bly) = displayToPdf(box.left, box.bottom, rot, pageW, pageH, x0, y0)
        val (brx, bry) = displayToPdf(box.right, box.bottom, rot, pageW, pageH, x0, y0)
        val (tlx, tly) = displayToPdf(box.left, box.top, rot, pageW, pageH, x0, y0)
        return floatArrayOf(brx - blx, bry - bly, tlx - blx, tly - bly, blx, bly)
    }

    fun normalizeRotation(rotation: Int): Int = ((rotation % 360) + 360) % 360
}
