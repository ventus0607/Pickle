package com.salimgear.momdocviewer

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.File
import java.io.RandomAccessFile

/**
 * Opens PDFs that are locked with a user password.
 *
 * Android's `PdfRenderer` refuses encrypted files outright (it throws instead of asking for the
 * password), so the flow is:
 *
 *  1. [looksEncrypted] checks the trailer for `/Encrypt` (cheap, no parsing),
 *  2. the password the user typed is passed to PDFBox ([removePassword]); a wrong password
 *     raises [WrongPassword] so the dialog can ask again,
 *  3. the decrypted copy is written to the app cache and opened with the normal `PdfRenderer`
 *     path, which keeps every v1.5 feature (검색, 인쇄, 공유).
 *
 * PDFBox is a plain Java library, so this class is unit tested on the host JVM with a real
 * password-protected PDF ([PdfPasswordTest]).
 */
object PdfPassword {

    class WrongPassword : Exception("비밀번호가 틀렸어요")

    /** Fast check for the `/Encrypt` dictionary in the file trailer. */
    fun looksEncrypted(file: File): Boolean {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val length = raf.length()
                if (length <= 0) return false
                val window = minOf(length, 64L * 1024).toInt()
                val bytes = ByteArray(window)
                raf.seek(length - window)
                raf.readFully(bytes)
                val needle = "/Encrypt".toByteArray(Charsets.ISO_8859_1)
                indexOf(bytes, needle) >= 0
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Writes [input] to [out] without its password.
     *
     * @throws WrongPassword when the password does not open the document.
     * @throws Exception for damaged or unsupported files.
     */
    fun removePassword(input: File, password: String, out: File): File {
        var document: PDDocument? = null
        try {
            val loaded: PDDocument = try {
                PDDocument.load(input, password)
            } catch (e: InvalidPasswordException) {
                throw WrongPassword()
            }
            document = loaded
            loaded.isAllSecurityToBeRemoved = true
            out.parentFile?.mkdirs()
            loaded.save(out)
            if (!out.isFile || out.length() <= 0) throw IllegalStateException("빈 PDF가 만들어졌어요")
            return out
        } finally {
            try {
                document?.close()
            } catch (_: Exception) {
            }
        }
    }

    /** True when a failure is "this file needs a password" rather than "this file is broken". */
    fun isPasswordError(error: Throwable): Boolean {
        if (error is WrongPassword) return true
        var current: Throwable? = error
        var guard = 0
        while (current != null && guard < 8) {
            if (current is InvalidPasswordException) return true
            val name = current.javaClass.name
            if (name.contains("InvalidPassword", ignoreCase = true)) return true
            if (name.contains("SecurityException")) return true
            val message = current.message?.lowercase().orEmpty()
            if (message.contains("password") || message.contains("encrypted") ||
                message.contains("decrypt")
            ) {
                return true
            }
            current = current.cause
            guard++
        }
        return false
    }

    private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        val max = haystack.size - needle.size
        var i = 0
        while (i <= max) {
            if (haystack[i] == needle[0]) {
                var j = 1
                while (j < needle.size && haystack[i + j] == needle[j]) j++
                if (j == needle.size) return i
            }
            i++
        }
        return -1
    }
}
