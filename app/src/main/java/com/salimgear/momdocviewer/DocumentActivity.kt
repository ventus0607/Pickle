package com.salimgear.momdocviewer

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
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
import androidx.core.content.IntentCompat
import com.google.android.material.button.MaterialButton
import org.json.JSONTokener
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.Executors

class DocumentActivity : AppCompatActivity() {

    private lateinit var tvTitle: TextView
    private lateinit var pdfZoom: ZoomablePdfLayout
    private lateinit var pdfPages: LinearLayout
    private lateinit var webView: WebView
    private lateinit var messageScroll: ScrollView
    private lateinit var tvMessage: TextView
    private lateinit var loadingBox: LinearLayout
    private lateinit var tvLoading: TextView
    private lateinit var bottomBar: LinearLayout
    private lateinit var btnZoomIn: MaterialButton
    private lateinit var btnZoomOut: MaterialButton
    private lateinit var toolBar: LinearLayout
    private lateinit var extraBar: LinearLayout
    private lateinit var searchBar: LinearLayout
    private lateinit var etSearch: EditText
    private lateinit var tvSearchStatus: TextView
    private lateinit var zipScroll: ScrollView
    private lateinit var zipList: LinearLayout

    private val worker = Executors.newSingleThreadExecutor()
    private val pageBitmaps = ArrayList<Bitmap>()
    private val pageAnchors = HashMap<Int, TextView>()

    @Volatile private var renderToken = 0
    @Volatile private var currentType: DocType = DocType.UNKNOWN
    @Volatile private var webZoomIndex = 1
    @Volatile private var pdfDocument: PdfRenderer? = null
    @Volatile private var pdfPfd: ParcelFileDescriptor? = null
    @Volatile private var pdfLinks: Map<Int, List<DocLink>> = emptyMap()
    @Volatile private var currentUri: Uri? = null
    @Volatile private var currentLocalFile: File? = null
    @Volatile private var currentDocName: String = "문서"
    @Volatile private var currentRecordKey: String = ""

    /** HTML of the open document, kept so 형광펜 · 보기 설정 · PDF 변환 can re-render it. */
    @Volatile private var currentHtml: String? = null
    @Volatile private var currentZip: File? = null

    private var theme: DocTheme = DocTheme.NORMAL
    private var fontIndex = 0
    private var pendingScrollY = -1
    private var pendingPdfFile: File? = null

    private val notes by lazy { DocNotesStore(filesDir) }

    // Search state
    private var searchOpen = false
    private var searchQuery = ""
    private var webMatches = 0
    @Volatile private var pdfPageTexts: List<String>? = null
    private var pdfSearchPages: List<Int> = emptyList()
    private var pdfSearchIndex = 0
    private var highlightedPdfPage: Int? = null
    @Volatile private var pdfSearchToken = 0

