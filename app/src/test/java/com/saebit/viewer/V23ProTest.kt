package com.saebit.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v2.3.0 — 새빛 뷰어 Pro(Play Billing v8 · 평생 이용권/월간 구독) · R8 난독화/리소스 축소 ·
 * 고급 도구 잠금 배선을 소스·리소스·순수 로직 단위로 확인한다.
 */
class V23ProTest {

    private fun appDir(): File {
        val candidates = listOf(File("src/main"), File("app/src/main"))
        return candidates.firstOrNull { it.isDirectory }
            ?: error("app source dir not found from ${File(".").absolutePath}")
    }

    private fun moduleFile(path: String): File {
        val candidates = listOf(File(path), File("app/$path"))
        return candidates.firstOrNull { it.isFile }
            ?: error("$path not found from ${File(".").absolutePath}")
    }

    private fun read(path: String): String = File(appDir(), path).readText(Charsets.UTF_8)

    private class MemoryStore : ProKeyValueStore {
        private val bools = mutableMapOf<String, Boolean>()
        private val strs = mutableMapOf<String, String>()
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = bools[key] ?: defaultValue
        override fun putBoolean(key: String, value: Boolean) {
            bools[key] = value
        }

        override fun getString(key: String, defaultValue: String?): String? = strs[key] ?: defaultValue
        override fun putString(key: String, value: String) {
            strs[key] = value
        }

        override fun remove(key: String) {
            bools.remove(key)
            strs.remove(key)
        }
    }

    // ------------------------------------------------------------------ 상품 ID · 가격

    @Test
    fun productIdsMatchPlayConsoleCatalog() {
        assertEquals("saebit_pro_lifetime", ProCatalog.PRODUCT_LIFETIME)
        assertEquals("saebit_pro_monthly", ProCatalog.PRODUCT_MONTHLY)
        assertEquals(listOf("saebit_pro_lifetime", "saebit_pro_monthly"), ProCatalog.ALL_PRODUCTS)
        assertEquals("₩19,000", ProCatalog.FALLBACK_LIFETIME_PRICE)
        assertEquals("₩3,900/월", ProCatalog.FALLBACK_MONTHLY_PRICE)

        assertEquals(ProCatalog.PLAN_LIFETIME, ProCatalog.planForProduct("saebit_pro_lifetime"))
        assertEquals(ProCatalog.PLAN_MONTHLY, ProCatalog.planForProduct("saebit_pro_monthly"))
        assertNull(ProCatalog.planForProduct("some_other_product"))
        assertNull(ProCatalog.planForProduct(null))
        assertEquals("saebit_pro_lifetime", ProCatalog.productForPlan(ProCatalog.PLAN_LIFETIME))
        assertEquals("saebit_pro_monthly", ProCatalog.productForPlan(ProCatalog.PLAN_MONTHLY))
        assertNull(ProCatalog.productForPlan("weekly"))
    }

    @Test
    fun proFeaturesCoverTheAdvancedTools() {
        assertEquals(
            listOf("scan_pdf", "photo_pdf", "ocr", "pdf_tools", "stamp"),
            ProFeatures.ALL
        )
        assertTrue(ProFeatures.isValid(ProFeatures.OCR))
        assertTrue(ProFeatures.isValid(ProFeatures.PDF_TOOLS))
        assertTrue(ProFeatures.isValid(ProFeatures.STAMP))
        assertFalse(ProFeatures.isValid("viewing"))
        assertFalse(ProFeatures.isValid(null))
    }

    // ------------------------------------------------------------------ 권한 상태

    @Test
    fun entitlementStartsFreeAndOpensWithGrant() {
        val ent = ProEntitlement(MemoryStore())
        assertFalse(ent.isPro())
        assertNull(ent.plan())
        assertEquals(0L, ent.activatedAt())

        assertFalse("알 수 없는 요금제는 무시", ent.grant("weekly", nowMillis = 1000L))
        assertFalse(ent.isPro())

        assertTrue(ent.grant(ProCatalog.PLAN_LIFETIME, nowMillis = 123456L))
        assertTrue(ent.isPro())
        assertEquals(ProCatalog.PLAN_LIFETIME, ent.plan())
        assertEquals(123456L, ent.activatedAt())

        ent.clearPro()
        assertFalse(ent.isPro())
        assertNull(ent.plan())
    }

    @Test
    fun monthlyPlanCanBeGrantedAndRestored() {
        val ent = ProEntitlement(MemoryStore())
        assertTrue(ent.grant(ProCatalog.PLAN_MONTHLY))
        assertTrue(ent.isPro())
        assertEquals(ProCatalog.PLAN_MONTHLY, ent.plan())
    }

