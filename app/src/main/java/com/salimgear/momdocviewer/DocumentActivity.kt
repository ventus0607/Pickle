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
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import com.google.android.material.button.MaterialButton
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
    private lateinit var searchBar: LinearLayout
    private lateinit var etSearch: EditText
    private lateinit var tvSearchStatus: TextView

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
        searchBar = findViewById(R.id.searchBar)
        etSearch = findViewById(R.id.etSearch)
        tvSearchStatus = findViewById(R.id.tvSearchStatus)
        val btnBack: MaterialButton = findViewById(R.id.btnBack)
        val btnOpenAnother: MaterialButton = findViewById(R.id.btnOpenAnother)
        val btnSearch: MaterialButton = findViewById(R.id.btnSearch)
        val btnShare: MaterialButton = findViewById(R.id.btnShare)
        val btnPrint: MaterialButton = findViewById(R.id.btnPrint)
        val btnSearchClose: MaterialButton = findViewById(R.id.btnSearchClose)
        val btnSearchPrev: MaterialButton = findViewById(R.id.btnSearchPrev)
        val btnSearchNext: MaterialButton = findViewById(R.id.btnSearchNext)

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
                recordKey = intentUri.toString(),
                fromLocalCopy = true
            )
        } else {
            openDocument(intentUri, name, recordKey = intentUri.toString())
        }
    }

    private fun openDocument(
        uri: Uri,
        fallbackName: String,
        recordKey: String = uri.toString(),
        fromLocalCopy: Boolean = false
    ) {
        currentUri = uri
        if (!fromLocalCopy) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
            }
        }

        val name = FileTypeDetector.displayNameOf(this, uri) ?: fallbackName
        currentDocName = name
        tvTitle.text = name

        // A new document starts with a clean search bar and no cached PDF text.
        clearSearchState()
        currentLocalFile = null
        currentType = DocType.UNKNOWN
        toolBar.visibility = View.VISIBLE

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
                    DocType.HWPX -> showHtmlDocument(uri, name, DocType.HWPX)
                    DocType.HWP -> showHtmlDocument(uri, name, DocType.HWP)
                    DocType.HWP_LEGACY -> showMessage(
                        getString(R.string.hwp_legacy_title) + "\n\n" + getString(R.string.hwp_legacy_body)
                    )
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
        val typeLabel = when (type) {
            DocType.PDF -> "PDF"
            DocType.HWP -> "HWP"
            DocType.HWPX -> "HWPX"
            else -> return
        }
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

    private fun showPdf(uri: Uri, name: String) {
        currentType = DocType.PDF
        pdfLinks = emptyMap()
        clearPdfPages()
        pdfZoom.resetZoom()

        pdfZoom.visibility = View.VISIBLE
        webView.visibility = View.GONE
        messageScroll.visibility = View.GONE
        bottomBar.visibility = View.VISIBLE
        toolBar.visibility = View.VISIBLE
        showLoading(getString(R.string.loading_pdf))

        val token = ++renderToken
        worker.execute {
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
                renderPdfPages(token)
            } catch (_: Throwable) {
                runOnUiThread {
                    if (token == renderToken && !isDestroyed) {
                        showMessage(getString(R.string.error_open))
                    }
                }
            }
        }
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
        bottomBar.visibility = View.VISIBLE
        toolBar.visibility = View.VISIBLE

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
    // HWP (binary 5.0) / HWPX (XML zip) viewer (WebView with pinch zoom + text zoom buttons)
    // ---------------------------------------------------------------------------------------

    private data class HtmlDocResult(val html: String, val hasContent: Boolean)

    private fun showHtmlDocument(uri: Uri, name: String, type: DocType) {
        currentType = type
        webZoomIndex = 0
        clearPdfPages()
        webView.visibility = View.GONE
        pdfZoom.visibility = View.GONE
        messageScroll.visibility = View.GONE
        bottomBar.visibility = View.VISIBLE
        toolBar.visibility = View.VISIBLE
        showLoading(getString(R.string.loading))

        val token = ++renderToken
        worker.execute {
            try {
                val result: HtmlDocResult = if (type == DocType.HWPX) {
                    val r = HwpxParser.parse(applicationContext, uri, name)
                    HtmlDocResult(r.html, r.hasContent)
                } else {
                    val input = contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("파일을 열 수 없어요")
                    input.use { stream ->
                        val r = HwpParser.parse(stream, name)
                        HtmlDocResult(r.html, r.hasContent)
                    }
                }
                runOnUiThread {
                    if (token != renderToken || isDestroyed) return@runOnUiThread
                    if (!result.hasContent) {
                        showMessage(getString(R.string.hwpx_empty))
                        return@runOnUiThread
                    }
                    webView.settings.textZoom = HWPX_ZOOM_LEVELS[webZoomIndex]
                    // Reset any zoom left from a previous document so the A4 width fits the screen.
                    webView.setInitialScale(0)
                    webView.loadDataWithBaseURL(null, result.html, "text/html", "UTF-8", null)
                    webView.scrollTo(0, 0)
                    loadingBox.visibility = View.GONE
                    webView.visibility = View.VISIBLE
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
            } catch (_: Throwable) {
                runOnUiThread {
                    if (token == renderToken && !isDestroyed) {
                        showMessage(getString(R.string.error_open))
                    }
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = false
            domStorageEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            loadWithOverviewMode = true
            useWideViewPort = true
            // 100%: the A4 page (794px + gray margins = 830px viewport) is shown at its true
            // print proportions; WebView's overview mode scales the whole width to the screen.
            textZoom = HWPX_ZOOM_LEVELS[0]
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
            DocType.PDF -> {
                pdfZoom.zoomStep(delta)
            }
            DocType.HWPX, DocType.HWP -> {
                val next = (webZoomIndex + delta).coerceIn(0, HWPX_ZOOM_LEVELS.size - 1)
                if (next == webZoomIndex) return
                webZoomIndex = next
                webView.settings.textZoom = HWPX_ZOOM_LEVELS[next]
            }
            else -> {}
        }
    }

    private fun launchPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf(
                    "application/pdf",
                    "application/haansofthwp",
                    "application/x-hwp",
                    "application/vnd.hancom.hwp",
                    "application/vnd.hancom.hwpx",
                    "application/hwp+zip",
                    "application/zip",
                    "application/octet-stream"
                )
            )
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
    // 문서 내 검색 (HWP/HWPX: WebView 찾기, PDF: PDFBox 텍스트 검색 + 쪽 이동)
    // ---------------------------------------------------------------------------------------

    private fun toggleSearchBar() {
        if (searchBar.visibility == View.VISIBLE) {
            hideSearchBar(clearWeb = true)
            return
        }
        if (currentType == DocType.UNKNOWN) {
            Toast.makeText(this, getString(R.string.search_unavailable), Toast.LENGTH_SHORT).show()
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
            DocType.HWP, DocType.HWPX -> {
                webMatches = 0
                tvSearchStatus.text = getString(R.string.search_searching)
                try {
                    webView.findAllAsync(query)
                } catch (_: Exception) {
                    tvSearchStatus.text = getString(R.string.search_unavailable)
                }
            }
            DocType.PDF -> startPdfSearch(query)
            else -> tvSearchStatus.text = getString(R.string.search_unavailable)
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
            DocType.HWP, DocType.HWPX -> {
                if (webMatches > 0) {
                    webView.findNext(forward)
                } else {
                    startSearch(query) // still counting, or 0 results: (re)run find
                }
            }
            else -> tvSearchStatus.text = getString(R.string.search_unavailable)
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

    private fun mimeForType(type: DocType): String = when (type) {
        DocType.PDF -> "application/pdf"
        DocType.HWPX -> "application/vnd.hancom.hwpx"
        DocType.HWP -> "application/x-hwp"
        else -> "application/octet-stream"
    }

    private fun safeShareName(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\n\r\t]"), "_").trim().trim('.')
        val base = cleaned.ifEmpty { "문서" }
        val ext = when (currentType) {
            DocType.PDF -> ".pdf"
            DocType.HWPX -> ".hwpx"
            DocType.HWP -> ".hwp"
            else -> ""
        }
        return if (ext.isNotEmpty() && !base.lowercase().endsWith(ext)) base + ext else base
    }

    private fun shareCurrentDocument() {
        val local = currentLocalFile?.takeIf { it.isFile && it.length() > 0 }
        if (local == null) {
            Toast.makeText(this, getString(R.string.share_unavailable), Toast.LENGTH_LONG).show()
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
                type = mimeForType(currentType)
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, currentDocName)
                putExtra(Intent.EXTRA_TITLE, currentDocName)
                clipData = ClipData.newUri(contentResolver, currentDocName, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, getString(R.string.share_title)))
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.share_failed), Toast.LENGTH_LONG).show()
        }
    }

    private fun printCurrentDocument() {
        when (currentType) {
            DocType.PDF -> printPdfDocument()
            DocType.HWP, DocType.HWPX -> printWebDocument()
            else -> Toast.makeText(this, getString(R.string.print_unavailable), Toast.LENGTH_SHORT).show()
        }
    }

    private fun printWebDocument() {
        try {
            val printManager = getSystemService(Context.PRINT_SERVICE) as PrintManager
            val jobName = currentDocName
            val adapter = webView.createPrintDocumentAdapter(jobName)
            printManager.print(jobName, adapter, PrintAttributes.Builder().build())
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.print_failed), Toast.LENGTH_LONG).show()
        }
    }

    private fun printPdfDocument() {
        val file = currentLocalFile?.takeIf { it.isFile }
        if (file == null) {
            Toast.makeText(this, getString(R.string.print_failed), Toast.LENGTH_LONG).show()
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
            Toast.makeText(this, getString(R.string.print_failed), Toast.LENGTH_LONG).show()
        }
    }

    private fun showLoading(text: String) {
        tvLoading.text = text
        loadingBox.visibility = View.VISIBLE
    }

    private fun showMessage(text: String) {
        pdfZoom.visibility = View.GONE
        webView.visibility = View.GONE
        loadingBox.visibility = View.GONE
        bottomBar.visibility = View.GONE
        toolBar.visibility = View.GONE
        clearSearchState()
        tvMessage.text = text
        messageScroll.visibility = View.VISIBLE
        messageScroll.scrollTo(0, 0)
        currentType = DocType.UNKNOWN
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
        private const val PDF_RENDER_OVERSAMPLE = 1.6f
        private val HWPX_ZOOM_LEVELS = intArrayOf(100, 130, 160, 190, 220, 250)
    }
}
