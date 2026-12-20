package com.saebit.viewer

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import java.io.File
import java.util.concurrent.Executors

/**
 * v2.1.0 — 카메라로 서류를 1장~여러 장 **연속 촬영**하는 화면.
 *
 * 시스템 카메라 앱(`ActivityResultContracts.TakePicture`)으로 한 장씩 찍고, 찍은 사진을 아래
 * 띠에 차례로 쌓는다. `다음 장 찍기`로 계속 찍고 `완료`를 누르면
 *  - [PURPOSE_PDF] : 보정·순서 화면([PhotoOrderActivity])으로 넘겨 필터·정렬 후 PDF로
 *  - [PURPOSE_OCR] : 글자 추출 화면([OcrReviewActivity])으로 넘겨 한글(.hwpx)로
 * 어느 쪽이든 `갤러리에서 추가`로 휴대폰 사진을 같은 목록에 이어 붙일 수 있다.
 *
 * 촬영본은 앱 캐시 `scan_camera/`에 저장하고 FileProvider로 카메라 앱에 넘긴다
 * (CAMERA 권한이 없는 앱도 시스템 카메라의 사진 촬영 결과를 받을 수 있다).
 */
class ScanCaptureActivity : AppCompatActivity() {

    private lateinit var tvTitle: TextView
    private lateinit var tvHint: TextView
    private lateinit var tvEmpty: TextView
    private lateinit var tvCount: TextView
    private lateinit var emptyBox: View
    private lateinit var pagesBox: View
    private lateinit var stripScroll: HorizontalScrollView
    private lateinit var strip: LinearLayout
    private lateinit var btnCapture: MaterialButton
    private lateinit var btnCaptureMore: MaterialButton
    private lateinit var btnDone: MaterialButton
    private lateinit var btnGallery: MaterialButton
    private lateinit var actionRow: View

    private var purpose: String = PURPOSE_PDF
    private val pages = ArrayList<String>()
    private val thumbCache = HashMap<String, Bitmap>()
    private val loading = HashSet<String>()
    private var pendingFile: File? = null
    private var destroyed = false
    private val worker = Executors.newSingleThreadExecutor()

    private val takePicture = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok ->
        val file = pendingFile
        pendingFile = null
        if (ok && file != null && file.isFile && file.length() > 0L) {
            pages.add(Uri.fromFile(file).toString())
            refreshUi()
            scrollStripToEnd()
        } else {
            try {
                file?.delete()
            } catch (_: Exception) {
            }
            if (ok) {
                Toast.makeText(this, getString(R.string.scan_camera_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val galleryPicker = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MainActivity.MAX_PHOTOS)
    ) { uris ->
        onGalleryPicked(uris)
    }

    private val legacyGalleryPicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        onGalleryPicked(PhotoShare.urisFrom(result.data).map { Uri.parse(it) })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_scan_capture)
        // v2.2.1: 상태바·컷아웃·내비게이션 바·키보드 영역에 화면이 겹치지 않게 안전 여백
        AppInsets.apply(this)

        purpose = intent.getStringExtra(EXTRA_PURPOSE) ?: PURPOSE_PDF
        tvTitle = findViewById(R.id.tvScanTitle)
        tvHint = findViewById(R.id.tvScanHint)
        tvEmpty = findViewById(R.id.tvScanEmpty)
        tvCount = findViewById(R.id.tvScanCount)
        emptyBox = findViewById(R.id.scanEmptyBox)
        pagesBox = findViewById(R.id.scanPagesBox)
        stripScroll = findViewById(R.id.scanStripScroll)
        strip = findViewById(R.id.scanStrip)
        btnCapture = findViewById(R.id.btnScanCapture)
        btnCaptureMore = findViewById(R.id.btnScanCaptureMore)
        btnDone = findViewById(R.id.btnScanDone)
        btnGallery = findViewById(R.id.btnScanGallery)
        actionRow = findViewById(R.id.scanActionRow)
        val btnBack: MaterialButton = findViewById(R.id.btnScanBack)

        val ocr = purpose == PURPOSE_OCR
        tvTitle.text = getString(if (ocr) R.string.scan_title_ocr else R.string.scan_title)
        tvHint.text = getString(if (ocr) R.string.scan_hint_ocr else R.string.scan_hint)
        btnCapture.setOnClickListener { launchCamera() }
        btnCaptureMore.setOnClickListener { launchCamera() }
        btnDone.setOnClickListener { finishWithPages() }
        btnGallery.setOnClickListener { launchGallery() }
        btnBack.setOnClickListener { finish() }

        pages.addAll(savedInstanceState?.getStringArrayList(STATE_PAGES).orEmpty())
        cleanOldScans()
        refreshUi()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(STATE_PAGES, ArrayList(pages))
    }

    override fun onDestroy() {
        destroyed = true
        try {
            worker.shutdownNow()
        } catch (_: Exception) {
        }
        for (b in thumbCache.values) {
            try {
                if (!b.isRecycled) b.recycle()
            } catch (_: Exception) {
            }
        }
        thumbCache.clear()
        super.onDestroy()
    }

    // ---------------------------------------------------------------------------------------

    private fun launchCamera() {
        val dir = File(cacheDir, SCAN_DIR).apply { mkdirs() }
        val file = File(dir, "scan-" + System.currentTimeMillis() + ".jpg")
        pendingFile = file
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        try {
            takePicture.launch(uri)
        } catch (_: Exception) {
            pendingFile = null
            Toast.makeText(this, getString(R.string.scan_camera_no_app), Toast.LENGTH_LONG).show()
        }
    }

