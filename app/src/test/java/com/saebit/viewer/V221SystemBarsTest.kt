package com.saebit.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v2.2.1 — 상태바·컷아웃·내비게이션 바·키보드(IME) 인셋 여백 처리와
 * 첫 화면 '한글(HWP·HWPX)' 버튼 말줄임표 수정이 소스·리소스에 들어갔는지 확인한다.
 */
class V221SystemBarsTest {

    private fun appDir(): File {
        val candidates = listOf(File("src/main"), File("app/src/main"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("app source dir not found from ${File(".").absolutePath}")
    }

    private fun read(path: String): String = File(appDir(), path).readText(Charsets.UTF_8)

    // ---- 순수 계산: 인셋 → padding -----------------------------------------------------------

    private val base = AppInsets.Padding(10, 20, 30, 40)

    @Test
    fun paddingAddsStatusBarAndCutoutToTop() {
        val p = AppInsets.paddingFor(
            base = base,
            systemBarsLeft = 0, systemBarsTop = 96, systemBarsRight = 0, systemBarsBottom = 48,
            cutoutLeft = 0, cutoutTop = 120, cutoutRight = 0, cutoutBottom = 0,
            imeBottom = 0,
        )
        // 상단은 상태바(96)와 컷아웃(120) 중 큰 값 + 원래 padding(20)
        assertEquals(20 + 120, p.top)
        assertEquals(10, p.left)
        assertEquals(30, p.right)
        assertEquals(40 + 48, p.bottom)
    }

    @Test
    fun paddingAddsNavigationBarAndImeToBottom() {
        val p = AppInsets.paddingFor(
            base = base,
            systemBarsLeft = 0, systemBarsTop = 96, systemBarsRight = 0, systemBarsBottom = 48,
            cutoutLeft = 0, cutoutTop = 0, cutoutRight = 0, cutoutBottom = 0,
            imeBottom = 720,
        )
        // 키보드가 올라오면 내비게이션 바(48)보다 큰 IME 높이만큼 아래 여백
        assertEquals(40 + 720, p.bottom)
        assertEquals(20 + 96, p.top)
    }

    @Test
    fun paddingHandlesLandscapeSideInsets() {
        val p = AppInsets.paddingFor(
            base = base,
            systemBarsLeft = 0, systemBarsTop = 80, systemBarsRight = 112, systemBarsBottom = 0,
            cutoutLeft = 64, cutoutTop = 0, cutoutRight = 0, cutoutBottom = 0,
            imeBottom = 0,
        )
        assertEquals(10 + 64, p.left)
        assertEquals(30 + 112, p.right)
        assertEquals(20 + 80, p.top)
        assertEquals(40, p.bottom)
    }

    // ---- 앱 배선 ---------------------------------------------------------------------------

    @Test
    fun everyActivityAppliesSystemBarInsets() {
        val activities = listOf(
            "MainActivity.kt",
            "DocumentActivity.kt",
            "PhotoOrderActivity.kt",
            "PhotoPickerActivity.kt",
            "PdfToolsActivity.kt",
            "ScanCaptureActivity.kt",
            "OcrReviewActivity.kt",
        )
        for (name in activities) {
            val source = read("java/com/saebit/viewer/$name")
            assertTrue("$name: AppInsets.apply(this) 누락", source.contains("AppInsets.apply(this)"))
        }
        val insets = read("java/com/saebit/viewer/AppInsets.kt")
        assertTrue(insets.contains("WindowCompat.setDecorFitsSystemWindows"))
        assertTrue(insets.contains("WindowInsetsCompat.Type.systemBars()"))
        assertTrue(insets.contains("WindowInsetsCompat.Type.displayCutout()"))
        assertTrue(insets.contains("WindowInsetsCompat.Type.ime()"))
        assertTrue(insets.contains("isAppearanceLightStatusBars = true"))
        assertTrue(insets.contains("isAppearanceLightNavigationBars = true"))
        assertTrue(insets.contains("ViewCompat.setOnApplyWindowInsetsListener"))
    }

    @Test
    fun hwpxButtonTextFitsWithoutEllipsis() {
        val layout = read("res/layout/activity_main.xml")
        val start = layout.indexOf("android:id=\"@+id/btnOpenHwpx\"")
        assertTrue(start >= 0)
        val end = layout.indexOf("/>", start)
        val button = layout.substring(start, end)
        // 한 줄 강제(singleLine / maxLines=1)가 없어야 두 줄로 온전히 보인다
        assertFalse(button.contains("android:singleLine=\"true\""))
        assertFalse(button.contains("android:maxLines=\"1\""))
        assertTrue(button.contains("android:maxLines=\"2\""))
        assertTrue(button.contains("android:textSize=\"14sp\""))
        // 문자열은 '한글(HWP·HWPX)' 와 '파일 열기' 두 줄로 나뉜다
        val strings = read("res/values/strings.xml")
        assertTrue(strings.contains("<string name=\"open_hwpx\">📝 한글(HWP·HWPX)\\n파일 열기</string>"))
    }

    @Test
    fun versionIsBumpedTo221() {
        val gradleFile = listOf(File("build.gradle.kts"), File("app/build.gradle.kts"))
            .firstOrNull { it.isFile } ?: error("app/build.gradle.kts not found")
        val gradle = gradleFile.readText(Charsets.UTF_8)
        // v2.3.0에서 versionCode 21 / versionName 2.3.0으로 올렸다 (V23ProTest에서 재확인)
        assertTrue(gradle.contains("versionCode = 21"))
        assertTrue(gradle.contains("versionName = \"2.3.0\""))
    }
}
