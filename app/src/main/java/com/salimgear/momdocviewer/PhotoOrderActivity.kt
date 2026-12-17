package com.salimgear.momdocviewer

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import java.util.concurrent.Executors

/**
 * v1.7.2 — "사진 여러 장 → PDF" preview screen.
 *
 * Shows the picked photos as a numbered list where each photo can be moved up/down, turned
 * 90° clockwise, or removed before the A4 PDF is written. Returns the final order and turns
 * to MainActivity, which runs [ImagesToPdf].
 */
class PhotoOrderActivity : AppCompatActivity() {

    private lateinit var photoList: LinearLayout
    private lateinit var tvPhotoCount: TextView
    private lateinit var btnPhotoMake: MaterialButton

    private lateinit var state: PhotoOrderState
    private val thumbs = HashMap<String, Bitmap>()
    private val rotatedThumbs = HashMap<String, Bitmap>()
    private val decoding = HashSet<String>()
    private val worker = Executors.newSingleThreadExecutor()
    private var destroyed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_photo_order)

        photoList = findViewById(R.id.photoList)
        tvPhotoCount = findViewById(R.id.tvPhotoCount)
        btnPhotoMake = findViewById(R.id.btnPhotoMake)
        val btnCancel: MaterialButton = findViewById(R.id.btnPhotoCancel)

        val restored = savedInstanceState
        val initial: List<PhotoItem> = if (restored != null) {
            val uris = restored.getStringArrayList(BUNDLE_URIS).orEmpty()
            val turns = restored.getIntArray(BUNDLE_TURNS) ?: IntArray(0)
            uris.mapIndexed { i, u -> PhotoItem(u, turns.getOrElse(i) { 0 }) }
        } else {
            val uris = intent.getStringArrayListExtra(EXTRA_URIS).orEmpty()
            uris.map { PhotoItem(it) }
        }
        state = PhotoOrderState(initial)
        if (state.size() == 0) {
            finish()
            return
        }

        btnCancel.setOnClickListener { finish() }
        btnPhotoMake.setOnClickListener { finishWithResult() }
        renderList()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(BUNDLE_URIS, ArrayList(state.items().map { it.uri }))
        outState.putIntArray(BUNDLE_TURNS, state.items().map { it.normalizedTurns }.toIntArray())
    }

    override fun onDestroy() {
        destroyed = true
        try {
            worker.shutdownNow()
        } catch (_: Exception) {
        }
        for (b in thumbs.values) {
            try {
                b.recycle()
            } catch (_: Exception) {
            }
        }
        for (b in rotatedThumbs.values) {
            try {
                if (!b.isRecycled && !thumbs.containsValue(b)) b.recycle()
            } catch (_: Exception) {
            }
        }
        thumbs.clear()
        rotatedThumbs.clear()
        super.onDestroy()
    }

    private fun finishWithResult() {
        val items = state.items()
        if (items.isEmpty()) {
            Toast.makeText(this, getString(R.string.photo_order_empty), Toast.LENGTH_LONG).show()
            return
        }
        val data = Intent()
            .putStringArrayListExtra(EXTRA_URIS, ArrayList(items.map { it.uri }))
            .putExtra(EXTRA_TURNS, items.map { it.normalizedTurns }.toIntArray())
        setResult(RESULT_OK, data)
        finish()
    }

    private fun renderList() {
        if (destroyed) return
        val items = state.items()
        photoList.removeAllViews()
        if (items.isEmpty()) {
            tvPhotoCount.text = getString(R.string.photo_order_empty)
            btnPhotoMake.isEnabled = false
            btnPhotoMake.alpha = 0.5f
            return
        }
        btnPhotoMake.isEnabled = true
        btnPhotoMake.alpha = 1f
        btnPhotoMake.text = getString(R.string.photo_order_make_count, items.size)
        tvPhotoCount.text = getString(R.string.photo_order_count, items.size)

        for ((index, item) in items.withIndex()) {
            photoList.addView(makeRow(index, item, items.size))
        }
    }

    private fun makeRow(index: Int, item: PhotoItem, total: Int): View {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density + 0.5f).toInt()

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_recent_card)
            setPadding(dp(12), dp(10), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tvIndex = TextView(this).apply {
            text = getString(R.string.photo_order_number, index + 1)
            setTextColor(ContextCompat.getColor(this@PhotoOrderActivity, R.color.primary))
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 0, dp(8), 0)
        }
        val tvName = TextView(this).apply {
            text = getString(R.string.photo_order_item_label, index + 1)
            setTextColor(ContextCompat.getColor(this@PhotoOrderActivity, R.color.ink_muted))
            textSize = 15f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        header.addView(tvIndex)
        header.addView(tvName, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(header)

        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(ContextCompat.getColor(this@PhotoOrderActivity, R.color.surface))
            contentDescription = getString(R.string.photo_order_item_label, index + 1)
        }
        card.addView(image, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(180)
        ).apply { topMargin = dp(8) })

        // Show cached thumbnail (rotated as chosen) or decode it in the background.
        val cached = thumbs[item.uri]
        if (cached != null && !cached.isRecycled) {
            image.setImageBitmap(rotatedThumb(cached, item.normalizedTurns))
        } else {
            decodeThumb(item.uri)
        }

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        val btnUp = actionButton(getString(R.string.photo_order_up), index > 0) {
            if (state.moveUp(index)) renderList()
        }
        val btnDown = actionButton(getString(R.string.photo_order_down), index < total - 1) {
            if (state.moveDown(index)) renderList()
        }
        val btnRotate = actionButton(getString(R.string.photo_order_rotate), true) {
            if (state.rotate(index)) renderList()
        }
        val btnRemove = actionButton(getString(R.string.photo_order_remove), true, danger = true) {
            if (state.remove(index)) renderList()
        }
        for ((i, b) in listOf(btnUp, btnDown, btnRotate, btnRemove).withIndex()) {
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            if (i > 0) lp.leftMargin = dp(4)
            buttons.addView(b, lp)
        }
        card.addView(buttons)
        return card
    }

    private fun actionButton(
        label: String,
        enabled: Boolean,
        danger: Boolean = false,
        onClick: () -> Unit
    ): MaterialButton {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density + 0.5f).toInt()
        val bg = if (danger) R.color.badge_pdf_bg else R.color.primary_light
        val fg = if (danger) R.color.badge_pdf_ink else R.color.primary
        return MaterialButton(this).apply {
            text = label
            isAllCaps = false
            textSize = 15f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@PhotoOrderActivity, fg))
            backgroundTintList = android.content.res.ColorStateList.valueOf(
                ContextCompat.getColor(this@PhotoOrderActivity, bg)
            )
            cornerRadius = dp(12)
            minHeight = dp(48)
            minWidth = 0
            setPadding(dp(2), 0, dp(2), 0)
            this.isEnabled = enabled
            alpha = if (enabled) 1f else 0.4f
            setOnClickListener { onClick() }
        }
    }

    private fun decodeThumb(uri: String) {
        if (!decoding.add(uri)) return
        worker.execute {
            val bmp = try {
                ImagesToPdf.loadBitmap(applicationContext, Uri.parse(uri), THUMB_WIDTH)
            } catch (_: Throwable) {
                null
            }
            runOnUiThread {
                decoding.remove(uri)
                if (destroyed) {
                    try {
                        bmp?.recycle()
                    } catch (_: Exception) {
                    }
                    return@runOnUiThread
                }
                if (bmp != null) {
                    thumbs[uri] = bmp
                    renderList()
                }
            }
        }
    }

    private fun rotatedThumb(base: Bitmap, turns: Int): Bitmap {
        if (turns == 0) return base
        val key = "${System.identityHashCode(base)}#$turns"
        rotatedThumbs[key]?.let { if (!it.isRecycled) return it }
        return try {
            val matrix = android.graphics.Matrix().apply { postRotate(turns * 90f) }
            val rotated = Bitmap.createBitmap(base, 0, 0, base.width, base.height, matrix, true)
            rotatedThumbs[key] = rotated
            rotated
        } catch (_: Exception) {
            base
        }
    }

    companion object {
        const val EXTRA_URIS = "photo_uris"
        const val EXTRA_TURNS = "photo_turns"
        private const val BUNDLE_URIS = "state_uris"
        private const val BUNDLE_TURNS = "state_turns"
        private const val THUMB_WIDTH = 480

        fun intent(context: Context, uris: List<String>): Intent =
            Intent(context, PhotoOrderActivity::class.java).apply {
                putStringArrayListExtra(EXTRA_URIS, ArrayList(uris))
            }
    }
}
