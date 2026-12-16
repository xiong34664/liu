package com.randomphoto.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun formatsChineseDateTime() {
        val ts = at(2024, 1, 3, 14, 13)
        assertEquals("2024年1月3日 14:13", TimeRules.formatDateTime(ts, zone))
        assertEquals("2024年1月3日", TimeRules.formatDate(ts, zone))
        assertEquals("14:13", TimeRules.formatClock(ts, zone))
        assertEquals("", TimeRules.formatDateTime(0L, zone))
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
        assertEquals("2024年1月3日 14:13", TimeRules.formatDateTime(parsed!!))
        assertNull(PhotoFormat.parseExifDateTime("not a date"))
        assertNull(PhotoFormat.parseExifDateTime(null))
    }
}

class RecentSeenRulesTest {
    @Test
    fun capacityIsMinOf300And80Percent() {
        assertEquals(0, RecentSeenRules.capacity(0))
        assertEquals(0, RecentSeenRules.capacity(1))
        assertEquals(8, RecentSeenRules.capacity(10))
        assertEquals(80, RecentSeenRules.capacity(100))
        assertEquals(299, RecentSeenRules.capacity(374))
        assertEquals(300, RecentSeenRules.capacity(375))
        assertEquals(300, RecentSeenRules.capacity(10_000))
    }

    @Test
    fun trimDropsOldestBySeq() {
        val entries = listOf(
            SeenEntry(10, 4),
            SeenEntry(11, 1),
            SeenEntry(12, 3),
            SeenEntry(13, 2),
        )
        assertEquals(setOf(11L, 13L), RecentSeenRules.idsToTrim(entries, 2).toSet())
        assertEquals(emptyList<Long>(), RecentSeenRules.idsToTrim(entries, 4))
        assertEquals(setOf(10L, 11L, 12L, 13L), RecentSeenRules.idsToTrim(entries, 0).toSet())
    }

    @Test
    fun nextSeqIsMonotonic() {
        assertEquals(1L, RecentSeenRules.nextSeq(emptyList()))
        assertEquals(8L, RecentSeenRules.nextSeq(listOf(3L, 7L, 1L)))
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

class StreamQueueTest {
    @Test
    fun markPendingRemovesFromQueueAndAdvanceSkipsPending() {
        val queue = StreamQueue<Long> { it }
        queue.reset(listOf(1L, 2L, 3L, 4L), pendingIds = setOf(2L))
        assertEquals(listOf(1L, 3L, 4L), queue.upcoming(3))
        assertEquals(1L, queue.next())
        assertEquals(3L, queue.next())
        queue.markPending(4L)
        assertEquals(emptyList<Long>(), queue.upcoming())
        assertNull(queue.next())
        queue.restorePending(4L)
        queue.reset(listOf(1L, 4L, 5L), pendingIds = setOf(4L))
        assertEquals(5L, queue.next(excludeId = 1L))
        assertNull(queue.next())
    }
}