    private fun launchGallery() {
        val available = try {
            ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(this)
        } catch (_: Throwable) {
            false
        }
        try {
            if (available) {
                galleryPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            } else {
                legacyGalleryPicker.launch(
                    Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                )
            }
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.scan_pick_failed), Toast.LENGTH_LONG).show()
        }
    }

    private fun onGalleryPicked(uris: List<Uri>) {
        val list = uris.filterNotNull()
        if (list.isEmpty()) return
        Toast.makeText(this, getString(R.string.photos_working, list.size), Toast.LENGTH_SHORT).show()
        worker.execute {
            val plan = PhotoCache.copyAll(applicationContext, list.map { it.toString() })
            runOnUiThread {
                if (destroyed) return@runOnUiThread
                val before = pages.size
                for (u in plan.uris) {
                    if (pages.size >= MainActivity.MAX_PHOTOS) break
                    pages.add(u)
                }
                if (pages.size == before) {
                    Toast.makeText(this, getString(R.string.scan_pick_failed), Toast.LENGTH_SHORT).show()
                } else {
                    refreshUi()
                    scrollStripToEnd()
                }
            }
        }
    }

    private fun finishWithPages() {
        if (pages.isEmpty()) return
        setResult(
            RESULT_OK,
            Intent()
                .putStringArrayListExtra(EXTRA_URIS, ArrayList(pages))
                .putExtra(EXTRA_PURPOSE, purpose)
        )
        finish()
    }

    private fun refreshUi() {
        val count = pages.size
        val ocr = purpose == PURPOSE_OCR
        if (count == 0) {
            emptyBox.visibility = View.VISIBLE
            pagesBox.visibility = View.GONE
            btnCapture.visibility = View.VISIBLE
            actionRow.visibility = View.GONE
            btnDone.isEnabled = false
            return
        }
        emptyBox.visibility = View.GONE
        pagesBox.visibility = View.VISIBLE
        btnCapture.visibility = View.GONE
        actionRow.visibility = View.VISIBLE
        btnDone.isEnabled = true
        btnDone.text = getString(if (ocr) R.string.scan_done_ocr else R.string.scan_done_pdf, count)
        tvCount.text = getString(R.string.scan_count, count)
        renderStrip()
    }

    private fun renderStrip() {
        strip.removeAllViews()
        val inflater = LayoutInflater.from(this)
        pages.forEachIndexed { index, uri ->
            val item = inflater.inflate(R.layout.item_scan_page, strip, false)
            val iv = item.findViewById<ImageView>(R.id.ivScanThumb)
            val tvIndex = item.findViewById<TextView>(R.id.tvScanIndex)
            val btnRemove = item.findViewById<TextView>(R.id.btnScanRemove)
            tvIndex.text = (index + 1).toString()
            tvIndex.typeface = AppFonts.bold(this)
            btnRemove.contentDescription = getString(R.string.scan_remove_desc, index + 1)
            btnRemove.setOnClickListener {
                if (index in pages.indices) {
                    pages.removeAt(index)
                    refreshUi()
                }
            }
            iv.tag = uri
            val cached = thumbCache[uri]
            if (cached != null && !cached.isRecycled) {
                iv.setImageBitmap(cached)
            } else {
                loadThumb(uri, iv)
            }
            strip.addView(item)
        }
    }

    private fun loadThumb(uri: String, target: ImageView) {
        if (!loading.add(uri)) return
        worker.execute {
            val bmp = try {
                ImagesToPdf.loadBitmap(applicationContext, Uri.parse(uri), THUMB_WIDTH)
            } catch (_: Throwable) {
                null
            }
            runOnUiThread {
                loading.remove(uri)
                if (destroyed) {
                    try {
                        bmp?.recycle()
                    } catch (_: Exception) {
                    }
                    return@runOnUiThread
                }
                if (bmp != null) {
                    thumbCache[uri] = bmp
                    if (target.tag == uri) target.setImageBitmap(bmp)
                }
            }
        }
    }

    private fun scrollStripToEnd() {
        stripScroll.post { stripScroll.fullScroll(View.FOCUS_RIGHT) }
    }

    /** 오래된 스캔 촬영본이 캐시에 쌓이지 않게 3일 지난 파일을 정리한다. */
    private fun cleanOldScans() {
        try {
            val dir = File(cacheDir, SCAN_DIR)
            val cutoff = System.currentTimeMillis() - 3L * 24 * 60 * 60 * 1000
            dir.listFiles().orEmpty().forEach { f ->
                val keep = pages.any { it.endsWith("/" + f.name) }
                if (!keep && f.lastModified() < cutoff) f.delete()
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        const val EXTRA_URIS = "scan_uris"
        const val EXTRA_PURPOSE = "scan_purpose"
        const val PURPOSE_PDF = "pdf"
        const val PURPOSE_OCR = "ocr"
        private const val STATE_PAGES = "state_scan_pages"
        private const val SCAN_DIR = "scan_camera"
        private const val THUMB_WIDTH = 240

        fun intent(context: Context, purpose: String): Intent =
            Intent(context, ScanCaptureActivity::class.java).putExtra(EXTRA_PURPOSE, purpose)
    }
}
