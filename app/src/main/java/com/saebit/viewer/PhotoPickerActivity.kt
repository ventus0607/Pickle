package com.saebit.viewer

import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import java.util.concurrent.Executors

/**
 * v1.8 — in-app multi-photo picker ("사진 여러 장 → PDF 하나로").
 *
 * Android's system photo picker (PickMultipleVisualMedia) shows no magnifying glass on its
 * thumbnails before a photo is checked, so this screen reads photos straight from
 * [MediaStore.Images.Media.EXTERNAL_CONTENT_URI] (newest first) and draws its own grid:
 *
 *  - top-left of every card: selection checkbox + selection number badge (1, 2, …)
 *  - top-right of every card: white circular magnifying glass ([R.drawable.ic_magnify]) that
 *    opens the full-screen [ZoomPhotoView] dialog (up to 6× pinch zoom) BEFORE checking
 *  - bottom: compact strip of the selected photos in order (tap ✕ to remove) and the big
 *    `다음 (N장) · 순서/회전` button that goes straight into [PhotoOrderActivity].
 *
 * Asks READ_MEDIA_IMAGES on API 33+ and READ_EXTERNAL_STORAGE on API 24–32. When permission is
 * denied, the panel offers the system picker as a fallback (`기본 사진 선택기로 열기`).
 */
class PhotoPickerActivity : AppCompatActivity() {

    private lateinit var photoGrid: RecyclerView
    private lateinit var pickerLoading: ProgressBar
    private lateinit var pickerPanel: LinearLayout
    private lateinit var tvPanelTitle: TextView
    private lateinit var tvPanelBody: TextView
    private lateinit var tvPickerTitle: TextView
    private lateinit var tvPickerHint: TextView
    private lateinit var btnPickerGrant: MaterialButton
    private lateinit var btnPickerSystem: MaterialButton
    private lateinit var tvStripEmpty: TextView
    private lateinit var photoStripScroll: HorizontalScrollView
    private lateinit var photoStrip: LinearLayout
    private lateinit var btnPickerNext: MaterialButton

    private lateinit var adapter: PhotoAdapter
    private val selection = PhotoSelectionState(MainActivity.MAX_PHOTOS)
    private var photos: List<GalleryPhoto> = emptyList()
    private var purpose: String = PURPOSE_PDF

    private val worker = Executors.newSingleThreadExecutor()
    private val thumbPool = Executors.newFixedThreadPool(2)
    private val thumbCache = object : LruCache<String, Bitmap>(THUMB_CACHE_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val thumbWaiters = HashMap<String, MutableList<(Bitmap?) -> Unit>>()
    private var destroyed = false
    private var zoomDialog: PhotoZoomDialog? = null

    // READ_MEDIA_IMAGES (API 33+) / READ_EXTERNAL_STORAGE (API 24–32)
    // v1.8.1: Android 14+에서는 ‘일부 사진만 허용’도 받아들이도록 두 권한을 함께 요청한다.
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        if (PhotoPickerPermissions.isAnyGranted(granted) || hasPhotoPermission()) {
            loadPhotos()
        } else {
            showPermissionPanel()
        }
    }

