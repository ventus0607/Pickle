package com.saebit.viewer

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * v2.2.0 — OCR 좌표로 표를 찾은 결과 하나.
 *
 *  - [rows]: 행마다 칸 글자 목록(빈 칸은 "").
 *  - [left]..[bottom]: 쪽 이미지 픽셀 좌표의 표 전체 사각형. 그래프·그림 검출에서 표 내부를 빼는 데 쓴다.
 *  - [columnWeights]: 종이에서 잰 열 너비의 상대값. [HwpxWriter]가 이 비율로 열 너비를 정한다.
 *  - [lineIndices]: [detect]에 넘긴 줄 목록에서 이 표에 들어간 줄의 번호.
 */
data class OcrTableRegion(
    val rows: List<List<String>>,
    val headerRow: Boolean,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val columnWeights: List<Int>,
    val lineIndices: Set<Int> = emptySet()
) {
    val rect: OcrRect get() = OcrRect(left, top, right, bottom)
}

/**
 * v2.2.0 — ML Kit 한국어 OCR의 `boundingBox` 좌표만으로 표를 찾아 행·열로 정리한다.
 *
 *  1. 세로(Y) 좌표가 겹치는 줄들을 한 **행**으로 묶는다. ML Kit가 표의 한 줄을 칸마다
 *     다른 `Text.Line`으로 돌려줘도(같은 Y, 다른 X) 한 행으로 합쳐진다.
 *  2. 한 줄 안에서 단어 사이 간격이 글자 높이보다 넓으면 **칸**이 나뉜 것으로 본다.
 *  3. 칸이 2개 이상인 행이 이어지면서 **칸의 왼쪽 X좌표가 다음 행에서도 반복**(허용 오차 안)되면
 *     그 묶음을 표로 본다. 열이 2개 이상, 행이 2개 이상이고 적어도 두 열이 두 행 이상에서
 *     같은 X에 놓여야 표로 인정한다(문단의 넓은 띄어쓰기와 구분).
 *  4. 열 너비는 실제 X좌표 간격으로 정한다.
 *
 * 안드로이드에 기대지 않는 순수 Kotlin이라 호스트 JVM 단위 테스트에서 검증한다.
 */
object OcrTableDetector {

    private data class Cell(
        val text: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val lineIndex: Int
    )

    private class Row(
        val cells: List<Cell>,
        val top: Int,
        val bottom: Int,
        val height: Int,
        val lineIndices: List<Int>
    ) {
        val multiCell: Boolean get() = cells.size >= 2
    }

    /**
     * [lines]에서 표 영역들을 찾는다. [lineIndices]는 [lines]의 인덱스다.
     * 표는 위→아래 순서로 돌려준다.
     */
    fun detect(lines: List<OcrLineBox>, pageWidth: Int = 0, pageHeight: Int = 0): List<OcrTableRegion> {
        if (lines.isEmpty()) return emptyList()
        val rows = buildRows(lines)
        if (rows.isEmpty()) return emptyList()

        val result = ArrayList<OcrTableRegion>()
        var run = ArrayList<Row>()
        var anchors = ArrayList<Int>()

        fun tolerance(row: Row): Int = max(14, (row.height * 0.9).roundToInt().coerceAtLeast(14))

        fun matchedCount(row: Row, tol: Int): Int {
            var n = 0
            for (c in row.cells) {
                if (anchors.any { abs(it - c.left) <= tol }) n++
            }
            return n
        }

        fun closeRun() {
            val region = toRegion(run, anchors, pageWidth)
            if (region != null) result.add(region)
            run = ArrayList()
            anchors = ArrayList()
        }

        for (row in rows) {
            if (!row.multiCell) {
                closeRun()
                continue
            }
            val tol = tolerance(row)
            if (run.isEmpty()) {
                run.add(row)
                anchors = ArrayList()
                for (c in row.cells.sortedBy { it.left }) {
                    if (anchors.none { abs(it - c.left) <= tol }) anchors.add(c.left)
                }
                continue
            }
            val matched = matchedCount(row, tol)
            val enough = matched >= 2 && matched * 2 >= row.cells.size
            if (enough) {
                run.add(row)
                // 새 열을 여는 칸이 있으면 기준 X를 늘려 준다.
                for (c in row.cells.sortedBy { it.left }) {
                    if (anchors.none { abs(it - c.left) <= tol }) anchors.add(c.left)
                }
            } else {
                closeRun()
                run.add(row)
                anchors = ArrayList()
                for (c in row.cells.sortedBy { it.left }) {
                    if (anchors.none { abs(it - c.left) <= tol }) anchors.add(c.left)
                }
            }
        }
        closeRun()
        return result
    }

