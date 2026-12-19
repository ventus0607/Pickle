package com.saebit.viewer

import kotlin.math.abs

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
    val lines: List<OcrLineBox>,
    /** v2.2.0 — 글자가 아닌 부분(그래프·도표·도장·그림)을 잘라 담은 조각들. */
    val figures: List<OcrFigure> = emptyList()
) {
    /**
     * 편집 화면에 보여 줄 줄 단위 평문.
     * v2.2.0 — 그림 안에 들어간 글자(그래프 축 라벨 등)는 그림과 함께 통째로 들어가므로 뺀다.
     */
    fun plainText(): String {
        if (figures.isEmpty()) return lines.joinToString("\n") { it.text }
        return lines.filter { !OcrLayout.isInsideFigure(it, figures) }.joinToString("\n") { it.text }
    }
}

/**
 * OCR 결과 페이지들을 한글 문서 블록(문단·표·그림)으로 정리한다.
 *
 *  - 일반 문단은 `hp:p`로, 쪽 위→아래(Y좌표) 순서를 지켜 배치한다.
 *  - v2.2.0: 줄의 Y좌표가 겹치면 한 행으로 묶고 X좌표 컬럼 정렬이 반복되는 영역을 표([HwpBlock.Table])로
 *    검출한다([OcrTableDetector]). 표에 쓴 줄은 문단으로 다시 넣지 않는다.
 *  - v2.2.0: 글자가 아닌 그림 영역([OcrFigure])은 원래 Y위치 자리에 그림 블록([HwpBlock.Image])으로 넣는다.
 *    그림 안에 들어간 글자 줄은 그림과 겹치므로 따로 문단으로 넣지 않는다.
 *  - 줄 사이가 넓으면 빈 문단을 끼워 문단 나눔을 살리고, 첫 줄이 다른 줄보다 훨씬 크면 제목(HEADLINE)으로 본다.
 *  - 편집 화면에서 사용자가 고친 쪽은 사용자가 고친 글자를 쓴다. 줄 구성이 그대로면 그림은 원래 Y위치에,
 *    줄을 지우거나 더해 위치를 맞출 수 없으면 그림을 뒤에 순서대로 붙인다.
 */
object OcrLayout {

    /** 인식 결과 요약 — 문단(빈 줄 제외)·표·그림 개수. */
    data class Summary(val paragraphs: Int, val tables: Int, val figures: Int)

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
                analyzeEditedPage(page, pageIndex > 0, edited, blocks)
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

    /** 쪽 하나만 정리했을 때의 요약 (인식 결과 화면에 보여 주는 문단·표·그림 개수). */
    fun summarizePage(page: OcrPage): Summary {
        val blocks = ArrayList<HwpBlock>()
        analyzePage(page, startNewPage = false, out = blocks)
        return Summary(
            paragraphs = blocks.count { it is HwpBlock.Para && it.text.isNotBlank() },
            tables = blocks.count { it is HwpBlock.Table },
            figures = blocks.count { it is HwpBlock.Image }
        )
    }

    /** 문서 전체 요약. */
    fun summarize(doc: HwpDocument): Summary = Summary(
        paragraphs = doc.blocks.count { it is HwpBlock.Para && it.text.isNotBlank() },
        tables = doc.blocks.count { it is HwpBlock.Table },
        figures = doc.blocks.count { it is HwpBlock.Image }
    )

    internal fun isInsideFigure(line: OcrLineBox, figures: List<OcrFigure>): Boolean {
        if (figures.isEmpty()) return false
        val cx = (line.left + line.right) / 2
        val cy = (line.top + line.bottom) / 2
        for (f in figures) {
            if (cx >= f.left && cx <= f.right && cy >= f.top && cy <= f.bottom) return true
        }
        return false
    }

    private class PageItem(
        val top: Int,
        val bottom: Int,
        val order: Int,
        val line: OcrLineBox? = null,
        val editedText: String? = null,
        val table: OcrTableRegion? = null,
        val figure: OcrFigure? = null
    )

