package com.randomphoto.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingSelectionRulesTest {
    private val ids = listOf(11L, 22L, 33L, 44L)

    @Test
    fun toggleAddsAndRemoves() {
        val one = PendingSelectionRules.toggle(emptySet(), 22L)
        assertEquals(setOf(22L), one)
        val two = PendingSelectionRules.toggle(one, 44L)
        assertEquals(setOf(22L, 44L), two)
        val back = PendingSelectionRules.toggle(two, 22L)
        assertEquals(setOf(44L), back)
        assertTrue(PendingSelectionRules.toggle(setOf(44L), 44L).isEmpty())
    }

    @Test
    fun countIgnoresStaleSelection() {
        assertEquals(0, PendingSelectionRules.count(emptySet(), ids))
        assertEquals(2, PendingSelectionRules.count(setOf(11L, 99L, 44L), ids))
        assertEquals(0, PendingSelectionRules.count(setOf(11L), emptyList()))
    }

    @Test
    fun isAllSelectedRequiresNonEmptyList() {
        assertFalse(PendingSelectionRules.isAllSelected(emptySet(), emptyList()))
        assertFalse(PendingSelectionRules.isAllSelected(emptySet(), ids))
        assertFalse(PendingSelectionRules.isAllSelected(setOf(11L, 22L, 33L), ids))
        assertTrue(PendingSelectionRules.isAllSelected(ids.toSet(), ids))
        assertTrue(PendingSelectionRules.isAllSelected(ids.toSet() + 99L, ids))
    }

    @Test
    fun toggleAllSelectsThenClears() {
        assertEquals(ids.toSet(), PendingSelectionRules.toggleAll(emptySet(), ids))
        assertEquals(ids.toSet(), PendingSelectionRules.toggleAll(setOf(22L), ids))
        assertTrue(PendingSelectionRules.toggleAll(ids.toSet(), ids).isEmpty())
        assertTrue(PendingSelectionRules.toggleAll(emptySet(), emptyList()).isEmpty())
    }

    @Test
    fun targetsFollowCurrentListOrderAndDropStaleIds() {
        assertEquals(listOf(11L, 33L, 44L), PendingSelectionRules.targets(setOf(44L, 11L, 33L), ids))
        assertEquals(emptyList<Long>(), PendingSelectionRules.targets(emptySet(), ids))
        assertEquals(listOf(22L), PendingSelectionRules.targets(setOf(22L, 99L), ids))
        assertEquals(emptyList<Long>(), PendingSelectionRules.targets(setOf(11L), emptyList()))
    }
}

class PendingViewerRulesTest {
    @Test
    fun cyclicSwitchWrapsAndSingleItemStaysPut() {
        assertEquals(1, PendingViewerRules.nextIndex(0, 3))
        assertEquals(0, PendingViewerRules.nextIndex(2, 3))
        assertEquals(2, PendingViewerRules.prevIndex(0, 3))
        assertEquals(0, PendingViewerRules.prevIndex(1, 2))
        assertEquals(0, PendingViewerRules.nextIndex(0, 1))
        assertEquals(0, PendingViewerRules.prevIndex(0, 1))
        assertEquals(0, PendingViewerRules.nextIndex(4, 0))
    }

    @Test
    fun indexAfterRestoreStaysOnNextOrFallsBackToPrevious() {
        assertEquals(0, PendingViewerRules.indexAfterRestore(0, 2))
        assertEquals(1, PendingViewerRules.indexAfterRestore(2, 2))
        assertEquals(2, PendingViewerRules.indexAfterRestore(5, 3))
        assertEquals(0, PendingViewerRules.indexAfterRestore(-1, 2))
        assertEquals(-1, PendingViewerRules.indexAfterRestore(0, 0))
    }
}
