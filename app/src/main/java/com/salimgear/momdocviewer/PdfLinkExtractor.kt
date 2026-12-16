package com.salimgear.momdocviewer

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionURI
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import com.tom_roush.pdfbox.text.PDFTextStripper

data class DocLink(val url: String, val label: String)

object PdfLinkExtractor {

    private val URL_REGEX = Regex(
        """(?i)\b(?:https?://|www\.)[^\s<>"'`{}|\\^\[\]]+"""
    )

    /**
     * Returns pageIndex (0-based) -> list of links found on that page.
     * Links come from PDF link annotations (URI actions) and from URLs written in page text.
     * Failures are swallowed: the viewer still renders the PDF without link buttons.
     */
    fun extract(context: Context, uri: Uri): Map<Int, List<DocLink>> {
        val result = LinkedHashMap<Int, MutableList<DocLink>>()
        val seen = HashMap<Int, MutableSet<String>>()
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                PDDocument.load(input).use { doc ->
                    val pageCount = doc.numberOfPages
                    val stripper = PDFTextStripper()
                    for (i in 0 until pageCount) {
                        val list = result.getOrPut(i) { ArrayList() }
                        val pageSeen = seen.getOrPut(i) { HashSet() }

                        // 1) Link annotations with a URI action
                        try {
                            val page = doc.getPage(i)
                            val annotations = page.annotations
                            if (annotations != null) {
                                for (ann in annotations) {
                                    if (ann is PDAnnotationLink) {
                                        val action = ann.action
                                        if (action is PDActionURI) {
                                            val raw = action.uri
                                            if (!raw.isNullOrBlank()) {
                                                addLink(raw, list, pageSeen)
                                            }
                                        }
                                    }
                                }
                            }
                        } catch (_: Exception) {
                        }

                        // 2) URLs written in the page text
                        try {
                            stripper.startPage = i + 1
                            stripper.endPage = i + 1
                            val text = stripper.getText(doc)
                            for (match in URL_REGEX.findAll(text)) {
                                addLink(cleanTextUrl(match.value), list, pageSeen)
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // PDFBox could not parse this PDF; return what we gathered (likely empty).
        }
        return result
    }

    private fun addLink(rawUrl: String, out: MutableList<DocLink>, seen: MutableSet<String>) {
        val url = sanitizeUrl(rawUrl) ?: return
        val key = url.trimEnd('/').lowercase()
        if (seen.add(key)) {
            out.add(DocLink(url = url, label = displayLabel(url)))
        }
    }

    private fun cleanTextUrl(raw: String): String {
        var s = raw.trim()
        while (s.isNotEmpty() && s.last() in ".,;:!?)]}>'\"”’") {
            s = s.dropLast(1)
        }
        return s
    }

    private fun sanitizeUrl(raw: String): String? {
        var s = raw.trim()
        if (s.isEmpty()) return null
        if (s.startsWith("www.", ignoreCase = true)) {
            s = "https://$s"
        }
        val lower = s.lowercase()
        return when {
            lower.startsWith("http://") -> s
            lower.startsWith("https://") -> s
            lower.startsWith("mailto:") -> s
            lower.startsWith("tel:") -> s
            else -> null
        }
    }

    private fun displayLabel(url: String): String {
        val trimmed = url.removePrefix("https://").removePrefix("http://").trimEnd('/')
        return if (trimmed.length > 80) trimmed.take(77) + "…" else trimmed
    }
}
