package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Excel number-format engine used by both the `.xlsx` and the `.xls` readers. */
class ExcelNumberFormatTest {

    @Test
    fun formatsIntegersWithThousandsSeparator() {
        assertEquals("1,234,567", ExcelNumberFormat.format(1234567.0, "#,##0"))
        assertEquals("12", ExcelNumberFormat.format(12.0, "0"))
        assertEquals("1,235", ExcelNumberFormat.format(1234.6, "#,##0"))
    }

    @Test
    fun formatsDecimals() {
        assertEquals("1,234.50", ExcelNumberFormat.format(1234.5, "#,##0.00"))
        assertEquals("1.23", ExcelNumberFormat.format(1.23456, "0.00"))
        assertEquals("12.50", ExcelNumberFormat.format(12.5, "#,##0.00"))
    }

    @Test
    fun formatsPercentCurrencyAndLiterals() {
        assertEquals("85.6%", ExcelNumberFormat.format(0.856, "0.0%"))
        assertEquals("₩1,234", ExcelNumberFormat.format(1234.0, "₩#,##0"))
        assertEquals("1,250,000원", ExcelNumberFormat.format(1250000.0, "#,##0\"원\""))
        assertEquals("-1,234", ExcelNumberFormat.format(-1234.0, "#,##0;[Red]-#,##0"))
        assertEquals("1,235", ExcelNumberFormat.format(1234567.0, "#,##0,"))
    }

    @Test
    fun formatsDatesWithThe1900System() {
        // Excel serial 45292 is 2024-01-01 (serial 1 = 1900-01-01, with the 1900 leap-day bug).
        assertEquals("2024-01-01", ExcelNumberFormat.format(45292.0, "yyyy-mm-dd"))
        assertEquals("2024-01-01 17:30", ExcelNumberFormat.format(45292.0 + 17.5 / 24, "yyyy-mm-dd hh:mm"))
        assertEquals("2024년 1월 1일", ExcelNumberFormat.format(45292.0, "yyyy\"년\" m\"월\" d\"일\""))
        assertEquals("1900-01-01", ExcelNumberFormat.format(1.0, "yyyy-mm-dd"))
        assertEquals("2024-01-02", ExcelNumberFormat.format(43831.0, "yyyy-mm-dd", date1904 = true))
    }

    @Test
    fun generalNumbersLoseTrailingZeros() {
        assertEquals("1234.5", ExcelNumberFormat.format(1234.5, null))
        assertEquals("1234.5", ExcelNumberFormat.format(1234.5, "General"))
        assertEquals("0", ExcelNumberFormat.format(0.0, "General"))
        assertEquals("1000", ExcelNumberFormat.format(1000.0, "General"))
    }

    @Test
    fun detectsDateFormatCodes() {
        assertTrue(ExcelNumberFormat.isDateFormat("yyyy-mm-dd"))
        assertTrue(ExcelNumberFormat.isDateFormat("h:mm"))
        assertTrue(ExcelNumberFormat.isDateFormat("yyyy\"년\" m\"월\""))
        assertFalse(ExcelNumberFormat.isDateFormat("#,##0"))
        assertFalse(ExcelNumberFormat.isDateFormat("0.00%"))
        assertFalse(ExcelNumberFormat.isDateFormat("0.00E+00"))
        assertFalse(ExcelNumberFormat.isDateFormat(null))
    }

    @Test
    fun builtinFormatsCoverTheCommonIds() {
        assertEquals("#,##0", ExcelNumberFormat.builtinFormat(3))
        assertEquals("yyyy-mm-dd", ExcelNumberFormat.builtinFormat(14))
        assertEquals(null, ExcelNumberFormat.builtinFormat(0))
    }
}
