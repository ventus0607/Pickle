package com.saebit.viewer

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.android.material.button.MaterialButton
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * v2.1.0 — 사진·스캔 글자 추출(OCR) 결과 화면.
 *
 * 1) 받은 사진들을 차례로 [MlKitOcrEngine] (한국어 내장 모델)으로 읽어 [OcrPage] 목록을 만든다.
 * 2) 쪽마다 사진 미리보기와 **고칠 수 있는 글자 상자**를 보여 준다.
 * 3) `한글(.hwpx)로 만들기` → 사용자가 고친 쪽은 줄 단위 문단으로, 그대로 둔 쪽은 표·문단·그림 배치를
 *    살려 [OcrLayout] → [HwpxWriter]로 표준 HWPX 파일을 만든다.
 *    v2.2.0: ML Kit 글자 상자 바깥의 그래프·도표·도장 영역을 찾아 크롭·PNG 인코딩해 [OcrPage.figures]에
 *    담고([OcrFigureExtractor]), 화면에 쪽별·전체 **문단·표·그림 개수 요약**을 보여 준다.
 * 4) 만든 파일은 앱 캐시(`exports/`)에 저장되고, `새빛 뷰어로 열기` · `공유` · `폰에 저장`을 고를 수 있다.
 */
class OcrReviewActivity : AppCompatActivity() {

    private lateinit var tvProgress: TextView
    private lateinit var loadingBox: View
    private lateinit var scroll: ScrollView
    private lateinit var pagesBox: LinearLayout
    private lateinit var tvStatus: TextView
    private lateinit var btnMake: MaterialButton

    private val uris = ArrayList<String>()
    private val pages = ArrayList<OcrPage>()
    private val pageSummaries = ArrayList<OcrLayout.Summary>()
    private val editors = ArrayList<EditText>()
    private val originalTexts = ArrayList<String>()
    private var busy = false
    private var destroyed = false
    private var pendingSaveFile: File? = null

    private val worker = Executors.newSingleThreadExecutor()
    private val thumbPool = Executors.newFixedThreadPool(2)
    private val engine: OcrEngine by lazy { MlKitOcrEngine() }

    private val saveLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val source = pendingSaveFile
        pendingSaveFile = null
        if (result.resultCode != RESULT_OK || source == null) return@registerForActivityResult
        val destination = result.data?.data ?: return@registerForActivityResult
        worker.execute {
            val ok = try {
                contentResolver.openOutputStream(destination)?.use { out ->
                    source.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
                }
                true
            } catch (_: Exception) {
                false
            }
            runOnUiThread {
                toast(getString(if (ok) R.string.ocr_save_ok else R.string.ocr_save_failed))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ocr_review)
        // v2.2.1: 상태바·컷아웃·내비게이션 바·키보드 영역에 화면이 겹치지 않게 안전 여백
        AppInsets.apply(this)

        if (savedInstanceState != null) {
            // 회전 등으로 다시 만들어지면 인식 결과를 다시 읽어야 하므로 처음부터 연다.
            finish()
            return
        }
        val incoming = intent.getStringArrayListExtra(EXTRA_URIS).orEmpty()
        if (incoming.isEmpty()) {
            finish()
            return
        }
        uris.addAll(incoming)

        tvProgress = findViewById(R.id.tvOcrProgress)
        loadingBox = findViewById(R.id.llOcrLoading)
        scroll = findViewById(R.id.svOcr)
        pagesBox = findViewById(R.id.llOcrPages)
        tvStatus = findViewById(R.id.tvOcrStatus)
        btnMake = findViewById(R.id.btnOcrMake)
        val btnBack: MaterialButton = findViewById(R.id.btnOcrBack)
        btnBack.setOnClickListener { finish() }
        btnMake.setOnClickListener { makeHwpx() }
        btnMake.isEnabled = false
        btnMake.alpha = 0.5f

        // ML Kit 인식기 초기화는 메인 스레드에서 미리 해 둔다 (실패하면 이유를 안내)
        try {
            engine
        } catch (_: Throwable) {
            AlertDialog.Builder(this)
                .setTitle(R.string.ocr_review_title)
                .setMessage(R.string.ocr_engine_unavailable)
                .setPositiveButton(R.string.close) { _, _ -> finish() }
                .setCancelable(false)
                .show()
            return
        }

        tvProgress.text = getString(R.string.ocr_reading, 1, uris.size)
        runOcr()
    }

