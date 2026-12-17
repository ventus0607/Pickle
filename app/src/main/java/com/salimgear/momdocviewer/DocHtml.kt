package com.salimgear.momdocviewer

import java.util.Locale

/**
 * Shared A4-page HTML builder used by both the HWPX (XML zip) viewer and the HWP 5.0
 * (OLE2 binary) viewer.
 *
 * v1.2 layout:
 *  - The document is rendered as a white A4 sheet (794px wide at 96dpi = 210mm) floating on a
 *    light gray background, with the page margins taken from the document itself when known.
 *  - The WebView is set to a fixed 830px layout viewport, so with
 *    `useWideViewPort + loadWithOverviewMode` the initial view is zoomed out just enough to
 *    show the whole A4 width on screen (~42-47% on a phone). Pinch zoom / double tap still work.
 *  - Formatting fidelity: paragraph alignment / line spacing / margins, character size, colour,
 *    bold, italic, underline, strike-through, table column widths / cell spans / cell background
 *    colours / borders and inline images are rendered from the document's own style tables.
 *  - Links are only rendered inline where they appear in the document text (blue underlined
 *    anchors). There is no separate quick-link box and no duplicate file-name header.
 */
object DocHtml {

    const val DEFAULT_FONT_PT = 10f
    const val PAGE_WIDTH_PX = 794
    const val PAGE_MIN_HEIGHT_PX = 1123
    const val SHEET_SIDE_MARGIN_PX = 18
    val VIEWPORT_WIDTH = PAGE_WIDTH_PX + SHEET_SIDE_MARGIN_PX * 2 // 830

    /** Inline character formatting taken from the document's CharShape / charPr definitions. */
    data class CharStyle(
        val fontSizePt: Float = DEFAULT_FONT_PT,
        val color: String? = null,      // "#RRGGBB"; null / #000000 means default black
        val bold: Boolean = false,
        val italic: Boolean = false,
        val underline: Boolean = false,
        val strike: Boolean = false,
        val background: String? = null  // "#RRGGBB" highlight colour, null when none
    ) {
        fun css(): String {
            val sb = StringBuilder()
            if (kotlin.math.abs(fontSizePt - DEFAULT_FONT_PT) > 0.05f && fontSizePt > 0f) {
                sb.append("font-size:").append(formatPt(fontSizePt)).append(';')
            }
            if (color != null && !color.equals("#000000", true)) {
                sb.append("color:").append(color).append(';')
            }
            if (bold) sb.append("font-weight:700;")
            if (italic) sb.append("font-style:italic;")
            if (underline || strike) {
                sb.append("text-decoration:")
                if (underline) sb.append("underline")
                if (underline && strike) sb.append(' ')
                if (strike) sb.append("line-through")
                sb.append(';')
            }
            if (background != null && !background.equals("#FFFFFF", true)) {
                sb.append("background-color:").append(background).append(';')
            }
            return sb.toString()
        }

        fun isDefault(): Boolean = css().isEmpty()
    }

    /** Paragraph formatting from ParaShape / paraPr. */
    data class ParaStyle(
        val align: String? = null,        // "left", "center", "right", "justify"
        val lineHeight: String? = null,   // e.g. "160%" or "18px"
        val marginTopPx: Float = 0f,
        val marginBottomPx: Float = 0f,
        val leftMarginPx: Float = 0f,
        val indentPx: Float = 0f
    ) {
        fun css(): String {
            val sb = StringBuilder()
            if (align != null && align != "left") sb.append("text-align:").append(align).append(';')
            if (lineHeight != null) sb.append("line-height:").append(lineHeight).append(';')
            if (marginTopPx > 0.4f) sb.append("margin-top:").append(px(marginTopPx)).append(';')
            if (marginBottomPx > 0.4f) sb.append("margin-bottom:").append(px(marginBottomPx)).append(';')
            if (leftMarginPx > 0.4f) sb.append("padding-left:").append(px(leftMarginPx)).append(';')
            if (kotlin.math.abs(indentPx) > 0.4f) sb.append("text-indent:").append(px(indentPx)).append(';')
            return sb.toString()
        }
    }

    data class PageMargins(
        val leftPx: Float,
        val rightPx: Float,
        val topPx: Float,
        val bottomPx: Float
    ) {
        companion object {
            val DEFAULT = PageMargins(56f, 56f, 56f, 64f)

            /** Converts HWP HWPUNIT margins (1/7200 inch) into CSS px (1/75 px). */
            fun fromHwpUnit(left: Long, right: Long, top: Long, bottom: Long): PageMargins? {
                if (left <= 0 && right <= 0 && top <= 0 && bottom <= 0) return null
                fun clamp(v: Float): Float = v.coerceIn(16f, 150f)
                return PageMargins(
                    clamp(left / 75f),
                    clamp(right / 75f),
                    clamp(top / 75f),
                    clamp(bottom / 75f)
                )
            }
        }
    }

