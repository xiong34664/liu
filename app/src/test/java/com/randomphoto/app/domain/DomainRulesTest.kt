package com.randomphoto.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class TimeRulesTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun resolveTimestamp_fallsBackInOrder() {
        assertEquals(300L, TimeRules.resolveTimestamp(300L, 200L, 100L))
        assertEquals(200L, TimeRules.resolveTimestamp(0L, 200L, 100L))
        assertEquals(200L, TimeRules.resolveTimestamp(null, 200L, 100L))
        assertEquals(100L, TimeRules.resolveTimestamp(null, 0L, 100L))
        assertEquals(0L, TimeRules.resolveTimestamp(null, null, null))
    }

    @Test
    fun formatsIsoDate() {
        val ts = at(2024, 1, 3, 14, 13)
        assertEquals("2024-01-03", TimeRules.formatDate(ts, zone))
        assertEquals("2024-11-23", TimeRules.formatDate(at(2024, 11, 23, 0, 5), zone))
        assertEquals("", TimeRules.formatDate(0L, zone))
    }

    @Test
    fun monthKeyAndLabel() {
        val ts = at(2023, 8, 24, 9, 0)
        assertEquals("2023-08", TimeRules.monthKey(ts, zone))
        assertEquals("2023年8月", TimeRules.yearMonthLabel("2023-08"))
        assertEquals("2024年11月", TimeRules.yearMonthLabel("2024-11"))
    }

    @Test
    fun parsesExifDateTime() {
        val parsed = PhotoFormat.parseExifDateTime("2024:01:03 14:13:05")
        assertNotNull(parsed)
        assertEquals("2024-01-03", TimeRules.formatDate(parsed!!))
        assertNull(PhotoFormat.parseExifDateTime("not a date"))
        assertNull(PhotoFormat.parseExifDateTime(null))
    }
}

class GroupingRulesTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun at(year: Int, month: Int, day: Int): Long =
        ZonedDateTime.of(year, month, day, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun groupsByCityAndMonthWithThreshold() {
        val photos = listOf(
            GroupPhoto(1, "杭州", at(2023, 8, 1)),
            GroupPhoto(2, "杭州", at(2023, 8, 5)),
            GroupPhoto(3, "杭州", at(2023, 8, 9)),
            GroupPhoto(4, "成都", at(2023, 11, 1)),
            GroupPhoto(5, "成都", at(2023, 11, 2)),
            GroupPhoto(6, "上海", at(2024, 1, 1)),
            GroupPhoto(7, "上海", at(2024, 1, 2)),
            GroupPhoto(8, "上海", at(2024, 1, 3)),
        )
        val groups = GroupingRules.group(photos, zone)
        assertEquals(3, groups.size)
        assertEquals("2024年1月 · 上海", groups[0].title)
        assertEquals(listOf(8L, 7L, 6L), groups[0].photoIds)
        assertEquals("2023年8月 · 杭州", groups[1].title)
        assertEquals(listOf(3L, 2L, 1L), groups[1].photoIds)
        assertEquals("其他回忆", groups[2].title)
        assertEquals(listOf(5L, 4L), groups[2].photoIds)
    }

    @Test
    fun photosWithoutGpsGroupAsUnknownCityByMonth() {
        val photos = listOf(
            GroupPhoto(1, null, at(2023, 9, 3)),
            GroupPhoto(2, null, at(2023, 9, 10)),
            GroupPhoto(3, null, at(2023, 9, 20)),
        )
        val groups = GroupingRules.group(photos, zone)
        assertEquals(1, groups.size)
        assertEquals("2023年9月 · 未知地点", groups[0].title)
        assertEquals("未知地点", groups[0].city)
    }

    @Test
    fun emptyInputProducesNoGroups() {
        assertEquals(emptyList<PhotoGroup>(), GroupingRules.group(emptyList(), zone))
    }

    @Test
    fun unknownCityUnderThresholdFallsIntoOther() {
        val photos = listOf(
            GroupPhoto(1, null, at(2023, 9, 3)),
            GroupPhoto(2, null, at(2023, 9, 10)),
            GroupPhoto(3, "杭州", at(2023, 8, 1)),
            GroupPhoto(4, "杭州", at(2023, 8, 2)),
            GroupPhoto(5, "杭州", at(2023, 8, 3)),
        )
        val groups = GroupingRules.group(photos, zone)
        assertEquals(2, groups.size)
        assertEquals("2023年8月 · 杭州", groups[0].title)
        assertEquals("其他回忆", groups[1].title)
        assertEquals(listOf(2L, 1L), groups[1].photoIds)
    }

    @Test
    fun groupsSortedByMonthDescending() {
        val photos = listOf(
            GroupPhoto(1, "杭州", at(2023, 1, 5)),
            GroupPhoto(2, "杭州", at(2023, 1, 6)),
            GroupPhoto(3, "杭州", at(2023, 1, 7)),
            GroupPhoto(4, "上海", at(2024, 3, 1)),
            GroupPhoto(5, "上海", at(2024, 3, 2)),
            GroupPhoto(6, "上海", at(2024, 3, 3)),
            GroupPhoto(7, "成都", at(2023, 12, 1)),
            GroupPhoto(8, "成都", at(2023, 12, 2)),
            GroupPhoto(9, "成都", at(2023, 12, 3)),
        )
        val titles = GroupingRules.group(photos, zone).map { it.title }
        assertEquals(listOf("2024年3月 · 上海", "2023年12月 · 成都", "2023年1月 · 杭州"), titles)
    }
}

