package com.salimgear.momdocviewer

import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton

class MainActivity : AppCompatActivity() {

    private lateinit var btnOpenPdf: MaterialButton
    private lateinit var btnOpenHwpx: MaterialButton
    private lateinit var btnOpenAny: MaterialButton
    private lateinit var recentSection: View
    private lateinit var recentList: LinearLayout

    private val store by lazy { RecentDocsStore(filesDir) }

    private val pickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val uri = result.data?.data ?: return@registerForActivityResult
            openDocument(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnOpenPdf = findViewById(R.id.btnOpenPdf)
        btnOpenHwpx = findViewById(R.id.btnOpenHwpx)
        btnOpenAny = findViewById(R.id.btnOpenAny)
        recentSection = findViewById(R.id.recentSection)
        recentList = findViewById(R.id.recentList)

        btnOpenPdf.setOnClickListener {
            openPicker(arrayOf("application/pdf"))
        }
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
                    "application/zip",
                    "application/octet-stream"
                )
            )
        }
        btnOpenAny.setOnClickListener { openPicker(null) }

        // Allow opening a document straight from a VIEW intent aimed at the launcher.
        handleShareIntent(intent)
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
    // 최근에 본 문서 목록 (⭐ 즐겨찾기는 맨 위에 고정)
    // ---------------------------------------------------------------------------------------

    private fun refreshRecentList() {
        val entries = try {
            store.list()
        } catch (_: Exception) {
            emptyList()
        }
        recentList.removeAllViews()
        if (entries.isEmpty()) {
            recentSection.visibility = View.GONE
            return
        }
        recentSection.visibility = View.VISIBLE

        val now = System.currentTimeMillis()
        val inflater = LayoutInflater.from(this)
        entries.forEachIndexed { index, entry ->
            if (index > 0) recentList.addView(makeDivider())
            val row = inflater.inflate(R.layout.item_recent, recentList, false)
            val tvBadge = row.findViewById<TextView>(R.id.tvBadge)
            val tvName = row.findViewById<TextView>(R.id.tvName)
            val tvMeta = row.findViewById<TextView>(R.id.tvMeta)
            val btnStar = row.findViewById<TextView>(R.id.btnStar)
            val btnDelete = row.findViewById<TextView>(R.id.btnDelete)

            tvBadge.text = entry.type
            styleBadge(tvBadge, entry.type)

            tvName.text = entry.name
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
            "HWPX" -> {
                bgRes = R.color.badge_hwpx_bg
                inkRes = R.color.badge_hwpx_ink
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
            .setMessage(getString(R.string.recent_delete_message, entry.name))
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

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        const val PREFS_NAME = "momdoc"
    }
}
