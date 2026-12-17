package com.salimgear.momdocviewer

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.Inflater

/**
 * Lists and extracts entries from a `.zip` archive without unpacking it to disk.
 *
 * Korean ZIP files are the tricky part: most were made by Windows Explorer on a Korean PC and
 * carry file names as CP949 bytes *without* the UTF-8 flag, while phone-made archives set the
 * UTF-8 flag. Reading only through `java.util.zip.ZipFile` shows `?`. This reader walks the
 * central directory itself, keeps the raw name bytes and decodes them per entry
 * (UTF-8 flag → UTF-8, otherwise strict UTF-8 then EUC-KR/CP949), which is why 한글 파일명이
 * 깨지지 않는다.
 */
object ZipArchive {

    data class Entry(
        val name: String,
        val isDirectory: Boolean,
        val size: Long,
        val compressedSize: Long,
        val method: Int,
        val localHeaderOffset: Long,
        val rawName: ByteArray,
        val utf8Flag: Boolean
    )

    data class Listing(val entries: List<Entry>, val usedLegacyNames: Boolean)

    private const val MAX_ENTRY_BYTES = 64L * 1024 * 1024

    fun list(file: File): Listing {
        val entries = readCentralDirectory(file)
        return if (entries != null) {
            Listing(entries.filter { !it.isDirectory }, entries.any { !it.utf8Flag && !it.name.all { c -> c.code < 128 } })
        } else {
            Listing(listWithJavaZip(file), false)
        }
    }

    /** Entry names as the user should see them (file name only, with folder path). */
    fun displayName(entry: Entry): String = entry.name

    fun extensionOf(name: String): String {
        val base = name.substringAfterLast('/')
        return base.substringAfterLast('.', "").lowercase()
    }

    /** The document type a tapped entry would open as, or null when the app cannot show it. */
    fun docTypeOf(name: String): DocType? = when (extensionOf(name)) {
        "pdf" -> DocType.PDF
        "hwp" -> DocType.HWP
        "hwpx" -> DocType.HWPX
        "xlsx" -> DocType.XLSX
        "xls" -> DocType.XLS
        "csv" -> DocType.CSV
        "docx" -> DocType.DOCX
        "txt", "md", "log" -> DocType.TXT
        "zip" -> DocType.ZIP
        else -> null
    }

    fun isImage(name: String): Boolean = extensionOf(name) in setOf(
        "jpg", "jpeg", "png", "gif", "bmp", "webp", "heic"
    )

    fun isOpenable(name: String): Boolean = docTypeOf(name) != null || isImage(name)

