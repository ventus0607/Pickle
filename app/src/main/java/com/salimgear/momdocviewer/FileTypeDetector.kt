package com.salimgear.momdocviewer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

enum class DocType { PDF, HWPX, HWP, HWP_LEGACY, UNKNOWN }

/**
 * Decides what a document is, no matter how it arrived.
 *
 * Messaging apps (KakaoTalk, Samsung Messages) often hand over a `content://` URI whose path
 * has no extension and whose MIME type is a generic `application/octet-stream` or Hancom's
 * proprietary `application/haansofthwp`. So detection uses, in order:
 *   1. magic bytes of the file content (`%PDF`, ZIP `PK`, OLE2 `D0 CF 11 E0` + HWP FileHeader
 *      signature, or the text signature of pre-5.0 HWP),
 *   2. the ContentResolver display name / MIME type,
 *   3. fallbacks from the URI itself.
 */
object FileTypeDetector {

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
    private val HWP5_SIGNATURE = "HWP Document File".toByteArray(Charsets.US_ASCII)
    // The OLE "FileHeader" stream (with the signature) is a small stream that can sit in the
    // mini-stream near the end of a large compound file, so scan the whole file (capped).
    private const val OLE_SEARCH_LIMIT = 64 * 1024 * 1024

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
        var stream: InputStream? = null
        var magicResult: DocType? = null
        try {
            val input = resolver.openInputStream(uri)
            if (input != null) {
                val buffered = BufferedInputStream(input)
                buffered.mark(64 * 1024)
                val head = ByteArray(16)
                val n = readUpTo(buffered, head)
                buffered.reset()
                stream = buffered
                magicResult = detectByMagic(buffered, head, n, lowerName)
            }
        } catch (_: Exception) {
            magicResult = null
        } finally {
            try {
                stream?.close()
            } catch (_: Exception) {
            }
        }
        if (magicResult != null) return magicResult

        // --- 2) MIME type from the ContentResolver ------------------------------------
        if (mime != null) {
            when {
                mime == "application/pdf" -> return DocType.PDF
                mime in HWP_MIME_TYPES -> return DocType.HWP
                mime in HWPX_MIME_TYPES -> return DocType.HWPX
            }
        }

        // --- 3) Display name / URI extension ------------------------------------------
        return when {
            lowerName.endsWith(".pdf") -> DocType.PDF
            lowerName.endsWith(".hwpx") -> DocType.HWPX
            lowerName.endsWith(".hwp") -> DocType.HWP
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

    private fun detectByMagic(stream: InputStream, head: ByteArray, n: Int, lowerName: String): DocType? {
        if (n <= 0) return null

        // PDF: "%PDF"
        if (n >= 4 &&
            head[0] == '%'.code.toByte() && head[1] == 'P'.code.toByte() &&
            head[2] == 'D'.code.toByte() && head[3] == 'F'.code.toByte()
        ) {
            return DocType.PDF
        }

        // Pre-5.0 HWP (2.x/3.0) plain-text signature at the start of the file.
        if (startsWith(head, n, HWP5_SIGNATURE)) {
            return DocType.HWP_LEGACY
        }

        // ZIP container: HWPX is a zip whose Contents/section*.xml or mimetype entries exist.
        if (n >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) {
            return if (isHwpxZip(stream) || lowerName.endsWith(".hwpx")) DocType.HWPX else DocType.UNKNOWN
        }

        // OLE2 compound file: HWP 5.0 keeps a FileHeader stream with the "HWP Document File"
        // signature. Generic OLE files (.doc/.xls) do not contain it.
        val isOle = n >= 8 &&
            head[0] == 0xD0.toByte() && head[1] == 0xCF.toByte() &&
            head[2] == 0x11.toByte() && head[3] == 0xE0.toByte() &&
            head[4] == 0xA1.toByte() && head[5] == 0xB1.toByte()
        if (isOle) {
            return if (containsHwpSignature(stream) || lowerName.endsWith(".hwp")) DocType.HWP else DocType.UNKNOWN
        }
        return null
    }

    private fun startsWith(head: ByteArray, n: Int, signature: ByteArray): Boolean {
        if (n < signature.size) return false
        for (i in signature.indices) {
            if (head[i] != signature[i]) return false
        }
        return true
    }

    private fun readUpTo(input: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val r = input.read(buffer, total, buffer.size - total)
            if (r < 0) break
            total += r
        }
        return total
    }

    private fun isHwpxZip(stream: InputStream): Boolean {
        return try {
            ZipInputStream(BufferedInputStream(stream)).use { zis ->
                var entry = zis.nextEntry
                var count = 0
                while (entry != null && count < 400) {
                    val name = (entry.name ?: "").replace('\\', '/')
                    if (name.startsWith("Contents/section", ignoreCase = true) ||
                        name.equals("mimetype", ignoreCase = true) ||
                        name.equals("Contents/content.hpf", ignoreCase = true)
                    ) {
                        return true
                    }
                    count++
                    entry = zis.nextEntry
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun containsHwpSignature(stream: InputStream): Boolean {
        return try {
            val buf = ByteArray(64 * 1024)
            var total = 0
            var carry = 0
            // Sliding window across chunk boundaries.
            val window = ByteArray(HWP5_SIGNATURE.size - 1 + buf.size)
            while (total < OLE_SEARCH_LIMIT) {
                val read = stream.read(buf)
                if (read <= 0) break
                System.arraycopy(buf, 0, window, carry, read)
                val len = carry + read
                if (indexOf(window, len, HWP5_SIGNATURE) >= 0) return true
                carry = minOf(HWP5_SIGNATURE.size - 1, len)
                System.arraycopy(window, len - carry, window, 0, carry)
                total += read
            }
            false
        } catch (_: Exception) {
            false
        }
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
}