class PhotoFormatTest {
    @Test
    fun fileSizeFormatting() {
        assertEquals("2.4 MB", PhotoFormat.formatSize((2.4 * 1024 * 1024).toLong()))
        assertEquals("512 KB", PhotoFormat.formatSize(512L * 1024L))
        assertEquals("100 B", PhotoFormat.formatSize(100L))
        assertEquals("0 B", PhotoFormat.formatSize(0L))
    }

    @Test
    fun distinguishesJpegVariants() {
        assertEquals("JPEG", PhotoFormat.formatKind("image/jpeg", "IMG_1.jpg", false, false))
        assertEquals("Ultra HDR JPEG", PhotoFormat.formatKind("image/jpeg", "IMG_1.jpg", true, false))
        assertEquals("Motion Photo · JPEG", PhotoFormat.formatKind("image/jpeg", "IMG_1.jpg", false, true))
        assertEquals("PNG", PhotoFormat.formatKind("image/png", "Screenshot.png", false, false))
        assertEquals("HEIC", PhotoFormat.formatKind("image/heic", "IMG_1.HEIC", false, false))
    }

    @Test
    fun fileInfoLine() {
        val line = PhotoFormat.formatFileInfo(
            width = 4032,
            height = 3024,
            sizeBytes = (2.4 * 1024 * 1024).toLong(),
            mime = "image/jpeg",
            displayName = "IMG_1.jpg",
            isUltraHdr = false,
            isMotionPhoto = false,
        )
        assertEquals("4032 × 3024 · 2.4 MB · JPEG", line)
        val motion = PhotoFormat.formatFileInfo(
            width = 1000,
            height = 800,
            sizeBytes = 1024L,
            mime = "image/jpeg",
            displayName = "live.jpg",
            isUltraHdr = false,
            isMotionPhoto = true,
        )
        assertEquals("1000 × 800 · 1 KB · Motion Photo · JPEG", motion)
    }

    @Test
    fun cameraParamsOmitMissingValues() {
        assertEquals(
            "24 mm · f/1.8 · 1/125 s · ISO 64",
            PhotoFormat.formatCameraParams(24.0, 1.8, 1.0 / 125.0, 64),
        )
        assertEquals("f/2.0 · ISO 100", PhotoFormat.formatCameraParams(null, 2.0, null, 100))
        assertEquals("35 mm", PhotoFormat.formatCameraParams(35.0, null, null, null))
        assertNull(PhotoFormat.formatCameraParams(null, null, null, null))
    }

    @Test
    fun pathAndAddressRules() {
        assertEquals("/DCIM/Camera/", PhotoFormat.normalizeRelativePath("DCIM/Camera/"))
        assertEquals("/", PhotoFormat.normalizeRelativePath(null))
        assertEquals(
            "/storage/emulated/0/DCIM/Camera/IMG_20240103_141300.jpg",
            PhotoFormat.fullPath("DCIM/Camera/", "IMG_20240103_141300.jpg"),
        )
        assertEquals("Camera", PhotoFormat.folderDisplayName("DCIM/Camera/", "IMG.jpg"))
        assertEquals("杭州", PhotoFormat.addressLabel("杭州", 30.2, 120.1))
        assertEquals("未知地点", PhotoFormat.addressLabel(null, 30.2, 120.1))
        assertNull(PhotoFormat.addressLabel(null, null, null))
    }
}