    @Test
    fun trialIsOncePerFeatureAndDisabledForPro() {
        val ent = ProEntitlement(MemoryStore())
        assertEquals(5, ent.remainingTrials())
        assertTrue(ent.trialAvailable(ProFeatures.OCR))

        assertTrue(ent.consumeTrial(ProFeatures.OCR))
        assertFalse(ent.trialAvailable(ProFeatures.OCR))
        assertFalse(ent.consumeTrial(ProFeatures.OCR))
        assertTrue(ent.trialUsed(ProFeatures.OCR))
        // 다른 기능의 체험은 남아 있다
        assertTrue(ent.trialAvailable(ProFeatures.STAMP))
        assertEquals(4, ent.remainingTrials())

        assertFalse(ent.consumeTrial("unknown_feature"))
        assertFalse(ent.consumeTrial(null))

        // Pro가 되면 남은 체험도 더 이상 필요 없다
        ent.grant(ProCatalog.PLAN_MONTHLY)
        assertFalse(ent.trialAvailable(ProFeatures.STAMP))
        assertFalse(ent.consumeTrial(ProFeatures.STAMP))
        assertEquals(0, ent.remainingTrials())
    }

    // ------------------------------------------------------------------ 구매 판정 규칙

    @Test
    fun purchaseRulesPickActivePlanAndIgnoreForeignProducts() {
        val pendingOnly = listOf(
            ProPurchaseRecord(listOf("saebit_pro_lifetime"), ProPurchaseRules.STATE_PENDING, false)
        )
        assertNull(ProPurchaseRules.planForPurchases(pendingOnly))
        assertTrue(ProPurchaseRules.hasPending(pendingOnly))

        val monthly = listOf(
            ProPurchaseRecord(listOf("saebit_pro_monthly"), ProPurchaseRules.STATE_PURCHASED, true)
        )
        assertEquals(ProCatalog.PLAN_MONTHLY, ProPurchaseRules.planForPurchases(monthly))
        assertFalse(ProPurchaseRules.hasPending(monthly))

        val both = listOf(
            ProPurchaseRecord(listOf("saebit_pro_monthly"), ProPurchaseRules.STATE_PURCHASED, true),
            ProPurchaseRecord(listOf("saebit_pro_lifetime"), ProPurchaseRules.STATE_PURCHASED, true)
        )
        assertEquals(ProCatalog.PLAN_LIFETIME, ProPurchaseRules.planForPurchases(both))

        val foreign = listOf(
            ProPurchaseRecord(listOf("other_sku"), ProPurchaseRules.STATE_PURCHASED, true)
        )
        assertNull(ProPurchaseRules.planForPurchases(foreign))
        assertFalse(ProPurchaseRules.isOurProduct(foreign[0]))
        assertTrue(ProPurchaseRules.isOurProduct(monthly[0]))
    }

    @Test
    fun unacknowledgedPurchasesAreFlaggedForAcknowledge() {
        val records = listOf(
            ProPurchaseRecord(listOf("saebit_pro_lifetime"), ProPurchaseRules.STATE_PURCHASED, false, "tok-a"),
            ProPurchaseRecord(listOf("saebit_pro_monthly"), ProPurchaseRules.STATE_PURCHASED, true, "tok-b"),
            ProPurchaseRecord(listOf("saebit_pro_lifetime"), ProPurchaseRules.STATE_PENDING, false, "tok-c"),
            ProPurchaseRecord(listOf("other_sku"), ProPurchaseRules.STATE_PURCHASED, false, "tok-d")
        )
        val need = ProPurchaseRules.needingAcknowledge(records)
        assertEquals(1, need.size)
        assertEquals("tok-a", need[0].purchaseToken)
    }

    // ------------------------------------------------------------------ 빌드 설정 · 매니페스트 · R8

    @Test
    fun versionBillingDependencyAndManifestPermissionAreInPlace() {
        val gradle = moduleFile("build.gradle.kts").readText(Charsets.UTF_8)
        assertTrue(gradle.contains("versionCode = 20"))
        assertTrue(gradle.contains("versionName = \"2.3.0\""))
        assertTrue(gradle.contains("com.android.billingclient:billing:8.0.0"))
        assertFalse(gradle.contains("billing:7."))
        assertFalse(gradle.contains("billing-ktx:7."))

        val manifest = read("AndroidManifest.xml")
        assertTrue(manifest.contains("com.android.vending.BILLING"))
    }

    @Test
    fun releaseBuildEnablesR8MinifyAndResourceShrinkingWithKeepRules() {
        val gradle = moduleFile("build.gradle.kts").readText(Charsets.UTF_8)
        assertTrue(gradle.contains("isMinifyEnabled = true"))
        assertTrue(gradle.contains("isShrinkResources = true"))
        assertTrue(gradle.contains("proguard-rules.pro"))

        val rules = moduleFile("proguard-rules.pro").readText(Charsets.UTF_8)
        for (required in listOf(
            // HWP/HWPX 파서 (hwplib)
            "-keep class kr.dogfoot.hwplib.** { *; }",
            "-dontwarn kr.dogfoot.hwplib.**",
            // PDFBox / PdfRenderer 쪽 리플렉션
            "-keep class com.tom_roush.pdfbox.** { *; }",
            "-dontwarn com.tom_roush.pdfbox.**",
            // ML Kit 한국어 OCR (JNI + proto reflection)
            "-keep class com.google.mlkit.** { *; }",
            "native <methods>;",
            "com.google.android.gms.internal.mlkit_vision_text_bundled_common.zbuf",
            "com.google.android.gms.internal.play_billing.zzfg",
            // Google Play Billing v8
            "-keep class com.android.vending.billing.** { *; }",
            "-keep class com.android.billingclient.** { *; }",
            "-keep class com.google.android.gms.internal.play_billing.** { *; }",
            // Gson / kotlinx.serialization
            "-keep class com.google.gson.** { *; }",
            "kotlinx.serialization.KSerializer",
            // WebView JS 브리지 · 커스텀 뷰
            "@android.webkit.JavascriptInterface <methods>;",
            "extends android.view.View",
            // 어노테이션/시그니처 속성
            "-keepattributes *Annotation*, Signature"
        )) {
            assertTrue("proguard-rules.pro missing: $required", rules.contains(required))
        }
        assertFalse("minify를 켰으니 isMinifyEnabled = false 가 남아 있으면 안 된다",
            gradle.contains("isMinifyEnabled = false"))
    }

