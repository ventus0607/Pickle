package com.saebit.viewer

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/**
 * v2.3.0: Google Play Billing v8 (com.android.billingclient:billing-ktx 8.0.0) 래퍼.
 *
 * - 상품: saebit_pro_lifetime (INAPP, ₩19,000) · saebit_pro_monthly (SUBS, ₩3,900/월)
 * - 구매/복원 결과가 PURCHASED 이면 ProEntitlement.grant() 로 권한을 열고,
 *   아직 acknowledge 되지 않은 구매는 바로 acknowledgePurchase() 해서 3일 뒤 자동 환불을 막는다.
 */
class ProBilling(
    context: Context,
    private val entitlement: ProEntitlement,
    private val callback: Callback
) {

    interface Callback {
        /** 상품 가격을 불러왔을 때 (상품 ID → ProductDetails). 실패하면 빈 맵/이전 값. */
        fun onProductsLoaded(details: Map<String, ProductDetails>)

        /** 결제가 완료되어 Pro가 열렸을 때 */
        fun onPurchaseGranted(plan: String)

        /** 결제가 승인 대기(PENDING) 상태일 때 — 예: 현금 결제 완료 전 */
        fun onPurchasePending()

        /** 사용자가 결제 화면을 닫았을 때 */
        fun onPurchaseCanceled()

        /** 결제·복원 실패 (사람이 읽을 수 있는 문구) */
        fun onPurchaseError(message: String)

        /** 구매 복원 결과 — 살아 있는 구매를 찾으면 요금제, 없으면 null */
        fun onRestoreFinished(grantedPlan: String?)
    }

    private var connecting = false
    private var connected = false
    private var destroyed = false
    private val connectWaiters = mutableListOf<(Boolean) -> Unit>()
    private val details = mutableMapOf<String, ProductDetails>()

    private val purchasesListener = PurchasesUpdatedListener { result, purchases ->
        if (destroyed) return@PurchasesUpdatedListener
        when {
            result.responseCode == BillingClient.BillingResponseCode.OK && !purchases.isNullOrEmpty() -> {
                handlePurchases(purchases, fromRestore = false)
            }

            result.responseCode == BillingClient.BillingResponseCode.USER_CANCELED -> callback.onPurchaseCanceled()
            else -> callback.onPurchaseError(
                "결제를 완료하지 못했어요 (코드 ${result.responseCode}: ${result.debugMessage.orEmpty()})"
            )
        }
    }

    private val client: BillingClient = BillingClient.newBuilder(context)
        .setListener(purchasesListener)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts()
                .enablePrepaidPlans()
                .build()
        )
        .build()

    private fun startConnection() {
        if (destroyed || connected || connecting) return
        connecting = true
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(billingResult: BillingResult) {
                connecting = false
                connected = billingResult.responseCode == BillingClient.BillingResponseCode.OK
                val waiters = connectWaiters.toList()
                connectWaiters.clear()
                waiters.forEach { it(connected) }
            }

            override fun onBillingServiceDisconnected() {
                connecting = false
                connected = false
            }
        })
    }

    private fun whenReady(action: (Boolean) -> Unit) {
        if (destroyed) {
            action(false)
            return
        }
        if (connected && client.isReady) {
            action(true)
            return
        }
        connectWaiters.add(action)
        startConnection()
    }

    /** 상품 가격 정보를 Play에서 불러온다. 실패해도 화면은 기본 가격 표기로 동작한다. */
    fun loadProducts() {
        whenReady { ok ->
            if (!ok) {
                callback.onProductsLoaded(details.toMap())
                return@whenReady
            }
            val productList = listOf(
                QueryProductDetailsParams.Product.newBuilder()
                    .setProductId(ProCatalog.PRODUCT_LIFETIME)
                    .setProductType(BillingClient.ProductType.INAPP)
                    .build(),
                QueryProductDetailsParams.Product.newBuilder()
                    .setProductId(ProCatalog.PRODUCT_MONTHLY)
                    .setProductType(BillingClient.ProductType.SUBS)
                    .build()
            )
            client.queryProductDetailsAsync(
                QueryProductDetailsParams.newBuilder().setProductList(productList).build()
            ) { billingResult, queryResult ->
                if (destroyed) return@queryProductDetailsAsync
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    // Play Billing v8: 두 번째 인자가 QueryProductDetailsResult (getProductDetailsList())
                    for (detail in queryResult.productDetailsList) {
                        details[detail.productId] = detail
                    }
                }
                callback.onProductsLoaded(details.toMap())
            }
        }
    }

    /** 결제 화면(Play 결제 시트)을 띄운다. */
    fun buy(activity: Activity, productId: String) {
        whenReady { ok ->
            if (destroyed) return@whenReady
            if (!ok) {
                callback.onPurchaseError("Google Play 결제 서비스에 연결하지 못했어요. 잠시 후 다시 시도해 주세요.")
                return@whenReady
            }
            val detail = details[productId]
            if (detail == null) {
                callback.onPurchaseError("상품 정보를 불러오지 못했어요. 잠시 후 다시 시도해 주세요.")
                return@whenReady
            }
            val paramsBuilder = BillingFlowParams.ProductDetailsParams.newBuilder()
                .setProductDetails(detail)
            if (detail.productType == BillingClient.ProductType.SUBS) {
                val offerToken = detail.subscriptionOfferDetails?.firstOrNull()?.offerToken
                if (offerToken.isNullOrEmpty()) {
                    callback.onPurchaseError("구독 상품 정보를 불러오지 못했어요. 잠시 후 다시 시도해 주세요.")
                    return@whenReady
                }
                paramsBuilder.setOfferToken(offerToken)
            }
            val flowParams = BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(listOf(paramsBuilder.build()))
                .build()
            val result = client.launchBillingFlow(activity, flowParams)
            if (result.responseCode != BillingClient.BillingResponseCode.OK) {
                callback.onPurchaseError("결제 화면을 열지 못했어요 (코드 ${result.responseCode})")
            }
        }
    }

    /** 구매 복원 — Play 계정에 남아 있는 일회성·구독 구매를 모두 조회한다. */
    fun restore() {
        whenReady { ok ->
            if (destroyed) return@whenReady
            if (!ok) {
                callback.onRestoreFinished(null)
                return@whenReady
            }
            var remaining = 2
            var failed = false
            val found = mutableListOf<Purchase>()

            fun finishOne() {
                remaining--
                if (remaining > 0) return
                if (failed) callback.onRestoreFinished(null) else handlePurchases(found, fromRestore = true)
            }

            client.queryPurchasesAsync(
                QueryPurchasesParams.newBuilder()
                    .setProductType(BillingClient.ProductType.INAPP)
                    .build()
            ) { result, purchases ->
                if (result.responseCode == BillingClient.BillingResponseCode.OK) found.addAll(purchases) else failed = true
                finishOne()
            }
            client.queryPurchasesAsync(
                QueryPurchasesParams.newBuilder()
                    .setProductType(BillingClient.ProductType.SUBS)
                    .build()
            ) { result, purchases ->
                if (result.responseCode == BillingClient.BillingResponseCode.OK) found.addAll(purchases) else failed = true
                finishOne()
            }
        }
    }

    private fun handlePurchases(purchases: List<Purchase>, fromRestore: Boolean) {
        val records = purchases.map { p ->
            ProPurchaseRecord(
                productIds = p.products ?: emptyList(),
                purchaseState = p.purchaseState,
                acknowledged = p.isAcknowledged,
                purchaseToken = p.purchaseToken ?: ""
            )
        }
        // 우리 상품이고 결제 완료 상태인데 아직 확인되지 않은 구매는 즉시 acknowledge 한다.
        for (record in ProPurchaseRules.needingAcknowledge(records)) {
            if (record.purchaseToken.isEmpty()) continue
            val params = AcknowledgePurchaseParams.newBuilder()
                .setPurchaseToken(record.purchaseToken)
                .build()
            client.acknowledgePurchase(params) { _ -> }
        }

        val ours = records.filter { ProPurchaseRules.isOurProduct(it) }
        val plan = ProPurchaseRules.planForPurchases(ours)
        if (plan != null) {
            entitlement.grant(plan)
            if (fromRestore) callback.onRestoreFinished(plan) else callback.onPurchaseGranted(plan)
            return
        }
        if (fromRestore) {
            callback.onRestoreFinished(null)
        } else if (ProPurchaseRules.hasPending(ours)) {
            callback.onPurchasePending()
        } else {
            callback.onPurchaseError("구매를 확인하지 못했어요. 잠시 후 ‘구매 복원’을 눌러 주세요.")
        }
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        connected = false
        connectWaiters.clear()
        try {
            client.endConnection()
        } catch (_: Exception) {
        }
    }
}
