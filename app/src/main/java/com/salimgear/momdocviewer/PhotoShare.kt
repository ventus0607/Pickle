package com.salimgear.momdocviewer

import android.content.ClipData
import android.content.Intent
import android.net.Uri

/**
 * v1.8.1 — 사진 URI를 다음 화면으로 넘길 때 **읽기 권한까지 함께 넘기는** 도구.
 *
 * 사진 선택기(시스템 사진 선택기·갤러리 문서 선택기·MediaStore)가 주는 `content://` URI의
 * 읽기 권한은 결과 Intent에 실린 `FLAG_GRANT_READ_URI_PERMISSION` + `ClipData`로 전달된다.
 * v1.8에서는 `putStringArrayListExtra`로 **URI 문자열만** 다음 화면에 넘겨서, 권한이 화면을
 * 넘어가는 순간 끊기면 썸네일이 비고 `사진을 크게 불러오지 못했어요.` 토스트가 떴다.
 *
 * 그래서 (1) 고른 사진은 [PhotoCache]로 앱 개인 폴더에 먼저 복사해 두고, (2) 혹시 남아 있는
 * `content://` URI도 [putUris]로 ClipData + 권한 플래그를 함께 실어 보낸다. 두 겹으로 막는다.
 *
 * 판단 규칙([plan])은 안드로이드 클래스 없이 순수 Kotlin이라 [PhotoShareTest]에서 검증한다.
 */
object PhotoShare {

    const val CLIP_LABEL = "사진"

    /** 어떤 URI에 읽기 권한을 함께 넘겨야 하는지 계산한 결과. */
    data class Plan(
        /** 권한을 넘겨야 하는 `content://` URI들 (넘기는 순서 그대로). */
        val readGrantUris: List<String>,
        /** ClipData에 실을 URI들 — 읽기 권한이 필요한 것과 같다. */
        val clipUris: List<String>,
        /** Intent에 `FLAG_GRANT_READ_URI_PERMISSION`을 붙여야 하는지. */
        val forwardReadGrant: Boolean
    )

    /** [uris]를 다음 화면으로 넘길 때 무엇을 함께 실어야 하는지 계산한다. */
    fun plan(uris: List<String>): Plan {
        val content = uris.filter { isContentUri(it) }
        return Plan(
            readGrantUris = content,
            clipUris = content,
            forwardReadGrant = content.isNotEmpty()
        )
    }

    /** `content://` URI인지 (대소문자·앞뒤 공백을 견딘다). */
    fun isContentUri(uri: String): Boolean =
        uri.trim().startsWith("content://", ignoreCase = true)

    /** 앱이 직접 만든 로컬 파일 URI(`file://`)인지 — 권한을 넘길 필요가 없다. */
    fun isLocalFileUri(uri: String): Boolean =
        uri.trim().startsWith("file://", ignoreCase = true)

    /**
     * [intent]에 사진 목록을 실어 다음 화면으로 넘길 준비를 한다.
     * `content://` URI가 하나라도 있으면 ClipData와 읽기 권한 플래그를 함께 붙인다.
     */
    fun putUris(intent: Intent, extraName: String, uris: List<String>): Intent {
        intent.putStringArrayListExtra(extraName, ArrayList(uris))
        val plan = plan(uris)
        if (plan.forwardReadGrant) {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipOf(uris)?.let { intent.clipData = it }
        }
        return intent
    }

    /** [uris] 중 `content://` URI만 담은 ClipData (없으면 null). */
    fun clipOf(uris: List<String>): ClipData? {
        val content = plan(uris).clipUris
        if (content.isEmpty()) return null
        val clip = ClipData.newRawUri(CLIP_LABEL, Uri.parse(content.first()))
        for (uri in content.drop(1)) {
            clip.addItem(ClipData.Item(Uri.parse(uri)))
        }
        return clip
    }

    /**
     * 결과 Intent에서 고른 사진 URI들을 꺼낸다. 시스템 선택기는 ClipData(여러 장) 또는
     * data(한 장) 중 하나로 돌려주므로 둘 다 읽는다. 순서는 선택기가 준 순서 그대로다.
     */
    fun urisFrom(data: Intent?): List<String> {
        if (data == null) return emptyList()
        val out = ArrayList<String>()
        val clip = data.clipData
        if (clip != null && clip.itemCount > 0) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { out.add(it.toString()) }
            }
        } else {
            data.data?.let { out.add(it.toString()) }
        }
        return out.filter { it.isNotBlank() }
    }
}