    // ------------------------------------------------------------------ 화면 배선 (무료/Pro 경계)

    @Test
    fun advancedToolsAreGatedAndFreeFeaturesStayFree() {
        val main = read("java/com/saebit/viewer/MainActivity.kt")
        // 고급 도구 타일 4종은 모두 ProGate.require 로 잠긴다
        for (feature in listOf("ProFeatures.PDF_TOOLS", "ProFeatures.SCAN_PDF", "ProFeatures.OCR", "ProFeatures.PHOTO_PDF")) {
            assertTrue("MainActivity missing gating for $feature", main.contains("ProGate.require(this, $feature)"))
        }
        // 무료 기능(문서 열기·업무 안내·카톡 상담·체크리스트)은 잠그지 않는다
        assertTrue(main.contains("btnOpenPdf.setOnClickListener { openPicker(arrayOf(\"application/pdf\")) }"))
        assertTrue(main.contains("brandBar.setOnClickListener { showConsultingSheet() }"))
        assertTrue(main.contains("btnKakaoQuick.setOnClickListener { openKakaoChat() }"))
        assertTrue(main.contains("btnChecklist.setOnClickListener { openChecklist() }"))

        // 문서 보기 화면의 도장·서명도 ProGate 로 잠근다
        val doc = read("java/com/saebit/viewer/DocumentActivity.kt")
        assertTrue(doc.contains("ProGate.require(this, ProFeatures.STAMP) { showStampChooser() }"))
        // 검색·공유·인쇄는 무료 그대로
        assertTrue(doc.contains("R.id.btnSearch"))
        assertTrue(doc.contains("R.id.btnShare"))
        assertTrue(doc.contains("R.id.btnPrint"))
    }

    @Test
    fun proSheetLayoutAndStringsExist() {
        val home = read("res/layout/activity_main.xml")
        for (id in listOf("btnProPlan", "tvProTitle", "tvProDesc", "tvProAction")) {
            assertTrue("activity_main missing @+id/$id", home.contains("@+id/$id"))
        }
        val sheet = read("res/layout/view_pro_sheet.xml")
        for (id in listOf(
            "btnProClose", "tvProReason", "tvProStatus", "btnBuyLifetime", "btnBuyMonthly",
            "btnProTrial", "btnProRestore"
        )) {
            assertTrue("view_pro_sheet missing @+id/$id", sheet.contains("@+id/$id"))
        }
        for (s in listOf(
            "pro_benefit_scan", "pro_benefit_ocr", "pro_benefit_pdf_tools", "pro_benefit_stamp",
            "pro_price_lifetime_fallback", "pro_price_monthly_fallback", "pro_restore", "pro_trial"
        )) {
            assertTrue("view_pro_sheet missing @string/$s", sheet.contains("@string/$s"))
        }
        val strings = read("res/values/strings.xml")
        for (s in listOf(
            "pro_price_lifetime_fallback", "pro_price_monthly_fallback", "pro_toast_granted",
            "pro_toast_restored", "pro_trial", "pro_banner_title"
        )) {
            assertTrue("strings.xml missing $s", strings.contains("name=\"$s\""))
        }
    }

    @Test
    fun billingWrapperUsesAcknowledgeAndRestore() {
        val src = read("java/com/saebit/viewer/ProBilling.kt")
        assertTrue(src.contains("PendingPurchasesParams.newBuilder()"))
        assertTrue(src.contains("enableOneTimeProducts()"))
        assertTrue(src.contains("acknowledgePurchase"))
        assertTrue(src.contains("queryProductDetailsAsync"))
        assertTrue(src.contains("queryPurchasesAsync"))
        assertTrue(src.contains("setOfferToken"))
        assertTrue(src.contains("BillingClient.ProductType.INAPP"))
        assertTrue(src.contains("BillingClient.ProductType.SUBS"))
        val sheet = read("java/com/saebit/viewer/ProSheet.kt")
        assertTrue(sheet.contains("ProCatalog.PRODUCT_LIFETIME"))
        assertTrue(sheet.contains("ProCatalog.PRODUCT_MONTHLY"))
        assertTrue(sheet.contains("billing.restore()"))
        assertTrue(sheet.contains("entitlement.consumeTrial(feature)"))
    }
}
