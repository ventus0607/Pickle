package com.salimgear.momdocviewer

import kr.dogfoot.hwplib.`object`.HWPFile
import kr.dogfoot.hwplib.`object`.bodytext.control.ControlField
import kr.dogfoot.hwplib.`object`.bodytext.control.ControlTable
import kr.dogfoot.hwplib.`object`.bodytext.control.ControlType
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.ControlArc
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.ControlCurve
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.ControlEllipse
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.ControlPolygon
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.ControlRectangle
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.GsoControl
import kr.dogfoot.hwplib.`object`.bodytext.control.gso.textbox.TextBox
import kr.dogfoot.hwplib.`object`.bodytext.paragraph.Paragraph
import kr.dogfoot.hwplib.`object`.bodytext.paragraph.text.HWPChar
import kr.dogfoot.hwplib.`object`.bodytext.paragraph.text.HWPCharControlChar
import kr.dogfoot.hwplib.`object`.bodytext.paragraph.text.HWPCharControlExtend
import kr.dogfoot.hwplib.`object`.bodytext.paragraph.text.HWPCharControlInline
import kr.dogfoot.hwplib.`object`.bodytext.paragraph.text.HWPCharNormal
import kr.dogfoot.hwplib.reader.HWPReader
import java.io.InputStream

/**
 * Reads a HWP 5.0 binary document (.hwp, OLE2 compound file) using hwplib and converts its
 * body text, tables and hyperlinks into the same large-print HTML page as [HwpxParser].
 *
 * Pure JVM/Kotlin (no Android framework classes) so it can be unit tested on the host JVM.
 *
 * HWP 5.0 model used here:
 *  - Each paragraph owns a list of [HWPChar] (text/control chars) and a matching control list.
 *    Every extend control char (code 2/3/11/...) corresponds, in order, to one entry of the
 *    paragraph's control list. A hyperlink is a FIELD_HYPERLINK control (`%hlk`) whose command
 *    string looks like `https\://example.com/path;1;0;0;` (URL escaped with backslash, then
 *    the link kind `1` for web/file or `0` for an internal bookmark `?name;0;0;0;`).
 *  - The hyperlink body text is wrapped by an extend char `isHyperlinkStart` and an inline
 *    control char `isHyperlinkEnd`.
 *  - A table is a ControlTable placed at an extend char (control char code 11); its cells own
 *    their own paragraph lists (which can contain nested links/controls).
 */
object HwpParser {

    enum class UnsupportedKind { PASSWORD, NOT_HWP }

    class UnsupportedHwpException(
        val kind: UnsupportedKind,
        cause: Throwable? = null
    ) : Exception(kind.name, cause)

    data class Result(val html: String, val links: List<DocLink>, val hasContent: Boolean)

    fun parse(input: InputStream, displayName: String): Result {
        val hwp: HWPFile = try {
            HWPReader.fromInputStream(input)
        } catch (t: Throwable) {
            throw UnsupportedHwpException(UnsupportedKind.NOT_HWP, t)
        } ?: throw UnsupportedHwpException(UnsupportedKind.NOT_HWP)

        val header = hwp.getFileHeader()
        if (header != null && header.hasPassword()) {
            throw UnsupportedHwpException(UnsupportedKind.PASSWORD)
        }

        val writer = HwpHtmlWriter()
        try {
            val bodyText = hwp.getBodyText()
            if (bodyText != null) {
                for (section in bodyText.getSectionList()) {
                    val count = section.getParagraphCount()
                    for (i in 0 until count) {
                        renderParagraph(section.getParagraph(i), writer)
                    }
                }
            }
        } catch (t: Throwable) {
            throw UnsupportedHwpException(UnsupportedKind.NOT_HWP, t)
        }

        val bodyHtml = writer.body.toString()
        val html = DocHtml.build(displayName, bodyHtml, writer.links)
        val hasContent = writer.hasText || bodyHtml.contains("<table") || writer.links.isNotEmpty()
        return Result(html = html, links = writer.links, hasContent = hasContent)
    }

