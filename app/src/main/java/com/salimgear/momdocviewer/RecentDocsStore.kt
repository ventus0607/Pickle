package com.salimgear.momdocviewer

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * One document shown in the home screen's "최근에 본 문서" list.
 *
 * @property uri original URI the document was opened with (also the identity key of the row)
 * @property name file name shown to the user
 * @property type "PDF" | "HWP" | "HWPX"
 * @property openedAt epoch milliseconds of the last time the document was opened
 * @property sizeBytes file size in bytes (0 when unknown)
 * @property localFileName name of the app-internal copy under `filesDir/recent_docs/docs/`
 *   (empty when no copy could be made, e.g. a web link or an unknown file)
 * @property favorite true when the user pinned the document to the top with ⭐
 */
data class RecentEntry(
    val uri: String,
    val name: String,
    val type: String,
    val openedAt: Long,
    val sizeBytes: Long,
    val localFileName: String = "",
    val favorite: Boolean = false,
    /** User-edited display title (v1.7). Empty means: show [name]. */
    val displayName: String = ""
)

/**
 * Persistent store for the recent-documents list.
 *
 * Documents opened from KakaoTalk / SMS come with temporary `content://` permissions that can
 * expire, so the doc bytes are copied into `filesDir/recent_docs/docs/` while the permission is
 * still valid. The list then stays re-openable after an app restart.
 *
 * Rules:
 *  - newest first, favorites pinned above everything else,
 *  - re-opening the same document (same URI, or same name+type+size) moves it to the top
 *    without creating a duplicate and keeps its ⭐ state,
 *  - at most [maxEntries] rows are kept; copies of dropped rows are deleted automatically and
 *    orphaned copies are swept.
 *
 * Uses only java.io / java.security so the whole store is testable on the host JVM.
 */