class GestureDownActionTest {
    @Test
    fun flyingOnlyDrainsAndNeverHandlesNewGesture() {
        assertEquals(GestureDownAction.DRAIN, gestureDownAction(isFlying = true))
        assertEquals(GestureDownAction.HANDLE, gestureDownAction(isFlying = false))
    }
}

class DeckRulesTest {
    private fun pool(n: Int) = (1L..n.toLong()).toList()

    @Test
    fun shuffleIsUniformPermutationAndSeedRepeatable() {
        val ids = pool(50)
        val a = DeckRules.shuffle(ids, null, kotlin.random.Random(42))
        val b = DeckRules.shuffle(ids, null, kotlin.random.Random(42))
        assertEquals(a, b)
        assertEquals(ids.toSet(), a.toSet())
        assertEquals(ids.size, a.size)
        assertEquals(ids.toSet(), a.toSet())
        assertTrue(a != ids)
    }

    @Test
    fun oneRoundCoversCandidatePoolExactlyOnceAcrossGroups() {
        val deck = DeckRules.shuffle(pool(25), null, kotlin.random.Random(7))
        val first = DeckSessionRules.firstGroup(deck, 10)
        assertEquals(10, first.size)
        val second = DeckSessionRules.target(deck, first.startPos, first.size, 10)
        assertEquals(10, second.size)
        val third = DeckSessionRules.target(deck, second.startPos, second.size, 10)
        assertEquals(5, third.size)
        val all = first.ids + second.ids + third.ids
        assertEquals(deck, all)
        assertEquals(pool(25).toSet(), all.toSet())
        assertEquals(all.size, all.toSet().size)
        val afterThird = DeckSessionRules.target(deck, third.startPos, third.size, 10)
        assertTrue(afterThird.needsNewRound)
    }

    @Test
    fun remainingLessThanNAndZeroUseActualGroupOrEmpty() {
        val seven = DeckRules.shuffle(pool(7), null, kotlin.random.Random(1))
        val group = DeckSessionRules.firstGroup(seven, 10)
        assertEquals(7, group.size)
        assertEquals(seven, group.ids)
        val empty = DeckSessionRules.firstGroup(emptyList(), 10)
        assertEquals(0, empty.size)
        assertEquals(emptyList<Long>(), empty.ids)
        val remaining = DeckSessionRules.target(seven, 0, 4, 10)
        assertEquals(3, remaining.size)
        val none = DeckSessionRules.target(seven, 4, 3, 10)
        assertTrue(none.needsNewRound)
    }

    @Test
    fun groupSizeChangeTakesEffectForNextGroupOnly() {
        val deck = pool(50)
        val current = DeckSessionRules.target(deck, 0, 10, 30)
        assertTrue(!current.needsNewRound)
        assertEquals(10, current.startPos)
        assertEquals(30, current.size)
        assertEquals(deck.subList(10, 40), current.ids)
        val beyondRemaining = DeckSessionRules.target(deck, 30, 10, 30)
        assertEquals(10, beyondRemaining.size)
    }

    @Test
    fun newRoundBoundaryNeverRepeatsLastViewedPhoto() {
        val scope = pool(20)
        repeat(30) { seed ->
            val rng = kotlin.random.Random(seed)
            val deck = DeckRules.newRound(scope, emptySet(), boundary = 11L, random = rng)
            assertEquals(scope.toSet(), deck.toSet())
            assertTrue(deck.first() != 11L)
        }
        assertEquals(listOf(5L), DeckRules.shuffle(listOf(5L), boundary = 5L, random = kotlin.random.Random(0)))
        val single = DeckRules.ensureBoundary(listOf(9L, 1L, 2L), 9L, kotlin.random.Random(3))
        assertTrue(single.first() != 9L)
        assertEquals(setOf(9L, 1L, 2L), single.toSet())
    }

