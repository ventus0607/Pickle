package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.8.1 — 사진 선택 화면 → 순서·회전 화면 → 첫 화면으로 사진 URI를 넘길 때 **읽기 권한
 * (ClipData + FLAG_GRANT_READ_URI_PERMISSION)** 을 함께 넘기는지, 그리고 사진을 앱 개인 폴더
 * 복사본(`file://`)으로 바꿔 넘기는 흐름이 순서를 보존하는지 검증한다.
 */
class PhotoShareTest {

    private val media1 = "content://media/external/images/media/101"
    private val media2 = "content://media/external/images/media/102"
    private val picker = "content://media/picker/0/com.android.providers.media.photopicker/media/9"
    private val cached1 = "file:///data/user/0/com.salimgear.momdocviewer/cache/picked-photos/photo-01-1a2b3c4d.img"
    private val cached2 = "file:///data/user/0/com.salimgear.momdocviewer/cache/picked-photos/photo-02-5e6f7a8b.img"

    @Test
    fun contentUrisGetReadGrantAndClipData() {
        val plan = PhotoShare.plan(listOf(media1, media2))
        assertTrue(plan.forwardReadGrant)
        assertEquals(listOf(media1, media2), plan.readGrantUris)
        assertEquals(listOf(media1, media2), plan.clipUris)
    }

    @Test
    fun photoPickerUrisAlsoGetReadGrant() {
        val plan = PhotoShare.plan(listOf(picker))
        assertTrue(plan.forwardReadGrant)
        assertEquals(listOf(picker), plan.clipUris)
    }

    @Test
    fun localCachedCopiesNeedNoGrant() {
        // v1.8.1의 핵심: 앱이 복사해 둔 사진은 권한 없이 읽히므로 플래그를 붙이지 않는다.
        val plan = PhotoShare.plan(listOf(cached1, cached2))
        assertFalse(plan.forwardReadGrant)
        assertTrue(plan.clipUris.isEmpty())
        assertTrue(plan.readGrantUris.isEmpty())
    }

    @Test
    fun mixedListOnlyForwardsTheContentUris() {
        val plan = PhotoShare.plan(listOf(cached1, media2))
        assertTrue(plan.forwardReadGrant)
        assertEquals(listOf(media2), plan.clipUris)
        assertEquals(listOf(media2), plan.readGrantUris)
    }

    @Test
    fun blankListForwardsNothing() {
        val plan = PhotoShare.plan(emptyList())
        assertFalse(plan.forwardReadGrant)
        assertTrue(plan.clipUris.isEmpty())
    }

    @Test
    fun schemeCheckToleratesCaseAndSpaces() {
        assertTrue(PhotoShare.isContentUri("  CONTENT://media/external/images/media/5 "))
        assertFalse(PhotoShare.isContentUri(cached1))
        assertTrue(PhotoShare.isLocalFileUri(" FILE:///data/x.img "))
        assertFalse(PhotoShare.isLocalFileUri(media1))
    }

    @Test
    fun pickerToOrderToMainKeepsOrderAndTurns() {
        // 사진 선택 화면이 고른 순서(사진 2 → 사진 1)와 순서·회전 화면에서 돌린 각도가
        // 첫 화면까지 그대로 도착하는지 — 순서가 PDF 페이지 순서이므로 중요하다.
        val picked = listOf(media2, media1)
        val plan = PhotoShare.plan(picked)
        assertEquals(listOf(media2, media1), plan.clipUris)

        // 선택 → 순서·회전: 복사본으로 갈아끼워도 순서는 그대로
        val state = PhotoOrderState(listOf(PhotoItem(media2), PhotoItem(media1)))
        assertTrue(state.replaceUris(listOf(cached2, cached1)))
        assertTrue(state.rotate(0))
        val forwarded = state.items()
        assertEquals(listOf(cached2, cached1), forwarded.map { it.uri })
        assertEquals(listOf(1, 0), forwarded.map { it.normalizedTurns })

        // 순서·회전 → 첫 화면: 넘길 때 복사본이라 권한 플래그가 필요 없다
        val back = PhotoShare.plan(forwarded.map { it.uri })
        assertFalse(back.forwardReadGrant)
    }

    @Test
    fun replaceUrisRefusesDifferentCount() {
        val state = PhotoOrderState(listOf(PhotoItem(media1), PhotoItem(media2)))
        assertFalse(state.replaceUris(listOf(cached1)))
        assertEquals(listOf(media1, media2), state.items().map { it.uri })
    }

    @Test
    fun replaceUrisKeepsRotation() {
        val state = PhotoOrderState(listOf(PhotoItem(media1, 2), PhotoItem(media2, 3)))
        assertTrue(state.replaceUris(listOf(cached1, cached2)))
        assertEquals(listOf(2, 3), state.items().map { it.normalizedTurns })
    }
}
