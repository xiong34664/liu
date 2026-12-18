package com.randomphoto.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CityRulesTest {
    @Test
    fun datasetVersionSkipsRecalcWhenCurrentOrNewer() {
        assertTrue(CityRules.needsRecalc(0))
        assertTrue(CityRules.needsRecalc(1))
        assertTrue(CityRules.needsRecalc(CityRules.DATASET_VERSION - 1))
        assertFalse(CityRules.needsRecalc(CityRules.DATASET_VERSION))
        assertFalse(CityRules.needsRecalc(CityRules.DATASET_VERSION + 1))
    }

    @Test
    fun planUpdatesOnlyRewritesChangedCityAndIsIdempotent() {
        val photos = listOf(
            CityRules.PhotoCity(1, 31.23995, 121.50094, "浦东"),
            CityRules.PhotoCity(2, 22.54554, 114.0683, "深圳"),
            CityRules.PhotoCity(3, 25.2106, 55.27787, null),
            CityRules.PhotoCity(4, Double.NaN, 0.0, "坏坐标"),
        )
        fun resolve(lat: Double, lng: Double): String? =
            if (lat.isNaN()) null
            else when {
                lng > 100 && lat > 30 -> "上海"
                lng > 100 -> "深圳"
                else -> "迪拜"
            }

        val first = CityRules.planCityUpdates(photos, ::resolve)
        assertEquals(listOf(1L, 3L), first.map { it.id })
        assertEquals(listOf("上海", "迪拜"), first.map { it.city })
        assertEquals(31.23995, first[0].lat, 0.0)
        assertEquals(121.50094, first[0].lng, 0.0)

        // 模拟写回后再次启动：版本未变、city 已更新，计划为空（幂等，不产生写库）。
        val updated = photos.map { p -> first.firstOrNull { it.id == p.id }?.let { p.copy(city = it.city) } ?: p }
        assertTrue(CityRules.planCityUpdates(updated, ::resolve).isEmpty())
    }
}
