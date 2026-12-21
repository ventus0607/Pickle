package com.saebit.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v2.1.0 — 스캔→PDF(연속 촬영·보정 필터) · OCR→HWPX · 풀 로고 · UI 리뉴얼이
 * 소스·리소스·매니페스트에 실제로 들어갔는지 확인한다.
 */
class V21FeaturesTest {

    private fun appDir(): File {
        val candidates = listOf(File("src/main"), File("app/src/main"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("app source dir not found from ${File(".").absolutePath}")
    }

    private fun read(path: String): String = File(appDir(), path).readText(Charsets.UTF_8)

    private fun definedNames(valuesXml: String, tag: String): Set<String> =
        Regex("<$tag\\s+name=\"([^\"]+)\"").findAll(valuesXml).map { it.groupValues[1] }.toSet()

    /** PNG 파일의 IHDR(바이트 16..23)에서 가로·세로 픽셀을 읽는다 (JVM ImageIO 없이). */
    private fun pngSize(file: File): Pair<Int, Int> {
        val bytes = file.inputStream().use { it.readNBytes(24) }
        assertEquals("not a PNG: ${file.path}", "PNG".let { it }, String(bytes, 1, 3, Charsets.US_ASCII))
        fun i32(off: Int): Int =
            ((bytes[off].toInt() and 0xFF) shl 24) or ((bytes[off + 1].toInt() and 0xFF) shl 16) or
                ((bytes[off + 2].toInt() and 0xFF) shl 8) or (bytes[off + 3].toInt() and 0xFF)
        return Pair(i32(16), i32(20))
    }

    @Test
    fun versionIsBumpedTo210AndMlKitKoreanIsBundled() {
        val gradleFile = listOf(File("build.gradle.kts"), File("app/build.gradle.kts"))
            .firstOrNull { it.isFile } ?: error("app/build.gradle.kts not found from ${File(".").absolutePath}")
        val gradle = gradleFile.readText(Charsets.UTF_8)
        // v2.3.0에서 versionCode 21 / versionName 2.3.0으로 올렸다 (V23ProTest에서 재확인)
        assertTrue(gradle.contains("versionCode = 21"))
        assertTrue(gradle.contains("versionName = \"2.3.0\""))
        assertTrue(gradle.contains("com.google.mlkit:text-recognition-korean"))
        assertTrue(gradle.contains("16.0.1"))
        // 오프라인에서도 동작하도록 모델이 들어 있는 bundled(korean) 패키지를 쓴다
        assertFalse(gradle.contains("play-services-mlkit-text-recognition-korean"))
    }

    @Test
    fun fullLogoIsUsedForLauncherHeaderAndPlayIcon() {
        val res = File(appDir(), "res")
        val sizes = mapOf("mdpi" to 48, "hdpi" to 72, "xhdpi" to 96, "xxhdpi" to 144, "xxxhdpi" to 192)
        for ((d, px) in sizes) {
            val launcher = File(res, "mipmap-$d/ic_launcher.png")
            assertTrue("missing $launcher", launcher.isFile)
            val (lw, lh) = pngSize(launcher)
            assertEquals(px, lw)
            assertEquals(px, lh)
            val (fw, fh) = pngSize(File(res, "mipmap-$d/ic_launcher_foreground.png"))
            assertEquals(px * 108 / 48, fw)
            assertEquals(px * 108 / 48, fh)
            val (cw, ch) = pngSize(File(res, "drawable-$d/ic_saebit_logo.png"))
            // 문양+SAEBIT CONSULTING 세로형 풀 로고라 세로가 가로보다 길다
            assertTrue("header logo $d should be portrait lockup", ch > cw)
            assertTrue(File(res, "mipmap-$d/ic_launcher_round.png").isFile)
        }
        // 첫 화면이 헤더 로고로 풀 로고 리소스를 쓴다
        val home = read("res/layout/activity_main.xml")
        assertTrue(home.contains("@+id/imgLogo"))
        assertTrue(home.contains("@drawable/ic_saebit_logo"))
        // Play 스토어 512 아이콘
        val play = File("/workspace/work/play-store-assets/app-icon-512.png")
        if (play.isFile) {
            val (pw, ph) = pngSize(play)
            assertEquals(512, pw)
            assertEquals(512, ph)
        }
    }

    @Test
    fun homeScreenGroupsOpenAndCreateToolsWithNewTiles() {
        val home = read("res/layout/activity_main.xml")
        for (id in listOf(
            "imgLogo", "brandBar", "btnKakaoQuick", "btnLockToggle",
            "btnOpenPdf", "btnOpenHwpx", "btnOpenAny",
            "btnCameraScan", "btnPhotosToPdf", "btnOcrHwpx", "btnPdfTools", "btnChecklist"
        )) {
            assertTrue("activity_main missing @+id/$id", home.contains("@+id/$id"))
        }
        // 그룹 라벨
        for (s in listOf("home_section_open", "home_section_tools", "home_tile_scan_title", "home_tile_ocr_title")) {
            assertTrue("activity_main missing @string/$s", home.contains("@string/$s"))
        }
        // v1.9.0 브랜드 바는 헤더 아래, 문서 열기 버튼보다 위 (기존 배치 유지)
        val headerIdx = home.indexOf("@+id/imgLogo")
        val brandIdx = home.indexOf("@+id/brandBar")
        val openPdfIdx = home.indexOf("@+id/btnOpenPdf")
        assertTrue(brandIdx in 1 until openPdfIdx && headerIdx in 1 until brandIdx)
        // 기존 테스트가 기대하는 문자열 참조도 유지
        assertTrue(home.contains("@string/checklist_button"))
        assertTrue(home.contains("@string/pdf_tools_button"))
        assertTrue(home.contains("@string/checklist_button"))
    }

    @Test
    fun scanCaptureWiresCameraLoopGalleryAndDone() {
        val src = read("java/com/saebit/viewer/ScanCaptureActivity.kt")
        assertTrue(src.contains("ActivityResultContracts.TakePicture()"))
        assertTrue(src.contains("PickMultipleVisualMedia"))
        assertTrue(src.contains("scan_camera"))
        assertTrue(src.contains("FileProvider.getUriForFile"))
        assertTrue(src.contains("EXTRA_URIS"))
        assertTrue(src.contains("PURPOSE_OCR"))
        assertTrue(src.contains("PURPOSE_PDF"))
        assertTrue(src.contains("pages.removeAt(index)"))

        val layout = read("res/layout/activity_scan_capture.xml")
        for (id in listOf("btnScanBack", "btnScanCapture", "btnScanCaptureMore", "btnScanDone", "btnScanGallery", "scanStrip")) {
            assertTrue("scan layout missing $id", layout.contains("@+id/$id"))
        }
        val manifest = read("AndroidManifest.xml")
        assertTrue(manifest.contains("android:name=\".ScanCaptureActivity\""))
        val paths = read("res/xml/file_paths.xml")
        assertTrue(paths.contains("path=\"scan_camera/\""))
    }

    @Test
    fun photoOrderHasScanFiltersAndPassesFilterToPdf() {
        val order = read("java/com/saebit/viewer/PhotoOrderActivity.kt")
        assertTrue(order.contains("ScanFilter.DOCUMENT"))
        assertTrue(order.contains("ScanFilter.GRAYSCAN"))
        assertTrue(order.contains("ScanFilter.ORIGINAL"))
        assertTrue(order.contains("EXTRA_FILTER"))
        assertTrue(order.contains("setFilter("))
        val layout = read("res/layout/activity_photo_order.xml")
        for (id in listOf("btnFilterOriginal", "btnFilterDocument", "btnFilterGray", "btnPhotoMake", "photoList")) {
            assertTrue("photo order layout missing $id", layout.contains("@+id/$id"))
        }
        val pdf = read("java/com/saebit/viewer/ImagesToPdf.kt")
        assertTrue(pdf.contains("filter: ScanFilter"))
        assertTrue(pdf.contains("ScanFilters.apply"))
        val main = read("java/com/saebit/viewer/MainActivity.kt")
        assertTrue(main.contains("btnCameraScan"))
        assertTrue(main.contains("btnOcrHwpx"))
        assertTrue(main.contains("launchScanCapture"))
        assertTrue(main.contains("showOcrSourceDialog"))
        assertTrue(main.contains("createPdfFromPhotos(items, filter)"))

        val strings = read("res/values/strings.xml")
        for (s in listOf("filter_original", "filter_document", "filter_gray", "원본", "문서 선명", "흑백 스캔")) {
            assertTrue("strings missing $s", strings.contains(s))
        }
    }

    @Test
    fun scanFilterImplementationHasDeskewLevelsAndBlackWhiteScan() {
        val src = read("java/com/saebit/viewer/ScanFilter.kt")
        assertTrue(src.contains("enum class ScanFilter"))
        assertTrue(src.contains("deskewAngle"))
        assertTrue(src.contains("levelsLut"))
        assertTrue(src.contains("otsuThreshold"))
        assertTrue(src.contains("enhanceDocument"))
        assertTrue(src.contains("blackAndWhiteScan"))
    }

    @Test
    fun ocrReviewUsesMlKitAndWritesHwpxWithShareSaveOpen() {
        val ocr = read("java/com/saebit/viewer/OcrEngine.kt")
        assertTrue(ocr.contains("KoreanTextRecognizerOptions"))
        assertTrue(ocr.contains("TextRecognition.getClient"))
        assertTrue(ocr.contains("InputImage.fromBitmap"))
        assertTrue(ocr.contains("Tasks.await"))

        val review = read("java/com/saebit/viewer/OcrReviewActivity.kt")
        assertTrue(review.contains("MlKitOcrEngine"))
        assertTrue(review.contains("OcrLayout.toDocument"))
        assertTrue(review.contains("HwpxWriter.writeFile"))
        assertTrue(review.contains("hwpx_skeleton.hwpx"))
        assertTrue(review.contains("LocalFileCache.exportsDir"))
        assertTrue(review.contains("ACTION_CREATE_DOCUMENT"))
        assertTrue(review.contains("FileProvider.getUriForFile"))
        assertTrue(review.contains("DocumentActivity::class.java"))
        assertTrue(review.contains("EditText"))
        assertTrue(File(appDir(), "assets/hwpx_skeleton.hwpx").isFile)
        assertTrue(File(appDir(), "assets/hwpx_skeleton.hwpx").length() > 3000)

        val layout = read("res/layout/activity_ocr_review.xml")
        for (id in listOf("btnOcrBack", "llOcrPages", "svOcr", "llOcrLoading", "tvOcrProgress", "btnOcrMake", "tvOcrStatus")) {
            assertTrue("ocr layout missing $id", layout.contains("@+id/$id"))
        }
        val manifest = read("AndroidManifest.xml")
        assertTrue(manifest.contains("android:name=\".OcrReviewActivity\""))
        val picker = read("java/com/saebit/viewer/PhotoPickerActivity.kt")
        assertTrue(picker.contains("PURPOSE_OCR"))
        assertTrue(picker.contains("OcrReviewActivity.intent"))
        assertTrue(picker.contains("EXTRA_PURPOSE"))
    }

    @Test
    fun allLayoutReferencesResolveAndManifestActivitiesAreDeclared() {
        val strings = definedNames(read("res/values/strings.xml"), "string")
        val colors = definedNames(read("res/values/colors.xml"), "color")
        val resDirs = File(appDir(), "res").listFiles().orEmpty().filter { it.isDirectory }
        val colorNames = colors + resDirs.firstOrNull { it.name == "color" }
            ?.listFiles().orEmpty().filter { it.name.endsWith(".xml") }
            .map { it.name.substringBefore('.') }.toSet()
        val layouts = resDirs.first { it.name == "layout" }.listFiles().orEmpty().filter { it.name.endsWith(".xml") }
        for (f in layouts) {
            val xml = f.readText(Charsets.UTF_8)
            Regex("@string/([A-Za-z0-9_]+)").findAll(xml).map { it.groupValues[1] }.toSet().forEach {
                assertTrue("${f.name} references missing string $it", it in strings)
            }
            Regex("@color/([A-Za-z0-9_]+)").findAll(xml).map { it.groupValues[1] }.toSet().forEach {
                assertTrue("${f.name} references missing color $it", it in colorNames)
            }
            Regex("@drawable/([A-Za-z0-9_]+)").findAll(xml).map { it.groupValues[1] }.toSet().forEach { name ->
                val found = resDirs.filter { it.name.startsWith("drawable") }
                    .any { dir -> dir.listFiles().orEmpty().any { file -> file.name.substringBefore('.') == name } }
                assertTrue("${f.name} references missing drawable $name", found)
            }
        }
        // 새 화면들이 매니페스트에 선언돼 있다
        val manifest = read("AndroidManifest.xml")
        for (activity in listOf("ScanCaptureActivity", "OcrReviewActivity", "PhotoPickerActivity", "PhotoOrderActivity")) {
            assertTrue("manifest missing $activity", manifest.contains("android:name=\".$activity\""))
        }
    }
}
