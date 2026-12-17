package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.7.2 photo preview: order + 90° rotation state used by PhotoOrderActivity and ImagesToPdf. */
class PhotoOrderStateTest {

    private fun items(vararg turns: Int) = turns.mapIndexed { i, t -> PhotoItem("content://photo/$i", t) }

    @Test
    fun reordersUpAndDownAndKeepsBoundaries() {
        val state = PhotoOrderState(items(0, 0, 0))
        assertTrue(state.moveDown(0))
        assertEquals(listOf("content://photo/1", "content://photo/0", "content://photo/2"), state.items().map { it.uri })
        assertTrue(state.moveUp(2))
        assertEquals(listOf("content://photo/1", "content://photo/2", "content://photo/0"), state.items().map { it.uri })

        assertFalse(state.moveUp(0))
        assertFalse(state.moveDown(2))
        assertFalse(state.moveUp(-1))
        assertFalse(state.moveDown(9))
        assertEquals(3, state.size())
    }

    @Test
    fun rotatesInNinetyDegreeStepsAndWraps() {
        val state = PhotoOrderState(listOf(PhotoItem("a.jpg", 0)))
        assertTrue(state.rotate(0))
        assertEquals(1, state.items()[0].quarterTurns)
        assertEquals(90, state.items()[0].degrees)
        state.rotate(0)
        state.rotate(0)
        assertEquals(270, state.items()[0].degrees)
        state.rotate(0)
        assertEquals(0, state.items()[0].quarterTurns)
        assertEquals(0, state.items()[0].degrees)
        assertFalse(state.rotate(5))
    }

    @Test
    fun normalizesSavedTurnsAndRemovesOnlyTheChosenPhoto() {
        val state = PhotoOrderState(items(5, -1))
        assertEquals(listOf(1, 3), state.items().map { it.quarterTurns })
        assertEquals(listOf(90, 270), state.items().map { it.degrees })

        assertTrue(state.remove(0))
        assertEquals(listOf("content://photo/1"), state.items().map { it.uri })
        assertEquals(3, state.items()[0].quarterTurns)
        assertFalse(state.remove(1))
        assertEquals(1, state.size())
    }

    @Test
    fun rotationTravelsWithThePhotoWhenReordered() {
        val state = PhotoOrderState(items(0, 0))
        state.rotate(1)
        state.moveUp(1)
        assertEquals(listOf(1, 0), state.items().map { it.quarterTurns })
    }
}
