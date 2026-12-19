package com.saebit.viewer

/**
 * v2.1.0 — 한글(.hwpx) 문서로 만들 내용의 간단한 모델.
 *
 * OCR 결과([OcrLayout])를 문단·표·그림 블록으로 정리해 [HwpxWriter]에 넘긴다. 안드로이드 클래스에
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

    /**
     * 표 하나. [headerRow]가 true면 첫 줄을 머리글로 굵게/어둡게 칠한다.
     * v2.2.0 — [colWeights]가 비어 있지 않으면 글자 수 대신 이 상대 비율로 열 너비를 정한다
     * (OCR 좌표에서 잰 실제 종이 위 열 너비).
     */
    data class Table(
        val rows: List<List<String>>,
        val headerRow: Boolean = false,
        val pageBreak: Boolean = false,
        val colWeights: List<Int> = emptyList()
    ) : HwpBlock()

    /**
     * v2.2.0 — 그래프·도표·도장처럼 글자가 아닌 부분을 잘라 넣는 그림 하나.
     * [data]는 PNG 등 인코딩된 이미지, [widthRatio]는 본문 폭 대비 그림 너비(0.15~1.0)다.
     */
    data class Image(
        val data: ByteArray,
        val mime: String = "image/png",
        val pixelWidth: Int = 0,
        val pixelHeight: Int = 0,
        val widthRatio: Float = 1f,
        val pageBreak: Boolean = false
    ) : HwpBlock() {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Image) return false
            return data.contentEquals(other.data) && mime == other.mime &&
                pixelWidth == other.pixelWidth && pixelHeight == other.pixelHeight &&
                widthRatio == other.widthRatio && pageBreak == other.pageBreak
        }

        override fun hashCode(): Int {
            var h = data.contentHashCode()
            h = 31 * h + mime.hashCode()
            h = 31 * h + pixelWidth
            h = 31 * h + pixelHeight
            h = 31 * h + widthRatio.hashCode()
            h = 31 * h + pageBreak.hashCode()
            return h
        }
    }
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
                is HwpBlock.Image -> append("[그림]\n")
            }
        }
    }
}
