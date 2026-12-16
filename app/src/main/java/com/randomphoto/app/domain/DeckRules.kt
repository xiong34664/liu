package com.randomphoto.app.domain
import kotlin.random.Random
/** 随机分组牌堆规则（纯逻辑，可注入种子随机单测）。 */
object DeckRules {
    val GROUP_SIZES = listOf(10, 30, 50, 100)
    const val DEFAULT_GROUP_SIZE = 10
    fun normalizeGroupSize(value: Int): Int = if (value in GROUP_SIZES) value else DEFAULT_GROUP_SIZE
    /** 均匀 Fisher–Yates；换轮首张与上张相同则与下标 1..size-1 的随机位置交换一次。 */
    fun shuffle(ids: List<Long>, boundary: Long? = null, random: Random = Random.Default): List<Long> {
        val out = ids.toMutableList()
        for (i in out.lastIndex downTo 1) { val j = random.nextInt(i + 1); val tmp = out[i]; out[i] = out[j]; out[j] = tmp }
        return ensureBoundary(out, boundary, random)
    }
    fun candidates(scopeIds: List<Long>, pendingIds: Set<Long>): List<Long> = scopeIds.filter { it !in pendingIds }
    fun newRound(scopeIds: List<Long>, pendingIds: Set<Long>, boundary: Long?, random: Random = Random.Default): List<Long> =
        shuffle(candidates(scopeIds, pendingIds), boundary, random)
    fun ensureBoundary(ids: List<Long>, boundary: Long?, random: Random = Random.Default): List<Long> {
        if (ids.size <= 1 || boundary == null || ids[0] != boundary) return ids
        val out = ids.toMutableList(); val j = 1 + random.nextInt(out.size - 1)
        val tmp = out[0]; out[0] = out[j]; out[j] = tmp
        return out
    }
    fun slice(ids: List<Long>, start: Int, limit: Int): List<Long> =
        if (start < 0 || start >= ids.size || limit <= 0) emptyList() else ids.subList(start, minOf(ids.size, start + limit)).toList()
    fun parsePositions(value: String?): Set<Int> =
        value?.split(',')?.mapNotNull { it.trim().toIntOrNull() }?.filter { it >= 0 }?.toSet().orEmpty()
    fun formatPositions(positions: Set<Int>): String = positions.sorted().joinToString(",")
}
data class GroupTarget(val needsNewRound: Boolean, val startPos: Int, val size: Int, val ids: List<Long>)
data class GroupSummary(val total: Int, val viewed: Int, val pending: Int)
object DeckSessionRules {
    /** 下一组目标：仍在当前牌堆内按最新设置切片；牌堆耗尽则需新一轮。 */
    fun target(deck: List<Long>, groupStartPos: Int, groupSize: Int, setting: Int): GroupTarget {
        val nextStart = groupStartPos + groupSize
        if (nextStart >= deck.size) return GroupTarget(true, 0, 0, emptyList())
        val size = minOf(DeckRules.normalizeGroupSize(setting), deck.size - nextStart)
        return GroupTarget(false, nextStart, size, deck.subList(nextStart, nextStart + size).toList())
    }
    fun firstGroup(deck: List<Long>, setting: Int): GroupTarget {
        if (deck.isEmpty()) return GroupTarget(false, 0, 0, emptyList())
        val size = minOf(DeckRules.normalizeGroupSize(setting), deck.size)
        return GroupTarget(false, 0, size, deck.subList(0, size).toList())
    }
    fun resumeIndex(ids: List<Long>, savedIndex: Int, usable: (Long) -> Boolean): Int {
        if (ids.isEmpty()) return -1
        val start = savedIndex.coerceIn(0, ids.lastIndex)
        for (i in start until ids.size) if (usable(ids[i])) return i
        for (i in 0 until start) if (usable(ids[i])) return i
        return -1
    }
    fun nextUsableIndex(ids: List<Long>, fromExclusive: Int, usable: (Long) -> Boolean): Int {
        for (i in (fromExclusive + 1) until ids.size) if (usable(ids[i])) return i
        return -1
    }
    fun prevUsableIndex(ids: List<Long>, fromExclusive: Int, usable: (Long) -> Boolean): Int {
        for (i in (fromExclusive - 1) downTo 0) if (usable(ids[i])) return i
        return -1
    }
    fun canResume(hasSession: Boolean, roundPending: Boolean, groupStartPos: Int, groupSize: Int, deckSize: Int): Boolean =
        hasSession && !roundPending && groupSize > 0 && groupStartPos >= 0 && groupStartPos + groupSize <= deckSize
    fun summary(groupIds: List<Long>, groupSize: Int, viewedPositions: Set<Int>, pendingIds: Set<Long>): GroupSummary =
        GroupSummary(groupSize, viewedPositions.count { it in groupIds.indices }, groupIds.count { it in pendingIds })
}
/** 回忆组固定顺序列表：进入时锁定顺序，上下滑只移下标，看完一轮重置；不涉及每组张数/总结。 */
class MemoryGroupSequence(private val ids: List<Long>) {
    var index: Int = 0; private set
    var cycles: Int = 0; private set
    private val viewed = LinkedHashSet<Long>()
    val size: Int get() = ids.size
    fun current(): Long? = ids.getOrNull(index)
    fun reset(usable: (Long) -> Boolean): Long? {
        viewed.clear(); index = ids.indexOfFirst(usable)
        if (index < 0) { index = 0; return null }
        return ids[index].also { viewed.add(it) }
    }
    fun next(usable: (Long) -> Boolean): Long? {
        if (ids.isEmpty()) return null
        for (step in 1..ids.size) {
            val i = (index + step) % ids.size
            if (!usable(ids[i])) continue
            if (index + step >= ids.size) { viewed.clear(); cycles++ }
            index = i; viewed.add(ids[i]); return ids[i]
        }
        return null
    }
    fun prev(usable: (Long) -> Boolean): Long? {
        if (ids.isEmpty()) return null
        for (step in 1..ids.size) {
            val i = (index - step + ids.size * 2) % ids.size
            if (!usable(ids[i])) continue
            index = i; viewed.add(ids[i]); return ids[i]
        }
        return null
    }
    fun restore(id: Long, usable: (Long) -> Boolean): Long? {
        val i = ids.indexOf(id)
        if (i < 0 || !usable(id)) return null
        index = i; viewed.add(id); return id
    }
    fun viewedCount(usable: (Long) -> Boolean): Int = viewed.count(usable)
}
