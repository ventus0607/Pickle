package com.salimgear.momdocviewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoSelectionStateTest {

    @Test
    fun toggleAddsInTapOrderAndNumbersFromOne() {
        val state = PhotoSelectionState(60)
        assertEquals(0, state.count())
        assertTrue(state.toggle("content://a"))
        assertTrue(state.toggle("content://b"))
        assertTrue(state.toggle("content://c"))
        assertEquals(3, state.count())
        assertEquals(listOf("content://a", "content://b", "content://c"), state.uris())
        assertEquals(1, state.number("content://a"))
        assertEquals(2, state.number("content://b"))
        assertEquals(3, state.number("content://c"))
        assertTrue(state.isSelected("content://b"))
    }

    @Test
    fun toggleAgainRemovesAndRenumbersLaterOnes() {
        val state = PhotoSelectionState(60)
        state.toggle("content://a")
        state.toggle("content://b")
        state.toggle("content://c")
        assertTrue(state.toggle("content://b"))
        assertEquals(listOf("content://a", "content://c"), state.uris())
        assertNull(state.number("content://b"))
        assertEquals(1, state.number("content://a"))
        assertEquals(2, state.number("content://c"))
    }

    @Test
    fun maxCountRejectsExtraAndKeepsOrder() {
        val state = PhotoSelectionState(3)
        assertTrue(state.toggle("content://a"))
        assertTrue(state.toggle("content://b"))
        assertTrue(state.toggle("content://c"))
        assertTrue(state.isFull())
        assertFalse(state.toggle("content://d"))
        assertEquals(3, state.count())
        assertEquals(listOf("content://a", "content://b", "content://c"), state.uris())
        // Unchecking one frees a slot for the next photo.
        assertTrue(state.toggle("content://b"))
        assertTrue(state.toggle("content://d"))
        assertEquals(listOf("content://a", "content://c", "content://d"), state.uris())
    }

    @Test
    fun reselectingAfterRemoveGoesToEnd() {
        val state = PhotoSelectionState(60)
        state.toggle("content://a")
        state.toggle("content://b")
        state.remove("content://a")
        state.toggle("content://a")
        assertEquals(listOf("content://b", "content://a"), state.uris())
        assertEquals(2, state.number("content://a"))
    }

    @Test
    fun restoreReappliesOrderDropsDuplicatesAndRespectsMax() {
        val state = PhotoSelectionState(3)
        state.restore(listOf("content://a", "content://b", "content://a", "content://c", "content://d"))
        assertEquals(listOf("content://a", "content://b", "content://c"), state.uris())
        assertEquals(3, state.number("content://c"))
    }

    @Test
    fun removeUnknownIsFalseAndClearEmpties() {
        val state = PhotoSelectionState(60)
        assertFalse(state.remove("content://missing"))
        state.toggle("content://a")
        state.toggle("content://b")
        state.clear()
        assertEquals(0, state.count())
        assertTrue(state.uris().isEmpty())
        assertFalse(state.isFull())
        assertNull(state.number("content://a"))
    }
}
