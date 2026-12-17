package com.salimgear.momdocviewer

import java.io.File

/** A saved stamp or signature image (v1.7.2). The image lives at `filesDir/stamps/<id>.png`. */
data class Stamp(val id: String, val name: String, val createdAt: Long = 0L)

/**
 * Saved stamp / signature images kept in `filesDir/stamps/`.
 *
 * - `stamps/<id>.png` holds the PNG (already made transparent around the paper background)
 * - `stamps/index.tsv` keeps the display name and creation time, one stamp per line
 *
 * Pure java.io so the store is unit tested on the host JVM.
 */
class StampStore(filesDir: File) {

    private val dir = File(filesDir, DIR_NAME)
    private val indexFile = File(dir, INDEX_FILE)

    @Synchronized
    fun list(): List<Stamp> = readIndex()

    @Synchronized
    fun count(): Int = readIndex().size

    /** Returns the PNG file of [id], or null when it does not exist / the id is invalid. */
    @Synchronized
    fun file(id: String): File? {
        if (!isValidId(id)) return null
        val f = File(dir, "$id.png")
        return if (f.isFile && f.length() > 0) f else null
    }

    /**
     * Saves [pngBytes] as a new stamp named [name].
     * Rejects anything that is not a PNG (the viewer always stores stamps as PNG so
     * transparency survives and PDFBox can embed them losslessly).
     */
    @Synchronized
    fun add(name: String, pngBytes: ByteArray, createdAt: Long = System.currentTimeMillis()): Stamp? {
        if (!isPng(pngBytes)) return null
        val entries = readIndex().toMutableList()
        val id = nextId(entries)
        val cleanName = sanitizeName(name)
        try {
            dir.mkdirs()
            val tmp = File(dir, "$id.png.tmp")
            tmp.writeBytes(pngBytes)
            val target = File(dir, "$id.png")
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            if (!target.isFile || target.length() <= 0) return null
        } catch (_: Exception) {
            return null
        }
        val stamp = Stamp(id, cleanName, createdAt)
        entries.add(stamp)
        writeIndex(entries)
        return stamp
    }

    /** Deletes the stamp [id] and its PNG file. */
    @Synchronized
    fun delete(id: String): Boolean {
        if (!isValidId(id)) return false
        val entries = readIndex().toMutableList()
        val removed = entries.removeAll { it.id == id }
        if (!removed) return false
        writeIndex(entries)
        try {
            File(dir, "$id.png").delete()
        } catch (_: Exception) {
        }
        return true
    }

    @Synchronized
    fun rename(id: String, newName: String): Boolean {
        val entries = readIndex().toMutableList()
        val index = entries.indexOfFirst { it.id == id }
        if (index < 0) return false
        entries[index] = entries[index].copy(name = sanitizeName(newName))
        writeIndex(entries)
        return true
    }

    // ---------------------------------------------------------------------------------------

    private fun readIndex(): List<Stamp> {
        if (!indexFile.isFile) return emptyList()
        return try {
            indexFile.readLines(Charsets.UTF_8)
                .filter { it.isNotBlank() }
                .mapNotNull { line ->
                    val parts = line.split('\t')
                    if (parts.size < 2) return@mapNotNull null
                    val id = unescape(parts[0])
                    if (!isValidId(id)) return@mapNotNull null
                    val name = sanitizeName(unescape(parts[1]))
                    val created = parts.getOrNull(2)?.toLongOrNull() ?: 0L
                    Stamp(id, name, created)
                }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeIndex(entries: List<Stamp>) {
        try {
            dir.mkdirs()
            val sb = StringBuilder()
            for (s in entries) {
                sb.append(escape(s.id)).append('\t')
                    .append(escape(s.name)).append('\t')
                    .append(s.createdAt).append('\n')
            }
            val tmp = File(dir, "$INDEX_FILE.tmp")
            tmp.writeText(sb.toString(), Charsets.UTF_8)
            if (indexFile.exists()) indexFile.delete()
            if (!tmp.renameTo(indexFile)) {
                tmp.copyTo(indexFile, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // A stamp index hiccup must never crash the viewer.
        }
    }

    private fun nextId(entries: List<Stamp>): String {
        var max = 0
        for (s in entries) {
            val n = s.id.removePrefix("s").toIntOrNull() ?: continue
            if (n > max) max = n
        }
        return "s" + (max + 1)
    }

    private fun sanitizeName(raw: String): String {
        val cleaned = raw.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
            .trim().take(40)
        return cleaned.ifEmpty { DEFAULT_NAME }
    }

    private fun escape(value: String): String {
        val sb = StringBuilder(value.length + 4)
        for (c in value) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '\t' -> sb.append("\\t")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun unescape(value: String): String {
        if (!value.contains('\\')) return value
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '\\' && i + 1 < value.length) {
                when (value[i + 1]) {
                    '\\' -> sb.append('\\')
                    't' -> sb.append('\t')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    else -> sb.append(value[i + 1])
                }
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    companion object {
        const val DIR_NAME = "stamps"
        const val INDEX_FILE = "index.tsv"
        const val DEFAULT_NAME = "도장"
        private val ID_REGEX = Regex("[A-Za-z0-9_-]{1,40}")
        private val PNG_MAGIC = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
        )

        fun isValidId(id: String): Boolean = ID_REGEX.matches(id)

        fun isPng(bytes: ByteArray): Boolean {
            if (bytes.size <= PNG_MAGIC.size) return false
            for (i in PNG_MAGIC.indices) {
                if (bytes[i] != PNG_MAGIC[i]) return false
            }
            return true
        }

        /** Path of a saved stamp image for [id] inside [filesDir]. */
        fun fileFor(filesDir: File, id: String): File = File(File(filesDir, DIR_NAME), "$id.png")
    }
}
