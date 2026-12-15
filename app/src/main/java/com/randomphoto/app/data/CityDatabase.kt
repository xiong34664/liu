package com.randomphoto.app.data

import android.content.Context
import com.randomphoto.app.domain.CityIndex
import com.randomphoto.app.domain.CityPoint

/**
 * 随包内置的离线城市库（GeoNames cities15000，CC BY 4.0）。
 * 首次需要时才在 IO 线程加载资源，建立网格索引后常驻内存；不联网。
 */
object CityDatabase {
    private const val ASSET_NAME = "cities15000.tsv"

    @Volatile
    private var index: CityIndex? = null

    fun cityAt(context: Context, lat: Double, lng: Double): String? {
        if (lat.isNaN() || lng.isNaN()) return null
        val current = index ?: synchronized(this) {
            index ?: load(context.applicationContext).also { index = it }
        }
        return current.nearest(lat, lng)
    }

    private fun load(context: Context): CityIndex {
        val points = ArrayList<CityPoint>(35000)
        context.assets.open(ASSET_NAME).bufferedReader().useLines { lines ->
            lines.forEach { line ->
                val first = line.indexOf('\t')
                if (first <= 0) return@forEach
                val second = line.indexOf('\t', first + 1)
                if (second <= 0) return@forEach
                val lat = line.substring(0, first).toDoubleOrNull() ?: return@forEach
                val lng = line.substring(first + 1, second).toDoubleOrNull() ?: return@forEach
                val name = line.substring(second + 1).trim()
                if (name.isNotEmpty()) points.add(CityPoint(lat, lng, name))
            }
        }
        return CityIndex(points)
    }
}
