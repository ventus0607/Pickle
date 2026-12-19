package com.salimgear.momdocviewer

import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File

/**
 * v2.0.0 — PDF 여러 개 합치기 · 페이지 골라 빼기.
 *
 * Uses PDFBox (already bundled for PDF link/text extraction) so the original text, vector
 * graphics and links stay intact — pages are copied as real PDF pages, not re-rendered images.
 * Encrypted or damaged files make the operation fail cleanly (null) instead of crashing.
 *
 * Pure java.io + PDFBox, so it is unit tested on the host JVM ([PdfToolkitTest]).
 */
object PdfToolkit {

    /** Number of pages in [file], or 0 when it cannot be opened. */
    fun pageCount(file: File): Int {
        var doc: PDDocument? = null
        return try {
            doc = PDDocument.load(file)
            doc.numberOfPages
        } catch (_: Throwable) {
            0
        } finally {
            try { doc?.close() } catch (_: Exception) {}
        }
    }

    /**
     * Merges [sources] into one PDF at [out], in the given order.
     * Returns [out] on success, null when nothing could be written.
     */
    fun merge(sources: List<File>, out: File): File? {
        if (sources.isEmpty()) return null
        val opened = ArrayList<PDDocument>()
        var target: PDDocument? = null
        try {
            target = PDDocument()
            for (src in sources) {
                if (!src.isFile || src.length() <= 0L) return null
                val doc = PDDocument.load(src)
                opened.add(doc)
                for (i in 0 until doc.numberOfPages) {
                    target.importPage(doc.getPage(i))
                }
            }
            if (target.numberOfPages <= 0) return null
            return saveTo(target, out)
        } catch (_: Throwable) {
            return null
        } finally {
            for (d in opened) {
                try { d.close() } catch (_: Exception) {}
            }
            try { target?.close() } catch (_: Exception) {}
        }
    }

    /**
     * Writes a new PDF at [out] containing only [pages] (0-based indices) of [source], in the
     * order given. Out-of-range indices and duplicates are skipped. Returns null when no page
     * could be written.
     */
    fun extract(source: File, pages: List<Int>, out: File): File? {
        if (!source.isFile || source.length() <= 0L) return null
        if (pages.isEmpty()) return null
        var src: PDDocument? = null
        var target: PDDocument? = null
        try {
            src = PDDocument.load(source)
            target = PDDocument()
            val seen = HashSet<Int>()
            for (page in pages) {
                if (page < 0 || page >= src.numberOfPages) continue
                if (!seen.add(page)) continue
                target.importPage(src.getPage(page))
            }
            if (target.numberOfPages <= 0) return null
            return saveTo(target, out)
        } catch (_: Throwable) {
            return null
        } finally {
            try { src?.close() } catch (_: Exception) {}
            try { target?.close() } catch (_: Exception) {}
        }
    }

    /** Writes [doc] to a temporary sibling first, then swaps it into [out]. */
    private fun saveTo(doc: PDDocument, out: File): File? {
        try {
            out.parentFile?.mkdirs()
            val tmp = File(out.parentFile, out.name + ".tmp")
            if (tmp.exists()) tmp.delete()
            doc.save(tmp)
            if (!tmp.isFile || tmp.length() <= 0L) {
                tmp.delete()
                return null
            }
            if (out.exists()) out.delete()
            if (!tmp.renameTo(out)) {
                tmp.copyTo(out, overwrite = true)
                tmp.delete()
            }
            return if (out.isFile && out.length() > 0L) out else null
        } catch (_: Throwable) {
            try { out.delete() } catch (_: Exception) {}
            return null
        }
    }

    /** True when the file is password-protected (PDFBox cannot merge/extract it without the password). */
    fun isEncrypted(file: File): Boolean = try {
        PdfPassword.looksEncrypted(file)
    } catch (_: Exception) {
        false
    } catch (_: Throwable) {
        false
    }
}
