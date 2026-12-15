package com.randomphoto.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CityIndexTest {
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
    fun suburbFallsBackToNearestCity() {
        val index = CityIndex(
            listOf(
                CityPoint(30.2741, 120.1551, "杭州"),
                CityPoint(31.2304, 121.4737, "上海"),
            )
        )
        assertEquals("杭州", index.nearest(29.0, 118.0))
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
    fun bundledCityAssetHasChineseAndEnglishFallback() {
        val candidates = listOf(
            File("src/main/assets/cities15000.tsv"),
            File("../app/src/main/assets/cities15000.tsv"),
            File("app/src/main/assets/cities15000.tsv"),
        )
        val file = candidates.firstOrNull { it.exists() }
        assertNotNull("cities15000.tsv asset should exist", file)

        val points = ArrayList<CityPoint>(35000)
        var fallbackRows = 0
        file!!.forEachLine { line ->
            val parts = line.split('\t')
            if (parts.size == 3) {
                points.add(CityPoint(parts[0].toDouble(), parts[1].toDouble(), parts[2]))
                if (parts[2].none { it.code in 0x4E00..0x9FFF }) fallbackRows++
            }
        }
        assertTrue("expected GeoNames cities15000 rows", points.size > 30_000)
        assertTrue("expected English-name fallback rows", fallbackRows > 0)
        assertTrue(points.any { it.name == "杭州" })

        val index = CityIndex(points)
        assertEquals("杭州", index.nearest(30.2741, 120.1551))
        assertEquals("les Escaldes", index.nearest(42.5073, 1.5341))
    }
}
