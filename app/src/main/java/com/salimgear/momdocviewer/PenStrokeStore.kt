package com.salimgear.momdocviewer

import java.io.File
import java.util.Locale

/** One point of a pen stroke. Meaning of the coordinates depends on the document kind. */
data class PenPoint(val x: Float, val y: Float)

/**
 * A freehand pen stroke drawn by the user.
 *
 * @property page 0-based PDF page index; [HTML_PAGE] for WebView documents (HWP/HWPX/DOCX/XLSX/TXT)
 * @property color "#RRGGBB"
 * @property width PDF: stroke width as a fraction of the page width; HTML: CSS pixels
 * @property points PDF: normalized page coordinates (0..1, top-left origin); HTML: CSS px in
 *   the document layout
 */
data class PenStroke(
    val page: Int,
    val color: String,
    val width: Float,
    val points: List<PenPoint>
) {
    companion object {
        const val HTML_PAGE = -1
        const val MAX_POINTS_PER_STROKE = 4000

        /** Parses the "x,y x,y ..." point list sent by the WebView pen layer. */
        fun parsePoints(text: String): List<PenPoint> {
            val out = ArrayList<PenPoint>()
            for (token in text.trim().split(Regex("\\s+"))) {
                if (token.isEmpty()) continue
                val comma = token.indexOf(',')
                if (comma <= 0 || comma >= token.length - 1) continue
                val x = token.substring(0, comma).toFloatOrNull() ?: continue
                val y = token.substring(comma + 1).toFloatOrNull() ?: continue
                if (!x.isFinite() || !y.isFinite()) continue
                out.add(PenPoint(x, y))
                if (out.size >= MAX_POINTS_PER_STROKE) break
            }
            return out
        }
    }
}

/**
 * Per-document pen strokes kept in `filesDir/doc_notes/pen_strokes.tsv`.
 *
 * A document is identified by the same record key the recent list / notes use, so strokes
 * survive app restarts and opening the same attachment again. One stroke per line:
 * `P <key> <page> <color> <width> <x,y;x,y;...>`. A damaged line is skipped instead of
 * losing the rest. Pure java.io so it is unit tested on the host JVM.
 */
class PenStrokeStore(filesDir: File) {

    private val rootDir = File(filesDir, DIR_NAME)
    private val file = File(rootDir, STROKES_FILE)

    @Synchronized
    fun strokes(key: String): List<PenStroke> {
        val out = ArrayList<PenStroke>()
        for (line in readLines()) {
            if (line.size < 6 || line[0] != TAG_PEN) continue
            if (unescape(line[1]) != key) continue
            val page = line[2].toIntOrNull() ?: continue
            val color = unescape(line[3]).takeIf { it.matches(COLOR_REGEX) } ?: DEFAULT_COLOR
            val width = line[4].toFloatOrNull()?.takeIf { it.isFinite() && it > 0f } ?: continue
            val points = parsePointList(line[5])
            if (points.isEmpty()) continue
            out.add(PenStroke(page, color, width, points))
        }
        return out
    }

    @Synchronized
    fun count(key: String): Int = strokes(key).size

    @Synchronized
    fun add(key: String, stroke: PenStroke): Boolean {
        val points = stroke.points.take(PenStroke.MAX_POINTS_PER_STROKE)
        if (points.isEmpty()) return false
        val safe = stroke.copy(
            color = stroke.color.takeIf { it.matches(COLOR_REGEX) } ?: DEFAULT_COLOR,
            width = stroke.width.takeIf { it.isFinite() && it > 0f } ?: 1f,
            points = points
        )
        val lines = readLines().toMutableList()
        lines.add(encodeLine(key, safe))
        writeLines(lines)
        return true
    }

    /** Removes the most recently added stroke of [key]. Returns false when there is none. */
    @Synchronized
    fun removeLast(key: String): Boolean {
        val lines = readLines().toMutableList()
        for (i in lines.indices.reversed()) {
            val line = lines[i]
            if (line.size < 6 || line[0] != TAG_PEN) continue
            if (unescape(line[1]) != key) continue
            lines.removeAt(i)
            writeLines(lines)
            return true
        }
        return false
    }

    @Synchronized
    fun clear(key: String) {
        val lines = readLines().filterNot { it.size >= 2 && it[0] == TAG_PEN && unescape(it[1]) == key }
        writeLines(lines)
    }

    @Synchronized
    fun replace(key: String, strokes: List<PenStroke>) {
        val lines = readLines().filterNot { it.size >= 2 && it[0] == TAG_PEN && unescape(it[1]) == key }.toMutableList()
        for (s in strokes) {
            val points = s.points.take(PenStroke.MAX_POINTS_PER_STROKE)
            if (points.isEmpty()) continue
            lines.add(encodeLine(key, s.copy(points = points)))
        }
        writeLines(lines)
    }

    private fun encodeLine(key: String, stroke: PenStroke): List<String> {
        val pts = StringBuilder(stroke.points.size * 12)
        for ((i, p) in stroke.points.withIndex()) {
            if (i > 0) pts.append(';')
            pts.append(formatFloat(p.x)).append(',').append(formatFloat(p.y))
        }
        return listOf(
            TAG_PEN,
            escape(key),
            stroke.page.toString(),
            escape(stroke.color),
            formatFloat(stroke.width),
            pts.toString()
        )
    }

    private fun formatFloat(v: Float): String = String.format(Locale.US, "%.4f", v)

    private fun parsePointList(text: String): List<PenPoint> {
        val out = ArrayList<PenPoint>()
        for (token in text.split(';')) {
            if (token.isEmpty()) continue
            val comma = token.indexOf(',')
            if (comma <= 0 || comma >= token.length - 1) continue
            val x = token.substring(0, comma).toFloatOrNull() ?: continue
            val y = token.substring(comma + 1).toFloatOrNull() ?: continue
            if (!x.isFinite() || !y.isFinite()) continue
            out.add(PenPoint(x, y))
            if (out.size >= PenStroke.MAX_POINTS_PER_STROKE) break
        }
        return out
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
            val tmp = File(rootDir, "$STROKES_FILE.tmp")
            tmp.writeText(sb.toString(), Charsets.UTF_8)
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Pen strokes are a convenience; never crash the viewer over them.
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
        const val STROKES_FILE = "pen_strokes.tsv"
        const val DEFAULT_COLOR = "#1565C0"
        private const val TAG_PEN = "P"
        private val COLOR_REGEX = Regex("#[0-9A-Fa-f]{6}")
    }
}
