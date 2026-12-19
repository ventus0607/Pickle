package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v1.9.0 — 새빛컨설팅 업무 안내 · 카톡 상담 버튼.
 * 실기기 없이도 요구된 문구·연결 주소·화면 배치가 올바른지 소스와 리소스로 확인한다.
 */
class ConsultingInfoTest {

    private fun appDir(): File {
        val candidates = listOf(File("src/main"), File("app/src/main"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("app source dir not found from ${File(".").absolutePath}")
    }

    private fun read(path: String): String = File(appDir(), path).readText(Charsets.UTF_8)

    private fun exists(name: String, resType: String, xml: String): Boolean =
        Regex("@$resType/$name\\b").containsMatchIn(xml)

    private fun definedNames(valuesXml: String, tag: String): Set<String> =
        Regex("<$tag\\s+name=\"([^\"]+)\"").findAll(valuesXml).map { it.groupValues[1] }.toSet()

    @Test
    fun phoneDisplayMatchesDialUri() {
        assertEquals("02-858-0775", ConsultingInfo.PHONE_DISPLAY)
        assertEquals("028580775", ConsultingInfo.PHONE_DISPLAY.filter { it.isDigit() })
        assertEquals("tel:028580775", ConsultingInfo.PHONE_DIAL_URI)
    }

    @Test
    fun kakaoChatUrlIsTheSaebitChannelChat() {
        assertEquals("https://pf.kakao.com/_xgsHlX/chat", ConsultingInfo.KAKAO_CHAT_URL)
        assertTrue(ConsultingInfo.KAKAO_CHAT_URL.startsWith("https://pf.kakao.com/"))
        assertTrue(ConsultingInfo.KAKAO_CHAT_URL.endsWith("/chat"))
    }

    @Test
    fun consultingFactsAreInStrings() {
        val strings = read("res/values/strings.xml")
        for (fact in listOf(
            "새빛컨설팅 업무 안내",
            "상호: 새빛컨설팅 · 파트너: 태양M&amp;A",
            "전기공사업 · 정보통신공사업 · 소방시설공사업 · 전문건설업 면허 컨설팅",
            "신규등록 · 양도양수 · 분할합병 · 개인면허 법인전환 · 기업진단 서류 컨설팅 (설계·감리업 제외)",
            "02-858-0775",
            "💬 카카오톡 상담 요청",
            "💬 카톡 상담",
            "전기·소방·통신·전문건설 면허 컨설팅"
        )) {
            assertTrue("strings.xml missing: $fact", strings.contains(fact))
        }
    }

    @Test
    fun homeBarIsOnFirstScreenWithQuickKakaoButton() {
        val layout = read("res/layout/activity_main.xml")
        assertTrue(layout.contains("@+id/brandBar"))
        assertTrue(layout.contains("@+id/tvBrandBar"))
        assertTrue(layout.contains("@+id/btnKakaoQuick"))
        // 브랜드 바는 헤더(로고 줄) 바로 아래, 문서 열기 버튼들보다 위에 있어 첫 화면에서 바로 보인다.
        val brandIdx = layout.indexOf("@+id/brandBar")
        val openPdfIdx = layout.indexOf("@+id/btnOpenPdf")
        val headerIdx = layout.indexOf("@+id/imgLogo")
        assertTrue("brandBar should come before document buttons", brandIdx in 1 until openPdfIdx)
        assertTrue("brandBar should come after the header", headerIdx in 1 until brandIdx)
        assertTrue(layout.contains("@string/consult_bar_text"))
        assertTrue(layout.contains("@string/consult_kakao_short"))
        assertTrue(layout.contains("@color/kakao_yellow"))
    }

    @Test
    fun sheetHasScopeServicesPhoneAndKakaoCta() {
        val sheet = read("res/layout/view_consulting_sheet.xml")
        for (id in listOf("btnConsultKakao", "btnConsultPhone", "btnConsultClose", "tvConsultPhone")) {
            assertTrue("sheet missing id $id", sheet.contains("@+id/$id"))
        }
        assertTrue(sheet.contains("@string/consult_kakao_cta"))
        assertTrue(sheet.contains("@string/consult_phone_value"))
        assertTrue(sheet.contains("@string/consult_scope_value"))
        assertTrue(sheet.contains("@string/consult_services_value"))
        assertTrue(sheet.contains("@string/consult_close"))
    }

    @Test
    fun layoutReferencesResolveToDefinedResources() {
        val strings = definedNames(read("res/values/strings.xml"), "string")
        val colors = definedNames(read("res/values/colors.xml"), "color")
        for (layout in listOf(
            "res/layout/activity_main.xml",
            "res/layout/view_consulting_sheet.xml"
        )) {
            val xml = read(layout)
            Regex("@string/([A-Za-z0-9_]+)").findAll(xml).map { it.groupValues[1] }.toSet().forEach {
                assertTrue("$layout references missing string $it", it in strings)
            }
            Regex("@color/([A-Za-z0-9_]+)").findAll(xml).map { it.groupValues[1] }.toSet().forEach {
                assertTrue("$layout references missing color $it", it in colors)
            }
            Regex("@drawable/([A-Za-z0-9_]+)").findAll(xml).map { it.groupValues[1] }.toSet().forEach {
                val resDir = File(appDir(), "res")
                val found = resDir.listFiles().orEmpty()
                    .filter { it.isDirectory && it.name.startsWith("drawable") }
                    .any { dir -> dir.listFiles().orEmpty().any { f -> f.name.substringBefore('.') == it } }
                assertTrue("$layout references missing drawable $it", found)
            }
        }
        assertTrue(File(appDir(), "res/drawable/bg_brand_bar.xml").isFile)
    }

    @Test
    fun mainActivityWiresBarSheetPhoneAndKakao() {
        val src = read("java/com/salimgear/momdocviewer/MainActivity.kt")
        assertTrue(src.contains("brandBar.setOnClickListener { showConsultingSheet() }"))
        assertTrue(src.contains("btnKakaoQuick.setOnClickListener { openKakaoChat() }"))
        assertTrue(src.contains("setContentView(view)"))
        assertTrue(src.contains("R.layout.view_consulting_sheet"))
        assertTrue(src.contains("R.id.btnConsultKakao"))
        assertTrue(src.contains("R.id.btnConsultPhone"))
        assertTrue(src.contains("ConsultingInfo.KAKAO_CHAT_URL"))
        assertTrue(src.contains("ConsultingInfo.PHONE_DIAL_URI"))
        // 전화는 다이얼 화면을 여는 ACTION_DIAL (자동 발신 아님)
        assertTrue(src.contains("Intent(Intent.ACTION_DIAL, Uri.parse(ConsultingInfo.PHONE_DIAL_URI))"))
        assertTrue(src.contains("Intent(Intent.ACTION_VIEW, Uri.parse(ConsultingInfo.KAKAO_CHAT_URL))"))
    }

    @Test
    fun manifestDoesNotAskForCallPhonePermission() {
        val manifest = read("AndroidManifest.xml")
        assertFalse(
            "CALL_PHONE would allow direct calls; the phone button only opens the dialer",
            manifest.contains("android.permission.CALL_PHONE")
        )
        assertTrue(manifest.contains("android.permission.INTERNET"))
    }
}
