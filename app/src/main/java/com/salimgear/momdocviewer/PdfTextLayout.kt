package com.salimgear.momdocviewer

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
 * Maps one PDF page's glyph geometry onto the display coordinates of the rendered page.
 *
 * PDFBox reports glyph positions in the page's own user space: origin at the lower-left of the
 * CropBox, y pointing up, and **before** the page's /Rotate is applied. PdfRenderer (and the
 * bitmap we paint the highlight on) shows the page the other way round: origin at the top-left,
 * y pointing down, with /Rotate already applied and a 90°/270° page shown landscape. This class
 * converts a glyph's text matrix into that display frame.
 *
 * The glyph height comes from the text matrix itself (device units per em, so any scale a form
 * XObject or a CTM applies is included), never from `TextPosition.fontSizeInPt`, which is just the
 * truncated Tf size multiplied by the text-matrix scale: 한컴(HWP)이 PDF를 내보낼 때처럼 본문을
 * 축소된 좌표계(`q 0.25 0 0 0.25 0 0 cm`) 안에 넣고 Tf 크기를 그 역수로 적으면 fontSizeInPt만
 * 몇 배로 부풀고 화면의 글자는 작다. 그 상태로 높이를 잡으면 강조 상자가 글자보다 몇 배
 * 길쭉해지고 위로 밀린다. `TextPosition.heightDir`도 폰트의 FontBBox에서 나오므로 한글 폰트처럼
 * bbox가 크게 적힌 경우 같이 부푼다 — 그래서 둘 다 쓰지 않고, 값이 비어 있을 때만 보조로 쓴다.
 */
