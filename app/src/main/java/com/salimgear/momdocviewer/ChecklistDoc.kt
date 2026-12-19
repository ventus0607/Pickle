package com.salimgear.momdocviewer

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * v2.0.0 — 앱에 기본 내장된 `새빛컨설팅_공사업면허_체크리스트.pdf`.
 *
 * `assets/새빛컨설팅_공사업면허_체크리스트.pdf` 를 꺼내 앱 개인 폴더(`filesDir/checklist/`)에
 * 복사한 뒤 문서 뷰어([DocumentActivity])로 연다. 매번 덮어써서 앱을 업데이트하면 최신
 * 체크리스트로 열린다.
 */
object ChecklistDoc {
    const val ASSET_NAME = "새빛컨설팅_공사업면허_체크리스트.pdf"

    /** 한글 파일 이름을 읽지 못하는 기기를 위한 같은 내용의 ASCII 이름 사본. */
    const val FALLBACK_ASSET_NAME = "saebit_license_checklist.pdf"
    const val DISPLAY_NAME = "새빛컨설팅_공사업면허_체크리스트.pdf"

    /** 최근 목록·펜 메모가 다른 사본과 섞이지 않도록 쓰는 고정 기록 키. */
    const val RECORD_KEY = "asset:saebit-license-checklist"

    /** Copies the bundled PDF into `filesDir/checklist/` and returns that file (null on failure). */
    fun ensureCopy(context: Context): File? {
        return try {
            val dir = File(context.filesDir, "checklist").apply { mkdirs() }
            val target = File(dir, DISPLAY_NAME)
            val tmp = File(dir, "checklist.tmp")
            val stream = try {
                context.assets.open(ASSET_NAME)
            } catch (_: Throwable) {
                context.assets.open(FALLBACK_ASSET_NAME)
            }
            stream.use { input ->
                tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            if (target.isFile && target.length() > 0L) target else null
        } catch (_: Throwable) {
            null
        }
    }

    /** Intent that opens the bundled checklist in the viewer with its proper name and key. */
    fun viewIntent(context: Context, file: File): android.content.Intent =
        android.content.Intent(context, DocumentActivity::class.java).apply {
            data = Uri.fromFile(file)
            putExtra(DocumentActivity.EXTRA_NAME, ASSET_NAME)
            putExtra(DocumentActivity.EXTRA_RECORD_KEY, RECORD_KEY)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
}
