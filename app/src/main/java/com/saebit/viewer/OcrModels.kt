package com.saebit.viewer

/**
 * v2.1.0 — OCR이 읽어 낸 글자와 위치. ML Kit 결과를 그대로 담는 안드로이드 없는 순수 Kotlin 모델이라
 * [OcrLayout]과 함께 단위 테스트에서 표·문단 배치를 검증할 수 있다.
 */
data class OcrWord(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

data class OcrLineBox(
    val text: String,
    val words: List<OcrWord>,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val height: Int get() = (bottom - top).coerceAtLeast(1)

    /** 따로 떨어진 단어가 2개 이상이고 사이 간격이 넓으면 표의 한 줄로 본다. */
    fun isTableRowCandidate(): Boolean {
        if (words.size < 2) return false
        val sorted = words.sortedBy { it.left }
        val threshold = maxOf(height * 1.15, 24.0)
        for (i in 1 until sorted.size) {
            val gap = sorted[i].left - sorted[i - 1].right
            if (gap >= threshold) return true
        }
        return false
    }
}

data class OcrPage(
    val width: Int,
    val height: Int,
    val lines: List<OcrLineBox>
) {
    /** 편집 화면에 보여 줄 줄 단위 평문. */
    fun plainText(): String = lines.joinToString("\n") { it.text }
}

/**
 * OCR 결과 페이지들을 한글 문서 블록(문단·표)으로 정리한다.
 *
 *  - 줄 하나를 문단 하나로 옮기고, 줄 사이가 넓으면 빈 문단을 끼워 문단 나눔을 살린다.
 *  - 첫 줄이 다른 줄보다 훨씬 크면 제목(HEADLINE)으로 본다.
 *  - 단어 사이 간격이 넓은 줄이 이어지면 표로 묶고, 단어 위치를 열 위치로 묶어 칸을 채운다.
 *  - 편집 화면에서 사용자가 고친 페이지는 줄 단위 평문을 문단으로만 만든다.
 */
object OcrLayout {

    fun toDocument(
        title: String,
        pages: List<OcrPage>,
        editedTexts: Map<Int, String>? = null
    ): HwpDocument {
        val blocks = ArrayList<HwpBlock>()
        for ((pageIndex, page) in pages.withIndex()) {
            val edited = editedTexts?.get(pageIndex)
            val originalText = page.plainText()
            val firstBlockIndex = blocks.size
            if (edited != null && edited != originalText) {
                val lines = edited.replace("\r\n", "\n").replace('\r', '\n').split("\n")
                for ((i, line) in lines.withIndex()) {
                    blocks.add(
                        HwpBlock.Para(
                            text = line.trimEnd(),
                            style = HwpParaStyle.BODY,
                            pageBreak = (i == 0 && pageIndex > 0)
                        )
                    )
                }
            } else {
                analyzePage(page, pageIndex > 0, blocks)
            }
            // 내용이 없어도 다음 쪽을 새 쪽에서 시작하도록
            if (blocks.size == firstBlockIndex && pageIndex > 0) {
                blocks.add(HwpBlock.Para(" ", HwpParaStyle.BODY, pageBreak = true))
            }
        }
        return HwpDocument(title = title, blocks = blocks)
    }

    private fun analyzePage(page: OcrPage, startNewPage: Boolean, out: MutableList<HwpBlock>) {
        val lines = page.lines.filter { it.text.isNotBlank() }
        if (lines.isEmpty()) return
        val heights = lines.map { it.height }.sorted()
        val median = heights[heights.size / 2].coerceAtLeast(1)

        var i = 0
        var first = true
        var prevBottom: Int? = null
        while (i < lines.size) {
            val line = lines[i]
            if (line.isTableRowCandidate()) {
                val group = ArrayList<OcrLineBox>()
                while (i < lines.size && lines[i].isTableRowCandidate()) {
                    group.add(lines[i])
                    i++
                }
                val rows = buildTableRows(group)
                if (rows.first.isNotEmpty()) {
                    out.add(
                        HwpBlock.Table(
                            rows = rows.first,
                            headerRow = rows.second,
                            pageBreak = startNewPage && first
                        )
                    )
                    first = false
                    prevBottom = group.last().bottom
                    continue
                }
                // 표로 만들지 못하면 보통 줄로 내려 준다.
                i -= group.size
            }

            val isHeadline = first && line.height >= median * 1.35 && line.text.length <= 60
            out.add(
                HwpBlock.Para(
                    text = line.text,
                    style = if (isHeadline) HwpParaStyle.HEADLINE else HwpParaStyle.BODY,
                    pageBreak = startNewPage && first
                )
            )
            first = false
            prevBottom?.let { pb ->
                val gap = line.top - pb
                if (gap > line.height * 1.6) {
                    out.add(HwpBlock.Para(" ", HwpParaStyle.BODY))
                }
            }
            prevBottom = line.bottom
            i++
        }
    }

    /**
     * 이어진 표 후보 줄들을 [rows]와 [headerRow]로 바꾼다.
     *  - 단어의 왼쪽 좌표를 기준으로 열을 묶는다(허용 오차 = 줄 높이의 1.6배).
     *  - 같은 열에 단어가 여러 개면 공백으로 이어 붙인다.
     */
    fun buildTableRows(group: List<OcrLineBox>): Pair<List<List<String>>, Boolean> {
        if (group.isEmpty()) return Pair(emptyList(), false)
        val allWords = group.flatMap { it.words.sortedBy { w -> w.left } }
        if (allWords.isEmpty()) return Pair(emptyList(), false)
        val tolerance = group.map { it.height }.maxOrNull()!!.toDouble() * 1.6

        val anchors = ArrayList<Int>()
        for (w in allWords.sortedBy { it.left }) {
            if (anchors.isEmpty() || w.left - anchors.last() > tolerance) anchors.add(w.left)
        }
        if (anchors.size < 2) return Pair(emptyList(), false)

        val rows = ArrayList<List<String>>()
        for (line in group) {
            val cells: List<ArrayList<String>> = List(anchors.size) { ArrayList() }
            for (w in line.words.sortedBy { it.left }) {
                var best = 0
                var bestDist = Int.MAX_VALUE
                for ((ci, ax) in anchors.withIndex()) {
                    val d = kotlin.math.abs(w.left - ax)
                    if (d < bestDist) {
                        bestDist = d
                        best = ci
                    }
                }
                cells[best].add(w.text)
            }
            rows.add(cells.map { it.joinToString(" ") })
        }
        val nonEmptyRows = rows.filter { r -> r.any { it.isNotBlank() } }
        if (nonEmptyRows.isEmpty()) return Pair(emptyList(), false)
        // 머리글 추정: 첫 줄이 글자 높이가 더 크거나, 첫 줄 뒤 첫 줄과 '---' 같은 구분이 아닐 때만.
        val header = group.size >= 2 && group.first().height > group.drop(1).map { it.height }.sorted()[0] * 1.1
        return Pair(nonEmptyRows, header)
    }
}
