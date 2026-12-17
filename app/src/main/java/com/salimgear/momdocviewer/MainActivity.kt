package com.salimgear.momdocviewer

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
    private lateinit var btnPhotosToPdf: MaterialButton
    private lateinit var recentSection: View
    private lateinit var recentList: LinearLayout
    private lateinit var etRecentSearch: EditText
    private lateinit var tvRecentEmpty: TextView
    private lateinit var btnLockToggle: MaterialButton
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

    // v1.7.2: 사진 여러 장 — Android 사진 선택기(체크박스 다중 선택으로 바로 열림)
    private val photoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS)
    ) { uris ->
        onPhotosPicked(uris.orEmpty().filterNotNull())
    }

    // 사진 선택기를 지원하지 않는 기기: 갤러리 다중 선택(ACTION_GET_CONTENT + EXTRA_ALLOW_MULTIPLE)
    private val legacyPhotoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        val picked = ArrayList<Uri>()
        val clip = data.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { picked.add(it) }
            }
        } else {
            data.data?.let { picked.add(it) }
        }
        onPhotosPicked(picked)
    }

    // v1.7.2: 고른 사진의 순서·90도 회전을 정하는 미리보기 화면에서 돌아온 결과
    private val photoOrderLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        val uris = data.getStringArrayListExtra(PhotoOrderActivity.EXTRA_URIS).orEmpty()
        val turns = data.getIntArrayExtra(PhotoOrderActivity.EXTRA_TURNS) ?: IntArray(0)
        val items = uris.mapIndexed { i, u -> PhotoItem(u, turns.getOrElse(i) { 0 }) }
        if (items.isEmpty()) return@registerForActivityResult
        createPdfFromPhotos(items)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnOpenPdf = findViewById(R.id.btnOpenPdf)
        btnOpenHwpx = findViewById(R.id.btnOpenHwpx)
        btnOpenAny = findViewById(R.id.btnOpenAny)
        btnPhotosToPdf = findViewById(R.id.btnPhotosToPdf)
        recentSection = findViewById(R.id.recentSection)
        recentList = findViewById(R.id.recentList)
        etRecentSearch = findViewById(R.id.etRecentSearch)
        tvRecentEmpty = findViewById(R.id.tvRecentEmpty)
        btnLockToggle = findViewById(R.id.btnLockToggle)
        lockOverlay = findViewById(R.id.lockOverlay)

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
        btnPhotosToPdf.setOnClickListener { launchPhotoPicker() }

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
        // v1.7.2: 예전에는 문서 선택기(OpenMultipleDocuments)라 길게 눌러야 다중 선택이 됐다.
        // 이제는 사진 선택기(PickMultipleVisualMedia)를 바로 띄워 체크박스로 여러 장을 고른다.
        val photoPickerAvailable = try {
            ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(this)
        } catch (_: Throwable) {
            false
        }
        if (photoPickerAvailable) {
            try {
                photoPickerLauncher.launch(
                    androidx.activity.result.PickVisualMediaRequest(
                        ActivityResultContracts.PickVisualMedia.ImageOnly
                    )
                )
                return
            } catch (_: Throwable) {
                // 아래 갤러리 다중 선택으로 대체
            }
        }
        launchLegacyMultiPhotoPicker()
    }

    private fun launchLegacyMultiPhotoPicker() {
        try {
            legacyPhotoPickerLauncher.launch(
                Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
            )
        } catch (_: Exception) {
            try {
                legacyPhotoPickerLauncher.launch(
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

    private fun onPhotosPicked(picked: List<Uri>) {
        if (picked.isEmpty()) {
            Toast.makeText(this, getString(R.string.photos_none), Toast.LENGTH_LONG).show()
            return
        }
        for (uri in picked) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
                // 사진 선택기 URI는 일회성 권한인 경우가 많다 — 이 프로세스 안에서는 계속 읽힌다.
            }
        }
        try {
            photoOrderLauncher.launch(PhotoOrderActivity.intent(this, picked.map { it.toString() }))
        } catch (_: Exception) {
            createPdfFromPhotos(picked.map { PhotoItem(it.toString()) })
        }
    }

    private fun createPdfFromPhotos(items: List<PhotoItem>) {
        creatingPdf = true
        Toast.makeText(
            this,
            getString(R.string.photos_working, items.size),
            Toast.LENGTH_LONG
        ).show()
        worker.execute {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.KOREA).format(Date())
            val out = File(LocalFileCache.exportsDir(this), "사진-$stamp.pdf")
            val result = try {
                ImagesToPdf.createFromItems(this, items, out)
            } catch (_: Throwable) {
                ImagesToPdf.Result(null, 0, items.size)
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
                    getString(R.string.photos_done, result.pages),
                    Toast.LENGTH_SHORT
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

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        const val PREFS_NAME = "momdoc"
        const val MAX_PHOTOS = 60
    }
}
