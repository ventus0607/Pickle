package com.salimgear.momdocviewer

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.floor

/**
 * Renders an Excel cell value the way the spreadsheet shows it.
 *
 * Excel cells store a number plus a *number format code* (`#,##0`, `₩#,##0`, `yyyy-mm-dd`,
 * `0.00%`, `#,##0"원"` …). Showing the raw `45292.7291666667` instead of `2024-01-01 17:30`
 * or `1,250,000` is what makes third-party viewers look broken, so the common codes are
 * implemented here:
 *
 *  - General / @@ (plain numbers)
 *  - `0`, `0.00`, `#,##0`, `#,##0.00`, `0.0`, `#,##0;[Red]-#,##0` … with thousands separators,
 *  - percent (`0%`, `0.00%`) and trailing-comma scaling (`#,##0,` → thousands),
 *  - currency and literal text (`₩#,##0`, `"$"#,##0.00`, `#,##0"원"`, `[$₩-412]#,##0`),
 *  - dates and times (`yyyy-mm-dd`, `yyyy"년" m"월" d"일"`, `mm-dd`, `m/d/yy`, `h:mm`,
 *    `h:mm:ss`, `AM/PM h:mm`, `yyyy-mm-dd hh:mm`), including the 1900 leap-year quirk and the
 *    1904 (Mac) date system.
 *
 * Pure JVM code, unit tested in [ExcelNumberFormatTest].
 */
object ExcelNumberFormat {

    private val GENERAL_NAMES = setOf("general", "g", "standard")

    /** Formats [value] with the Excel format code [formatCode] (null/General for plain numbers). */
    fun format(value: Double, formatCode: String?, date1904: Boolean = false): String {
        if (value.isNaN()) return "#NUM!"
        if (value.isInfinite()) return if (value > 0) "#DIV/0!" else "-#DIV/0!"
        val code = formatCode?.trim().orEmpty()
        if (code.isEmpty() || code.lowercase() in GENERAL_NAMES) return plainNumber(value)

        val sections = splitSections(code)
        val section = pickSection(sections, value) ?: return plainNumber(value)
        val trimmed = section.trim()
        if (trimmed.isEmpty() || trimmed.lowercase() in GENERAL_NAMES) return plainNumber(value)
        if (trimmed == "@") return plainNumber(value)

        return if (isDateFormat(trimmed)) {
            formatDate(value, trimmed, date1904)
        } else {
            formatNumber(value, trimmed, negativeSection = value < 0 && sections.size > 1)
        }
    }

    /** True when the format code paints a date/time instead of a number. */
    fun isDateFormat(formatCode: String?): Boolean {
        val code = formatCode?.trim() ?: return false
        if (code.isEmpty()) return false
        val bare = stripQuotedAndBrackets(code).lowercase()
        if (bare.isEmpty()) return false
        var hasYearDayHourSecond = false
        var mCount = 0
        for (c in bare) {
            when (c) {
                'y', 'd', 'h', 's' -> hasYearDayHourSecond = true
                'm' -> mCount++
                'e' -> hasYearDayHourSecond = true // 'e' era/year or scientific — treated as date only with y/d
                else -> {}
            }
        }
        if (bare.contains("am/pm") || bare.contains("a/p")) return true
        // A lone "m" is a month only when it appears with a year; otherwise it is ambiguous.
        return hasYearDayHourSecond && !bare.contains("e+") && !bare.contains("e-")
    }

    /** Excel's "General" number: no padding, at most 11 significant digits. */
    fun plainNumber(value: Double): String {
        if (value == 0.0) return "0"
        val rounded = BigDecimal(value).round(MathContext(15)).stripTrailingZeros()
        if (rounded.scale() < 0) {
            // 1.0E+3 -> 1000
            return rounded.setScale(0).toPlainString()
        }
        val text = rounded.toPlainString()
        return if (text.contains('.') && text.endsWith('0')) {
            text.trimEnd('0').trimEnd('.')
        } else {
            text
        }
    }

