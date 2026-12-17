package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

class RecentDocsStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun newStore(max: Int = RecentDocsStore.MAX_ENTRIES) = RecentDocsStore(tmp.root, max)

    private fun copyOf(text: String): () -> InputStream? =
        { ByteArrayInputStream(text.toByteArray(Charsets.UTF_8)) }

    private fun docsDir(): File = File(tmp.root, RecentDocsStore.DIR_NAME + "/" + RecentDocsStore.COPIES_DIR)

    @Test
    fun recordAddsEntriesNewestFirstWithMetadata() {
        val store = newStore()
        store.record("content://a", "a.pdf", "PDF", openedAt = 1000L, openCopySource = copyOf("aaa"))
        store.record("content://b", "b.hwp", "HWP", openedAt = 3000L, openCopySource = copyOf("bbbb"))
        store.record("content://c", "c.hwpx", "HWPX", openedAt = 2000L, openCopySource = copyOf("cc"))

        val list = store.list()
        assertEquals(listOf("b.hwp", "c.hwpx", "a.pdf"), list.map { it.name })
        assertEquals(listOf("HWP", "HWPX", "PDF"), list.map { it.type })
        val first = list.first()
        assertEquals(4L, first.sizeBytes)
        assertFalse(first.favorite)
        val copy = store.localFile(first)
        assertNotNull(copy)
        assertEquals("bbbb", copy!!.readText())
    }

    @Test
    fun sameUriMovesToTopWithoutDuplicating() {
        val store = newStore()
        store.record("content://a", "a.pdf", "PDF", openedAt = 1000L, openCopySource = copyOf("one"))
        store.record("content://b", "b.pdf", "PDF", openedAt = 2000L, openCopySource = copyOf("two"))
        store.record("content://a", "a.pdf", "PDF", openedAt = 3000L, openCopySource = copyOf("updated"))

        val list = store.list()
        assertEquals(2, list.size)
        assertEquals(listOf("a.pdf", "b.pdf"), list.map { it.name })
        assertEquals(3000L, list[0].openedAt)
        assertEquals(7L, list[0].sizeBytes)
        assertEquals("updated", store.localFile(list[0])!!.readText())
    }

    @Test
    fun sameFileUnderFreshUriDeduplicatesAndKeepsFavorite() {
        val store = newStore()
        store.record("content://kakao/1", "안내문.pdf", "PDF", openedAt = 1000L, openCopySource = copyOf("12345"))
        assertTrue(store.setFavorite("content://kakao/1", true))

        // KakaoTalk delivers the same attachment again under a new temporary URI.
        store.record("content://kakao/2", "안내문.pdf", "PDF", openedAt = 2000L, openCopySource = copyOf("12345"))

        val list = store.list()
        assertEquals(1, list.size)
        assertEquals("content://kakao/2", list[0].uri)
        assertEquals(2000L, list[0].openedAt)
        assertTrue(list[0].favorite)
        assertNotNull(store.localFile(list[0]))
        // Only the new copy remains; the old one is swept.
        assertEquals(1, docsDir().listFiles()!!.count { it.isFile })
    }

    @Test
    fun keepsAtMostMaxEntriesAndDeletesDroppedCopies() {
        val store = newStore()
        for (i in 0 until 25) {
            store.record(
                "content://doc/$i",
                "문서$i.pdf",
                "PDF",
                openedAt = 1000L + i,
                openCopySource = copyOf("data-$i")
            )
        }
        val list = store.list()
        assertEquals(RecentDocsStore.MAX_ENTRIES, list.size)
        assertEquals("문서24.pdf", list.first().name)
        assertEquals("문서5.pdf", list.last().name)
        val files = docsDir().listFiles()!!.filter { it.isFile }
        assertEquals(RecentDocsStore.MAX_ENTRIES, files.size)
        val contents = files.map { it.readText() }.toSet()
        assertFalse(contents.contains("data-0"))
        assertFalse(contents.contains("data-4"))
        assertTrue(contents.contains("data-5"))
        assertTrue(contents.contains("data-24"))
    }

    @Test
    fun favoriteStaysPinnedAboveNewerDocuments() {
        val store = newStore()
        store.record("content://a", "a.pdf", "PDF", openedAt = 1000L, openCopySource = copyOf("a"))
        store.record("content://b", "b.pdf", "PDF", openedAt = 2000L, openCopySource = copyOf("b"))
        assertTrue(store.setFavorite("content://a", true))
        assertEquals(listOf("a.pdf", "b.pdf"), store.list().map { it.name })

        store.record("content://c", "c.pdf", "PDF", openedAt = 3000L, openCopySource = copyOf("c"))
        assertEquals(listOf("a.pdf", "c.pdf", "b.pdf"), store.list().map { it.name })

        // Unpinning falls back to time order.
        assertTrue(store.setFavorite("content://a", false))
        assertEquals(listOf("c.pdf", "b.pdf", "a.pdf"), store.list().map { it.name })

        assertFalse(store.setFavorite("content://missing", true))
    }

    @Test
    fun removeDropsRowAndItsCopy() {
        val store = newStore()
        store.record("content://a", "a.pdf", "PDF", openedAt = 1000L, openCopySource = copyOf("aaa"))
        store.record("content://b", "b.pdf", "PDF", openedAt = 2000L, openCopySource = copyOf("bbb"))
        assertEquals(2, docsDir().listFiles()!!.count { it.isFile })

        assertTrue(store.remove("content://a"))
        assertFalse(store.remove("content://a"))
        assertEquals(listOf("b.pdf"), store.list().map { it.name })
        assertEquals(1, docsDir().listFiles()!!.count { it.isFile })
        assertEquals("bbb", docsDir().listFiles()!!.first { it.isFile }.readText())
    }

    @Test
    fun failedCopyKeepsThePreviousCopy() {
        val store = newStore()
        store.record("content://a", "a.pdf", "PDF", openedAt = 1000L, openCopySource = copyOf("hello"))

        // Provider stream unavailable (null)
        val second = store.record("content://a", "a.pdf", "PDF", openedAt = 2000L, openCopySource = { null })
        assertEquals(2000L, second.openedAt)
        assertEquals("hello", store.localFile(second)!!.readText())

        // Provider throws (expired grant)
        val third = store.record(
            "content://a", "a.pdf", "PDF", openedAt = 3000L,
            openCopySource = { throw SecurityException("expired") }
        )
        assertEquals(3000L, third.openedAt)
        assertTrue(third.localFileName.isNotEmpty())
        assertEquals("hello", store.localFile(third)!!.readText())
        assertEquals(1, store.list().size)
    }

    @Test
    fun reopeningFromLocalCopyKeepsCopyAndUpdatesTime() {
        val store = newStore()
        store.record("content://a", "a.pdf", "PDF", openedAt = 1000L, openCopySource = copyOf("abc"))

        val reopened = store.record("content://a", "a.pdf", "PDF", openedAt = 5000L, sizeHint = 3L, openCopySource = null)
        assertEquals(5000L, reopened.openedAt)
        assertEquals(3L, reopened.sizeBytes)
        assertNotNull(store.localFile(reopened))
        assertEquals("abc", store.localFile(reopened)!!.readText())
        assertEquals(1, store.list().size)
    }

    @Test
    fun indexRoundTripPreservesSpecialCharactersAndFavorite() {
        val store = newStore()
        val trickyName = "한글\t문서 (최종)&검토.pdf"
        val trickyUri = "content://com.kakao.talk/file?path=/storage/emulated/0/a b.pdf&x=1"
        store.record(trickyUri, trickyName, "PDF", openedAt = 4242L, openCopySource = copyOf("x"))
        store.setFavorite(trickyUri, true)

        val reloaded = newStore().list()
        assertEquals(1, reloaded.size)
        assertEquals(trickyUri, reloaded[0].uri)
        assertEquals(trickyName, reloaded[0].name)
        assertEquals("PDF", reloaded[0].type)
        assertEquals(4242L, reloaded[0].openedAt)
        assertTrue(reloaded[0].favorite)
    }

    @Test
    fun unknownSizeWithoutCopyStillRecordsEntry() {
        val store = newStore()
        val entry = store.record(
            "https://example.com/doc.pdf", "doc.pdf", "PDF", openedAt = 100L,
            sizeHint = 0L, openCopySource = { null }
        )
        assertEquals("", entry.localFileName)
        assertNull(store.localFile(entry))
        assertEquals(1, store.list().size)
        assertEquals(0L, store.list()[0].sizeBytes)
    }

    @Test
    fun blankNameFallsBackAndNewlineIsStripped() {
        val store = newStore()
        store.record("content://a", "  \n ", "PDF", openedAt = 100L, openCopySource = copyOf("z"))
        assertEquals("문서", store.list()[0].name)
    }

    @Test
    fun displayNameIsPersistedAndKeptAcrossReopen() {
        val store = newStore()
        store.record("content://a", "재직증명서(서남규).pdf", "PDF", openedAt = 1000L, openCopySource = copyOf("aaa"))
        assertTrue(store.setDisplayName("content://a", "  서남규 재직증명서  "))
        assertEquals("서남규 재직증명서", store.displayNameFor("content://a"))

        // Reload from disk: the custom title is in the recent metadata.
        val reloaded = newStore().list().single()
        assertEquals("서남규 재직증명서", reloaded.displayName)
        assertEquals("재직증명서(서남규).pdf", reloaded.name)

        // Re-opening the same URI keeps the custom title (and the original file name).
        store.record("content://a", "재직증명서(서남규).pdf", "PDF", openedAt = 2000L, openCopySource = copyOf("aaa"))
        assertEquals("서남규 재직증명서", store.displayNameFor("content://a"))
        assertEquals("재직증명서(서남규).pdf", store.list().single().name)

        // The same attachment arriving under a fresh KakaoTalk URI keeps the title too.
        store.record("content://kakao/new", "재직증명서(서남규).pdf", "PDF", openedAt = 3000L, openCopySource = copyOf("aaa"))
        val moved = store.list().single()
        assertEquals("content://kakao/new", moved.uri)
        assertEquals("서남규 재직증명서", moved.displayName)

        // Empty string restores the original file name display.
        assertTrue(store.setDisplayName("content://kakao/new", ""))
        assertEquals("", newStore().displayNameFor("content://kakao/new"))
        assertFalse(store.setDisplayName("content://missing", "x"))
        assertEquals("", store.displayNameFor("content://missing"))
    }

    @Test
    fun displayNameSurvivesRemoveOfOtherEntriesAndStripsNewlines() {
        val store = newStore()
        store.record("content://a", "a.pdf", "PDF", openedAt = 1000L, openCopySource = copyOf("a"))
        store.record("content://b", "b.pdf", "PDF", openedAt = 2000L, openCopySource = copyOf("b"))
        store.setDisplayName("content://a", "첫\n줄 이름")
        store.remove("content://b")
        val a = newStore().list().single()
        assertEquals("첫 줄 이름", a.displayName)
    }
}
