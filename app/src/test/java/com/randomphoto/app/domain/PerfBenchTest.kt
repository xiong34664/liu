package com.randomphoto.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId
import kotlin.random.Random

/** 可复现的 domain 热路径基准：仅打印耗时并校验结果正确，不依赖真机。 */
class PerfBenchTest {
    private fun ms(block: () -> Unit): Double {
        repeat(2) { block() }
        val t0 = System.nanoTime()
        repeat(5) { block() }
        return (System.nanoTime() - t0) / 1e6 / 5
    }

    @Test
    fun domainHotPaths() {
        val deckScope = (1L..10_000L).toList()
        val pending = (1L..500L step 7).toSet()
        val tDeck = ms { DeckRules.newRound(deckScope, pending, 42L, Random(7)) }
        val deck = DeckRules.newRound(deckScope, pending, 42L, Random(7))
        val tTarget = ms {
            repeat(1000) {
                val g = DeckSessionRules.firstGroup(deck, 30)
                DeckSessionRules.target(deck, g.startPos, g.size, 30)
            }
        }
        val tSummary = ms {
            val ids = deck.subList(0, 100)
            repeat(10_000) { DeckSessionRules.summary(ids, 100, setOf(0, 1, 2, 3), pending) }
        }
        val photos = List(10_000) { i ->
            GroupPhoto(i.toLong(), if (i % 5 == 0) null else "城市${i % 40}", 1_700_000_000_000L + i * 60_000L)
        }
        val tGroup = ms { GroupingRules.group(photos, ZoneId.of("Asia/Shanghai")) }
        val tFormat = ms {
            repeat(20_000) {
                PhotoFormat.formatFileInfo(4032, 3024, 2_400_000, "image/jpeg", "IMG_1.jpg", it % 3 == 0, it % 5 == 0)
                PhotoFormat.formatCameraParams(24.0, 1.8, 1.0 / 125.0, 64)
            }
        }
        val tExifParse = ms { repeat(5_000) { PhotoFormat.parseExifDateTime("2024:01:03 14:13:05") } }
        val similarPhotos = List(10_000) { i ->
            val burst = i / 5
            SimilarPhoto(i.toLong(), "camera", 4032, 3024, 2_000_000L + i, 1_700_000_000_000L + burst * 120_000L + (i % 5) * 1_000L, (burst % 7).toLong() * 17L)
        }
        val tSimilarCluster = ms { SimilarRules.cluster(similarPhotos, emptySet(), allScope = true, buckets = emptySet()) }
        val similarGroups = SimilarRules.cluster(similarPhotos, emptySet(), allScope = true, buckets = emptySet())

        val points = loadBundledPoints()
        val tIndexBuild = ms { CityIndex(points) }
        val index = CityIndex(points)
        val rng = Random(11)
        val queries = List(2_000) { randomPoint(rng) }
        val tNearest = ms { queries.forEach { index.nearest(it.first, it.second) } }
        val groups = GroupingRules.group(photos, ZoneId.of("Asia/Shanghai"))
        assertTrue(deck.isNotEmpty())
        assertTrue(groups.isNotEmpty())
        assertEquals("杭州", index.nearest(30.2741, 120.1551))
        assertEquals(2_000, similarGroups.size)

        println(
            "BENCH deckRoundMs=${"%.2f".format(tDeck)} targetSlice1000Ms=${"%.2f".format(tTarget)} " +
                "summary10kMs=${"%.2f".format(tSummary)} group10kMs=${"%.2f".format(tGroup)} " +
                "format20kMs=${"%.2f".format(tFormat)} exifParse5kMs=${"%.2f".format(tExifParse)} " +
                "cityBuildMs=${"%.2f".format(tIndexBuild)} nearest2kMs=${"%.2f".format(tNearest)} " +
                "similarCluster10kMs=${"%.2f".format(tSimilarCluster)}"
        )
    }

    private fun randomPoint(rng: Random): Pair<Double, Double> =
        rng.nextDouble(-60.0, 60.0) to rng.nextDouble(-179.0, 179.0)

    private fun loadBundledPoints(): List<CityPoint> {
        val candidates = listOf(
            File("src/main/assets/cities15000.tsv"),
            File("../app/src/main/assets/cities15000.tsv"),
            File("app/src/main/assets/cities15000.tsv"),
        )
        val file = candidates.firstOrNull { it.exists() } ?: error("cities15000.tsv missing")
        val points = ArrayList<CityPoint>(4096)
        file.forEachLine { line ->
            val parts = line.split('\t')
            if (parts.size >= 6) points.add(CityPoint(parts[0].toDouble(), parts[1].toDouble(), parts[2], parts[5].toLongOrNull() ?: 0L))
        }
        return points
    }
}
