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

/**
 * 浏览流内存队列：保存预取候选与待删除集合；标记待删除只需从队列剔除并推进下一张，不查库。
 */
class StreamQueue<T>(private val idOf: (T) -> Long) {
    private val items = ArrayDeque<T>()
    private val pending = HashSet<Long>()

    fun reset(next: List<T>, pendingIds: Set<Long> = emptySet()) {
        items.clear()
        items.addAll(next)
        pending.clear()
        pending.addAll(pendingIds)
    }

    fun clear() = items.clear()

    fun setPending(pendingIds: Set<Long>) {
        pending.clear()
        pending.addAll(pendingIds)
    }

    fun markPending(id: Long) {
        pending.add(id)
        items.removeAll { idOf(it) == id }
    }

    fun restorePending(id: Long) {
        pending.remove(id)
    }

    fun upcoming(limit: Int = 3): List<T> =
        items.asSequence().filter { idOf(it) !in pending }.take(limit).toList()

    /** 取出下一张可用照片；跳过待删除、excludeId 与 allowed 拒绝项。 */
    fun next(excludeId: Long? = null, allowed: (T) -> Boolean = { true }): T? {
        while (items.isNotEmpty()) {
            val item = items.removeFirst()
            val id = idOf(item)
            if (id == excludeId || id in pending || !allowed(item)) continue
            return item
        }
        return null
    }
}
