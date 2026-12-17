package com.salimgear.momdocviewer

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * v1.8.1 — 고른 사진을 앱 개인 폴더(`cacheDir/picked-photos`)로 **먼저 복사해 두는** 도구.
 *
 * v1.8은 사진 선택 화면이 받은 `content://` URI를 순서·회전 화면과 PDF 만들기 단계까지 그대로
 * 넘겼다. 그런데 사진 선택기가 주는 읽기 권한은 화면을 넘어가거나 프로세스가 잠깐 쉬면 끊길 수
 * 있어(Android 13·14 사진 선택기, 일부 제조사 갤러리, scoped storage), 순서·회전 화면의 썸네일이
 * 비고 돋보기에서 `사진을 크게 불러오지 못했어요.` 토스트가 떴다.
 *
 * 그래서 권한이 살아 있는 [PhotoPickerActivity]에서 고른 사진을 곧바로 복사하고, 이후 단계
 * (순서·회전·돋보기·PDF)는 **복사본(`file://`)** 만 읽는다. 복사에 실패한 사진은 원래 URI를
 * 그대로 넘겨 예전처럼 다시 시도한다([Plan]).
 *
 * 파일 이름 규칙과 정리 규칙은 안드로이드 클래스 없이 순수 Kotlin([PhotoFileNames])이라
 * [PhotoCacheTest]에서 검증한다.
 */
object PhotoCache {

    const val DIR_NAME = "picked-photos"

    /**
     * 캐시에 남겨 두는 최대 장수 — 넘으면 오래된 복사본부터 지운다.
     * 한 번에 고를 수 있는 최대 장수(60장)보다 넉넉히 커야 한다. 그래야 이번에 복사한 사진이
     * 정리에 걸려 지워지는 일이 없다.
     */
    const val KEEP_FILES = 160

    /** [copyAll] 결과: 다음 화면으로 넘길 URI 목록(순서 그대로)과 성공·실패 수. */
    data class Plan(val uris: List<String>, val copied: Int, val failed: Int) {
        val allCopied: Boolean get() = failed == 0
    }

    fun dir(context: Context): File = File(context.cacheDir, DIR_NAME).apply { mkdirs() }

    /**
     * [uris]를 [dir]로 복사하고 **같은 순서의** `file://` URI 목록을 돌려준다.
     * 이미 앱 개인 폴더에 있는 파일은 그대로 재사용하고, 읽지 못한 사진은 원래 URI를 남긴다.
     */
    fun copyAll(
        context: Context,
        uris: List<String>,
        dir: File = dir(context)
    ): Plan {
        // 정리는 **복사 전에만** 한다 — 복사한 사진을 곧바로 지워 버리지 않도록.
        prune(dir)
        val out = ArrayList<String>(uris.size)
        var copied = 0
        var failed = 0
        uris.forEachIndexed { index, uri ->
            val local = copyOne(context, uri, dir, index)
            if (local != null) {
                out.add(local)
                if (local != uri) copied++
            } else {
                out.add(uri)
                failed++
            }
        }
        return Plan(out, copied, failed)
    }

    /** 한 장을 복사한다. 이미 우리 복사본이면 그 URI를, 실패하면 null을 돌려준다. */
    private fun copyOne(context: Context, uri: String, dir: File, index: Int): String? {
        PhotoFileNames.localPathOf(uri)?.let { path ->
            val existing = File(path)
            if (existing.isFile && existing.length() > 0L) return uri
        }
        val target = File(dir, PhotoFileNames.fileNameFor(index, uri))
        val temp = File(dir, target.name + PhotoFileNames.PART_SUFFIX)
        return try {
            val input = context.contentResolver.openInputStream(Uri.parse(uri)) ?: return null
            input.use { source ->
                FileOutputStream(temp).use { sink -> source.copyTo(sink, BUFFER_BYTES) }
            }
            if (temp.length() <= 0L) {
                temp.delete()
                return null
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.delete()
                return null
            }
            Uri.fromFile(target).toString()
        } catch (_: Throwable) {
            // 권한이 없거나 사진이 사라진 경우 — 원래 URI로 계속 시도한다.
            try {
                temp.delete()
            } catch (_: Exception) {
            }
            null
        }
    }

