package com.randomphoto.app.domain

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class CityPoint(val lat: Double, val lng: Double, val name: String)

/**
 * 离线最近城市索引：1° 网格 + 环形扩展 + 距离下界剪枝，查询不扫描全量城市。
 */
class CityIndex(points: List<CityPoint>) {
    private val count = points.size
    private val lats = DoubleArray(count) { Math.toRadians(points[it].lat) }
    private val lngs = DoubleArray(count) { Math.toRadians(points[it].lng) }
    private val names = Array(count) { points[it].name }

    private val cells: Map<Int, IntArray>

    init {
        val buckets = HashMap<Int, MutableList<Int>>()
        for (i in 0 until count) {
            val key = cellKey(points[i].lat, points[i].lng)
            buckets.getOrPut(key) { ArrayList() }.add(i)
        }
        cells = buckets.mapValues { it.value.toIntArray() }
    }

    fun nearest(lat: Double, lng: Double): String? {
        if (count == 0 || lat.isNaN() || lng.isNaN()) return null
        val qLat = lat.coerceIn(-90.0, 90.0)
        val qLng = normalizeLng(lng)
        val latCell = floor(qLat).toInt().coerceIn(-90, 89)
        val lngCell = floor(normalizeLng(qLng)).toInt().coerceIn(-180, 179)
        val qLatRad = Math.toRadians(qLat)
        val qLngRad = Math.toRadians(qLng)

        var bestIndex = -1
        var bestKm = Double.MAX_VALUE

        fun checkCell(cellLat: Int, cellLng: Int) {
            if (cellLat < -90 || cellLat > 89) return
            val bucket = cells[cellKeyOfCell(cellLat, normalizeLngCell(cellLng))] ?: return
            for (idx in bucket) {
                val d = distanceKm(qLatRad, qLngRad, lats[idx], lngs[idx])
                if (d < bestKm) {
                    bestKm = d
                    bestIndex = idx
                }
            }
        }

        var r = 0
        while (r <= 360) {
            if (r > 0 && bestIndex >= 0) {
                // 第 r 圈任一网格距查询点的最小纬度/经度差至少 (r-1)°；
                // 该圈覆盖的最高纬度决定经度方向的最小物理距离。
                val maxAbsLat = min(90.0, abs(qLat) + r + 1)
                val lowerBoundKm = (r - 1) * 111.195 * cos(Math.toRadians(maxAbsLat))
                if (lowerBoundKm >= bestKm) break
            }
            if (r == 0) {
                checkCell(latCell, lngCell)
            } else {
                for (dLng in -r..r) {
                    checkCell(latCell - r, lngCell + dLng)
                    checkCell(latCell + r, lngCell + dLng)
                }
                for (dLat in -r + 1..r - 1) {
                    checkCell(latCell + dLat, lngCell - r)
                    checkCell(latCell + dLat, lngCell + r)
                }
            }
            r++
        }
        return if (bestIndex >= 0) names[bestIndex] else null
    }

    private fun distanceKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = lat2 - lat1
        val dLng = lng2 - lng1
        val s = sin(dLat / 2) * sin(dLat / 2) +
            cos(lat1) * cos(lat2) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * EARTH_RADIUS_KM * asin(sqrt(s.coerceIn(0.0, 1.0)))
    }

    private fun normalizeLng(lng: Double): Double {
        val wrapped = ((lng + 180.0) % 360.0 + 360.0) % 360.0
        return wrapped - 180.0
    }

    private fun normalizeLngCell(lngCell: Int): Int {
        val wrapped = ((lngCell + 180) % 360 + 360) % 360
        return wrapped - 180
    }

    private fun cellKey(lat: Double, lng: Double): Int {
        val latCell = floor(lat.coerceIn(-90.0, 89.999999)).toInt()
        val lngCell = floor(normalizeLng(lng)).toInt().coerceIn(-180, 179)
        return cellKeyOfCell(latCell, lngCell)
    }

    private fun cellKeyOfCell(latCell: Int, lngCell: Int): Int =
        (latCell + 90) * 360 + (lngCell + 180)

    private companion object {
        const val EARTH_RADIUS_KM = 6371.0
    }
}