    /** Extracts one entry into memory (compressed or stored), or null when it cannot be read. */
    fun read(file: File, entry: Entry): ByteArray? {
        if (entry.size > MAX_ENTRY_BYTES) return null
        return try {
            RandomAccessFile(file, "r").use { raf ->
                if (entry.localHeaderOffset < 0 || entry.localHeaderOffset + 30 > raf.length()) return null
                raf.seek(entry.localHeaderOffset)
                val header = ByteArray(30)
                raf.readFully(header)
                if (u32(header, 0) != 0x04034b50L) return null
                val nameLen = u16(header, 26)
                val extraLen = u16(header, 28)
                val dataOffset = entry.localHeaderOffset + 30 + nameLen + extraLen
                if (dataOffset < 0 || dataOffset > raf.length()) return null
                if (entry.compressedSize < 0 || entry.compressedSize > MAX_ENTRY_BYTES * 2) return null
                val compressed = ByteArray(entry.compressedSize.toInt())
                raf.seek(dataOffset)
                raf.readFully(compressed)
                when (entry.method) {
                    0 -> compressed
                    8 -> inflate(compressed, entry.size)
                    else -> null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun inflate(compressed: ByteArray, expectedSize: Long): ByteArray? {
        val inflater = Inflater(true)
        try {
            inflater.setInput(compressed)
            if (expectedSize in 1..MAX_ENTRY_BYTES) {
                val out = ByteArray(expectedSize.toInt())
                var written = 0
                while (written < out.size && !inflater.finished()) {
                    val n = inflater.inflate(out, written, out.size - written)
                    if (n == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    }
                    written += n
                }
                return out.copyOf(written)
            }
            val chunks = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(32 * 1024)
            var total = 0L
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    total += n
                    if (total > MAX_ENTRY_BYTES) break
                    chunks.write(buffer, 0, n)
                }
            }
            return chunks.toByteArray()
        } catch (_: Exception) {
            return null
        } finally {
            inflater.end()
        }
    }

    // ---------------------------------------------------------------------------------------

    private fun readCentralDirectory(file: File): List<Entry>? {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val length = raf.length()
                if (length < 22) return null
                val tailSize = minOf(length, 66_000L + 22).toInt()
                val tail = ByteArray(tailSize)
                raf.seek(length - tailSize)
                raf.readFully(tail)
                var eocd = -1
                for (i in tailSize - 22 downTo 0) {
                    if (u32(tail, i) == 0x06054b50L) {
                        eocd = i
                        break
                    }
                }
                if (eocd < 0) return null
                val count = u16(tail, eocd + 10)
                val cdOffset = u32(tail, eocd + 16)
                if (cdOffset <= 0 || cdOffset >= length) return null
                if (count <= 0 || count > 20_000) return null

                raf.seek(cdOffset)
                val out = ArrayList<Entry>(count)
                val fixed = ByteArray(46)
                var read = 0
                while (read < count) {
                    if (raf.filePointer + 46 > length) break
                    raf.readFully(fixed)
                    if (u32(fixed, 0) != 0x02014b50L) break
                    val flags = u16(fixed, 8)
                    val method = u16(fixed, 10)
                    val compressed = u32(fixed, 20)
                    val size = u32(fixed, 24)
                    val nameLen = u16(fixed, 28)
                    val extraLen = u16(fixed, 30)
                    val commentLen = u16(fixed, 32)
                    val localOffset = u32(fixed, 42)
                    if (nameLen <= 0 || nameLen > 4096) break
                    val rawName = ByteArray(nameLen)
                    raf.readFully(rawName)
                    val skip = extraLen + commentLen
                    if (skip > 0) raf.seek(raf.filePointer + skip)
                    val utf8Flag = (flags and 0x0800) != 0
                    val name = TextDecoder.decodeFileName(rawName, utf8Flag)
                    val normalised = name.replace('\\', '/')
                    out.add(
                        Entry(
                            name = normalised,
                            isDirectory = normalised.endsWith("/"),
                            size = size,
                            compressedSize = compressed,
                            method = method,
                            localHeaderOffset = localOffset,
                            rawName = rawName,
                            utf8Flag = utf8Flag
                        )
                    )
                    read++
                }
                if (out.isEmpty()) null else out
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Fallback for unusual archives (ZIP64, self-extractors): plain ZipFile listing. */
    private fun listWithJavaZip(file: File): List<Entry> = try {
        java.util.zip.ZipFile(file).use { zip ->
            zip.entries().asSequence()
                .filter { !it.isDirectory }
                .map { entry ->
                    Entry(
                        name = entry.name.replace('\\', '/'),
                        isDirectory = false,
                        size = entry.size,
                        compressedSize = entry.compressedSize.toLong().coerceAtLeast(0),
                        method = entry.method,
                        localHeaderOffset = -1, // not readable through this path
                        rawName = ByteArray(0),
                        utf8Flag = false
                    )
                }
                .sortedBy { it.name.lowercase() }
                .toList()
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun u16(bytes: ByteArray, offset: Int): Int {
        if (offset + 2 > bytes.size) return 0
        return (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun u32(bytes: ByteArray, offset: Int): Long {
        if (offset + 4 > bytes.size) return 0
        return (bytes[offset].toLong() and 0xFF) or
            ((bytes[offset + 1].toLong() and 0xFF) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFF) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFF) shl 24)
    }
}
