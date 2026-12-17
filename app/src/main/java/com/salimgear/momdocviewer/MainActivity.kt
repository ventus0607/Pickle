package com.salimgear.momdocviewer

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton

class MainActivity : AppCompatActivity() {

    private lateinit var btnOpenPdf: MaterialButton
    private lateinit var btnOpenHwpx: MaterialButton
    private lateinit var btnOpenAny: MaterialButton
    private lateinit var btnRecent: MaterialButton

    private val prefs by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }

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
        btnRecent = findViewById(R.id.btnRecent)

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
        btnRecent.setOnClickListener { reopenRecent() }

        // Allow opening a document straight from a VIEW/SEND intent aimed at the launcher.
        handleShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        val recentUri = prefs.getString(KEY_RECENT_URI, null)
        btnRecent.visibility = if (recentUri.isNullOrBlank()) View.GONE else View.VISIBLE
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
            if (mimeTypes == null) {
                type = "*/*"
            } else {
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes)
            }
        }
        try {
            pickerLauncher.launch(intent)
        } catch (_: Exception) {
            // Fall back to plain document picker
            pickerLauncher.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            })
        }
    }

    private fun reopenRecent() {
        val uriString = prefs.getString(KEY_RECENT_URI, null) ?: return
        try {
            openDocument(Uri.parse(uriString))
        } catch (_: Exception) {
            btnRecent.visibility = View.GONE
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
            // Nothing we can do beyond staying on the home screen.
        }
    }

    companion object {
        private const val PREFS_NAME = "momdoc"
        private const val KEY_RECENT_URI = "recent_uri"
    }
}
