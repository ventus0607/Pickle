package com.salimgear.momdocviewer

import java.io.File

/**
 * Plain text (`.txt`) viewer. The file's encoding is detected by [TextDecoder] so both UTF-8
 * and EUC-KR/CP949 files open without mojibake, and the text is laid on the same A4 page as
 * other documents, keeping line breaks, indentation and blank lines exactly as written.
 */
object TxtParser {

    data class Result(val html: String, val characters: Int)

    fun toHtml(file: File, displayName: String): Result {
        val bytes = file.readBytes()
        val decoded = TextDecoder.decode(bytes)
        val text = decoded.text
        return Result(DocHtml.build(render(text)), text.length)
    }

    fun render(text: String): String {
        val body = text.replace("\r\n", "\n").replace('\r', '\n')
        if (body.isBlank()) return "<p>빈 문서예요.</p>\n"
        return "<div class=\"txt\">" + DocHtml.escapeHtml(body) + "</div>\n"
    }
}