    private fun analyzePage(page: OcrPage, startNewPage: Boolean, out: MutableList<HwpBlock>) {
        val sortedLines = page.lines.filter { it.text.isNotBlank() }
            .sortedWith(compareBy({ it.top }, { it.left }))
        val figures = page.figures.sortedWith(compareBy({ it.top }, { it.left }))
        if (sortedLines.isEmpty() && figures.isEmpty()) return

        val median: Int = if (sortedLines.isEmpty()) 1 else {
            val heights = sortedLines.map { it.height }.sorted()
            heights[heights.size / 2].coerceAtLeast(1)
        }

        val tables = OcrTableDetector.detect(sortedLines, page.width, page.height)
        val tableByLine = HashMap<Int, OcrTableRegion>()
        for (t in tables) for (li in t.lineIndices) tableByLine[li] = t

        val items = ArrayList<PageItem>()
        var order = 0
        for ((i, line) in sortedLines.withIndex()) {
            if (tableByLine.containsKey(i)) continue
            if (isInsideFigure(line, figures)) continue
            items.add(PageItem(line.top, line.bottom, order++, line = line))
        }
        for (t in tables) items.add(PageItem(t.top, t.bottom, order++, table = t))
        for (f in figures) items.add(PageItem(f.top, f.bottom, order++, figure = f))
        items.sortWith(compareBy({ it.top }, { it.order }))

        var first = true
        var prevBottom: Int? = null
        var prevWasLine = false
        for (item in items) {
            val line = item.line
            if (line != null) {
                val isHeadline = first && line.height >= median * 1.35 && line.text.length <= 60
                out.add(
                    HwpBlock.Para(
                        text = line.text,
                        style = if (isHeadline) HwpParaStyle.HEADLINE else HwpParaStyle.BODY,
                        pageBreak = startNewPage && first
                    )
                )
                first = false
                if (prevWasLine) {
                    prevBottom?.let { pb ->
                        val gap = line.top - pb
                        if (gap > line.height * 1.6) {
                            out.add(HwpBlock.Para(" ", HwpParaStyle.BODY))
                        }
                    }
                }
                prevBottom = line.bottom
                prevWasLine = true
                continue
            }
            val table = item.table
            if (table != null) {
                out.add(
                    HwpBlock.Table(
                        rows = table.rows,
                        headerRow = table.headerRow,
                        pageBreak = startNewPage && first,
                        colWeights = table.columnWeights
                    )
                )
                first = false
                prevBottom = item.bottom
                prevWasLine = false
                continue
            }
            val fig = item.figure
            if (fig != null) {
                out.add(figureBlock(fig, page, pageBreak = startNewPage && first))
                first = false
                prevBottom = item.bottom
                prevWasLine = false
            }
        }
    }

    /**
     * 사용자가 글자를 고친 쪽. 고친 글자를 줄 단위 문단으로 쓰되,
     * 줄 수가 그대로면 원래 줄의 Y좌표를 써서 그림을 원래 자리에 끼워 넣는다.
     */
    private fun analyzeEditedPage(
        page: OcrPage,
        startNewPage: Boolean,
        edited: String,
        out: MutableList<HwpBlock>
    ) {
        val figures = page.figures.sortedWith(compareBy({ it.top }, { it.left }))
        val editableLines = page.lines.filter { it.text.isNotBlank() && !isInsideFigure(it, figures) }
        val editedLines = edited.replace("\r\n", "\n").replace('\r', '\n').split("\n")

        if (figures.isEmpty() || editedLines.size != editableLines.size) {
            for ((i, line) in editedLines.withIndex()) {
                out.add(
                    HwpBlock.Para(
                        text = line.trimEnd(),
                        style = HwpParaStyle.BODY,
                        pageBreak = startNewPage && i == 0
                    )
                )
            }
            // 줄을 지우거나 더해 Y 위치를 맞출 수 없으면 그림은 뒤에 순서대로 붙인다.
            if (figures.isNotEmpty()) {
                for ((i, fig) in figures.withIndex()) {
                    out.add(figureBlock(fig, page, pageBreak = startNewPage && editedLines.isEmpty() && i == 0))
                }
            }
            return
        }

        val items = ArrayList<PageItem>()
        var order = 0
        for ((i, line) in editableLines.withIndex()) {
            items.add(PageItem(line.top, line.bottom, order++, line = line, editedText = editedLines[i].trimEnd()))
        }
        for (f in figures) items.add(PageItem(f.top, f.bottom, order++, figure = f))
        items.sortWith(compareBy({ it.top }, { it.order }))

        var first = true
        for (item in items) {
            val fig = item.figure
            if (fig != null) {
                out.add(figureBlock(fig, page, pageBreak = startNewPage && first))
            } else {
                out.add(
                    HwpBlock.Para(
                        text = item.editedText ?: "",
                        style = HwpParaStyle.BODY,
                        pageBreak = startNewPage && first
                    )
                )
            }
            first = false
        }
    }

    private fun figureBlock(fig: OcrFigure, page: OcrPage, pageBreak: Boolean): HwpBlock.Image {
        val ratio = if (page.width > 0) fig.width.toFloat() / page.width.toFloat() else 0.6f
        return HwpBlock.Image(
            data = fig.bytes,
            mime = fig.mime,
            pixelWidth = fig.pixelWidth,
            pixelHeight = fig.pixelHeight,
            widthRatio = ratio.coerceIn(0.15f, 1f),
            pageBreak = pageBreak
        )
    }

    /**
     * 이어진 표 후보 줄들을 [rows]와 [headerRow]로 바꾼다(옛 API — v2.2.0 [OcrTableDetector]를 쓴다).
     */
    fun buildTableRows(group: List<OcrLineBox>): Pair<List<List<String>>, Boolean> {
        if (group.isEmpty()) return Pair(emptyList(), false)
        val sorted = group.sortedWith(compareBy({ it.top }, { it.left }))
        val region = OcrTableDetector.detect(sorted).firstOrNull() ?: return Pair(emptyList(), false)
        return Pair(region.rows, region.headerRow)
    }
}
