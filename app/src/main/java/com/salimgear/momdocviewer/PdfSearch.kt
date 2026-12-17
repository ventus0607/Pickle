package com.salimgear.momdocviewer

/**
 * Pure search helper over per-page texts (unit tested).
 * The viewer's new PDF search works on [PdfPageText] glyph positions in [PdfTextSearch];
 * this helper is kept for page-level text searches and compatibility tests.
 */
object PdfSearch {

    private val WHITESPACE = Regex("\\s+")

    /**
     * Returns the 0-based page indexes containing [query], in page order.
     * Matching ignores case and, as a fallback, whitespace (PDF text often breaks a word
     * across lines, e.g. "신청 서류" vs "신청서류").
     */
    fun findPages(pageTexts: List<String>, query: String): List<Int> {
        val plain = query.trim().lowercase()
        if (plain.isEmpty()) return emptyList()
        val compact = plain.replace(WHITESPACE, "")
        val result = ArrayList<Int>()
        for (i in pageTexts.indices) {
            val text = pageTexts[i].lowercase()
            if (text.contains(plain) || (compact.isNotEmpty() && text.replace(WHITESPACE, "").contains(compact))) {
                result.add(i)
            }
        }
        return result
    }

    /** Number of occurrences of [query] on one page text (case/whitespace tolerant). */
    fun countMatches(pageText: String, query: String): Int {
        val plain = query.trim().lowercase()
        if (plain.isEmpty()) return 0
        val text = pageText.lowercase()
        var count = countPlain(text, plain)
        if (count == 0) {
            val compact = plain.replace(WHITESPACE, "")
            if (compact.isNotEmpty()) count = countPlain(text.replace(WHITESPACE, ""), compact)
        }
        return count
    }

    private fun countPlain(text: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        var count = 0
        var from = 0
        while (true) {
            val idx = text.indexOf(needle, from)
            if (idx < 0) break
            count++
            from = idx + needle.length
        }
        return count
    }
}