    /** 복사본이 [keep]장을 넘으면 오래된 것부터 지운다. */
    fun prune(dir: File, keep: Int = KEEP_FILES) {
        val entries = try {
            dir.listFiles()?.map {
                PhotoFileNames.Entry(it.name, it.lastModified(), it.length())
            }.orEmpty()
        } catch (_: Exception) {
            return
        }
        for (name in PhotoFileNames.prunePlan(entries, keep)) {
            try {
                File(dir, name).delete()
            } catch (_: Exception) {
            }
        }
    }

    private const val BUFFER_BYTES = 64 * 1024
}

/**
 * 복사본 파일 이름과 정리 규칙 (순수 Kotlin).
 *
 * 이름은 `photo-<번호>-<URI 해시>.img` 모양이다. 번호는 고른 순서(1부터), 해시는 URI의
 * SHA-1 앞 8자리라서 같은 사진을 다시 고르면 같은 이름으로 덮어쓰고, 다른 사진은 절대
 * 부딪히지 않는다. 확장자는 내용으로 판별하므로(`BitmapFactory`는 파일 머리를 보고 읽는다)
 * `.img` 하나로 둔다.
 */
object PhotoFileNames {

    const val PART_SUFFIX = ".part"

    data class Entry(val name: String, val lastModified: Long, val size: Long)

    /** `file://` URI의 로컬 경로 (다른 스킴이면 null). */
    fun localPathOf(uri: String): String? {
        val trimmed = uri.trim()
        if (!trimmed.startsWith("file:", ignoreCase = true)) return null
        return try {
            Uri.parse(trimmed).path
        } catch (_: Exception) {
            null
        }
    }

    /** 복사본 파일 이름 — `photo-01-1a2b3c4d.img`. */
    fun fileNameFor(index: Int, uri: String): String =
        "photo-" + (index + 1).toString().padStart(2, '0') + "-" + shortHash(uri) + ".img"

    /** URI의 SHA-1 앞 8자리(16진수 소문자). 같은 URI면 항상 같은 값. */
    fun shortHash(uri: String): String = try {
        val digest = MessageDigest.getInstance("SHA-1").digest(uri.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(8)
        for (byte in digest) {
            hex.append(HEX[(byte.toInt() shr 4) and 0x0F])
            hex.append(HEX[byte.toInt() and 0x0F])
            if (hex.length >= 8) break
        }
        hex.toString()
    } catch (_: Exception) {
        // SHA-1이 없는 환경(이론상)에서도 이름이 겹치지 않게 URI 자체를 접어 쓴다.
        (uri.hashCode().toLong() and 0xFFFFFFFFL).toString(16).padStart(8, '0').take(8)
    }

    /**
     * 지울 파일 이름 목록 — 최신 [keep]장만 남기고 나머지를 돌려준다.
     * `.part`(복사 중 끊긴 임시 파일)는 항상 지운다.
     */
    fun prunePlan(entries: List<Entry>, keep: Int): List<String> {
        val doomed = ArrayList<String>()
        val kept = ArrayList<Entry>()
        for (entry in entries) {
            if (entry.name.endsWith(PART_SUFFIX, ignoreCase = true)) {
                doomed.add(entry.name)
            } else {
                kept.add(entry)
            }
        }
        val sorted = kept.sortedWith(
            compareByDescending<Entry> { it.lastModified }.thenByDescending { it.name }
        )
        val limit = keep.coerceAtLeast(0)
        for ((position, entry) in sorted.withIndex()) {
            if (position >= limit) doomed.add(entry.name)
        }
        return doomed
    }

    private val HEX = "0123456789abcdef".toCharArray()
}