    @Test
    fun pendingPhotoNeverEntersLaterGroupsOrRounds() {
        val scope = pool(12)
        val pending = mutableSetOf(5L)
        val deck = DeckRules.newRound(scope, pending, null, kotlin.random.Random(2))
        assertTrue(5L !in deck)
        val groups = (0 until deck.size step 4).map { DeckRules.slice(deck, it, 4) }
        assertEquals(deck, groups.flatten())
        assertTrue(groups.flatten().none { it == 5L })
        pending.add(9L)
        val nextRound = DeckRules.newRound(scope, pending, deck.last(), kotlin.random.Random(5))
        assertTrue(5L !in nextRound && 9L !in nextRound)
        assertTrue(nextRound.first() != deck.last())
    }

    @Test
    fun summaryStatsNxyAndUndo() {
        val groupIds = listOf(10L, 11L, 12L, 13L, 14L)
        val pending = mutableSetOf(11L)
        val summary = DeckSessionRules.summary(groupIds, 5, setOf(0, 1, 2), pending)
        assertEquals(5, summary.total)
        assertEquals(3, summary.viewed)
        assertEquals(1, summary.pending)
        pending.remove(11L)
        val afterUndo = DeckSessionRules.summary(groupIds, 5, setOf(0, 1, 2), pending)
        assertEquals(3, afterUndo.viewed)
        assertEquals(0, afterUndo.pending)
        val lastViewed = DeckSessionRules.summary(groupIds, 5, setOf(0, 1, 2, 3, 4), setOf(14L))
        assertEquals(5, lastViewed.total)
        assertEquals(5, lastViewed.viewed)
        assertEquals(1, lastViewed.pending)
    }

    @Test
    fun lastPhotoMarkThenUndoReturnsToLastIndexAndKeepsViewed() {
        val groupIds = listOf(1L, 2L, 3L)
        val viewed = linkedSetOf(0, 1, 2)
        val pending = mutableSetOf(3L)
        val markedSummary = DeckSessionRules.summary(groupIds, 3, viewed, pending)
        assertEquals(3, markedSummary.viewed)
        assertEquals(1, markedSummary.pending)
        pending.remove(3L)
        val currentIndex = groupIds.lastIndex
        assertEquals(2, currentIndex)
        assertEquals(3L, groupIds[currentIndex])
        val again = DeckSessionRules.summary(groupIds, 3, viewed, pending)
        assertEquals(3, again.viewed)
        assertEquals(0, again.pending)
    }

    @Test
    fun summaryExitRestoresNextGroupFirstPhotoWithinDeck() {
        val deck = deckOf(25)
        val target = DeckSessionRules.target(deck, 0, 10, 10)
        assertTrue(!target.needsNewRound)
        val targetSession = SessionStateForTest(target.startPos, target.size, 0)
        assertTrue(DeckSessionRules.canResume(true, false, targetSession.start, targetSession.size, deck.size))
        val restoredIds = DeckRules.slice(deck, targetSession.start, targetSession.size)
        assertEquals(deck.subList(10, 20), restoredIds)
        val idx = DeckSessionRules.resumeIndex(restoredIds, 0) { true }
        assertEquals(0, idx)
        assertEquals(deck[10], restoredIds[idx])
    }

    @Test
    fun summaryExitLastGroupTriggersNewRoundFirstPhoto() {
        val deck = deckOf(20)
        val target = DeckSessionRules.target(deck, 10, 10, 10)
        assertTrue(target.needsNewRound)
        val lastViewed = deck.last()
        val nextDeck = DeckRules.newRound(deck, emptySet(), lastViewed, kotlin.random.Random(9))
        assertTrue(nextDeck.first() != lastViewed)
        val group = DeckSessionRules.firstGroup(nextDeck, 10)
        assertEquals(nextDeck.subList(0, 10), group.ids)
        assertTrue(DeckSessionRules.canResume(false, true, 0, 0, deck.size).not())
    }

    @Test
    fun killedMidGroupRestoresSameGroupAndPosition() {
        val deck = deckOf(30)
        val savedStart = 10
        val savedSize = 10
        val savedIndex = 4
        val savedViewed = setOf(2, 3, 4)
        assertTrue(DeckSessionRules.canResume(true, false, savedStart, savedSize, deck.size))
        val ids = DeckRules.slice(deck, savedStart, savedSize)
        val index = DeckSessionRules.resumeIndex(ids, savedIndex) { true }
        assertEquals(savedIndex, index)
        assertEquals(deck[savedStart + savedIndex], ids[index])
        assertEquals(setOf(2, 3, 4), savedViewed)
        assertTrue(DeckSessionRules.canResume(true, false, 25, 10, deck.size).not())
    }