    private fun renderParagraph(paragraph: Paragraph, out: HwpHtmlWriter, inCell: Boolean = false) {
        out.beginParagraph(inCell)
        val controls = try {
            paragraph.getControlList()
        } catch (_: Throwable) {
            null
        }
        var controlIndex = 0
        var renderedTablesFromControlList = false
        val text = try {
            paragraph.getText()
        } catch (_: Throwable) {
            null
        }
        if (text != null) {
            for (ch in text.getCharList()) {
                when (ch) {
                    is HWPCharNormal -> {
                        val s = try { ch.getCh() } catch (_: Throwable) { "" }
                        if (s.isNotEmpty()) out.text(s)
                    }
                    is HWPCharControlChar -> {
                        when (ch.getCode()) {
                            9 -> out.markup("&nbsp;&nbsp;&nbsp;&nbsp;") // tab
                            10 -> out.markup("<br>")                     // line break
                            else -> { /* 13 = paragraph break, others are invisible */ }
                        }
                    }
                    is HWPCharControlExtend -> {
                        val control = if (controls != null && controlIndex < controls.size) controls[controlIndex] else null
                        controlIndex++
                        if (control is ControlField && isHyperlinkField(control, ch)) {
                            val url = hyperlinkUrlFromCommand(
                                try { control.getHeader().getCommand()?.toUTF16LEString() } catch (_: Throwable) { null }
                            )
                            if (url != null) out.beginHyperlink(url)
                        } else if (control is ControlTable) {
                            out.suspendParagraphForBlock()
                            renderTable(control, out)
                            renderedTablesFromControlList = true
                        } else if (control is GsoControl) {
                            out.suspendParagraphForBlock()
                            renderGsoTextBox(control, out)
                        }
                    }
                    is HWPCharControlInline -> {
                        if (ch.isHyperlinkEnd()) out.endHyperlink()
                    }
                }
            }
        }
        out.endParagraph()

        // Rare fallback: a table control that had no matching extend char in the text stream.
        if (!renderedTablesFromControlList && controls != null && controls.isNotEmpty()) {
            for (c in controls) {
                if (c is ControlTable) {
                    out.suspendParagraphForBlock()
                    renderTable(c, out)
                }
            }
        }
    }

    private fun isHyperlinkField(control: ControlField, extendChar: HWPCharControlExtend): Boolean {
        val ctrlId = try { control.getHeader().getCtrlId() } catch (_: Throwable) { 0L }
        if (ctrlId == ControlType.FIELD_HYPERLINK.getCtrlId()) return true
        return try { extendChar.isHyperlinkStart() } catch (_: Throwable) { false }
    }

    private fun renderTable(table: ControlTable, out: HwpHtmlWriter) {
        out.markup("<table>")
        val rows = try { table.getRowList() } catch (_: Throwable) { null }
        if (rows != null) {
            for (row in rows) {
                out.markup("<tr>")
                val cells = try { row.getCellList() } catch (_: Throwable) { null } ?: continue
                for (cell in cells) {
                    val attrs = StringBuilder()
                    try {
                        val lh = cell.getListHeader()
                        if (lh.getColSpan() > 1) attrs.append(" colspan=\"").append(lh.getColSpan()).append("\"")
                        if (lh.getRowSpan() > 1) attrs.append(" rowspan=\"").append(lh.getRowSpan()).append("\"")
                    } catch (_: Throwable) {
                    }
                    out.markup("<td$attrs>")
                    try {
                        val list = cell.getParagraphList()
                        val count = list.getParagraphCount()
                        for (i in 0 until count) {
                            renderParagraph(list.getParagraph(i), out, inCell = true)
                        }
                    } catch (_: Throwable) {
                    }
                    out.markup("</td>")
                }
                out.markup("</tr>")
            }
        }
        out.markup("</table>\n")
    }

