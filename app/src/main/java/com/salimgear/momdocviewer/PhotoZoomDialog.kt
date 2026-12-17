package com.salimgear.momdocviewer

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import java.util.concurrent.Executors

/**
 * v1.8 — full-screen pinch-zoom photo preview shared by the in-app photo picker grid and the
 * 사진 순서·회전 screen (v1.7.3 had this privately in PhotoOrderActivity).
 *
 * Opens a black full-screen dialog with a [ZoomPhotoView]: up to 6× pinch zoom, drag to pan,
 * double-tap to jump in/out, optional 90° × [turns] rotation applied before showing, a caption
 * `사진 N · 두 손가락으로 벌려 크게 보세요`, a large 닫기 button, and the screen kept on while
 * the photo is open. The 2048px decode keeps document text crisp.
 */
class PhotoZoomDialog(
    private val activity: AppCompatActivity,
    private val uri: String,
    private val label: Int,
    private val turns: Int = 0
) {

    private var dialog: Dialog? = null
    private var zoomView: ZoomPhotoView? = null
    private var bitmap: Bitmap? = null
    private val worker = Executors.newSingleThreadExecutor()
    private var released = false

    fun show() {
        if (released) return
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density + 0.5f).toInt()

        val d = Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = FrameLayout(activity).apply { setBackgroundColor(Color.BLACK) }
        val zoom = ZoomPhotoView(activity)
        root.addView(
            zoom,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val caption = TextView(activity).apply {
            text = activity.getString(R.string.photo_preview_hint, label)
            setTextColor(Color.WHITE)
            textSize = 16f
            typeface = AppFonts.medium(activity)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setBackgroundColor(0x99000000.toInt())
        }
        root.addView(
            caption,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )

        val progress = ProgressBar(activity).apply { isIndeterminate = true }
        root.addView(
            progress,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        val btnClose = MaterialButton(activity).apply {
            text = activity.getString(R.string.photo_preview_close)
            isAllCaps = false
            textSize = 18f
            typeface = AppFonts.bold(activity)
            setTextColor(Color.WHITE)
            backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(activity, R.color.primary)
            )
            cornerRadius = dp(14)
            minHeight = dp(52)
            minWidth = dp(120)
            setPadding(dp(20), 0, dp(20), 0)
            setOnClickListener { dismiss() }
        }
        root.addView(
            btnClose,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply { bottomMargin = dp(24) }
        )

        d.setContentView(root)
        d.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        d.setOnDismissListener { release() }
        dialog = d
        zoomView = zoom
        d.show()

        worker.execute {
            var bmp = try {
                val decoded = ImagesToPdf.loadBitmap(
                    activity.applicationContext,
                    Uri.parse(uri),
                    PREVIEW_WIDTH
                )
                decoded?.let { if (turns == 0) it else ImagesToPdf.rotateQuarterTurns(it, turns) }
            } catch (_: Throwable) {
                null
            }
            // v1.8.1: 권한·저장소가 막 붙는 순간을 피해 한 번 더 시도한다.
            if (bmp == null) {
                try {
                    Thread.sleep(120L)
                } catch (_: Throwable) {
                }
                bmp = try {
                    val decoded = ImagesToPdf.loadBitmap(
                        activity.applicationContext,
                        Uri.parse(uri),
                        PREVIEW_WIDTH
                    )
                    decoded?.let { if (turns == 0) it else ImagesToPdf.rotateQuarterTurns(it, turns) }
                } catch (_: Throwable) {
                    null
                }
            }
            activity.runOnUiThread {
                if (released || !d.isShowing) {
                    if (bmp != null && !bmp.isRecycled) bmp.recycle()
                    return@runOnUiThread
                }
                progress.visibility = View.GONE
                if (bmp != null && !bmp.isRecycled) {
                    bitmap = bmp
                    zoom.setPhoto(bmp)
                    caption.text = activity.getString(R.string.photo_preview_hint, label)
                } else {
                    dismiss()
                    Toast.makeText(
                        activity.applicationContext,
                        activity.getString(R.string.photo_preview_failed),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    fun dismiss() {
        val d = dialog
        dialog = null
        try {
            d?.dismiss()
        } catch (_: Exception) {
        }
        release()
    }

    private fun release() {
        if (released) return
        released = true
        zoomView?.clearPhoto()
        zoomView = null
        bitmap?.let { if (!it.isRecycled) it.recycle() }
        bitmap = null
        try {
            worker.shutdownNow()
        } catch (_: Exception) {
        }
        dialog = null
    }

    companion object {
        private const val PREVIEW_WIDTH = 2048
    }
}
