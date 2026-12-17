package com.salimgear.momdocviewer

/**
 * Re-applies saved 형광펜 marks to the document HTML.
 *
 * The viewer's HTML is generated fresh for every opening, so highlights are stored as
 * *the text that was highlighted* plus which appearance of it (the 1st, 2nd … "김대표"), and this
 * object re-wraps those exact runs in `<mark>` when the page is rebuilt. Marks never cross a tag
 * boundary, so the HTML stays valid even for documents with mixed bold/colour runs.
 *
 * Pure JVM code, unit tested in [HtmlHighlighterTest].
 */
object HtmlHighlighter {

    private data class Segment(val start: Int, val end: Int)

    fun apply(html: String, records: List<HighlightRecord>): String {
        if (records.isEmpty() || html.isEmpty()) return html
        val segments = textSegments(html)
        if (segments.isEmpty()) return html

        val marks = ArrayList<Mark>()
        for (record in records) {
            if (record.snippet.isBlank()) continue
            findRange(html, segments, record)?.let { marks.add(it) }
        }
        if (marks.isEmpty()) return html

        // Keep the longest non-overlapping set, then emit in document order.
        val kept = ArrayList<Mark>()
        for (mark in marks.sortedWith(compareBy({ it.start }, { -(it.end - it.start) }))) {
            if (kept.any { mark.start < it.end && it.start < mark.end }) continue
            kept.add(mark)
        }
        if (kept.isEmpty()) return html
        kept.sortBy { it.start }

        val sb = StringBuilder(html.length + kept.size * 48)
        var cursor = 0
        for (mark in kept) {
            sb.append(html, cursor, mark.start)
            sb.append("<mark class=\"hl\" style=\"background:").append(mark.color).append("\">")
            sb.append(html, mark.start, mark.end)
            sb.append("</mark>")
            cursor = mark.end
        }
        if (cursor < html.length) sb.append(html, cursor, html.length)
        return sb.toString()
    }

    private data class Mark(val start: Int, val end: Int, val color: String)

    private fun findRange(
        html: String,
        segments: List<Segment>,
        record: HighlightRecord
    ): Mark? {
        val candidates = linkedSetOf(record.snippet, DocHtml.escapeHtml(record.snippet))
        var seen = 0
        for (segment in segments) {
            val text = html.substring(segment.start, segment.end)
            val candidate = candidates.firstOrNull { it.isNotEmpty() && text.contains(it) } ?: continue
            var index = text.indexOf(candidate)
            while (index >= 0) {
                seen++
                if (seen == record.occurrence) {
                    return Mark(segment.start + index, segment.start + index + candidate.length, record.color)
                }
                index = text.indexOf(candidate, index + candidate.length)
            }
        }
        return null
    }

    /** Text ranges outside tags, skipping `<style>` / `<script>` bodies. */
    private fun textSegments(html: String): List<Segment> {
        val out = ArrayList<Segment>()
        var i = 0
        var segStart = -1
        val length = html.length
        while (i < length) {
            val c = html[i]
            if (c == '<') {
                if (segStart >= 0) {
                    out.add(Segment(segStart, i))
                    segStart = -1
                }
                val tagEnd = findTagEnd(html, i)
                if (tagEnd < 0) break
                val raw = html.substring(i + 1, tagEnd).trim()
                val name = raw.removePrefix("/").trimStart().substringBefore(' ')
                    .substringBefore('>').lowercase()
                if ((name == "style" || name == "script") && !raw.startsWith("/")) {
                    val close = html.indexOf("</$name", tagEnd, ignoreCase = true)
                    if (close < 0) break
                    val closeEnd = findTagEnd(html, close)
                    i = if (closeEnd < 0) length else closeEnd + 1
                    continue
                }
                i = tagEnd + 1
                continue
            }
            if (segStart < 0) segStart = i
            i++
        }
        if (segStart in 0 until length) out.add(Segment(segStart, length))
        return out
    }

    private fun findTagEnd(html: String, from: Int): Int {
        var i = from + 1
        var quote: Char? = null
        while (i < html.length) {
            val c = html[i]
            if (quote != null) {
                if (c == quote) quote = null
            } else when (c) {
                '"', '\'' -> quote = c
                '>' -> return i
            }
            i++
        }
        return -1
    }
}
