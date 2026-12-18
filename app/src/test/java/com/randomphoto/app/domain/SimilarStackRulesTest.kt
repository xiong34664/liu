package com.randomphoto.app.domain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimilarStackRulesTest {
    private fun photo(id: Long, time: Long = 1_000_000L + id, hash: Long = 0L, width: Int = 4000, height: Int = 3000, size: Long = 2_000_000L) =
        SimilarPhoto(id, "camera", width, height, size, time, hash)

    @Test fun slotsByGroupSize() {
        assertTrue(SimilarStackRules.slotsFor(1).isEmpty())
        assertEquals(listOf(StackSlot.F, StackSlot.R), SimilarStackRules.slotsFor(2))
        assertEquals(listOf(StackSlot.F, StackSlot.R, StackSlot.L), SimilarStackRules.slotsFor(3))
        assertEquals(listOf(StackSlot.F, StackSlot.R, StackSlot.L, StackSlot.P, StackSlot.NX), SimilarStackRules.slotsFor(4))
        assertEquals(5, SimilarStackRules.slotsFor(9).size)
    }

    @Test fun slotVariantsCycleAroundSuggestedOrder() {
        assertEquals(0, SimilarStackRules.variant(5, 0, StackSlot.F))
        assertEquals(1, SimilarStackRules.variant(5, 0, StackSlot.R))
        assertEquals(2, SimilarStackRules.variant(5, 0, StackSlot.L))
        assertEquals(4, SimilarStackRules.variant(5, 0, StackSlot.P))
        assertEquals(3, SimilarStackRules.variant(5, 0, StackSlot.NX))
        // 循环：front=4 时 R 回到 0，P 为 3
        assertEquals(0, SimilarStackRules.variant(5, 4, StackSlot.R))
        assertEquals(3, SimilarStackRules.variant(5, 4, StackSlot.P))
        // N=4 时隐藏 P 与 NX 指向同一张（k-1 == k+3 mod 4）
        assertEquals(3, SimilarStackRules.variant(4, 0, StackSlot.P))
        assertEquals(3, SimilarStackRules.variant(4, 0, StackSlot.NX))
    }

    @Test fun nextFrontFollowsDirectionAndWraps() {
        assertEquals(1, SimilarStackRules.nextFront(0, 3, forward = true))
        assertEquals(0, SimilarStackRules.nextFront(2, 3, forward = true))
        assertEquals(2, SimilarStackRules.nextFront(0, 3, forward = false))
        assertEquals(1, SimilarStackRules.nextFront(0, 2, forward = false))
        assertEquals(1, SimilarStackRules.nextFront(0, 2, forward = true))
    }

    @Test fun dragPosesFollowFingerAndPrePositionNextCard() {
        val n5 = SimilarStackRules.dragPoses(5, -22f, reduced = false)
        val f = n5.getValue(StackSlot.F)
        assertEquals(-22f, f.txDp, 0.001f)
        assertEquals(SimilarStackRules.dragRotation(-22f), f.rot, 0.001f)
        assertEquals(1.01f, f.scale, 0.001f)
        assertEquals(1f, f.alpha, 0f)
        assertEquals(0f, f.dim, 0f)
        val r = n5.getValue(StackSlot.R)
        assertEquals(4f, r.rot, 0.001f)
        assertEquals(0.17f, r.dim, 0.001f)
        assertEquals(SimilarStackRules.canonicalPose(StackSlot.L), n5.getValue(StackSlot.L))
    }

    @Test fun rightDragPrePositionsForEachGroupSize() {
        val n2 = SimilarStackRules.dragPoses(2, 22f, reduced = false)
        assertEquals(4f, n2.getValue(StackSlot.R).rot, 0.001f)
        assertEquals(0.17f, n2.getValue(StackSlot.R).dim, 0.001f)
        assertNull(n2[StackSlot.L])

        val n3 = SimilarStackRules.dragPoses(3, 22f, reduced = false)
        assertEquals(-4f, n3.getValue(StackSlot.L).rot, 0.001f)
        assertEquals(0.17f, n3.getValue(StackSlot.L).dim, 0.001f)
        assertEquals(SimilarStackRules.canonicalPose(StackSlot.R), n3.getValue(StackSlot.R))

        val n4 = SimilarStackRules.dragPoses(4, 22f, reduced = false)
        val p = n4.getValue(StackSlot.P)
        assertEquals(2f, p.tyDp, 0.001f)
        assertEquals(0.97f, p.scale, 0.001f)
        assertEquals(0.411765f, p.alpha, 0.001f)
        assertEquals(0.17f, p.dim, 0.001f)
        assertEquals(15, p.z)
        assertEquals(0.24f, n4.getValue(StackSlot.R).dim, 0.001f)
        assertEquals(-8f, n4.getValue(StackSlot.L).rot, 0.001f)
    }

    @Test fun softDampingAndRotationClamp() {
        assertEquals(72f + (150f - 72f) * 0.35f, SimilarStackRules.dampDx(150f), 0.001f)
        assertEquals(-(72f + (200f - 72f) * 0.35f), SimilarStackRules.dampDx(-200f), 0.001f)
        assertEquals(9f, SimilarStackRules.dragRotation(SimilarStackRules.dampDx(200f)), 0.001f)
        assertEquals(-9f, SimilarStackRules.dragRotation(SimilarStackRules.dampDx(-200f)), 0.001f)
        assertEquals(50f / 143f * 15f, SimilarStackRules.dragRotation(50f), 0.001f)
        assertEquals(1.02f, SimilarStackRules.dragScale(44f), 0.001f)
        assertEquals(1f, SimilarStackRules.dragScale(0f), 0.001f)
    }

    @Test fun reducedMotionOnlyKeepsTopTranslation() {
        val poses = SimilarStackRules.dragPoses(5, -30f, reduced = true)
        val f = poses.getValue(StackSlot.F)
        assertEquals(SimilarStackRules.dampDx(-30f), f.txDp, 0.001f)
        assertEquals(0f, f.rot, 0f)
        assertEquals(1f, f.scale, 0f)
        assertEquals(1f, f.alpha, 0f)
        for (slot in listOf(StackSlot.R, StackSlot.L, StackSlot.P, StackSlot.NX)) {
            assertEquals(SimilarStackRules.canonicalPose(slot), poses.getValue(slot))
        }
    }

    @Test fun commitDecisionUsesDistanceOrFlickVelocity() {
        assertTrue(SimilarStackRules.shouldCommit(44f, 0f))
        assertTrue(SimilarStackRules.shouldCommit(-44f, 0f))
        assertTrue(SimilarStackRules.shouldCommit(12f, 0.45f))
        assertTrue(SimilarStackRules.shouldCommit(-12f, -0.45f))
        assertFalse(SimilarStackRules.shouldCommit(43.9f, 0f))
        assertFalse(SimilarStackRules.shouldCommit(11.9f, 1.2f))
        assertFalse(SimilarStackRules.shouldCommit(43.9f, 0.44f))
    }

    @Test fun velocitySamplesPruneToRecentWindow() {
        val samples = mutableListOf(
            SwipeSample(0f, 0L), SwipeSample(10f, 20L), SwipeSample(30f, 60L),
            SwipeSample(50f, 100L), SwipeSample(80f, 150L),
        )
        SimilarStackRules.pruneSamples(samples, 150L)
        assertEquals(listOf(30f to 60L, 50f to 100L, 80f to 150L), samples.map { it.xDp to it.tMs })
        assertEquals(50f / 90f, SimilarStackRules.velocityOf(samples), 0.001f)
        val two = mutableListOf(SwipeSample(0f, 0L), SwipeSample(5f, 500L))
        SimilarStackRules.pruneSamples(two, 500L)
        assertEquals(2, two.size)
        assertEquals(0f, SimilarStackRules.velocityOf(listOf(SwipeSample(0f, 0L))), 0f)
    }

    @Test fun commitTracksMatchSpecForAllGroupSizes() {
        val n2Next = SimilarStackRules.commitTracks(2, forward = true)
        assertEquals(listOf(StackSlot.F to 240, StackSlot.R to 180), n2Next.map { it.slot to it.durationMs })
        assertEquals(SimilarStackRules.PoseR, n2Next[0].to)
        assertEquals(SimilarStackRules.PoseF, n2Next[1].to)

        val n3Next = SimilarStackRules.commitTracks(3, forward = true)
        assertEquals(listOf(StackSlot.F, StackSlot.R, StackSlot.L), n3Next.map { it.slot })
        assertEquals(SimilarStackRules.PoseL, n3Next.first { it.slot == StackSlot.F }.to)
        assertEquals(SimilarStackRules.PoseF, n3Next.first { it.slot == StackSlot.R }.to)
        assertEquals(SimilarStackRules.PoseR, n3Next.first { it.slot == StackSlot.L }.to)

        val n3Prev = SimilarStackRules.commitTracks(3, forward = false)
        assertEquals(SimilarStackRules.PoseR, n3Prev.first { it.slot == StackSlot.F }.to)
        assertEquals(SimilarStackRules.PoseF, n3Prev.first { it.slot == StackSlot.L }.to)
        assertEquals(SimilarStackRules.PoseL, n3Prev.first { it.slot == StackSlot.R }.to)

        val n5Next = SimilarStackRules.commitTracks(5, forward = true)
        assertEquals(listOf(StackSlot.F, StackSlot.R, StackSlot.L, StackSlot.NX), n5Next.map { it.slot })
        assertEquals(SimilarStackRules.PoseHideL, n5Next.first { it.slot == StackSlot.F }.to)
        assertEquals(SimilarStackRules.PoseF, n5Next.first { it.slot == StackSlot.R }.to)
        assertEquals(SimilarStackRules.PoseR, n5Next.first { it.slot == StackSlot.L }.to)
        assertEquals(SimilarStackRules.PoseL, n5Next.first { it.slot == StackSlot.NX }.to)

        val n5Prev = SimilarStackRules.commitTracks(5, forward = false)
        assertEquals(listOf(StackSlot.F, StackSlot.P, StackSlot.R, StackSlot.L), n5Prev.map { it.slot })
        assertEquals(SimilarStackRules.PoseR, n5Prev.first { it.slot == StackSlot.F }.to)
        assertEquals(SimilarStackRules.PoseF, n5Prev.first { it.slot == StackSlot.P }.to)
        assertEquals(SimilarStackRules.PoseL, n5Prev.first { it.slot == StackSlot.R }.to)
        assertEquals(SimilarStackRules.PoseHideL, n5Prev.first { it.slot == StackSlot.L }.to)
        assertEquals(200, n5Prev.first { it.slot == StackSlot.L }.durationMs)
    }

    @Test fun cancelTracksReturnEverySlotToCanonical() {
        for (n in 2..6) {
            val tracks = SimilarStackRules.cancelTracks(n)
            assertEquals(SimilarStackRules.slotsFor(n), tracks.map { it.slot })
            for (tr in tracks) {
                assertEquals(SimilarStackRules.canonicalPose(tr.slot), tr.to)
                assertEquals(220, tr.durationMs)
            }
        }
    }

    @Test fun roleMappingIsBijectionAndContinuousWithTracks() {
        for (n in 2..6) for (forward in listOf(true, false)) {
            val slots = SimilarStackRules.slotsFor(n).toSet()
            val mapping = SimilarStackRules.roleMappingAfter(n, forward)
            assertEquals(slots, mapping.keys)
            assertEquals(slots, mapping.values.toSet())
            val newFront = SimilarStackRules.nextFront(0, n, forward)
            val tracks = SimilarStackRules.commitTracks(n, forward)
            for (tr in tracks) {
                val newRole = mapping.getValue(tr.slot)
                val targetCanonical = SimilarStackRules.canonicalPose(newRole)
                if (tr.to.alpha > 0f) {
                    assertEquals(targetCanonical, tr.to)
                    assertEquals(SimilarStackRules.variant(n, 0, tr.slot), SimilarStackRules.variant(n, newFront, newRole))
                } else {
                    assertEquals(0f, targetCanonical.alpha, 0f)
                    assertEquals(targetCanonical.z, tr.to.z)
                }
            }
        }
    }

    @Test fun lerpPoseInterpolatesFieldsAndTakesTargetZ() {
        val from = StackPose(txDp = -40f, rot = -5f, scale = 1.02f, alpha = 1f, dim = 0.1f, z = 30)
        val to = SimilarStackRules.PoseR
        val mid = SimilarStackRules.lerpPose(from, to, 0.5f)
        assertEquals(-20f, mid.txDp, 0.001f)
        assertEquals(1.5f, mid.rot, 0.001f)
        assertEquals(1.01f, mid.scale, 0.001f)
        assertEquals(0.17f, mid.dim, 0.001f)
        assertEquals(20, mid.z)
        val end = SimilarStackRules.lerpPose(from, to, 1f)
        assertEquals(0f, end.txDp, 0.001f)
        assertEquals(8f, end.rot, 0.001f)
        assertEquals(1f, end.scale, 0.001f)
        assertEquals(0.24f, end.dim, 0.001f)
        assertEquals(20, end.z)
        val start = SimilarStackRules.lerpPose(from, to, 0f)
        assertEquals(from.txDp, start.txDp, 0.001f)
        assertEquals(from.rot, start.rot, 0.001f)
        assertEquals(to.z, start.z)
    }

    @Test fun pendingRemovalKeepsOrderAndDropsGroupsBelowTwo() {
        val photos = listOf(photo(1), photo(2), photo(3))
        val full = SimilarRules.cluster(photos, emptySet(), allScope = true, buckets = emptySet())
        assertEquals(1, full.size)
        // cluster 已按建议保留排序：时间新→旧（3,2,1）
        assertEquals(listOf(3L, 2L, 1L), full[0].photoIds)

        val afterOne = SimilarRules.cluster(photos, setOf(1L), allScope = true, buckets = emptySet())
        assertEquals(1, afterOne.size)
        assertEquals(listOf(3L, 2L), afterOne[0].photoIds)
        assertEquals(1, SimilarStackRules.variant(2, 0, StackSlot.R))

        val afterTwo = SimilarRules.cluster(photos, setOf(1L, 2L), allScope = true, buckets = emptySet())
        assertTrue(afterTwo.isEmpty())
    }

    @Test fun memorySequenceResetStartsAtPreferredPhoto() {
        val seq = MemoryGroupSequence(listOf(1L, 2L, 3L))
        assertEquals(2L, seq.reset({ true }, startId = 2L))
        assertEquals(2L, seq.current())
        assertEquals(2, seq.position { true })
        val fallback = MemoryGroupSequence(listOf(1L, 2L, 3L))
        assertEquals(1L, fallback.reset({ it != 2L }, startId = 2L))
        assertEquals(1L, fallback.current())
        assertNotNull(seq.current())
    }
}