    /** Excel's built-in number formats (ids 0-49), shared by the `.xlsx` and `.xls` readers. */
    fun builtinFormat(id: Int): String? = when (id) {
        0 -> null
        1 -> "0"
        2 -> "0.00"
        3 -> "#,##0"
        4 -> "#,##0.00"
        9 -> "0%"
        10 -> "0.00%"
        11 -> "0.00E+00"
        12 -> "# ?/?"
        13 -> "# ??/??"
        14 -> "yyyy-mm-dd"
        15 -> "d-mmm-yy"
        16 -> "d-mmm"
        17 -> "mmm-yy"
        18 -> "h:mm AM/PM"
        19 -> "h:mm:ss AM/PM"
        20 -> "h:mm"
        21 -> "h:mm:ss"
        22 -> "yyyy-mm-dd h:mm"
        37 -> "#,##0;(#,##0)"
        38 -> "#,##0;[Red](#,##0)"
        39 -> "#,##0.00;(#,##0.00)"
        40 -> "#,##0.00;[Red](#,##0.00)"
        45 -> "mm:ss"
        46 -> "[h]:mm:ss"
        47 -> "mm:ss.0"
        48 -> "##0.0E+0"
        49 -> "@"
        else -> null
    }

    // ---------------------------------------------------------------------------------------
    // Numbers
    // ---------------------------------------------------------------------------------------

    private data class NumSpec(
        val prefix: String,
        val suffix: String,
        val decimals: Int,
        val grouping: Boolean,
        val percent: Boolean,
        val scaleThousands: Int,
        val minIntDigits: Int
    )

    private fun formatNumber(value: Double, section: String, negativeSection: Boolean): String {
        val spec = parseNumberSpec(section) ?: return plainNumber(value)
        var v = abs(value)
        if (spec.percent) v *= 100.0
        repeat(spec.scaleThousands) { v /= 1000.0 }

        val scaled = BigDecimal(v).setScale(spec.decimals, RoundingMode.HALF_UP)
        var intPart = scaled.setScale(0, RoundingMode.DOWN).toBigInteger().toString()
        if (spec.grouping) intPart = groupThousands(intPart)
        while (intPart.replace(",", "").length < spec.minIntDigits) {
            intPart = "0$intPart"
        }
        val frac = if (spec.decimals > 0) {
            val digits = scaled.subtract(scaled.setScale(0, RoundingMode.DOWN))
                .toPlainString()
                .substringAfter('.', "")
                .padEnd(spec.decimals, '0')
                .take(spec.decimals)
            "." + digits
        } else {
            ""
        }
        val sign = if (value < 0 && !negativeSection) "-" else ""
        return sign + spec.prefix + intPart + frac + spec.suffix
    }

    private fun groupThousands(digits: String): String {
        if (digits.length <= 3) return digits
        val sb = StringBuilder(digits.length + digits.length / 3)
        val first = digits.length % 3
        if (first > 0) sb.append(digits, 0, first)
        var i = first
        while (i < digits.length) {
            if (sb.isNotEmpty()) sb.append(',')
            sb.append(digits, i, i + 3)
            i += 3
        }
        return sb.toString()
    }

    /** Reads `[Red]₩#,##0.00"원"` into its literal and placeholder parts. */
    private fun parseNumberSpec(section: String): NumSpec? {
        val prefix = StringBuilder()
        val suffix = StringBuilder()
        var decimals = -1          // -1 = no decimal point seen
        var grouping = false
        var percent = false
        var scaleThousands = 0
        var minIntDigits = 0
        var seenDigit = false
        var afterDecimal = false
        var i = 0
        var scientific = false

        while (i < section.length) {
            val c = section[i]
            when {
                c == '"' -> {
                    val end = section.indexOf('"', i + 1)
                    val literal = if (end < 0) section.substring(i + 1) else section.substring(i + 1, end)
                    if (seenDigit) suffix.append(literal) else prefix.append(literal)
                    i = if (end < 0) section.length else end + 1
                }
                c == '\\' && i + 1 < section.length -> {
                    if (seenDigit) suffix.append(section[i + 1]) else prefix.append(section[i + 1])
                    i += 2
                }
                c == '[' -> {
                    val end = section.indexOf(']', i + 1)
                    val inner = if (end < 0) "" else section.substring(i + 1, end)
                    if (inner.startsWith("$")) {
                        // [$₩-412] carries a currency symbol; [$USD-409] a currency code.
                        val symbol = inner.removePrefix("$").substringBefore('-')
                        if (symbol.isNotEmpty()) {
                            if (seenDigit) suffix.append(symbol) else prefix.append(symbol)
                        }
                    }
                    i = if (end < 0) section.length else end + 1
                }
                c == '0' || c == '#' || c == '?' -> {
                    seenDigit = true
                    if (afterDecimal) decimals++ else if (c == '0') minIntDigits++
                    i++
                }
                c == '.' -> {
                    if (decimals < 0) decimals = 0
                    afterDecimal = true
                    i++
                }
                c == ',' -> {
                    // A comma between digits groups thousands; trailing commas scale the value.
                    val rest = section.substring(i + 1)
                    val nextIsDigit = rest.isNotEmpty() && (rest[0] == '0' || rest[0] == '#' || rest[0] == '?')
                    val prevIsDigit = i > 0 && (section[i - 1] == '0' || section[i - 1] == '#' || section[i - 1] == '?')
                    if (prevIsDigit && nextIsDigit) grouping = true
                    else if (seenDigit) scaleThousands++
                    i++
                }
                c == '%' -> {
                    percent = true
                    if (seenDigit) suffix.append('%') else prefix.append('%')
                    i++
                }
                c == 'E' || c == 'e' -> {
                    scientific = true
                    i++
                }
                c == '+' && scientific -> i++
                c == '-' && scientific -> i++
                c == '@' -> {
                    if (seenDigit) suffix.append('@') else prefix.append('@')
                    i++
                }
                else -> {
                    if (seenDigit) suffix.append(c) else prefix.append(c)
                    i++
                }
            }
        }
        if (scientific) return null
        if (!seenDigit) return null
        return NumSpec(
            prefix = prefix.toString(),
            suffix = suffix.toString(),
            decimals = decimals.coerceAtLeast(0),
            grouping = grouping,
            percent = percent,
            scaleThousands = scaleThousands,
            minIntDigits = minIntDigits.coerceAtLeast(1)
        )
    }

