package com.saebit.viewer

/**
 * v2.1.0 — 한글(.hwpx) 문서로 만들 내용의 간단한 모델.
 *
 * OCR 결과([OcrLayout])를 문단·표 블록으로 정리해 [HwpxWriter]에 넘긴다. 안드로이드 클래스에
 * 기대지 않는 순수 Kotlin이라 호스트 JVM 단위 테스트에서 [HwpxWriter] → [HwpxParser] 왕복을
 * 그대로 검증할 수 있다.
 */
sealed class HwpBlock {
    /** 문단 하나. [pageBreak]가 true면 이 문단부터 새 쪽을 시작한다. */
    data class Para(
        val text: String,
        val style: HwpParaStyle = HwpParaStyle.BODY,
        val pageBreak: Boolean = false
    ) : HwpBlock()

    /** 표 하나. [headerRow]가 true면 첫 줄을 머리글로 굵게/어둡게 칠한다. */
    data class Table(
        val rows: List<List<String>>,
        val headerRow: Boolean = false,
        val pageBreak: Boolean = false
    ) : HwpBlock()
}

enum class HwpParaStyle(val charId: Int, val height: Int, val align: Int) {
    TITLE(HwpxWriter.CHAR_TITLE, 1900, HwpxWriter.PARA_CENTER),
    HEADLINE(HwpxWriter.CHAR_HEADLINE, 1300, HwpxWriter.PARA_LEFT),
    BODY(HwpxWriter.CHAR_BODY, 1000, HwpxWriter.PARA_LEFT),
    CAPTION(HwpxWriter.CHAR_CAPTION, 850, HwpxWriter.PARA_LEFT)
}

/** HWPX로 만들 문서 한 개. [title]은 미리보기 텍스트와 속성에만 쓰인다. */
data class HwpDocument(
    val title: String,
    val blocks: List<HwpBlock>
) {
    /** 문서 전체의 평문 (미리보기·테스트용). */
    fun plainText(): String = buildString {
        for (block in blocks) {
            when (block) {
                is HwpBlock.Para -> append(block.text).append('\n')
                is HwpBlock.Table -> {
                    for (row in block.rows) append(row.joinToString("\t")).append('\n')
                }
            }
        }
    }
}
