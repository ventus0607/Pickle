package com.salimgear.momdocviewer

import java.io.File
import java.util.Locale

/**
 * A stamp/signature placed on a PDF page (v1.7.2).
 *
 * Same normalized top-left coordinates as [PenStroke], so it survives zoom and matches the
 * on-screen PDF page exactly:
 *
 * @property page 0-based PDF page index
 * @property stampId id of the saved stamp image in [StampStore]
 * @property cx horizontal centre of the stamp, 0..1 of page width
 * @property cy vertical centre of the stamp, 0..1 of page height
 * @property width stamp width as a fraction of the page width (height follows the image aspect)
 */
data class StampPlacement(
    val page: Int,
    val stampId: String,
    val cx: Float,
    val cy: Float,
    val width: Float
) {
    companion object {
        const val MIN_WIDTH = 0.04f
        const val MAX_WIDTH = 1.4f
        const val DEFAULT_WIDTH = 0.26f
    }
}

/**
 * Per-document stamp placements kept in `filesDir/doc_notes/stamp_placements.tsv`.
 *
 * A document is identified by the same record key as pen strokes and notes. One placement per
 * line: `S <key> <page> <stampId> <cx> <cy> <width>`. Damaged lines are skipped instead of
 * losing the rest. Pure java.io so it is unit tested on the host JVM.
 */
class StampPlacementStore(filesDir: File) {

    private val rootDir = File(filesDir, DIR_NAME)
    private val file = File(rootDir, PLACEMENTS_FILE)

    @Synchronized
    fun placements(key: String): List<StampPlacement> {
        val out = ArrayList<StampPlacement>()
        for (line in readLines()) {
            if (line.size < 7 || line[0] != TAG_STAMP) continue
            if (unescape(line[1]) != key) continue
            val page = line[2].toIntOrNull() ?: continue
            if (page < 0) continue
            val stampId = unescape(line[3])
            if (!StampStore.isValidId(stampId)) continue
            val cx = line[4].toFloatOrNull()?.takeIf { it.isFinite() } ?: continue
            val cy = line[5].toFloatOrNull()?.takeIf { it.isFinite() } ?: continue
            val width = line[6].toFloatOrNull()?.takeIf { it.isFinite() && it > 0f } ?: continue
            out.add(sanitize(StampPlacement(page, stampId, cx, cy, width)) ?: continue)
        }
        return out
    }

    @Synchronized
    fun count(key: String): Int = placements(key).size

    @Synchronized
    fun add(key: String, placement: StampPlacement): Boolean {
        val safe = sanitize(placement) ?: return false
        val lines = readLines().toMutableList()
        lines.add(encodeLine(key, safe))
        writeLines(lines)
        return true
    }

    @Synchronized
    fun replace(key: String, placements: List<StampPlacement>) {
        val lines = readLines()
            .filterNot { it.size >= 2 && it[0] == TAG_STAMP && unescape(it[1]) == key }
            .toMutableList()
        for (p in placements) {
            val safe = sanitize(p) ?: continue
            lines.add(encodeLine(key, safe))
        }
        writeLines(lines)
    }

    /** Removes the most recently added placement of [key]. Returns false when there is none. */
    @Synchronized
    fun removeLast(key: String): Boolean {
        val lines = readLines().toMutableList()
        for (i in lines.indices.reversed()) {
            val line = lines[i]
            if (line.size < 2 || line[0] != TAG_STAMP) continue
            if (unescape(line[1]) != key) continue
            lines.removeAt(i)
            writeLines(lines)
            return true
        }
        return false
    }

    @Synchronized
    fun clear(key: String) {
        val lines = readLines().filterNot {
            it.size >= 2 && it[0] == TAG_STAMP && unescape(it[1]) == key
        }
        writeLines(lines)
    }

    // ---------------------------------------------------------------------------------------

    private fun sanitize(p: StampPlacement): StampPlacement? {
        if (p.page < 0) return null
        if (!StampStore.isValidId(p.stampId)) return null
        if (!p.cx.isFinite() || !p.cy.isFinite() || !p.width.isFinite()) return null
        if (p.width <= 0f) return null
        return p.copy(
            cx = p.cx.coerceIn(0f, 1f),
            cy = p.cy.coerceIn(0f, 1f),
            width = p.width.coerceIn(StampPlacement.MIN_WIDTH, StampPlacement.MAX_WIDTH)
        )
    }

    private fun encodeLine(key: String, placement: StampPlacement): List<String> = listOf(
        TAG_STAMP,
        escape(key),
        placement.page.toString(),
        escape(placement.stampId),
        formatFloat(placement.cx),
        formatFloat(placement.cy),
        formatFloat(placement.width)
    )

    private fun formatFloat(v: Float): String = String.format(Locale.US, "%.4f", v)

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
            val tmp = File(rootDir, "$PLACEMENTS_FILE.tmp")
            tmp.writeText(sb.toString(), Charsets.UTF_8)
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Placements are a convenience; never crash the viewer over them.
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
        const val PLACEMENTS_FILE = "stamp_placements.tsv"
        private const val TAG_STAMP = "S"
    }
}