    // Fallback when permission is denied: the phone's own photo picker.
    private val systemPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MainActivity.MAX_PHOTOS)
    ) { uris ->
        onSystemPicked(uris.orEmpty().filterNotNull())
    }

    private val legacySystemPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        onSystemPicked(PhotoShare.urisFrom(result.data).map { Uri.parse(it) })
    }

    // PhotoOrderActivity returns the final order + rotations; hand them straight back to MainActivity.
    private val orderLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        setResult(RESULT_OK, data)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_photo_picker)
        // v2.2.1: 상태바·컷아웃·내비게이션 바·키보드 영역에 화면이 겹치지 않게 안전 여백
        AppInsets.apply(this)

        photoGrid = findViewById(R.id.photoGrid)
        pickerLoading = findViewById(R.id.pickerLoading)
        pickerPanel = findViewById(R.id.pickerPanel)
        tvPanelTitle = findViewById(R.id.tvPickerPanelTitle)
        tvPanelBody = findViewById(R.id.tvPickerPanelBody)
        tvPickerTitle = findViewById(R.id.tvPickerTitle)
        tvPickerHint = findViewById(R.id.tvPickerHint)
        purpose = intent.getStringExtra(EXTRA_PURPOSE) ?: PURPOSE_PDF
        if (purpose == PURPOSE_OCR) {
            tvPickerTitle.text = getString(R.string.ocr_pick_title)
            tvPickerHint.text = getString(R.string.ocr_pick_hint)
        }
        btnPickerGrant = findViewById(R.id.btnPickerGrant)
        btnPickerSystem = findViewById(R.id.btnPickerSystem)
        tvStripEmpty = findViewById(R.id.tvPickerStripEmpty)
        photoStripScroll = findViewById(R.id.photoStripScroll)
        photoStrip = findViewById(R.id.photoStrip)
        btnPickerNext = findViewById(R.id.btnPickerNext)

        val btnBack: MaterialButton = findViewById(R.id.btnPickerBack)
        btnBack.setOnClickListener { finish() }

        val screenWidth = resources.displayMetrics.widthPixels
        val cellSize = (screenWidth - dp(8)) / GRID_COLUMNS
        adapter = PhotoAdapter(cellSize)
        photoGrid.layoutManager = GridLayoutManager(this, GRID_COLUMNS)
        photoGrid.adapter = adapter
        photoGrid.itemAnimator = null

        btnPickerGrant.setOnClickListener {
            try {
                permissionLauncher.launch(
                    PhotoPickerPermissions.permissionsForApi(Build.VERSION.SDK_INT)
                )
            } catch (_: Exception) {
                showPermissionPanel()
            }
        }
        btnPickerSystem.setOnClickListener { launchSystemPicker() }
        btnPickerNext.setOnClickListener {
            val uris = selection.uris()
            if (uris.isEmpty()) return@setOnClickListener
            launchOrder(uris)
        }

        // v1.8: 화면이 다시 만들어져도(회전 등) 고른 사진 순서를 되살린다.
        savedInstanceState?.getStringArrayList(STATE_SELECTED)?.let { selection.restore(it) }

        renderSelectedStrip()
        updateNextButton()

        if (hasPhotoPermission()) loadPhotos() else showPermissionPanel()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(STATE_SELECTED, ArrayList(selection.uris()))
    }

    override fun onDestroy() {
        destroyed = true
        try {
            zoomDialog?.dismiss()
        } catch (_: Exception) {
        }
        zoomDialog = null
        try {
            worker.shutdownNow()
        } catch (_: Exception) {
        }
        try {
            thumbPool.shutdownNow()
        } catch (_: Exception) {
        }
        thumbWaiters.clear()
        thumbCache.evictAll()
        super.onDestroy()
    }

    // ---------------------------------------------------------------------------------------
    // Permission + MediaStore loading
    // ---------------------------------------------------------------------------------------

    private fun hasPhotoPermission(): Boolean {
        for (permission in PhotoPickerPermissions.permissionsForApi(Build.VERSION.SDK_INT)) {
            if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
                return true
            }
        }
        return false
    }

    private fun showLoading() {
        pickerPanel.visibility = View.GONE
        photoGrid.visibility = View.GONE
        pickerLoading.visibility = View.VISIBLE
    }

    private fun showPermissionPanel() {
        photos = emptyList()
        adapter.notifyDataSetChanged()
        pickerLoading.visibility = View.GONE
        photoGrid.visibility = View.GONE
        pickerPanel.visibility = View.VISIBLE
        tvPanelTitle.text = getString(R.string.photo_picker_permission_title)
        tvPanelBody.text = getString(R.string.photo_picker_permission_body)
        btnPickerGrant.visibility = View.VISIBLE
        btnPickerSystem.visibility = View.VISIBLE
    }

    private fun showEmptyPanel() {
        pickerLoading.visibility = View.GONE
        photoGrid.visibility = View.GONE
        pickerPanel.visibility = View.VISIBLE
        tvPanelTitle.text = getString(R.string.photo_picker_empty_title)
        tvPanelBody.text = getString(R.string.photo_picker_empty_body)
        btnPickerGrant.visibility = View.GONE
        btnPickerSystem.visibility = View.VISIBLE
    }

    private fun loadPhotos() {
        if (destroyed) return
        showLoading()
        worker.execute {
            val list = queryGalleryPhotos()
            runOnUiThread {
                if (destroyed) return@runOnUiThread
                pickerLoading.visibility = View.GONE
                photos = list
                adapter.notifyDataSetChanged()
                if (list.isEmpty()) {
                    if (!hasPhotoPermission()) showPermissionPanel() else showEmptyPanel()
                } else {
                    pickerPanel.visibility = View.GONE
                    photoGrid.visibility = View.VISIBLE
                    photoGrid.scrollToPosition(0)
                }
            }
        }
    }

    private fun queryGalleryPhotos(): List<GalleryPhoto> {
        val out = ArrayList<GalleryPhoto>()
        try {
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.WIDTH,
                MediaStore.Images.Media.HEIGHT
            )
            val sortOrder =
                "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC"
            contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameIdx = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val dateIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                val sizeIdx = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
                val widthIdx = cursor.getColumnIndex(MediaStore.Images.Media.WIDTH)
                val heightIdx = cursor.getColumnIndex(MediaStore.Images.Media.HEIGHT)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idIdx)
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        id
                    )
                    out.add(
                        GalleryPhoto(
                            id = id,
                            uri = uri.toString(),
                            displayName = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                                cursor.getString(nameIdx) ?: ""
                            } else {
                                ""
                            },
                            dateAddedSeconds = if (dateIdx >= 0) cursor.getLong(dateIdx) else 0L,
                            sizeBytes = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L,
                            width = if (widthIdx >= 0 && !cursor.isNull(widthIdx)) cursor.getInt(widthIdx) else 0,
                            height = if (heightIdx >= 0 && !cursor.isNull(heightIdx)) cursor.getInt(heightIdx) else 0
                        )
                    )
                }
            }
        } catch (_: SecurityException) {
            // Permission was revoked in the meantime — caller shows the permission panel.
        } catch (_: Exception) {
            // Show whatever could be read (possibly nothing → empty panel).
        }
        return GalleryPhotoOrder.newestFirst(out)
    }

    // ---------------------------------------------------------------------------------------
    // Selection + bottom strip
    // ---------------------------------------------------------------------------------------

    private fun toggleSelection(photo: GalleryPhoto) {
        if (!selection.toggle(photo.uri)) {
            Toast.makeText(
                this,
                getString(R.string.photo_picker_max_reached, MainActivity.MAX_PHOTOS),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        adapter.notifyDataSetChanged()
        renderSelectedStrip()
        updateNextButton()
    }

    private fun renderSelectedStrip() {
        if (destroyed) return
        val uris = selection.uris()
        photoStrip.removeAllViews()
        if (uris.isEmpty()) {
            photoStripScroll.visibility = View.GONE
            tvStripEmpty.visibility = View.VISIBLE
            return
        }
        tvStripEmpty.visibility = View.GONE
        photoStripScroll.visibility = View.VISIBLE
        val inflater = LayoutInflater.from(this)
        uris.forEachIndexed { index, uri ->
            val item = inflater.inflate(R.layout.item_picker_selected, photoStrip, false)
            val tvNumber = item.findViewById<TextView>(R.id.tvStripNumber)
            val ivThumb = item.findViewById<ImageView>(R.id.ivStripThumb)
            val tvRemove = item.findViewById<TextView>(R.id.tvStripRemove)
            tvNumber.text = (index + 1).toString()
            tvNumber.typeface = AppFonts.bold(this)
            tvRemove.typeface = AppFonts.bold(this)
            tvRemove.contentDescription = getString(R.string.photo_picker_remove_desc, index + 1)
            tvRemove.setOnClickListener {
                if (selection.remove(uri)) {
                    adapter.notifyDataSetChanged()
                    renderSelectedStrip()
                    updateNextButton()
                }
            }
            requestThumb(uri, ivThumb)
            photoStrip.addView(item)
        }
        photoStripScroll.post { photoStripScroll.fullScroll(View.FOCUS_RIGHT) }
    }

    private fun updateNextButton() {
        val count = selection.count()
        btnPickerNext.text = if (purpose == PURPOSE_OCR) {
            if (count > 0) getString(R.string.ocr_pick_next, count)
            else getString(R.string.ocr_pick_next_zero)
        } else {
            getString(R.string.photo_picker_next, count)
        }
        btnPickerNext.isEnabled = count > 0
        btnPickerNext.alpha = if (count > 0) 1f else 0.5f
    }

    // ---------------------------------------------------------------------------------------
    // Thumbnails (LruCache + two decode threads)
    // ---------------------------------------------------------------------------------------

    private fun requestThumb(uri: String, target: ImageView) {
        target.setTag(R.id.tag_thumb_uri, uri)
        val cached = thumbCache.get(uri)
        if (cached != null && !cached.isRecycled) {
            target.setImageBitmap(cached)
            return
        }
        target.setImageDrawable(null)
        var waiters = thumbWaiters[uri]
        if (waiters == null) {
            waiters = ArrayList()
            thumbWaiters[uri] = waiters
            thumbPool.execute {
                val bmp = try {
                    ImagesToPdf.loadBitmap(applicationContext, Uri.parse(uri), THUMB_TARGET_WIDTH)
                } catch (_: Throwable) {
                    null
                }
                runOnUiThread {
                    if (destroyed) {
                        if (bmp != null && !bmp.isRecycled) bmp.recycle()
                        return@runOnUiThread
                    }
                    if (bmp != null && !bmp.isRecycled) thumbCache.put(uri, bmp)
                    val callbacks = thumbWaiters.remove(uri).orEmpty()
                    for (cb in callbacks) cb(bmp)
                }
            }
        }
        waiters.add { bmp ->
            if (target.getTag(R.id.tag_thumb_uri) == uri && bmp != null && !bmp.isRecycled) {
                target.setImageBitmap(bmp)
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Magnify BEFORE checking — full-screen ZoomPhotoView dialog (shared with PhotoOrderActivity)
    // ---------------------------------------------------------------------------------------

    private fun showZoom(photo: GalleryPhoto, position: Int) {
        if (destroyed) return
        try {
            zoomDialog?.dismiss()
        } catch (_: Exception) {
        }
        val dialog = PhotoZoomDialog(this, photo.uri, position + 1, 0)
        zoomDialog = dialog
        dialog.show()
    }

    // ---------------------------------------------------------------------------------------
    // Fallback: system photo picker (used when storage/photo permission is denied)
    // ---------------------------------------------------------------------------------------

    private fun launchSystemPicker() {
        val photoPickerAvailable = try {
            ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(this)
        } catch (_: Throwable) {
            false
        }
        if (photoPickerAvailable) {
            try {
                systemPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
                return
            } catch (_: Throwable) {
                // fall through to gallery multi-select
            }
        }
        try {
            legacySystemPickerLauncher.launch(
                Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
            )
        } catch (_: Exception) {
            try {
                legacySystemPickerLauncher.launch(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                )
            } catch (_: Exception) {
                Toast.makeText(this, getString(R.string.photos_pick_failed), Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun onSystemPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        for (uri in uris) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
                // Photo picker URIs are often one-shot grants — they stay readable in this process.
            }
        }
        launchOrder(uris.map { it.toString() })
    }

    /**
     * v1.8.1 — 고른 사진을 **앱 개인 폴더로 먼저 복사한 뒤** 순서·회전 화면을 연다.
     *
     * 사진 선택기의 `content://` 읽기 권한은 화면을 넘어갈 때 끊길 수 있어서, 썸네일이 비고
     * `사진을 크게 불러오지 못했어요.` 토스트가 떴다. 복사본(`file://`)은 권한과 상관없이
     * 언제든 읽히므로 순서·회전·돋보기·PDF가 모두 복사본을 쓴다([PhotoCache]).
     */
    private fun launchOrder(uris: List<String>) {
        if (destroyed) return
        btnPickerNext.isEnabled = false
        btnPickerNext.alpha = 0.5f
        val total = uris.size
        // 사진이 많으면 복사에 잠시 걸린다 — 버튼이 멈춘 것처럼 보이지 않게 알려 준다.
        if (total >= PREPARE_TOAST_THRESHOLD) {
            Toast.makeText(
                this,
                getString(R.string.photo_picker_preparing, total),
                Toast.LENGTH_SHORT
            ).show()
        }
        worker.execute {
            val plan = PhotoCache.copyAll(applicationContext, uris)
            runOnUiThread {
                if (destroyed) return@runOnUiThread
                updateNextButton()
                if (plan.failed > 0) {
                    Toast.makeText(
                        this,
                        getString(R.string.photo_picker_copy_partial, plan.failed, total),
                        Toast.LENGTH_SHORT
                    ).show()
                }
                try {
                    if (purpose == PURPOSE_OCR) {
                        // v2.1.0: 고른 사진을 글자 추출(OCR) 화면으로 바로 넘긴다.
                        startActivity(OcrReviewActivity.intent(this, plan.uris))
                        finish()
                    } else {
                        orderLauncher.launch(PhotoOrderActivity.intent(this, plan.uris))
                    }
                } catch (_: Exception) {
                    Toast.makeText(this, getString(R.string.photos_pick_failed), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    // ---------------------------------------------------------------------------------------
    // Grid adapter
    // ---------------------------------------------------------------------------------------

    private inner class PhotoAdapter(
        private val cellSize: Int
    ) : RecyclerView.Adapter<PhotoAdapter.PhotoHolder>() {

        inner class PhotoHolder(view: View) : RecyclerView.ViewHolder(view) {
            val ivThumb: ImageView = view.findViewById(R.id.ivPickThumb)
            val cbPick: CheckBox = view.findViewById(R.id.cbPick)
            val tvNumber: TextView = view.findViewById(R.id.tvPickNumber)
            val btnMagnify: AppCompatImageButton = view.findViewById(R.id.btnPickMagnify)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PhotoHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_gallery_photo, parent, false)
            val lp = RecyclerView.LayoutParams(cellSize, cellSize)
            val margin = dp(2)
            lp.setMargins(margin, margin, margin, margin)
            view.layoutParams = lp
            return PhotoHolder(view)
        }

        override fun getItemCount(): Int = photos.size

        override fun onBindViewHolder(holder: PhotoHolder, position: Int) {
            val photo = photos[position]
            val uri = photo.uri
            val selected = selection.isSelected(uri)
            val number = selection.number(uri)

            holder.cbPick.isChecked = selected
            holder.cbPick.contentDescription = getString(
                if (selected) R.string.photo_picker_selected_desc
                else R.string.photo_picker_select_desc,
                number ?: (position + 1)
            )
            if (number != null) {
                holder.tvNumber.visibility = View.VISIBLE
                holder.tvNumber.text = number.toString()
                holder.tvNumber.typeface = AppFonts.bold(this@PhotoPickerActivity)
            } else {
                holder.tvNumber.visibility = View.GONE
            }
            holder.ivThumb.contentDescription = getString(
                if (selected) R.string.photo_picker_selected_desc
                else R.string.photo_picker_select_desc,
                number ?: (position + 1)
            )
            holder.btnMagnify.contentDescription =
                getString(R.string.photo_picker_magnify_desc, position + 1)

            // Tapping the card (or its checkbox backdrop) toggles the check.
            holder.itemView.setOnClickListener { toggleSelection(photo) }
            // Magnifying glass opens the photo full screen BEFORE it is checked.
            holder.btnMagnify.setOnClickListener { showZoom(photo, position) }

            requestThumb(uri, holder.ivThumb)
        }
    }

    companion object {
        const val EXTRA_PURPOSE = "picker_purpose"
        const val PURPOSE_PDF = "pdf"
        const val PURPOSE_OCR = "ocr"
        private const val GRID_COLUMNS = 3
        private const val THUMB_TARGET_WIDTH = 384
        private const val THUMB_CACHE_KB = 24 * 1024
        private const val STATE_SELECTED = "picker_selected_uris"
        private const val PREPARE_TOAST_THRESHOLD = 6

        fun intent(context: android.content.Context, purpose: String): Intent =
            Intent(context, PhotoPickerActivity::class.java).putExtra(EXTRA_PURPOSE, purpose)
    }
}