    sealed class Piece {
        data class Text(
            val text: String,
            val style: CharStyle = CharStyle(),
            val href: String? = null
        ) : Piece()

        object Break : Piece()

        /** Pre-built HTML (image tag, nested text box, ...). */
        data class Raw(val html: String) : Piece()
    }

    // ---------------------------------------------------------------------------------------
    // Page template
    // ---------------------------------------------------------------------------------------

    private val CSS = """
html, body { margin:0; padding:0; }
html { background:#E7EAEE; }
body { background:#E7EAEE; font-family: "Noto Sans KR", "Noto Sans CJK KR", "Malgun Gothic", "Apple SD Gothic Neo", sans-serif;
       font-size: 10pt; line-height: 1.6; color:#111111; -webkit-text-size-adjust: 100%; }
.doc { width: 100%; }
.sheet { width: 794px; min-height: 1123px; box-sizing: border-box; margin: 18px auto 26px auto;
         background:#FFFFFF; box-shadow: 0 2px 10px rgba(0,0,0,0.22); padding: 56px 56px 64px 56px; }
p { margin:0; padding:0; white-space: pre-wrap; word-break: keep-all; overflow-wrap: anywhere;
    line-height: 1.6; min-height: 1em; }
p.cp { margin:0; }
.blank { height: 1px; }
.box { margin: 4px 0 6px 0; }
a.inlink { color:#0B57D0 !important; text-decoration: underline; -webkit-text-decoration: underline; }
table { border-collapse: collapse; width: 100%; table-layout: auto; margin: 4px 0 10px 0; }
table.fixed { table-layout: fixed; }
td, th { border: 1px solid #444444; padding: 3px 5px 3px 5px; vertical-align: middle;
         white-space: normal; word-break: break-word; overflow-wrap: anywhere; }
td p, td th { word-break: break-word; overflow-wrap: anywhere; }
td p { min-height: 0; }
img.pic { max-width: 100%; height: auto; vertical-align: middle; }
img.emf { display: inline-block; }
/* 스프레드시트(엑셀·CSV) */
.sheet-wrap { width:100%; overflow-x:auto; -webkit-overflow-scrolling: touch; }
table.sheet { border-collapse: collapse; width:auto; min-width:100%; margin:6px 0 12px 0; font-size:10pt; }
table.sheet td, table.sheet th { border:1px solid #9AA1AA; padding:4px 6px; vertical-align:middle;
         white-space:normal; word-break:break-word; overflow-wrap:anywhere; line-height:1.35; }
table.sheet td.n { text-align:right; }
table.sheet td.b { font-weight:700; }
table.sheet td p { min-height:0; }
.sheet-title { font-size:13pt; margin:0 0 4px 0; }
.sheet-meta { font-size:9pt; margin:0 0 8px 0; }
.sheet-index { font-size:9.5pt; line-height:1.7; margin:0 0 14px 0; }
.sheet-warn { margin:12px 0 0 0; padding:8px 10px; border-radius:6px; font-size:9.5pt; }
/* 워드 표 */
table.docx { border-collapse: collapse; width:100%; margin:6px 0 12px 0; }
table.docx td { border:1px solid #8C939C; padding:4px 6px; vertical-align:top; }
/* 텍스트 문서 */
.txt { white-space: pre-wrap; word-break: break-word; overflow-wrap: anywhere;
       font-family: "D2Coding", "Nanum Gothic Coding", "Noto Sans Mono CJK KR", monospace;
       font-size:10.5pt; line-height:1.65; }
/* 형광펜 */
mark.hl { padding:0; color:#111111; }
/* v1.7: 본문 꾹 눌러 글자 선택·복사 */
html, body { -webkit-user-select: text; user-select: text; }
body { position: relative; }
/* v1.7: 문서 내 찾기 표시 (전체 노랑, 현재 결과 주황) */
mark.sb-hit { background: rgba(255,235,59,0.55); color: inherit; padding:0; border-radius:2px; }
mark.sb-hit.sb-cur { background: rgba(255,167,38,0.65); }
/* v1.7: 펜 그리기 레이어 (펜 모드일 때만 손가락을 받음) */
#sb-pen-layer { position: absolute; left:0; top:0; z-index: 9999; display: none; touch-action: none; }
#sb-pen-layer.on { display: block; }
#sb-pen-layer svg { position: absolute; left:0; top:0; overflow: visible; }
#sb-pen-layer polyline { fill: none; stroke-linecap: round; stroke-linejoin: round; }
""".trimIndent()

