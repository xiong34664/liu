package com.randomphoto.app.domain

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 照片时间回退规则：DATE_TAKEN -> DATE_ADDED -> DATE_MODIFIED。
 * 纯 Kotlin，不依赖 Android；展示按本地时区。
 */
object TimeRules {
    private val dateTimeFormatter = DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm", Locale.CHINA)
    private val dateFormatter = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA)
    private val clockFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    fun resolveTimestamp(dateTakenMs: Long?, dateAddedMs: Long?, dateModifiedMs: Long?): Long {
        if (dateTakenMs != null && dateTakenMs > 0L) return dateTakenMs
        if (dateAddedMs != null && dateAddedMs > 0L) return dateAddedMs
        if (dateModifiedMs != null && dateModifiedMs > 0L) return dateModifiedMs
        return 0L
    }

    fun formatDateTime(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        if (ms <= 0L) return ""
        return dateTimeFormatter.format(Instant.ofEpochMilli(ms).atZone(zone))
    }

    fun formatDate(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        if (ms <= 0L) return ""
        return dateFormatter.format(Instant.ofEpochMilli(ms).atZone(zone))
    }

    fun formatClock(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        if (ms <= 0L) return ""
        return clockFormatter.format(Instant.ofEpochMilli(ms).atZone(zone))
    }

    /** 本地时区的 yyyy-MM，用于月份分组。 */
    fun monthKey(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val date = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        return "${date.year}-${date.monthValue.toString().padStart(2, '0')}"
    }

    fun yearMonthLabel(monthKey: String): String {
        val parts = monthKey.split('-')
        if (parts.size != 2) return monthKey
        val year = parts[0].toIntOrNull() ?: return monthKey
        val month = parts[1].toIntOrNull() ?: return monthKey
        return "${year}年${month}月"
    }
}
