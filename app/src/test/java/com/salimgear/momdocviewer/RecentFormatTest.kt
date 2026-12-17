package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class RecentFormatTest {

    private val tz = TimeZone.getTimeZone("Asia/Seoul")

    private fun millis(y: Int, m: Int, d: Int, h: Int, min: Int): Long {
        val c = Calendar.getInstance(tz, Locale.KOREAN)
        c.clear()
        c.set(y, m - 1, d, h, min, 0)
        return c.timeInMillis
    }

    @Test
    fun formatsTodayYesterdaySameYearAndOtherYear() {
        val now = millis(2026, 12, 17, 17, 30)
        assertEquals("오늘 17:30", RecentFormat.formatTime(now, now, tz))
        assertEquals("오늘 09:05", RecentFormat.formatTime(millis(2026, 12, 17, 9, 5), now, tz))
        assertEquals("어제 23:59", RecentFormat.formatTime(millis(2026, 12, 16, 23, 59), now, tz))
        assertEquals("12월 10일", RecentFormat.formatTime(millis(2026, 12, 10, 12, 0), now, tz))
        assertEquals("2025년 12월 31일", RecentFormat.formatTime(millis(2025, 12, 31, 12, 0), now, tz))
    }

    @Test
    fun yesterdayAcrossYearBoundary() {
        val now = millis(2026, 1, 1, 8, 0)
        assertEquals("어제 22:15", RecentFormat.formatTime(millis(2025, 12, 31, 22, 15), now, tz))
        assertEquals("2025년 12월 30일", RecentFormat.formatTime(millis(2025, 12, 30, 10, 0), now, tz))
    }

    @Test
    fun formatsSizes() {
        assertEquals("", RecentFormat.formatSize(0))
        assertEquals("512B", RecentFormat.formatSize(512))
        assertEquals("1.5KB", RecentFormat.formatSize(1536))
        assertEquals("146KB", RecentFormat.formatSize(150_000))
        assertEquals("2.4MB", RecentFormat.formatSize(2_500_000))
    }
}
