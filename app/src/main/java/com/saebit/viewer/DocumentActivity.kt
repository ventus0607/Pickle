package com.saebit.viewer

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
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
    private lateinit var penBar: LinearLayout
    private lateinit var selectionBar: LinearLayout
    private lateinit var btnPen: MaterialButton
    private lateinit var btnPenWidth: MaterialButton
    private lateinit var btnPenBlue: MaterialButton
    private lateinit var btnPenRed: MaterialButton
    private lateinit var btnPenBlack: MaterialButton
    private lateinit var searchBar: LinearLayout
    private lateinit var etSearch: EditText
    private lateinit var tvSearchStatus: TextView
    private lateinit var zipScroll: ScrollView
    private lateinit var zipList: LinearLayout
    private lateinit var stampBar: LinearLayout
    private lateinit var tvStampLabel: TextView
    private lateinit var lockOverlay: View
    private lateinit var lock: AppLockController

    private val worker = Executors.newSingleThreadExecutor()
    private val pageBitmaps = ArrayList<Bitmap>()
    private val pageAnchors = HashMap<Int, TextView>()
    private val pageViews = HashMap<Int, PdfPageView>()

    @Volatile private var renderToken = 0
    @Volatile private var currentType: DocType = DocType.UNKNOWN
    @Volatile private var webZoomIndex = 1
    @Volatile private var pdfDocument: PdfRenderer? = null
    @Volatile private var pdfPfd: ParcelFileDescriptor? = null
    @Volatile private var pdfLinks: Map<Int, List<DocLink>> = emptyMap()
    @Volatile private var currentUri: Uri? = null
    @Volatile private var currentLocalFile: File? = null
    @Volatile private var currentDocName: String = "문서"
    @Volatile private var currentDisplayTitle: String = "문서"
    @Volatile private var currentRecordKey: String = ""

    /** HTML of the open document, kept so 형광펜 · 보기 설정 · PDF 변환 can re-render it. */
    @Volatile private var currentHtml: String? = null
    @Volatile private var currentZip: File? = null

    private var theme: DocTheme = DocTheme.NORMAL
    private var fontIndex = 0
    private var pendingScrollY = -1
    private var pendingPdfFile: File? = null

    private val notes by lazy { DocNotesStore(filesDir) }
    private val penStore by lazy { PenStrokeStore(filesDir) }
    private val stampStore by lazy { StampStore(filesDir) }
    private val stampPlacementStore by lazy { StampPlacementStore(filesDir) }

    // v1.7.2 stamp / signature placement state
    private var stampMode = false
    private var activeStampId: String? = null
    private var lastStampPage = -1
    @Volatile private var stampBitmaps: Map<String, Bitmap> = emptyMap()
    private var pendingStampAction: (() -> Unit)? = null

    // Search state
    private var searchOpen = false
    private var searchQuery = ""
    private var webMatches = 0
    @Volatile private var pdfLayouts: List<PdfPageText>? = null
    private var pdfMatches: List<PdfMatch> = emptyList()
    private var pdfMatchIndex = 0
    private var highlightedPdfPage: Int? = null
    @Volatile private var pdfSearchToken = 0

    // v1.7 pen / PDF text selection state
    private var penMode = false
    private var penWidthIndex = 1
    private var penColor = PEN_COLORS[0]
    private var selectedPageView: PdfPageView? = null

    private val pickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val uri = result.data?.data ?: return@registerForActivityResult
            openDocument(uri, "문서")
        }
    }

    // v1.7.2: 갤러리에서 도장·서명 사진 고르기
    private val stampPickLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val uri = result.data?.data ?: return@registerForActivityResult
        importStampFromUri(uri)
    }

    // v2.0.0: 카메라로 도장·서명 사진 찍기
    private var pendingStampCameraFile: File? = null
    private val stampCameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok ->
        val file = pendingStampCameraFile
        pendingStampCameraFile = null
        if (!ok || file == null || !file.isFile || file.length() <= 0L) {
            toast(getString(R.string.stamp_camera_failed))
            return@registerForActivityResult
        }
        importStampFromUri(Uri.fromFile(file))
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
        // v2.2.1: 상태바·컷아웃·내비게이션 바·키보드 영역에 화면이 겹치지 않게 안전 여백
        AppInsets.apply(this)

        tvTitle = findViewById(R.id.tvTitle)
        pdfZoom = findViewById(R.id.pdfZoom)
        pdfPages = findViewById(R.id.pdfPages)
        webView = findViewById(R.id.webView)
        messageScroll = findViewById(R.id.messageScroll)
        tvMessage = findViewById(R.id.tvMessage)
        loadingBox = findViewById(R.id.loadingBox)
        tvLoading = findViewById(R.id.tvLoading)
        bottomBar = findViewById(R.id.bottomBar)
        penBar = findViewById(R.id.penBar)
        selectionBar = findViewById(R.id.selectionBar)
        btnPen = findViewById(R.id.btnPen)
        btnPenWidth = findViewById(R.id.btnPenWidth)
        btnPenBlue = findViewById(R.id.btnPenBlue)
        btnPenRed = findViewById(R.id.btnPenRed)
        btnPenBlack = findViewById(R.id.btnPenBlack)
        searchBar = findViewById(R.id.searchBar)
        etSearch = findViewById(R.id.etSearch)
        tvSearchStatus = findViewById(R.id.tvSearchStatus)
        zipScroll = findViewById(R.id.zipScroll)
        zipList = findViewById(R.id.zipList)
        stampBar = findViewById(R.id.stampBar)
        tvStampLabel = findViewById(R.id.tvStampLabel)
        lockOverlay = findViewById(R.id.lockOverlay)

        // v1.7.2: 지문 잠금 — 문서 화면도 잠금이 켜져 있으면 지문/화면 잠금을 먼저 묻는다.
        lock = AppLockController(this, lockOverlay)

        val btnBack: MaterialButton = findViewById(R.id.btnBack)
        val btnOpenAnother: MaterialButton = findViewById(R.id.btnOpenAnother)
        val btnSearch: MaterialButton = findViewById(R.id.btnSearch)
        val btnShare: MaterialButton = findViewById(R.id.btnShare)
        val btnPrint: MaterialButton = findViewById(R.id.btnPrint)
        val btnSearchClose: MaterialButton = findViewById(R.id.btnSearchClose)
        val btnSearchPrev: MaterialButton = findViewById(R.id.btnSearchPrev)
        val btnSearchNext: MaterialButton = findViewById(R.id.btnSearchNext)
        val btnPdf: MaterialButton = findViewById(R.id.btnPdf)
        val btnTitleEdit: TextView = findViewById(R.id.btnTitleEdit)
        val btnSelectionCopy: MaterialButton = findViewById(R.id.btnSelectionCopy)
        val btnSelectionCancel: MaterialButton = findViewById(R.id.btnSelectionCancel)
        val btnPenDone: MaterialButton = findViewById(R.id.btnPenDone)
        val btnPenUndo: MaterialButton = findViewById(R.id.btnPenUndo)
        val btnPenClear: MaterialButton = findViewById(R.id.btnPenClear)
        val btnStamp: MaterialButton = findViewById(R.id.btnStamp)
        val btnStampDone: MaterialButton = findViewById(R.id.btnStampDone)
        val btnStampBigger: MaterialButton = findViewById(R.id.btnStampBigger)
        val btnStampSmaller: MaterialButton = findViewById(R.id.btnStampSmaller)
        val btnStampDelete: MaterialButton = findViewById(R.id.btnStampDelete)
        val btnStampUndo: MaterialButton = findViewById(R.id.btnStampUndo)

        val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        theme = DocTheme.fromName(prefs.getString(PREF_THEME, null))
        fontIndex = prefs.getInt(PREF_FONT, 1).coerceIn(0, FONT_ZOOM_LEVELS.size - 1)
        webZoomIndex = fontIndex

        btnBack.setOnClickListener { finish() }
        btnOpenAnother.setOnClickListener { launchPicker() }
        btnSearch.setOnClickListener { toggleSearchBar() }
        btnShare.setOnClickListener { shareCurrentDocument() }
        btnPrint.setOnClickListener { printCurrentDocument() }
        btnSearchClose.setOnClickListener { hideSearchBar(clearWeb = true) }
        btnSearchPrev.setOnClickListener { searchNavigate(forward = false) }
        btnSearchNext.setOnClickListener { searchNavigate(forward = true) }
        btnPdf.setOnClickListener { exportPdf() }
        // v1.7: 상단 제목을 누르면 문서 이름 편집
        tvTitle.setOnClickListener { showRenameDialog() }
        btnTitleEdit.setOnClickListener { showRenameDialog() }
        // v1.7: 펜 도구
        btnPen.setOnClickListener { togglePenMode() }
        btnPenDone.setOnClickListener { setPenMode(false) }
        btnPenUndo.setOnClickListener { undoPenStroke() }
        btnPenClear.setOnClickListener { confirmClearPen() }
        btnPenWidth.setOnClickListener { cyclePenWidth() }
        btnPenBlue.setOnClickListener { setPenColor(PEN_COLORS[0]) }
        btnPenRed.setOnClickListener { setPenColor(PEN_COLORS[1]) }
        btnPenBlack.setOnClickListener { setPenColor(PEN_COLORS[2]) }
        btnSelectionCopy.setOnClickListener { copyPdfSelection() }
        btnSelectionCancel.setOnClickListener { clearPdfSelection() }
        // v1.7.2: 도장·서명
        btnStamp.setOnClickListener { onStampButton() }
        btnStampDone.setOnClickListener { setStampMode(false) }
        btnStampBigger.setOnClickListener { scaleSelectedStamp(1.2f) }
        btnStampSmaller.setOnClickListener { scaleSelectedStamp(1f / 1.2f) }
        btnStampDelete.setOnClickListener { deleteSelectedStamp() }
        btnStampUndo.setOnClickListener { undoLastStamp() }
        etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                startSearch(etSearch.text.toString())
                true
            } else {
                false
            }
        }
        updatePenChrome()
        configureWebView()
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        if (::lock.isInitialized) lock.onStart()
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
        currentDisplayTitle = name
        tvTitle.text = name

        // A new document starts with a clean search bar and no cached PDF text.
        setPenMode(false)
        resetStampStateForNewDoc()
        clearSearchState()
        clearPdfSelection()
        pdfLayouts = null
        pdfMatches = emptyList()
        pdfMatchIndex = 0
        currentLocalFile = null
        currentType = DocType.UNKNOWN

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
            val savedTitle = try {
                RecentDocsStore(applicationContext.filesDir).displayNameFor(recordKey)
            } catch (_: Exception) {
                ""
            }
            runOnUiThread {
                if (token != renderToken || isDestroyed) return@runOnUiThread
                currentDisplayTitle = savedTitle.ifBlank { name }
                updateTitle()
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
        penBar.visibility = if (penMode) View.VISIBLE else View.GONE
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
                // v1.7: glyph positions power the exact search highlight and the selectable
                // PDF text layer. Extracted once per document on the worker thread.
                val layouts = try {
                    PdfTextExtractor.extractLayout(applicationContext, uri)
                } catch (_: Throwable) {
                    emptyList()
                }
                // v1.7.2: saved stamp/signature bitmaps for drawing placements on the pages
                val loadedStamps = loadAllStampBitmaps()
                pdfPfd = pfd
                pdfDocument = renderer
                pdfLinks = links
                pdfLayouts = layouts
                stampBitmaps = loadedStamps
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
                    pages.add(RenderedPage(i, bmp, pdfLinks[i] ?: emptyList(), pdfLayouts?.getOrNull(i)))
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
        penBar.visibility = if (penMode) View.VISIBLE else View.GONE
        val docKey = currentRecordKey
        val allStrokes = try {
            penStore.strokes(docKey)
        } catch (_: Exception) {
            emptyList()
        }
        val allStampPlacements = try {
            stampPlacementStore.placements(docKey)
        } catch (_: Exception) {
            emptyList()
        }

        for (rp in pages) {
            pageBitmaps.add(rp.bitmap)

            val pageLabel = TextView(this).apply {
                text = getString(R.string.page_label, rp.index + 1)
                textSize = 19f
                setTextColor(ContextCompat.getColor(this@DocumentActivity, R.color.primary_dark))
                typeface = AppFonts.bold(this@DocumentActivity)
                setPadding(dp(6), dp(10), dp(6), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            pageAnchors[rp.index] = pageLabel
            pdfPages.addView(pageLabel)

            // v1.7: bitmap + selectable text layer (PDFBox glyphs) + search highlight + pen
            val pageView = PdfPageView(this).apply {
                pageIndex = rp.index
                setBitmap(rp.bitmap)
                pageText = rp.text
                penMode = this@DocumentActivity.penMode
                penColor = this@DocumentActivity.penColor
                penWidthNorm = PDF_PEN_WIDTHS[penWidthIndex]
                setStrokes(allStrokes.filter { it.page == rp.index })
                setStamps(allStampPlacements.filter { it.page == rp.index }, stampBitmaps)
                stampMode = this@DocumentActivity.stampMode
                activeStampId = this@DocumentActivity.activeStampId
                contentDescription = getString(R.string.page_label, rp.index + 1)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                listener = object : PdfPageView.Listener {
                    override fun onPenStrokeFinished(view: PdfPageView, stroke: PenStroke) {
                        worker.execute {
                            try {
                                penStore.add(docKey, stroke)
                            } catch (_: Exception) {
                            }
                        }
                    }

                    override fun onSelectionChanged(view: PdfPageView?, text: String?) {
                        onPdfSelectionChanged(view, text)
                    }

                    override fun onStampPlaced(view: PdfPageView, placement: StampPlacement) {
                        clearOtherStampSelections(view)
                        lastStampPage = view.pageIndex
                        persistStampPlacements()
                    }

                    override fun onStampSelected(view: PdfPageView) {
                        clearOtherStampSelections(view)
                    }

                    override fun onStampsChanged(view: PdfPageView) {
                        persistStampPlacements()
                    }
                }
            }
            pageViews[rp.index] = pageView
            pdfPages.addView(pageView)

            if (rp.links.isNotEmpty()) {
                // v1.7.3: one compact '사진 속 링크 보기' button instead of the full-width
                // "이 쪽의 링크를 누르면 열려요" heading plus a big button per link. Tapping it
                // lists this page's links (one or many) and a tap on a row opens that address.
                pdfPages.addView(makePhotoLinksButton(rp.links))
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

    /** v1.7.3 — small pill that opens the list of links found on this page/photo. */
    private fun makePhotoLinksButton(links: List<DocLink>): MaterialButton {
        val button = MaterialButton(this)
        button.text = getString(R.string.photo_links_button)
        button.textSize = 15f
        button.isAllCaps = false
        button.gravity = Gravity.CENTER
        button.setTextColor(ContextCompat.getColor(this, R.color.primary))
        button.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, R.color.primary_light)
        )
        button.cornerRadius = dp(20)
        button.minHeight = dp(44)
        button.minWidth = 0
        button.insetTop = 0
        button.insetBottom = 0
        button.setPadding(dp(8), dp(6), dp(14), dp(6))
        button.iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        button.iconPadding = dp(4)
        button.iconSize = dp(16)
        button.iconTint = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.primary))
        button.setIconResource(R.drawable.ic_link)
        button.setOnClickListener { showPhotoLinks(links) }
        button.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) }
        return button
    }

    /** v1.7.3 — clean list of this page's links; a tap opens that address in the browser. */
    private fun showPhotoLinks(links: List<DocLink>) {
        val items = DocLinkListUi.unique(links)
        if (items.isEmpty()) {
            Toast.makeText(this, getString(R.string.link_open_error), Toast.LENGTH_LONG).show()
            return
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val hint = TextView(this).apply {
            text = getString(R.string.photo_links_dialog_hint)
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@DocumentActivity, R.color.ink_muted))
            setPadding(dp(20), dp(4), dp(20), dp(8))
        }
        list.addView(hint)

        var dialog: AlertDialog? = null
        for ((index, link) in items.withIndex()) {
            if (index > 0) list.addView(View(this).apply {
                setBackgroundColor(ContextCompat.getColor(this@DocumentActivity, R.color.border_light))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                leftMargin = dp(20)
                rightMargin = dp(20)
            })
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(12), dp(20), dp(12))
                isClickable = true
                isFocusable = true
                val attrs = intArrayOf(android.R.attr.selectableItemBackground)
                val typed = obtainStyledAttributes(attrs)
                background = typed.getDrawable(0)
                typed.recycle()
                setOnClickListener {
                    dialog?.dismiss()
                    openLink(link.url)
                }
            }
            row.addView(TextView(this).apply {
                text = DocLinkListUi.title(link)
                textSize = 18f
                typeface = AppFonts.bold(this@DocumentActivity)
                setTextColor(ContextCompat.getColor(this@DocumentActivity, R.color.primary))
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            DocLinkListUi.subtitle(link)?.let { url ->
                row.addView(TextView(this).apply {
                    text = url
                    textSize = 14f
                    setTextColor(ContextCompat.getColor(this@DocumentActivity, R.color.ink_muted))
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                    setPadding(0, dp(2), 0, 0)
                })
            }
            list.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }

        val scroll = ScrollView(this).apply { addView(list) }
        dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.photo_links_dialog_title, items.size))
            .setView(scroll)
            .setNegativeButton(getString(R.string.close), null)
            .create()
        dialog.show()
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
        penBar.visibility = if (penMode) View.VISIBLE else View.GONE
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
            // content access); JavaScript powers in-page search highlighting and the pen
            // layer, and every network request is blocked below.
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
        // v1.7: long-press text selection + copy must work for HTML documents as well.
        webView.isLongClickable = true
        webView.addJavascriptInterface(PenBridge(), "SbPen")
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
                    view?.evaluateJavascript(WebDocScript.JS, null)
                    applyWebPenState()
                    if (searchOpen && searchQuery.isNotEmpty() && currentType != DocType.PDF) {
                        runWebSearch(searchQuery)
                    }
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
    // 문서 제목 편집 (v1.7)
    // ---------------------------------------------------------------------------------------

    private fun updateTitle() {
        tvTitle.text = currentDisplayTitle
    }

    private fun showRenameDialog() {
        val input = EditText(this).apply {
            setText(currentDisplayTitle)
            hint = getString(R.string.title_edit_hint)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            selectAll()
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.title_edit_title)
            .setView(padded(input))
            .setPositiveButton(R.string.title_edit_save) { _, _ ->
                val next = input.text.toString().trim().replace('\n', ' ').replace('\r', ' ').take(120)
                val title = next.ifBlank { currentDocName }
                currentDisplayTitle = title
                updateTitle()
                val savedForRecent = if (title == currentDocName) "" else title
                worker.execute {
                    try {
                        RecentDocsStore(applicationContext.filesDir)
                            .setDisplayName(currentRecordKey, savedForRecent)
                    } catch (_: Exception) {
                    }
                }
                toast(if (title == currentDocName) getString(R.string.title_reset_done) else getString(R.string.title_renamed))
            }
            .setNeutralButton(R.string.title_edit_reset) { _, _ ->
                currentDisplayTitle = currentDocName
                updateTitle()
                worker.execute {
                    try {
                        RecentDocsStore(applicationContext.filesDir).setDisplayName(currentRecordKey, "")
                    } catch (_: Exception) {
                    }
                }
                toast(getString(R.string.title_reset_done))
            }
            .setNegativeButton(R.string.title_edit_cancel, null)
        dialog.show()
        input.requestFocus()
    }

    // ---------------------------------------------------------------------------------------
    // PDF 글자 선택 · 복사 (v1.7)
    // ---------------------------------------------------------------------------------------

    private fun onPdfSelectionChanged(view: PdfPageView?, text: String?) {
        if (view == null || text.isNullOrEmpty()) {
            if (selectedPageView === view || text == null) {
                selectedPageView = null
                selectionBar.visibility = View.GONE
            }
            return
        }
        selectedPageView = view
        selectionBar.visibility = View.VISIBLE
    }

    private fun copyPdfSelection() {
        val text = selectedPageView?.selectedText()
        if (text.isNullOrEmpty()) {
            clearPdfSelection()
            return
        }
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("텍스트", text))
            toast(getString(R.string.selection_copied))
        } catch (_: Exception) {
            toast(getString(R.string.selection_copied))
        }
        clearPdfSelection()
    }

    private fun clearPdfSelection() {
        for (v in pageViews.values) {
            v.clearSelection()
        }
        selectedPageView = null
        try {
            selectionBar.visibility = View.GONE
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------------------------------
    // 펜 도구 (v1.7): PDF는 페이지 뷰, HTML 문서는 WebView 펜 레이어
    // ---------------------------------------------------------------------------------------

    private fun togglePenMode() {
        if (!penMode) {
            if (currentType == DocType.UNKNOWN || currentType == DocType.ZIP ||
                currentType == DocType.HWP_LEGACY
            ) {
                toast(getString(R.string.pen_unavailable))
                return
            }
            if (currentType == DocType.PDF && pdfZoom.visibility != View.VISIBLE) {
                toast(getString(R.string.pen_unavailable))
                return
            }
            if (currentType != DocType.PDF && webView.visibility != View.VISIBLE) {
                toast(getString(R.string.pen_unavailable))
                return
            }
        }
        setPenMode(!penMode)
    }

    private fun setPenMode(on: Boolean) {
        if (on && stampMode) stopStampModeWithoutBars()
        penMode = on
        if (on) {
            clearPdfSelection()
            if (searchOpen) hideSearchBar(clearWeb = true)
        }
        penBar.visibility = if (on) View.VISIBLE else View.GONE
        // 펜 모드일 때는 하단 도구줄을 접어 그릴 공간을 넓힌다 (완료는 펜 도구에 있음).
        val docView = currentType != DocType.UNKNOWN && currentType != DocType.ZIP &&
            currentType != DocType.HWP_LEGACY
        if (docView) {
            bottomBar.visibility = if (on) View.GONE else View.VISIBLE
        }
        btnPen.text = getString(if (on) R.string.pen_on else R.string.pen)
        pdfZoom.penMode = on
        for (v in pageViews.values) v.penMode = on
        if (currentType == DocType.PDF) {
            updatePenChrome()
        } else if (webView.visibility == View.VISIBLE) {
            applyWebPenState()
        }
        if (on) toast(getString(R.string.pen_mode_on))
    }

    private fun setPenColor(color: String) {
        penColor = color
        updatePenChrome()
    }

    private fun cyclePenWidth() {
        penWidthIndex = (penWidthIndex + 1) % PEN_WIDTH_LABELS.size
        updatePenChrome()
    }

    private fun updatePenChrome() {
        if (!::btnPenWidth.isInitialized) return
        btnPenWidth.text = getString(R.string.pen_width_button, PEN_WIDTH_LABELS[penWidthIndex])
        tintColorButton(btnPenBlue, penColor == PEN_COLORS[0])
        tintColorButton(btnPenRed, penColor == PEN_COLORS[1])
        tintColorButton(btnPenBlack, penColor == PEN_COLORS[2])
        for (v in pageViews.values) {
            v.penColor = penColor
            v.penWidthNorm = PDF_PEN_WIDTHS[penWidthIndex]
            v.invalidate()
        }
        if (webView.visibility == View.VISIBLE) {
            try {
                webView.evaluateJavascript(
                    "window.__sbDocPenColor && window.__sbDocPenColor('" + penColor + "');" +
                        "window.__sbDocPenWidth && window.__sbDocPenWidth(" + HTML_PEN_WIDTHS[penWidthIndex] + ");",
                    null
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun tintColorButton(button: MaterialButton, selected: Boolean) {
        button.alpha = if (selected) 1f else 0.55f
        button.strokeWidth = if (selected) dp(3) else 0
        button.strokeColor = ColorStateList.valueOf(Color.WHITE)
    }

    /** Loads saved pen strokes into the WebView and applies pen on/off, color and width. */
    private fun applyWebPenState() {
        if (webView.visibility != View.VISIBLE) return
        try {
            webView.evaluateJavascript("window.__sbDocPenLoad && window.__sbDocPenLoad(" + jsStrokesArray() + ");", null)
            webView.evaluateJavascript(
                "window.__sbDocPenColor && window.__sbDocPenColor('" + penColor + "');" +
                    "window.__sbDocPenWidth && window.__sbDocPenWidth(" + HTML_PEN_WIDTHS[penWidthIndex] + ");" +
                    "window.__sbDocPenSetEnabled && window.__sbDocPenSetEnabled(" + (if (penMode) "true" else "false") + ");",
                null
            )
        } catch (_: Exception) {
        }
    }

    private fun jsStrokesArray(): String {
        val list = try {
            penStore.strokes(currentRecordKey).filter { it.page == PenStroke.HTML_PAGE }
        } catch (_: Exception) {
            emptyList()
        }
        val sb = StringBuilder("[")
        for ((i, s) in list.withIndex()) {
            if (i > 0) sb.append(',')
            val safeColor = if (s.color.matches(Regex("#[0-9A-Fa-f]{6}"))) s.color else PEN_COLORS[0]
            sb.append("{\"color\":\"").append(safeColor).append("\",\"width\":")
                .append(String.format(Locale.US, "%.2f", s.width)).append(",\"points\":[")
            for ((j, p) in s.points.withIndex()) {
                if (j > 0) sb.append(',')
                sb.append('[').append(fmtJsFloat(p.x)).append(',').append(fmtJsFloat(p.y)).append(']')
            }
            sb.append("]}")
        }
        sb.append(']')
        return sb.toString()
    }

    private fun fmtJsFloat(v: Float): String = String.format(Locale.US, "%.1f", v)

    private fun undoPenStroke() {
        when {
            currentType == DocType.PDF -> {
                val removed = try {
                    penStore.removeLast(currentRecordKey)
                } catch (_: Exception) {
                    false
                }
                if (!removed) {
                    toast(getString(R.string.pen_undo_empty))
                } else {
                    reloadPdfStrokes()
                }
            }
            webView.visibility == View.VISIBLE -> {
                try {
                    webView.evaluateJavascript(
                        "(function(){try{return window.__sbDocPenUndo ? window.__sbDocPenUndo() : 'false';}catch(e){return 'false';}})()"
                    ) { result ->
                        if (decodeJsString(result) != "true") toast(getString(R.string.pen_undo_empty))
                    }
                } catch (_: Exception) {
                    toast(getString(R.string.pen_undo_empty))
                }
            }
            else -> toast(getString(R.string.pen_undo_empty))
        }
    }

    private fun confirmClearPen() {
        val count = try {
            penStore.count(currentRecordKey)
        } catch (_: Exception) {
            0
        }
        if (count == 0) {
            toast(getString(R.string.pen_undo_empty))
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.pen_clear_title)
            .setMessage(getString(R.string.pen_clear_body, count))
            .setPositiveButton(R.string.pen_clear_confirm) { _, _ ->
                if (currentType == DocType.PDF) {
                    try {
                        penStore.clear(currentRecordKey)
                    } catch (_: Exception) {
                    }
                    reloadPdfStrokes()
                    toast(getString(R.string.pen_cleared))
                } else if (webView.visibility == View.VISIBLE) {
                    try {
                        penStore.clear(currentRecordKey)
                    } catch (_: Exception) {
                    }
                    try {
                        webView.evaluateJavascript(
                            "window.__sbDocPenClear ? window.__sbDocPenClear() : null", null
                        )
                    } catch (_: Exception) {
                    }
                    toast(getString(R.string.pen_cleared))
                } else {
                    try {
                        penStore.clear(currentRecordKey)
                    } catch (_: Exception) {
                    }
                    toast(getString(R.string.pen_cleared))
                }
            }
            .setNegativeButton(R.string.recent_delete_cancel, null)
            .show()
    }

    private fun reloadPdfStrokes() {
        val all = try {
            penStore.strokes(currentRecordKey)
        } catch (_: Exception) {
            emptyList()
        }
        for ((page, view) in pageViews) {
            view.setStrokes(all.filter { it.page == page })
        }
    }

    /** WebView -> Kotlin bridge for completed HTML pen strokes (runs on the JS bridge thread). */
    private inner class PenBridge {
        @JavascriptInterface
        fun onStroke(color: String, width: String, points: String) {
            val parsed = PenStroke.parsePoints(points)
            if (parsed.isEmpty()) return
            val w = (width.toFloatOrNull() ?: 4f).coerceIn(0.5f, 60f)
            val safeColor = if (color.matches(Regex("#[0-9A-Fa-f]{6}"))) color else PEN_COLORS[0]
            val stroke = PenStroke(PenStroke.HTML_PAGE, safeColor, w, parsed)
            runOnUiThread {
                try {
                    penStore.add(currentRecordKey, stroke)
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun onUndo() {
            runOnUiThread {
                try {
                    penStore.removeLast(currentRecordKey)
                } catch (_: Exception) {
                }
            }
        }

        @JavascriptInterface
        fun onClear() {
            runOnUiThread {
                try {
                    penStore.clear(currentRecordKey)
                } catch (_: Exception) {
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // PDF 변환 (HWP·HWPX·Word·Excel·CSV·TXT → PDF)
    // ---------------------------------------------------------------------------------------

    private fun exportPdf() {
        if (currentType == DocType.PDF) {
            // v1.7: PDF에 펜 표시가 있으면 펜을 그린 사본을 PDF로 내보낸다.
            // v1.7.2: 도장·서명도 함께 구워 넣는다.
            val strokes = readStrokes()
            val stamps = currentStampPlacements()
            val source = currentLocalFile?.takeIf { it.isFile && it.length() > 0 }
            if (strokes.isEmpty() && stamps.isEmpty()) {
                toast(getString(R.string.pdf_already))
                return
            }
            if (source == null) {
                toast(getString(R.string.pdf_already))
                return
            }
            showLoading(getString(R.string.pdf_converting))
            worker.execute {
                val out = File(
                    LocalFileCache.exportsDir(this),
                    LocalFileCache.sanitize(baseNameOf(currentDocName)) + ".pdf"
                )
                val annotated = annotatePdf(source, strokes, stamps, out)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    loadingBox.visibility = View.GONE
                    if (annotated == null) {
                        toast(getString(R.string.pdf_convert_failed))
                    } else {
                        showPdfReadyDialog(annotated)
                    }
                }
            }
            return
        }
        if (currentHtml == null || webView.visibility != View.VISIBLE) {
            toast(getString(R.string.pdf_convert_unavailable))
            return
        }
        // 찾기 표시(노랑/주황)는 저장용 PDF에 남기지 않는다.
        if (searchOpen) hideSearchBar(clearWeb = true)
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

    private fun readStrokes(): List<PenStroke> = try {
        penStore.strokes(currentRecordKey)
    } catch (_: Exception) {
        emptyList()
    }

    /** v1.7.2: places currently drawn on the page views (or saved ones) so exports never lag. */
    private fun currentStampPlacements(): List<StampPlacement> {
        if (currentType == DocType.PDF && pageViews.isNotEmpty()) {
            val out = ArrayList<StampPlacement>()
            for (page in pageViews.keys.sorted()) {
                out.addAll(pageViews[page]?.placements().orEmpty())
            }
            return out
        }
        return try {
            stampPlacementStore.placements(currentRecordKey)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun stampsByPage(stamps: List<StampPlacement>): List<List<StampPlacement>> {
        if (stamps.isEmpty()) return emptyList()
        val maxPage = stamps.maxOf { it.page }
        if (maxPage < 0) return emptyList()
        val out = ArrayList<MutableList<StampPlacement>>(maxPage + 1)
        for (i in 0..maxPage) out.add(ArrayList())
        for (s in stamps) {
            if (s.page in 0..maxPage) out[s.page].add(s)
        }
        return out
    }

    private fun annotatePdf(
        source: File,
        strokes: List<PenStroke>,
        stamps: List<StampPlacement>,
        out: File
    ): File? = PdfStrokeAnnotator.annotate(
        source,
        strokesByPage(strokes),
        out,
        stampsByPage(stamps),
        File(filesDir, StampStore.DIR_NAME)
    )

    /** Groups PDF strokes (page >= 0) into a list indexed by 0-based page number. */
    private fun strokesByPage(strokes: List<PenStroke>): List<List<PenStroke>> {
        val maxPage = strokes.filter { it.page >= 0 }.maxOfOrNull { it.page } ?: return emptyList()
        val out = ArrayList<MutableList<PenStroke>>(maxPage + 1)
        for (i in 0..maxPage) out.add(ArrayList())
        for (s in strokes) {
            if (s.page in 0..maxPage) out[s.page].add(s)
        }
        return out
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
        penBar.visibility = View.GONE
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
        bottomBar.visibility = View.GONE
        penBar.visibility = View.GONE
        pdfZoom.visibility = View.GONE
        webView.visibility = View.GONE
        messageScroll.visibility = View.GONE

        val header = TextView(this).apply {
            text = getString(R.string.zip_header, zipName, entries.size)
            textSize = 20f
            typeface = AppFonts.bold(this@DocumentActivity)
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
        if (penMode) setPenMode(false)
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
        pdfMatches = emptyList()
        pdfMatchIndex = 0
        pdfSearchToken++
        tvSearchStatus.text = ""
        clearWebSearchMarks()
        highlightPdfPage(null)
        refreshPdfSearchOverlays()
        hideKeyboard()
    }

    private fun clearWebSearchMarks() {
        try {
            webView.clearMatches()
            webView.evaluateJavascript("window.__sbDocSearchClear && window.__sbDocSearchClear()", null)
        } catch (_: Exception) {
        }
    }

    private fun hideSearchBar(clearWeb: Boolean) {
        searchBar.visibility = View.GONE
        searchOpen = false
        searchQuery = ""
        pdfSearchToken++
        pdfMatches = emptyList()
        pdfMatchIndex = 0
        if (clearWeb) clearWebSearchMarks()
        highlightPdfPage(null)
        refreshPdfSearchOverlays()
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
            else -> runWebSearch(query)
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
                    navigateWebSearch(if (forward) 1 else -1)
                } else {
                    runWebSearch(query) // still counting, or 0 results: (re)run find
                }
            }
        }
    }

    // --- HTML documents (HWP·HWPX·DOCX·XLSX·TXT): in-page JS highlight ----------------------

    private fun runWebSearch(query: String) {
        webMatches = 0
        tvSearchStatus.text = getString(R.string.search_searching)
        try {
            val js = "(function(){try{return window.__sbDocSearch ? window.__sbDocSearch(" +
                jsString(query) + ") : '';}catch(e){return '';}})()"
            webView.evaluateJavascript(js) { raw -> handleWebSearchResult(raw, query) }
        } catch (_: Exception) {
            tvSearchStatus.text = getString(R.string.search_unavailable)
        }
    }

    private fun navigateWebSearch(delta: Int) {
        try {
            val js = "(function(){try{return window.__sbDocSearchNav ? window.__sbDocSearchNav(" +
                delta + ") : '0:-1';}catch(e){return '0:-1';}})()"
            webView.evaluateJavascript(js) { raw -> handleWebSearchResult(raw, searchQuery) }
        } catch (_: Exception) {
        }
    }

    private fun handleWebSearchResult(raw: String?, query: String) {
        if (isDestroyed || !searchOpen || searchQuery != query) return
        val decoded = decodeJsString(raw)
        if (decoded.isBlank()) {
            // The page script is not ready yet (page still loading): the onPageFinished hook
            // re-runs the search as soon as the document is ready.
            return
        }
        val parts = decoded.split(':')
        val count = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 0
        val index = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: -1
        webMatches = count
        if (count <= 0) {
            tvSearchStatus.text = getString(R.string.search_no_result)
        } else {
            val ordinal = index.coerceIn(0, count - 1) + 1
            tvSearchStatus.text = getString(R.string.search_result_count, ordinal, count)
        }
    }

    private fun jsString(value: String): String {
        val sb = StringBuilder("\"")
        for (c in value) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) sb.append(String.format(Locale.US, "\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    // --- PDF: exact word highlights from PDFBox glyph positions ---------------------------

    private fun startPdfSearch(query: String) {
        val layouts = pdfLayouts
        if (layouts == null) {
            tvSearchStatus.text = getString(R.string.search_pdf_scanning)
            val token = ++pdfSearchToken
            val uri = currentUri
            if (uri == null) {
                tvSearchStatus.text = getString(R.string.search_unavailable)
                return
            }
            worker.execute {
                val pages = PdfTextExtractor.extractLayout(applicationContext, uri)
                runOnUiThread {
                    if (token != pdfSearchToken || isDestroyed) return@runOnUiThread
                    pdfLayouts = pages
                    when {
                        pages.isEmpty() || pages.none { it.hasText } ->
                            tvSearchStatus.text = getString(R.string.search_pdf_no_text)
                        searchOpen && searchQuery == query -> applyPdfSearch(query, pages)
                    }
                }
            }
        } else {
            applyPdfSearch(query, layouts)
        }
    }

    private fun applyPdfSearch(query: String, layouts: List<PdfPageText>) {
        val matches = PdfTextSearch.findAll(layouts, query)
        pdfMatches = matches
        pdfMatchIndex = 0
        if (matches.isEmpty()) {
            highlightPdfPage(null)
            refreshPdfSearchOverlays()
            tvSearchStatus.text = if (layouts.none { it.hasText }) {
                getString(R.string.search_pdf_no_text)
            } else {
                getString(R.string.search_no_result)
            }
            return
        }
        showPdfSearchStatus()
        jumpToPdfMatch(matches[0])
    }

    private fun movePdfSearch(delta: Int) {
        if (pdfMatches.isEmpty()) {
            val query = etSearch.text.toString().trim()
            if (query.isNotEmpty()) startPdfSearch(query)
            return
        }
        pdfMatchIndex = (pdfMatchIndex + delta + pdfMatches.size) % pdfMatches.size
        showPdfSearchStatus()
        jumpToPdfMatch(pdfMatches[pdfMatchIndex])
    }

    private fun showPdfSearchStatus() {
        val match = pdfMatches.getOrNull(pdfMatchIndex) ?: return
        tvSearchStatus.text = getString(
            R.string.search_pdf_result,
            pdfMatchIndex + 1,
            pdfMatches.size,
            match.page + 1
        )
    }

    /** Paints every hit soft yellow and the current hit warm orange on the page views. */
    private fun refreshPdfSearchOverlays() {
        val current = pdfMatches.getOrNull(pdfMatchIndex)
        for ((page, view) in pageViews) {
            val all = ArrayList<PdfRect>()
            for (m in pdfMatches) {
                if (m.page == page) all.addAll(m.rects)
            }
            val cur = if (current != null && current.page == page) current.rects else emptyList()
            view.setSearchRects(all, cur)
        }
    }

    private fun jumpToPdfMatch(match: PdfMatch) {
        highlightPdfPage(match.page)
        refreshPdfSearchOverlays()
        val view = pageViews[match.page] ?: return
        val rect = match.rects.firstOrNull() ?: return
        try {
            val targetY = view.top + rect.centerY * view.height
            val viewportContentH = if (pdfZoom.scale > 0f) pdfZoom.height / pdfZoom.scale else pdfZoom.height.toFloat()
            pdfZoom.scrollToContentY(targetY - viewportContentH * 0.32f)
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
        // v1.7: PDF에 펜 표시가 있으면 펜을 그린 사본을 만들어 공유한다.
        // v1.7.2: 도장·서명도 함께 구워 넣는다.
        if (currentType == DocType.PDF) {
            val strokes = readStrokes()
            val stamps = currentStampPlacements()
            if (strokes.isNotEmpty() || stamps.isNotEmpty()) {
                worker.execute {
                    val out = File(File(cacheDir, "annotated").apply { mkdirs() }, "share_" + System.nanoTime() + ".pdf")
                    val annotated = annotatePdf(local, strokes, stamps, out)
                    runOnUiThread {
                        if (isDestroyed) return@runOnUiThread
                        if (annotated != null) shareFile(annotated) else shareOriginalCopy(local)
                    }
                }
                return
            }
        }
        shareOriginalCopy(local)
    }

    private fun shareOriginalCopy(local: File) {
        try {
            // Give the receiver a tidy copy with the original file name.
            val shareDir = File(filesDir, "share_out")
            if (shareDir.exists()) shareDir.listFiles()?.forEach { it.delete() }
            shareDir.mkdirs()
            val outFile = File(shareDir, safeShareName(currentDocName))
            local.inputStream().use { input ->
                outFile.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
            }
            shareFile(outFile)
        } catch (_: Exception) {
            toast(getString(R.string.share_failed))
        }
    }

    private fun shareFile(file: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val mime = if (currentType == DocType.PDF) "application/pdf" else FileTypeDetector.mimeOf(currentType)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mime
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
        // v1.7: 펜 표시가 있으면 인쇄에도 펜을 그린 사본을 쓴다. (v1.7.2: 도장·서명 포함)
        val strokes = readStrokes()
        val stamps = currentStampPlacements()
        if (strokes.isNotEmpty() || stamps.isNotEmpty()) {
            worker.execute {
                val out = File(File(cacheDir, "annotated").apply { mkdirs() }, "print_" + System.nanoTime() + ".pdf")
                val annotated = annotatePdf(file, strokes, stamps, out)
                runOnUiThread {
                    if (!isDestroyed) printPdfFile(annotated ?: file)
                }
            }
            return
        }
        printPdfFile(file)
    }

    private fun printPdfFile(file: File) {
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
    // v1.7.2: 도장·서명 — 등록(갤러리 사진 / 손가락 서명), PDF 위에 붙이기, 이동·크기·삭제
    // ---------------------------------------------------------------------------------------

    private fun onStampButton() {
        if (stampMode) {
            setStampMode(false)
            return
        }
        if (currentType != DocType.PDF || pdfZoom.visibility != View.VISIBLE) {
            toast(getString(R.string.stamp_pdf_only))
            return
        }
        // v2.3.0: 전자서명·도장 보관함은 새빛 뷰어 Pro 혜택 — 무료면 Pro 안내 시트
        ProGate.require(this, ProFeatures.STAMP) { showStampChooser() }
    }

    private fun showStampChooser() {
        val stamps = try {
            stampStore.list()
        } catch (_: Exception) {
            emptyList()
        }
        if (stamps.isEmpty()) {
            showStampCreateDialog()
            return
        }
        // v2.0.0: 이름만 나열하던 목록을 미리보기 썸네일이 있는 ‘도장·서명 보관함’으로 바꿨다.
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(6))
        }
        root.addView(TextView(this).apply {
            text = getString(R.string.stamp_library_title)
            textSize = 21f
            typeface = AppFonts.bold(this@DocumentActivity)
            setTextColor(ContextCompat.getColor(this@DocumentActivity, R.color.ink))
        })
        root.addView(TextView(this).apply {
            text = getString(R.string.stamp_chooser_title)
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@DocumentActivity, R.color.ink_muted))
            setPadding(0, dp(2), 0, dp(6))
        })

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var dialog: AlertDialog? = null
        for ((index, stamp) in stamps.withIndex()) {
            if (index > 0) {
                list.addView(View(this).apply {
                    setBackgroundColor(ContextCompat.getColor(this@DocumentActivity, R.color.border_light))
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(8), dp(4), dp(8))
                isClickable = true
                isFocusable = true
                val attrs = intArrayOf(android.R.attr.selectableItemBackground)
                val typed = obtainStyledAttributes(attrs)
                background = typed.getDrawable(0)
                typed.recycle()
                contentDescription = getString(R.string.stamp_selected_label, stamp.name)
            }
            val thumbFile = stampStore.file(stamp.id)
            val thumbBmp = if (thumbFile != null) decodeScaledBitmap(thumbFile, 140) else null
            val thumb = ImageView(this).apply {
                setImageBitmap(thumbBmp)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(Color.parseColor("#EEF1F5"))
                setPadding(dp(4), dp(4), dp(4), dp(4))
                layoutParams = LinearLayout.LayoutParams(dp(58), dp(58))
            }
            val nameView = TextView(this).apply {
                text = stamp.name
                textSize = 17f
                typeface = AppFonts.bold(this@DocumentActivity)
                setTextColor(ContextCompat.getColor(this@DocumentActivity, R.color.ink))
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = dp(12)
                    rightMargin = dp(8)
                }
            }
            val placeView = TextView(this).apply {
                text = getString(R.string.stamp_place_button)
                textSize = 16f
                typeface = AppFonts.bold(this@DocumentActivity)
                setTextColor(ContextCompat.getColor(this@DocumentActivity, R.color.primary))
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }
            row.addView(thumb)
            row.addView(nameView)
            row.addView(placeView)
            row.setOnClickListener {
                dialog?.dismiss()
                refreshStampBitmapsThen {
                    if (stampBitmaps.containsKey(stamp.id)) {
                        enterStampMode(stamp)
                    } else {
                        toast(getString(R.string.stamp_save_failed))
                    }
                }
            }
            list.addView(row)
        }
        val scroll = ScrollView(this).apply {
            addView(list)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(300)
            )
        }
        root.addView(scroll)

        fun libraryButton(label: String, primary: Boolean, onClick: () -> Unit): MaterialButton =
            MaterialButton(this).apply {
                text = label
                textSize = 16f
                isAllCaps = false
                minHeight = dp(50)
                setTextColor(
                    ContextCompat.getColor(
                        this@DocumentActivity,
                        if (primary) R.color.primary else R.color.ink_muted
                    )
                )
                backgroundTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(
                        this@DocumentActivity,
                        if (primary) R.color.primary_light else R.color.surface
                    )
                )
                cornerRadius = dp(12)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
                setOnClickListener { onClick() }
            }
        root.addView(libraryButton(getString(R.string.stamp_new_button_short), true) {
            dialog?.dismiss()
            showStampCreateDialog()
        })
        root.addView(libraryButton(getString(R.string.stamp_manage), false) {
            dialog?.dismiss()
            showStampManageDialog()
        })

        dialog = AlertDialog.Builder(this)
            .setView(root)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.show()
    }

    /** v2.0.0: 저장된 도장·서명의 이름 바꾸기 · 지우기 */
    private fun showStampManageDialog() {
        val stamps = try {
            stampStore.list()
        } catch (_: Exception) {
            emptyList()
        }
        if (stamps.isEmpty()) {
            toast(getString(R.string.stamp_none_saved))
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.stamp_manage_title)
            .setItems(stamps.map { it.name }.toTypedArray()) { _, which ->
                showStampItemManageDialog(stamps[which])
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showStampItemManageDialog(stamp: Stamp) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.stamp_manage_item_title, stamp.name))
            .setItems(
                arrayOf(
                    getString(R.string.stamp_manage_rename),
                    getString(R.string.stamp_manage_delete)
                )
            ) { _, which ->
                if (which == 0) showStampRenameDialog(stamp) else confirmDeleteStamp(stamp)
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showStampRenameDialog(stamp: Stamp) {
        val input = EditText(this).apply {
            setText(stamp.name)
            hint = getString(R.string.stamp_rename_hint)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            selectAll()
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.stamp_rename_title)
            .setView(padded(input))
            .setPositiveButton(R.string.title_edit_save) { _, _ ->
                val next = input.text.toString().trim().ifBlank { stamp.name }
                val ok = try {
                    stampStore.rename(stamp.id, next)
                } catch (_: Exception) {
                    false
                }
                if (ok) {
                    toast(getString(R.string.stamp_renamed))
                    if (activeStampId == stamp.id) {
                        tvStampLabel.text = getString(R.string.stamp_selected_label, next)
                    }
                } else {
                    toast(getString(R.string.stamp_rename_failed))
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun confirmDeleteStamp(stamp: Stamp) {
        AlertDialog.Builder(this)
            .setTitle(R.string.stamp_delete_title)
            .setMessage(getString(R.string.stamp_manage_item_title, stamp.name))
            .setPositiveButton(R.string.stamp_delete_confirm) { _, _ ->
                val ok = try {
                    stampStore.delete(stamp.id)
                } catch (_: Exception) {
                    false
                }
                if (ok) {
                    toast(getString(R.string.stamp_deleted))
                    refreshStampBitmapsThen {
                        if (activeStampId == stamp.id) setStampMode(false)
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showStampCreateDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.stamp_create_title)
            .setItems(
                arrayOf(
                    getString(R.string.stamp_from_gallery),
                    getString(R.string.stamp_from_camera),
                    getString(R.string.stamp_draw_signature)
                )
            ) { _, which ->
                when (which) {
                    0 -> launchStampGalleryPicker()
                    1 -> launchStampCamera()
                    else -> showSignatureDialog()
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun launchStampGalleryPicker() {
        try {
            stampPickLauncher.launch(
                Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/png", "image/jpeg", "image/jpg", "image/webp"))
                }
            )
        } catch (_: Exception) {
            try {
                stampPickLauncher.launch(
                    Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                    }
                )
            } catch (_: Exception) {
                toast(getString(R.string.photos_pick_failed))
            }
        }
    }

    /** v2.0.0: 카메라 앱을 열어 사진을 찍고 도장·서명 후보로 불러온다. */
    private fun launchStampCamera() {
        try {
            val dir = File(cacheDir, "stamp_camera").apply { mkdirs() }
            val file = File(dir, "stamp_" + System.currentTimeMillis() + ".jpg")
            pendingStampCameraFile = file
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            stampCameraLauncher.launch(uri)
        } catch (_: Exception) {
            pendingStampCameraFile = null
            toast(getString(R.string.stamp_camera_no_app))
        }
    }

    /** v2.0.0: 고른 사진을 디코드해 흰 배경/대비 옵션 미리보기 창을 띄운다. */
    private fun importStampFromUri(uri: Uri) {
        showLoading(getString(R.string.stamp_processing))
        worker.execute {
            val decoded = try {
                ImagesToPdf.loadBitmap(applicationContext, uri, 900)
            } catch (_: Throwable) {
                null
            }
            runOnUiThread {
                if (isDestroyed) {
                    try { decoded?.recycle() } catch (_: Exception) {}
                    return@runOnUiThread
                }
                loadingBox.visibility = View.GONE
                if (decoded == null) {
                    toast(getString(R.string.stamp_save_failed))
                    return@runOnUiThread
                }
                showStampPreviewDialog(decoded)
            }
        }
    }

    /**
     * v2.0.0 — 도장·서명 사진 확인창.
     * 흰 배경 지우기 / 진하게(대비 보정) / 원본 그대로 중 하나를 골라 회색 바탕 위에서
     * 투명해진 모습을 확인한 뒤 저장한다.
     */
    private fun showStampPreviewDialog(source: Bitmap) {
        val preview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.parseColor("#E7EAEE"))
            setPadding(dp(6), dp(6), dp(6), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(230)
            )
        }
        val radio = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        var option = StampImage.PREP_WHITE
        val options = listOf(
            StampImage.PREP_WHITE to R.string.stamp_option_white,
            StampImage.PREP_WHITE_CONTRAST to R.string.stamp_option_white_contrast,
            StampImage.PREP_ORIGINAL to R.string.stamp_option_original
        )
        for ((value, label) in options) {
            val rb = RadioButton(this).apply {
                id = View.generateViewId()
                tag = value
                text = getString(label)
                textSize = 16f
                isChecked = value == option
                setTextColor(ContextCompat.getColor(this@DocumentActivity, R.color.ink))
            }
            radio.addView(rb)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(0))
        }
        root.addView(TextView(this).apply {
            text = getString(R.string.stamp_preview_hint)
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@DocumentActivity, R.color.ink_muted))
            setPadding(0, 0, 0, dp(8))
        })
        root.addView(preview)
        root.addView(radio, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })

        var previewToken = 0
        fun renderPreview(value: Int) {
            option = value
            previewToken++
            val token = previewToken
            worker.execute {
                val bmp = try {
                    processStampBitmap(source, value)
                } catch (_: Throwable) {
                    null
                }
                runOnUiThread {
                    if (isDestroyed || token != previewToken) return@runOnUiThread
                    if (bmp != null) preview.setImageBitmap(bmp)
                }
            }
        }
        radio.setOnCheckedChangeListener { _, checkedId ->
            val value = radio.findViewById<RadioButton>(checkedId)?.tag as? Int
                ?: return@setOnCheckedChangeListener
            renderPreview(value)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.stamp_preview_title)
            .setView(root)
            .setPositiveButton(R.string.signature_save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                previewToken++
                dialog.dismiss()
                saveProcessedStamp(source, option)
            }
        }
        dialog.show()
        renderPreview(option)
    }

    /** v2.0.0: 고른 옵션으로 도장·서명 PNG를 만들어 저장한다. */
    private fun saveProcessedStamp(source: Bitmap, option: Int) {
        showLoading(getString(R.string.stamp_processing))
        worker.execute {
            var added: Stamp? = null
            try {
                val prepared = processStampBitmap(source, option)
                if (hasVisibleInk(prepared)) {
                    val bytes = ByteArrayOutputStream().use { out ->
                        prepared.compress(Bitmap.CompressFormat.PNG, 100, out)
                        out.toByteArray()
                    }
                    added = stampStore.add(nextStampName(getString(R.string.stamp_name_prefix)), bytes)
                }
                try { prepared.recycle() } catch (_: Exception) {
                }
                try { source.recycle() } catch (_: Exception) {
                }
            } catch (_: Throwable) {
                added = null
            }
            runOnUiThread {
                if (!isDestroyed) loadingBox.visibility = View.GONE
            }
            finishStampCreation(added)
        }
    }

    private fun showSignatureDialog() {
        val pad = SignaturePadView(this)
        val container = FrameLayout(this).apply {
            setPadding(dp(16), dp(8), dp(16), 0)
        }
        container.addView(
            pad,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(280))
        )
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.signature_title)
            .setView(container)
            .setPositiveButton(R.string.signature_save, null)
            .setNeutralButton(R.string.signature_clear, null)
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { pad.clear() }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!pad.hasInk()) {
                    toast(getString(R.string.signature_empty))
                    return@setOnClickListener
                }
                val bmp = pad.renderSignature(600)
                dialog.dismiss()
                if (bmp == null) {
                    toast(getString(R.string.stamp_save_failed))
                    return@setOnClickListener
                }
                saveSignatureStamp(bmp)
            }
        }
        dialog.show()
    }

    private fun saveSignatureStamp(bitmap: Bitmap) {
        worker.execute {
            var added: Stamp? = null
            try {
                val cropped = cropTransparent(bitmap)
                val bytes = ByteArrayOutputStream().use { out ->
                    cropped.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.toByteArray()
                }
                added = stampStore.add(nextStampName(getString(R.string.signature_name_prefix)), bytes)
                try {
                    if (cropped !== bitmap) cropped.recycle()
                } catch (_: Exception) {
                }
                try {
                    bitmap.recycle()
                } catch (_: Exception) {
                }
            } catch (_: Throwable) {
                added = null
            }
            finishStampCreation(added)
        }
    }

    private fun finishStampCreation(stamp: Stamp?) {
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            if (stamp == null) {
                toast(getString(R.string.stamp_save_failed))
                return@runOnUiThread
            }
            toast(getString(R.string.stamp_saved, stamp.name))
            refreshStampBitmapsThen {
                if (currentType == DocType.PDF && pdfZoom.visibility == View.VISIBLE) enterStampMode(stamp)
            }
        }
    }

    /** Must run on [worker]. Next free "도장 N" / "서명 N" name. */
    private fun nextStampName(prefix: String): String {
        val count = try {
            stampStore.list().count { it.name.startsWith(prefix) }
        } catch (_: Exception) {
            0
        }
        return "$prefix ${count + 1}"
    }

    /** v2.0.0: 고른 옵션(흰 배경 지우기 / +대비 보정 / 원본)으로 도장 이미지를 다듬는다. (runs on [worker]) */
    private fun processStampBitmap(src: Bitmap, option: Int = StampImage.PREP_WHITE): Bitmap {
        val work = src.copy(Bitmap.Config.ARGB_8888, true) ?: src
        val w = work.width
        val h = work.height
        val pixels = IntArray(w * h)
        work.getPixels(pixels, 0, w, 0, 0, w, h)
        val cleaned = StampImage.prepare(
            pixels,
            removeBackground = option != StampImage.PREP_ORIGINAL,
            boostContrast = option == StampImage.PREP_WHITE_CONTRAST
        )
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(cleaned, 0, w, 0, 0, w, h)
        if (work !== src) {
            try { work.recycle() } catch (_: Exception) {
            }
        }
        val cropped = if (option == StampImage.PREP_ORIGINAL) out else cropTransparent(out)
        if (cropped !== out) {
            try { out.recycle() } catch (_: Exception) {
            }
        }
        return cropped
    }

    private fun hasVisibleInk(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return false
        val steps = 12
        for (i in 0 until steps) {
            val y = ((h - 1) * i / (steps - 1)).coerceAtLeast(0)
            for (j in 0 until steps) {
                val x = ((w - 1) * j / (steps - 1)).coerceAtLeast(0)
                if (((bmp.getPixel(x, y) ushr 24) and 0xFF) > 24) return true
            }
        }
        return false
    }

    private fun cropTransparent(src: Bitmap, pad: Int = 2): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= 0 || h <= 0) return src
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (((px[y * w + x] ushr 24) and 0xFF) > 8) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return src
        val l = (minX - pad).coerceAtLeast(0)
        val t = (minY - pad).coerceAtLeast(0)
        val r = (maxX + pad + 1).coerceAtMost(w)
        val b = (maxY + pad + 1).coerceAtMost(h)
        return try {
            Bitmap.createBitmap(src, l, t, r - l, b - t)
        } catch (_: Exception) {
            src
        }
    }

    /** Runs on [worker]. Decodes all saved stamps at a modest size for on-screen drawing. */
    private fun loadAllStampBitmaps(): Map<String, Bitmap> {
        val out = HashMap<String, Bitmap>()
        val stamps = try {
            stampStore.list()
        } catch (_: Exception) {
            emptyList()
        }
        for (s in stamps) {
            val f = stampStore.file(s.id) ?: continue
            val bmp = decodeScaledBitmap(f, 520) ?: continue
            out[s.id] = bmp
        }
        return out
    }

    private fun decodeScaledBitmap(file: File, maxDim: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxDim || bounds.outHeight / (sample * 2) >= maxDim) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } catch (_: Throwable) {
            null
        }
    }

    /** Reloads stamp images on [worker], then hands the new map to the page views on the UI thread. */
    private fun refreshStampBitmapsThen(onReady: () -> Unit) {
        worker.execute {
            val map = loadAllStampBitmaps()
            runOnUiThread {
                if (isDestroyed) {
                    for (b in map.values) {
                        try {
                            b.recycle()
                        } catch (_: Exception) {
                        }
                    }
                    return@runOnUiThread
                }
                val old = stampBitmaps
                stampBitmaps = map
                for (v in pageViews.values) v.setStampBitmaps(map)
                for (b in old.values) {
                    if (!map.containsValue(b)) {
                        try {
                            b.recycle()
                        } catch (_: Exception) {
                        }
                    }
                }
                onReady()
            }
        }
    }

    private fun enterStampMode(stamp: Stamp) {
        if (currentType != DocType.PDF || pdfZoom.visibility != View.VISIBLE) return
        if (penMode) setPenMode(false)
        if (searchOpen) hideSearchBar(clearWeb = true)
        clearPdfSelection()
        stampMode = true
        activeStampId = stamp.id
        bottomBar.visibility = View.GONE
        stampBar.visibility = View.VISIBLE
        tvStampLabel.text = getString(R.string.stamp_selected_label, stamp.name)
        for (v in pageViews.values) {
            v.activeStampId = stamp.id
            v.stampMode = true
            v.setStampBitmaps(stampBitmaps)
        }
        toast(getString(R.string.stamp_mode_on))
    }

    private fun setStampMode(on: Boolean) {
        if (on) return
        val was = stampMode
        stampMode = false
        activeStampId = null
        stampBar.visibility = View.GONE
        for (v in pageViews.values) v.stampMode = false
        val docView = currentType != DocType.UNKNOWN && currentType != DocType.ZIP &&
            currentType != DocType.HWP_LEGACY
        if (docView && !penMode) bottomBar.visibility = View.VISIBLE
        if (was) persistStampPlacements()
    }

    private fun stopStampModeWithoutBars() {
        if (!stampMode) return
        stampMode = false
        activeStampId = null
        stampBar.visibility = View.GONE
        for (v in pageViews.values) v.stampMode = false
        persistStampPlacements()
    }

    private fun resetStampStateForNewDoc() {
        stampMode = false
        activeStampId = null
        lastStampPage = -1
        pendingStampAction = null
        try {
            stampBar.visibility = View.GONE
        } catch (_: Exception) {
        }
    }

    private fun persistStampPlacements() {
        val key = currentRecordKey
        val all = currentStampPlacements()
        worker.execute {
            try {
                stampPlacementStore.replace(key, all)
            } catch (_: Exception) {
            }
        }
    }

    private fun clearOtherStampSelections(keep: PdfPageView?) {
        for (v in pageViews.values) {
            if (v !== keep) v.clearStampSelection()
        }
    }

    private fun scaleSelectedStamp(factor: Float) {
        var scaled = false
        for (v in pageViews.values) {
            if (v.scaleSelectedStamp(factor)) scaled = true
        }
        if (!scaled) {
            toast(getString(R.string.stamp_select_first))
            return
        }
        persistStampPlacements()
    }

    private fun deleteSelectedStamp() {
        var removed = false
        for (v in pageViews.values) {
            if (v.deleteSelectedStamp()) removed = true
        }
        if (!removed) {
            toast(getString(R.string.stamp_select_first))
            return
        }
        persistStampPlacements()
    }

    private fun undoLastStamp() {
        val order = ArrayList<Int>()
        if (lastStampPage in pageViews) order.add(lastStampPage)
        order.addAll(pageViews.keys.sortedDescending().filter { it != lastStampPage })
        for (page in order) {
            val v = pageViews[page] ?: continue
            if (v.removeLastPlacement()) {
                lastStampPage = page
                persistStampPlacements()
                return
            }
        }
        toast(getString(R.string.stamp_undo_empty))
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
        penBar.visibility = View.GONE
        stampBar.visibility = View.GONE
        selectionBar.visibility = View.GONE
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
        pageViews.clear()
        selectedPageView = null
        try {
            selectionBar.visibility = View.GONE
        } catch (_: Exception) {
        }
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
        val links: List<DocLink>,
        val text: PdfPageText?
    )

    companion object {
        const val EXTRA_NAME = "extra_name"
        const val EXTRA_LOCAL_PATH = "extra_local_path"
        const val EXTRA_RECORD_KEY = "extra_record_key"
        private const val PDF_RENDER_OVERSAMPLE = 1.6f
        private val FONT_ZOOM_LEVELS = intArrayOf(100, 130, 160, 190, 220, 250)
        private const val PREF_THEME = "doc_theme"
        private const val PREF_FONT = "doc_font_index"

        // v1.7: 펜 색·굵기 (PDF는 페이지 너비 대비 비율, HTML은 CSS px)
        private val PEN_COLORS = arrayOf("#1565C0", "#D32F2F", "#111111")
        private val PDF_PEN_WIDTHS = floatArrayOf(0.0028f, 0.0045f, 0.0080f)
        private val HTML_PEN_WIDTHS = floatArrayOf(2.5f, 4.0f, 6.5f)
        private val PEN_WIDTH_LABELS = arrayOf("가늘게", "보통", "굵게")
    }
}
