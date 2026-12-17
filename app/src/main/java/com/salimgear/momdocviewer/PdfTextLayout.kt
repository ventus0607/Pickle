package com.salimgear.momdocviewer

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * One rectangle on a PDF page in normalized display coordinates (0..1, origin at the top-left
 * of the page exactly as PdfRenderer draws it).
 */
data class PdfRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun union(other: PdfRect) = PdfRect(
        min(left, other.left),
        min(top, other.top),
        max(right, other.right),
        max(bottom, other.bottom)
    )

    fun contains(x: Float, y: Float): Boolean =
        x >= left && x <= right && y >= top && y <= bottom

    fun clamp01(): PdfRect = PdfRect(
        left.coerceIn(0f, 1f),
        top.coerceIn(0f, 1f),
        right.coerceIn(0f, 1f),
        bottom.coerceIn(0f, 1f)
    )
}

/** One glyph (or ligature run) on a page with the index of its text in [PdfPageText.text]. */
data class PdfGlyph(
    val text: String,
    val textIndex: Int,
    val line: Int,
    val rect: PdfRect
)

/**
 * Text of one PDF page rebuilt from PDFBox glyph positions: `text` is what the user sees
 * (spaces and line breaks included) and every glyph carries the normalized rectangle where
 * PdfRenderer draws it. Used for exact search highlighting and long-press text selection.
 */
data class PdfPageText(
    val text: String,
    val glyphs: List<PdfGlyph>,
    val lineCount: Int
) {
    val hasText: Boolean get() = glyphs.isNotEmpty() && text.isNotBlank()
}

/** A search hit: the character range in [PdfPageText.text] and the rectangles to paint. */
data class PdfMatch(
    val page: Int,
    val start: Int,
    val end: Int,
    val rects: List<PdfRect>,
    val text: String
)

/**
 * Extracts each PDF page's glyph positions with PDFBox and converts them to normalized
 * top-left rectangles that line up with Android's PdfRenderer bitmap.
 */
object PdfTextExtractor {

