package com.salimgear.momdocviewer

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper

/**
 * Extracts the text of each PDF page (0-based) with PDFBox so the viewer can search inside a
 * PDF and jump to the pages that contain the query. Failures are swallowed: the viewer still
 * works, search simply reports that there is no searchable text.
 */
object PdfTextExtractor {

    fun extractPages(context: Context, uri: Uri): List<String> {
        val pages = ArrayList<String>()
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                PDDocument.load(input).use { doc ->
                    val count = doc.numberOfPages
                    val stripper = PDFTextStripper()
                    for (i in 0 until count) {
                        val text = try {
                            stripper.startPage = i + 1
                            stripper.endPage = i + 1
                            stripper.getText(doc)
                        } catch (_: Exception) {
                            ""
                        }
                        pages.add(text ?: "")
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return pages
    }
}

/** Pure search helper over per-page texts (unit tested). */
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