    fun build(
        bodyHtml: String,
        margins: PageMargins = PageMargins.DEFAULT,
        theme: DocTheme = DocTheme.NORMAL,
        extraCss: String = ""
    ): String {
        val sb = StringBuilder(bodyHtml.length + CSS.length + 1200)
        sb.append("<!DOCTYPE html>\n<html lang=\"ko\">\n<head>\n")
        sb.append("<meta charset=\"utf-8\">\n")
        sb.append("<meta name=\"viewport\" content=\"width=").append(VIEWPORT_WIDTH)
            .append(", minimum-scale=0.1, maximum-scale=5.0, user-scalable=yes\">\n")
        sb.append("<style>\n").append(CSS).append('\n')
        if (theme != DocTheme.NORMAL) sb.append(theme.overlayCss()).append('\n')
        if (extraCss.isNotBlank()) sb.append(extraCss).append('\n')
        sb.append("</style>\n</head>\n<body>\n<div class=\"doc\">\n")

        val padStyle = "padding:" + px(margins.topPx) + " " + px(margins.rightPx) + " " +
            px(margins.bottomPx) + " " + px(margins.leftPx) + ";"
        val pages = splitPageBreaks(bodyHtml)
        for (page in pages) {
            sb.append("<div class=\"sheet\" style=\"").append(padStyle).append("\">\n")
            sb.append(page)
            sb.append("\n</div>\n")
        }
        sb.append("</div>\n</body>\n</html>")
        return sb.toString()
    }

    /**
     * Appends [css] to an already built page (used to repaint HWP/HWPX documents for the
     * reading theme without rebuilding the whole document HTML).
     */
    fun applyOverlay(html: String, css: String): String {
        if (css.isBlank() || html.isEmpty()) return html
        val block = "<style id=\"overlay\">\n" + css + "\n</style>"
        val head = html.indexOf("</head>", ignoreCase = true)
        return if (head >= 0) {
            html.substring(0, head) + block + "\n" + html.substring(head)
        } else {
            block + html
        }
    }

    private fun splitPageBreaks(bodyHtml: String): List<String> {        if (!bodyHtml.contains("class=\"pagebreak\"")) return listOf(bodyHtml)
        val out = ArrayList<String>()
        for (part in bodyHtml.split(Regex("<hr[^>]*class=\"pagebreak\"[^>]*>", RegexOption.IGNORE_CASE))) {
            val trimmed = part.trim('\n')
            if (trimmed.isNotBlank() || out.isEmpty()) out.add(trimmed)
        }
        if (out.isEmpty()) out.add(bodyHtml)
        return out
    }

    // ---------------------------------------------------------------------------------------
    // Paragraph / run rendering
    // ---------------------------------------------------------------------------------------

    fun renderParagraph(pieces: List<Piece>, para: ParaStyle = ParaStyle(), inCell: Boolean = false): String {
        val style = para.css()
        val cls = if (inCell) " class=\"cp\"" else ""
        val css = if (style.isEmpty()) "" else " style=\"$style\""
        val inner = renderPieces(pieces)
        return if (inner.isEmpty()) {
            "<p$cls$css>&nbsp;</p>\n"
        } else {
            "<p$cls$css>$inner</p>\n"
        }
    }

    /** Merges adjacent text runs that share the same formatting and link target. */
    fun mergePieces(pieces: List<Piece>): List<Piece> {
        val out = ArrayList<Piece>(pieces.size)
        var i = 0
        while (i < pieces.size) {
            val p = pieces[i]
            if (p is Piece.Text) {
                val sb = StringBuilder(p.text)
                var j = i + 1
                while (j < pieces.size) {
                    val q = pieces[j]
                    if (q is Piece.Text && q.style == p.style && q.href == p.href) {
                        sb.append(q.text)
                        j++
                    } else {
                        break
                    }
                }
                out.add(Piece.Text(sb.toString(), p.style, p.href))
                i = j
            } else {
                out.add(p)
                i++
            }
        }
        return out
    }

