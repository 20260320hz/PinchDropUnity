package com.xibihe.pinchdrop.pico

import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.xibihe.pinchdrop.pico.content.Hand
import com.xibihe.pinchdrop.pico.content.ImagePoint
import com.xibihe.pinchdrop.pico.content.ParticleFrame
import com.xibihe.pinchdrop.pico.content.PhotoChoreography
import com.xibihe.pinchdrop.pico.content.PhotoPose
import com.xibihe.pinchdrop.pico.content.PhotoTarget
import com.xibihe.pinchdrop.pico.content.RecognizedPhoto
import com.xibihe.pinchdrop.pico.content.bestPhotoPoseForPickup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoChoreographyTest {
    @Test
    fun directionIsCapturedBeforePalmRecoilsDuringOpenConfirmation() {
        val c = PhotoChoreography(samplePhoto())
        val frame = ParticleFrame(PhotoChoreography.MAX_PARTICLES, PhotoChoreography.MAX_PARTICLES)
        c.step(remoteOpen, head, view, 0.0, phonePose, frame)
        c.step(remotePinched, head, view, 0.1, phonePose, frame)
        advance(c, frame, 0.1, 3.0, remotePinched, null)
        for (i in 0..8) {
            val t = 3.05 + i * 0.04
            val offset = Vector3(-0.04f,0f,-0.028f) * (if (i <= 4) i else 8-i).toFloat()
            val h = remotePinched.copy(palm = remotePinched.palm + offset, tip = remotePinched.tip + offset,
                gap = if (i < 4) 0.018f else 0.08f, fiveOpen = i >= 4, sampleTime = t)
            c.step(h,head,view,t,null,frame)
        }
        assertEquals(PhotoChoreography.Phase.REVEAL,c.phase)
        assertTrue(c.throwFacing.x < -0.55f && c.throwFacing.z < 0f)
    }
    @Test
    fun registrationReprojectsRecordedCornersAndDoesNotChangeDepth() {
        val ppm = 3300f
        val plane = phonePose.copy(center = Vector3((175f - 540f)/ppm, (140f - 155f)/ppm, -0.4f),
            width = 234f / ppm, height = 186f / ppm,
            right = Vector3(0.995f,0.10f,0f), up = Vector3(-0.10f,0.995f,0f))
        val fit = com.xibihe.pinchdrop.pico.content.registerPhonePlane(plane,head,view)
        val targets = listOf(96 to 89,305 to 65,323 to 232,113 to 257)
        for ((i, xy) in targets.withIndex()) {
            val q = fit.pointAt(if (i==1 || i==2) 1f else 0f, if (i<2) 0f else 1f, 0f)
            assertEquals(xy.first.toFloat(), 540f + q.x*ppm, 6f)
            assertEquals(xy.second.toFloat(), 140f - q.y*ppm, 6f)
            assertEquals(plane.center.z, q.z, 0.0001f)
        }
        val other = plane.copy(center = Vector3(-plane.center.x, plane.center.y, plane.center.z))
        val right = com.xibihe.pinchdrop.pico.content.registerPhonePlane(other,head,view)
        assertEquals(-fit.center.x, right.center.x, 0.0001f)
    }
    @Test
    fun partlyCoveredPhotoKeepsRollAndAspectWithoutInventingTilt() {
        val src = (0..3).flatMap { row -> (0..3).map { col ->
            ImagePoint(50f + 31f * col, 40f + 22f * row)
        } }
        fun map(q: ImagePoint) = ImagePoint(88f + 0.97f*q.x + 0.04f*q.y,
            51f - 0.04f*q.x + 0.97f*q.y)
        val dst = src.map(::map).toMutableList()
        dst[3] = ImagePoint(dst[3].x + 6f, dst[3].y - 4f)
        val fit = checkNotNull(com.xibihe.pinchdrop.pico.content.fitScreenRect(src, dst, 200, 159))
        val expected = listOf(ImagePoint(0f,0f), ImagePoint(200f,0f),
            ImagePoint(200f,159f), ImagePoint(0f,159f)).map(::map)
        for (i in expected.indices) {
            assertEquals(expected[i].x, fit[i].x, 0.1f)
            assertEquals(expected[i].y, fit[i].y, 0.1f)
        }
        val oblique = src.map { ImagePoint(it.x * 0.55f, it.y) }
        assertNull(com.xibihe.pinchdrop.pico.content.fitScreenRect(src, oblique, 200, 159))
    }
    @Test
    fun tiltedPhotoStartsExactlyOnEverySampleAndRejectsStaleFrames() {
        val photo = samplePhoto()
        val plane = phonePose.copy(right = Vector3(0.8f, 0f, 0.6f),
            normal = Vector3(-0.6f, 0f, 0.8f), width = 0.064f, height = 0.051f)
        val c = PhotoChoreography(photo)
        val frame = ParticleFrame(PhotoChoreography.MAX_PARTICLES, PhotoChoreography.MAX_PARTICLES)
        c.step(remoteOpen, head, view, 0.0, plane, frame)
        c.step(remotePinched, head, view, 0.1, plane, frame)
        val updated = plane.copy(center = plane.center + Vector3(0.009f, 0.003f, 0f))
        advance(c, frame, 0.1, 0.4, remotePinched, updated)
        assertEquals(photo.dots.size, frame.solidCount)
        for (i in 0 until frame.solidCount) {
            val delta = Vector3(frame.solidX[i], frame.solidY[i], frame.solidZ[i]) - updated.center
            assertTrue(kotlin.math.abs(com.xibihe.pinchdrop.pico.content.dot(delta, updated.normal)) < 0.00001f)
            assertTrue(kotlin.math.abs(com.xibihe.pinchdrop.pico.content.dot(delta, updated.right)) <= updated.width / 2)
            assertTrue(kotlin.math.abs(delta.y) <= updated.height / 2)
        }
        assertTrue(com.xibihe.pinchdrop.pico.content.pickupFrameCurrent(1.0, 0.9))
        assertFalse(com.xibihe.pinchdrop.pico.content.pickupFrameCurrent(1.4, 0.1))
    }
    @Test
    fun foregroundIsLimitedToRealPhoneLiftAndRestoresOnCancel() {
        val c = PhotoChoreography(samplePhoto())
        val f = ParticleFrame(PhotoChoreography.MAX_PARTICLES, PhotoChoreography.MAX_PARTICLES)
        for (preview in listOf(false, true)) {
            c.reset(preview)
            c.step(remoteOpen, head, view, 0.0, phonePose, f)
            assertFalse(c.overlaysPhone(0.0))
            c.step(remotePinched, head, view, 0.1, phonePose, f)
            assertEquals(!preview, c.overlaysPhone(0.1))
            advance(c, f, 0.1, 1.3, remotePinched, phonePose)
            assertEquals(!preview, c.overlaysPhone(1.3))
            assertFalse(c.overlaysPhone(1.9))
            c.reset()
            assertFalse(c.overlaysPhone(1.3))
        }
    }
    private val head = Vector3(0f, 0f, 0f)
    private val view = Quat(0f, 0f, 0f, 1f)
    private val phonePose = PhotoPose(
        center = Vector3(-0.10f, -0.08f, -0.45f),
        right = Vector3(1f, 0f, 0f),
        up = Vector3(0f, 1f, 0f),
        normal = Vector3(0f, 0f, 1f),
        width = PhotoChoreography.SCREEN_WIDTH_METERS,
        height = PhotoChoreography.SCREEN_WIDTH_METERS / 0.75f,
    )
    // Right hand pinching ~20cm to the right of the phone, just like the 0-2s reference video.
    private val remoteOpen = Hand(Vector3(0.10f, -0.08f, -0.43f), Vector3(0.14f, -0.12f, -0.41f), view, 0.07f)
    private val remotePinched = remoteOpen.copy(gap = 0.018f)

    private fun samplePhoto() = PhotoChoreography.buildSample(0.75f) { u, v ->
        val r = (u * 255).toInt().coerceIn(0, 255)
        val g = (v * 255).toInt().coerceIn(0, 255)
        val b = ((1f - u) * 255).toInt().coerceIn(0, 255)
        (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun advance(
        choreography: PhotoChoreography,
        frame: ParticleFrame,
        from: Double,
        to: Double,
        hand: Hand?,
        pose: PhotoPose?,
        dt: Double = 0.05,
    ) {
        var t = from + dt
        while (t < to - 1e-6) {
            choreography.step(hand, head, view, t, pose, frame)
            t += dt
        }
        choreography.step(hand, head, view, to, pose, frame)
    }

    @Test
    fun realPhotoFollowsPinchUntilFreshFiveFingerSamplesConfirmRelease() {
        val c = PhotoChoreography(samplePhoto())
        val frame = ParticleFrame(PhotoChoreography.MAX_PARTICLES, PhotoChoreography.MAX_PARTICLES)
        c.step(remoteOpen, head, view, 0.0, phonePose, frame)
        assertEquals(PhotoChoreography.Phase.READY, c.phase)
        c.step(remotePinched, head, view, 0.1, phonePose, frame)
        advance(c, frame, 0.1, 0.25, remotePinched, phonePose)
        assertTrue(frame.solidCount > 2500)
        assertNull(frame.surface)
        val startX = (0 until frame.solidCount).map { frame.solidX[it] }.average()
        assertEquals(phonePose.center.x.toDouble(), startX, 0.005)
        advance(c, frame, 0.25, 0.96, remotePinched, null)
        val xs = frame.solidX.take(frame.solidCount)
        val ys = frame.solidY.take(frame.solidCount)
        assertTrue(xs.average() > startX + 0.055)
        assertEquals(xs.max() - xs.min(), ys.max() - ys.min(), 0.003f)
        assertTrue(frame.solidZ.take(frame.solidCount).min() > phonePose.center.z + 0.02f)
        assertEquals(samplePhoto().dots.size, frame.solidCount)
        advance(c, frame, 0.96, 1.1, remotePinched, null)
        val mid = (0 until frame.solidCount).map { frame.solidX[it] }
        assertTrue(mid.average() > startX + 0.015 && mid.average() < remotePinched.tip.x)
        assertTrue(mid.max() - mid.min() > phonePose.width)
        advance(c, frame, 1.1, 1.65, remotePinched, null)
        val depth = frame.solidZ.take(frame.solidCount)
        assertTrue(depth.max() - depth.min() > 0.018f)
        advance(c, frame, 1.65, 3.2, remotePinched, null)
        assertEquals(PhotoChoreography.Phase.HELD, c.phase)
        assertEquals(frame.glowCount, frame.solidCount)
        assertTrue(frame.glowCount > 100)
        for (i in 0 until frame.glowCount) {
            val p = Vector3(frame.glowX[i], frame.glowY[i], frame.glowZ[i])
            assertTrue(p.z > remotePinched.tip.z && (p - remotePinched.tip).length() < 0.05f)
        }
        val x = frame.glowX[0]
        val shift = Vector3(0.12f, 0f, 0f)
        val moved = remotePinched.copy(tip = remotePinched.tip + shift, palm = remotePinched.palm + shift)
        c.step(moved, head, view, 3.3, null, frame)
        assertTrue(frame.glowX[0] - x in 0.09f..0.122f)
        advance(c, frame, 3.3, 3.7, moved, null)
        assertEquals(0.12f, frame.glowX[0] - x, 0.009f)
        advance(c, frame, 3.7, 4.0, moved.copy(gap = 0.08f), null)
        assertEquals(PhotoChoreography.Phase.HELD, c.phase)
        val spread = moved.copy(gap = 0.08f, fiveOpen = true, sampleTime = 4.1)
        advance(c, frame, 4.0, 4.4, spread, null)
        assertEquals(PhotoChoreography.Phase.HELD, c.phase)
        for (t in listOf(4.45, 4.50, 4.55, 4.60)) c.step(spread.copy(sampleTime = t), head, view, t, null, frame)
        assertEquals(PhotoChoreography.Phase.REVEAL, c.phase)
        assertTrue((c.releaseTarget - moved.tip).length() < 0.01f)
        assertTrue(frame.glowCount > 100)
    }

    @Test
    fun noPhotoOrLostHandCannotRelease() {
        val c = PhotoChoreography(samplePhoto())
        val frame = ParticleFrame(PhotoChoreography.MAX_PARTICLES, PhotoChoreography.MAX_PARTICLES)
        c.step(remoteOpen, head, view, 0.0, null, frame)
        c.step(remotePinched, head, view, 0.1, phonePose, frame)
        assertEquals(PhotoChoreography.Phase.READY, c.phase)
        c.step(remoteOpen, head, view, 0.2, phonePose, frame)
        c.step(remotePinched, head, view, 0.3, phonePose, frame)
        assertEquals(PhotoChoreography.Phase.HELD, c.phase)
        advance(c, frame, 0.3, 1.0, null, null)
        assertEquals(PhotoChoreography.Phase.READY, c.phase)
    }

    @Test
    fun estimatedAuroraDepthRequiresThePinchToBeNearThePhoto() {
        val choreography = PhotoChoreography(samplePhoto())
        val frame = ParticleFrame(PhotoChoreography.MAX_PARTICLES, PhotoChoreography.MAX_PARTICLES)
        val estimated = phonePose.copy(estimatedDepth = true)
        val distant = remoteOpen.copy(tip = Vector3(0.27f, -0.08f, -0.45f))
        choreography.step(distant, head, view, 0.0, estimated, frame)
        choreography.step(distant.copy(gap = 0.025f), head, view, 0.05, estimated, frame)
        assertEquals(PhotoChoreography.Phase.READY, choreography.phase)
        val nearby = remoteOpen.copy(tip = phonePose.pointAt(0.5f, 0.5f, 0.055f))
        choreography.step(nearby, head, view, 0.10, estimated, frame)
        choreography.step(nearby.copy(gap = 0.025f), head, view, 0.15, estimated, frame)
        assertEquals(PhotoChoreography.Phase.HELD, choreography.phase)
    }

    @Test
    fun previewPickupStartsInFrontOfTheScreenAndSettlesAtTheTrackedFingertips() {
        val choreography = PhotoChoreography(samplePhoto())
        choreography.reset(preview = true)
        val frame = ParticleFrame(PhotoChoreography.MAX_PARTICLES, PhotoChoreography.MAX_PARTICLES)
        val tip = phonePose.pointAt(0.5f, 0.5f, -0.10f)
        val open = remoteOpen.copy(tip = tip, palm = tip + Vector3(0.025f, -0.03f, 0.01f))
        val closed = open.copy(gap = 0.025f)
        choreography.step(open, head, view, 0.0, phonePose, frame)
        choreography.step(closed, head, view, 0.05, phonePose, frame)
        advance(choreography, frame, 0.05, 0.88, closed, phonePose)
        val front = phonePose.center.z + PhotoChoreography.SOURCE_LIFT - 0.0001f
        assertTrue(frame.solidCount > 0)
        assertTrue((0 until frame.solidCount).all { frame.solidZ[it] >= front })
        advance(choreography, frame, 0.88, 2.55, closed, phonePose)
        assertTrue(frame.glowCount > 0)
        for (index in 0 until frame.glowCount) {
            val point = Vector3(frame.glowX[index], frame.glowY[index], frame.glowZ[index])
            assertTrue((point - tip).length() < 0.020f)
        }
    }

    @Test
    fun acceptsAShortFingerOpeningAtEitherEndOfThePhotoDiagonal() {
        for ((u, v) in listOf(0f to 1f, 1f to 0f)) {
            val choreography = PhotoChoreography(samplePhoto())
            val frame = ParticleFrame(PhotoChoreography.MAX_PARTICLES, PhotoChoreography.MAX_PARTICLES)
            val tip = phonePose.pointAt(u, v, 0.045f)
            val hand = remoteOpen.copy(tip = tip, palm = tip + Vector3(0.03f, -0.03f, 0.02f), gap = 0.044f)
            choreography.step(hand, head, view, 0.0, phonePose, frame)
            choreography.step(hand.copy(gap = 0.025f), head, view, 0.05, phonePose, frame)
            assertEquals(PhotoChoreography.Phase.HELD, choreography.phase)
        }
    }

    @Test
    fun measuredPhoneDepthPreservesProjectionAndRejectsBackgroundOutliers() {
        val eye = Vector3(-0.032f, 0f, 0f)
        val expected = floatArrayOf(0.5f, 0.49f, 0.51f, 0.49f, 0.51f)
        val measured = floatArrayOf(0.40f, 0.392f, 0.408f, 0f, 1.2f)
        val corrected = com.xibihe.pinchdrop.pico.content.scalePhotoToDepth(phonePose, eye, expected, measured)!!
        assertEquals(phonePose.width * 0.8f, corrected.width, 0.0001f)
        assertTrue((corrected.center - eye - (phonePose.center - eye) * 0.8f).length() < 0.0001f)
        val mask = corrected.pointAt(0.5f, 0.5f, PhotoChoreography.SURFACE_LIFT)
        val source = corrected.pointAt(0.5f, 0.5f, PhotoChoreography.SOURCE_LIFT)
        assertTrue(source.z > mask.z && mask.z > corrected.center.z)
        assertNull(com.xibihe.pinchdrop.pico.content.scalePhotoToDepth(phonePose, eye, expected, FloatArray(5)))
    }

    @Test
    fun previewLockPeelCoherentFlightGatherAndReleaseFollowReferenceTimeline() {
        val sample = samplePhoto()
        assertTrue("Expected dense photo dots (>2500), got ${sample.dots.size}", sample.dots.size > 2500)

        val choreography = PhotoChoreography(sample)
        choreography.reset(preview = true)
        val frame = ParticleFrame(PhotoChoreography.MAX_PARTICLES, PhotoChoreography.MAX_PARTICLES)

        // Arm with open hand, then pinch remotely to the right of the phone.
        choreography.step(remoteOpen, head, view, 0.0, phonePose, frame)
        assertEquals(PhotoChoreography.Phase.READY, choreography.phase)
        assertEquals(0, frame.solidCount)
        assertNull(frame.surface)

        choreography.step(remotePinched, head, view, 0.10, phonePose, frame)
        assertEquals(PhotoChoreography.Phase.HELD, choreography.phase)

        // During lock (age = 0.15s -> now = 0.25s), all dots lock on screen and surface fades in.
        advance(choreography, frame, 0.10, 0.25, remotePinched, phonePose)
        assertEquals(sample.dots.size, frame.solidCount)
        assertNotNull(frame.surface)
        assertEquals(0f, com.xibihe.pinchdrop.pico.content.photoPeelProgress(0f, 1f), 0.0001f)
        assertEquals(1f, com.xibihe.pinchdrop.pico.content.photoPeelProgress(1f, 0f), 0.0001f)
        assertTrue(frame.surface!!.settle > 0.4f)
        assertTrue(frame.surface!!.peelPhase < 0f)

        // Mid-peel (age = 0.55s -> now = 0.65s): surface mask sweeps across phone and particles lift off.
        advance(choreography, frame, 0.25, 0.65, remotePinched, phonePose)
        assertNotNull(frame.surface)
        assertTrue(frame.surface!!.peelPhase in 0.2f..0.9f)
        assertTrue(frame.solidCount > 2000)

        // Mid-flight (age = 1.00s -> now = 1.10s): particles are coherently travelling between phone and hand.
        advance(choreography, frame, 0.65, 1.10, remotePinched, phonePose)
        assertTrue(frame.solidCount > 1500)
        var meanX = 0f
        for (i in 0 until frame.solidCount) meanX += frame.solidX[i]
        meanX /= frame.solidCount
        assertTrue("Expected cloud mid-flight between phone (-0.10) and hand (+0.10), got $meanX", meanX in -0.09f..0.09f)

        // Still held after all particles arrive (age = 3.1s -> now = 3.2s): received in palm, waiting for open hand.
        advance(choreography, frame, 1.10, 3.20, remotePinched, phonePose)
        assertEquals(PhotoChoreography.Phase.HELD, choreography.phase)
        assertTrue(choreography.hasReceived)
        assertTrue("Expected palm glow particles waiting in hand", frame.glowCount > 50)

        // After receipt pause + open hand -> enters REVEAL and scatters palm seeds while fading surface mask.
        val movedOpen = remoteOpen.copy(tip = Vector3(0.22f, -0.02f, -0.43f))
        advance(choreography, frame, 3.20, 3.40, movedOpen, phonePose)
        assertTrue((choreography.releaseOrigin - remotePinched.tip).length() < 0.03f)
        assertTrue((choreography.releaseTarget - choreography.releaseOrigin).length() < 0.0001f)
        assertEquals(PhotoChoreography.Phase.REVEAL, choreography.phase)
        assertNotNull(frame.surface)
        assertTrue(frame.glowCount > 50)

        // After scatter & surface fade finish -> both particles and dark mask clear cleanly.
        advance(choreography, frame, 3.40, 4.30, remoteOpen, phonePose)
        assertEquals(0, frame.solidCount)
        assertEquals(0, frame.glowCount)
        assertNull(frame.surface)
    }

    @Test
    fun previewOpeningDuringADownwardTossPlacesTheRevealBelowTheMovingPalm() {
        val choreography = PhotoChoreography(samplePhoto())
        choreography.reset(preview = true)
        val frame = ParticleFrame(PhotoChoreography.MAX_PARTICLES, PhotoChoreography.MAX_PARTICLES)
        choreography.step(remoteOpen, head, view, 0.0, phonePose, frame)
        choreography.step(remotePinched, head, view, 0.10, phonePose, frame)
        val lift = Vector3(0f, 0.70f, 0f)
        val raised = remotePinched.copy(tip = remotePinched.tip + lift, palm = remotePinched.palm + lift)
        advance(choreography, frame, 0.10, 3.20, raised, phonePose)

        val drop = Vector3(0.05f, -0.12f, -0.06f)
        val thrown = raised.copy(palm = raised.palm + drop, gap = remoteOpen.gap)
        choreography.step(thrown, head, view, 3.22, phonePose, frame)
        assertEquals(PhotoChoreography.Phase.REVEAL, choreography.phase)
        assertTrue((choreography.releaseOrigin - raised.tip - drop).length() < 0.03f)
        assertTrue(choreography.releaseTarget.x > choreography.releaseOrigin.x)
        assertTrue(choreography.releaseTarget.y < choreography.releaseOrigin.y)
        assertTrue(choreography.releaseTarget.z < choreography.releaseOrigin.z)
    }

    @Test
    fun previewEarlyOpenAfterMinimumHoldCompletesTransferBeforeReveal() {
        val choreography = PhotoChoreography(samplePhoto())
        choreography.reset(preview = true)
        val frame = ParticleFrame(PhotoChoreography.MAX_PARTICLES, PhotoChoreography.MAX_PARTICLES)

        choreography.step(remoteOpen, head, view, 0.0, phonePose, frame)
        choreography.step(remotePinched, head, view, 0.10, phonePose, frame)
        advance(choreography, frame, 0.10, 0.55, remotePinched, phonePose)
        // Open hand at age = 0.50s (past minimumHold = 0.24s) -> continues flight instead of aborting.
        choreography.step(remoteOpen, head, view, 0.60, phonePose, frame)
        assertEquals(PhotoChoreography.Phase.HELD, choreography.phase)
        assertFalse(choreography.hasReceived)

        // Once particles land and receipt pause completes with open hand -> reveals automatically.
        advance(choreography, frame, 0.60, 3.20, remoteOpen, phonePose)
        assertNotNull(choreography.receivedAt)
        assertEquals(PhotoChoreography.Phase.REVEAL, choreography.phase)
    }

    @Test
    fun geometricPoseEstimationAndRemotePickupSelectionWorkWithoutOpenCv() {
        val target = PhotoTarget(
            corners = listOf(
                ImagePoint(360f, 400f),
                ImagePoint(460f, 400f),
                ImagePoint(460f, 533f),
                ImagePoint(360f, 533f),
            ),
            fx = 600f,
            fy = 600f,
            cx = 480f,
            cy = 480f,
            cameraPosition = head,
            cameraRotation = view,
            observedAt = 0.0,
            aspect = 0.75f,
        )
        val pose = target.estimatePose(0.1)
        assertNotNull(pose)
        // width=0.069m, fx=600, avgW=100px => depth ~0.414m
        assertEquals(-0.414f, pose!!.center.z, 0.03f)
        assertTrue(pose.normal.z > 0.9f)

        val picked = bestPhotoPoseForPickup(
            listOf(RecognizedPhoto("02-waterfall", target)),
            tip = Vector3(0.22f, 0f, -0.42f),
            now = 0.1,
            activeScene = "02-waterfall",
        )
        assertNotNull(picked)
        assertEquals("02-waterfall", picked!!.first.sceneId)
    }
}
