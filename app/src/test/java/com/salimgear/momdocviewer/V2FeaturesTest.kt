package com.salimgear.momdocviewer

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v2.0.0 — 4대 기능( PDF 합치기/페이지 빼기 · 서명/도장 보관함 · 면허 체크리스트+새빛노트 ·
 * 최신 HWPX 표 보기)이 소스·리소스·매니페스트·내장 PDF 에 실제로 들어갔는지 확인한다.
 */
class V2FeaturesTest {

    private fun appDir(): File {
        val candidates = listOf(File("src/main"), File("app/src/main"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("app source dir not found from ${File(".").absolutePath}")
    }

    private fun read(path: String): String = File(appDir(), path).readText(Charsets.UTF_8)

    private fun definedNames(valuesXml: String, tag: String): Set<String> =
        Regex("<$tag\\s+name=\"([^\"]+)\"").findAll(valuesXml).map { it.groupValues[1] }.toSet()

    // ---- 3) 면허 체크리스트 기본 문서 + 새빛노트 연결 ------------------------------------

    @Test
    fun bundledChecklistPdfExistsAndHasTheRightContent() {
        val asset = File(appDir(), "assets/${ChecklistDoc.ASSET_NAME}")
        assertTrue("missing asset ${asset.path}", asset.isFile)
        assertTrue(asset.length() > 20_000)
        // 한글 자산 이름을 못 읽는 기기 대비 ASCII 사본도 같은 내용으로 들어 있다
        val fallback = File(appDir(), "assets/${ChecklistDoc.FALLBACK_ASSET_NAME}")
        assertTrue("missing fallback asset ${fallback.path}", fallback.isFile)
        org.junit.Assert.assertArrayEquals(asset.readBytes(), fallback.readBytes())

        PDDocument.load(asset).use { doc ->
            assertEquals(3, doc.numberOfPages)
            val text = PDFTextStripper().getText(doc)
            for (word in listOf(
                "공사업 면허 체크리스트",
                "전기공사업", "정보통신공사업", "소방시설공사업", "전문건설업",
                "신규등록", "양도양수", "분할합병", "법인전환", "기업진단",
                "설계업", "감리업",
                "02-858-0775", "pf.kakao.com/_xgsHlX/chat", "saebitgrow.com", "새빛노트", "새빛컨설팅"
            )) {
                assertTrue("checklist PDF missing: $word", text.contains(word))
            }
        }
    }

    @Test
    fun consultingInfoAndChecklistKeysAreConsistent() {
        assertEquals("https://saebitgrow.com", ConsultingInfo.BLOG_URL)
        assertEquals(ConsultingInfo.CHECKLIST_ASSET, ChecklistDoc.ASSET_NAME)
        assertEquals("새빛컨설팅_공사업면허_체크리스트.pdf", ChecklistDoc.DISPLAY_NAME)
        assertTrue("최근 목록의 다른 사본과 섞이지 않도록 고정 키를 쓴다", ChecklistDoc.RECORD_KEY.startsWith("asset:"))
    }

    @Test
    fun sheetHasChecklistAndBlogButtonsWiredToTheRightUrls() {
        val sheet = read("res/layout/view_consulting_sheet.xml")
        assertTrue(sheet.contains("@+id/btnConsultChecklist"))
        assertTrue(sheet.contains("@+id/btnConsultBlog"))
        assertTrue(sheet.contains("@string/consult_checklist_cta"))
        assertTrue(sheet.contains("@string/consult_blog_cta"))

        val main = read("java/com/salimgear/momdocviewer/MainActivity.kt")
        assertTrue(main.contains("btnConsultChecklist"))
        assertTrue(main.contains("btnConsultBlog"))
        assertTrue(main.contains("openChecklist()"))
        assertTrue(main.contains("openBlog()"))
        assertTrue(main.contains("ConsultingInfo.BLOG_URL"))
        assertTrue(main.contains("ChecklistDoc.ensureCopy"))
        assertTrue(main.contains("ChecklistDoc.viewIntent"))

        val home = read("res/layout/activity_main.xml")
        assertTrue(home.contains("@+id/btnChecklist"))
        assertTrue(home.contains("@+id/btnPdfTools"))
        assertTrue(home.contains("@string/checklist_button"))
        assertTrue(home.contains("@string/pdf_tools_button"))
    }

    @Test
    fun checklistHasItsOwnRecordKeyAndOpensInTheViewer() {
        val src = read("java/com/salimgear/momdocviewer/ChecklistDoc.kt")
        assertTrue(src.contains("assets.open(ASSET_NAME)"))
        assertTrue(src.contains("DocumentActivity::class.java"))
        assertTrue(src.contains("EXTRA_NAME"))
        assertTrue(src.contains("EXTRA_RECORD_KEY"))
    }

    // ---- 1) PDF 합치기 · 페이지 골라 빼기 ------------------------------------------------

    @Test
    fun pdfToolsScreenSupportsReorderThumbnailsAndSaveShare() {
        val activity = read("java/com/salimgear/momdocviewer/PdfToolsActivity.kt")
        assertTrue(activity.contains("OpenMultipleDocuments"))
        assertTrue(activity.contains("OpenDocument"))
        assertTrue(activity.contains("PdfToolkit.merge"))
        assertTrue(activity.contains("PdfToolkit.extract"))
        assertTrue(activity.contains("PdfRenderer"))
        assertTrue(activity.contains("CheckBox"))
        assertTrue(activity.contains("ACTION_CREATE_DOCUMENT"))
        assertTrue(activity.contains("FileProvider.getUriForFile"))
        assertTrue(activity.contains("PdfToolkit.isEncrypted"))
        // 순서 바꾸기(위로/아래로)와 빼기
        assertTrue(activity.contains("mergeSources.add(index - 1"))
        assertTrue(activity.contains("mergeSources.add(index + 1"))
        assertTrue(activity.contains("mergeSources.removeAt(index)"))

        val layout = read("res/layout/activity_pdf_tools.xml")
        for (id in listOf("btnPdfToolsBack", "btnPdfToolsPick", "btnPdfToolsAction", "tvPdfToolsStatus", "svPdfTools")) {
            assertTrue("layout missing $id", layout.contains("@+id/$id"))
        }
        val manifest = read("AndroidManifest.xml")
        assertTrue(manifest.contains("android:name=\".PdfToolsActivity\""))
        val main = read("java/com/salimgear/momdocviewer/MainActivity.kt")
        assertTrue(main.contains("showPdfToolsModeDialog"))
        assertTrue(main.contains("PdfToolsActivity.MODE_MERGE"))
        assertTrue(main.contains("PdfToolsActivity.MODE_EXTRACT"))
    }

    // ---- 2) 서명·도장 보관함 · 카메라 · 옵션 -------------------------------------------

    @Test
    fun stampLibrarySupportsCameraPreviewOptionsRenameAndDelete() {
        val doc = read("java/com/salimgear/momdocviewer/DocumentActivity.kt")
        assertTrue(doc.contains("stampCameraLauncher"))
        assertTrue(doc.contains("ActivityResultContracts.TakePicture()"))
        assertTrue(doc.contains("launchStampCamera"))
        assertTrue(doc.contains("showStampPreviewDialog"))
        assertTrue(doc.contains("StampImage.PREP_WHITE_CONTRAST"))
        assertTrue(doc.contains("StampImage.PREP_ORIGINAL"))
        assertTrue(doc.contains("showStampManageDialog"))
        assertTrue(doc.contains("stampStore.rename"))
        assertTrue(doc.contains("stampStore.delete"))
        assertTrue(doc.contains("R.string.stamp_library_title"))
        assertTrue(doc.contains("R.string.stamp_from_camera"))
        // 붙이기·크기·이동·내보내기는 기존 경로 그대로
        assertTrue(doc.contains("enterStampMode"))
        assertTrue(doc.contains("PdfStrokeAnnotator.annotate"))

        val paths = read("res/xml/file_paths.xml")
        assertTrue(paths.contains("path=\"stamp_camera/\""))
        val strings = read("res/values/strings.xml")
        for (s in listOf(
            "도장·서명 보관함", "카메라로 찍어 만들기", "흰 배경 지우기 (추천)",
            "흰 배경 지우기 + 진하게 (대비 보정)", "원본 그대로 (배경 유지)", "이름 바꾸기 · 지우기"
        )) assertTrue("strings missing $s", strings.contains(s))
    }

    // ---- 4) HWPX 인텐트 필터 / 확장자 ------------------------------------------------

    @Test
    fun hwpxIntentFiltersAndPickersIncludeAllMimeTypes() {
        val manifest = read("AndroidManifest.xml")
        for (mime in listOf(
            "application/vnd.hancom.hwpx",
            "application/hwp+zip",
            "application/hwpx",
            "application/x-hwpx",
            "application/haansofthwpx"
        )) {
            assertTrue("manifest missing $mime", manifest.contains("android:mimeType=\"$mime\""))
        }
        assertTrue(manifest.contains("android:pathSuffix=\".hwpx\""))
        assertTrue(manifest.contains("android:pathSuffix=\".HWPX\""))

        val detector = read("java/com/salimgear/momdocviewer/FileTypeDetector.kt")
        assertTrue(detector.contains("\"application/haansofthwpx\""))
        assertTrue(detector.contains("\".hwpx\""))
        val main = read("java/com/salimgear/momdocviewer/MainActivity.kt")
        assertTrue(main.contains("\"application/haansofthwpx\""))
        assertTrue(main.contains("\"application/vnd.hancom.hwpx\""))
        assertTrue(main.contains("\"application/x-hwpx\""))
    }

    // ---- 리소스 참조 무결성 ------------------------------------------------------------

    @Test
    fun allLayoutsReferenceDefinedStringsColorsAndDrawables() {
        val strings = definedNames(read("res/values/strings.xml"), "string")
        val colors = definedNames(read("res/values/colors.xml"), "color")
        val resDirs = File(appDir(), "res").listFiles().orEmpty().filter { it.isDirectory }
        // 색 상태 목록(res/color/*.xml)도 @color/ 이름으로 참조된다
        val colorNames = colors + resDirs.firstOrNull { it.name == "color" }
            ?.listFiles().orEmpty().filter { it.name.endsWith(".xml") }
            .map { it.name.substringBefore('.') }.toSet()
        val layouts = resDirs.first { it.name == "layout" }.listFiles().orEmpty().filter { it.name.endsWith(".xml") }
        assertTrue(layouts.isNotEmpty())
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
                    .any { dir -> dir.listFiles().orEmpty().any { it.name.substringBefore('.') == name } }
                assertTrue("${f.name} references missing drawable $name", found)
            }
        }
        // 새로 참조한 문자열이 실제로 있는지 (레이아웃 밖 코드에서 쓰는 것 포함)
        for (s in listOf(
            "pdf_tools_button", "checklist_button", "consult_checklist_cta", "consult_blog_cta",
            "stamp_library_title", "stamp_from_camera", "stamp_option_white_contrast"
        )) assertTrue("strings.xml missing $s", s in strings)
        assertFalse("no stray @string placeholders", read("res/values/strings.xml").contains("@string/@@"))
    }
}