    fun renderPieces(pieces: List<Piece>): String {
        val sb = StringBuilder()
        for (p in mergePieces(pieces)) {
            when (p) {
                is Piece.Text -> sb.append(renderTextPiece(p))
                is Piece.Break -> sb.append("<br>")
                is Piece.Raw -> sb.append(p.html)
            }
        }
        return sb.toString()
    }

    private fun renderTextPiece(p: Piece.Text): String {
        val text = p.text
        if (text.isEmpty()) return ""
        val open: String
        val close: String
        if (p.style.isDefault()) {
            open = ""
            close = ""
        } else {
            open = "<span style=\"" + p.style.css() + "\">"
            close = "</span>"
        }
        val body: String = if (p.href != null) {
            val url = sanitizeUrl(p.href) ?: p.href
            "<a class=\"inlink\" href=\"" + escapeAttr(url) + "\">" + escapeHtml(text) + "</a>"
        } else {
            linkify(text).html
        }
        return open + body + close
    }

    // ---------------------------------------------------------------------------------------
    // Inline URL linkification
    // ---------------------------------------------------------------------------------------

    private val URL_IN_TEXT = Regex("""(?i)(?<![A-Za-z0-9@._/\-])(?:https?://|www\.)[^\s<>"'`{}\[\]|\\^]+""")
    private const val TRAILING_PUNCT = ".,;:!?)]}>'\"”’·…"

    class Linkified(val html: String, val urls: List<String>)

    /**
     * Escapes [raw] and turns every URL written in it into a blue underlined inline anchor.
     * `www.example.com` (no scheme) is linked to `https://www.example.com` while the visible
     * text stays exactly as written.
     */
    fun linkify(raw: String): Linkified {
        if (raw.isEmpty()) return Linkified("", emptyList())
        if (!raw.contains("http", true) && !raw.contains("www.", true)) {
            return Linkified(escapeHtml(raw), emptyList())
        }
        val out = StringBuilder(raw.length + 32)
        val urls = ArrayList<String>()
        var last = 0
        for (m in URL_IN_TEXT.findAll(raw)) {
            var matched = m.value
            var end = m.range.last + 1
            while (matched.isNotEmpty() && matched.last() in TRAILING_PUNCT) {
                if (matched.last() == ')' && matched.count { it == '(' } >= matched.count { it == ')' }) break
                matched = matched.dropLast(1)
                end--
            }
            if (matched.isEmpty()) continue
            val url = sanitizeUrl(matched) ?: continue
            if (m.range.first < last) continue
            out.append(escapeHtml(raw.substring(last, m.range.first)))
            out.append("<a class=\"inlink\" href=\"").append(escapeAttr(url)).append("\">")
                .append(escapeHtml(matched)).append("</a>")
            urls.add(url)
            last = end
        }
        out.append(escapeHtml(raw.substring(last)))
        return Linkified(out.toString(), urls)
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
            while (s.isNotEmpty() && s.last() in TRAILING_PUNCT) s = s.dropLast(1)
            if (sanitizeUrl(s) != null) out.add(s)
        }
        return out
    }

    // ---------------------------------------------------------------------------------------
    // Utilities
    // ---------------------------------------------------------------------------------------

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

    fun px(value: Float): String {
        val rounded = Math.round(value * 10f) / 10f
        return if (rounded == rounded.toInt().toFloat()) "${rounded.toInt()}px" else "${rounded}px"
    }

    fun formatPt(pt: Float): String {
        val rounded = Math.round(pt * 10f) / 10f
        return if (rounded == rounded.toInt().toFloat()) "${rounded.toInt()}pt" else String.format(Locale.US, "%.1fpt", rounded)
    }

    /** Pure-Kotlin Base64 encoder (android.util.Base64 is not available on API 24 and JVM tests). */
    fun base64(data: ByteArray): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val sb = StringBuilder(((data.size + 2) / 3) * 4)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 0xFF
            val has1 = i + 1 < data.size
            val has2 = i + 2 < data.size
            val b1 = if (has1) data[i + 1].toInt() and 0xFF else 0
            val b2 = if (has2) data[i + 2].toInt() and 0xFF else 0
            val n = (b0 shl 16) or (b1 shl 8) or b2
            sb.append(chars[(n shr 18) and 63])
            sb.append(chars[(n shr 12) and 63])
            sb.append(if (has1) chars[(n shr 6) and 63] else '=')
            sb.append(if (has2) chars[n and 63] else '=')
            i += 3
        }
        return sb.toString()
    }

    fun hexColor(r: Int, g: Int, b: Int): String =
        String.format(Locale.US, "#%02X%02X%02X", r and 0xFF, g and 0xFF, b and 0xFF)
}
