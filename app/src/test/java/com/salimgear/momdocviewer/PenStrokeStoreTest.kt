package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PenStrokeStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun newStore() = PenStrokeStore(tmp.root)

    private fun stroke(page: Int, color: String = "#1565C0", width: Float = 0.0045f) =
        PenStroke(page, color, width, listOf(PenPoint(0.1f, 0.2f), PenPoint(0.3f, 0.4f), PenPoint(0.5f, 0.6f)))

    @Test
    fun storesAndReloadsStrokesPerDocument() {
        val store = newStore()
        val key = "content://com.kakao.talk/file?path=/a b.pdf"
        assertTrue(store.add(key, stroke(0)))
        assertTrue(store.add(key, stroke(0, "#D32F2F", 0.008f)))
        assertTrue(store.add(key, stroke(1, "#111111", 0.0028f)))
        assertTrue(store.add("content://other", stroke(0)))

        // A fresh instance reads the persisted file.
        val reloaded = newStore().strokes(key)
        assertEquals(3, reloaded.size)
        assertEquals(listOf(0, 0, 1), reloaded.map { it.page })
        assertEquals("#1565C0", reloaded[0].color)
        assertEquals("#D32F2F", reloaded[1].color)
        assertEquals(0.008f, reloaded[1].width, 0.0002f)
        assertEquals(0.1f, reloaded[0].points.first().x, 0.0005f)
        assertEquals(0.6f, reloaded[0].points.last().y, 0.0005f)
        assertEquals(1, newStore().count("content://other"))
    }

    @Test
    fun storesHtmlCssPixelCoordinates() {
        val store = newStore()
        val key = "content://doc/hwp"
        store.add(key, PenStroke(PenStroke.HTML_PAGE, "#1565C0", 4f, listOf(PenPoint(120.5f, 340.25f), PenPoint(130.5f, 350f))))
        val s = newStore().strokes(key).single()
        assertEquals(PenStroke.HTML_PAGE, s.page)
        assertEquals(4f, s.width, 0.01f)
        assertEquals(120.5f, s.points[0].x, 0.01f)
        assertEquals(340.25f, s.points[0].y, 0.01f)
    }

    @Test
    fun undoRemovesOnlyTheLastStrokeOfThatDocument() {
        val store = newStore()
        store.add("doc-a", stroke(0))
        store.add("doc-a", stroke(1))
        store.add("doc-b", stroke(0))

        assertTrue(store.removeLast("doc-a"))
        assertEquals(1, newStore().strokes("doc-a").size)
        assertEquals(0, newStore().strokes("doc-a")[0].page)
        assertEquals(1, store.count("doc-b"))

        assertTrue(store.removeLast("doc-a"))
        assertFalse(store.removeLast("doc-a"))
        assertEquals(0, newStore().count("doc-a"))
        assertEquals(1, newStore().count("doc-b"))
    }

    @Test
    fun clearRemovesOnlyOneDocumentAndReplaceOverwrites() {
        val store = newStore()
        store.add("doc-a", stroke(0))
        store.add("doc-a", stroke(1))
        store.add("doc-b", stroke(0))

        store.replace("doc-a", listOf(stroke(1, "#D32F2F")))
        val a = newStore().strokes("doc-a")
        assertEquals(1, a.size)
        assertEquals(1, a[0].page)
        assertEquals("#D32F2F", a[0].color)

        store.clear("doc-a")
        assertEquals(0, newStore().count("doc-a"))
        assertEquals(1, newStore().count("doc-b"))
    }

    @Test
    fun skipsBrokenLinesAndInvalidStrokes() {
        val store = newStore()
        store.add("doc-a", stroke(0))
        // Write a damaged line + a blank-points stroke next to the valid one.
        val file = java.io.File(tmp.root, "doc_notes/" + PenStrokeStore.STROKES_FILE)
        file.appendText("P\tdoc-a\t0\t#000000\tnotanumber\t0.1,0.2\nP\tdoc-a\tzzz\t#000000\t0.1\t0.1,0.2\nbroken\n")
        assertFalse(store.add("doc-a", PenStroke(0, "#1565C0", 1f, emptyList())))
        assertEquals(1, newStore().strokes("doc-a").size)
        // Invalid color falls back to the default blue; invalid width falls back safely.
        store.add("doc-a", PenStroke(0, "red", 0f, listOf(PenPoint(0.2f, 0.2f))))
        val last = newStore().strokes("doc-a").last()
        assertEquals("#1565C0", last.color)
        assertTrue(last.width > 0f)
    }

    @Test
    fun parsePointsReadsWebViewPointList() {
        val pts = PenStroke.parsePoints("10.5,20.5 30,40  bad 50,60,70")
        assertEquals(2, pts.size)
        assertEquals(10.5f, pts[0].x, 0.01f)
        assertEquals(40f, pts[1].y, 0.01f)
        assertTrue(PenStroke.parsePoints("  ").isEmpty())
    }
}
