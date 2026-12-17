package com.randomphoto.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class MemoryBrowseRulesTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    private fun at(year: Int, month: Int, day: Int): Long =
        ZonedDateTime.of(year, month, day, 12, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun group(city: String, month: String, latestMs: Long, other: Boolean = false, ids: List<Long> = listOf(1L)) =
        PhotoGroup(if (other) "其他回忆" else "${TimeRules.yearMonthLabel(month)} · $city", city, month, ids, latestMs, isOther = other)

    private val hz2023 = group("杭州", "2023-08", at(2023, 8, 9))
    private val cd2023 = group("成都", "2023-11", at(2023, 11, 2))
    private val sh2024 = group("上海", "2024-01", at(2024, 1, 3))
    private val unknown2022 = group("未知地点", "2022-05", at(2022, 5, 1))
    private val all = listOf(sh2024, cd2023, hz2023, unknown2022)

    @Test
    fun yearSectionsSortedDescendingAndPreserveOrderWithinYear() {
        val sections = MemoryBrowseRules.yearSections(all, zone)
        assertEquals(listOf(2024, 2023, 2022), sections.map { it.year })
        assertEquals(listOf("2024年1月 · 上海"), sections[0].groups.map { it.title })
        assertEquals(listOf("2023年11月 · 成都", "2023年8月 · 杭州"), sections[1].groups.map { it.title })
        assertEquals(listOf("2022年5月 · 未知地点"), sections[2].groups.map { it.title })
        assertEquals(emptyList<YearSection>(), MemoryBrowseRules.yearSections(emptyList(), zone))
    }

    @Test
    fun otherGroupBelongsToLatestPhotoYearAndKeepsPosition() {
        val other2023 = group("", "", at(2023, 2, 14), other = true)
        val sections = MemoryBrowseRules.yearSections(listOf(sh2024, hz2023, other2023), zone)
        assertEquals(listOf(2024, 2023), sections.map { it.year })
        assertEquals(listOf("2023年8月 · 杭州", "其他回忆"), sections[1].groups.map { it.title })
        // 跨年聚合组按最新照片年份归组。
        val other2025 = group("", "", at(2025, 6, 1), other = true)
        val cross = MemoryBrowseRules.yearSections(listOf(sh2024, hz2023, other2025), zone)
        assertEquals(listOf(2025, 2024, 2023), cross.map { it.year })
        assertEquals(listOf("其他回忆"), cross[0].groups.map { it.title })
    }

    @Test
    fun filtersByCityCaseInsensitiveTrimmed() {
        val london = group("London", "2023-08", at(2023, 8, 1))
        val groups = all + london
        assertEquals(listOf("2023年8月 · 杭州"), MemoryBrowseRules.filter(groups, "  杭州 ", zone).map { it.title })
        assertEquals(listOf("2023年8月 · London"), MemoryBrowseRules.filter(groups, "lOnDoN", zone).map { it.title })
        assertEquals(emptyList<PhotoGroup>(), MemoryBrowseRules.filter(groups, "北京", zone))
    }

    @Test
    fun filtersUnknownLocation() {
        assertEquals(listOf("2022年5月 · 未知地点"), MemoryBrowseRules.filter(all, "未知", zone).map { it.title })
        assertEquals(listOf("2022年5月 · 未知地点"), MemoryBrowseRules.filter(all, "未知地点", zone).map { it.title })
    }

    @Test
    fun filtersByYearAndMonthFormats() {
        assertEquals(listOf("2023年11月 · 成都", "2023年8月 · 杭州"), MemoryBrowseRules.filter(all, "2023", zone).map { it.title })
        assertEquals(listOf("2023年11月 · 成都", "2023年8月 · 杭州"), MemoryBrowseRules.filter(all, "2023年", zone).map { it.title })
        for (q in listOf("2023年8月", "2023-08", "2023/8", "2023.8", "8月", "2023 8月")) {
            assertEquals("query=$q", listOf("2023年8月 · 杭州"), MemoryBrowseRules.filter(all, q, zone).map { it.title })
        }
        assertEquals(listOf("2024年1月 · 上海"), MemoryBrowseRules.filter(all, "2024-1", zone).map { it.title })
    }

    @Test
    fun combinedCityAndDateQueryIsAnd() {
        assertEquals(listOf("2023年8月 · 杭州"), MemoryBrowseRules.filter(all, "杭州 2023", zone).map { it.title })
        assertEquals(listOf("2023年8月 · 杭州"), MemoryBrowseRules.filter(all, "2023年8月 杭州", zone).map { it.title })
        assertEquals(emptyList<PhotoGroup>(), MemoryBrowseRules.filter(all, "杭州 2024", zone))
        assertEquals(emptyList<PhotoGroup>(), MemoryBrowseRules.filter(all, "2023年8月 成都", zone))
    }

    @Test
    fun blankQueryReturnsAllAndNoMatchReturnsEmpty() {
        assertEquals(all, MemoryBrowseRules.filter(all, "", zone))
        assertEquals(all, MemoryBrowseRules.filter(all, "   ", zone))
        assertEquals(emptyList<PhotoGroup>(), MemoryBrowseRules.filter(all, "2020", zone))
        assertEquals(emptyList<PhotoGroup>(), MemoryBrowseRules.filter(emptyList(), "杭州", zone))
    }

    @Test
    fun otherGroupMatchesRepresentativeMonthButNotCity() {
        val other2023 = group("", "", at(2023, 8, 20), other = true)
        val groups = listOf(other2023, hz2023)
        assertEquals(listOf("其他回忆", "2023年8月 · 杭州"), MemoryBrowseRules.filter(groups, "2023-08", zone).map { it.title })
        assertEquals(listOf("2023年8月 · 杭州"), MemoryBrowseRules.filter(groups, "杭州", zone).map { it.title })
    }

    @Test
    fun invalidMonthTokenIsNotTreatedAsDateConstraint() {
        val query = MemoryBrowseRules.parseQuery("2023年13月")
        assertTrue(query.years.isEmpty())
        assertTrue(query.months.isEmpty())
        assertEquals(listOf("2023年13月"), query.cityTerms)
        assertFalse(MemoryBrowseRules.matches(hz2023, query, zone))
        assertTrue(MemoryBrowseRules.matches(hz2023, MemoryBrowseRules.parseQuery("  "), zone))
    }
}
