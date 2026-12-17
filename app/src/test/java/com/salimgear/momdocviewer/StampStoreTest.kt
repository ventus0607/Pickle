package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v1.7.2 saved stamps/signatures under filesDir/stamps. */
class StampStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun pngBytes(extra: String = "x") = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    ) + extra.toByteArray()

    @Test
    fun addsListsAndReloadsFromDisk() {
        val store = StampStore(tmp.root)
        val a = store.add("도장 1", pngBytes("a"), createdAt = 100L)
        val b = store.add("서명 1", pngBytes("b"), createdAt = 200L)
        assertNotNull(a)
        assertNotNull(b)
        assertEquals("s1", a!!.id)
        assertEquals("s2", b!!.id)

        val reloaded = StampStore(tmp.root)
        assertEquals(listOf("도장 1", "서명 1"), reloaded.list().map { it.name })
        assertEquals(listOf(100L, 200L), reloaded.list().map { it.createdAt })

        val file = reloaded.file("s1")
        assertNotNull(file)
        assertTrue(file!!.isFile)
        assertEquals(File(tmp.root, "stamps/s1.png").absolutePath, file.absolutePath)
        assertEquals(pngBytes("a").toList(), file.readBytes().toList())
    }

    @Test
    fun rejectsNonPngDataAndInvalidIds() {
        val store = StampStore(tmp.root)
        assertNull(store.add("가짜", "not a png at all".toByteArray()))
        assertEquals(0, store.count())
        assertNull(store.file("../../etc/passwd"))
        assertNull(store.file("s99"))
        assertFalse(store.delete("nope"))
        assertFalse(StampStore.isPng(byteArrayOf(0x89.toByte(), 0x50)))
    }

    @Test
    fun deletesRenameAndKeepsIdsUnique() {
        val store = StampStore(tmp.root)
        val a = store.add("도장 1", pngBytes("a"))!!
        val b = store.add("도장 2", pngBytes("b"))!!
        assertTrue(store.rename(a.id, "어머님 도장"))
        assertEquals("어머님 도장", StampStore(tmp.root).list().first().name)

        assertTrue(store.delete(b.id))
        assertFalse(File(tmp.root, "stamps/${b.id}.png").exists())
        assertEquals(1, StampStore(tmp.root).count())

        // deleted highest id may be reused; new ids never collide with a live stamp
        val c = store.add("도장 3", pngBytes("c"))!!
        assertEquals("s2", c.id)
        assertTrue(File(tmp.root, "stamps/s1.png").isFile)
    }

    @Test
    fun skipsDamagedIndexLinesAndSanitizesNames() {
        val store = StampStore(tmp.root)
        val a = store.add("도  장\t1\n", pngBytes("a"))!!
        assertEquals("도  장 1", StampStore(tmp.root).list().single().name)
        val index = File(tmp.root, "stamps/index.tsv")
        index.appendText("broken-line-without-tab\n../../bad\t나쁜 이름\t0\ns9\t이름\tnotanumber\n")
        val list = StampStore(tmp.root).list()
        assertEquals(2, list.size)
        assertEquals(a.id, list[0].id)
        assertEquals(0L, list[1].createdAt)
        assertEquals("이름", list[1].name)
    }
}
