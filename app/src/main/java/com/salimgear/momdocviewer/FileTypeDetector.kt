package com.salimgear.momdocviewer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

enum class DocType { PDF, HWPX, HWP, HWP_LEGACY, XLSX, XLS, CSV, DOCX, TXT, ZIP, UNKNOWN }

/**
 * Decides what a document is, no matter how it arrived.
 *
 * Messaging apps (KakaoTalk, Samsung Messages) often hand over a `content://` URI whose path
 * has no extension and whose MIME type is a generic `application/octet-stream` or Hancom's
 * proprietary `application/haansofthwp`. So detection uses, in order:
 *   1. magic bytes of the file content (`%PDF`, ZIP `PK`, OLE2 `D0 CF 11 E0` + the HWP
 *      `FileHeader` signature or an Excel `Workbook` stream, and plain-text signatures),
 *   2. for ZIP containers, the entry names (HWPX `Contents/section0.xml`, Word
 *      `word/document.xml`, Excel `xl/workbook.xml`, otherwise a plain archive),
 *   3. the ContentResolver display name / MIME type,
 *   4. fallbacks from the URI itself.
 */
object FileTypeDetector {

    private const val HEAD_BYTES = 8 * 1024
    private const val OLE_SEARCH_LIMIT = 64 * 1024 * 1024

    private val HWP_MIME_TYPES = setOf(
        "application/x-hwp",
        "application/haansofthwp",
        "application/vnd.hancom.hwp",
        "application/hwp",
        "application/x-hwp-v5"
    )
    private val HWPX_MIME_TYPES = setOf(
        "application/hwp+zip",
        "application/vnd.hancom.hwpx",
        "application/hwpx",
        "application/x-hwpx",
        "application/haansofthwpx"
    )
    private val XLSX_MIME_TYPES = setOf(
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.ms-excel.sheet.macroenabled.12"
    )
    private val XLS_MIME_TYPES = setOf("application/vnd.ms-excel", "application/x-msexcel", "application/excel")
    private val DOCX_MIME_TYPES = setOf(
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.ms-word.document.macroenabled.12"
    )
    private val CSV_MIME_TYPES = setOf("text/csv", "application/csv", "text/comma-separated-values")
    private val TXT_MIME_TYPES = setOf("text/plain", "text/x-log", "text/markdown")

    private val HWP5_SIGNATURE = "HWP Document File".toByteArray(Charsets.US_ASCII)
    private val WORKBOOK_UTF16 = "Workbook".toByteArray(Charsets.UTF_16LE)
    private val BOOK_UTF16 = "Book".toByteArray(Charsets.UTF_16LE)

    /** MIME types offered to file pickers and matching the manifest filters. */
    val ALL_MIME_TYPES = arrayOf(
        "application/pdf",
        "application/haansofthwp",
        "application/x-hwp",
        "application/vnd.hancom.hwp",
        "application/vnd.hancom.hwpx",
        "application/hwp+zip",
        "application/hwpx",
        "application/x-hwpx",
        "application/haansofthwpx",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.ms-excel",
        "text/csv",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "text/plain",
        "application/zip",
        "application/octet-stream"
    )

