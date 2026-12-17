package com.salimgear.momdocviewer

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Gives the parsers a real file to work on.
 *
 * KakaoTalk and mail attachments arrive as `content://` URIs, but ZIP-based formats
 * (`.xlsx`, `.docx`, `.zip`) and PDFBox need random access to a file. The bytes are copied once
 * into `cacheDir/inbox/` and reused while the copy is still valid.
 */
object LocalFileCache {

    private const val DIR = "inbox"
    private const val MAX_BYTES = 200L * 1024 * 1024

    fun materialize(context: Context, uri: Uri, displayName: String?): File? {
        if (uri.scheme == "file") {
            val path = uri.path ?: return null
            val file = File(path)
            return if (file.isFile && file.length() > 0) file else null
        }
        val safeName = sanitize(displayName ?: uri.lastPathSegment ?: "document")
        val key = Integer.toHexString((uri.toString() + "|" + safeName).hashCode())
        val dir = File(context.cacheDir, DIR)
        dir.mkdirs()
        val target = File(dir, "${key}_$safeName")
        if (target.isFile && target.length() > 0) return target
        return try {
            val input = context.contentResolver.openInputStream(uri) ?: return null
            input.use { stream ->
                val tmp = File(dir, "${key}_tmp")
                stream.use { src ->
                    tmp.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = src.read(buffer)
                            if (n <= 0) break
                            total += n
                            if (total > MAX_BYTES) {
                                tmp.delete()
                                return null
                            }
                            out.write(buffer, 0, n)
                        }
                    }
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                if (target.isFile && target.length() > 0) target else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun exportsDir(context: Context): File {
        val dir = File(context.cacheDir, "exports")
        dir.mkdirs()
        return dir
    }

    fun sanitize(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").trim().trim('.')
        val base = cleaned.ifEmpty { "document" }
        return if (base.length > 80) base.take(70) + base.takeLast(8) else base
    }
}
