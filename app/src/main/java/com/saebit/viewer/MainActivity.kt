package com.saebit.viewer

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var btnOpenPdf: MaterialButton
    private lateinit var btnOpenHwpx: MaterialButton
    private lateinit var btnOpenAny: MaterialButton
    private lateinit var btnPhotosToPdf: View
    private lateinit var btnPdfTools: View
    private lateinit var btnChecklist: View
    private lateinit var btnCameraScan: View
    private lateinit var btnOcrHwpx: View
    private lateinit var recentSection: View
    private lateinit var recentList: LinearLayout
    private lateinit var etRecentSearch: EditText
    private lateinit var tvRecentEmpty: TextView
    private lateinit var btnLockToggle: MaterialButton
    private lateinit var brandBar: View
    private lateinit var btnKakaoQuick: MaterialButton
    private lateinit var btnProPlan: View
    private lateinit var tvProTitle: TextView
    private lateinit var tvProDesc: TextView
    private lateinit var tvProAction: TextView
    private lateinit var lockOverlay: View
    private lateinit var lock: AppLockController

    private val worker = Executors.newSingleThreadExecutor()
    private var recentEntries: List<RecentEntry> = emptyList()
    private var searchQuery: String = ""
    private var creatingPdf = false

    private val store by lazy { RecentDocsStore(filesDir) }

    private val pickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val uri = result.data?.data ?: return@registerForActivityResult
            openDocument(uri)
        }
    }

    // v1.8: 앱 안 사진 선택 화면(PhotoPickerActivity) → 사진 순서·회전 화면(PhotoOrderActivity)을
    // 거쳐 최종 선택·회전·보정 결과(EXTRA_URIS / EXTRA_TURNS / EXTRA_FILTER)가 돌아오면 PDF를 만든다.
    private val photoFlowLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        handlePhotoOrderResult(result.data ?: return@registerForActivityResult)
    }

    // v2.1.0: 카메라 연속 스캔(ScanCaptureActivity) → PDF면 보정/순서 화면, OCR이면 글자 추출 화면으로
    private val scanCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        val uris = data.getStringArrayListExtra(ScanCaptureActivity.EXTRA_URIS).orEmpty()
        if (uris.isEmpty()) return@registerForActivityResult
        val purpose = data.getStringExtra(ScanCaptureActivity.EXTRA_PURPOSE) ?: ScanCaptureActivity.PURPOSE_PDF
        if (purpose == ScanCaptureActivity.PURPOSE_OCR) {
            try {
                startActivity(OcrReviewActivity.intent(this, uris))
            } catch (_: Exception) {
                Toast.makeText(this, getString(R.string.recent_open_failed), Toast.LENGTH_LONG).show()
            }
        } else {
            launchOrder(uris, ScanFilter.DOCUMENT)
        }
    }

    // v2.1.0: 카메라 스캔 결과가 순서·보정 화면(PhotoOrderActivity)에서 바로 돌아오는 경우
    private val scanOrderLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        handlePhotoOrderResult(result.data ?: return@registerForActivityResult)
    }

    private fun handlePhotoOrderResult(data: Intent) {
        val uris = data.getStringArrayListExtra(PhotoOrderActivity.EXTRA_URIS).orEmpty()
        val turns = data.getIntArrayExtra(PhotoOrderActivity.EXTRA_TURNS) ?: IntArray(0)
        val filter = ScanFilter.fromName(data.getStringExtra(PhotoOrderActivity.EXTRA_FILTER))
        val items = uris.mapIndexed { i, u -> PhotoItem(u, turns.getOrElse(i) { 0 }) }
        if (items.isEmpty()) return
        createPdfFromPhotos(items, filter)
    }

    private fun launchOrder(uris: List<String>, filter: ScanFilter) {
        try {
            scanOrderLauncher.launch(PhotoOrderActivity.intent(this, uris, filter))
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.photos_pick_failed), Toast.LENGTH_LONG).show()
        }
    }

    private fun launchScanCapture(purpose: String) {
        try {
            scanCaptureLauncher.launch(ScanCaptureActivity.intent(this, purpose))
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.scan_camera_no_app), Toast.LENGTH_LONG).show()
        }
    }

    private fun launchPhotoPickerForOcr() {
        if (creatingPdf) return
        try {
            startActivity(PhotoPickerActivity.intent(this, PhotoPickerActivity.PURPOSE_OCR))
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.photos_pick_failed), Toast.LENGTH_LONG).show()
        }
    }

    private fun showOcrSourceDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.ocr_title)
            .setItems(
                arrayOf(
                    getString(R.string.ocr_camera_option),
                    getString(R.string.ocr_gallery_option)
                )
            ) { _, which ->
                if (which == 0) launchScanCapture(ScanCaptureActivity.PURPOSE_OCR)
                else launchPhotoPickerForOcr()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        // v2.2.1: 상태바·컷아웃·내비게이션 바·키보드 영역에 화면이 겹치지 않게 안전 여백
        AppInsets.apply(this)

        btnOpenPdf = findViewById(R.id.btnOpenPdf)
        btnOpenHwpx = findViewById(R.id.btnOpenHwpx)
        btnOpenAny = findViewById(R.id.btnOpenAny)
        btnPhotosToPdf = findViewById(R.id.btnPhotosToPdf)
        btnPdfTools = findViewById(R.id.btnPdfTools)
        btnChecklist = findViewById(R.id.btnChecklist)
        btnCameraScan = findViewById(R.id.btnCameraScan)
        btnOcrHwpx = findViewById(R.id.btnOcrHwpx)
        recentSection = findViewById(R.id.recentSection)
        recentList = findViewById(R.id.recentList)
        etRecentSearch = findViewById(R.id.etRecentSearch)
        tvRecentEmpty = findViewById(R.id.tvRecentEmpty)
        btnLockToggle = findViewById(R.id.btnLockToggle)
        brandBar = findViewById(R.id.brandBar)
        btnKakaoQuick = findViewById(R.id.btnKakaoQuick)
        btnProPlan = findViewById(R.id.btnProPlan)
        tvProTitle = findViewById(R.id.tvProTitle)
        tvProDesc = findViewById(R.id.tvProDesc)
        tvProAction = findViewById(R.id.tvProAction)
        lockOverlay = findViewById(R.id.lockOverlay)

        // v1.9.0: 새빛컨설팅 한 줄 브랜드 바 → 업무 안내 바텀시트, 옆 버튼 → 카카오톡 상담 바로 연결
        brandBar.setOnClickListener { showConsultingSheet() }
        btnKakaoQuick.setOnClickListener { openKakaoChat() }
        // v2.0.0: 기본 내장 면허 체크리스트 · PDF 합치기/페이지 빼기
        btnChecklist.setOnClickListener { openChecklist() }
        // v2.3.0: 고급 도구(문서 만들기·변환 타일 4종)는 새빛 뷰어 Pro 혜택 — 무료면 Pro 안내 시트
        btnPdfTools.setOnClickListener {
            ProGate.require(this, ProFeatures.PDF_TOOLS) { showPdfToolsModeDialog() }
        }
        btnProPlan.setOnClickListener { ProGate.open(this) }
        // v2.1.0: 카메라 연속 스캔 → PDF · 글자 추출(OCR) → 한글(.hwpx)
        btnCameraScan.setOnClickListener {
            ProGate.require(this, ProFeatures.SCAN_PDF) {
                launchScanCapture(ScanCaptureActivity.PURPOSE_PDF)
            }
        }
        btnOcrHwpx.setOnClickListener {
            ProGate.require(this, ProFeatures.OCR) { showOcrSourceDialog() }
        }

        // v1.7.2: 선택형 지문 잠금 — 첫 실행에 한 번만 묻고, 첫 화면 버튼으로 언제든 켜고 끈다.
        lock = AppLockController(this, lockOverlay) { updateLockToggle() }
        btnLockToggle.setOnClickListener { toggleLockFromHeader() }
        updateLockToggle()
        if (!lock.isPrompted()) showFirstRunLockDialog()

        btnOpenPdf.setOnClickListener { openPicker(arrayOf("application/pdf")) }
        btnOpenHwpx.setOnClickListener {
            openPicker(
                arrayOf(
                    "application/haansofthwp",
                    "application/x-hwp",
                    "application/vnd.hancom.hwp",
                    "application/vnd.hancom.hwpx",
                    "application/hwp+zip",
                    "application/hwpx",
                    "application/x-hwpx",
                    "application/haansofthwpx",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "application/vnd.ms-excel",
                    "text/csv",
                    "text/plain",
                    "application/zip",
                    "application/octet-stream"
                )
            )
        }
        btnOpenAny.setOnClickListener { openPicker(null) }
        btnPhotosToPdf.setOnClickListener {
            ProGate.require(this, ProFeatures.PHOTO_PDF) { launchPhotoPicker() }
        }

        etRecentSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString().orEmpty()
                renderRecentList()
            }

            override fun afterTextChanged(s: Editable?) {}
        })

        // Allow opening a document straight from a VIEW intent aimed at the launcher.
        handleShareIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        if (::lock.isInitialized && lock.isPrompted()) lock.onStart()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshRecentList()
        updateProBanner()
    }

    /** v2.3.0: Pro 배너 상태 — 결제/복원/체험 후 돌아오면 바로 ‘사용 중’으로 바뀐다 */
    private fun updateProBanner() {
        if (!::tvProTitle.isInitialized) return
        val pro = ProStore.entitlement(this).isPro()
        tvProTitle.setText(R.string.pro_banner_title)
        tvProDesc.setText(if (pro) R.string.pro_banner_active_desc else R.string.pro_banner_desc)
        tvProAction.setText(if (pro) R.string.pro_banner_active else R.string.pro_banner_action)
    }

    override fun onDestroy() {
        try {
            worker.shutdownNow()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
        if (uri != null) openDocument(uri)
    }

    private fun openPicker(mimeTypes: Array<String>?) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            if (mimeTypes != null) putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes)
        }
        try {
            pickerLauncher.launch(intent)
        } catch (_: Exception) {
            // Fall back to plain document picker
            pickerLauncher.launch(
                Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
            )
        }
    }

    private fun openDocument(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {
            // Not all URIs are persistable (e.g. share intents); keep going.
        }
        val intent = Intent(this, DocumentActivity::class.java).apply {
            data = uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.recent_open_failed), Toast.LENGTH_LONG).show()
        }
    }

    // ---------------------------------------------------------------------------------------
    // 🖼️ 사진 여러 장 → PDF 1개
    // ---------------------------------------------------------------------------------------

    private fun launchPhotoPicker() {
        if (creatingPdf) {
            Toast.makeText(this, getString(R.string.photos_busy), Toast.LENGTH_SHORT).show()
            return
        }
        // v1.8: 사진마다 돋보기로 먼저 확인한 뒤 고를 수 있는 앱 안 사진 선택 화면(MediaStore 격자).
        // 시스템 사진 선택기는 이 화면 안의 ‘기본 사진 선택기로 열기’ 버튼으로 대신할 수 있다.
        try {
            photoFlowLauncher.launch(Intent(this, PhotoPickerActivity::class.java))
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.photos_pick_failed), Toast.LENGTH_LONG).show()
        }
    }

    private fun createPdfFromPhotos(items: List<PhotoItem>, filter: ScanFilter = ScanFilter.ORIGINAL) {
        creatingPdf = true
        Toast.makeText(
            this,
            getString(R.string.photos_working, items.size),
            Toast.LENGTH_LONG
        ).show()
        worker.execute {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.KOREA).format(Date())
            val out = File(LocalFileCache.exportsDir(this), "사진-$stamp.pdf")
            // v1.8.1: 마지막 순간에도 content:// 로 남아 있는 사진이 있으면 앱 개인 폴더로 복사해
            // 두고 PDF를 만든다 (사진 선택기 읽기 권한이 끊겨 페이지가 빠지는 것을 막는다).
            val safeItems = try {
                val plan = PhotoCache.copyAll(this, items.map { it.uri })
                items.mapIndexed { index, item ->
                    item.copy(uri = plan.uris.getOrElse(index) { item.uri })
                }
            } catch (_: Throwable) {
                items
            }
            val result = try {
                ImagesToPdf.createFromItems(this, safeItems, out, filter = filter)
            } catch (_: Throwable) {
                ImagesToPdf.Result(null, 0, safeItems.size)
            }
            runOnUiThread {
                creatingPdf = false
                val file = result.file
                if (file == null || result.pages == 0) {
                    Toast.makeText(this, getString(R.string.photos_failed), Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                Toast.makeText(
                    this,
                    if (result.skipped > 0) {
                        getString(R.string.photos_done_skipped, result.pages, result.skipped)
                    } else {
                        getString(R.string.photos_done, result.pages)
                    },
                    Toast.LENGTH_LONG
                ).show()
                val intent = Intent(this, DocumentActivity::class.java).apply {
                    // Opened as a normal file so the viewer keeps its own copy in 최근 문서
                    // (공유·인쇄 also need that copy, and the cache export can be cleared).
                    data = Uri.fromFile(file)
                    putExtra(DocumentActivity.EXTRA_NAME, file.name)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    startActivity(intent)
                } catch (_: Exception) {
                    Toast.makeText(this, getString(R.string.recent_open_failed), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // 최근에 본 문서 목록 (⭐ 즐겨찾기는 맨 위에 고정) + 제목 검색
    // ---------------------------------------------------------------------------------------

    private fun refreshRecentList() {
        recentEntries = try {
            store.list()
        } catch (_: Exception) {
            emptyList()
        }
        renderRecentList()
    }

    private fun renderRecentList() {
        val entries = recentEntries
        recentList.removeAllViews()
        if (entries.isEmpty()) {
            recentSection.visibility = View.GONE
            return
        }
        recentSection.visibility = View.VISIBLE

        val query = searchQuery.trim()
        val filtered = if (query.isEmpty()) {
            entries
        } else {
            entries.filter { entry ->
                entry.name.contains(query, ignoreCase = true) ||
                    entry.displayName.contains(query, ignoreCase = true) ||
                    entry.type.contains(query, ignoreCase = true)
            }
        }

        if (filtered.isEmpty()) {
            tvRecentEmpty.visibility = View.VISIBLE
            tvRecentEmpty.text = getString(R.string.recent_search_empty, query)
            return
        }
        tvRecentEmpty.visibility = View.GONE

        val now = System.currentTimeMillis()
        val inflater = LayoutInflater.from(this)
        filtered.forEachIndexed { index, entry ->
            if (index > 0) recentList.addView(makeDivider())
            val row = inflater.inflate(R.layout.item_recent, recentList, false)
            val tvBadge = row.findViewById<TextView>(R.id.tvBadge)
            val tvName = row.findViewById<TextView>(R.id.tvName)
            val tvMeta = row.findViewById<TextView>(R.id.tvMeta)
            val btnStar = row.findViewById<TextView>(R.id.btnStar)
            val btnDelete = row.findViewById<TextView>(R.id.btnDelete)

            tvBadge.text = entry.type
            styleBadge(tvBadge, entry.type)

            tvName.text = entry.displayName.ifBlank { entry.name }
            val time = RecentFormat.formatTime(entry.openedAt, now)
            val size = RecentFormat.formatSize(entry.sizeBytes)
            tvMeta.text = if (size.isEmpty()) time else "$time · $size"

            btnStar.text = if (entry.favorite) "★" else "☆"
            btnStar.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (entry.favorite) R.color.star_on else R.color.star_off
                )
            )
            btnStar.contentDescription = getString(
                if (entry.favorite) R.string.recent_fav_remove_desc else R.string.recent_fav_add_desc
            )
            btnStar.setOnClickListener { toggleFavorite(entry) }

            row.setOnClickListener { openRecent(entry) }
            row.setOnLongClickListener {
                confirmRemove(entry)
                true
            }
            btnDelete.setOnClickListener { confirmRemove(entry) }

            recentList.addView(row)
        }
    }

    private fun styleBadge(badge: TextView, type: String) {
        val bgRes: Int
        val inkRes: Int
        when (type.uppercase()) {
            "PDF" -> {
                bgRes = R.color.badge_pdf_bg
                inkRes = R.color.badge_pdf_ink
            }
            "HWPX", "DOCX" -> {
                bgRes = R.color.badge_hwpx_bg
                inkRes = R.color.badge_hwpx_ink
            }
            "XLSX", "XLS", "CSV" -> {
                bgRes = R.color.badge_xls_bg
                inkRes = R.color.badge_xls_ink
            }
            "TXT" -> {
                bgRes = R.color.badge_txt_bg
                inkRes = R.color.badge_txt_ink
            }
            else -> {
                bgRes = R.color.badge_hwp_bg
                inkRes = R.color.badge_hwp_ink
            }
        }
        badge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, bgRes))
        badge.setTextColor(ContextCompat.getColor(this, inkRes))
    }

    private fun makeDivider(): View = View(this).apply {
        setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.border_light))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1)
        ).apply {
            leftMargin = dp(10)
            rightMargin = dp(10)
        }
    }

    private fun toggleFavorite(entry: RecentEntry) {
        try {
            store.setFavorite(entry.uri, !entry.favorite)
        } catch (_: Exception) {
        }
        refreshRecentList()
    }

    private fun confirmRemove(entry: RecentEntry) {
        AlertDialog.Builder(this)
            .setTitle(R.string.recent_delete_title)
            .setMessage(getString(R.string.recent_delete_message, entry.displayName.ifBlank { entry.name }))
            .setPositiveButton(R.string.recent_delete_confirm) { _, _ ->
                try {
                    store.remove(entry.uri)
                } catch (_: Exception) {
                }
                refreshRecentList()
            }
            .setNegativeButton(R.string.recent_delete_cancel, null)
            .show()
    }

    private fun openRecent(entry: RecentEntry) {
        val local = try {
            store.localFile(entry)
        } catch (_: Exception) {
            null
        }
        val intent = Intent(this, DocumentActivity::class.java).apply {
            data = Uri.parse(entry.uri)
            putExtra(DocumentActivity.EXTRA_NAME, entry.name)
            if (local != null) putExtra(DocumentActivity.EXTRA_LOCAL_PATH, local.absolutePath)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.recent_open_failed), Toast.LENGTH_LONG).show()
        }
    }

    // ---------------------------------------------------------------------------------------
    // v1.7.2: 선택형 지문 잠금 (첫 실행 1회 질문 · 첫 화면 버튼으로 켜고 끄기)
    // ---------------------------------------------------------------------------------------

    private fun showFirstRunLockDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.lock_first_title)
            .setMessage(R.string.lock_first_body)
            .setPositiveButton(R.string.lock_first_enable) { _, _ ->
                if (!lock.deviceSecure()) {
                    lock.markFirstPrompt(false)
                    updateLockToggle()
                    Toast.makeText(this, getString(R.string.lock_need_device_lock), Toast.LENGTH_LONG).show()
                } else {
                    lock.markFirstPrompt(true)
                    updateLockToggle()
                    Toast.makeText(this, getString(R.string.lock_enabled_toast), Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(R.string.lock_first_skip) { _, _ ->
                lock.markFirstPrompt(false)
                updateLockToggle()
            }
            .setCancelable(false)
            .show()
    }

    private fun updateLockToggle() {
        if (!::btnLockToggle.isInitialized || !::lock.isInitialized) return
        val on = lock.isEnabled()
        btnLockToggle.text = getString(if (on) R.string.lock_toggle_on else R.string.lock_toggle_off)
        btnLockToggle.setTextColor(ContextCompat.getColor(this, if (on) R.color.white else R.color.primary))
        btnLockToggle.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, if (on) R.color.primary else R.color.primary_light)
        )
    }

    private fun toggleLockFromHeader() {
        if (lock.isEnabled()) {
            // 끄기 전에 본인 확인을 한 번 한다.
            Toast.makeText(this, getString(R.string.lock_auth_to_disable), Toast.LENGTH_SHORT).show()
            lock.authenticate {
                lock.setEnabled(false)
                updateLockToggle()
                Toast.makeText(this, getString(R.string.lock_disabled_toast), Toast.LENGTH_SHORT).show()
            }
        } else {
            if (!lock.deviceSecure()) {
                Toast.makeText(this, getString(R.string.lock_need_device_lock), Toast.LENGTH_LONG).show()
                return
            }
            lock.markFirstPrompt(true)
            updateLockToggle()
            Toast.makeText(this, getString(R.string.lock_enabled_toast), Toast.LENGTH_LONG).show()
        }
    }

    // ---------------------------------------------------------------------------------------
    // v1.9.0: 새빛컨설팅 업무 안내 · 카카오톡 상담 · 대표전화
    // ---------------------------------------------------------------------------------------

    private fun showConsultingSheet() {
        val view = LayoutInflater.from(this).inflate(R.layout.view_consulting_sheet, null)
        val dialog = BottomSheetDialog(this)
        dialog.setContentView(view)
        view.findViewById<View>(R.id.btnConsultKakao).setOnClickListener {
            dialog.dismiss()
            openKakaoChat()
        }
        view.findViewById<View>(R.id.btnConsultPhone).setOnClickListener {
            dialog.dismiss()
            openConsultPhone()
        }
        view.findViewById<View>(R.id.btnConsultChecklist).setOnClickListener {
            dialog.dismiss()
            openChecklist()
        }
        view.findViewById<View>(R.id.btnConsultBlog).setOnClickListener {
            dialog.dismiss()
            openBlog()
        }
        view.findViewById<View>(R.id.btnConsultClose).setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    // ---------------------------------------------------------------------------------------
    // v2.0.0: 공사업 면허 체크리스트 기본 문서 · 새빛노트 블로그 · PDF 합치기/페이지 빼기
    // ---------------------------------------------------------------------------------------

    private fun openChecklist() {
        worker.execute {
            val file = ChecklistDoc.ensureCopy(applicationContext)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (file == null) {
                    Toast.makeText(this, getString(R.string.checklist_open_failed), Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                try {
                    startActivity(ChecklistDoc.viewIntent(this, file))
                } catch (_: Exception) {
                    Toast.makeText(this, getString(R.string.checklist_open_failed), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun openBlog() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ConsultingInfo.BLOG_URL)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, getString(R.string.no_browser), Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.link_open_error), Toast.LENGTH_LONG).show()
        }
    }

    private fun showPdfToolsModeDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.pdf_tools_mode_title)
            .setItems(
                arrayOf(
                    getString(R.string.pdf_tools_mode_merge),
                    getString(R.string.pdf_tools_mode_extract)
                )
            ) { _, which ->
                val mode = if (which == 0) PdfToolsActivity.MODE_MERGE else PdfToolsActivity.MODE_EXTRACT
                try {
                    startActivity(
                        Intent(this, PdfToolsActivity::class.java)
                            .putExtra(PdfToolsActivity.EXTRA_MODE, mode)
                    )
                } catch (_: Exception) {
                    Toast.makeText(this, getString(R.string.recent_open_failed), Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun openKakaoChat() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ConsultingInfo.KAKAO_CHAT_URL)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, getString(R.string.no_browser), Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.link_open_error), Toast.LENGTH_LONG).show()
        }
    }

    private fun openConsultPhone() {
        // 전화 앱의 다이얼 화면을 번호가 채워진 채로 연다 (바로 발신하지 않는다).
        try {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse(ConsultingInfo.PHONE_DIAL_URI)))
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ConsultingInfo.PHONE_DIAL_URI)))
            } catch (_: Exception) {
                Toast.makeText(this, getString(R.string.consult_phone_no_app), Toast.LENGTH_LONG).show()
            }
        } catch (_: Exception) {
            Toast.makeText(this, getString(R.string.consult_phone_no_app), Toast.LENGTH_LONG).show()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        const val PREFS_NAME = "momdoc"
        const val MAX_PHOTOS = 60
    }
}
