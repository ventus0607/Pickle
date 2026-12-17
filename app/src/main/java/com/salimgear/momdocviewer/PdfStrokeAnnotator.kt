package com.salimgear.momdocviewer

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import kotlin.math.max

/**
 * Writes a copy of a PDF with the user's pen strokes and stamps/signatures burned into each
 * page (v1.7 pen, v1.7.2 stamps).
 *
 * Strokes and stamp placements are stored in normalized top-left display coordinates (the same
 * as on screen), so they are converted back to PDF points here (honouring page rotation). Used
 * by PDF로 / 공유 / 인쇄 when a PDF has pen marks or stamps; if PDFBox cannot read the file, the
 * original is used unchanged.
 */
object PdfStrokeAnnotator {

    /**
     * @param pages strokes per 0-based page index
     * @param stampPages stamp placements per 0-based page index
     * @param stampsDir folder holding `<stampId>.png` images (usually `filesDir/stamps`)
     * @param imageLoader loads a stamp PNG as a PDF image; tests inject a host-JVM-friendly loader
     * @return the annotated file ([out]) or null when it could not be written
     */
    fun annotate(
        source: File,
        pages: List<List<PenStroke>>,
        out: File,
        stampPages: List<List<StampPlacement>> = emptyList(),
        stampsDir: File? = null,
        imageLoader: ((File, PDDocument) -> PDImageXObject?)? = null
    ): File? {
        var doc: PDDocument? = null
        try {
            doc = PDDocument.load(source)
            val loader: (File, PDDocument) -> PDImageXObject? = imageLoader ?: { f, d ->
                PDImageXObject.createFromFile(f.absolutePath, d)
            }
            val pageCount = max(pages.size, stampPages.size)
            for (pageIndex in 0 until pageCount) {
                val strokes = pages.getOrNull(pageIndex).orEmpty()
                val stamps = stampPages.getOrNull(pageIndex).orEmpty()
                if (strokes.isEmpty() && stamps.isEmpty()) continue
                if (pageIndex < 0 || pageIndex >= doc.numberOfPages) continue
                val page = doc.getPage(pageIndex)
                drawPage(doc, page, strokes, stamps, stampsDir, loader)
            }
            out.parentFile?.mkdirs()
            val tmp = File(out.parentFile, out.name + ".tmp")
            doc.save(tmp)
            if (!tmp.isFile || tmp.length() <= 0) {
                tmp.delete()
                return null
            }
            if (out.exists()) out.delete()
            if (!tmp.renameTo(out)) {
                tmp.copyTo(out, overwrite = true)
                tmp.delete()
            }
            return if (out.isFile && out.length() > 0) out else null
        } catch (_: Throwable) {
            try {
                out.delete()
            } catch (_: Exception) {
            }
            return null
        } finally {
            try {
                doc?.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun drawPage(
        doc: PDDocument,
        page: PDPage,
        strokes: List<PenStroke>,
        stamps: List<StampPlacement>,
        stampsDir: File?,
        loader: (File, PDDocument) -> PDImageXObject?
    ) {
        val box = page.cropBox ?: page.mediaBox ?: return
        val rotation = PdfStampGeometry.normalizeRotation(page.rotation)
        val w = box.width
        val h = box.height
        val displayW = if (rotation == 90 || rotation == 270) h else w
        val x0 = box.lowerLeftX
        val y0 = box.lowerLeftY
        PDPageContentStream(
            doc, page, PDPageContentStream.AppendMode.APPEND, true, true
        ).use { cs ->
            if (strokes.isNotEmpty()) {
                cs.setLineCapStyle(1)
                cs.setLineJoinStyle(1)
                cs.setLineDashPattern(floatArrayOf(), 0f)
                for (stroke in strokes) {
                    val rgb = parseColor(stroke.color) ?: continue
                    if (stroke.points.isEmpty()) continue
                    cs.setStrokingColor(rgb[0], rgb[1], rgb[2])
                    cs.setLineWidth(max(0.6f, stroke.width * displayW))
                    if (stroke.points.size == 1) {
                        val (px, py) = toPdf(stroke.points[0], rotation, w, h, x0, y0)
                        val r = max(0.6f, stroke.width * displayW) / 2f
                        cs.setNonStrokingColor(rgb[0], rgb[1], rgb[2])
                        cs.addRect(px - r, py - r, r * 2f, r * 2f)
                        cs.fill()
                    } else {
                        var started = false
                        for (p in stroke.points) {
                            val (px, py) = toPdf(p, rotation, w, h, x0, y0)
                            if (!started) {
                                cs.moveTo(px, py)
                                started = true
                            } else {
                                cs.lineTo(px, py)
                            }
                        }
                        cs.stroke()
                    }
                }
            }

            if (stamps.isNotEmpty() && stampsDir != null) {
                for (stamp in stamps) {
                    if (!StampStore.isValidId(stamp.stampId)) continue
                    val file = File(stampsDir, "${stamp.stampId}.png")
                    if (!file.isFile || file.length() <= 0) continue
                    val image = try {
                        loader(file, doc)
                    } catch (_: Throwable) {
                        null
                    } ?: continue
                    if (image.width <= 0 || image.height <= 0) continue
                    val aspect = image.height.toFloat() / image.width.toFloat()
                    val m = PdfStampGeometry.imageMatrix(
                        stamp.cx, stamp.cy, stamp.width, aspect,
                        rotation, w, h, x0, y0
                    )
                    try {
                        cs.saveGraphicsState()
                        cs.transform(Matrix(m[0], m[1], m[2], m[3], m[4], m[5]))
                        cs.drawImage(image, 0f, 0f, 1f, 1f)
                        cs.restoreGraphicsState()
                    } catch (_: Throwable) {
                        try {
                            cs.restoreGraphicsState()
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        }
    }

    /** Normalized display (top-left) coordinate -> PDF user-space point. */
    private fun toPdf(p: PenPoint, rotation: Int, w: Float, h: Float, x0: Float, y0: Float): Pair<Float, Float> {
        val nx = p.x.coerceIn(0f, 1f)
        val ny = p.y.coerceIn(0f, 1f)
        return PdfStampGeometry.displayToPdf(nx, ny, rotation, w, h, x0, y0)
    }

    private fun parseColor(hex: String): FloatArray? {
        val s = hex.trim().removePrefix("#")
        if (s.length != 6) return null
        val r = s.substring(0, 2).toIntOrNull(16) ?: return null
        val g = s.substring(2, 4).toIntOrNull(16) ?: return null
        val b = s.substring(4, 6).toIntOrNull(16) ?: return null
        return floatArrayOf(r / 255f, g / 255f, b / 255f)
    }
}
