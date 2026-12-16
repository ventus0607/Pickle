package com.salimgear.momdocviewer

import android.content.Context
import android.net.Uri
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

enum class DocType { PDF, HWPX, HWP_OLD, UNKNOWN }

object FileTypeDetector {

    fun detect(context: Context, uri: Uri, displayName: String): DocType {
        val lower = displayName.lowercase()
        val head = ByteArray(8)
        val n = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val read = input.read(head)
                if (read < 0) 0 else read
            } ?: return DocType.UNKNOWN
        } catch (_: Exception) {
            return DocType.UNKNOWN
        }

        val isPdfMagic = n >= 4 &&
            head[0] == '%'.code.toByte() &&
            head[1] == 'P'.code.toByte() &&
            head[2] == 'D'.code.toByte() &&
            head[3] == 'F'.code.toByte()
        val isZip = n >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()
        val isOle = n >= 4 &&
            head[0] == 0xD0.toByte() && head[1] == 0xCF.toByte() &&
            head[2] == 0x11.toByte() && head[3] == 0xE0.toByte()

        if (isPdfMagic) return DocType.PDF
        if (isOle || lower.endsWith(".hwp")) return DocType.HWP_OLD
        if (lower.endsWith(".pdf")) return DocType.PDF
        if (isZip) {
            return if (isHwpxZip(context, uri) || lower.endsWith(".hwpx")) DocType.HWPX else DocType.UNKNOWN
        }
        if (lower.endsWith(".hwpx")) return DocType.HWPX
        return DocType.UNKNOWN
    }

    private fun isHwpxZip(context: Context, uri: Uri): Boolean {
        return try {
            context.contentResolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(BufferedInputStream(raw)).use { zis ->
                    var entry = zis.nextEntry
                    var count = 0
                    while (entry != null && count < 400) {
                        val name = entry.name ?: ""
                        val normalized = name.replace('\\', '/')
                        if (normalized.startsWith("Contents/section", ignoreCase = true) ||
                            normalized.equals("mimetype", ignoreCase = true) ||
                            normalized.equals("Contents/content.hpf", ignoreCase = true)
                        ) {
                            return true
                        }
                        count++
                        entry = zis.nextEntry
                    }
                }
                false
            } ?: false
        } catch (_: Exception) {
            false
        }
    }
}
