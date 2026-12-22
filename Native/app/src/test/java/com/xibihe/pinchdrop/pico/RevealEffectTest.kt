package com.xibihe.pinchdrop.pico

import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.xibihe.pinchdrop.pico.content.ParticleFrame
import com.xibihe.pinchdrop.pico.content.PhotoChoreography
import com.xibihe.pinchdrop.pico.content.RevealEffect
import com.xibihe.pinchdrop.pico.content.RevealSeedCloud
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RevealEffectTest {
    @Test
    fun frontSideAndTurnAroundRotateTheRoomAndMoveTheEntryBeyondTheHand() {
        val head = Vector3(0.8f, 1.6f, 0.7f)
        for (yaw in listOf(0f, 1.57f, -1.57f, 3.14159f, 0.68f)) {
            val view = Quat(0f, kotlin.math.sin(yaw/2), 0f, kotlin.math.cos(yaw/2))
            val forward = view.rotateVector(Vector3(0f,0f,-1f))
            val hand = head + forward * 0.76f
            val dir = RevealEffect.throwDirection(view, hand - head, forward * 0.21f)
            assertTrue((forward - dir).length() < 0.001f)
            val rot = RevealEffect.throwRotation("christmas-room", dir)
            val front = rot.rotateVector(Vector3(-0.15981444f,-0.07173019f,-0.98453754f))
            assertTrue((front - forward).length() < 0.001f)
            val p = RevealEffect.stagePlacement("christmas-room",head,hand,RevealSeedCloud.EMPTY,dir)
            assertTrue(com.xibihe.pinchdrop.pico.content.dot(p.entry - hand,dir) > 0.249f)
            assertTrue((RevealEffect.throwDirection(view,hand-head,forward * -0.2f)-dir).length()<0.001f)
        }
    }

    @Test
    fun sidewaysSweepBeatsGazeWhileSlowOpeningUsesReach() {
        val view = Quat(0f,0f,0f,1f)
        val arm = Vector3(0.1f,-0.2f,-0.45f)
        val sweep = RevealEffect.throwDirection(view,arm,Vector3(-0.2f,0.3f,-0.09f))
        assertTrue(sweep.x < -0.7f && sweep.z < 0f && sweep.y == 0f)
        assertTrue(RevealEffect.throwDirection(view,arm,Vector3(0.01f,0f,0f)).x > 0.2f)
    }
    @Test
    fun roomFloorAndWallAlignWithStageAxes() {
        val q = RevealEffect.stageRotation("christmas-room")
        val up = q.rotateVector(Vector3(0.00830163f, 0.99722356f, -0.07400201f))
        val back = q.rotateVector(Vector3(0.15981444f, 0.07173019f, 0.98453754f))
        assertTrue((up - Vector3(0f, 1f, 0f)).length() < 0.0001f)
        assertTrue((back - Vector3(0f, 0f, 1f)).length() < 0.0001f)
        val head = Vector3(1f, 1.5f, 2f)
        val entry = RevealEffect.stagePlacement("christmas-room", head, head, RevealSeedCloud.EMPTY, Vector3(0f,0f,-1f))
        assertEquals(head.z - 0.85f, entry.entry.z, 0.0001f)
        val z = Vector3(0f, 0f, -1f)
        assertTrue((RevealEffect.stageRotation("00-autumn").rotateVector(z) - z).length() < 0.0001f)
    }
    @Test
    fun walkingPastForegroundLeavesBackgroundAheadAcrossSceneScales() {
        val head = Vector3(0.5f, 1.6f, -1f)
        for (near in listOf(0.95f, 2.78f, 3.11f, 14.39f)) {
            val depths = FloatArray(100) { near }.apply { this[0] = 0.02f }
            for (facing in listOf(Vector3(0f, 0f, -1f), Vector3(1f, 0f, 0f))) {
                val p = RevealEffect.walkIn(head, facing, head, depths)
                val front = p.origin + facing * (near * p.scale)
                assertTrue((front - p.entry).length() < 0.0001f)
                assertEquals(0.85f, com.xibihe.pinchdrop.pico.content.dot(front - head, facing), 0.001f)
                val moved = head + facing
                assertTrue(com.xibihe.pinchdrop.pico.content.dot(front - moved, facing) < 0f)
                val back = p.origin + facing * (near * 1.6f * p.scale)
                assertTrue(com.xibihe.pinchdrop.pico.content.dot(back - moved, facing) > 0f)
            }
        }
    }

    @Test
    fun missingDepthsUseFinitePlacement() {
        val head = Vector3(0f, 1.5f, 0f)
        val p = RevealEffect.walkIn(head, Vector3(0f, 0f, -1f), head, floatArrayOf(Float.NaN, -1f))
        assertEquals(2.3f / 2.8f, p.scale, 0.001f)
    }
    @Test
    fun revealPoseStartsAtFingertipSeedAndLandsExactlyOnFinalPlacement() {
        val seed = Vector3(0.14f, -0.10f, -0.40f)
        val target = Vector3(0f, 0f, -0.36f)

        val start = RevealEffect.computePose(0.0, seed, target, 0.83f)
        assertEquals(0f, start.progress, 0.0001f)
        assertEquals(0.027f, start.unitScale, 0.0001f)
        assertEquals(0.86f * 1.5f * 0.027f, start.worldScale, 0.0001f)
        assertTrue((start.worldPosition - seed).length() < 0.015f)

        val end = RevealEffect.computePose(RevealEffect.REVEAL_SECONDS, seed, target, 0.83f)
        assertEquals(1f, end.progress, 0.0001f)
        assertEquals(1f, end.unitScale, 0.0001f)
        assertEquals(0.83f, end.worldScale, 0.0001f)
        assertEquals(target.x, end.worldPosition.x, 0.0001f)
        assertEquals(target.y, end.worldPosition.y, 0.0001f)
        assertEquals(target.z, end.worldPosition.z, 0.0001f)
    }

    @Test
    fun placementFollowsTheHandInThreeDimensionsAndStopsAtTheFloor() {
        val origin = Vector3(0.2f, 0.12f, -0.5f)
        val head = Vector3(0.2f, 1.6f, 0f)
        assertTrue((RevealEffect.placementTarget(origin, Vector3(0.002f, 0f, 0f), head) - origin).length() < 0.0001f)

        val down = RevealEffect.placementTarget(origin, Vector3(0.04f, -0.2f, -0.06f), head)
        assertEquals(0f, down.y, 0.0001f)
        assertTrue(down.x > origin.x && down.z < origin.z)

        val up = RevealEffect.placementTarget(origin, Vector3(0f, 0.3f, 0f), head)
        assertEquals(origin.y + 0.35f, up.y, 0.0001f)
    }

    @Test
    fun strongForwardThrowStaysCloseToTheHandWithoutTrimmingDownwardTravel() {
        val origin = Vector3(1.5f, 0.9f, 1f)
        val head = Vector3(1f, 1.6f, 1f)
        val target = RevealEffect.placementTarget(origin, Vector3(0.4f, -0.3f, 0f), head)

        // Test a viewer facing along +X rather than relying on a fixed world axis.
        assertEquals(origin.x + 0.06f, target.x, 0.0001f)
        assertEquals(origin.y - 0.21f, target.y, 0.0001f)
        assertEquals(origin.z, target.z, 0.0001f)
    }

    @Test
    fun shellsUnlockProgressivelyFromForegroundToSky() {
        val nearArrival = 0.02f
        val midArrival = 0.30f
        val skyArrival = 0.68f

        // Early reveal (progress = 0.15): near foreground already fading in, mid & sky still invisible.
        assertTrue(RevealEffect.shellOpacity(0.15f, nearArrival) > 0.25f)
        assertEquals(0f, RevealEffect.shellOpacity(0.15f, midArrival), 0.0001f)
        assertEquals(0f, RevealEffect.shellOpacity(0.15f, skyArrival), 0.0001f)

        // Mid reveal (progress = 0.50): near is solid, mid is blooming, sky is still transparent.
        assertEquals(1f, RevealEffect.shellOpacity(0.50f, nearArrival), 0.0001f)
        assertTrue(RevealEffect.shellOpacity(0.50f, midArrival) in 0.2f..0.98f)
        assertEquals(0f, RevealEffect.shellOpacity(0.50f, skyArrival), 0.0001f)

        // Late reveal (progress = 0.82): sky is blooming.
        assertTrue(RevealEffect.shellOpacity(0.82f, skyArrival) in 0.1f..0.95f)

        // Completed reveal: every shell reaches full opacity.
        assertEquals(1f, RevealEffect.shellOpacity(1.0f, nearArrival), 0.0001f)
        assertEquals(1f, RevealEffect.shellOpacity(1.0f, midArrival), 0.0001f)
        assertEquals(1f, RevealEffect.shellOpacity(1.0f, skyArrival), 0.0001f)
    }

    @Test
    fun frontierSeedsParseAndEmitOnlyAlongActiveWaveFront() {
        val buf = ByteBuffer.allocate(4 + 2 * 24).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(2)
        // Seed 0: near rock (arrival = 0.02)
        buf.putFloat(0.2f); buf.putFloat(0.1f); buf.putFloat(3.0f); buf.putFloat(0.02f); buf.putFloat(0.4f); buf.putInt(0xFF4488CC.toInt())
        // Seed 1: distant sky (arrival = 0.65)
        buf.putFloat(0.0f); buf.putFloat(-20f); buf.putFloat(150f); buf.putFloat(0.65f); buf.putFloat(0.6f); buf.putInt(0xFFEEBB66.toInt())

        val cloud = RevealSeedCloud.read(ByteArrayInputStream(buf.array()))
        assertEquals(2, cloud.count)

        val frame = ParticleFrame(PhotoChoreography.MAX_PARTICLES, PhotoChoreography.MAX_PARTICLES)
        val origin = Vector3(0.1f, -0.1f, -0.4f)
        val head = Vector3(0f, 0f, 0f)
        val yaw = Quat(0f, 0f, 0f, 1f)

        // At progress = 0.12 only the near rock seed is on the active frontier.
        RevealEffect.emitFrontierParticles(cloud, 0.12f, origin, yaw, 0.45f, head, origin, frame)
        assertEquals(1, frame.solidCount)
        assertTrue("Near rock should have positive world radius", frame.solidRadius[0] > 0.001f)

        // At progress = 0.78 only the distant sky seed is on the active frontier; near rock has faded out.
        frame.clear()
        RevealEffect.emitFrontierParticles(cloud, 0.78f, origin, yaw, 0.85f, head, origin, frame)
        assertEquals(1, frame.solidCount)
        assertTrue("Distant sky grain should scale with distance to stay visible", frame.solidRadius[0] > 0.15f)

        // At progress = 1.0 all frontier particles finish and clear.
        frame.clear()
        RevealEffect.emitFrontierParticles(cloud, 1.0f, origin, yaw, 0.86f, head, origin, frame)
        assertEquals(0, frame.solidCount)
    }
}
