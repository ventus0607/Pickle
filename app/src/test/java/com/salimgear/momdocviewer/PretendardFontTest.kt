package com.salimgear.momdocviewer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v1.8 — guards the bundled Pretendard font resources: real TrueType files (not an HTML error
 * page), all three weights present, family/theme wired up, and the OFL license kept with the app.
 */
class PretendardFontTest {

    private fun appDir(): File {
        val candidates = listOf(File("src/main"), File("app/src/main"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("app source dir not found from ${File(".").absolutePath}")
    }

    private fun isSfntTrueType(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        val tag = String(bytes, 0, 4, Charsets.US_ASCII)
        // 0x00010000 (TrueType), 'true', 'OTTO' (CFF OpenType) or 'ttcf' (collection)
        return (b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00) || tag == "true" || tag == "OTTO" || tag == "ttcf"
    }

    private fun containsBytes(haystack: ByteArray, needle: ByteArray): Boolean {
        if (needle.isEmpty() || haystack.size < needle.size) return false
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return true
        }
        return false
    }

    @Test
    fun threeWeightsAreValidTrueTypeFilesNotHtml() {
        val dir = File(appDir(), "res/font")
        for (name in listOf("pretendard_regular.ttf", "pretendard_medium.ttf", "pretendard_bold.ttf")) {
            val file = File(dir, name)
            assertTrue("missing $name", file.isFile)
            assertTrue("$name too small (${file.length()})", file.length() > 1_000_000L)
            val bytes = file.readBytes()
            assertTrue("$name is not TrueType/OpenType: ${String(bytes, 0, 4, Charsets.ISO_8859_1)}", isSfntTrueType(bytes))
            val head = String(bytes, 0, minOf(256, bytes.size), Charsets.ISO_8859_1).lowercase()
            assertFalse("$name looks like HTML", head.contains("<html") || head.contains("<!doctype"))
            val asciiNeedle = "Pretendard".toByteArray(Charsets.US_ASCII)
            val utf16Needle = "Pretendard".toByteArray(Charsets.UTF_16BE)
            assertTrue(
                "$name has no Pretendard name table entry",
                containsBytes(bytes, asciiNeedle) || containsBytes(bytes, utf16Needle)
            )
        }
    }

    @Test
    fun fontFamilyAndThemePointToPretendard() {
        val family = File(appDir(), "res/font/pretendard.xml").readText()
        assertTrue(family.contains("@font/pretendard_regular"))
        assertTrue(family.contains("@font/pretendard_medium"))
        assertTrue(family.contains("@font/pretendard_bold"))
        val theme = File(appDir(), "res/values/themes.xml").readText()
        assertTrue(theme.contains("<item name=\"android:fontFamily\">@font/pretendard</item>"))
        assertTrue(theme.contains("<item name=\"fontFamily\">@font/pretendard</item>"))
        // Material button/title/body text appearances (which hardcode sans-serif) are overridden too.
        assertTrue(theme.contains("<item name=\"textAppearanceButton\">@style/TextAppearance.MomDocViewer.Button</item>"))
        assertTrue(theme.contains("<item name=\"textAppearanceBody1\">@style/TextAppearance.MomDocViewer.Body1</item>"))
    }

    @Test
    fun oflLicenseIsBundledInAssets() {
        val license = File(appDir(), "assets/fonts/Pretendard-OFL.txt")
        assertTrue(license.isFile)
        val text = license.readText()
        assertTrue(text.contains("SIL Open Font License"))
        assertTrue(text.contains("Reserved Font Name Pretendard"))
    }
}
