package com.randomphoto.app.domain

/**
 * 「最近已看队列」规则：容量 K = min(300, 范围内总数 × 80%)；超出容量淘汰最早记录。
 */
object RecentSeenRules {
    const val MAX_CAPACITY = 300
    const val CAPACITY_RATIO = 0.8

    fun capacity(totalInScope: Int): Int {
        if (totalInScope <= 0) return 0
        return minOf(MAX_CAPACITY, (totalInScope * CAPACITY_RATIO).toInt())
    }

    /** 返回超出容量、应被删除的最旧记录 id（seq 越小越旧）。 */
    fun idsToTrim(entries: List<SeenEntry>, capacity: Int): List<Long> {
        if (capacity <= 0) return entries.map { it.photoId }
        if (entries.size <= capacity) return emptyList()
        return entries.sortedByDescending { it.seq }.drop(capacity).map { it.photoId }
    }

    fun nextSeq(existingSeqs: List<Long>): Long = (existingSeqs.maxOrNull() ?: 0L) + 1L
}

data class SeenEntry(val photoId: Long, val seq: Long)