class RecentDocsStore(
    filesDir: File,
    private val maxEntries: Int = MAX_ENTRIES
) {
    private val rootDir = File(filesDir, DIR_NAME)
    private val copiesDir = File(rootDir, COPIES_DIR)
    private val indexFile = File(rootDir, INDEX_FILE)

    /** All rows in display order: favorites first, then most recently opened. */
    fun list(): List<RecentEntry> = sortEntries(load())

    /**
     * Records a document that was just opened.
     *
     * @param openCopySource opens a stream of the document to copy into internal storage.
     *   Pass null when opening from an existing internal copy (the old copy is reused).
     * @param sizeHint size reported by the provider when no copy can be made.
     */
    fun record(
        uri: String,
        name: String,
        type: String,
        openedAt: Long = System.currentTimeMillis(),
        sizeHint: Long = 0L,
        openCopySource: (() -> InputStream?)? = null
    ): RecentEntry {
        val entries = load().toMutableList()
        val existingByUri = entries.firstOrNull { it.uri == uri }
        val safeName = name.trim().ifEmpty { "문서" }.replace('\n', ' ').replace('\r', ' ')

        var localFileName = existingByUri?.localFileName.orEmpty()
        var copiedSize = -1L
        if (openCopySource != null) {
            val target = File(copiesDir, copyFileName(uri, type))
            val copied = try {
                copyToFile(openCopySource, target)
            } catch (_: Throwable) {
                false
            }
            if (copied && target.isFile) {
                // Type changed (e.g. name-based guess corrected): drop the old copy file.
                if (localFileName.isNotEmpty() && localFileName != target.name) {
                    File(copiesDir, localFileName).delete()
                }
                localFileName = target.name
                copiedSize = target.length()
            }
        }
        // Never point at a missing file.
        if (localFileName.isNotEmpty() && !File(copiesDir, localFileName).isFile) {
            localFileName = ""
        }
        val size = when {
            copiedSize >= 0 -> copiedSize
            localFileName.isNotEmpty() -> {
                val len = File(copiesDir, localFileName).length()
                if (len > 0) len else sizeHint
            }
            else -> sizeHint
        }

        // Keep the ⭐ state: same URI, or same document delivered again under a fresh URI.
        val sameByContent = entries.firstOrNull { it.uri != uri && isSameFile(it, safeName, type, size) }
        val favorite = existingByUri?.favorite ?: sameByContent?.favorite ?: false
        // Keep the user-edited display title as well (v1.7).
        val displayName = existingByUri?.displayName?.takeIf { it.isNotBlank() }
            ?: sameByContent?.displayName?.takeIf { it.isNotBlank() }
            ?: ""

        val entry = RecentEntry(
            uri = uri,
            name = safeName,
            type = type,
            openedAt = openedAt,
            sizeBytes = size.coerceAtLeast(0L),
            localFileName = localFileName,
            favorite = favorite,
            displayName = displayName
        )

        // Drop duplicates: same URI, or the same file (name + type + size) sent again.
        entries.removeAll { e -> e.uri == uri || isSameFile(e, safeName, type, entry.sizeBytes) }
        entries.add(0, entry)

        val sorted = sortEntries(entries)
        val kept = sorted.take(maxEntries)
        save(kept)
        sweepOrphans(kept)
        return entry
    }

    /** Pins (⭐) or unpins a row. Returns true when the row exists. */
    fun setFavorite(uri: String, favorite: Boolean): Boolean {
        val entries = load()
        if (entries.none { it.uri == uri }) return false
        val updated = entries.map { if (it.uri == uri) it.copy(favorite = favorite) else it }
        save(sortEntries(updated))
        return true
    }

    /**
     * Saves the user-edited display title for [uri] (v1.7). Pass an empty string to go back
     * to the original file name. Returns true when the row exists.
     */
    fun setDisplayName(uri: String, displayName: String): Boolean {
        val entries = load()
        if (entries.none { it.uri == uri }) return false
        val clean = displayName.trim().replace('\n', ' ').replace('\r', ' ').take(120)
        val updated = entries.map { if (it.uri == uri) it.copy(displayName = clean) else it }
        save(sortEntries(updated))
        return true
    }

    /** The saved display title of [uri], or an empty string when none is set. */
    fun displayNameFor(uri: String): String =
        load().firstOrNull { it.uri == uri }?.displayName.orEmpty()

    /** Removes a row and its internal copy. Returns true when the row existed. */
    fun remove(uri: String): Boolean {
        val entries = load()
        if (entries.none { it.uri == uri }) return false
        val rest = entries.filter { it.uri != uri }
        save(sortEntries(rest))
        sweepOrphans(rest)
        return true
    }

    /** The internal copy for a row, or null when it is missing/empty. */
    fun localFile(entry: RecentEntry): File? {
        if (entry.localFileName.isEmpty()) return null
        val f = File(copiesDir, entry.localFileName)
        return if (f.isFile && f.length() > 0) f else null
    }

    // ---------------------------------------------------------------------------------------

    private fun isSameFile(e: RecentEntry, name: String, type: String, size: Long): Boolean =
        e.name == name && e.type == type && size > 0 && e.sizeBytes == size

    private fun sortEntries(list: List<RecentEntry>): List<RecentEntry> =
        list.sortedWith(
            compareByDescending<RecentEntry> { it.favorite }.thenByDescending { it.openedAt }
        )

    private fun copyFileName(uri: String, type: String): String {
        val ext = when (type.uppercase()) {
            "PDF" -> "pdf"
            "HWPX" -> "hwpx"
            "HWP" -> "hwp"
            "XLSX" -> "xlsx"
            "XLS" -> "xls"
            "CSV" -> "csv"
            "DOCX" -> "docx"
            "TXT" -> "txt"
            "ZIP" -> "zip"
            else -> "bin"
        }
        return "doc_" + sha1Hex(uri).take(16) + "." + ext
    }

    private fun sha1Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(value.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append(String.format("%02x", b.toInt() and 0xFF))
        return sb.toString()
    }

    /** Copies into a temp file first so a failed/expired URI never destroys an existing copy. */
    private fun copyToFile(openSource: () -> InputStream?, target: File): Boolean {
        val source = openSource() ?: return false
        copiesDir.mkdirs()
        val tmp = File(copiesDir, ".tmp_" + System.nanoTime())
        try {
            source.use { input ->
                tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            return target.isFile
        } catch (_: Throwable) {
            try {
                tmp.delete()
            } catch (_: Throwable) {
            }
            return false
        }
    }

    /** Deletes copies that no row refers to (dropped rows, leftovers from a crash, temp files). */
    private fun sweepOrphans(kept: List<RecentEntry>) {
        val keepNames = kept.map { it.localFileName }.filter { it.isNotEmpty() }.toHashSet()
        val files = copiesDir.listFiles() ?: return
        for (f in files) {
            if (f.isFile && f.name !in keepNames) {
                try {
                    f.delete()
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun load(): MutableList<RecentEntry> {
        val out = ArrayList<RecentEntry>()
        try {
            if (!indexFile.isFile) return out
            indexFile.forEachLine(Charsets.UTF_8) { line ->
                if (line.isBlank()) return@forEachLine
                val parts = line.split('\t')
                if (parts.size < 6) return@forEachLine
                val openedAt = parts[3].toLongOrNull() ?: return@forEachLine
                val size = parts[4].toLongOrNull() ?: 0L
                val uri = unescape(parts[0])
                val name = unescape(parts[1])
                val type = unescape(parts[2])
                val local = unescape(parts[5])
                val favorite = parts.getOrNull(6) == "1"
                val displayName = parts.getOrNull(7)?.let { unescape(it) } ?: ""
                if (uri.isEmpty()) return@forEachLine
                out.add(RecentEntry(uri, name, type, openedAt, size, local, favorite, displayName))
            }
        } catch (_: Throwable) {
            // A damaged index must never crash the home screen: fall back to what was read.
        }
        return out
    }

    private fun save(entries: List<RecentEntry>) {
        try {
            rootDir.mkdirs()
            val sb = StringBuilder()
            for (e in entries) {
                sb.append(escape(e.uri)).append('\t')
                    .append(escape(e.name)).append('\t')
                    .append(escape(e.type)).append('\t')
                    .append(e.openedAt).append('\t')
                    .append(e.sizeBytes).append('\t')
                    .append(escape(e.localFileName)).append('\t')
                    .append(if (e.favorite) "1" else "0").append('\t')
                    .append(escape(e.displayName)).append('\n')
            }
            val tmp = File(rootDir, "$INDEX_FILE.tmp")
            tmp.writeText(sb.toString(), Charsets.UTF_8)
            if (indexFile.exists()) indexFile.delete()
            if (!tmp.renameTo(indexFile)) {
                tmp.copyTo(indexFile, overwrite = true)
                tmp.delete()
            }
        } catch (_: Throwable) {
        }
    }

    private fun escape(value: String): String {
        val sb = StringBuilder(value.length)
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
        const val MAX_ENTRIES = 20
        const val DIR_NAME = "recent_docs"
        const val COPIES_DIR = "docs"
        const val INDEX_FILE = "recent_index.tsv"
    }
}