    private val pickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val uri = result.data?.data ?: return@registerForActivityResult
            openDocument(uri, "문서")
        }
    }

    private val savePdfLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val source = pendingPdfFile
        pendingPdfFile = null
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
                toast(
                    if (ok) getString(R.string.pdf_saved_ok) else getString(R.string.pdf_save_failed)
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_document)

        tvTitle = findViewById(R.id.tvTitle)
        pdfZoom = findViewById(R.id.pdfZoom)
        pdfPages = findViewById(R.id.pdfPages)
        webView = findViewById(R.id.webView)
        messageScroll = findViewById(R.id.messageScroll)
        tvMessage = findViewById(R.id.tvMessage)
        loadingBox = findViewById(R.id.loadingBox)
        tvLoading = findViewById(R.id.tvLoading)
        bottomBar = findViewById(R.id.bottomBar)
        btnZoomIn = findViewById(R.id.btnZoomIn)
        btnZoomOut = findViewById(R.id.btnZoomOut)
        toolBar = findViewById(R.id.toolBar)
        extraBar = findViewById(R.id.extraBar)
        searchBar = findViewById(R.id.searchBar)
        etSearch = findViewById(R.id.etSearch)
        tvSearchStatus = findViewById(R.id.tvSearchStatus)
        zipScroll = findViewById(R.id.zipScroll)
        zipList = findViewById(R.id.zipList)

        val btnBack: MaterialButton = findViewById(R.id.btnBack)
        val btnOpenAnother: MaterialButton = findViewById(R.id.btnOpenAnother)
        val btnSearch: MaterialButton = findViewById(R.id.btnSearch)
        val btnShare: MaterialButton = findViewById(R.id.btnShare)
        val btnPrint: MaterialButton = findViewById(R.id.btnPrint)
        val btnSearchClose: MaterialButton = findViewById(R.id.btnSearchClose)
        val btnSearchPrev: MaterialButton = findViewById(R.id.btnSearchPrev)
        val btnSearchNext: MaterialButton = findViewById(R.id.btnSearchNext)
        val btnHighlight: MaterialButton = findViewById(R.id.btnHighlight)
        val btnMemo: MaterialButton = findViewById(R.id.btnMemo)
        val btnTheme: MaterialButton = findViewById(R.id.btnTheme)
        val btnPdf: MaterialButton = findViewById(R.id.btnPdf)

        val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        theme = DocTheme.fromName(prefs.getString(PREF_THEME, null))
        fontIndex = prefs.getInt(PREF_FONT, 1).coerceIn(0, FONT_ZOOM_LEVELS.size - 1)
        webZoomIndex = fontIndex

        btnBack.setOnClickListener { finish() }
        btnOpenAnother.setOnClickListener { launchPicker() }
        btnZoomIn.setOnClickListener { changeZoom(+1) }
        btnZoomOut.setOnClickListener { changeZoom(-1) }
        btnSearch.setOnClickListener { toggleSearchBar() }
        btnShare.setOnClickListener { shareCurrentDocument() }
        btnPrint.setOnClickListener { printCurrentDocument() }
        btnSearchClose.setOnClickListener { hideSearchBar(clearWeb = true) }
        btnSearchPrev.setOnClickListener { searchNavigate(forward = false) }
        btnSearchNext.setOnClickListener { searchNavigate(forward = true) }
        btnHighlight.setOnClickListener { addHighlight() }
        btnHighlight.setOnLongClickListener {
            confirmClearHighlights()
            true
        }
        btnMemo.setOnClickListener { editMemo() }
        btnTheme.setOnClickListener { openReadingSettings() }
        btnPdf.setOnClickListener { exportPdf() }
        etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                startSearch(etSearch.text.toString())
                true
            } else {
                false
            }
        }

        configureWebView()
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onDestroy() {
        renderToken++
        try {
            worker.shutdownNow()
        } catch (_: Exception) {
        }
        closePdfQuietly()
        try {
            webView.stopLoading()
            webView.destroy()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val intentUri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(
                intent, Intent.EXTRA_STREAM, Uri::class.java
            ) ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            else -> intent.data
        }
        if (intentUri == null) {
            showMessage(getString(R.string.error_no_file))
            return
        }
        val recordKey = intent.getStringExtra(EXTRA_RECORD_KEY)?.takeIf { it.isNotBlank() }
            ?: intentUri.toString()
        val localFile = intent.getStringExtra(EXTRA_LOCAL_PATH)
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it) }
            ?.takeIf { it.isFile && it.length() > 0 }
        val name = intent.getStringExtra(EXTRA_NAME)
            ?: FileTypeDetector.displayNameOf(this, intentUri)
            ?: localFile?.name
            ?: intentUri.lastPathSegment
            ?: "문서"
        if (localFile != null) {
            // Re-open the app's own recent copy: this works even after the original
            // KakaoTalk/SMS content:// permission has expired.
            openDocument(
                Uri.fromFile(localFile),
                name,
                recordKey = recordKey,
                fromLocalCopy = true
            )
        } else {
            openDocument(intentUri, name, recordKey = recordKey)
        }
    }

    private fun openDocument(
        uri: Uri,
        fallbackName: String,
        recordKey: String = uri.toString(),
        fromLocalCopy: Boolean = false
    ) {
        currentUri = uri
        currentRecordKey = recordKey
        currentHtml = null
        currentZip = null
        if (!fromLocalCopy) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
        }

        val name = FileTypeDetector.displayNameOf(this, uri) ?: fallbackName
        currentDocName = name
        tvTitle.text = name
        updateMemoBadge()

        // A new document starts with a clean search bar and no cached PDF text.
        clearSearchState()
        currentLocalFile = null
        currentType = DocType.UNKNOWN
        toolBar.visibility = View.VISIBLE
        extraBar.visibility = View.VISIBLE

        renderToken++
        val token = renderToken
        showLoading(getString(R.string.loading))

        worker.execute {
            val type = try {
                FileTypeDetector.detect(applicationContext, uri, name)
            } catch (_: Exception) {
                DocType.UNKNOWN
            }
            recordRecent(recordKey, name, type, uri, fromLocalCopy)
            runOnUiThread {
                if (token != renderToken || isDestroyed) return@runOnUiThread
                when (type) {
                    DocType.PDF -> showPdf(uri, name)
                    DocType.HWP, DocType.HWPX, DocType.DOCX, DocType.XLSX, DocType.XLS,
                    DocType.CSV, DocType.TXT ->
                        showHtmlDocument(uri, name, type)
                    DocType.HWP_LEGACY -> showMessage(
                        getString(R.string.hwp_legacy_title) + "\n\n" + getString(R.string.hwp_legacy_body)
                    )
                    DocType.ZIP -> showZip(uri, name)
                    DocType.UNKNOWN -> showMessage(getString(R.string.unmatched_file))
                }
            }
        }
    }

    /**
     * Saves the opened document into the recent list (with an internal copy so the row stays
     * re-openable after temporary content:// permissions expire). Runs on [worker]; never
     * throws into the viewer.
     */
    private fun recordRecent(
        recordKey: String,
        name: String,
        type: DocType,
        sourceUri: Uri,
        fromLocalCopy: Boolean
    ) {
        if (type == DocType.UNKNOWN || type == DocType.HWP_LEGACY) return
        val typeLabel = FileTypeDetector.label(type)
        try {
            val store = RecentDocsStore(applicationContext.filesDir)
            val sizeHint = if (fromLocalCopy) {
                try {
                    File(sourceUri.path ?: "").length()
                } catch (_: Exception) {
                    0L
                }
            } else {
                sizeOf(sourceUri)
            }
            val opener: (() -> InputStream?)? = if (fromLocalCopy) null else {
                {
                    try {
                        contentResolver.openInputStream(sourceUri)
                    } catch (_: Exception) {
                        null
                    }
                }
            }
            val entry = store.record(
                uri = recordKey,
                name = name,
                type = typeLabel,
                openedAt = System.currentTimeMillis(),
                sizeHint = sizeHint,
                openCopySource = opener
            )
            currentLocalFile = store.localFile(entry)
        } catch (_: Exception) {
            // The recent list is a convenience; never block opening a document because of it.
        }
    }

    private fun sizeOf(uri: Uri): Long {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !c.isNull(idx)) return c.getLong(idx)
                }
            }
        } catch (_: Exception) {
        }
        return 0L
    }

    // ---------------------------------------------------------------------------------------
    // PDF viewer (high-resolution PdfRenderer bitmaps in a pinch-zoom / drag container)
    // ---------------------------------------------------------------------------------------

    private fun showPdf(uri: Uri, name: String, localOverride: File? = null) {
        currentType = DocType.PDF
        currentHtml = null
        pdfLinks = emptyMap()
        clearPdfPages()
        pdfZoom.resetZoom()
        zipScroll.visibility = View.GONE

        pdfZoom.visibility = View.VISIBLE
        webView.visibility = View.GONE
        messageScroll.visibility = View.GONE
        bottomBar.visibility = View.VISIBLE
        toolBar.visibility = View.VISIBLE
        extraBar.visibility = View.VISIBLE
        showLoading(getString(R.string.loading_pdf))
        if (localOverride != null) currentLocalFile = localOverride

        val token = ++renderToken
        worker.execute {
            var opened = false
            try {
                closePdfInternal()
                val pfd = contentResolver.openFileDescriptor(uri, "r")
                    ?: throw IllegalStateException("파일을 열 수 없어요")
                val renderer = try {
                    PdfRenderer(pfd)
                } catch (t: Throwable) {
                    try { pfd.close() } catch (_: Exception) {}
                    throw t
                }
                val links = try {
                    PdfLinkExtractor.extract(applicationContext, uri)
                } catch (_: Throwable) {
                    emptyMap()
                }
                pdfPfd = pfd
                pdfDocument = renderer
                pdfLinks = links
                opened = true
                renderPdfPages(token)
            } catch (t: Throwable) {
                if (!opened && token == renderToken) {
                    handlePdfOpenFailure(uri, name, t, token)
                } else if (token == renderToken) {
                    runOnUiThread {
                        if (token == renderToken && !isDestroyed) showMessage(getString(R.string.error_open))
                    }
                }
            }
        }
    }

    /** Encrypted PDFs: PdfRenderer refuses them, so ask for the password and unlock a copy. */
    private fun handlePdfOpenFailure(uri: Uri, name: String, error: Throwable, token: Int) {
        val file = currentLocalFile?.takeIf { it.isFile && it.length() > 0 }
            ?: LocalFileCache.materialize(applicationContext, uri, name)
        val encrypted = file != null && (PdfPassword.looksEncrypted(file) || PdfPassword.isPasswordError(error))
        runOnUiThread {
            if (token != renderToken || isDestroyed) return@runOnUiThread
            if (encrypted && file != null) {
                askPdfPassword(file, token, null)
            } else {
                showMessage(getString(R.string.error_open))
            }
        }
    }

    private fun askPdfPassword(file: File, token: Int, errorMessage: String?) {
        if (isDestroyed || token != renderToken) return
        loadingBox.visibility = View.GONE
        val input = EditText(this).apply {
            hint = getString(R.string.pdf_password_hint)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.pdf_password_title)
            .setMessage(
                errorMessage ?: getString(R.string.pdf_password_body)
            )
            .setView(padded(input))
            .setPositiveButton(R.string.pdf_password_open, null)
            .setNegativeButton(R.string.pdf_password_cancel) { _, _ ->
                showMessage(getString(R.string.pdf_password_cancelled))
            }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val password = input.text.toString()
                if (password.isEmpty()) {
                    input.error = getString(R.string.pdf_password_empty)
                    return@setOnClickListener
                }
                dialog.dismiss()
                showLoading(getString(R.string.pdf_password_unlocking))
                worker.execute {
                    val out = File(cacheDir, "unlocked_${System.nanoTime()}.pdf")
                    try {
                        PdfPassword.removePassword(file, password, out)
                        runOnUiThread {
                            if (token == renderToken && !isDestroyed) {
                                showPdf(Uri.fromFile(out), currentDocName, localOverride = out)
                            }
                        }
                    } catch (_: PdfPassword.WrongPassword) {
                        runOnUiThread {
                            if (token == renderToken && !isDestroyed) {
                                askPdfPassword(file, token, getString(R.string.pdf_password_wrong))
                            }
                        }
                    } catch (_: Throwable) {
                        runOnUiThread {
                            if (token == renderToken && !isDestroyed) {
                                showMessage(getString(R.string.pdf_password_failed))
                            }
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    /**
     * Runs on [worker]. Renders every page of the open PDF at a high resolution (slightly
     * oversampled so pinch-zoom stays crisp) and hands the bitmaps to the UI thread.
     */
    private fun renderPdfPages(token: Int) {
        val renderer = pdfDocument ?: return
        val displayWidth = resources.displayMetrics.widthPixels.coerceAtLeast(480)
        val pageCount = try { renderer.pageCount } catch (_: Throwable) { 0 }
        if (pageCount <= 0) {
            runOnUiThread {
                if (token == renderToken && !isDestroyed) showMessage(getString(R.string.error_open))
            }
            return
        }
        val heapPixels = (Runtime.getRuntime().maxMemory() * 0.35 / 4.0).toLong()
        val perPagePixelBudget = (heapPixels / pageCount)
            .coerceIn(1_000_000L, 8_000_000L)

        var renderScale = PDF_RENDER_OVERSAMPLE
        var attempt = 0
        var result: ArrayList<RenderedPage>? = null
        while (result == null && attempt < 3) {
            if (token != renderToken) return
            val pages = ArrayList<RenderedPage>()
            val targetWidth = (displayWidth * renderScale).toInt().coerceIn(displayWidth, 2600)
            var outOfMemory = false
            for (i in 0 until pageCount) {
                if (token != renderToken) {
                    pages.forEach { try { it.bitmap.recycle() } catch (_: Exception) {} }
                    return
                }
                var bitmap: Bitmap? = null
                try {
                    val page = renderer.openPage(i)
                    try {
                        val ratio = page.height.toFloat() / page.width.toFloat().coerceAtLeast(1f)
                        var w = targetWidth
                        var h = (w * ratio).toInt().coerceAtLeast(1)
                        if (w.toLong() * h > perPagePixelBudget) {
                            val scale = Math.sqrt(perPagePixelBudget.toDouble() / (w.toLong() * h)).toFloat()
                            w = (w * scale).toInt().coerceAtLeast(1)
                            h = (h * scale).toInt().coerceAtLeast(1)
                        }
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap = bmp
                    } finally {
                        try { page.close() } catch (_: Exception) {}
                    }
                } catch (_: OutOfMemoryError) {
                    outOfMemory = true
                    bitmap = null
                    break
                } catch (_: Throwable) {
                    bitmap = null
                }
                val bmp = bitmap
                if (bmp != null) {
                    pages.add(RenderedPage(i, bmp, pdfLinks[i] ?: emptyList()))
                }
            }

            if (outOfMemory) {
                // Retry at a lower render resolution so every page still gets shown.
                pages.forEach { try { it.bitmap.recycle() } catch (_: Exception) {} }
                renderScale *= 0.75f
                attempt++
                continue
            }
            result = pages
        }

        val rendered = result
        runOnUiThread {
            if (token != renderToken || isDestroyed) {
                rendered?.forEach { try { it.bitmap.recycle() } catch (_: Exception) {} }
                return@runOnUiThread
            }
            if (rendered.isNullOrEmpty()) {
                showMessage(getString(R.string.error_open))
            } else {
                populatePdfPages(rendered)
            }
        }
    }

    private fun populatePdfPages(pages: List<RenderedPage>) {
        clearPdfPages()
        pdfZoom.visibility = View.VISIBLE
        webView.visibility = View.GONE
        messageScroll.visibility = View.GONE
        zipScroll.visibility = View.GONE
        bottomBar.visibility = View.VISIBLE
        toolBar.visibility = View.VISIBLE
        extraBar.visibility = View.VISIBLE

        for (rp in pages) {
            pageBitmaps.add(rp.bitmap)

            val pageLabel = TextView(this).apply {
                text = getString(R.string.page_label, rp.index + 1)
                textSize = 19f
                setTextColor(ContextCompat.getColor(this@DocumentActivity, R.color.primary_dark))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(dp(6), dp(10), dp(6), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            pageAnchors[rp.index] = pageLabel
            pdfPages.addView(pageLabel)

            val image = ImageView(this).apply {
                setImageBitmap(rp.bitmap)
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(Color.WHITE)
                contentDescription = getString(R.string.page_label, rp.index + 1)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            pdfPages.addView(image)

            if (rp.links.isNotEmpty()) {
                val linkTitle = TextView(this).apply {
                    text = getString(R.string.page_links_title)
                    textSize = 19f
                    setTextColor(ContextCompat.getColor(this@DocumentActivity, R.color.primary_dark))
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(dp(4), dp(14), dp(4), dp(2))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                pdfPages.addView(linkTitle)
                for (link in rp.links) {
                    pdfPages.addView(makeLinkButton(link))
                }
            }

            val divider = View(this).apply {
                setBackgroundColor(ContextCompat.getColor(this@DocumentActivity, R.color.border))
            }
            val dividerParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
            ).apply {
                topMargin = dp(22)
                bottomMargin = dp(6)
            }
            pdfPages.addView(divider, dividerParams)
        }

        loadingBox.visibility = View.GONE
        // New page views are measured on the next layout pass; reset the zoom afterwards.
        pdfZoom.post {
            pdfZoom.resetZoom()
            pdfZoom.requestLayout()
        }
    }

    private fun makeLinkButton(link: DocLink): MaterialButton {
        val button = MaterialButton(this)
        button.text = "🔗 " + (link.label.ifBlank { link.url })
        button.textSize = 20f
        button.isAllCaps = false
        button.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        button.setTextColor(Color.WHITE)
        button.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, R.color.primary)
        )
        button.cornerRadius = dp(14)
        button.minHeight = dp(64)
        button.setPadding(dp(16), dp(12), dp(16), dp(12))
        button.setOnClickListener { openLink(link.url) }
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(8)
        }
        button.layoutParams = params
        return button
    }

    // ---------------------------------------------------------------------------------------
    // HWP / HWPX / Word / Excel / CSV / TXT viewer (WebView with A4 HTML + themes)
    // ---------------------------------------------------------------------------------------

    private fun showHtmlDocument(uri: Uri, name: String, type: DocType) {
        currentType = type
        currentHtml = null
        webZoomIndex = fontIndex
        clearPdfPages()
        webView.visibility = View.GONE
        pdfZoom.visibility = View.GONE
        messageScroll.visibility = View.GONE
        zipScroll.visibility = View.GONE
        bottomBar.visibility = View.VISIBLE
        toolBar.visibility = View.VISIBLE
        extraBar.visibility = View.VISIBLE
        showLoading(loadingTextFor(type))

        val token = ++renderToken
        worker.execute {
            try {
                val html = buildHtmlFor(uri, name, type)
                if (html.isNullOrBlank()) {
                    runOnUiThread {
                        if (token == renderToken && !isDestroyed) showMessage(getString(R.string.empty_document))
                    }
                    return@execute
                }
                currentHtml = html
                runOnUiThread {
                    if (token != renderToken || isDestroyed) return@runOnUiThread
                    renderHtml(keepScroll = false)
                }
            } catch (e: HwpParser.UnsupportedHwpException) {
                runOnUiThread {
                    if (token != renderToken || isDestroyed) return@runOnUiThread
                    when (e.kind) {
                        HwpParser.UnsupportedKind.PASSWORD -> showMessage(
                            getString(R.string.hwp_password_title) + "\n\n" + getString(R.string.hwp_password_body)
                        )
                        HwpParser.UnsupportedKind.NOT_HWP -> showMessage(getString(R.string.error_open))
                    }
                }
            } catch (e: XlsParser.UnsupportedXlsException) {
                runOnUiThread {
                    if (token != renderToken || isDestroyed) return@runOnUiThread
                    showMessage(getString(R.string.xls_unsupported) + "\n\n" + (e.message ?: ""))
                }
            } catch (_: Throwable) {
                runOnUiThread {
                    if (token == renderToken && !isDestroyed) {
                        showMessage(getString(R.string.error_open))
                    }
                }
            }
        }
    }

    private fun loadingTextFor(type: DocType): String = when (type) {
        DocType.XLSX, DocType.XLS, DocType.CSV -> getString(R.string.loading_sheet)
        DocType.DOCX -> getString(R.string.loading_word)
        DocType.TXT -> getString(R.string.loading_text)
        else -> getString(R.string.loading)
    }

    /** Runs on [worker]. */
    private fun buildHtmlFor(uri: Uri, name: String, type: DocType): String? {
        when (type) {
            DocType.HWPX -> {
                val result = HwpxParser.parse(applicationContext, uri, name)
                if (!result.hasContent) return null
                return result.html
            }
            DocType.HWP -> {
                val input = contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("파일을 열 수 없어요")
                input.use { stream ->
                    val result = HwpParser.parse(stream, name)
                    if (!result.hasContent) return null
                    return result.html
                }
            }
            else -> {
                val file = currentLocalFile?.takeIf { it.isFile && it.length() > 0 }
                    ?: LocalFileCache.materialize(applicationContext, uri, name)
                    ?: throw IllegalStateException("파일을 열 수 없어요")
                return when (type) {
                    DocType.DOCX -> DocxParser.toHtml(file, name).takeIf { it.hasContent }?.html
                    DocType.XLSX -> XlsxParser.toHtml(file, name).html
                    DocType.XLS -> XlsParser.toHtml(file, name).html
                    DocType.CSV -> CsvParser.toHtml(file, name).html
                    DocType.TXT -> TxtParser.toHtml(file, name).html
                    else -> null
                }
            }
        }
    }

    /** Re-renders the open HTML document with the saved 형광펜 marks and the reading theme. */
    private fun renderHtml(keepScroll: Boolean) {
        val base = currentHtml ?: return
        val marks = try {
            notes.highlights(currentRecordKey)
        } catch (_: Exception) {
            emptyList()
        }
        val withMarks = HtmlHighlighter.apply(base, marks)
        val themed = DocHtml.applyOverlay(withMarks, theme.overlayCss())
        if (keepScroll) pendingScrollY = webView.scrollY
        webView.settings.textZoom = FONT_ZOOM_LEVELS[fontIndex]
        webView.setInitialScale(0)
        webView.loadDataWithBaseURL(null, themed, "text/html", "UTF-8", null)
        webView.visibility = View.VISIBLE
        loadingBox.visibility = View.GONE
        if (!keepScroll) webView.scrollTo(0, 0)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        webView.settings.apply {
            // Only the app's own generated HTML is loaded here (data: base URL, no file or
            // content access); JavaScript is needed to read the text the user selected for
            // 형광펜, and every network request is blocked below.
            javaScriptEnabled = true
            domStorageEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkImage = true
            blockNetworkLoads = false
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            loadWithOverviewMode = true
            useWideViewPort = true
            textZoom = FONT_ZOOM_LEVELS[0]
        }
        webView.setInitialScale(0)
        // Same light gray as the page background in DocHtml so overscroll looks seamless.
        webView.setBackgroundColor(Color.parseColor("#E7EAEE"))
        webView.setFindListener { activeMatchOrdinal, numberOfMatches, _ ->
            if (!searchOpen || searchQuery.isEmpty()) return@setFindListener
            if (currentType == DocType.PDF) return@setFindListener
            webMatches = numberOfMatches
            if (numberOfMatches <= 0) {
                tvSearchStatus.text = getString(R.string.search_no_result)
            } else {
                val ordinal = activeMatchOrdinal.coerceIn(0, numberOfMatches - 1) + 1
                tvSearchStatus.text = getString(R.string.search_result_count, ordinal, numberOfMatches)
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                return handleWebUrl(url)
            }

            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                val u = url ?: return false
                return handleWebUrl(u)
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val scheme = request?.url?.scheme?.lowercase()
                // Documents are fully self-contained (data: URIs); nothing may reach the network.
                return if (scheme == "http" || scheme == "https") {
                    WebResourceResponse(
                        "text/plain", "utf-8", 204, "Blocked", emptyMap(),
                        java.io.ByteArrayInputStream(ByteArray(0))
                    )
                } else {
                    null
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (isDestroyed) return
                try {
                    view?.evaluateJavascript(SELECTION_HOOK_JS, null)
                } catch (_: Exception) {
                }
                if (pendingScrollY >= 0) {
                    val y = pendingScrollY
                    pendingScrollY = -1
                    view?.post { view.scrollTo(0, y) }
                }
                if (loadingBox.visibility == View.VISIBLE && webView.visibility == View.VISIBLE) {
                    loadingBox.visibility = View.GONE
                }
            }
        }
    }

    private fun handleWebUrl(url: String): Boolean {
        val trimmed = url.trim()
        val lower = trimmed.lowercase()
        if (lower == "about:blank" || lower.startsWith("about:blank#") || lower.startsWith("javascript:")) {
            return true
        }
        if (lower.startsWith("http://") || lower.startsWith("https://") ||
            lower.startsWith("mailto:") || lower.startsWith("tel:") || lower.startsWith("www.")
        ) {
            openLink(trimmed)
        } else {
            Toast.makeText(this, getString(R.string.link_open_error), Toast.LENGTH_LONG).show()
        }
        return true
    }

    private fun openLink(rawUrl: String) {
        var url = rawUrl.trim()
        if (url.startsWith("www.", ignoreCase = true)) url = "https://$url"
        val lower = url.lowercase()
        if (!(lower.startsWith("http://") || lower.startsWith("https://") ||
                lower.startsWith("mailto:") || lower.startsWith("tel:"))
        ) {
            Toast.makeText(this, getString(R.string.link_open_error), Toast.LENGTH_LONG).show()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, getString(R.string.no_browser), Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.link_open_error), Toast.LENGTH_LONG).show()
        }
    }

    private fun changeZoom(delta: Int) {
        when (currentType) {
            DocType.PDF -> pdfZoom.zoomStep(delta)
            DocType.UNKNOWN -> {}
            else -> changeFont(delta)
        }
    }

    private fun changeFont(delta: Int) {
        if (currentHtml == null) return
        val next = (fontIndex + delta).coerceIn(0, FONT_ZOOM_LEVELS.size - 1)
        if (next == fontIndex) return
        fontIndex = next
        webZoomIndex = next
        getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(PREF_FONT, fontIndex).apply()
        webView.settings.textZoom = FONT_ZOOM_LEVELS[next]
        toast(getString(R.string.font_size_changed, FONT_ZOOM_LEVELS[next]))
    }

    private fun launchPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, FileTypeDetector.ALL_MIME_TYPES)
        }
        try {
            pickerLauncher.launch(intent)
        } catch (_: Exception) {
            try {
                pickerLauncher.launch(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                )
            } catch (_: Exception) {
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // 형광펜 · 메모 · 보기 설정
    // ---------------------------------------------------------------------------------------

    private fun addHighlight() {
        if (currentHtml == null || webView.visibility != View.VISIBLE) {
            toast(getString(R.string.highlight_unavailable))
            return
        }
        val js = "(function(){try{var s=window.__sbSel||String(window.getSelection()||'');" +
            "window.__sbSel='';return s;}catch(e){return '';}})()"
        webView.evaluateJavascript(js) { result ->
            val selected = decodeJsString(result)
            val snippet = selected.trim().replace(Regex("\\s+"), " ").take(MAX_HIGHLIGHT_CHARS)
            if (snippet.isBlank()) {
                toast(getString(R.string.highlight_select_first))
                return@evaluateJavascript
            }
            val record = notes.addHighlight(currentRecordKey, snippet) ?: return@evaluateJavascript
            val applied = HtmlHighlighter.apply(currentHtml ?: "", notes.highlights(currentRecordKey))
            if (!applied.contains("class=\"hl\"")) {
                notes.removeLastHighlight(currentRecordKey)
                toast(getString(R.string.highlight_failed))
                return@evaluateJavascript
            }
            renderHtml(keepScroll = true)
            toast(getString(R.string.highlight_added))
        }
    }

    private fun confirmClearHighlights() {
        val count = try {
            notes.highlights(currentRecordKey).size
        } catch (_: Exception) {
            0
        }
        if (count == 0) {
            toast(getString(R.string.highlight_none))
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.highlight_clear_title)
            .setMessage(getString(R.string.highlight_clear_body, count))
            .setPositiveButton(R.string.highlight_clear_confirm) { _, _ ->
                notes.clearHighlights(currentRecordKey)
                if (currentHtml != null) renderHtml(keepScroll = true)
                toast(getString(R.string.highlight_cleared))
            }
            .setNegativeButton(R.string.recent_delete_cancel, null)
            .show()
    }

    private fun editMemo() {
        val existing = try {
            notes.memo(currentRecordKey)
        } catch (_: Exception) {
            ""
        }
        val input = EditText(this).apply {
            setText(existing)
            hint = getString(R.string.memo_hint)
            minLines = 6
            gravity = Gravity.TOP or Gravity.START
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.memo_title)
            .setView(padded(input, top = 8))
            .setPositiveButton(R.string.memo_save) { _, _ ->
                notes.setMemo(currentRecordKey, input.text.toString())
                updateMemoBadge()
                toast(getString(R.string.memo_saved))
            }
            .setNegativeButton(R.string.recent_delete_cancel, null)
        if (existing.isNotEmpty()) {
            dialog.setNeutralButton(R.string.memo_delete) { _, _ ->
                notes.setMemo(currentRecordKey, "")
                updateMemoBadge()
                toast(getString(R.string.memo_deleted))
            }
        }
        dialog.show()
    }

    private fun updateMemoBadge() {
        val hasMemo = try {
            notes.memo(currentRecordKey).isNotEmpty()
        } catch (_: Exception) {
            false
        }
        tvTitle.text = if (hasMemo) "📝 $currentDocName" else currentDocName
    }

    private fun openReadingSettings() {
        if (currentType == DocType.PDF) {
            AlertDialog.Builder(this)
                .setTitle(R.string.view_settings)
                .setMessage(R.string.view_settings_pdf_body)
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }
        if (currentHtml == null) {
            toast(getString(R.string.view_settings_unavailable))
            return
        }
        val labels = DocTheme.entries.map { it.label }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.view_settings)
            .setSingleChoiceItems(labels, theme.ordinal) { dialog, which ->
                theme = DocTheme.entries[which]
                getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putString(PREF_THEME, theme.name).apply()
                dialog.dismiss()
                renderHtml(keepScroll = true)
            }
            .setPositiveButton(R.string.font_bigger) { _, _ -> changeFont(+1) }
            .setNegativeButton(R.string.font_smaller) { _, _ -> changeFont(-1) }
            .setNeutralButton(R.string.close, null)
            .show()
    }

    // ---------------------------------------------------------------------------------------
    // PDF 변환 (HWP·HWPX·Word·Excel·CSV·TXT → PDF)
    // ---------------------------------------------------------------------------------------

    private fun exportPdf() {
        if (currentType == DocType.PDF) {
            toast(getString(R.string.pdf_already))
            return
        }
        if (currentHtml == null || webView.visibility != View.VISIBLE) {
            toast(getString(R.string.pdf_convert_unavailable))
            return
        }
        showLoading(getString(R.string.pdf_converting))
        val fileName = LocalFileCache.sanitize(baseNameOf(currentDocName)) + ".pdf"
        val out = File(LocalFileCache.exportsDir(this), fileName)
        HtmlToPdf.export(webView, out) { file ->
            if (isDestroyed) return@export
            loadingBox.visibility = View.GONE
            if (file == null) {
                // 안전망: 화면 캡처로 만들지 못하면 시스템 인쇄 화면의 ‘PDF로 저장’을 안내한다.
                AlertDialog.Builder(this)
                    .setTitle(R.string.pdf_convert)
                    .setMessage(R.string.pdf_convert_failed)
                    .setPositiveButton(R.string.pdf_convert_print) { _, _ -> printWebDocument() }
                    .setNegativeButton(R.string.close, null)
                    .show()
            } else {
                showPdfReadyDialog(file)
            }
        }
    }

    private fun showPdfReadyDialog(file: File) {
        AlertDialog.Builder(this)
            .setTitle(R.string.pdf_ready_title)
            .setMessage(
                getString(
                    R.string.pdf_ready_body,
                    file.name,
                    RecentFormat.formatSize(file.length())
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
        } catch (_: Exception) {
            toast(getString(R.string.share_failed))
        }
    }

    private fun savePdfToDevice(file: File) {
        pendingPdfFile = file
        try {
            savePdfLauncher.launch(
                Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/pdf"
                    putExtra(Intent.EXTRA_TITLE, file.name)
                }
            )
        } catch (_: Exception) {
            pendingPdfFile = null
            toast(getString(R.string.pdf_save_failed))
        }
    }

    // ---------------------------------------------------------------------------------------
    // ZIP 압축파일 바로 열기
    // ---------------------------------------------------------------------------------------

    private fun showZip(uri: Uri, name: String) {
        currentType = DocType.ZIP
        currentHtml = null
        webView.visibility = View.GONE
        pdfZoom.visibility = View.GONE
        messageScroll.visibility = View.GONE
        zipScroll.visibility = View.GONE
        bottomBar.visibility = View.GONE
        toolBar.visibility = View.GONE
        extraBar.visibility = View.GONE
        showLoading(getString(R.string.loading_zip))

        val token = ++renderToken
        worker.execute {
            val file = currentLocalFile?.takeIf { it.isFile && it.length() > 0 }
                ?: LocalFileCache.materialize(applicationContext, uri, name)
            val listing = if (file != null) {
                try {
                    ZipArchive.list(file)
                } catch (_: Exception) {
                    ZipArchive.Listing(emptyList(), false)
                }
            } else {
                ZipArchive.Listing(emptyList(), false)
            }
            runOnUiThread {
                if (token != renderToken || isDestroyed) return@runOnUiThread
                if (file == null || listing.entries.isEmpty()) {
                    showMessage(getString(R.string.zip_empty))
                } else {
                    currentZip = file
                    renderZipListing(name, listing.entries)
                }
            }
        }
    }

    private fun renderZipListing(zipName: String, entries: List<ZipArchive.Entry>) {
        zipList.removeAllViews()
        loadingBox.visibility = View.GONE
        zipScroll.visibility = View.VISIBLE
        toolBar.visibility = View.GONE
        extraBar.visibility = View.GONE
        bottomBar.visibility = View.GONE
        pdfZoom.visibility = View.GONE
        webView.visibility = View.GONE
        messageScroll.visibility = View.GONE

        val header = TextView(this).apply {
            text = getString(R.string.zip_header, zipName, entries.size)
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@DocumentActivity, R.color.ink))
            setPadding(dp(4), dp(4), dp(4), dp(10))
        }
        zipList.addView(header)

        val hint = TextView(this).apply {
            text = getString(R.string.zip_hint)
            textSize = 16f
            setTextColor(ContextCompat.getColor(this@DocumentActivity, R.color.ink_muted))
            setPadding(dp(4), 0, dp(4), dp(10))
        }
        zipList.addView(hint)

        for (entry in entries) {
            zipList.addView(makeZipRow(entry))
        }
    }

    private fun makeZipRow(entry: ZipArchive.Entry): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(10), dp(8), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val type = ZipArchive.docTypeOf(entry.name)
        val icon = TextView(this).apply {
            text = when {
                type == DocType.PDF -> "📄"
                type == DocType.XLSX || type == DocType.XLS || type == DocType.CSV -> "📊"
                type == DocType.DOCX -> "📝"
                type == DocType.HWP || type == DocType.HWPX -> "📝"
                type == DocType.TXT -> "📃"
                type == DocType.ZIP -> "🗜"
                ZipArchive.isImage(entry.name) -> "🖼"
                else -> "📁"
            }
            textSize = 22f
            setPadding(0, 0, dp(8), 0)
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val nameView = TextView(this).apply {
            text = entry.name
            textSize = 17f
            setTextColor(
                ContextCompat.getColor(
                    this@DocumentActivity,
                    if (ZipArchive.isOpenable(entry.name)) R.color.ink else R.color.star_off
                )
            )
            maxLines = 2
        }
        val metaView = TextView(this).apply {
            text = getString(
                R.string.zip_entry_meta,
                RecentFormat.formatSize(entry.size),
                when {
                    type != null -> FileTypeDetector.label(type)
                    ZipArchive.isImage(entry.name) -> "사진"
                    else -> getString(R.string.zip_not_openable)
                }
            )
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@DocumentActivity, R.color.ink_muted))
        }
        texts.addView(nameView)
        texts.addView(metaView)
        row.addView(icon)
        row.addView(texts)
        if (ZipArchive.isOpenable(entry.name)) {
            row.isClickable = true
            row.setOnClickListener { openZipEntry(entry) }
        }
        val divider = View(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@DocumentActivity, R.color.border_light))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        }
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(row)
            addView(divider)
        }
        return wrapper
    }

    private fun openZipEntry(entry: ZipArchive.Entry) {
        val zip = currentZip ?: return
        showLoading(getString(R.string.zip_opening))
        worker.execute {
            val bytes = try {
                ZipArchive.read(zip, entry)
            } catch (_: Throwable) {
                null
            }
            if (bytes == null) {
                runOnUiThread {
                    loadingBox.visibility = View.GONE
                    toast(getString(R.string.zip_read_failed))
                }
                return@execute
            }
            val baseName = entry.name.substringAfterLast('/')
            val ext = baseName.substringAfterLast('.', "")
            val inbox = File(cacheDir, "inbox").apply { mkdirs() }
            val target = File(
                inbox,
                "zip_" + Integer.toHexString((zip.path + "|" + entry.name).hashCode()) +
                    if (ext.isEmpty()) "" else ".$ext"
            )
            val written = try {
                target.outputStream().use { it.write(bytes) }
                true
            } catch (_: Exception) {
                false
            }
            runOnUiThread {
                loadingBox.visibility = View.GONE
                if (!written || !target.isFile) {
                    toast(getString(R.string.zip_read_failed))
                    return@runOnUiThread
                }
                if (ZipArchive.isImage(entry.name) && ZipArchive.docTypeOf(entry.name) == null) {
                    openImageExternally(target, baseName)
                    return@runOnUiThread
                }
                val intent = Intent(this, DocumentActivity::class.java).apply {
                    data = Uri.fromFile(target)
                    putExtra(EXTRA_NAME, baseName)
                    putExtra(EXTRA_RECORD_KEY, "zip:" + (currentUri?.toString() ?: zip.path) + "!/" + entry.name)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    startActivity(intent)
                } catch (_: Exception) {
                    toast(getString(R.string.zip_read_failed))
                }
            }
        }
    }

    private fun openImageExternally(file: File, name: String) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "image/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, name))
        } catch (_: Exception) {
            toast(getString(R.string.link_open_error))
        }
    }

    // ---------------------------------------------------------------------------------------
    // 문서 내 검색 (HWP/HWPX/Word/Excel/TXT: WebView 찾기, PDF: PDFBox 텍스트 검색 + 쪽 이동)
    // ---------------------------------------------------------------------------------------

    private fun toggleSearchBar() {
        if (searchBar.visibility == View.VISIBLE) {
            hideSearchBar(clearWeb = true)
            return
        }
        if (currentType == DocType.UNKNOWN || currentType == DocType.ZIP) {
            toast(getString(R.string.search_unavailable))
            return
        }
        searchBar.visibility = View.VISIBLE
        searchOpen = true
        tvSearchStatus.text = ""
        etSearch.requestFocus()
        etSearch.post {
            try {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(etSearch, InputMethodManager.SHOW_IMPLICIT)
            } catch (_: Exception) {
            }
        }
    }

    /** Resets all search UI/state (without touching the PDF text cache). */
    private fun clearSearchState() {
        searchBar.visibility = View.GONE
        searchOpen = false
        searchQuery = ""
        webMatches = 0
        pdfSearchPages = emptyList()
        pdfSearchIndex = 0
        pdfSearchToken++
        tvSearchStatus.text = ""
        try {
            webView.clearMatches()
        } catch (_: Exception) {
        }
        highlightPdfPage(null)
        hideKeyboard()
    }

    private fun hideSearchBar(clearWeb: Boolean) {
        searchBar.visibility = View.GONE
        searchOpen = false
        searchQuery = ""
        pdfSearchToken++
        if (clearWeb) {
            try {
                webView.clearMatches()
            } catch (_: Exception) {
            }
        }
        highlightPdfPage(null)
        hideKeyboard()
    }

    private fun hideKeyboard() {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(etSearch.windowToken, 0)
        } catch (_: Exception) {
        }
    }

    private fun startSearch(raw: String) {
        val query = raw.trim()
        if (query.isEmpty()) {
            tvSearchStatus.text = getString(R.string.search_empty)
            return
        }
        searchQuery = query
        hideKeyboard()
        when (currentType) {
            DocType.PDF -> startPdfSearch(query)
            DocType.UNKNOWN, DocType.ZIP -> tvSearchStatus.text = getString(R.string.search_unavailable)
            else -> {
                webMatches = 0
                tvSearchStatus.text = getString(R.string.search_searching)
                try {
                    webView.findAllAsync(query)
                } catch (_: Exception) {
                    tvSearchStatus.text = getString(R.string.search_unavailable)
                }
            }
        }
    }

    private fun searchNavigate(forward: Boolean) {
        val query = etSearch.text.toString().trim()
        if (query.isEmpty()) {
            tvSearchStatus.text = getString(R.string.search_empty)
            return
        }
        if (query != searchQuery) {
            startSearch(query)
            return
        }
        when (currentType) {
            DocType.PDF -> movePdfSearch(if (forward) 1 else -1)
            DocType.UNKNOWN, DocType.ZIP -> tvSearchStatus.text = getString(R.string.search_unavailable)
            else -> {
                if (webMatches > 0) {
                    webView.findNext(forward)
                } else {
                    startSearch(query) // still counting, or 0 results: (re)run find
                }
            }
        }
    }

    private fun startPdfSearch(query: String) {
        val texts = pdfPageTexts
        if (texts == null) {
            tvSearchStatus.text = getString(R.string.search_pdf_scanning)
            val token = ++pdfSearchToken
            val uri = currentUri
            if (uri == null) {
                tvSearchStatus.text = getString(R.string.search_unavailable)
                return
            }
            worker.execute {
                val pages = PdfTextExtractor.extractPages(applicationContext, uri)
                runOnUiThread {
                    if (token != pdfSearchToken || isDestroyed) return@runOnUiThread
                    pdfPageTexts = pages
                    if (pages.isEmpty()) {
                        tvSearchStatus.text = getString(R.string.search_pdf_no_text)
                    } else if (searchOpen && searchQuery == query) {
                        applyPdfSearch(query, pages)
                    }
                }
            }
        } else {
            applyPdfSearch(query, texts)
        }
    }

    private fun applyPdfSearch(query: String, texts: List<String>) {
        val pages = PdfSearch.findPages(texts, query)
        pdfSearchPages = pages
        pdfSearchIndex = 0
        if (pages.isEmpty()) {
            highlightPdfPage(null)
            tvSearchStatus.text = if (texts.all { it.isBlank() }) {
                getString(R.string.search_pdf_no_text)
            } else {
                getString(R.string.search_no_result)
            }
            return
        }
        showPdfSearchStatus()
        jumpToPdfPage(pages[0])
    }

    private fun movePdfSearch(delta: Int) {
        if (pdfSearchPages.isEmpty()) {
            val query = etSearch.text.toString().trim()
            if (query.isNotEmpty()) startPdfSearch(query)
            return
        }
        pdfSearchIndex = (pdfSearchIndex + delta + pdfSearchPages.size) % pdfSearchPages.size
        showPdfSearchStatus()
        jumpToPdfPage(pdfSearchPages[pdfSearchIndex])
    }

    private fun showPdfSearchStatus() {
        val page = pdfSearchPages.getOrNull(pdfSearchIndex) ?: return
        tvSearchStatus.text = getString(
            R.string.search_pdf_result,
            pdfSearchIndex + 1,
            pdfSearchPages.size,
            page + 1
        )
    }

    private fun jumpToPdfPage(pageIndex: Int) {
        val anchor = pageAnchors[pageIndex] ?: return
        highlightPdfPage(pageIndex)
        try {
            pdfZoom.scrollToContentY(anchor.top.toFloat())
        } catch (_: Exception) {
        }
    }

    private fun highlightPdfPage(page: Int?) {
        val prev = highlightedPdfPage
        if (prev != null) {
            pageAnchors[prev]?.setBackgroundColor(Color.TRANSPARENT)
        }
        highlightedPdfPage = page
        if (page != null) {
            pageAnchors[page]?.setBackgroundColor(ContextCompat.getColor(this, R.color.warn_bg))
        }
    }

    // ---------------------------------------------------------------------------------------
    // 공유(FileProvider + ACTION_SEND) / 인쇄·PDF 저장(PrintManager)
    // ---------------------------------------------------------------------------------------

    private fun safeShareName(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").trim().trim('.')
        val base = cleaned.ifEmpty { "문서" }
        val ext = FileTypeDetector.extensionOf(currentType)
        return if (ext.isNotEmpty() && !base.lowercase().endsWith(ext)) base + ext else base
    }

    private fun shareCurrentDocument() {
        val local = currentLocalFile?.takeIf { it.isFile && it.length() > 0 }
        if (local == null) {
            toast(getString(R.string.share_unavailable))
            return
        }
        try {
            // Give the receiver a tidy copy with the original file name.
            val shareDir = File(filesDir, "share_out")
            if (shareDir.exists()) shareDir.listFiles()?.forEach { it.delete() }
            shareDir.mkdirs()
            val outFile = File(shareDir, safeShareName(currentDocName))
            local.inputStream().use { input ->
                outFile.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
            }
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", outFile)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = FileTypeDetector.mimeOf(currentType)
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, currentDocName)
                putExtra(Intent.EXTRA_TITLE, currentDocName)
                clipData = ClipData.newUri(contentResolver, currentDocName, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, getString(R.string.share_title)))
        } catch (_: Exception) {
            toast(getString(R.string.share_failed))
        }
    }

    private fun printCurrentDocument() {
        when (currentType) {
            DocType.PDF -> printPdfDocument()
            DocType.UNKNOWN, DocType.ZIP -> toast(getString(R.string.print_unavailable))
            else -> if (webView.visibility == View.VISIBLE) {
                printWebDocument()
            } else {
                toast(getString(R.string.print_unavailable))
            }
        }
    }

    private fun printWebDocument() {
        try {
            val printManager = getSystemService(Context.PRINT_SERVICE) as PrintManager
            val jobName = currentDocName
            val adapter = webView.createPrintDocumentAdapter(jobName)
            printManager.print(jobName, adapter, PrintAttributes.Builder().build())
        } catch (_: Exception) {
            toast(getString(R.string.print_failed))
        }
    }

    private fun printPdfDocument() {
        val file = currentLocalFile?.takeIf { it.isFile }
        if (file == null) {
            toast(getString(R.string.print_failed))
            return
        }
        try {
            val printManager = getSystemService(Context.PRINT_SERVICE) as PrintManager
            val jobName = currentDocName
            val adapter = object : PrintDocumentAdapter() {
                override fun onLayout(
                    oldAttributes: PrintAttributes?,
                    newAttributes: PrintAttributes?,
                    cancellationSignal: CancellationSignal?,
                    callback: LayoutResultCallback?,
                    extras: Bundle?
                ) {
                    if (cancellationSignal?.isCanceled == true) {
                        callback?.onLayoutCancelled()
                        return
                    }
                    val info = PrintDocumentInfo.Builder(jobName)
                        .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                        .build()
                    callback?.onLayoutFinished(info, true)
                }

                override fun onWrite(
                    pages: Array<out PageRange>?,
                    destination: ParcelFileDescriptor?,
                    cancellationSignal: CancellationSignal?,
                    callback: WriteResultCallback?
                ) {
                    try {
                        if (cancellationSignal?.isCanceled == true) {
                            callback?.onWriteCancelled()
                            return
                        }
                        FileOutputStream(destination?.fileDescriptor).use { out ->
                            file.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
                        }
                        callback?.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                    } catch (e: Exception) {
                        callback?.onWriteFailed(e.message)
                    }
                }
            }
            printManager.print(jobName, adapter, PrintAttributes.Builder().build())
        } catch (_: Exception) {
            toast(getString(R.string.print_failed))
        }
    }

    // ---------------------------------------------------------------------------------------

    private fun showLoading(text: String) {
        tvLoading.text = text
        loadingBox.visibility = View.VISIBLE
    }

    private fun showMessage(text: String) {
        pdfZoom.visibility = View.GONE
        webView.visibility = View.GONE
        zipScroll.visibility = View.GONE
        loadingBox.visibility = View.GONE
        bottomBar.visibility = View.GONE
        toolBar.visibility = View.GONE
        extraBar.visibility = View.GONE
        clearSearchState()
        tvMessage.text = text
        messageScroll.visibility = View.VISIBLE
        messageScroll.scrollTo(0, 0)
        currentType = DocType.UNKNOWN
    }

    private fun padded(view: View, top: Int = 0): View {
        val container = FrameLayout(this)
        container.setPadding(dp(20), dp(8 + top), dp(20), 0)
        view.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        container.addView(view)
        return container
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun decodeJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return try {
            when (val value = JSONTokener(raw).nextValue()) {
                is String -> value
                null -> ""
                else -> value.toString()
            }
        } catch (_: Exception) {
            raw.trim('"')
        }
    }

    private fun baseNameOf(name: String): String {
        val lower = name.lowercase()
        for (ext in listOf(".hwpx", ".hwp", ".docx", ".xlsx", ".xls", ".csv", ".txt")) {
            if (lower.endsWith(ext)) return name.dropLast(ext.length)
        }
        return name
    }

    private fun clearPdfPages() {
        try {
            pdfPages.removeAllViews()
        } catch (_: Exception) {
        }
        pageAnchors.clear()
        highlightedPdfPage = null
        for (b in pageBitmaps) {
            try { b.recycle() } catch (_: Exception) {}
        }
        pageBitmaps.clear()
    }

    private fun closePdfInternal() {
        try { pdfDocument?.close() } catch (_: Exception) {}
        try { pdfPfd?.close() } catch (_: Exception) {}
        pdfDocument = null
        pdfPfd = null
    }

    private fun closePdfQuietly() {
        closePdfInternal()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    private data class RenderedPage(
        val index: Int,
        val bitmap: Bitmap,
        val links: List<DocLink>
    )

    companion object {
        const val EXTRA_NAME = "extra_name"
        const val EXTRA_LOCAL_PATH = "extra_local_path"
        const val EXTRA_RECORD_KEY = "extra_record_key"
        private const val PDF_RENDER_OVERSAMPLE = 1.6f
        private val FONT_ZOOM_LEVELS = intArrayOf(100, 130, 160, 190, 220, 250)
        private const val MAX_HIGHLIGHT_CHARS = 160
        private const val PREF_THEME = "doc_theme"
        private const val PREF_FONT = "doc_font_index"
        private const val SELECTION_HOOK_JS =
            "(function(){try{if(window.__sbHooked)return;window.__sbHooked=true;" +
                "document.addEventListener('selectionchange',function(){" +
                "try{var s=String(window.getSelection()||'');if(s&&s.trim()){window.__sbSel=s;}}catch(e){}});" +
                "}catch(e){}})()"
    }
}