    @Test
    fun groupOrderStableAndSkippingDeletedOrPending() {
        val ids = listOf(10L, 11L, 12L, 13L, 14L)
        val usable = { id: Long -> id != 12L && id != 13L }
        var index = DeckSessionRules.resumeIndex(ids, 0, usable)
        assertEquals(0, index)
        val next = DeckSessionRules.nextUsableIndex(ids, index, usable)
        assertEquals(1, next)
        val afterSkip = DeckSessionRules.nextUsableIndex(ids, next, usable)
        assertEquals(4, afterSkip)
        assertEquals(14L, ids[afterSkip])
        assertEquals(-1, DeckSessionRules.nextUsableIndex(ids, afterSkip, usable))
        val prev = DeckSessionRules.prevUsableIndex(ids, next, usable)
        assertEquals(0, prev)
        assertEquals(10L, ids[prev])
        assertEquals(11L, ids[next])
    }

    @Test
    fun scopeChangeRebuildsNewRoundFromNewScopeGroupOne() {
        val oldDeck = DeckRules.newRound(pool(10), emptySet(), null, kotlin.random.Random(1))
        val newScope = (100L..106L).toList()
        val pending = setOf(103L)
        val newDeck = DeckRules.newRound(newScope, pending, oldDeck.last(), kotlin.random.Random(2))
        assertTrue(newDeck.none { it <= 10L })
        assertTrue(103L !in newDeck)
        val group = DeckSessionRules.firstGroup(newDeck, 10)
        assertEquals(0, group.startPos)
        assertEquals(newDeck.size, group.size)
        assertEquals(newDeck, group.ids)
        assertTrue(newDeck.first() != oldDeck.last())
    }


    @Test
    fun markPendingAdvancesAndUndoReturnsOriginalCard() {
        val ids = listOf(10L, 11L, 12L)
        val pending = mutableSetOf<Long>()
        val viewed = linkedSetOf(0)
        val usable = { id: Long -> id !in pending }
        pending.add(10L)
        val nextIndex = DeckSessionRules.nextUsableIndex(ids, 0, usable)
        assertEquals(1, nextIndex)
        assertEquals(11L, ids[nextIndex])
        viewed.add(nextIndex)
        pending.remove(10L)
        val undoIndex = 0
        assertEquals(10L, ids[undoIndex])
        assertEquals(setOf(0, 1), viewed)
        assertEquals(2, viewed.size)
    }

    @Test
    fun newPhotosJoinNextRoundWithoutChangingCurrentRound() {
        val initial = pool(6)
        val deck = DeckRules.newRound(initial, emptySet(), null, kotlin.random.Random(3))
        assertTrue(deck.none { it == 7L || it == 8L })
        val next = DeckRules.newRound(pool(8), emptySet(), deck.last(), kotlin.random.Random(4))
        assertEquals((1L..8L).toSet(), next.toSet())
        assertTrue(7L in next && 8L in next)
        assertTrue(next.first() != deck.last())
    }

    private fun deckOf(n: Int) = pool(n)
    private data class SessionStateForTest(val start: Int, val size: Int, val index: Int)
}

class MemoryGroupSequenceTest {
    @Test
    fun fixedOrderMovesIndexOnlyAndWrapsWithoutSummary() {
        val seq = MemoryGroupSequence(listOf(7L, 5L, 3L))
        val usable = { _: Long -> true }
        assertEquals(7L, seq.reset(usable))
        assertEquals(7L, seq.current())
        assertEquals(5L, seq.next(usable))
        assertEquals(3L, seq.next(usable))
        assertEquals(3L, seq.current())
        assertEquals(5L, seq.prev(usable))
        assertEquals(7L, seq.prev(usable))
        assertEquals(5L, seq.next(usable))
        assertEquals(3L, seq.next(usable))
        assertEquals(7L, seq.next(usable))
        assertEquals(1, seq.cycles)
        assertEquals(1, seq.viewedCount(usable))
        assertEquals(5L, seq.next(usable))
        assertEquals(3L, seq.next(usable))
        assertEquals(7L, seq.next(usable))
        assertEquals(2, seq.cycles)
    }

