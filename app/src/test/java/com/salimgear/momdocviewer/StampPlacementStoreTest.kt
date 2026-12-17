package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v1.7.2 per-document stamp placements (same storage idea as PenStrokeStore). */
class StampPlacementStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun newStore() = StampPlacementStore(tmp.root)

    private fun p(page: Int, id: String = "s1", cx: Float = 0.5f, cy: Float = 0.4f, width: Float = 0.26f) =
        StampPlacement(page, id, cx, cy, width)

    @Test
    fun storesAndReloadsPlacementsPerDocument() {
        val store = newStore()
        val key = "content://com.kakao.talk/file?path=/a b.pdf"
        assertTrue(store.add(key, p(0)))
        assertTrue(store.add(key, p(1, "s2", 0.3f, 0.7f, 0.18f)))
        assertTrue(store.add("content://other", p(0, "s1", 0.1f, 0.1f, 0.1f)))

        val reloaded = newStore().placements(key)
        assertEquals(2, reloaded.size)
        assertEquals(0, reloaded[0].page)
        assertEquals("s1", reloaded[0].stampId)
        assertEquals(0.5f, reloaded[0].cx, 0.0005f)
        assertEquals(0.4f, reloaded[0].cy, 0.0005f)
        assertEquals(0.26f, reloaded[0].width, 0.0005f)
        assertEquals("s2", reloaded[1].stampId)
        assertEquals(0.18f, reloaded[1].width, 0.0005f)
        assertEquals(1, newStore().count("content://other"))
    }

    @Test
    fun sanitizesCoordinatesAndRejectsInvalidPlacements() {
        val store = newStore()
        assertTrue(store.add("doc", p(0, cx = 1.5f, cy = -0.2f, width = 99f)))
        val saved = newStore().placements("doc").single()
        assertEquals(1f, saved.cx, 0.0001f)
        assertEquals(0f, saved.cy, 0.0001f)
        assertEquals(StampPlacement.MAX_WIDTH, saved.width, 0.0001f)

        assertTrue(store.add("doc", p(0, width = 0.0001f)))
        assertEquals(StampPlacement.MIN_WIDTH, newStore().placements("doc").last().width, 0.0001f)

        assertFalse(store.add("doc", p(-1)))
        assertFalse(store.add("doc", p(0, id = "../bad")))
        assertFalse(store.add("doc", p(0, cx = Float.NaN)))
        assertFalse(store.add("doc", p(0, width = 0f)))
        assertEquals(2, newStore().count("doc"))
    }

    @Test
    fun replaceRemoveLastAndClearOnlyTouchThatDocument() {
        val store = newStore()
        store.add("doc-a", p(0))
        store.add("doc-a", p(1))
        store.add("doc-b", p(0, "s2"))

        store.replace("doc-a", listOf(p(1, "s2", 0.6f, 0.6f, 0.2f)))
        val a = newStore().placements("doc-a")
        assertEquals(1, a.size)
        assertEquals(1, a[0].page)
        assertEquals("s2", a[0].stampId)
        assertEquals(1, store.count("doc-b"))

        assertTrue(store.removeLast("doc-a"))
        assertFalse(store.removeLast("doc-a"))
        assertEquals(0, store.count("doc-a"))
        assertEquals(1, store.count("doc-b"))

        store.add("doc-a", p(0))
        store.clear("doc-a")
        assertEquals(0, newStore().count("doc-a"))
        assertEquals(1, newStore().count("doc-b"))
    }

    @Test
    fun skipsDamagedLinesInsteadOfLosingTheRest() {
        val store = newStore()
        store.add("doc", p(0, "s1"))
        val file = File(tmp.root, "doc_notes/" + StampPlacementStore.PLACEMENTS_FILE)
        file.appendText(
            "S\tdoc\t0\t../bad\t0.5\t0.5\t0.2\n" +
                "S\tdoc\tzz\t s1\t0.5\t0.5\t0.2\n" +
                "S\tdoc\t1\ts2\tnan\t0.5\t0.2\n" +
                "S\tdoc\t1\ts3\t0.2\t0.3\t0\n" +
                "broken\n"
        )
        store.add("doc", p(2, "s4", 0.25f, 0.75f, 0.3f))
        val list = newStore().placements("doc")
        assertEquals(listOf(0, 2), list.map { it.page })
        assertEquals(listOf("s1", "s4"), list.map { it.stampId })
    }
}
