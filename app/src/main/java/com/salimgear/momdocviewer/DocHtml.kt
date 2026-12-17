package com.salimgear.momdocviewer

/**
 * Shared large-print HTML page builder used by both the HWPX (XML zip) viewer and the
 * HWP 5.0 (OLE2 binary) viewer. The page is rendered inside a WebView that allows
 * two-finger pinch zoom (see the viewport meta tag below).
 */
object DocHtml {

    private val URL_IN_TEXT = Regex("""(?i)\b(?:https?://|www\.)[^\s<>"'`{}\[\]|\\^]+""")

    fun build(displayName: String, bodyHtml: String, links: List<DocLink>): String {
        val sb = StringBuilder()
        sb.append("<!DOCTYPE html>\n<html lang=\"ko\">\n<head>\n")
        sb.append("<meta charset=\"utf-8\">\n")
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, minimum-scale=0.5, maximum-scale=5.0, user-scalable=yes\">\n")
        sb.append("<style>\n")
        sb.append(
            """
            html, body { margin:0; padding:0; background:#FFFFFF; color:#111111; }
            body { font-family: "Noto Sans KR", "Malgun Gothic", "Apple SD Gothic Neo", sans-serif;
                   font-size: 22px; line-height: 1.75; word-break: keep-all; overflow-wrap: break-word; }
            .wrap { padding: 18px 16px 44px 16px; }
            .docname { font-size: 16px; color: #4A5058; border-bottom: 2px solid #C8CDD5;
                       padding-bottom: 10px; margin-bottom: 16px; }
            .quicklinks { background: #E8F0FE; border: 3px solid #0B57D0; border-radius: 18px;
                          padding: 14px 12px 10px 12px; margin: 0 0 22px 0; }
            .ql-title { font-size: 20px; font-weight: 700; color: #073E99; margin: 0 4px 8px 4px; }
            a.qlink { display: block; background: #0B57D0; color: #FFFFFF !important; text-decoration: none;
                      font-weight: 700; font-size: 20px; line-height: 1.45; padding: 15px 16px;
                      border-radius: 14px; margin: 9px 0; box-sizing: border-box; }
            a.inlink { color: #0B57D0 !important; text-decoration: underline; font-weight: 700; }
            p { margin: 0 0 0.7em 0; min-height: 1.15em; }
            p.cp { margin: 0 0 0.35em 0; min-height: 1.1em; }
            table { border-collapse: collapse; width: 100%; margin: 10px 0 18px 0;
                    font-size: 0.9em; line-height: 1.55; }
            td, th { border: 1.5px solid #444444; padding: 8px 10px; vertical-align: top; }
            hr.pagebreak { border: none; border-top: 2px dashed #9AA1AC; margin: 26px 0; }
            """.trimIndent()
        )
        sb.append("\n</style>\n</head>\n<body>\n<div class=\"wrap\">\n")
        sb.append("<div class=\"docname\">📄 ").append(escapeHtml(displayName)).append("</div>\n")

        val uniqueLinks = ArrayList<DocLink>()
        val seen = HashSet<String>()
        for (link in links) {
            val key = link.url.trimEnd('/').lowercase()
            if (seen.add(key)) uniqueLinks.add(link)
        }
        if (uniqueLinks.isNotEmpty()) {
            sb.append("<div class=\"quicklinks\">\n")
            sb.append("<div class=\"ql-title\">🔗 문서 속 링크 바로가기 (누르면 열려요)</div>\n")
            for (link in uniqueLinks) {
                val label = link.label.ifBlank { displayLabel(link.url) }
                sb.append("<a class=\"qlink\" href=\"")
                    .append(escapeAttr(link.url))
                    .append("\">🔗 ")
                    .append(escapeHtml(label))
                    .append("</a>\n")
            }
            sb.append("</div>\n")
        }

        sb.append("<div class=\"content\">\n")
        if (bodyHtml.isBlank()) {
            sb.append("<p>문서 내용이 없어요.</p>\n")
        } else {
            sb.append(bodyHtml)
        }
        sb.append("\n</div>\n</div>\n</body>\n</html>")
        return sb.toString()
    }

    fun sanitizeUrl(raw: String?): String? {
        var s = raw?.trim() ?: return null
        if (s.isEmpty()) return null
        // Strip surrounding quotes/brackets occasionally found in field parameters
        s = s.trim('"', '\'', '<', '>')
        if (s.startsWith("www.", ignoreCase = true)) s = "https://$s"
        val lower = s.lowercase()
        return when {
            lower.startsWith("https://") -> s
            lower.startsWith("http://") -> s
            lower.startsWith("mailto:") -> s
            lower.startsWith("tel:") -> s
            else -> null
        }
    }

    fun displayLabel(url: String): String {
        val trimmed = url.removePrefix("https://").removePrefix("http://").trimEnd('/')
        return if (trimmed.length > 70) trimmed.take(67) + "…" else trimmed
    }

    /** Extracts URLs written as plain text (e.g. inside a paragraph) and strips trailing punctuation. */
    fun findUrlsInText(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<String>()
        for (m in URL_IN_TEXT.findAll(text)) {
            var s = m.value.trim()
            while (s.isNotEmpty() && s.last() in ".,;:!?)]}>'\"”’·") s = s.dropLast(1)
            if (sanitizeUrl(s) != null) out.add(s)
        }
        return out
    }

    fun escapeHtml(text: String): String {
        val sb = StringBuilder(text.length + 16)
        for (ch in text) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun escapeAttr(text: String): String = escapeHtml(text)

    fun stripTags(html: String): String {
        return html.replace(Regex("<[^>]*>"), " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
