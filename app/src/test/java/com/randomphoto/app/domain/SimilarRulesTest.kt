package com.randomphoto.app.domain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SimilarRulesTest {
    private fun photo(
        id: Long, time: Long = 1_000_000L + id, hash: Long? = 0L, width: Int = 4000, height: Int = 3000,
        size: Long = 2_000_000L, bucket: String = "camera",
    ) = SimilarPhoto(id, bucket, width, height, size, time, hash)

    private fun flipBits(bits: Int): Long = (if (bits >= 64) -1L else (1L shl bits) - 1L)

    @Test fun dHashAlternatingRowsDeterministic() {
        val a = IntArray(72) { i -> if (i % 9 % 2 == 0) 255 else 0 }
        val expected = 0x5555555555555555L
        assertEquals(expected, DHashRules.hash(a))
        assertEquals(expected, DHashRules.hash(a))
        val inverted = IntArray(72) { i -> if (i % 9 % 2 == 0) 0 else 255 }
        assertEquals(expected.inv(), DHashRules.hash(inverted))
        // 每行左亮于右 -> 64 位全 1
        val descending = IntArray(72) { i -> 200 - (i % 9) * 10 }
        assertEquals(-1L, DHashRules.hash(descending))
        // 每行左暗于右 -> 全 0
        val ascending = IntArray(72) { i -> (i % 9) * 10 }
        assertEquals(0L, DHashRules.hash(ascending))
        // 整体亮度平移不改变相邻比较结果
        val shifted = IntArray(72) { i -> a[i] / 2 }
        assertEquals(expected, DHashRules.hash(shifted))
    }
    @Test fun hammingDistanceBoundaries() {
        assertEquals(0, DHashRules.hamming(0L, 0L))
        assertEquals(1, DHashRules.hamming(0L, 1L))
        assertEquals(1, DHashRules.hamming(0L, 1L shl 63))
        assertEquals(64, DHashRules.hamming(0L, -1L))
        assertEquals(64, DHashRules.hamming(0x5555555555555555L, 0x5555555555555555L.inv()))
        assertEquals(8, DHashRules.hamming(0L, flipBits(8)))
        assertEquals(9, DHashRules.hamming(0L, flipBits(9)))
    }
    @Test fun clusterTimeBoundary60s() {
        val base = 10_000_000L
        val atBoundary = SimilarRules.cluster(
            listOf(photo(1, time = base, hash = 0L), photo(2, time = base + 60_000L, hash = 0L)),
            emptySet(), allScope = true, buckets = emptySet(),
        )
        assertEquals(1, atBoundary.size)
        assertEquals(2, atBoundary[0].count)
        assertEquals(60_000L, SimilarRules.MAX_TIME_GAP_MS)
        val overBoundary = SimilarRules.cluster(
            listOf(photo(1, time = base, hash = 0L), photo(2, time = base + 60_001L, hash = 0L)),
            emptySet(), allScope = true, buckets = emptySet(),
        )
        assertTrue(overBoundary.isEmpty())
    }
    @Test fun clusterHammingBoundary8() {
        val base = 10_000_000L
        val atThreshold = SimilarRules.cluster(
            listOf(photo(1, time = base, hash = 0L), photo(2, time = base + 1_000L, hash = flipBits(8))),
            emptySet(), allScope = true, buckets = emptySet(),
        )
        assertEquals(1, atThreshold.size)
        assertEquals(2, atThreshold[0].count)
        assertEquals(8, SimilarRules.MAX_HAMMING_DISTANCE)
        val overThreshold = SimilarRules.cluster(
            listOf(photo(1, time = base, hash = 0L), photo(2, time = base + 1_000L, hash = flipBits(9))),
            emptySet(), allScope = true, buckets = emptySet(),
        )
        assertTrue(overThreshold.isEmpty())
    }
    @Test fun singlePhotoDoesNotFormGroup() {
        assertTrue(SimilarRules.cluster(listOf(photo(1)), emptySet(), allScope = true, buckets = emptySet()).isEmpty())
        assertTrue(SimilarRules.cluster(emptyList(), emptySet(), allScope = true, buckets = emptySet()).isEmpty())
        // 无 hash 的照片不参与
        assertTrue(SimilarRules.cluster(listOf(photo(1, hash = null), photo(2, hash = null)), emptySet(), allScope = true, buckets = emptySet()).isEmpty())
    }
    @Test fun clusterDoesNotChainByHashOrTime() {
        val base = 10_000_000L
        // hash 链：A-B=8, B-C=8, A-C=16；种子锚定只聚 A、B，C 单张不成组
        val hashChain = SimilarRules.cluster(
            listOf(photo(1, time = base, hash = 0L), photo(2, time = base + 10_000L, hash = flipBits(8)), photo(3, time = base + 20_000L, hash = flipBits(16))),
            emptySet(), allScope = true, buckets = emptySet(),
        )
        assertEquals(1, hashChain.size)
        assertEquals(setOf(1L, 2L), hashChain[0].photoIds.toSet())
        // 时间链：A-B=50s, B-C=50s, A-C=100s；A 只吸收 60s 内的 B，C 单张不成组
        val timeChain = SimilarRules.cluster(
            listOf(photo(1, time = base, hash = 0L), photo(2, time = base + 50_000L, hash = 0L), photo(3, time = base + 100_000L, hash = 0L)),
            emptySet(), allScope = true, buckets = emptySet(),
        )
        assertEquals(1, timeChain.size)
        assertEquals(setOf(1L, 2L), timeChain[0].photoIds.toSet())
    }
    @Test fun suggestKeepOrderResolutionSizeTimeThenId() {
        val photos = listOf(
            photo(1, width = 4000, height = 3000, size = 3_000_000L, time = 500L),
            photo(2, width = 4032, height = 3024, size = 2_000_000L, time = 100L), // 分辨率最高
            photo(3, width = 4000, height = 3000, size = 4_000_000L, time = 400L), // 同分辨率，体积更大
            photo(4, width = 4000, height = 3000, size = 3_000_000L, time = 900L), // 同分辨率同体积，时间更新
            photo(5, width = 4000, height = 3000, size = 3_000_000L, time = 500L), // 全相同，id 升序
        )
        assertEquals(listOf(2L, 3L, 4L, 1L, 5L), SimilarRules.suggestKeepOrder(photos).map { it.id })
    }
    @Test fun clusterFiltersPendingScopeAndSortsGroups() {
        val base = 10_000_000L
        val photos = listOf(
            photo(1, time = base, hash = 0L, bucket = "camera"),
            photo(2, time = base + 1_000L, hash = 0L, bucket = "camera"),
            photo(3, time = base + 2_000L, hash = 0L, bucket = "camera"), // 待删除 -> 剩余 1,2 成组
            photo(4, time = base + 500_000L, hash = 0L, bucket = "camera"),
            photo(5, time = base + 501_000L, hash = 0L, bucket = "camera"),
            photo(6, time = base + 900_000L, hash = 0L, bucket = "screenshots"), // 范围外
            photo(7, time = base + 901_000L, hash = 0L, bucket = "screenshots"),
        )
        val all = SimilarRules.cluster(photos, setOf(3L), allScope = true, buckets = emptySet())
        assertEquals(3, all.size)
        assertEquals(listOf(7L, 6L), all[0].photoIds) // 新组在前
        assertEquals(listOf(5L, 4L), all[1].photoIds) // 同分辨率/大小/时间新→旧
        assertEquals(listOf(2L, 1L), all[2].photoIds)
        assertTrue(all.none { 3L in it.photoIds })
        val scoped = SimilarRules.cluster(photos, setOf(3L), allScope = false, buckets = setOf("camera", "screenshots"))
        assertEquals(3, scoped.size)
        val screenshotsOnly = SimilarRules.cluster(photos, emptySet(), allScope = false, buckets = setOf("screenshots"))
        assertEquals(1, screenshotsOnly.size)
        assertEquals(listOf(7L, 6L), screenshotsOnly[0].photoIds)
        // 待删过滤后不足 2 张不成组
        assertTrue(SimilarRules.cluster(photos, setOf(2L, 3L), allScope = false, buckets = setOf("camera")).none { 3L in it.photoIds })
        val cameraAfterPending = SimilarRules.cluster(photos, setOf(2L, 3L), allScope = false, buckets = setOf("camera"))
        assertEquals(1, cameraAfterPending.size)
        assertEquals(listOf(5L, 4L), cameraAfterPending[0].photoIds)
    }
    @Test fun groupCountAndPhotoCounts() {
        val base = 10_000_000L
        val photos = listOf(
            photo(1, time = base, hash = 0L), photo(2, time = base + 5_000L, hash = 0L), photo(3, time = base + 9_000L, hash = 0L),
            photo(4, time = base + 200_000L, hash = 0L), photo(5, time = base + 205_000L, hash = 0L),
            photo(6, time = base + 400_000L, hash = 0L),
        )
        val groups = SimilarRules.cluster(photos, emptySet(), allScope = true, buckets = emptySet())
        assertEquals(2, groups.size)
        assertEquals(listOf(2, 3), groups.map { it.count }) // 按组最新时间倒序
        assertEquals(5, groups.sumOf { it.count })
        assertEquals(6L, photos.first { it.id == 6L }.id)
        assertFalse(groups.any { 6L in it.photoIds })
    }
}