internal class PdfPageFrame(
    val width: Float,
    val height: Float,
    rotation: Int
) {
    /** /Rotate normalized to 0/90/180/270 (clockwise, as PDFBox reports it). */
    val rotation: Int = (((rotation % 360) + 360) % 360) / 90 * 90

    /** CropBox size in the page's own (unrotated) user space. */
    private val cropWidth: Float = if (this.rotation == 90 || this.rotation == 270) height else width
    private val cropHeight: Float = if (this.rotation == 90 || this.rotation == 270) width else height

    /** Extra room a glyph may take beyond its em box before we stop believing the matrix. */
    private val maxGlyphSize: Float = max(cropWidth, cropHeight) * 0.4f

    /**
     * Font size of [tp] in display units (i.e. how tall one em is drawn on screen), including
     * any CTM scaling. Falls back to `heightDir` / `fontSizeInPt` only when the matrix carries no
     * usable scale, and is clamped so one broken glyph cannot paint a full-page stripe.
     */
    fun glyphSize(tp: TextPosition): Float {
        val m = tp.textMatrix
        val emY = hypot(m.scaleY, m.shearX)
        val emX = hypot(m.scaleX, m.shearY)
        var size = when {
            emY.isFinite() && emY > 0.01f -> emY
            emX.isFinite() && emX > 0.01f -> emX
            // heightDir is the font's own "height" (≈0.7 em for most fonts) in device units.
            tp.heightDir.isFinite() && tp.heightDir > 0.01f -> tp.heightDir / 0.7f
            tp.fontSizeInPt.isFinite() && tp.fontSizeInPt > 0f -> tp.fontSizeInPt
            else -> 10f
        }
        if (!size.isFinite() || size <= 0f) size = 10f
        return size.coerceIn(0.5f, maxGlyphSize.coerceAtLeast(1f))
    }

    /** Normalized (0..1, top-left origin) box of [tp] drawn with font size [size]. */
    fun glyphRect(tp: TextPosition, size: Float): PdfRect {
        val m = tp.textMatrix
        val ox = if (m.translateX.isFinite()) m.translateX else 0f
        val oy = if (m.translateY.isFinite()) m.translateY else 0f

        // Text-space axes in device units: X runs along the text, Y is the glyph's "up".
        val axLength = hypot(m.scaleX, m.shearY)
        val ayLength = hypot(m.shearX, m.scaleY)
        val ax = if (axLength > 0f) m.scaleX / axLength else 1f
        val ay = if (axLength > 0f) m.shearY / axLength else 0f
        val ux = if (ayLength > 0f) m.shearX / ayLength else 0f
        val uy = if (ayLength > 0f) m.scaleY / ayLength else 1f

        val advance = tp.widthDirAdj.takeIf { it.isFinite() && it > 0f }
            ?: (axLength.takeIf { it.isFinite() && it > 0f } ?: size * 0.5f)
        val ascent = size * ASCENT_RATIO
        val descent = size * DESCENT_RATIO

        // Four corners of the glyph box, in page (device) space.
        val startUpX = ox + ux * ascent
        val startUpY = oy + uy * ascent
        val startDownX = ox - ux * descent
        val startDownY = oy - uy * descent
        val corners = floatArrayOf(
            startUpX, startUpY,
            startDownX, startDownY,
            startUpX + ax * advance, startUpY + ay * advance,
            startDownX + ax * advance, startDownY + ay * advance
        )

        var left = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        var i = 0
        while (i < corners.size) {
            val dx = corners[i]
            val dy = corners[i + 1]
            val x = displayX(dx, dy)
            val y = displayY(dx, dy)
            if (x < left) left = x
            if (x > right) right = x
            if (y < top) top = y
            if (y > bottom) bottom = y
            i += 2
        }
        return PdfRect(
            left.coerceIn(0f, width) / width,
            top.coerceIn(0f, height) / height,
            right.coerceIn(0f, width) / width,
            bottom.coerceIn(0f, height) / height
        )
    }

    /** Display x (0..width, from the left) of a page-space point. */
    private fun displayX(x: Float, y: Float): Float = when (rotation) {
        90 -> y
        180 -> cropWidth - x
        270 -> width - y
        else -> x
    }

    /** Display y (0..height, from the top) of a page-space point. */
    private fun displayY(x: Float, y: Float): Float = when (rotation) {
        90 -> x
        180 -> y
        270 -> height - x
        else -> cropHeight - y
    }

    private companion object {
        /**
         * Share of one em painted above / below the baseline. Korean and Latin glyphs keep their
         * ink inside roughly 0.85 em up and 0.15 em down; a little slack keeps the tallest
         * strokes from being clipped by the highlight.
         */
        const val ASCENT_RATIO = 0.88f
        const val DESCENT_RATIO = 0.22f
    }
}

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
            out.add(
                buildPageText(
                    positions,
                    width.coerceAtLeast(1f),
                    height.coerceAtLeast(1f),
                    rotation
                )
            )
        }
        return out
    }

    /** Pure builder, unit tested with a real Korean PDF. */
    fun buildPageText(
        positions: List<TextPosition>,
        pageWidth: Float,
        pageHeight: Float,
        rotation: Int = 0
    ): PdfPageText {
        val text = StringBuilder()
        val glyphs = ArrayList<PdfGlyph>()
        var line = 0
        var prevY = Float.NaN
        var prevRight = Float.NaN
        var prevSize = 0f
        var prevDir = Int.MIN_VALUE
        var pendingSpace = false

        val page = PdfPageFrame(pageWidth, pageHeight, rotation)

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
            // Reading order / word gaps stay in PDFBox's direction-adjusted space, where the
            // text always runs left to right whatever its rotation on the page.
            val x = tp.xDirAdj
            val y = tp.yDirAdj
            val dir = (tp.dir / 90f).roundToInt() and 3
            if (!x.isFinite() || !y.isFinite()) continue
            val size = page.glyphSize(tp)
            val newLine = !prevY.isNaN() &&
                (dir != prevDir || abs(y - prevY) > max(size, prevSize) * 0.6f)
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

            val rect = page.glyphRect(tp, size)
            val index = text.length
            // Keep NBSP-like spacing inside a run readable as a plain space.
            val cleaned = raw.map { if (isSpaceChar(it)) ' ' else it }.joinToString("")
            text.append(cleaned)
            glyphs.add(PdfGlyph(text = cleaned, textIndex = index, line = line, rect = rect))
            prevY = y
            prevSize = size
            prevDir = dir
            val advance = if (tp.widthDirAdj.isFinite() && tp.widthDirAdj > 0f) tp.widthDirAdj else 0f
            prevRight = if (prevRight.isNaN() || x > prevRight) x + advance else max(prevRight, x + advance)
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
