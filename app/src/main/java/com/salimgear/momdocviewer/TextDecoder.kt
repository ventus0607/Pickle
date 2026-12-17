package com.salimgear.momdocviewer

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Decodes plain-text files that arrive from KakaoTalk, mail attachments and old office PCs.
 *
 * Korean text files come in two flavours: UTF-8 (phones, macOS, modern Windows) and CP949 /
 * EUC-KR (most Windows programs, 한글 '텍스트로 저장'). Reading a CP949 file as UTF-8 shows
 * `?` or `占쏙옙` garbage, so the bytes are validated strictly:
 *
 *  1. byte-order mark (UTF-8 / UTF-16 LE / UTF-16 BE) wins,
 *  2. bytes that are valid UTF-8 are decoded as UTF-8,
 *  3. everything else is decoded as CP949 (a superset of EUC-KR) when the platform has it,
 *     and finally as ISO-8859-1 so nothing is ever lost.
 *
 * Pure JVM code (no Android classes) so it can be unit tested.
 */
object TextDecoder {

    data class DecodedText(val text: String, val charset: String)

    private val UTF8 = Charsets.UTF_8
    private val UTF16LE = Charsets.UTF_16LE
    private val UTF16BE = Charsets.UTF_16BE

    /** CP949 under whichever name the runtime knows (Android, OpenJDK and ICU differ). */
    private val CP949: Charset? by lazy {
        listOf("x-windows-949", "MS949", "windows-949", "CP949", "EUC-KR")
            .firstNotNullOfOrNull { name ->
                try {
                    Charset.forName(name)
                } catch (_: Exception) {
                    null
                }
            }
    }

    fun decode(bytes: ByteArray): DecodedText {
        if (bytes.isEmpty()) return DecodedText("", "UTF-8")

        // 1) Byte-order marks
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return DecodedText(String(bytes, 3, bytes.size - 3, UTF8), "UTF-8 (BOM)")
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return DecodedText(String(bytes, 2, bytes.size - 2, UTF16LE), "UTF-16 LE")
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return DecodedText(String(bytes, 2, bytes.size - 2, UTF16BE), "UTF-16 BE")
        }

        // 2) Strict UTF-8
        decodeStrict(bytes, UTF8)?.let { return DecodedText(it, "UTF-8") }

        // 3) CP949 / EUC-KR
        val cp = CP949
        if (cp != null) {
            val decoded = decodeReplacing(bytes, cp)
            if (decoded != null) return DecodedText(decoded, "EUC-KR")
        }

        // 4) Last resort: never fail to show something.
        return DecodedText(String(bytes, Charsets.ISO_8859_1), "ISO-8859-1")
    }

    /**
     * Decodes a ZIP entry name. The archive's UTF-8 flag is honoured; otherwise the bytes are
     * validated as UTF-8 first and then as CP949, so Korean names made by Windows Explorer
     * (`문서.txt` as B9 AE BC AD …) no longer come out as `?`.
     */
    fun decodeFileName(raw: ByteArray, utf8Flag: Boolean): String {
        if (raw.isEmpty()) return ""
        if (utf8Flag) return decodeReplacing(raw, UTF8) ?: String(raw, UTF8)
        decodeStrict(raw, UTF8)?.let { return it }
        val cp = CP949
        if (cp != null) {
            decodeStrict(raw, cp)?.let { return it }
        }
        // Legacy archivers without the flag and without Korean bytes (CP437/ASCII).
        return String(raw, Charsets.ISO_8859_1)
    }

    /**
     * Heuristic used by [FileTypeDetector]: true when the first bytes look like human text
     * rather than a binary document (no NUL bytes and decodable as UTF-8 or CP949).
     */
    fun looksLikeText(head: ByteArray): Boolean {
        if (head.isEmpty()) return false
        if (head.size >= 2 &&
            ((head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte()) ||
                (head[0] == 0xFE.toByte() && head[1] == 0xFF.toByte()))
        ) {
            return true
        }
        var binary = 0
        var control = 0
        for (b in head) {
            val v = b.toInt() and 0xFF
            if (v == 0) binary++
            else if (v < 9 || (v in 14..31)) control++
        }
        if (binary > 0) return false
        if (control > head.size / 50) return false
        // Fast path for pure ASCII.
        if (head.all { (it.toInt() and 0xFF) < 0x80 }) return true
        if (decodeStrict(head, UTF8) != null) return true
        val cp = CP949
        return cp != null && decodeStrict(head, cp) != null
    }

    private fun decodeStrict(bytes: ByteArray, charset: Charset): String? {
        return try {
            val decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeReplacing(bytes: ByteArray, charset: Charset): String? {
        return try {
            val decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            null
        }
    }
}
