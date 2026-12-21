package com.saebit.viewer

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.android.billingclient.api.ProductDetails
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton

/** v2.3.0: Pro 권한 저장소 접근 + 기능 잠금 관문 */
object ProStore {
    fun entitlement(context: Context): ProEntitlement = ProEntitlement(
        SharedPrefsProStore(
            context.applicationContext.getSharedPreferences(ProEntitlement.PREFS_NAME, Context.MODE_PRIVATE)
        )
    )
}

object ProGate {
    /**
     * Pro 전용 기능을 열 때 쓴다.
     * - 이미 Pro면 곧바로 [onGranted]
     * - 아니면 Pro 안내/구매 바텀시트를 띄우고, 결제·복원·이번만 체험 중 하나로 열리면 [onGranted]
     */
    fun require(activity: AppCompatActivity, feature: String, onGranted: () -> Unit) {
        if (ProStore.entitlement(activity).isPro()) {
            onGranted()
            return
        }
        ProSheetDialog(activity, feature, onGranted).show()
    }

    /** 홈의 Pro 배너에서 언제든 여는 구매/복원 시트 */
    fun open(activity: AppCompatActivity) {
        ProSheetDialog(activity, null) {}.show()
    }
}

/**
 * 새빛 뷰어 Pro 바텀시트 — 혜택 안내 · 평생 이용권/월간 구독 구매 · 구매 복원 · 기능 1회 체험.
 */
class ProSheetDialog(
    private val activity: AppCompatActivity,
    private val feature: String?,
    private val onGranted: () -> Unit
) {
    private val entitlement = ProStore.entitlement(activity)
    private var dialog: BottomSheetDialog? = null
    private var tvStatus: TextView? = null
    private var btnLifetime: MaterialButton? = null
    private var btnMonthly: MaterialButton? = null
    private var btnTrial: MaterialButton? = null
    private var btnRestore: View? = null
    private var tvReason: TextView? = null

    private val billingCallback = object : ProBilling.Callback {
        override fun onProductsLoaded(details: Map<String, ProductDetails>) {
            updatePrices(details)
        }

        override fun onPurchaseGranted(plan: String) {
            Toast.makeText(activity, R.string.pro_toast_granted, Toast.LENGTH_LONG).show()
            dialog?.dismiss()
            onGranted()
        }

        override fun onPurchasePending() {
            Toast.makeText(activity, R.string.pro_toast_pending, Toast.LENGTH_LONG).show()
            tvStatus?.text = activity.getString(R.string.pro_toast_pending)
        }

        override fun onPurchaseCanceled() {
            Toast.makeText(activity, R.string.pro_toast_canceled, Toast.LENGTH_SHORT).show()
        }

        override fun onPurchaseError(message: String) {
            tvStatus?.text = message
        }

        override fun onRestoreFinished(grantedPlan: String?) {
            if (grantedPlan != null) {
                Toast.makeText(activity, R.string.pro_toast_restored, Toast.LENGTH_LONG).show()
                dialog?.dismiss()
                onGranted()
            } else {
                Toast.makeText(activity, R.string.pro_toast_restore_none, Toast.LENGTH_LONG).show()
                tvStatus?.text = activity.getString(R.string.pro_toast_restore_none)
            }
        }
    }

    private val billing = ProBilling(activity.applicationContext, entitlement, billingCallback)

    fun show() {
        val view = LayoutInflater.from(activity).inflate(R.layout.view_pro_sheet, null)
        val sheet = BottomSheetDialog(activity)
        sheet.setContentView(view)
        dialog = sheet

        tvReason = view.findViewById(R.id.tvProReason)
        tvStatus = view.findViewById(R.id.tvProStatus)
        btnLifetime = view.findViewById(R.id.btnBuyLifetime)
        btnMonthly = view.findViewById(R.id.btnBuyMonthly)
        btnTrial = view.findViewById(R.id.btnProTrial)
        btnRestore = view.findViewById(R.id.btnProRestore)

        val alreadyPro = entitlement.isPro()
        if (alreadyPro) {
            tvReason?.text = activity.getString(R.string.pro_banner_active_desc)
        } else if (feature != null) {
            tvReason?.text = activity.getString(
                R.string.pro_sheet_reason,
                activity.getString(ProFeatures.labelRes(feature))
            )
        }

        // 기능 체험 버튼: 기능이 지정된 잠금 상황에서만 보인다 (기능마다 1회)
        val trialButton = btnTrial
        if (feature != null && !alreadyPro) {
            trialButton?.visibility = View.VISIBLE
            val canTrial = entitlement.trialAvailable(feature)
            trialButton?.isEnabled = canTrial
            trialButton?.alpha = if (canTrial) 1f else 0.5f
            trialButton?.text = activity.getString(
                if (canTrial) R.string.pro_trial else R.string.pro_trial_used
            )
            trialButton?.setOnClickListener {
                if (entitlement.consumeTrial(feature)) {
                    Toast.makeText(activity, R.string.pro_toast_trial, Toast.LENGTH_LONG).show()
                    sheet.dismiss()
                    onGranted()
                } else {
                    Toast.makeText(activity, R.string.pro_trial_used, Toast.LENGTH_SHORT).show()
                }
            }
        } else {
            trialButton?.visibility = View.GONE
        }

        if (alreadyPro) {
            btnLifetime?.visibility = View.GONE
            btnMonthly?.visibility = View.GONE
            btnRestore?.visibility = View.GONE
            view.findViewById<View>(R.id.btnBuyLifetime)?.visibility = View.GONE
            tvStatus?.text = activity.getString(R.string.pro_active_plan)
        } else {
            btnLifetime?.setOnClickListener { billing.buy(activity, ProCatalog.PRODUCT_LIFETIME) }
            btnMonthly?.setOnClickListener { billing.buy(activity, ProCatalog.PRODUCT_MONTHLY) }
            btnRestore?.setOnClickListener { billing.restore() }
        }

        view.findViewById<View>(R.id.btnProClose).setOnClickListener { sheet.dismiss() }
        sheet.setOnDismissListener { billing.destroy() }
        sheet.show()

        if (!alreadyPro) billing.loadProducts()
    }

    private fun updatePrices(details: Map<String, ProductDetails>) {
        val lifetime = details[ProCatalog.PRODUCT_LIFETIME]
            ?.oneTimePurchaseOfferDetails
            ?.formattedPrice
        if (!lifetime.isNullOrBlank()) {
            btnLifetime?.text = activity.getString(R.string.pro_price_lifetime, lifetime)
        }
        val monthly = details[ProCatalog.PRODUCT_MONTHLY]
            ?.subscriptionOfferDetails
            ?.firstOrNull()
            ?.pricingPhases
            ?.pricingPhaseList
            ?.firstOrNull()
            ?.formattedPrice
        if (!monthly.isNullOrBlank()) {
            btnMonthly?.text = activity.getString(R.string.pro_price_monthly, monthly)
        }
    }
}
