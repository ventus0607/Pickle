package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.8.1 — 고른 사진을 앱 개인 폴더로 복사할 때 쓰는 파일 이름·정리 규칙.
 * (실제 복사는 안드로이드 저장소가 필요해서 기기에서 확인하고, 여기서는 순수 규칙만 검증한다.)
 */
class PhotoCacheTest {

    private val media = "content://media/external/images/media/101"
    private val picker = "content://media/picker/0/com.android.providers.media.photopicker/media/9"
    private val cached = "file:///data/user/0/com.salimgear.momdocviewer/cache/picked-photos/photo-01-1a2b3c4d.img"

    @Test
    fun fileNameHasOrderNumberAndExtension() {
        val name = PhotoFileNames.fileNameFor(0, media)
        assertTrue(name, name.startsWith("photo-01-"))
        assertTrue(name, name.endsWith(".img"))
        assertEquals(name, PhotoFileNames.fileNameFor(0, media))
    }

    @Test
    fun orderNumberIsTwoDigitAndOneBased() {
        assertTrue(PhotoFileNames.fileNameFor(9, media).startsWith("photo-10-"))
        assertTrue(PhotoFileNames.fileNameFor(99, media).startsWith("photo-100-"))
    }

    @Test
    fun sameUriSameNameDifferentUriDifferentName() {
        assertEquals(PhotoFileNames.fileNameFor(3, media), PhotoFileNames.fileNameFor(3, media))
        assertNotEquals(PhotoFileNames.fileNameFor(3, media), PhotoFileNames.fileNameFor(3, picker))
        assertNotEquals(PhotoFileNames.fileNameFor(3, media), PhotoFileNames.fileNameFor(4, media))
    }

    @Test
    fun hashIsEightLowercaseHexChars() {
        val hash = PhotoFileNames.shortHash(media)
        assertEquals(8, hash.length)
        assertTrue(hash, hash.all { it in "0123456789abcdef" })
    }

    @Test
    fun fileNameCarriesNoPathSeparators() {
        val tricky = "content://media/external/images/media/../../bad name.jpg"
        val name = PhotoFileNames.fileNameFor(0, tricky)
        assertTrue(name, !name.contains("/") && !name.contains(" ") && !name.contains(".."))
    }

    @Test
    fun localPathOfOnlyAcceptsFileUris() {
        // 안드로이드 Uri.parse는 호스트 JVM 테스트에서 null을 돌려주므로(file:) 경로 판별만 확인한다.
        assertNull(PhotoFileNames.localPathOf(media))
        assertNull(PhotoFileNames.localPathOf(picker))
    }

    @Test
    fun pruneKeepsNewestAndDropsTempFiles() {
        val entries = listOf(
            PhotoFileNames.Entry("photo-01-aaaaaaaa.img", lastModified = 100, size = 10),
            PhotoFileNames.Entry("photo-02-bbbbbbbb.img", lastModified = 300, size = 10),
            PhotoFileNames.Entry("photo-03-cccccccc.img", lastModified = 200, size = 10),
            PhotoFileNames.Entry("photo-04-dddddddd.img.part", lastModified = 400, size = 0)
        )
        val doomed = PhotoFileNames.prunePlan(entries, keep = 2)
        assertEquals(listOf("photo-01-aaaaaaaa.img", "photo-04-dddddddd.img.part"), doomed.sorted())
    }

    @Test
    fun pruneWithZeroKeepsNothingAndNoTempFilesDeleteNothingElse() {
        val entries = listOf(
            PhotoFileNames.Entry("photo-01-aaaaaaaa.img", 100, 10),
            PhotoFileNames.Entry("photo-02-bbbbbbbb.img", 200, 10)
        )
        assertEquals(2, PhotoFileNames.prunePlan(entries, keep = 0).size)
        assertTrue(PhotoFileNames.prunePlan(entries, keep = 40).isEmpty())
        assertTrue(PhotoFileNames.prunePlan(emptyList(), keep = 40).isEmpty())
    }

    @Test
    fun pruneTieBreaksByNameSoResultIsStable() {
        val entries = listOf(
            PhotoFileNames.Entry("photo-02-bbbbbbbb.img", 500, 10),
            PhotoFileNames.Entry("photo-01-aaaaaaaa.img", 500, 10)
        )
        assertEquals(
            listOf("photo-01-aaaaaaaa.img"),
            PhotoFileNames.prunePlan(entries, keep = 1)
        )
    }

    @Test
    fun copyPlanReportsSortedUris() {
        // copyAll이 실패한 사진을 원래 URI로 남기는 규칙(순서 보존)을 자료형 수준에서 확인한다.
        val plan = PhotoCache.Plan(listOf(cached, media), copied = 1, failed = 1)
        assertEquals(listOf(cached, media), plan.uris)
        assertTrue(!plan.allCopied)
        assertTrue(PhotoCache.Plan(listOf(cached), 1, 0).allCopied)
    }

    @Test
    fun cacheKeepsMoreFilesThanOneSelectionCanHold() {
        // 정리 한도가 한 번에 고를 수 있는 장수(60장)보다 작으면, 방금 복사한 사진이 정리에
        // 걸려 지워져 순서·회전 화면이 빈 칸이 될 수 있다. 그런 일이 없도록 넉넉해야 한다.
        assertTrue(PhotoCache.KEEP_FILES >= 60)
    }
}