    fun detect(context: Context, uri: Uri, displayName: String? = null): DocType {
        val resolver = context.contentResolver
        val name = displayName?.takeIf { it.isNotBlank() }
            ?: displayNameOf(context, uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: ""
        val lowerName = name.lowercase()

        val mime = try {
            resolver.getType(uri)?.lowercase()?.substringBefore(';')?.trim()
        } catch (_: Exception) {
            null
        }

        // --- 1) Magic bytes ------------------------------------------------------------
        val head = readHead(context, uri)
        if (head != null && head.isNotEmpty()) {
            magicType(context, uri, head, lowerName)?.let { return it }
        }

        // --- 2) MIME type from the ContentResolver ------------------------------------
        if (mime != null) {
            when {
                mime == "application/pdf" -> return DocType.PDF
                mime in HWP_MIME_TYPES -> return DocType.HWP
                mime in HWPX_MIME_TYPES -> return DocType.HWPX
                mime in XLSX_MIME_TYPES -> return DocType.XLSX
                mime in XLS_MIME_TYPES -> return DocType.XLS
                mime in DOCX_MIME_TYPES -> return DocType.DOCX
                mime in CSV_MIME_TYPES -> return DocType.CSV
                mime in TXT_MIME_TYPES -> return DocType.TXT
                mime == "application/zip" -> return DocType.ZIP
            }
        }

        // --- 3) Display name / URI extension ------------------------------------------
        return when {
            lowerName.endsWith(".pdf") -> DocType.PDF
            lowerName.endsWith(".hwpx") -> DocType.HWPX
            lowerName.endsWith(".hwp") -> DocType.HWP
            lowerName.endsWith(".xlsx") -> DocType.XLSX
            lowerName.endsWith(".xls") -> DocType.XLS
            lowerName.endsWith(".csv") -> DocType.CSV
            lowerName.endsWith(".docx") -> DocType.DOCX
            lowerName.endsWith(".txt") || lowerName.endsWith(".md") || lowerName.endsWith(".log") -> DocType.TXT
            lowerName.endsWith(".zip") -> DocType.ZIP
            else -> DocType.UNKNOWN
        }
    }

    /** Real file name shown by the ContentResolver (works for KakaoTalk `content://` URIs). */
    fun displayNameOf(context: Context, uri: Uri): String? {
        try {
            context.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val value = cursor.getString(idx)
                        if (!value.isNullOrBlank()) return value
                    }
                }
            }
        } catch (_: Exception) {
        }
        return null
    }

    fun sizeOf(context: Context, uri: Uri): Long {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (idx >= 0 && !cursor.isNull(idx)) return cursor.getLong(idx)
                    }
                }
        } catch (_: Exception) {
        }
        return 0L
    }

    // ---------------------------------------------------------------------------------------

    private fun magicType(context: Context, uri: Uri, head: ByteArray, lowerName: String): DocType? {
        // PDF: "%PDF"
        if (startsWith(head, "%PDF".toByteArray(Charsets.US_ASCII))) return DocType.PDF

        // Pre-5.0 HWP (2.x/3.0): plain-text signature at the start of the file.
        if (startsWith(head, HWP5_SIGNATURE)) return DocType.HWP_LEGACY

        // ZIP container
        if (head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) {
            val entries = zipEntryNames(context, uri)
            if (entries.isNotEmpty()) {
                val lower = entries.map { it.lowercase() }
                return when {
                    lower.any { it.startsWith("contents/section") } ||
                        lower.any { it == "contents/content.hpf" } ||
                        lowerName.endsWith(".hwpx") -> DocType.HWPX
                    lower.any { it == "word/document.xml" } -> DocType.DOCX
                    lower.any { it == "xl/workbook.xml" } -> DocType.XLSX
                    else -> DocType.ZIP
                }
            }
            if (lowerName.endsWith(".hwpx")) return DocType.HWPX
            if (lowerName.endsWith(".docx")) return DocType.DOCX
            if (lowerName.endsWith(".xlsx")) return DocType.XLSX
            return DocType.ZIP
        }

        // OLE2 compound file: HWP 5.0 keeps a FileHeader stream with the "HWP Document File"
        // signature; Excel keeps a "Workbook" (BIFF8) or "Book" (BIFF5) stream.
        val isOle = head.size >= 8 &&
            head[0] == 0xD0.toByte() && head[1] == 0xCF.toByte() &&
            head[2] == 0x11.toByte() && head[3] == 0xE0.toByte() &&
            head[4] == 0xA1.toByte() && head[5] == 0xB1.toByte()
        if (isOle) {
            return scanOleStreams(context, uri, lowerName)
        }

        // Plain text (txt / csv / tsv / md) — no NUL bytes and decodable as UTF-8 or CP949.
        if (TextDecoder.looksLikeText(head)) {
            return when {
                lowerName.endsWith(".csv") || lowerName.endsWith(".tsv") -> DocType.CSV
                else -> DocType.TXT
            }
        }
        return null
    }

    private fun scanOleStreams(context: Context, uri: Uri, lowerName: String): DocType {
        val found = try {
            contentResolverInputStream(context, uri)?.use { stream ->
                scanOle(stream)
            }
        } catch (_: Exception) {
            null
        }
        return when {
            found == 1 -> DocType.HWP
            found == 2 -> DocType.XLS
            lowerName.endsWith(".hwp") -> DocType.HWP
            lowerName.endsWith(".xls") -> DocType.XLS
            else -> DocType.UNKNOWN
        }
    }

    /** 1 = HWP, 2 = Excel workbook, null = neither signature was found. */
    private fun scanOle(stream: InputStream): Int? {
        val buf = ByteArray(64 * 1024)
        // Keep the tail of each chunk so a signature split across two reads is still found.
        val overlap = maxOf(HWP5_SIGNATURE.size, WORKBOOK_UTF16.size) - 1
        val window = ByteArray(overlap + buf.size)
        var carry = 0
        var total = 0
        while (total < OLE_SEARCH_LIMIT) {
            val read = stream.read(buf)
            if (read <= 0) break
            System.arraycopy(buf, 0, window, carry, read)
            val len = carry + read
            if (indexOf(window, len, HWP5_SIGNATURE) >= 0) return 1
            if (indexOf(window, len, WORKBOOK_UTF16) >= 0) return 2
            if (indexOf(window, len, BOOK_UTF16) >= 0) return 2
            carry = minOf(len, overlap)
            if (carry > 0) System.arraycopy(window, len - carry, window, 0, carry)
            total += read
        }
        return null
    }

    private fun readHead(context: Context, uri: Uri): ByteArray? {
        return try {
            contentResolverInputStream(context, uri)?.use { input ->
                val buffered = BufferedInputStream(input)
                val head = ByteArray(HEAD_BYTES)
                var read = 0
                while (read < head.size) {
                    val n = buffered.read(head, read, head.size - read)
                    if (n < 0) break
                    read += n
                }
                if (read <= 0) null else head.copyOf(read)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun contentResolverInputStream(context: Context, uri: Uri): InputStream? =
        try {
            context.contentResolver.openInputStream(uri)
        } catch (_: Exception) {
            null
        }

    private fun zipEntryNames(context: Context, uri: Uri): List<String> {
        return try {
            contentResolverInputStream(context, uri)?.use { input ->
                val names = ArrayList<String>()
                ZipInputStream(BufferedInputStream(input)).use { zis ->
                    var entry = zis.nextEntry
                    var count = 0
                    while (entry != null && count < 400) {
                        val entryName = (entry.name ?: "").replace('\\', '/').trimStart('/')
                        if (entryName.isNotEmpty()) names.add(entryName)
                        count++
                        entry = zis.nextEntry
                    }
                }
                names
            } ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun startsWith(head: ByteArray, signature: ByteArray): Boolean {
        if (head.size < signature.size) return false
        for (i in signature.indices) {
            if (head[i] != signature[i]) return false
        }
        return true
    }

    private fun indexOf(haystack: ByteArray, haystackLen: Int, needle: ByteArray): Int {
        if (needle.isEmpty() || haystackLen < needle.size) return -1
        val first = needle[0]
        val max = haystackLen - needle.size
        var i = 0
        while (i <= max) {
            if (haystack[i] == first) {
                var j = 1
                while (j < needle.size && haystack[i + j] == needle[j]) j++
                if (j == needle.size) return i
            }
            i++
        }
        return -1
    }

    // ---------------------------------------------------------------------------------------
    // Type metadata used by the home screen badges and intent filters
    // ---------------------------------------------------------------------------------------

    fun label(type: DocType): String = when (type) {
        DocType.PDF -> "PDF"
        DocType.HWP -> "HWP"
        DocType.HWPX -> "HWPX"
        DocType.XLSX -> "XLSX"
        DocType.XLS -> "XLS"
        DocType.CSV -> "CSV"
        DocType.DOCX -> "DOCX"
        DocType.TXT -> "TXT"
        DocType.ZIP -> "ZIP"
        else -> "?"
    }

    fun labelOf(lowerOrUpperCase: String): String = lowerOrUpperCase.uppercase()

    fun mimeOf(type: DocType): String = when (type) {
        DocType.PDF -> "application/pdf"
        DocType.HWP -> "application/x-hwp"
        DocType.HWPX -> "application/vnd.hancom.hwpx"
        DocType.XLSX -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        DocType.XLS -> "application/vnd.ms-excel"
        DocType.CSV -> "text/csv"
        DocType.DOCX -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        DocType.TXT -> "text/plain"
        DocType.ZIP -> "application/zip"
        else -> "application/octet-stream"
    }

    /** Extension to use when writing a copy of [type] (with the leading dot). */
    fun extensionOf(type: DocType): String = when (type) {
        DocType.PDF -> ".pdf"
        DocType.HWP -> ".hwp"
        DocType.HWPX -> ".hwpx"
        DocType.XLSX -> ".xlsx"
        DocType.XLS -> ".xls"
        DocType.CSV -> ".csv"
        DocType.DOCX -> ".docx"
        DocType.TXT -> ".txt"
        DocType.ZIP -> ".zip"
        else -> ""
    }
}
