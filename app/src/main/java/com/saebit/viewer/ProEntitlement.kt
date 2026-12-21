package com.saebit.viewer

import android.content.SharedPreferences

/**
 * v2.3.0: 새빛 뷰어 Pro — Google Play 인앱 상품 정의와 무료/Pro 기능 구분, 이용 권한 상태.
 *
 * Play Console에 등록하는 상품 ID와 1:1로 맞춘다.
 *  - 일회성 평생 이용권: saebit_pro_lifetime  (₩19,000)
 *  - 월간 구독:          saebit_pro_monthly   (₩3,900/월)
 *
 * 권한 판정·체험 관리는 순수 Kotlin으로 두어 호스트 JVM 단위 테스트로 검증한다.
 */
object ProCatalog {
    const val PRODUCT_LIFETIME = "saebit_pro_lifetime"
    const val PRODUCT_MONTHLY = "saebit_pro_monthly"
    val ALL_PRODUCTS = listOf(PRODUCT_LIFETIME, PRODUCT_MONTHLY)

    const val PLAN_LIFETIME = "lifetime"
    const val PLAN_MONTHLY = "monthly"

    /** Play에서 상품 정보를 불러오기 전 화면에 보여 줄 기본 가격 표기 */
    const val FALLBACK_LIFETIME_PRICE = "₩19,000"
    const val FALLBACK_MONTHLY_PRICE = "₩3,900/월"

    /** 상품 ID → 저장할 요금제 이름 (모르는 ID면 null) */
    fun planForProduct(productId: String?): String? = when (productId) {
        PRODUCT_LIFETIME -> PLAN_LIFETIME
        PRODUCT_MONTHLY -> PLAN_MONTHLY
        else -> null
    }

    /** 요금제 이름 → Play 상품 ID */
    fun productForPlan(plan: String?): String? = when (plan) {
        PLAN_LIFETIME -> PRODUCT_LIFETIME
        PLAN_MONTHLY -> PRODUCT_MONTHLY
        else -> null
    }
}

/**
 * 무료로 남는 기능: 기본 문서 열기·보기·검색·공유·인쇄, 형광펜/메모/펜 보기 표시,
 * 최근 문서·즐겨찾기·지문 잠금, 새빛컨설팅 업무 안내·면허 체크리스트.
 *
 * Pro 혜택으로 묶는 고급 도구: 문서 만들기·변환 타일 4종(카메라 스캔→PDF, 사진→PDF,
 * 사진→한글(HWPX) OCR 표·그래프 복원, PDF 합치기·페이지 추출)과 전자서명·도장 보관함.
 */
object ProFeatures {
    const val SCAN_PDF = "scan_pdf"
    const val PHOTO_PDF = "photo_pdf"
    const val OCR = "ocr"
    const val PDF_TOOLS = "pdf_tools"
    const val STAMP = "stamp"

    val ALL = listOf(SCAN_PDF, PHOTO_PDF, OCR, PDF_TOOLS, STAMP)

    fun isValid(feature: String?): Boolean = feature != null && ALL.contains(feature)

    fun labelRes(feature: String?): Int = when (feature) {
        SCAN_PDF -> R.string.pro_feature_scan_pdf
        PHOTO_PDF -> R.string.pro_feature_photo_pdf
        OCR -> R.string.pro_feature_ocr
        PDF_TOOLS -> R.string.pro_feature_pdf_tools
        STAMP -> R.string.pro_feature_stamp
        else -> R.string.pro_brand
    }
}

/** 단위 테스트에서 SharedPreferences 대신 쓰는 최소 저장소 인터페이스 */
interface ProKeyValueStore {
    fun getBoolean(key: String, defaultValue: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
    fun getString(key: String, defaultValue: String?): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

/** 실제 앱 저장소 — SharedPreferences("saebit_pro") */
class SharedPrefsProStore(private val prefs: SharedPreferences) : ProKeyValueStore {
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = prefs.getBoolean(key, defaultValue)
    override fun putBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }

    override fun getString(key: String, defaultValue: String?): String? = prefs.getString(key, defaultValue)
    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }
}

/**
 * Pro 이용 권한 상태.
 *
 * - isPro(): 결제(또는 복원)로 Pro가 열린 상태. 기기에 저장해 두어 오프라인에서도 유지된다.
 * - grant(plan): Play Billing에서 PURCHASED 구매를 확인했을 때 호출.
 * - 체험: Pro가 아니고 아직 그 기능의 체험을 쓰지 않았으면 기능마다 1회 미리보기를 허용한다.
 */
