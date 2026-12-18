package com.randomphoto.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

class CityIndexTest {
    private val earthRadiusKm = 6371.0

    private fun haversineKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
        val dp = p2 - p1; val dl = Math.toRadians(lng2 - lng1)
        val s = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * earthRadiusKm * asin(sqrt(s.coerceIn(0.0, 1.0)))
    }

    private fun latForKm(km: Double): Double = Math.toDegrees(km / earthRadiusKm)

    private fun loadAsset(): List<CityPoint> {
        val candidates = listOf(
            File("src/main/assets/cities15000.tsv"),
            File("../app/src/main/assets/cities15000.tsv"),
            File("app/src/main/assets/cities15000.tsv"),
        )
        val file = candidates.firstOrNull { it.exists() }
        assertNotNull("cities15000.tsv asset should exist", file)
        val points = ArrayList<CityPoint>(4096)
        file!!.forEachLine { line ->
            val parts = line.split('\t')
            if (parts.size >= 6) points.add(CityPoint(parts[0].toDouble(), parts[1].toDouble(), parts[2], parts[5].toLongOrNull() ?: 0L))
        }
        return points
    }

    @Test
    fun picksNearestCity() {
        val index = CityIndex(
            listOf(
                CityPoint(30.2741, 120.1551, "杭州"),
                CityPoint(31.2304, 121.4737, "上海"),
                CityPoint(39.9042, 116.4074, "北京"),
            )
        )
        assertEquals("杭州", index.nearest(30.25, 120.17))
        assertEquals("上海", index.nearest(31.20, 121.50))
        assertEquals("北京", index.nearest(39.90, 116.40))
    }

    @Test
    fun suburbFallsBackToNearestCityWithinRadius() {
        val index = CityIndex(
            listOf(
                CityPoint(30.2741, 120.1551, "杭州"),
                CityPoint(31.2304, 121.4737, "上海"),
            )
        )
        assertEquals("杭州", index.nearest(30.55, 120.35))
    }

    @Test
    fun emptyIndexReturnsNull() {
        assertNull(CityIndex(emptyList()).nearest(30.0, 120.0))
    }

    @Test
    fun findsCityAcrossAntimeridian() {
        val east = CityIndex(listOf(CityPoint(0.0, 179.9, "东")))
        assertEquals("东", east.nearest(0.0, -179.9))
        val west = CityIndex(listOf(CityPoint(0.0, -179.9, "西")))
        assertEquals("西", west.nearest(0.0, 179.9))
    }

    @Test
    fun radiusLimitIs60KmAndBeyondIsUnknownCity() {
        val index = CityIndex(listOf(CityPoint(0.0, 0.0, "城", 1_000_000)))
        assertEquals("城", index.nearest(latForKm(59.99), 0.0))
        assertNull(index.nearest(latForKm(60.01), 0.0))
        assertEquals("未知地点", CityRules.cityOrUnknown(index, latForKm(80.0), 0.0))
        assertEquals("城", CityRules.cityOrUnknown(index, latForKm(10.0), 0.0))
        assertNull(CityRules.cityOrUnknown(index, Double.NaN, 0.0))
    }

    @Test
    fun populationBreaksNearTieButDistanceWinsBeyondTieWindow() {
        val index = CityIndex(
            listOf(
                CityPoint(0.0, 0.0, "小镇", 100),
                CityPoint(latForKm(3.0), 0.0, "大城", 1_000_000),
                CityPoint(latForKm(11.0), 0.0, "巨型城", 9_000_000),
            )
        )
        // 大城距查询 3km（≤5km 窗口）→ 人口消歧胜出；巨型城 11km 超出窗口，不参与消歧。
        assertEquals("大城", index.nearest(0.0, 0.0))

        val farOnly = CityIndex(
            listOf(
                CityPoint(0.0, 0.0, "小镇", 100),
                CityPoint(latForKm(6.0), 0.0, "大城", 1_000_000),
            )
        )
        // 大城 6km > 5km 窗口，距离优先 → 最近的小镇。
        assertEquals("小镇", farOnly.nearest(0.0, 0.0))
    }

    @Test
    fun bundledCityAssetIsChineseCityLevelAndResolvesSamples() {
        val points = loadAsset()
        assertTrue("expected Chinese city-level dataset", points.size in 500..4500)
        assertTrue("every bundled row must have a Chinese name", points.all { p -> p.name.any { it.code in 0x4E00..0x9FFF } })
        val names = points.map { it.name }.toSet()
        listOf("厦门", "上海", "深圳", "香港", "迪拜").forEach { assertTrue("missing $it", it in names) }
        listOf("浦东", "南头", "尖沙咀", "Dubai International Financial Centre").forEach { assertFalse("should be excluded: $it", it in names) }

        val index = CityIndex(points)
        assertEquals("厦门", index.nearest(24.4798, 118.0819))
        assertEquals("上海", index.nearest(31.23995, 121.50094)) // 浦东
        assertEquals("深圳", index.nearest(22.53557, 113.91564)) // 南山
        assertEquals("香港", index.nearest(22.30, 114.1667)) // 尖沙咀
        assertEquals("迪拜", index.nearest(25.2106, 55.27787)) // DIFC
        assertNull(index.nearest(0.0, -30.0))
        assertEquals("未知地点", CityRules.cityOrUnknown(index, 0.0, -30.0))
    }

    @Test
    fun pruningMatchesBruteForceAcrossGlobe() {
        val rng = kotlin.random.Random(123)
        val points = (0 until 400).map { CityPoint(rng.nextDouble(-85.0, 85.0), rng.nextDouble(-180.0, 180.0), "城市$it", rng.nextLong(0, 50_000_000)) }
        val index = CityIndex(points)
        fun reference(lat: Double, lng: Double): String? {
            val within = points.map { it to haversineKm(lat, lng, it.lat, it.lng) }.filter { it.second <= CityRules.MAX_RADIUS_KM }
            if (within.isEmpty()) return null
            val minKm = within.minOf { it.second }
            return within.filter { it.second <= minKm + CityRules.TIE_RADIUS_KM }
                .minWithOrNull(compareBy({ -it.first.population }, { it.second }))?.first?.name
        }
        val queries = listOf(-89.9 to 0.0, 89.9 to 179.9, 0.0 to -180.0, 0.0 to 179.9, 60.0 to 179.9) +
            (0 until 150).map { rng.nextDouble(-90.0, 90.0) to rng.nextDouble(-180.0, 180.0) } +
            points.take(100).map { it.lat + rng.nextDouble(-0.4, 0.4) to it.lng + rng.nextDouble(-0.4, 0.4) }
        for ((lat, lng) in queries) {
            assertEquals(reference(lat, lng), index.nearest(lat, lng))
        }
    }
}