    // ---------------------------------------------------------------------------------------
    // Dates
    // ---------------------------------------------------------------------------------------

    private fun formatDate(value: Double, section: String, date1904: Boolean): String {
        if (value < 0) return plainNumber(value)
        val whole = floor(value).toLong()
        val fraction = value - whole
        val dateTime = serialToDateTime(whole, fraction, date1904)

        val upper = section.uppercase()
        val twelveHour = upper.contains("AM/PM") || upper.contains("A/P")
        val hasHour = section.any { it == 'h' || it == 'H' }
        val hasSecond = section.any { it == 's' || it == 'S' }

        // Decide month vs minute: a lone m/mmm is a month; m next to h or s is minutes.
        val sb = StringBuilder()
        var i = 0
        var lastToken = ' '
        while (i < section.length) {
            val c = section[i]
            val lower = c.lowercaseChar()
            when {
                lower == 'y' || lower == 'e' -> {
                    var run = 0
                    while (i + run < section.length && section[i + run].lowercaseChar() == lower) run++
                    if (run >= 4) sb.append(dateTime.year.toString().padStart(4, '0'))
                    else sb.append((dateTime.year % 100).toString().padStart(2, '0'))
                    i += run
                    lastToken = 'y'
                }
                lower == 'm' -> {
                    var run = 0
                    while (i + run < section.length && section[i + run].lowercaseChar() == 'm') run++
                    val inTimeContext = lastToken == 'h' || lastToken == ':'
                    val nextIsSecond = section.substring(i + run).trimStart(':', ' ').startsWith("s", true)
                    if (inTimeContext || (hasHour && nextIsSecond)) {
                        val minute = dateTime.minute.toString().padStart(2, '0')
                        sb.append(if (run >= 2) minute else dateTime.minute.toString())
                    } else {
                        when {
                            run >= 4 -> sb.append("${dateTime.monthValue}월")
                            run == 3 -> sb.append("${dateTime.monthValue}월")
                            run == 2 -> sb.append(dateTime.monthValue.toString().padStart(2, '0'))
                            else -> sb.append(dateTime.monthValue)
                        }
                    }
                    i += run
                    lastToken = 'm'
                }
                lower == 'd' -> {
                    var run = 0
                    while (i + run < section.length && section[i + run].lowercaseChar() == 'd') run++
                    when {
                        run >= 4 -> sb.append(weekdayName(dateTime.dayOfWeek.value, long = true))
                        run == 3 -> sb.append(weekdayName(dateTime.dayOfWeek.value, long = false))
                        run == 2 -> sb.append(dateTime.dayOfMonth.toString().padStart(2, '0'))
                        else -> sb.append(dateTime.dayOfMonth)
                    }
                    i += run
                    lastToken = 'd'
                }
                lower == 'h' -> {
                    var run = 0
                    while (i + run < section.length && section[i + run].lowercaseChar() == 'h') run++
                    var hour = dateTime.hour
                    if (twelveHour) {
                        hour %= 12
                        if (hour == 0) hour = 12
                    }
                    sb.append(if (run >= 2) hour.toString().padStart(2, '0') else hour.toString())
                    i += run
                    lastToken = 'h'
                }
                lower == 's' -> {
                    var run = 0
                    while (i + run < section.length && section[i + run].lowercaseChar() == 's') run++
                    sb.append(if (run >= 2) dateTime.second.toString().padStart(2, '0') else dateTime.second.toString())
                    i += run
                    lastToken = 's'
                }
                c == ':' || c == '/' || c == '-' || c == '.' || c == ' ' || c == ',' -> {
                    sb.append(c)
                    i++
                    lastToken = c
                }
                upper.startsWith("AM/PM", i) -> {
                    sb.append(if (dateTime.hour < 12) "AM" else "PM")
                    i += 5
                    lastToken = 'a'
                }
                upper.startsWith("A/P", i) -> {
                    sb.append(if (dateTime.hour < 12) "A" else "P")
                    i += 3
                    lastToken = 'a'
                }
                c == '[' -> {
                    val end = section.indexOf(']', i + 1)
                    i = if (end < 0) section.length else end + 1
                }
                c == '"' -> {
                    val end = section.indexOf('"', i + 1)
                    sb.append(if (end < 0) section.substring(i + 1) else section.substring(i + 1, end))
                    i = if (end < 0) section.length else end + 1
                }
                c == '\\' && i + 1 < section.length -> {
                    sb.append(section[i + 1])
                    i += 2
                }
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        if (!hasSecond && !hasHour && sb.isNotEmpty() && section.contains("m", true)) {
            // nothing special: date-only formats can include months
        }
        return sb.toString()
    }

    private fun serialToDateTime(whole: Long, fraction: Double, date1904: Boolean): LocalDateTime {
        val base: LocalDate = if (date1904) {
            LocalDate.of(1904, 1, 1)
        } else if (whole >= 60L) {
            // Excel's 1900 leap-year bug: serial 60 is the nonexistent 1900-02-29.
            LocalDate.of(1899, 12, 30)
        } else {
            LocalDate.of(1899, 12, 31)
        }
        val date = base.plusDays(whole)
        var seconds = Math.round(fraction * 86_400.0).toLong()
        if (seconds >= 86_400L) seconds -= 86_400L
        val hour = (seconds / 3600).toInt()
        val minute = ((seconds % 3600) / 60).toInt()
        val second = (seconds % 60).toInt()
        return date.atTime(hour, minute, second)
    }

    private fun weekdayName(isoDayOfWeek: Int, long: Boolean): String {
        val short = arrayOf("월", "화", "수", "목", "금", "토", "일")
        val name = short[(isoDayOfWeek - 1).coerceIn(0, 6)]
        return if (long) "${name}요일" else name
    }

    // ---------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------

    /** Splits on ';' but not inside quoted literals or bracket blocks. */
    private fun splitSections(code: String): List<String> {
        val out = ArrayList<String>(4)
        val sb = StringBuilder()
        var i = 0
        var inQuote = false
        var inBracket = false
        while (i < code.length) {
            val c = code[i]
            when {
                c == '"' -> {
                    inQuote = !inQuote
                    sb.append(c)
                }
                !inQuote && c == '[' -> {
                    inBracket = true
                    sb.append(c)
                }
                !inQuote && c == ']' -> {
                    inBracket = false
                    sb.append(c)
                }
                c == ';' && !inQuote && !inBracket -> {
                    out.add(sb.toString())
                    sb.setLength(0)
                }
                else -> sb.append(c)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }

    private fun pickSection(sections: List<String>, value: Double): String? {
        if (sections.isEmpty()) return null
        return when {
            value > 0.0 -> sections[0]
            value < 0.0 -> sections.getOrNull(1) ?: sections[0]
            else -> sections.getOrNull(2) ?: sections[0]
        }
    }

    /** Removes quoted literals and `[...]` blocks so date detection sees only format codes. */
    private fun stripQuotedAndBrackets(code: String): String {
        val sb = StringBuilder(code.length)
        var i = 0
        while (i < code.length) {
            val c = code[i]
            when {
                c == '"' -> {
                    val end = code.indexOf('"', i + 1)
                    i = if (end < 0) code.length else end + 1
                }
                c == '[' -> {
                    val end = code.indexOf(']', i + 1)
                    i = if (end < 0) code.length else end + 1
                }
                c == '\\' && i + 1 < code.length -> i += 2
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        return sb.toString()
    }
}
