package com.salimgear.momdocviewer

import java.io.File

/** One saved 형광펜 mark: the text that was highlighted and which appearance of it. */
data class HighlightRecord(
    val snippet: String,
    val occurrence: Int = 1,
    val color: String = DEFAULT_COLOR
) {
    companion object {
        const val DEFAULT_COLOR = "#FFE97A"
    }
}

/**
 * Per-document 형광펜 marks and 메모, kept in `filesDir/doc_notes/notes.tsv`.
 *
 * A document is identified by the same key the recent list uses (its `content://` URI, or the
 * file path for documents opened from inside a ZIP), so notes survive app restarts and opening
 * the same attachment again.
 *
 * The file is a simple escaped TSV (`H` = highlight, `M` = memo) so the store is pure
 * `java.io` and unit testable; a damaged line is skipped instead of losing everything.
 */
class DocNotesStore(filesDir: File) {

    private val rootDir = File(filesDir, DIR_NAME)
    private val file = File(rootDir, NOTES_FILE)

    @Synchronized
    fun highlights(key: String): List<HighlightRecord> {
        val out = ArrayList<HighlightRecord>()
        for (line in readLines()) {
            if (line.size < 5 || line[0] != TAG_HIGHLIGHT) continue
            if (unescape(line[1]) != key) continue
            val occurrence = line[2].toIntOrNull() ?: 1
            val color = unescape(line[3]).ifBlank { HighlightRecord.DEFAULT_COLOR }
            val snippet = unescape(line[4])
            if (snippet.isNotBlank()) out.add(HighlightRecord(snippet, occurrence, color))
        }
        return out
    }

    /** Adds a highlight; returns the stored record (occurrence is counted per snippet). */
    @Synchronized
    fun addHighlight(key: String, snippet: String, color: String = HighlightRecord.DEFAULT_COLOR): HighlightRecord? {
        val text = snippet.trim()
        if (text.isEmpty()) return null
        val existing = highlights(key)
        val occurrence = existing.count { it.snippet == text } + 1
        val record = HighlightRecord(text, occurrence, color)
        val lines = readLines().toMutableList()
        lines.add(
            listOf(
                TAG_HIGHLIGHT,
                escape(key),
                record.occurrence.toString(),
                escape(record.color),
                escape(record.snippet)
            )
        )
        writeLines(lines)
        return record
    }

    @Synchronized
    fun removeLastHighlight(key: String): Boolean {
        val lines = readLines().toMutableList()
        for (i in lines.indices.reversed()) {
            val line = lines[i]
            if (line.size < 5 || line[0] != TAG_HIGHLIGHT) continue
            if (unescape(line[1]) != key) continue
            lines.removeAt(i)
            writeLines(lines)
            return true
        }
        return false
    }

    @Synchronized
    fun clearHighlights(key: String) {
        val lines = readLines().filterNot {
            it.size >= 2 && it[0] == TAG_HIGHLIGHT && unescape(it[1]) == key
        }
        writeLines(lines)
    }

    @Synchronized
    fun memo(key: String): String {
        for (line in readLines()) {
            if (line.size >= 3 && line[0] == TAG_MEMO && unescape(line[1]) == key) {
                return unescape(line[2])
            }
        }
        return ""
    }

    @Synchronized
    fun setMemo(key: String, memo: String) {
        val text = memo.trim()
        val lines = readLines().filterNot {
            it.size >= 2 && it[0] == TAG_MEMO && unescape(it[1]) == key
        }.toMutableList()
        if (text.isNotEmpty()) lines.add(listOf(TAG_MEMO, escape(key), escape(text)))
        writeLines(lines)
    }

    @Synchronized
    fun hasNotes(key: String): Boolean {
        val marks = highlights(key)
        if (marks.isNotEmpty()) return true
        return memo(key).isNotEmpty()
    }

    // ---------------------------------------------------------------------------------------

    private fun readLines(): List<List<String>> {
        if (!file.isFile) return emptyList()
        return try {
            file.readLines(Charsets.UTF_8)
                .filter { it.isNotBlank() }
                .map { it.split('\t') }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeLines(lines: List<List<String>>) {
        try {
            rootDir.mkdirs()
            val sb = StringBuilder()
            for (line in lines) {
                sb.append(line.joinToString("\t")).append('\n')
            }
            val tmp = File(rootDir, "$NOTES_FILE.tmp")
            tmp.writeText(sb.toString(), Charsets.UTF_8)
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Notes are a convenience; never crash the viewer over them.
        }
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
        const val DIR_NAME = "doc_notes"
        const val NOTES_FILE = "notes.tsv"
        private const val TAG_HIGHLIGHT = "H"
        private const val TAG_MEMO = "M"
    }
}
