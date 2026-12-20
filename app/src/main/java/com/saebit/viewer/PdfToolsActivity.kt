package com.saebit.viewer

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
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
 * v2.0.0 — PDF 합치기 · 페이지 골라 빼기 화면.
 *
 * - [MODE_MERGE]: PDF를 2개 이상 골라 위/아래로 순서를 바꾼 뒤 하나의 PDF로 합친다.
 * - [MODE_EXTRACT]: PDF 하나를 골라 쪽별 썸네일을 보고 남길 페이지만 체크해 새 PDF로 뺀다.
 *
 * 실제 페이지 복사는 [PdfToolkit] (PDFBox)이 맡으므로 글자·벡터·링크가 그대로 남는다.
 */
class PdfToolsActivity : AppCompatActivity() {

    private lateinit var tvTitle: TextView
    private lateinit var tvHint: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvLoading: TextView
    private lateinit var llTools: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var loadingBox: LinearLayout
    private lateinit var btnPick: MaterialButton
    private lateinit var btnAction: MaterialButton

    private val worker = Executors.newSingleThreadExecutor()
    private var mode = MODE_MERGE
    private var busy = false
    private var destroyed = false

    private class Source(val uri: Uri, val name: String, val file: File, val pages: Int)

    private class PageThumb(val index: Int, val bitmap: Bitmap?) {
        var selected = false
    }

    private val mergeSources = ArrayList<Source>()
    private var extractSource: Source? = null
    private val pageThumbs = ArrayList<PageThumb>()
    private val checkBoxes = ArrayList<CheckBox>()
    private var pendingSaveFile: File? = null