    @Test
    fun positionTracksCurrentAvailableRankAcrossMovesAndCycles() {
        val seq = MemoryGroupSequence(listOf(7L, 5L, 3L))
        val usable = { _: Long -> true }
        assertEquals(7L, seq.reset(usable))
        assertEquals(1, seq.position(usable))
        seq.next(usable); assertEquals(2, seq.position(usable))
        seq.next(usable); assertEquals(3, seq.position(usable))
        seq.next(usable); assertEquals(1, seq.position(usable))
        seq.prev(usable); assertEquals(3, seq.position(usable))
        seq.prev(usable); assertEquals(2, seq.position(usable))

        val skipped = MemoryGroupSequence(listOf(1L, 2L, 3L, 4L))
        val pending = mutableSetOf(1L)
        val avail = { id: Long -> id !in pending }
        assertEquals(2L, skipped.reset(avail))
        assertEquals(1, skipped.position(avail))
        assertEquals(3L, skipped.next(avail)); assertEquals(2, skipped.position(avail))
        pending.add(3L)
        assertEquals(4L, skipped.next(avail)); assertEquals(2, skipped.position(avail))
        assertEquals(2L, skipped.next(avail)); assertEquals(1, skipped.position(avail))
        pending.remove(3L)
        assertEquals(3L, skipped.restore(3L, avail))
        assertEquals(2, skipped.position(avail))
        assertEquals(0, MemoryGroupSequence(listOf(1L, 2L)).position { false })
    }

    @Test
    fun pendingSkippedAndRestoreReturnsOriginalPosition() {
        val seq = MemoryGroupSequence(listOf(7L, 5L, 3L))
        val pending = mutableSetOf<Long>()
        val usable = { id: Long -> id !in pending }
        assertEquals(7L, seq.reset(usable))
        pending.add(5L)
        assertEquals(3L, seq.next(usable))
        assertEquals(7L, seq.prev(usable))
        assertNull(seq.restore(5L, usable))
        pending.remove(5L)
        assertEquals(5L, seq.restore(5L, usable))
        assertEquals(5L, seq.current())
        assertEquals(7L, seq.prev(usable))
    }
}

class RovingRefreshRulesTest {
    private fun pool(n: Int) = (1L..n.toLong()).toList()

    @Test
    fun refreshJumpsToNextSliceWithoutDuplicatesAndUsesLatestGroupSize() {
        val deck = DeckRules.shuffle(pool(25), null, kotlin.random.Random(7))
        val first = DeckSessionRules.firstGroup(deck, 10)
        val second = DeckSessionRules.target(deck, first.startPos, first.size, 10)
        assertFalse(second.needsNewRound)
        assertEquals(10, second.startPos)
        assertEquals(deck.subList(10, 20), second.ids)
        val third = DeckSessionRules.target(deck, second.startPos, second.size, 10)
        assertFalse(third.needsNewRound)
        assertEquals(5, third.size)
        assertEquals(deck.subList(20, 25), third.ids)
        val all = first.ids + second.ids + third.ids
        assertEquals(deck.size, all.size)
        assertEquals(deck.size, all.toSet().size)

        val wide = DeckSessionRules.target(pool(50), 0, 10, 30)
        assertFalse(wide.needsNewRound)
        assertEquals(10, wide.startPos)
        assertEquals(30, wide.size)
        assertEquals(pool(50).subList(10, 40), wide.ids)
    }

    @Test
    fun refreshKeepsPendingMarksAndExcludesThemFromNewRound() {
        val pending = mutableSetOf<Long>()
        val all = pool(30)
        val first = DeckSessionRules.firstGroup(all, 10)
        assertEquals((1L..10L).toList(), first.ids)
        pending.add(3L) // 当前组内标记待删
        assertEquals(setOf(3L), pending)
        val next = DeckSessionRules.target(all, first.startPos, first.size, 10)
        assertEquals((11L..20L).toList(), next.ids)
        // 已标记待删的照片不会出现在后续新轮牌堆中，当前标记本身不被清空
        val nextRound = DeckRules.newRound(all, pending, boundary = 10L, random = kotlin.random.Random(2))
        assertTrue(nextRound.none { it in pending })
        assertEquals(setOf(3L), pending)
        // 漫游刷新后新组内已标记待删的照片仍不可用
        val usable = { id: Long -> id !in pending }
        assertEquals(0, DeckSessionRules.resumeIndex(next.ids, 0, usable))
        val withPending = listOf(3L, 4L)
        val idx = DeckSessionRules.resumeIndex(withPending, 0, usable)
        assertEquals(1, idx)
        assertEquals(4L, withPending[idx])
    }