    override fun onDestroy() {
        destroyed = true
        try {
            worker.shutdownNow()
        } catch (_: Exception) {
        }
        try {
            thumbPool.shutdownNow()
        } catch (_: Exception) {
        }
        try {
            engine.close()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    // ---------------------------------------------------------------------------------------
    // 1) OCR
    // ---------------------------------------------------------------------------------------

    private fun runOcr() {
        worker.execute {
            val results = ArrayList<OcrPage>()
            var failure: String? = null
            for ((index, uri) in uris.withIndex()) {
                val current = index + 1
                runOnUiThread {
                    if (!destroyed) tvProgress.text = getString(R.string.ocr_reading, current, uris.size)
                }
                try {
                    val bitmap = ImagesToPdf.loadBitmap(applicationContext, Uri.parse(uri), OCR_WIDTH)
                    if (bitmap == null) {
                        results.add(OcrPage(0, 0, emptyList()))
                        continue
                    }
                    try {
                        val recognized = engine.recognize(bitmap)
                        // v2.2.0 — 글자 상자 바깥의 그래프·그림·도장을 찾아 잘라 둔다.
                        val withFigures = try {
                            attachFigures(bitmap, recognized)
                        } catch (_: Throwable) {
                            recognized
                        }
                        results.add(withFigures)
                    } finally {
                        try {
                            bitmap.recycle()
                        } catch (_: Exception) {
                        }
                    }
                } catch (e: OutOfMemoryError) {
                    results.add(OcrPage(0, 0, emptyList()))
                } catch (_: Throwable) {
                    failure = getString(R.string.ocr_failed)
                    results.add(OcrPage(0, 0, emptyList()))
                }
            }
            runOnUiThread {
                if (destroyed) return@runOnUiThread
                pages.addAll(results)
                showPages()
                val msg = failure
                if (msg != null) toast(msg)
                else if (pages.all { it.lines.isEmpty() }) showNothingDialog()
            }
        }
    }

    /**
     * v2.2.0 — OCR 글자 상자(과 표 영역) 바깥에 있는 비백색 시각 영역을 찾아 크롭하고
     * PNG로 인코딩해 [OcrPage.figures]에 담는다.
     */
    private fun attachFigures(bitmap: Bitmap, page: OcrPage): OcrPage {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return page
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return OcrFigureExtractor.extract(w, h, pixels, page)
    }

    private fun showNothingDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.ocr_review_title)
            .setMessage(R.string.ocr_nothing_recognized)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    // ---------------------------------------------------------------------------------------
    // 2) 결과 화면 (쪽마다 사진 + 편집 상자)
    // ---------------------------------------------------------------------------------------

    private fun showPages() {
        loadingBox.visibility = View.GONE
        scroll.visibility = View.VISIBLE
        pagesBox.removeAllViews()
        editors.clear()
        originalTexts.clear()
        pageSummaries.clear()
        for (page in pages) pageSummaries.add(OcrLayout.summarizePage(page))
        btnMake.isEnabled = true
        btnMake.alpha = 1f

        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density + 0.5f).toInt()

        for ((index, page) in pages.withIndex()) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_app_card)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }

            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val tvLabel = TextView(this).apply {
                text = getString(R.string.ocr_page_label, index + 1)
                setTextColor(ContextCompat.getColor(this@OcrReviewActivity, R.color.primary))
                textSize = 16f
                typeface = AppFonts.bold(this@OcrReviewActivity)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val summary = pageSummaries.getOrElse(index) { OcrLayout.Summary(0, 0, 0) }
            val tvLines = TextView(this).apply {
                val lineCount = page.lines.count { it.text.isNotBlank() }
                text = getString(R.string.ocr_page_summary, index + 1, summary.paragraphs, summary.tables, summary.figures)
                if (lineCount == 0 && summary.figures == 0) setTextColor(ContextCompat.getColor(this@OcrReviewActivity, R.color.badge_pdf_ink))
                else setTextColor(ContextCompat.getColor(this@OcrReviewActivity, R.color.ink_soft))
                textSize = 13f
                typeface = AppFonts.regular(this@OcrReviewActivity)
            }
            header.addView(tvLabel)
            header.addView(tvLines)
            card.addView(header)

            // 사진 미리보기 (작게)
            val preview = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(ContextCompat.getColor(this@OcrReviewActivity, R.color.surface))
                contentDescription = getString(R.string.ocr_page_image_desc, index + 1)
            }
            card.addView(
                preview,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)).apply {
                    topMargin = dp(8)
                }
            )
            loadPreview(uris.getOrNull(index), preview)

            // 고칠 수 있는 글자 상자
            val edit = EditText(this).apply {
                setText(page.plainText())
                textSize = 15f
                typeface = AppFonts.regular(this@OcrReviewActivity)
                setTextColor(ContextCompat.getColor(this@OcrReviewActivity, R.color.ink))
                setHintTextColor(ContextCompat.getColor(this@OcrReviewActivity, R.color.ink_soft))
                hint = getString(R.string.ocr_review_hint)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                gravity = Gravity.TOP or Gravity.START
                isVerticalScrollBarEnabled = true
                setBackgroundResource(R.drawable.bg_text_area)
                setPadding(dp(10), dp(10), dp(10), dp(10))
                minHeight = dp(120)
            }
            edit.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    updateStatus()
                }
            })
            card.addView(
                edit,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(10)
                }
            )
            editors.add(edit)
            originalTexts.add(page.plainText())
            pagesBox.addView(card)
        }
        updateStatus()
    }

    private fun loadPreview(uri: String?, target: ImageView) {
        if (uri == null) return
        thumbPool.execute {
            val bmp = try {
                ImagesToPdf.loadBitmap(applicationContext, Uri.parse(uri), 720)
            } catch (_: Throwable) {
                null
            }
            runOnUiThread {
                if (destroyed) {
                    try {
                        bmp?.recycle()
                    } catch (_: Exception) {
                    }
                } else if (bmp != null) {
                    target.setImageBitmap(bmp)
                }
            }
        }
    }

    private fun updateStatus() {
        var paragraphs = 0
        var tables = 0
        var figures = 0
        for (s in pageSummaries) {
            paragraphs += s.paragraphs
            tables += s.tables
            figures += s.figures
        }
        var chars = 0
        for (e in editors) chars += e.text?.length ?: 0
        tvStatus.text = getString(R.string.ocr_status_all, pages.size, paragraphs, tables, figures, chars)
    }

    // ---------------------------------------------------------------------------------------
    // 3) HWPX 만들기
    // ---------------------------------------------------------------------------------------

    private fun makeHwpx() {
        if (busy || pages.isEmpty()) return
        busy = true
        btnMake.isEnabled = false
        btnMake.alpha = 0.5f
        btnMake.text = getString(R.string.ocr_making)
        loadingBox.visibility = View.VISIBLE
        tvProgress.text = getString(R.string.ocr_making)

        val edited = HashMap<Int, String>()
        for (i in editors.indices) {
            val now = editors[i].text?.toString().orEmpty()
            if (now != originalTexts.getOrElse(i) { "" }) edited[i] = now
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.KOREA).format(Date())
        val outName = getString(R.string.ocr_output_name, stamp)

        worker.execute {
            var outFile: File? = null
            var summary = OcrLayout.Summary(0, 0, 0)
            try {
                val doc = OcrLayout.toDocument("글자 추출", pages, edited)
                summary = OcrLayout.summarize(doc)
                val out = File(LocalFileCache.exportsDir(applicationContext), outName)
                assets.open(HWPX_SKELETON).use { template ->
                    HwpxWriter.writeFile(doc, template, out)
                }
                if (out.isFile && out.length() > 0L) outFile = out
            } catch (_: Throwable) {
                outFile = null
            }
            val resultSummary = summary
            runOnUiThread {
                if (destroyed) return@runOnUiThread
                busy = false
                btnMake.text = getString(R.string.ocr_make_hwpx)
                btnMake.isEnabled = true
                btnMake.alpha = 1f
                loadingBox.visibility = View.GONE
                scroll.visibility = View.VISIBLE
                val file = outFile
                if (file == null) {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.ocr_review_title)
                        .setMessage(R.string.ocr_failed)
                        .setPositiveButton(R.string.close, null)
                        .show()
                } else {
                    showReadyDialog(file, resultSummary)
                }
            }
        }
    }

    private fun showReadyDialog(file: File, summary: OcrLayout.Summary) {
        AlertDialog.Builder(this)
            .setTitle(R.string.ocr_ready_title)
            .setMessage(
                getString(
                    R.string.ocr_ready_body,
                    file.name,
                    RecentFormat.formatSize(file.length()),
                    pages.size,
                    summary.paragraphs,
                    summary.tables,
                    summary.figures
                )
            )
            .setPositiveButton(R.string.ocr_open) { _, _ -> openFile(file) }
            .setNeutralButton(R.string.pdf_share) { _, _ -> shareFile(file) }
            .setNegativeButton(R.string.pdf_save) { _, _ -> saveFileToDevice(file) }
            .show()
    }

    private fun openFile(file: File) {
        try {
            val intent = Intent(this, DocumentActivity::class.java).apply {
                data = Uri.fromFile(file)
                putExtra(DocumentActivity.EXTRA_NAME, file.name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(intent)
        } catch (_: Exception) {
            toast(getString(R.string.recent_open_failed))
        }
    }

    private fun shareFile(file: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = HWPX_MIME
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, file.name)
                putExtra(Intent.EXTRA_TITLE, file.name)
                clipData = ClipData.newUri(contentResolver, file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, getString(R.string.ocr_share_title)))
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.share_failed))
        } catch (_: Exception) {
            toast(getString(R.string.share_failed))
        }
    }

    private fun saveFileToDevice(file: File) {
        pendingSaveFile = file
        try {
            saveLauncher.launch(
                Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = HWPX_MIME
                    putExtra(Intent.EXTRA_TITLE, file.name)
                }
            )
        } catch (_: Exception) {
            pendingSaveFile = null
            toast(getString(R.string.ocr_save_failed))
        }
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val EXTRA_URIS = "ocr_uris"
        private const val HWPX_SKELETON = "hwpx_skeleton.hwpx"
        private const val HWPX_MIME = "application/hwp+zip"
        private const val OCR_WIDTH = 1600

        fun intent(context: Context, uris: List<String>): Intent =
            Intent(context, OcrReviewActivity::class.java)
                .putStringArrayListExtra(EXTRA_URIS, ArrayList(uris))
    }
}
