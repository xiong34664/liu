package com.randomphoto.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DualCardMotionTest {
    @Test
    fun swipeUpFollowsNextBelowCurrentWithLinkedAlpha() {
        val f = DualCardMotion.follow(translationY = -100f, height = 1000f, direction = 1, hasNext = true, hasPrev = false, reduced = false, zoomed = false)
        assertTrue(f.active)
        assertEquals(1, f.direction)
        assertEquals(0.1f, f.progress, 0.0001f)
        assertEquals(900f, f.adjacentTranslationY, 0.0001f)
        assertEquals(0.1f, f.adjacentAlpha, 0.0001f)
        assertEquals(234, f.releaseMs)
        assertEquals(0.89f, DualCardMotion.currentDragAlpha(-100f, 1000f), 0.0001f)
    }

    @Test
    fun swipeDownFollowsPrevAboveCurrent() {
        val f = DualCardMotion.follow(translationY = 300f, height = 1000f, direction = -1, hasNext = true, hasPrev = true, reduced = false, zoomed = false)
        assertTrue(f.active)
        assertEquals(-1, f.direction)
        assertEquals(0.3f, f.progress, 0.0001f)
        assertEquals(-700f, f.adjacentTranslationY, 0.0001f)
        assertEquals(0.3f, f.adjacentAlpha, 0.0001f)
        assertEquals(182, f.releaseMs)
    }

    @Test
    fun boundaryDirectionsDoNotShowSecondCard() {
        assertFalse(DualCardMotion.follow(100f, 1000f, 1, hasNext = false, hasPrev = true, reduced = false, zoomed = false).active)
        assertFalse(DualCardMotion.follow(-100f, 1000f, 1, hasNext = false, hasPrev = true, reduced = false, zoomed = false).active)
        assertFalse(DualCardMotion.follow(100f, 1000f, -1, hasNext = true, hasPrev = false, reduced = false, zoomed = false).active)
        assertFalse(DualCardMotion.follow(-100f, 1000f, 0, hasNext = true, hasPrev = true, reduced = false, zoomed = false).active)
        assertEquals(1, DualCardMotion.directionFor(-1f))
        assertEquals(-1, DualCardMotion.directionFor(1f))
        assertEquals(0, DualCardMotion.directionFor(0f))
    }

    @Test
    fun reducedMotionAndZoomDisableDualCard() {
        assertFalse(DualCardMotion.follow(-200f, 1000f, 1, true, true, reduced = true, zoomed = false).active)
        assertFalse(DualCardMotion.follow(-200f, 1000f, 1, true, true, reduced = false, zoomed = true).active)
        assertEquals(120, DualCardMotion.releaseDurationMs(0.1f, reduced = true))
        assertEquals(120, DualCardMotion.releaseDurationMs(0.9f, reduced = true))
    }

    @Test
    fun progressClampsAndInterruptOffsetDoesNotRevealWrongSide() {
        val over = DualCardMotion.follow(-1500f, 1000f, 1, true, true, false, false)
        assertEquals(1f, over.progress, 0.0001f)
        assertEquals(0f, over.adjacentTranslationY, 0.0001f)
        assertEquals(1f, over.adjacentAlpha, 0.0001f)
        assertEquals(0, over.releaseMs)

        // 入场位移尚未归零时反向接管：方向仍由手势决定，相邻卡停在屏外且完全透明。
        val interrupt = DualCardMotion.follow(200f, 1000f, 1, true, true, false, false)
        assertTrue(interrupt.active)
        assertEquals(0f, interrupt.progress, 0.0001f)
        assertEquals(1000f, interrupt.adjacentTranslationY, 0.0001f)
        assertEquals(0f, interrupt.adjacentAlpha, 0.0001f)
        assertEquals(260, interrupt.releaseMs)
    }

    @Test
    fun releaseDurationStaysWithin260msAndFadesReduced() {
        assertEquals(260, DualCardMotion.releaseDurationMs(0f, reduced = false))
        assertEquals(130, DualCardMotion.releaseDurationMs(0.5f, reduced = false))
        assertEquals(0, DualCardMotion.releaseDurationMs(1f, reduced = false))
        assertEquals(260, DualCardMotion.releaseDurationMs(-1f, reduced = false))
        assertEquals(0, DualCardMotion.releaseDurationMs(2f, reduced = false))
        assertEquals(1f, DualCardMotion.currentDragAlpha(0f, 1000f), 0.0001f)
        assertEquals(0.48f, DualCardMotion.currentDragAlpha(-2000f, 1000f), 0.0001f)
    }

    @Test
    fun memorySequencePeekIsReadOnlyAndCyclic() {
        val seq = MemoryGroupSequence(listOf(1L, 2L, 3L))
        assertEquals(1L, seq.reset { true })
        assertEquals(2L, seq.peekNext { true })
        assertEquals(3L, seq.peekNext { it != 2L })
        assertEquals(3L, seq.peekPrev { true })
        assertEquals(0, seq.index)
        assertEquals(1, seq.viewedCount { true })

        val single = MemoryGroupSequence(listOf(9L))
        assertEquals(9L, single.reset { true })
        assertEquals(9L, single.peekNext { true })
        assertEquals(9L, single.peekPrev { true })
        assertEquals(0, single.index)
    }
}