    @Test
    fun refreshDoesNotCarryUnviewedPhotosAsViewed() {
        val nextIds = listOf(5L, 6L, 7L, 8L)
        val freshViewed = DeckSessionRules.viewedAfterResume(emptySet(), nextIds, 0)
        assertEquals(setOf(0), freshViewed)
        val freshSummary = DeckSessionRules.summary(nextIds, nextIds.size, freshViewed, emptySet())
        assertEquals(1, freshSummary.viewed)
        assertEquals(4, freshSummary.total)
        // 恢复会话时保留组内旧位置；刷新进入新组时不传入旧已看集合，只记首张
        assertEquals(setOf(1, 2), DeckSessionRules.viewedAfterResume(setOf(1, 2), nextIds, 1))
        assertEquals(setOf(0), DeckSessionRules.viewedAfterResume(setOf(7), nextIds, 0))
    }

    @Test
    fun refreshOnLastGroupStartsNewRoundFirstPhotoWithBoundary() {
        val deck = pool(20)
        val last = DeckSessionRules.target(deck, 10, 10, 10)
        assertTrue(last.needsNewRound)
        val lastViewed = deck.last()
        val newDeck = DeckRules.newRound(deck, emptySet(), lastViewed, kotlin.random.Random(9))
        assertTrue(newDeck.first() != lastViewed)
        val first = DeckSessionRules.firstGroup(newDeck, 10)
        assertEquals(newDeck.subList(0, 10), first.ids)
        assertEquals(0, first.startPos)
    }

    @Test
    fun memoryGroupNeverTriggersRovingRefresh() {
        assertTrue(DeckSessionRules.canRefreshRoving(inMemoryGroup = false))
        assertFalse(DeckSessionRules.canRefreshRoving(inMemoryGroup = true))
    }
}

class ZoomPanRulesTest {
    @Test
    fun rubberBandFollowsDirectionAndNeverExceedsLimit() {
        val limit = 24f; val damp = 64f
        assertEquals(0f, ZoomPanRules.rubberBand(0f, limit, damp), 0f)
        val small = ZoomPanRules.rubberBand(10f, limit, damp)
        val large = ZoomPanRules.rubberBand(500f, limit, damp)
        assertTrue(small > 0f && large > small)
        assertTrue(large < limit)
        assertEquals(-small, ZoomPanRules.rubberBand(-10f, limit, damp), 0.0001f)
        assertTrue(ZoomPanRules.rubberBand(1_000_000f, limit, damp) <= limit)
    }

    @Test
    fun flingTargetIsHardClampedToPanBound() {
        assertEquals(300f, ZoomPanRules.flingTarget(50f, 4000f, 300f), 0f)
        assertEquals(-300f, ZoomPanRules.flingTarget(-50f, -4000f, 300f), 0f)
        assertEquals(290f, ZoomPanRules.flingTarget(290f, 0f, 300f), 0f)
        assertEquals(0f, ZoomPanRules.flingTarget(0f, 4000f, 0f), 0f)
    }

    @Test
    fun flingTargetMovesInVelocityDirectionAndStopsWithoutVelocity() {
        assertEquals(40f, ZoomPanRules.flingTarget(40f, 0f, 300f), 0f)
        val forward = ZoomPanRules.flingTarget(40f, 1000f, 300f)
        val backward = ZoomPanRules.flingTarget(40f, -1000f, 300f)
        assertTrue(forward > 40f && forward <= 300f)
        assertTrue(backward < 40f && backward >= -300f)
        assertEquals(forward - 40f, 40f - backward, 0.001f)
    }

    @Test
    fun flingDurationStaysWithin200To300Ms() {
        assertTrue(ZoomPanRules.FLING_MS in 200..300)
    }
}