    /** 표로 인정되는 묶음이면 [OcrTableRegion]으로, 아니면 null. */
    private fun toRegion(rowsIn: List<Row>, anchorsIn: List<Int>, pageWidth: Int = 0): OcrTableRegion? {
        if (rowsIn.size < 2) return null
        if (rowsIn.count { it.multiCell } < 2) return null
        val tol = rowsIn.maxOf { toleranceOf(it) }
        // 허용 오차 안에 있는 기준 X는 한 열로 합친다.
        val anchors = ArrayList<Int>()
        for (a in anchorsIn.sorted()) {
            if (anchors.isEmpty() || a - anchors.last() > tol) anchors.add(a)
        }
        if (anchors.size < 2) return null

        // 두 행 이상에서 반복되는 열이 2개 이상이어야 진짜 표다.
        var repeatedColumns = 0
        for (anchor in anchors) {
            val rowsWith = rowsIn.count { row -> row.cells.any { abs(it.left - anchor) <= tol } }
            if (rowsWith >= 2) repeatedColumns++
        }
        if (repeatedColumns < 2) return null

        val cols = anchors.size
        val rows = ArrayList<List<String>>()
        var left = Int.MAX_VALUE
        var top = Int.MAX_VALUE
        var right = Int.MIN_VALUE
        var bottom = Int.MIN_VALUE
        val maxCellRight = IntArray(cols) { Int.MIN_VALUE }
        val lineIndices = LinkedHashSet<Int>()

        for (row in rowsIn) {
            val cells = Array(cols) { ArrayList<String>() }
            for (c in row.cells) {
                var best = 0
                var bestDist = Int.MAX_VALUE
                for ((ci, ax) in anchors.withIndex()) {
                    val d = abs(c.left - ax)
                    if (d < bestDist) {
                        bestDist = d
                        best = ci
                    }
                }
                if (c.text.isNotBlank()) cells[best].add(c.text.trim())
                left = min(left, c.left)
                top = min(top, c.top)
                right = max(right, c.right)
                bottom = max(bottom, c.bottom)
                maxCellRight[best] = max(maxCellRight[best], c.right)
            }
            lineIndices.addAll(row.lineIndices)
            rows.add(cells.map { it.joinToString(" ") })
        }
        if (rows.isEmpty()) return null

        // 열 너비 상대값: 다음 열의 기준 X까지의 거리.
        // 마지막 열은 쪽 너비를 알면 왼쪽 여백을 거울처럼 빼서, 모르면 글자 오른쪽 끝까지로 잡는다.
        val weights = IntArray(cols)
        for (i in 0 until cols) {
            weights[i] = if (i < cols - 1) {
                max(1, anchors[i + 1] - anchors[i])
            } else if (pageWidth > 0) {
                max(1, pageWidth - left - anchors[i])
            } else {
                max(1, max(right - anchors[i], if (maxCellRight[i] > Int.MIN_VALUE) maxCellRight[i] - anchors[i] else 1))
            }
        }
        val firstHeight = rowsIn.first().height
        val restMin = rowsIn.drop(1).minOf { it.height }
        val header = rowsIn.size >= 2 && firstHeight > restMin * 1.1
        return OcrTableRegion(
            rows = rows,
            headerRow = header,
            left = left,
            top = top,
            right = max(right, left + 1),
            bottom = max(bottom, top + 1),
            columnWeights = weights.toList(),
            lineIndices = lineIndices
        )
    }

    private fun toleranceOf(row: Row): Int = max(14, (row.height * 0.9).roundToInt().coerceAtLeast(14))

    /** Y가 겹치는 줄을 한 행으로 묶고, 줄 안 단어를 간격 기준으로 칸으로 나눈다. */
    private fun buildRows(lines: List<OcrLineBox>): List<Row> {
        data class Work(var top: Int, var bottom: Int, var height: Int, val lineIdx: MutableList<Int>)

        val order = lines.indices.sortedWith(compareBy({ lines[it].top }, { lines[it].left }))
        val work = ArrayList<Work>()
        for (idx in order) {
            val line = lines[idx]
            val lineH = line.height
            var best = -1
            var bestDelta = Int.MAX_VALUE
            for (r in work.indices) {
                val w = work[r]
                val overlap = min(w.bottom, line.bottom) - max(w.top, line.top)
                val minH = min(w.height, lineH).coerceAtLeast(1)
                val sameRow = overlap >= minH * 0.45 ||
                    abs(((w.top + w.bottom) / 2) - ((line.top + line.bottom) / 2)) <= max(w.height, lineH) * 0.5
                if (!sameRow) continue
                val delta = abs(((w.top + w.bottom) / 2) - ((line.top + line.bottom) / 2))
                if (delta < bestDelta) {
                    bestDelta = delta
                    best = r
                }
            }
            if (best >= 0) {
                val w = work[best]
                w.top = min(w.top, line.top)
                w.bottom = max(w.bottom, line.bottom)
                w.height = max(w.height, lineH)
                w.lineIdx.add(idx)
            } else {
                work.add(Work(line.top, line.bottom, lineH, ArrayList(listOf(idx))))
            }
        }
        work.sortBy { it.top }
        val out = ArrayList<Row>()
        for (w in work) {
            val cells = ArrayList<Cell>()
            val gapLimit = max(16, (w.height * 1.15).roundToInt())
            for (idx in w.lineIdx) {
                val line = lines[idx]
                val words = line.words.filter { it.text.isNotBlank() }.sortedBy { it.left }
                if (words.isEmpty()) {
                    if (line.text.isNotBlank()) {
                        cells.add(Cell(line.text.trim(), line.left, line.top, line.right, line.bottom, idx))
                    }
                    continue
                }
                var start = 0
                for (i in 1..words.size) {
                    if (i == words.size || words[i].left - words[i - 1].right >= gapLimit) {
                        val grp = words.subList(start, i)
                        cells.add(
                            Cell(
                                text = grp.joinToString(" ") { it.text.trim() },
                                left = grp.minOf { it.left },
                                top = grp.minOf { it.top },
                                right = grp.maxOf { it.right },
                                bottom = grp.maxOf { it.bottom },
                                lineIndex = idx
                            )
                        )
                        start = i
                    }
                }
            }
            cells.sortBy { it.left }
            out.add(Row(cells, w.top, w.bottom, w.height, w.lineIdx.toList()))
        }
        return out
    }

    /** [OcrPage]의 표 영역들 — 그래프 검출에서 표 내부를 글자 영역으로 빼는 데 쓴다. */
    fun detectIn(page: OcrPage): List<OcrTableRegion> {
        val lines = page.lines.filter { it.text.isNotBlank() }
            .sortedWith(compareBy({ it.top }, { it.left }))
        return detect(lines, page.width, page.height)
    }
}
