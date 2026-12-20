package com.saebit.viewer

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import java.util.concurrent.Executors

/**
 * v1.7.2 — "사진 여러 장 → PDF" preview screen.
 *
 * Shows the picked photos as a numbered list where each photo can be moved up/down, turned
 * 90° clockwise, or removed before the A4 PDF is written. Returns the final order and turns
 * to MainActivity, which runs [ImagesToPdf].
 *
 * v1.7.3 — every photo also carries a 돋보기 button in its top-right corner that opens the photo
 * full screen ([ZoomPhotoView]) with the chosen rotation, so the document text can be checked
 * before the PDF is made. The thumbnail row itself is unchanged.
 */
class PhotoOrderActivity : AppCompatActivity() {

    private lateinit var photoList: LinearLayout
    private lateinit var tvPhotoCount: TextView
    private lateinit var btnPhotoMake: MaterialButton
    private lateinit var btnFilterOriginal: MaterialButton
    private lateinit var btnFilterDocument: MaterialButton
    private lateinit var btnFilterGray: MaterialButton

    private lateinit var state: PhotoOrderState
    private var filter: ScanFilter = ScanFilter.ORIGINAL
    private val thumbs = HashMap<String, Bitmap>()
    private val rotatedThumbs = HashMap<String, Bitmap>()
    private val filteredThumbs = HashMap<String, Bitmap>()
    private val filtering = HashSet<String>()
    private val decoding = HashSet<String>()
    private val failed = HashSet<String>()
    private val worker = Executors.newSingleThreadExecutor()
    private var destroyed = false