    private fun renderGsoTextBox(gso: GsoControl, out: HwpHtmlWriter) {
        val textBox: TextBox? = try {
            when (gso) {
                is ControlRectangle -> gso.getTextBox()
                is ControlEllipse -> gso.getTextBox()
                is ControlPolygon -> gso.getTextBox()
                is ControlArc -> gso.getTextBox()
                is ControlCurve -> gso.getTextBox()
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
        val list = try { textBox?.getParagraphList() } catch (_: Throwable) { null } ?: return
        val count = try { list.getParagraphCount() } catch (_: Throwable) { 0 }
        if (count <= 0) return
        out.markup("<div class=\"box\">\n")
        for (i in 0 until count) {
            renderParagraph(list.getParagraph(i), out)
        }
        out.markup("</div>\n")
    }

    /**
     * Parses the HWP hyperlink field command into a clickable URL.
     * Format: `<address with \\: \\; \\# \\\\ escapes>;<kind>;0;0;`
     *  - kind `1` (or absent): web / mail / external address
     *  - kind `0` and address starting with `?`: internal bookmark (not a URL) -> null
     */
    internal fun hyperlinkUrlFromCommand(command: String?): String? {
        if (command.isNullOrEmpty()) return null
        val address = StringBuilder()
        var kind: String? = null
        var i = 0
        while (i < command.length) {
            val c = command[i]
            if (c == '\\' && i + 1 < command.length) {
                address.append(command[i + 1])
                i += 2
                continue
            }
            if (c == ';') {
                kind = command.substring(i + 1).split(';').firstOrNull()
                break
            }
            address.append(c)
            i++
        }
        val raw = address.toString().trim()
        if (raw.isEmpty()) return null
        if (raw.startsWith("?")) return null
        if (kind == "0") return null
        return DocHtml.sanitizeUrl(raw)
    }

    private class LinkCapture(val url: String) {
        val label = StringBuilder()
    }

    private class HwpHtmlWriter {
        val body = StringBuilder()
        val links = ArrayList<DocLink>()
        private val linkSeen = HashSet<String>()
        private val linkStack = ArrayDeque<LinkCapture>()
        private var plainText = StringBuilder()
        private var inCellParagraph = false
        private var paragraphOpen = false
        var hasText = false
            private set

        fun beginParagraph(inCell: Boolean) {
            plainText = StringBuilder()
            inCellParagraph = inCell
            openParagraph()
        }

        private fun openParagraph() {
            body.append(if (inCellParagraph) "<p class=\"cp\">" else "<p>")
            paragraphOpen = true
        }

        private fun ensureParagraphOpen() {
            if (!paragraphOpen) openParagraph()
        }

        /** Tables/text boxes are block elements: close the current <p> so <table> is not nested in it. */
        fun suspendParagraphForBlock() {
            if (paragraphOpen) {
                body.append("</p>\n")
                paragraphOpen = false
            }
        }

        fun endParagraph() {
            // Close a hyperlink whose end control char was missing, so the HTML stays valid.
            while (linkStack.isNotEmpty()) endHyperlink()
            if (paragraphOpen) {
                body.append("</p>\n")
                paragraphOpen = false
            }
            for (url in DocHtml.findUrlsInText(plainText.toString())) {
                addLink(url, DocHtml.displayLabel(url))
            }
            plainText = StringBuilder()
        }

        fun text(s: String) {
            if (s.isEmpty()) return
            ensureParagraphOpen()
            if (s.isNotBlank()) hasText = true
            plainText.append(s)
            val link = linkStack.lastOrNull()
            if (link != null) link.label.append(s)
            body.append(DocHtml.escapeHtml(s))
        }

        fun markup(html: String) {
            body.append(html)
        }

        fun beginHyperlink(url: String) {
            ensureParagraphOpen()
            body.append("<a class=\"inlink\" href=\"").append(DocHtml.escapeAttr(url)).append("\">")
            linkStack.addLast(LinkCapture(url))
        }

        fun endHyperlink() {
            val capture = linkStack.removeLastOrNull() ?: return
            body.append("</a>")
            val label = capture.label.toString().trim().ifBlank { DocHtml.displayLabel(capture.url) }
            addLink(capture.url, label)
        }

        fun addLink(url: String, label: String) {
            val key = url.trimEnd('/').lowercase()
            if (linkSeen.add(key)) {
                links.add(DocLink(url = url, label = label))
            }
        }
    }
}