    private val mergePicker = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) addMergeSources(uris)
    }

    private val extractPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) loadExtractSource(uri)
    }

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
                toast(if (ok) getString(R.string.pdf_saved_ok) else getString(R.string.pdf_save_failed))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_pdf_tools)
        // v2.2.1: 상태바·컷아웃·내비게이션 바·키보드 영역에 화면이 겹치지 않게 안전 여백
        AppInsets.apply(this)

        if (savedInstanceState != null) {
            // 화면 회전 등으로 다시 만들어지면 고른 목록이 사라지므로 처음부터 다시 고르게 한다.
            finish()
            return
        }
        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_MERGE

        tvTitle = findViewById(R.id.tvPdfToolsTitle)
        tvHint = findViewById(R.id.tvPdfToolsHint)
        tvStatus = findViewById(R.id.tvPdfToolsStatus)
        tvLoading = findViewById(R.id.tvPdfToolsLoading)
        llTools = findViewById(R.id.llPdfTools)
        scroll = findViewById(R.id.svPdfTools)
        loadingBox = findViewById(R.id.pdfToolsLoading)
        btnPick = findViewById(R.id.btnPdfToolsPick)
        btnAction = findViewById(R.id.btnPdfToolsAction)
        val btnBack: MaterialButton = findViewById(R.id.btnPdfToolsBack)

        btnBack.setOnClickListener { finish() }
        btnPick.setOnClickListener { launchPicker() }
        btnAction.setOnClickListener { onAction() }

        if (mode == MODE_EXTRACT) {
            tvTitle.text = getString(R.string.pdf_tools_extract_title)
            tvHint.text = getString(R.string.pdf_tools_extract_hint)
            btnPick.text = getString(R.string.pdf_tools_extract_pick)
            renderExtract()
            launchPicker()
        } else {
            tvTitle.text = getString(R.string.pdf_tools_merge_title)
            tvHint.text = getString(R.string.pdf_tools_merge_hint)
            btnPick.text = getString(R.string.pdf_tools_merge_pick)
            renderMerge()
        }
    }

    override fun onDestroy() {
        destroyed = true
        for (t in pageThumbs) {
            try { t.bitmap?.recycle() } catch (_: Exception) {}
        }
        pageThumbs.clear()
        try { worker.shutdownNow() } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun launchPicker() {
        if (busy) return
        try {
            if (mode == MODE_EXTRACT) {
                extractPicker.launch(arrayOf("application/pdf"))
            } else {
                mergePicker.launch(arrayOf("application/pdf"))
            }
        } catch (_: Exception) {
            toast(getString(R.string.pdf_tools_pick_failed))
        }
    }

    // ---------------------------------------------------------------------------------------
    // 합치기 — 고른 PDF 목록과 순서
    // ---------------------------------------------------------------------------------------

    private fun addMergeSources(uris: List<Uri>) {
        setBusy(true, getString(R.string.pdf_tools_loading))
        val existing = mergeSources.map { it.uri.toString() }.toHashSet()
        val fresh = uris.filter { existing.add(it.toString()) }
        if (fresh.isEmpty()) {
            setBusy(false)
            return
        }
        worker.execute {
            val added = ArrayList<Source>()
            var failed = 0
            for (uri in fresh) {
                try {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (_: Exception) {
                }
                val name = FileTypeDetector.displayNameOf(applicationContext, uri)
                    ?: uri.lastPathSegment?.substringAfterLast('/')
                    ?: getString(R.string.pdf_tools_default_name)
                val file = LocalFileCache.materialize(applicationContext, uri, name)
                val pages = if (file != null) PdfToolkit.pageCount(file) else 0
                if (file != null && pages > 0) {
                    added.add(Source(uri, name, file, pages))
                } else {
                    failed++
                }
            }
            runOnUiThread {
                if (destroyed) return@runOnUiThread
                mergeSources.addAll(added)
                setBusy(false)
                if (failed > 0) toast(getString(R.string.pdf_tools_cannot_read_count, failed))
                renderMerge()
            }
        }
    }

    private fun renderMerge() {
        llTools.removeAllViews()
        btnPick.text = getString(R.string.pdf_tools_merge_add)
        if (mergeSources.isEmpty()) {
            llTools.addView(makeEmptyView(getString(R.string.pdf_tools_merge_empty)))
            tvStatus.text = ""
            btnAction.text = getString(R.string.pdf_tools_merge_action_short)
            btnAction.isEnabled = false
            btnAction.alpha = 0.5f
            return
        }
        for ((index, src) in mergeSources.withIndex()) {
            llTools.addView(makeMergeRow(index, src))
        }
        val totalPages = mergeSources.sumOf { it.pages }
        tvStatus.text = getString(R.string.pdf_tools_merge_status, mergeSources.size, totalPages)
        btnAction.text = getString(R.string.pdf_tools_merge_action, mergeSources.size)
        val ready = mergeSources.size >= 2
        btnAction.isEnabled = ready
        btnAction.alpha = if (ready) 1f else 0.5f
    }

    private fun makeMergeRow(index: Int, src: Source): View {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density + 0.5f).toInt()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(6), dp(8))
            background = ContextCompat.getDrawable(this@PdfToolsActivity, R.drawable.bg_recent_card)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val badge = TextView(this).apply {
            text = (index + 1).toString()
            textSize = 18f
            typeface = AppFonts.bold(this@PdfToolsActivity)
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = ContextCompat.getDrawable(this@PdfToolsActivity, R.drawable.bg_badge)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(10)
                rightMargin = dp(6)
            }
        }
        val nameView = TextView(this).apply {
            text = src.name
            textSize = 16f
            typeface = AppFonts.bold(this@PdfToolsActivity)
            setTextColor(ContextCompat.getColor(this@PdfToolsActivity, R.color.ink))
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        }
        val metaView = TextView(this).apply {
            text = getString(R.string.pdf_tools_pages_count, src.pages)
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@PdfToolsActivity, R.color.ink_muted))
        }
        texts.addView(nameView)
        texts.addView(metaView)

        fun smallButton(label: String, enabled: Boolean, onClick: () -> Unit): MaterialButton =
            MaterialButton(this).apply {
                text = label
                textSize = 15f
                isAllCaps = false
                minWidth = 0
                minimumWidth = 0
                minHeight = dp(46)
                insetTop = 0
                insetBottom = 0
                setPadding(dp(6), 0, dp(6), 0)
                setTextColor(ContextCompat.getColor(this@PdfToolsActivity, R.color.primary))
                backgroundTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(this@PdfToolsActivity, R.color.primary_light)
                )
                cornerRadius = dp(10)
                isEnabled = enabled
                alpha = if (enabled) 1f else 0.35f
                layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { rightMargin = dp(3) }
                setOnClickListener { onClick() }
            }

        val btnUp = smallButton("▲", index > 0) {
            if (index > 0) {
                val item = mergeSources.removeAt(index)
                mergeSources.add(index - 1, item)
                renderMerge()
            }
        }
        val btnDown = smallButton("▼", index < mergeSources.size - 1) {
            if (index < mergeSources.size - 1) {
                val item = mergeSources.removeAt(index)
                mergeSources.add(index + 1, item)
                renderMerge()
            }
        }
        val btnRemove = smallButton("✕", true) {
            mergeSources.removeAt(index)
            renderMerge()
        }
        row.addView(badge)
        row.addView(texts)
        row.addView(btnUp)
        row.addView(btnDown)
        row.addView(btnRemove)
        return row
    }

    // ---------------------------------------------------------------------------------------
    // 페이지 골라 빼기 — 쪽별 썸네일과 체크박스
    // ---------------------------------------------------------------------------------------

    private fun loadExtractSource(uri: Uri) {
        setBusy(true, getString(R.string.pdf_tools_loading))
        worker.execute {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
            val name = FileTypeDetector.displayNameOf(applicationContext, uri)
                ?: uri.lastPathSegment?.substringAfterLast('/')
                ?: getString(R.string.pdf_tools_default_name)
            val file = LocalFileCache.materialize(applicationContext, uri, name)
            val pages = if (file != null) PdfToolkit.pageCount(file) else 0
            if (file == null || pages <= 0) {
                runOnUiThread {
                    if (destroyed) return@runOnUiThread
                    setBusy(false)
                    toast(getString(R.string.pdf_tools_cannot_read))
                }
                return@execute
            }
            runOnUiThread {
                if (destroyed) return@runOnUiThread
                extractSource = Source(uri, name, file, pages)
                tvLoading.text = getString(R.string.pdf_tools_rendering)
                tvStatus.text = getString(R.string.pdf_tools_page_count, pages)
            }
            val thumbs = renderThumbnails(file, pages)
            runOnUiThread {
                if (destroyed) {
                    for (b in thumbs) try { b?.recycle() } catch (_: Exception) {}
                    return@runOnUiThread
                }
                clearThumbs()
                for ((i, bmp) in thumbs.withIndex()) pageThumbs.add(PageThumb(i, bmp))
                setBusy(false)
                renderExtract()
            }
        }
    }

    /** Runs on [worker]. Renders each page as a small bitmap for the page picker. */
    private fun renderThumbnails(file: File, pageCount: Int): List<Bitmap?> {
        val out = ArrayList<Bitmap?>()
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        val widthPx = if (pageCount > 80) 150 else 230
        try {
            pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            for (i in 0 until renderer.pageCount) {
                if (destroyed) break
                var bmp: Bitmap? = null
                try {
                    val page = renderer.openPage(i)
                    try {
                        val ratio = page.height.toFloat() / page.width.toFloat().coerceAtLeast(1f)
                        val w = widthPx
                        val h = (w * ratio).toInt().coerceAtLeast(1)
                        val created = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        created.eraseColor(Color.WHITE)
                        page.render(created, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp = created
                    } finally {
                        try { page.close() } catch (_: Exception) {}
                    }
                } catch (_: OutOfMemoryError) {
                    bmp = null
                } catch (_: Throwable) {
                    bmp = null
                }
                out.add(bmp)
            }
        } catch (_: Throwable) {
            // Encrypted / damaged: leave what was rendered so far.
        } finally {
            try { renderer?.close() } catch (_: Exception) {}
            try { pfd?.close() } catch (_: Exception) {}
        }
        return out
    }

    private fun clearThumbs() {
        for (t in pageThumbs) {
            try { t.bitmap?.recycle() } catch (_: Exception) {}
        }
        pageThumbs.clear()
        checkBoxes.clear()
    }

    private fun renderExtract() {
        llTools.removeAllViews()
        checkBoxes.clear()
        btnPick.text = getString(R.string.pdf_tools_extract_pick)
        val src = extractSource
        if (src == null) {
            llTools.addView(makeEmptyView(getString(R.string.pdf_tools_extract_empty)))
            tvStatus.text = ""
            btnAction.text = getString(R.string.pdf_tools_extract_action_short)
            btnAction.isEnabled = false
            btnAction.alpha = 0.5f
            return
        }
        btnPick.text = getString(R.string.pdf_tools_extract_other)

        llTools.addView(makeExtractToolbar(src))
        if (pageThumbs.isEmpty()) {
            llTools.addView(makeEmptyView(getString(R.string.pdf_tools_render_failed)))
        } else {
            val density = resources.displayMetrics.density
            fun dp(v: Int) = (v * density + 0.5f).toInt()
            var row: LinearLayout? = null
            for ((i, thumb) in pageThumbs.withIndex()) {
                if (i % GRID_COLUMNS == 0) {
                    row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                    }
                    llTools.addView(row)
                }
                row?.addView(makePageCell(thumb, ::dp))
            }
        }
        updateExtractStatus()
    }

    private fun makeExtractToolbar(src: Source): View {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density + 0.5f).toInt()
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(8))
        }
        val name = TextView(this).apply {
            text = src.name
            textSize = 15f
            typeface = AppFonts.bold(this@PdfToolsActivity)
            setTextColor(ContextCompat.getColor(this@PdfToolsActivity, R.color.ink))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        fun chip(label: String, onClick: () -> Unit): MaterialButton = MaterialButton(this).apply {
            text = label
            textSize = 14f
            isAllCaps = false
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(44)
            insetTop = 0
            insetBottom = 0
            setPadding(dp(8), 0, dp(8), 0)
            setTextColor(ContextCompat.getColor(this@PdfToolsActivity, R.color.primary))
            backgroundTintList = ColorStateList.valueOf(
                ContextCompat.getColor(this@PdfToolsActivity, R.color.primary_light)
            )
            cornerRadius = dp(10)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(44)
            ).apply { leftMargin = dp(4) }
            setOnClickListener { onClick() }
        }
        val btnAll = chip(getString(R.string.pdf_tools_select_all)) { setAllSelected(true) }
        val btnNone = chip(getString(R.string.pdf_tools_select_none)) { setAllSelected(false) }
        bar.addView(name)
        bar.addView(btnAll)
        bar.addView(btnNone)
        return bar
    }

    private fun makePageCell(thumb: PageThumb, dp: (Int) -> Int): View {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val frame = android.widget.FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            background = ContextCompat.getDrawable(this@PdfToolsActivity, R.drawable.bg_recent_card)
        }
        val image = ImageView(this).apply {
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(3), dp(3), dp(3), dp(3))
            contentDescription = getString(R.string.pdf_tools_page_item, thumb.index + 1)
            if (thumb.bitmap != null) setImageBitmap(thumb.bitmap)
            layoutParams = android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        frame.addView(image)

        val check = CheckBox(this).apply {
            text = getString(R.string.pdf_tools_page_item, thumb.index + 1)
            textSize = 15f
            typeface = AppFonts.bold(this@PdfToolsActivity)
            setTextColor(ContextCompat.getColor(this@PdfToolsActivity, R.color.ink))
            isChecked = thumb.selected
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnCheckedChangeListener { _, checked ->
                thumb.selected = checked
                updateExtractStatus()
            }
        }
        checkBoxes.add(check)
        cell.addView(frame)
        cell.addView(check)
        cell.setOnClickListener { check.toggle() }
        return cell
    }

    private fun setAllSelected(selected: Boolean) {
        for (cb in checkBoxes) cb.isChecked = selected
        updateExtractStatus()
    }

    private var lastSelectedCount = 0

    private fun updateExtractStatus() {
        val total = pageThumbs.size
        val selected = pageThumbs.count { it.selected }
        lastSelectedCount = selected
        tvStatus.text = getString(R.string.pdf_tools_extract_count, total, selected)
        btnAction.text = if (selected > 0) {
            getString(R.string.pdf_tools_extract_action, selected)
        } else {
            getString(R.string.pdf_tools_extract_action_short)
        }
        btnAction.isEnabled = selected > 0 && !busy
        btnAction.alpha = if (selected > 0) 1f else 0.5f
    }

    // ---------------------------------------------------------------------------------------
    // 실행 — 합치기 / 빼기
    // ---------------------------------------------------------------------------------------

    private fun onAction() {
        if (busy) return
        if (mode == MODE_EXTRACT) {
            val src = extractSource
            val selected = pageThumbs.filter { it.selected }.map { it.index }.sorted()
            if (src == null || selected.isEmpty()) {
                toast(getString(R.string.pdf_tools_extract_need_one))
                return
            }
            if (PdfToolkit.isEncrypted(src.file)) {
                showError(getString(R.string.pdf_tools_encrypted))
                return
            }
            runWork(getString(R.string.pdf_tools_working), {
                val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.KOREA).format(Date())
                val base = src.name.substringBeforeLast('.', src.name)
                val outName = getString(R.string.pdf_tools_extract_output_name, base, stamp)
                val out = File(LocalFileCache.exportsDir(this), LocalFileCache.sanitize(outName))
                val result = PdfToolkit.extract(src.file, selected, out)
                Triple(result, selected.size, false)
            })
        } else {
            if (mergeSources.size < 2) {
                toast(getString(R.string.pdf_tools_merge_need_two))
                return
            }
            if (mergeSources.any { PdfToolkit.isEncrypted(it.file) }) {
                showError(getString(R.string.pdf_tools_encrypted))
                return
            }
            val files = mergeSources.map { it.file }
            val total = mergeSources.sumOf { it.pages }
            runWork(getString(R.string.pdf_tools_working), {
                val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.KOREA).format(Date())
                val outName = getString(R.string.pdf_tools_merge_output_name, stamp)
                val out = File(LocalFileCache.exportsDir(this), LocalFileCache.sanitize(outName))
                val result = PdfToolkit.merge(files, out)
                Triple(result, total, false)
            })
        }
    }

    /** Runs a PDFBox job on [worker] and shows the result dialog on the UI thread. */
    private fun runWork(label: String, job: () -> Triple<File?, Int, Boolean>) {
        setBusy(true, label)
        worker.execute {
            var result: File? = null
            var pages = 0
            try {
                val r = job()
                result = r.first
                pages = r.second
            } catch (_: Throwable) {
                result = null
            }
            runOnUiThread {
                if (destroyed) return@runOnUiThread
                setBusy(false)
                val file = result
                if (file == null) {
                    showError(getString(R.string.pdf_tools_failed))
                } else {
                    showReadyDialog(file, pages)
                }
            }
        }
    }

    private fun showError(message: String) {
        AlertDialog.Builder(this)
            .setTitle(R.string.pdf_tools_error_title)
            .setMessage(message)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun showReadyDialog(file: File, pages: Int) {
        AlertDialog.Builder(this)
            .setTitle(R.string.pdf_tools_ready_title)
            .setMessage(
                getString(
                    R.string.pdf_tools_ready_body,
                    file.name,
                    RecentFormat.formatSize(file.length()),
                    pages
                )
            )
            .setPositiveButton(R.string.pdf_share) { _, _ -> sharePdf(file) }
            .setNeutralButton(R.string.pdf_save) { _, _ -> savePdfToDevice(file) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun sharePdf(file: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, file.name)
                putExtra(Intent.EXTRA_TITLE, file.name)
                clipData = ClipData.newUri(contentResolver, file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, getString(R.string.share_title)))
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.share_failed))
        } catch (_: Exception) {
            toast(getString(R.string.share_failed))
        }
    }

    private fun savePdfToDevice(file: File) {
        pendingSaveFile = file
        try {
            saveLauncher.launch(
                Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_TITLE, file.name)
                }
            )
        } catch (_: Exception) {
            pendingSaveFile = null
            toast(getString(R.string.pdf_save_failed))
        }
    }

    private fun setBusy(value: Boolean, label: String? = null) {
        busy = value
        if (label != null) tvLoading.text = label
        loadingBox.visibility = if (value) View.VISIBLE else View.GONE
        btnPick.isEnabled = !value
        btnPick.alpha = if (value) 0.5f else 1f
        if (value) {
            btnAction.isEnabled = false
            btnAction.alpha = 0.5f
        } else if (mode == MODE_EXTRACT) {
            updateExtractStatus()
        } else {
            btnAction.isEnabled = mergeSources.size >= 2
            btnAction.alpha = if (mergeSources.size >= 2) 1f else 0.5f
        }
    }

    private fun makeEmptyView(text: String): View {
        val density = resources.displayMetrics.density
        return TextView(this).apply {
            this.text = text
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(this@PdfToolsActivity, R.color.ink_muted))
            setLineSpacing(4f * density, 1f)
            setPadding(24, 48, 24, 48)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val EXTRA_MODE = "extra_mode"
        const val MODE_MERGE = "merge"
        const val MODE_EXTRACT = "extract"
        private const val GRID_COLUMNS = 3
    }
}
