package com.salimgear.momdocviewer

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.google.android.material.button.MaterialButton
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

    private val worker = Executors.newSingleThreadExecutor()
    private val pageBitmaps = ArrayList<Bitmap>()

    @Volatile private var renderToken = 0
    @Volatile private var currentType: DocType = DocType.UNKNOWN
    @Volatile private var webZoomIndex = 1
    @Volatile private var pdfDocument: PdfRenderer? = null
    @Volatile private var pdfPfd: ParcelFileDescriptor? = null
    @Volatile private var pdfLinks: Map<Int, List<DocLink>> = emptyMap()
    @Volatile private var currentUri: Uri? = null

    private val prefs by lazy { getSharedPreferences("momdoc", MODE_PRIVATE) }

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
        val btnBack: MaterialButton = findViewById(R.id.btnBack)
        val btnOpenAnother: MaterialButton = findViewById(R.id.btnOpenAnother)

        btnBack.setOnClickListener { finish() }
        btnOpenAnother.setOnClickListener { launchPicker() }
        btnZoomIn.setOnClickListener { changeZoom(+1) }
        btnZoomOut.setOnClickListener { changeZoom(-1) }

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
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(
                intent, Intent.EXTRA_STREAM, Uri::class.java
            ) ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            else -> intent.data
        }
        if (uri == null) {
            showMessage(getString(R.string.error_no_file))
            return
        }
        val name = intent.getStringExtra(EXTRA_NAME)
            ?: FileTypeDetector.displayNameOf(this, uri)
            ?: uri.lastPathSegment
            ?: "문서"
        openDocument(uri, name)
    }

    private fun openDocument(uri: Uri, fallbackName: String) {
        currentUri = uri
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
        }

        val name = FileTypeDetector.displayNameOf(this, uri) ?: fallbackName
        tvTitle.text = name
        prefs.edit()
            .putString("recent_uri", uri.toString())
            .putString("recent_name", name)
            .apply()

        renderToken++
        val token = renderToken
        showLoading(getString(R.string.loading))

        worker.execute {
            val type = try {
                FileTypeDetector.detect(applicationContext, uri, name)
            } catch (_: Exception) {
                DocType.UNKNOWN
            }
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

    private fun showLoading(text: String) {
        tvLoading.text = text
        loadingBox.visibility = View.VISIBLE
    }

    private fun showMessage(text: String) {
        pdfZoom.visibility = View.GONE
        webView.visibility = View.GONE
        loadingBox.visibility = View.GONE
        bottomBar.visibility = View.GONE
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
        private const val PDF_RENDER_OVERSAMPLE = 1.6f
        private val HWPX_ZOOM_LEVELS = intArrayOf(100, 130, 160, 190, 220, 250)
    }
}
