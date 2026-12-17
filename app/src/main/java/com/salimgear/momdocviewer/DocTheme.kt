package com.salimgear.momdocviewer

/**
 * 눈 편한 읽기 모드: the three reading themes the viewer can switch between.
 *
 * The theme only repaints the HTML page (HWP / HWPX / DOCX / XLSX / CSV / TXT), which is what
 * the user reads late at night; a PDF's own pages keep their printed colours.
 */
enum class DocTheme(
    val label: String,
    val shortLabel: String,
    val pageBackground: String,
    val sheetBackground: String,
    val textColor: String,
    val mutedColor: String,
    val linkColor: String,
    val borderColor: String
) {
    NORMAL(
        label = "기본 (흰 배경)",
        shortLabel = "☀️ 기본",
        pageBackground = "#E7EAEE",
        sheetBackground = "#FFFFFF",
        textColor = "#111111",
        mutedColor = "#3B3F46",
        linkColor = "#0B57D0",
        borderColor = "#444444"
    ),
    SEPIA(
        label = "눈 보호 (따뜻한 세피아)",
        shortLabel = "🌤 눈 보호",
        pageBackground = "#D9CCB4",
        sheetBackground = "#FBF2DF",
        textColor = "#3A2C18",
        mutedColor = "#5E4A2E",
        linkColor = "#8A4B12",
        borderColor = "#8C7A5C"
    ),
    DARK(
        label = "다크 모드 (어두운 배경)",
        shortLabel = "🌙 다크",
        pageBackground = "#0F1113",
        sheetBackground = "#1C1F23",
        textColor = "#E8E9EA",
        mutedColor = "#B9BEC6",
        linkColor = "#7FB2FF",
        borderColor = "#4A5058"
    );

    /** CSS appended after the base page CSS so it wins on equal specificity. */
    fun overlayCss(): String {
        val dark = this == DARK
        return buildString {
        append("html { background:").append(pageBackground).append("; }\n")
        append("body { background:").append(pageBackground).append("; color:").append(textColor).append("; }\n")
        append(".sheet { background:").append(sheetBackground).append("; ")
        append("box-shadow:0 2px 10px rgba(0,0,0,")
            .append(if (dark) "0.55" else "0.22").append("); }\n")
        append("h1, h2, h3, .sheet-title { color:").append(textColor).append("; }\n")
        append(".sheet-meta, .sheet-index { color:").append(mutedColor).append("; }\n")
        append("a.inlink { color:").append(linkColor).append(" !important; }\n")
        append("td, th { border-color:").append(borderColor).append("; }\n")
        append("div.sheet-warn { background:")
            .append(if (dark) "#3A3320" else "#FFF4D6").append("; color:")
            .append(if (dark) "#F0E3BC" else "#4A3200").append("; }\n")
        if (dark) {
            append("img.pic { background:#FFFFFF; }\n")
        }
        }
    }

    fun next(): DocTheme = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromName(name: String?): DocTheme =
            entries.firstOrNull { it.name == name } ?: NORMAL
    }
}