    // v1.8: 전체 화면 돋보기 창은 PhotoPickerActivity와 함께 쓰는 PhotoZoomDialog로 옮겼다.
    private var zoomDialog: PhotoZoomDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_photo_order)
        // v2.2.1: 상태바·컷아웃·내비게이션 바·키보드 영역에 화면이 겹치지 않게 안전 여백
        AppInsets.apply(this)

        photoList = findViewById(R.id.photoList)
        tvPhotoCount = findViewById(R.id.tvPhotoCount)
        btnPhotoMake = findViewById(R.id.btnPhotoMake)
        btnFilterOriginal = findViewById(R.id.btnFilterOriginal)
        btnFilterDocument = findViewById(R.id.btnFilterDocument)
        btnFilterGray = findViewById(R.id.btnFilterGray)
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
        filter = if (restored != null) {
            ScanFilter.fromName(restored.getString(BUNDLE_FILTER))
        } else {
            ScanFilter.fromName(intent.getStringExtra(EXTRA_FILTER))
        }
        state = PhotoOrderState(initial)
        if (state.size() == 0) {
            finish()
            return
        }

        btnCancel.setOnClickListener { finish() }
        btnPhotoMake.setOnClickListener { finishWithResult() }
        btnFilterOriginal.setOnClickListener { setFilter(ScanFilter.ORIGINAL) }
        btnFilterDocument.setOnClickListener { setFilter(ScanFilter.DOCUMENT) }
        btnFilterGray.setOnClickListener { setFilter(ScanFilter.GRAYSCAN) }
        updateFilterButtons()
        renderList()
        // v1.8.1: 아직 content:// 로 남아 있는 사진은 앱 개인 폴더로 복사해 두고 복사본을 쓴다.
        prepareLocalCopies()
    }

    private fun setFilter(next: ScanFilter) {
        if (filter == next) return
        filter = next
        for (b in filteredThumbs.values) {
            try {
                if (!b.isRecycled) b.recycle()
            } catch (_: Exception) {
            }
        }
        filteredThumbs.clear()
        filtering.clear()
        updateFilterButtons()
        renderList()
    }

    private fun updateFilterButtons() {
        val pairs = listOf(
            btnFilterOriginal to ScanFilter.ORIGINAL,
            btnFilterDocument to ScanFilter.DOCUMENT,
            btnFilterGray to ScanFilter.GRAYSCAN
        )
        for ((button, f) in pairs) {
            val on = f == filter
            button.setTextColor(ContextCompat.getColor(this, if (on) R.color.white else R.color.ink_soft))
            button.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, if (on) R.color.primary else R.color.card))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(BUNDLE_URIS, ArrayList(state.items().map { it.uri }))
        outState.putIntArray(BUNDLE_TURNS, state.items().map { it.normalizedTurns }.toIntArray())
        outState.putString(BUNDLE_FILTER, filter.name)
    }

    override fun onDestroy() {
        destroyed = true
        dismissPreview()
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
        for (b in filteredThumbs.values) {
            try {
                if (!b.isRecycled) b.recycle()
            } catch (_: Exception) {
            }
        }
        thumbs.clear()
        rotatedThumbs.clear()
        filteredThumbs.clear()
        super.onDestroy()
    }

    private fun finishWithResult() {
        val items = state.items()
        if (items.isEmpty()) {
            Toast.makeText(this, getString(R.string.photo_order_empty), Toast.LENGTH_LONG).show()
            return
        }
        // v1.8.1: 돌려줄 때도 content:// URI가 남아 있으면 ClipData + 읽기 권한을 함께 넘긴다.
        val uris = items.map { it.uri }
        val data = PhotoShare.putUris(Intent(), EXTRA_URIS, uris)
            .putExtra(EXTRA_TURNS, items.map { it.normalizedTurns }.toIntArray())
            .putExtra(EXTRA_FILTER, filter.name)
        setResult(RESULT_OK, data)
        finish()
    }

    /**
     * v1.8.1 — 순서·회전 화면에 들어온 사진 중 아직 `content://` 인 것을 앱 개인 폴더로 복사해
     * 복사본(`file://`)으로 바꾼다. 사진 선택기의 읽기 권한이 끊겨도 썸네일·돋보기·PDF가
     * 모두 읽히게 하려는 것이다.
     */
    private fun prepareLocalCopies() {
        val items = state.items()
        if (items.none { PhotoShare.isContentUri(it.uri) }) return
        val uris = items.map { it.uri }
        worker.execute {
            val plan = PhotoCache.copyAll(applicationContext, uris)
            runOnUiThread {
                if (destroyed || plan.copied == 0) return@runOnUiThread
                if (state.replaceUris(plan.uris)) {
                    for (uri in uris) {
                        decoding.remove(uri)
                        failed.remove(uri)
                    }
                    renderList()
                }
            }
        }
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
        btnPhotoMake.text = getString(R.string.photo_order_make_pdf, items.size)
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
            typeface = AppFonts.bold(this@PhotoOrderActivity)
            setPadding(0, 0, dp(8), 0)
        }
        val tvName = TextView(this).apply {
            text = getString(R.string.photo_order_item_label, index + 1)
            setTextColor(ContextCompat.getColor(this@PhotoOrderActivity, R.color.ink_muted))
            textSize = 15f
            typeface = AppFonts.regular(this@PhotoOrderActivity)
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

        // v1.8.1 — 사진을 못 읽었을 때 빈 칸 대신 이유를 보여 주고, 눌러서 다시 시도한다.
        val tvFailed = TextView(this).apply {
            text = getString(R.string.photo_order_thumb_failed)
            setTextColor(ContextCompat.getColor(this@PhotoOrderActivity, R.color.ink_muted))
            textSize = 14f
            typeface = AppFonts.regular(this@PhotoOrderActivity)
            gravity = Gravity.CENTER
            visibility = View.GONE
            contentDescription = getString(R.string.photo_order_thumb_retry)
        }

        // v1.7.3: thumbnail stays as it was, with a crisp 돋보기 button on its top-right corner.
        val photoBox = FrameLayout(this)
        photoBox.addView(image, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        photoBox.addView(tvFailed, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        val btnMagnify = AppCompatImageButton(this).apply {
            setImageResource(R.drawable.ic_magnify)
            imageTintList = ColorStateList.valueOf(
                ContextCompat.getColor(this@PhotoOrderActivity, R.color.primary)
            )
            background = ContextCompat.getDrawable(this@PhotoOrderActivity, R.drawable.bg_magnify_button)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            contentDescription = getString(R.string.photo_order_magnify_desc, index + 1)
            setOnClickListener { showPhotoPreview(index, item) }
        }
        photoBox.addView(
            btnMagnify,
            FrameLayout.LayoutParams(dp(46), dp(46), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(6)
                rightMargin = dp(6)
            }
        )
        card.addView(photoBox, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(180)
        ).apply { topMargin = dp(8) })

        // Show cached thumbnail (rotated as chosen, filtered if a scan filter is selected).
        val cached = thumbs[item.uri]
        if (cached != null && !cached.isRecycled) {
            val oriented = orientedThumb(cached, item.normalizedTurns)
            if (filter == ScanFilter.ORIGINAL) {
                image.setImageBitmap(oriented)
            } else {
                val key = filterKey(item)
                val f = filteredThumbs[key]
                if (f != null && !f.isRecycled) {
                    image.setImageBitmap(f)
                } else {
                    image.setImageBitmap(oriented)
                    requestFilteredThumb(item, cached, key)
                }
            }
        } else if (failed.contains(item.uri)) {
            tvFailed.visibility = View.VISIBLE
            tvFailed.setOnClickListener {
                failed.remove(item.uri)
                renderList()
            }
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
            typeface = AppFonts.bold(this@PhotoOrderActivity)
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
            var bmp = try {
                ImagesToPdf.loadBitmap(applicationContext, Uri.parse(uri), THUMB_WIDTH)
            } catch (_: Throwable) {
                null
            }
            // v1.8.1: 첫 시도가 실패하면 아주 조금 기다렸다 한 번 더 (권한이 막 붙는 순간 대비).
            if (bmp == null) {
                try {
                    Thread.sleep(120L)
                } catch (_: Throwable) {
                }
                bmp = try {
                    ImagesToPdf.loadBitmap(applicationContext, Uri.parse(uri), THUMB_WIDTH)
                } catch (_: Throwable) {
                    null
                }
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
                    failed.remove(uri)
                    thumbs[uri] = bmp
                    renderList()
                } else {
                    failed.add(uri)
                    renderList()
                }
            }
        }
    }

    // -----------------------------------------------------------------------------------
    // v1.8 — full-screen 돋보기 (PhotoPickerActivity와 함께 쓰는 PhotoZoomDialog)
    //   v1.7.3의 검은 전체 화면 · 두 손가락 확대(최대 6배) · 고른 회전 그대로 · 닫기 버튼 ·
    //   화면 꺼짐 방지(FLAG_KEEP_SCREEN_ON) 동작을 그대로 옮겼다.
    // -----------------------------------------------------------------------------------

    private fun showPhotoPreview(index: Int, item: PhotoItem) {
        if (destroyed) return
        dismissPreview()
        val dialog = PhotoZoomDialog(this, item.uri, index + 1, item.normalizedTurns)
        zoomDialog = dialog
        dialog.show()
    }

    private fun dismissPreview() {
        try {
            zoomDialog?.dismiss()
        } catch (_: Exception) {
        }
        zoomDialog = null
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

    /** 회전만 한 사본(원본 [base]는 그대로 둔다 — 필터 처리에 쓰기 위해). */
    private fun orientedThumb(base: Bitmap, turns: Int): Bitmap {
        val t = ((turns % 4) + 4) % 4
        if (t == 0) return base
        return try {
            val matrix = android.graphics.Matrix().apply { postRotate(t * 90f) }
            Bitmap.createBitmap(base, 0, 0, base.width, base.height, matrix, true)
        } catch (_: Exception) {
            base
        }
    }

    private fun filterKey(item: PhotoItem): String = "${item.uri}#${item.normalizedTurns}#${filter.name}"

    private fun requestFilteredThumb(item: PhotoItem, base: Bitmap, key: String) {
        if (!filtering.add(key)) return
        val turns = item.normalizedTurns
        val f = filter
        worker.execute {
            val result = try {
                val oriented = orientedThumb(base, turns)
                val out = ScanFilters.apply(oriented, f)
                if (oriented != base && oriented !== out) {
                    try {
                        oriented.recycle()
                    } catch (_: Exception) {
                    }
                }
                out
            } catch (_: Throwable) {
                null
            }
            runOnUiThread {
                filtering.remove(key)
                if (destroyed || result == null) {
                    try {
                        result?.recycle()
                    } catch (_: Exception) {
                    }
                    return@runOnUiThread
                }
                if (f != filter) {
                    try {
                        result.recycle()
                    } catch (_: Exception) {
                    }
                    return@runOnUiThread
                }
                filteredThumbs[key] = result
                renderList()
            }
        }
    }

    companion object {
        const val EXTRA_URIS = "photo_uris"
        const val EXTRA_TURNS = "photo_turns"
        const val EXTRA_FILTER = "photo_filter"
        private const val BUNDLE_URIS = "state_uris"
        private const val BUNDLE_TURNS = "state_turns"
        private const val BUNDLE_FILTER = "state_filter"
        private const val THUMB_WIDTH = 480

        fun intent(context: Context, uris: List<String>, filter: ScanFilter = ScanFilter.ORIGINAL): Intent =
            PhotoShare.putUris(
                Intent(context, PhotoOrderActivity::class.java),
                EXTRA_URIS,
                uris
            ).putExtra(EXTRA_FILTER, filter.name)
    }
}
