package com.randomphoto.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class AnniversaryRulesTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun at(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0, z: ZoneId = zone): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, z).toInstant().toEpochMilli()

    @Test
    fun matchesSameMonthDayFromPreviousYears() {
        val photos = listOf(
            GroupPhoto(1, "杭州", at(2023, 12, 17, 8, 0)),
            GroupPhoto(2, "上海", at(2023, 12, 17, 20, 0)),
            GroupPhoto(3, "成都", at(2023, 12, 18)),
            GroupPhoto(4, "北京", at(2023, 11, 17)),
        )
        val group = AnniversaryRules.group(photos, LocalDate.of(2026, 12, 17), zone)
        assertEquals("3 年前的今天 · 2 张", group!!.title)
        assertEquals(listOf(2L, 1L), group.photoIds)
    }

    @Test
    fun picksLatestHistoricalYearOnly() {
        val photos = listOf(
            GroupPhoto(1, null, at(2020, 5, 1)),
            GroupPhoto(2, null, at(2024, 5, 1)),
            GroupPhoto(3, null, at(2025, 5, 1)),
            GroupPhoto(4, null, at(2025, 5, 2)),
        )
        val group = AnniversaryRules.group(photos, LocalDate.of(2026, 5, 1), zone)
        assertEquals("1 年前的今天 · 1 张", group!!.title)
        assertEquals(listOf(3L), group.photoIds)
    }

    @Test
    fun excludesCurrentYearAndFutureDates() {
        val photos = listOf(
            GroupPhoto(1, null, at(2026, 12, 17)),
            GroupPhoto(2, null, at(2027, 12, 17)),
        )
        assertNull(AnniversaryRules.group(photos, LocalDate.of(2026, 12, 17), zone))
    }

    @Test
    fun noMatchReturnsNull() {
        val photos = listOf(GroupPhoto(1, null, at(2024, 3, 5)), GroupPhoto(2, null, at(2025, 3, 6)))
        assertNull(AnniversaryRules.group(photos, LocalDate.of(2026, 3, 7), zone))
        assertNull(AnniversaryRules.group(emptyList(), LocalDate.of(2026, 3, 7), zone))
    }

    @Test
    fun newYearBoundaryMatchesOnlySameMonthDay() {
        // 1 月 1 日只匹配往年 1 月 1 日，不把 12 月 31 日算进来。
        val photos = listOf(
            GroupPhoto(1, null, at(2025, 12, 31, 23, 59)),
            GroupPhoto(2, null, at(2025, 1, 1, 0, 1)),
        )
        val group = AnniversaryRules.group(photos, LocalDate.of(2026, 1, 1), zone)
        assertEquals("1 年前的今天 · 1 张", group!!.title)
        assertEquals(listOf(2L), group.photoIds)
    }

    @Test
    fun leapDayOnlyMatchesLeapYearPhotos() {
        val photos = listOf(
            GroupPhoto(1, null, at(2024, 2, 29)),
            GroupPhoto(2, null, at(2024, 2, 28)),
        )
        val onLeapDay = AnniversaryRules.group(photos, LocalDate.of(2028, 2, 29), zone)
        assertEquals("4 年前的今天 · 1 张", onLeapDay!!.title)
        assertEquals(listOf(1L), onLeapDay.photoIds)
        val noLeapHistory = listOf(GroupPhoto(3, null, at(2025, 2, 28)))
        assertNull(AnniversaryRules.group(noLeapHistory, LocalDate.of(2028, 2, 29), zone))
    }

    @Test
    fun usesLocalTimezoneForMonthDay() {
        val utc = ZoneId.of("UTC")
        // UTC 2024-12-17 20:00 在上海是 2024-12-18 04:00。
        val ts = at(2024, 12, 17, 20, 0, utc)
        val photo = listOf(GroupPhoto(1, null, ts))
        assertEquals(listOf(1L), AnniversaryRules.group(photo, LocalDate.of(2026, 12, 18), zone)!!.photoIds)
        assertNull(AnniversaryRules.group(photo, LocalDate.of(2026, 12, 17), zone))
        assertEquals(listOf(1L), AnniversaryRules.group(photo, LocalDate.of(2026, 12, 17), utc)!!.photoIds)
    }
}