class ProEntitlement(private val store: ProKeyValueStore) {

    fun isPro(): Boolean = store.getBoolean(KEY_PRO, false)

    fun plan(): String? {
        if (!isPro()) return null
        return store.getString(KEY_PLAN, null)
    }

    fun activatedAt(): Long = store.getString(KEY_ACTIVATED_AT, null)?.toLongOrNull() ?: 0L

    /** 결제 확인 완료 — 알려진 요금제만 받는다. */
    fun grant(plan: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (ProCatalog.productForPlan(plan) == null) return false
        store.putBoolean(KEY_PRO, true)
        store.putString(KEY_PLAN, plan)
        store.putString(KEY_ACTIVATED_AT, nowMillis.toString())
        return true
    }

    /** 구독 만료·환불 등으로 Pro가 더 이상 유효하지 않을 때. 체험 사용 기록은 유지한다. */
    fun clearPro() {
        store.putBoolean(KEY_PRO, false)
        store.remove(KEY_PLAN)
    }

    private fun trialKey(feature: String) = "$KEY_TRIAL_PREFIX$feature"

    fun trialAvailable(feature: String?): Boolean {
        if (!ProFeatures.isValid(feature)) return false
        if (isPro()) return false
        return !store.getBoolean(trialKey(feature!!), false)
    }

    fun trialUsed(feature: String?): Boolean {
        if (!ProFeatures.isValid(feature)) return false
        return store.getBoolean(trialKey(feature!!), false)
    }

    /** 기능 체험이 가능하면 사용 처리하고 true를 돌려준다 (기능마다 1회, 설치에 저장). */
    fun consumeTrial(feature: String?): Boolean {
        if (!trialAvailable(feature)) return false
        store.putBoolean(trialKey(feature!!), true)
        return true
    }

    /** 아직 쓸 수 있는 체험 기능 개수 (화면 안내용) */
    fun remainingTrials(): Int = ProFeatures.ALL.count { trialAvailable(it) }

    companion object {
        const val PREFS_NAME = "saebit_pro"
        const val KEY_PRO = "pro_enabled"
        const val KEY_PLAN = "pro_plan"
        const val KEY_ACTIVATED_AT = "pro_activated_at"
        const val KEY_TRIAL_PREFIX = "trial_used_"
    }
}

/** Purchase 한 건을 호스트 JVM에서도 다룰 수 있게 옮긴 값 (Play Billing의 Purchase와 무관한 순수 데이터) */
data class ProPurchaseRecord(
    val productIds: List<String>,
    val purchaseState: Int,
    val acknowledged: Boolean,
    val purchaseToken: String = ""
)

/** Play Billing 구매 판정 규칙 — 순수 함수라 단위 테스트로 검증한다. */
object ProPurchaseRules {
    const val STATE_PURCHASED = 0
    const val STATE_PENDING = 2

    /** 살아 있는 구매(결제 완료 상태)에서 Pro 요금제를 고른다. 평생 이용권이 월간보다 우선. */
    fun planForPurchases(records: List<ProPurchaseRecord>): String? {
        val active = records.filter { it.purchaseState == STATE_PURCHASED }
        if (active.any { rec -> rec.productIds.any { it == ProCatalog.PRODUCT_LIFETIME } }) {
            return ProCatalog.PLAN_LIFETIME
        }
        if (active.any { rec -> rec.productIds.any { it == ProCatalog.PRODUCT_MONTHLY } }) {
            return ProCatalog.PLAN_MONTHLY
        }
        return null
    }

    fun hasPending(records: List<ProPurchaseRecord>): Boolean =
        records.any { it.purchaseState == STATE_PENDING }

    /** 아직 확인(acknowledge)하지 않은 결제 완료 구매 — 3일 안에 확인하지 않으면 Play가 자동 환불한다. */
    fun needingAcknowledge(records: List<ProPurchaseRecord>): List<ProPurchaseRecord> =
        records.filter { rec ->
            rec.purchaseState == STATE_PURCHASED && !rec.acknowledged &&
                rec.productIds.any { ProCatalog.planForProduct(it) != null }
        }

    /** 우리 상품이 아닌 구매가 섞여 있으면 무시한다 (다른 상품으로 Pro가 열리면 안 됨). */
    fun isOurProduct(record: ProPurchaseRecord): Boolean =
        record.productIds.any { ProCatalog.planForProduct(it) != null }
}
