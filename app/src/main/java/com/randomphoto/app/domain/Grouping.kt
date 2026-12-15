package com.randomphoto.app.domain

import java.time.ZoneId

/**
 * 回忆组基础分组规则（M1 仅数据规则与单测，列表 UI 留到 M2）：
 * 分组键 = 城市（无 GPS 归「未知地点」）+ 本地时区月份；
 * 同组 ≥3 张单独成组，不足 3 张统一归入「其他回忆」；按最近照片时间倒序。
 */
object GroupingRules {
    const val UNKNOWN_CITY = "未知地点"
    const val OTHER_TITLE = "其他回忆"
    const val MIN_GROUP_SIZE = 3

    fun group(photos: List<GroupPhoto>, zone: ZoneId = ZoneId.systemDefault()): List<PhotoGroup> {
        if (photos.isEmpty()) return emptyList()
        val buckets = LinkedHashMap<String, MutableList<GroupPhoto>>()
        for (photo in photos) {
            val city = photo.city?.takeIf { it.isNotBlank() } ?: UNKNOWN_CITY
            val month = TimeRules.monthKey(photo.takenAtMs, zone)
            buckets.getOrPut("$month|$city") { mutableListOf() }.add(photo)
        }
        val strong = mutableListOf<PhotoGroup>()
        val leftover = mutableListOf<GroupPhoto>()
        for ((key, items) in buckets) {
            val (month, city) = key.split('|', limit = 2)
            if (items.size >= MIN_GROUP_SIZE) {
                val sorted = items.sortedByDescending { it.takenAtMs }
                strong.add(
                    PhotoGroup(
                        title = "${TimeRules.yearMonthLabel(month)} · $city",
                        city = city,
                        month = month,
                        photoIds = sorted.map { it.id },
                        latestAtMs = sorted.first().takenAtMs,
                    )
                )
            } else {
                leftover.addAll(items)
            }
        }
        strong.sortByDescending { it.latestAtMs }
        if (leftover.isNotEmpty()) {
            val sorted = leftover.sortedByDescending { it.takenAtMs }
            strong.add(
                PhotoGroup(
                    title = OTHER_TITLE,
                    city = "",
                    month = "",
                    photoIds = sorted.map { it.id },
                    latestAtMs = sorted.first().takenAtMs,
                    isOther = true,
                )
            )
        }
        return strong
    }
}

data class GroupPhoto(
    val id: Long,
    val city: String?,
    val takenAtMs: Long,
)

data class PhotoGroup(
    val title: String,
    val city: String,
    val month: String,
    val photoIds: List<Long>,
    val latestAtMs: Long,
    val isOther: Boolean = false,
)