    /** Plain text of each page (kept for callers that only need text). */
    fun extractPages(context: Context, uri: Uri): List<String> {
        return try {
            extractLayout(context, uri).map { it.text }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun extractLayout(context: Context, uri: Uri): List<PdfPageText> {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input -> extractLayout(input) }
                ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun extractLayout(input: InputStream): List<PdfPageText> {
        return try {
            PDDocument.load(input).use { doc -> extractLayout(doc) }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun extractLayout(doc: PDDocument): List<PdfPageText> {
        val out = ArrayList<PdfPageText>()
        val pageCount = try {
            doc.numberOfPages
        } catch (_: Exception) {
            0
        }
        val stripper = LayoutStripper()
        for (i in 0 until pageCount) {
            val positions = try {
                stripper.collect(doc, i + 1)
            } catch (_: Exception) {
                emptyList()
            }
            val page = try {
                doc.getPage(i)
            } catch (_: Exception) {
                null
            }
            val box = try {
                page?.cropBox ?: page?.mediaBox
            } catch (_: Exception) {
                null
            }
            var width = box?.width ?: 595f
            var height = box?.height ?: 842f
            val rotation = (((page?.rotation ?: 0) % 360) + 360) % 360
            if (rotation == 90 || rotation == 270) {
                val t = width
                width = height
                height = t
            }
            out.add(buildPageText(positions, width.coerceAtLeast(1f), height.coerceAtLeast(1f)))
        }
        return out
    }

    /** Pure builder, unit tested with a real Korean PDF. */
    fun buildPageText(
        positions: List<TextPosition>,
        pageWidth: Float,
        pageHeight: Float
    ): PdfPageText {
        val text = StringBuilder()
        val glyphs = ArrayList<PdfGlyph>()
        var line = 0
        var prevY = Float.NaN
        var prevRight = Float.NaN
        var prevSize = 0f
        var pendingSpace = false

        for (tp in positions) {
            val raw = tp.unicode ?: continue
            if (raw.isEmpty()) continue
            // Skip whitespace glyphs from the rect list; gaps / explicit spaces are rebuilt
            // in the text so the search and selection strings read like the printed page.
            if (isAllSpace(raw)) {
                pendingSpace = true
                val w = if (tp.widthDirAdj.isFinite()) tp.widthDirAdj else 0f
                val x = tp.xDirAdj
                if (x.isFinite() && w > 0f) {
                    prevRight = if (prevRight.isNaN()) x + w else max(prevRight, x + w)
                }
                continue
            }
            val x = tp.xDirAdj
            val y = tp.yDirAdj
            if (!x.isFinite() || !y.isFinite()) continue
            val size = when {
                tp.fontSizeInPt.isFinite() && tp.fontSizeInPt > 0f -> tp.fontSizeInPt
                tp.heightDir.isFinite() && tp.heightDir > 0f -> tp.heightDir * 0.7f
                else -> 10f
            }
            val rawWidth = if (tp.widthDirAdj.isFinite()) tp.widthDirAdj else 0f
            val newLine = !prevY.isNaN() && abs(y - prevY) > max(size, prevSize) * 0.6f
            if (text.isNotEmpty()) {
                if (newLine) {
                    text.append('\n')
                    line++
                    prevRight = Float.NaN
                } else if (pendingSpace) {
                    text.append(' ')
                } else if (!prevRight.isNaN() && x - prevRight > size * 0.30f) {
                    text.append(' ')
                }
            }
            pendingSpace = false

            val left = min(x, x + rawWidth).coerceIn(0f, pageWidth) / pageWidth
            val right = max(x, x + rawWidth).coerceIn(0f, pageWidth) / pageWidth
            val top = (y - size * 0.88f).coerceIn(0f, pageHeight) / pageHeight
            val bottom = (y + size * 0.22f).coerceIn(0f, pageHeight) / pageHeight
            val index = text.length
            // Keep NBSP-like spacing inside a run readable as a plain space.
            val cleaned = raw.map { if (isSpaceChar(it)) ' ' else it }.joinToString("")
            text.append(cleaned)
            glyphs.add(PdfGlyph(text = cleaned, textIndex = index, line = line, rect = PdfRect(left, top, right, bottom)))
            prevY = y
            prevSize = size
            prevRight = if (prevRight.isNaN() || x > prevRight) x + rawWidth else max(prevRight, x + rawWidth)
        }
        return PdfPageText(text.toString(), glyphs, line + 1)
    }

    private class LayoutStripper : PDFTextStripper() {
        private var collected: MutableList<TextPosition>? = null

        init {
            sortByPosition = true
        }

        fun collect(doc: PDDocument, pageNumber: Int): List<TextPosition> {
            val list = ArrayList<TextPosition>()
            collected = list
            try {
                startPage = pageNumber
                endPage = pageNumber
                getText(doc)
            } finally {
                collected = null
            }
            return list
        }

        override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
            if (textPositions != null) collected?.addAll(textPositions)
        }
    }
}

/** Whitespace helpers shared by PDF search / selection (NBSP counts as a space). */
internal fun isSpaceChar(c: Char): Boolean =
    c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\u00A0' || c == '\u2007' ||
        c == '\u202F' || c == '\u000B' || c == '\u000C' || Character.isWhitespace(c)

internal fun isAllSpace(text: String): Boolean = text.all { isSpaceChar(it) }

/**
 * Search over [PdfPageText]: exact case-insensitive matches with glyph rectangles, with a
 * whitespace-insensitive fallback (words split across lines) like the v1.6 page search.
 */
object PdfTextSearch {

    private fun normalizeChar(c: Char): Char = when (c) {
        '\u2010', '\u2011', '\u2012', '\u2013', '\u2014', '\u2212', '\uFE63', '\uFF0D' -> '-'
        '\u00A0', '\u2007', '\u202F' -> ' '
        else -> c
    }

    private fun normLower(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) {
            val n = normalizeChar(c)
            sb.append(if (n in 'A'..'Z') (n.code + 32).toChar() else n)
        }
        return sb.toString()
    }

    fun findMatches(page: PdfPageText, query: String, pageIndex: Int = 0): List<PdfMatch> {
        val q = normLower(query.trim()).trim()
        if (q.isEmpty() || page.glyphs.isEmpty()) return emptyList()
        val hay = normLower(page.text)
        val direct = ranges(hay, q)
        val spans = if (direct.isNotEmpty()) direct else compactRanges(page.text, q)
        val out = ArrayList<PdfMatch>(spans.size)
        for ((start, end) in spans) {
            val rects = rectsForRange(page, start, end)
            if (rects.isNotEmpty()) {
                out.add(PdfMatch(pageIndex, start, end, rects, page.text.substring(start, end)))
            }
        }
        return out
    }

    fun findAll(pages: List<PdfPageText>, query: String): List<PdfMatch> {
        val out = ArrayList<PdfMatch>()
        for (i in pages.indices) {
            out.addAll(findMatches(pages[i], query, i))
        }
        return out
    }

    /** Rectangles of the glyphs whose characters fall inside [start, end), merged per line. */
    fun rectsForRange(page: PdfPageText, start: Int, end: Int): List<PdfRect> {
        if (start >= end) return emptyList()
        val byLine = LinkedHashMap<Int, PdfRect>()
        for (g in page.glyphs) {
            val gStart = g.textIndex
            val gEnd = gStart + g.text.length
            if (gEnd <= start || gStart >= end) continue
            val existing = byLine[g.line]
            byLine[g.line] = if (existing == null) g.rect else existing.union(g.rect)
        }
        return byLine.values.toList()
    }

    private fun ranges(haystack: String, needle: String): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        if (needle.isEmpty()) return out
        var from = 0
        while (from <= haystack.length - needle.length) {
            val i = haystack.indexOf(needle, from)
            if (i < 0) break
            out.add(i to i + needle.length)
            from = i + needle.length
        }
        return out
    }

    /** Whitespace-insensitive match: maps compact indices back to the original text. */
    private fun compactRanges(text: String, query: String): List<Pair<Int, Int>> {
        val compactText = StringBuilder(text.length)
        val map = ArrayList<Int>(text.length)
        for (i in text.indices) {
            val c = normalizeChar(text[i])
            if (isSpaceChar(c)) continue
            compactText.append(if (c in 'A'..'Z') (c.code + 32).toChar() else c)
            map.add(i)
        }
        val needle = StringBuilder(query.length)
        for (c in query) {
            val n = normalizeChar(c)
            if (!isSpaceChar(n)) needle.append(n)
        }
        if (needle.isEmpty() || compactText.isEmpty()) return emptyList()
        val hay = compactText.toString()
        val ns = needle.toString()
        val out = ArrayList<Pair<Int, Int>>()
        var from = 0
        while (from <= hay.length - ns.length) {
            val i = hay.indexOf(ns, from)
            if (i < 0) break
            val origStart = map[i]
            val origEnd = map[i + ns.length - 1] + 1
            out.add(origStart to origEnd)
            from = i + ns.length
        }
        return out
    }
}

/** Word / character selection helpers for the PDF text layer (unit tested). */
object PdfSelection {

    /**
     * Expands [index] to the word (run of non-space characters) that contains it.
     * Returns an inclusive [IntRange] in [text], or null when there is no word there.
     */
    fun wordRange(text: String, index: Int): IntRange? {
        if (text.isEmpty()) return null
        var i = index.coerceIn(0, text.length - 1)
        if (isSpaceChar(text[i])) {
            var right = i
            while (right < text.length && isSpaceChar(text[right])) right++
            if (right >= text.length) return null
            i = right
        }
        var start = i
        while (start > 0 && !isSpaceChar(text[start - 1])) start--
        var end = i + 1
        while (end < text.length && !isSpaceChar(text[end])) end++
        return start until end
    }

    /** Expands [index] to the whole line that contains it. */
    fun lineRange(text: String, index: Int): IntRange? {
        if (text.isEmpty()) return null
        val i = index.coerceIn(0, text.length - 1)
        var start = i
        while (start > 0 && text[start - 1] != '\n') start--
        var end = i + 1
        while (end < text.length && text[end] != '\n') end++
        return start until end
    }
}
