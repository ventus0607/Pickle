package com.salimgear.momdocviewer

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/** Text formatting for the recent-documents list (pure JVM, unit tested). */
object RecentFormat {

    /** "오늘 17:30", "어제 09:05", "12월 17일", "2025년 12월 17일" */
    fun formatTime(
        openedAt: Long,
        now: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.KOREAN
    ): String {
        val opened = Calendar.getInstance(timeZone, locale).apply { timeInMillis = openedAt }
        val today = Calendar.getInstance(timeZone, locale).apply { timeInMillis = now }
        val yesterday = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }

        val hh = String.format(locale, "%02d", opened.get(Calendar.HOUR_OF_DAY))
        val mm = String.format(locale, "%02d", opened.get(Calendar.MINUTE))
        val sameYear = opened.get(Calendar.YEAR) == today.get(Calendar.YEAR)
        val month = opened.get(Calendar.MONTH) + 1
        val day = opened.get(Calendar.DAY_OF_MONTH)

        return when {
            sameYear && opened.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR) ->
                "오늘 $hh:$mm"
            opened.get(Calendar.YEAR) == yesterday.get(Calendar.YEAR) &&
                opened.get(Calendar.DAY_OF_YEAR) == yesterday.get(Calendar.DAY_OF_YEAR) ->
                "어제 $hh:$mm"
            sameYear -> "${month}월 ${day}일"
            else -> "${opened.get(Calendar.YEAR)}년 ${month}월 ${day}일"
        }
    }

    /** "512B", "85KB", "1.2MB", "" when unknown (0). */
    fun formatSize(bytes: Long): String {
        if (bytes <= 0) return ""
        if (bytes < 1024) return "${bytes}B"
        val kb = bytes / 1024.0
        if (kb < 1024) {
            return if (kb >= 100) "${kb.roundToInt()}KB" else String.format(Locale.US, "%.1fKB", kb)
        }
        val mb = kb / 1024.0
        return if (mb >= 100) "${mb.roundToInt()}MB" else String.format(Locale.US, "%.1fMB", mb)
    }
}
