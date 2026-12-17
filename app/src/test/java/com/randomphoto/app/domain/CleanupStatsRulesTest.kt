package com.randomphoto.app.domain

import com.randomphoto.app.data.CleanupStatEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class CleanupStatsRulesTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")

    @Test
    fun monthKeyUsesLocalTimezoneAtYearBoundary() {
        val lastSecondOfDec = java.time.Instant.parse("2025-12-31T15:59:59Z").toEpochMilli()
        val firstSecondOfJan = java.time.Instant.parse("2025-12-31T16:00:00Z").toEpochMilli()
        assertEquals("2025-12", CleanupStatsRules.monthKey(lastSecondOfDec, shanghai))
        assertEquals("2026-01", CleanupStatsRules.monthKey(firstSecondOfJan, shanghai))
        assertEquals("2025", CleanupStatsRules.yearKey("2025-12"))
        assertEquals("2026", CleanupStatsRules.yearKey("2026-01"))
    }

    @Test
    fun aggregatesByMonthAndYearAcrossYearBoundary() {
        val stats = listOf(
            CleanupMonthStat("2025-12", 2, 1000L),
            CleanupMonthStat("2026-01", 3, 3000L),
            CleanupMonthStat("2026-01", 1, 500L),
            CleanupMonthStat("2026-02", 4, 4000L),
        )
        assertEquals(CleanupTotals(10, 8500L), CleanupStatsRules.sum(stats))
        assertEquals(CleanupTotals(4, 3500L), CleanupStatsRules.forMonth(stats, "2026-01"))
        assertEquals(CleanupTotals(0, 0L), CleanupStatsRules.forMonth(stats, "2026-03"))
        assertEquals(CleanupTotals(8, 7500L), CleanupStatsRules.forYear(stats, "2026"))
        assertEquals(CleanupTotals(2, 1000L), CleanupStatsRules.forYear(stats, "2025"))
        assertEquals(CleanupTotals(0, 0L), CleanupStatsRules.forYear(stats, "2024"))
    }

    @Test
    fun emptyDataAggregatesToZero() {
        assertEquals(CleanupTotals(0, 0L), CleanupStatsRules.sum(emptyList()))
        assertEquals(CleanupTotals(0, 0L), CleanupStatsRules.forMonth(emptyList(), "2026-01"))
        assertEquals(CleanupTotals(0, 0L), CleanupStatsRules.forYear(emptyList(), "2026"))
        assertEquals("已清理 0 张 · 估算释放 0 B", CleanupStatsRules.summaryLine(CleanupTotals(0, 0L)))
    }

    @Test
    fun formatBytesForAllUnits() {
        assertEquals("0 B", CleanupStatsRules.formatBytes(0L))
        assertEquals("512 B", CleanupStatsRules.formatBytes(512L))
        assertEquals("1.0 KB", CleanupStatsRules.formatBytes(1024L))
        assertEquals("1.5 KB", CleanupStatsRules.formatBytes(1536L))
        assertEquals("1.0 MB", CleanupStatsRules.formatBytes(1024L * 1024L))
        assertEquals("45.2 MB", CleanupStatsRules.formatBytes((45.2 * 1024 * 1024).toLong()))
        assertEquals("2.0 GB", CleanupStatsRules.formatBytes(2L * 1024 * 1024 * 1024))
        assertEquals("0 B", CleanupStatsRules.formatBytes(-5L))
    }

    @Test
    fun recordCountsKnownIdsOnceAndClampsUnknownSizes() {
        val nowMs = java.time.Instant.parse("2026-01-15T04:00:00Z").toEpochMilli()
        val sizes = mapOf(1L to 1000L, 2L to -10L, 3L to 0L)
        val stat = CleanupStatsRules.record(listOf(1L, 1L, 2L, 3L, 99L), sizes, nowMs, shanghai)
        assertNotNull(stat)
        assertEquals("2026-01", stat!!.monthKey)
        assertEquals(3, stat.count)
        assertEquals(1000L, stat.bytes)
    }

    @Test
    fun recordReturnsNullWhenNothingWritable() {
        val nowMs = java.time.Instant.parse("2026-01-15T04:00:00Z").toEpochMilli()
        assertNull(CleanupStatsRules.record(emptyList(), mapOf(1L to 100L), nowMs, shanghai))
        assertNull(CleanupStatsRules.record(listOf(9L, 10L), mapOf(1L to 100L), nowMs, shanghai))
    }

    @Test
    fun summaryCopyKeepsCaliberNote() {
        assertEquals("已清理 12 张 · 估算释放 45.2 MB",
            CleanupStatsRules.summaryLine(CleanupTotals(12, (45.2 * 1024 * 1024).toLong())))
        assertEquals("已移入系统回收站 · 估算释放空间", CleanupStatsRules.CALIBER_NOTE)
    }

    @Test
    fun migrationSqlMatchesEntityTableAndColumns() {
        val sql = CleanupStatsRules.CREATE_TABLE_SQL
        assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS `cleanup_stat`"))
        assertTrue(sql.contains("PRIMARY KEY(`monthKey`)"))
        val columns = CleanupStatEntity::class.java.declaredFields
            .filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) }.map { it.name }.toSet()
        assertEquals(setOf("monthKey", "count", "bytes"), columns)
        columns.forEach { assertTrue("missing column $it", sql.contains("`$it`")) }
        assertTrue(sql.contains("`monthKey` TEXT NOT NULL"))
        assertTrue(sql.contains("`count` INTEGER NOT NULL"))
        assertTrue(sql.contains("`bytes` INTEGER NOT NULL"))
    }
}
