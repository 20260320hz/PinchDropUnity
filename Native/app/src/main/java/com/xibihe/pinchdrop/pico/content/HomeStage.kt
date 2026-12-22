package com.xibihe.pinchdrop.pico.content

import android.Manifest
import android.app.Activity
import android.media.projection.MediaProjectionManager
import com.xibihe.pinchdrop.pico.platform.LaunchActivity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.platform.LocalStageUpperLimbRenderModelManager
import com.pico.spatial.ui.platform.ability.UpperLimbRenderMode
import com.pico.spatial.core.ecs.AnchorEntity
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.GaussianSplattingComponent
import com.pico.spatial.core.ecs.OpacityControllerComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.anchor.AnchorTarget
import com.pico.spatial.core.ecs.resource.GaussianSplattingResource
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.sense.world.WorldTrackingManager
import com.pico.spatial.sense.world.WorldTrackingResult
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.hand.HandJoint.Index
import com.pico.spatial.tracking.hand.HandTrackingProvider
import com.pico.spatial.tracking.hmd.HMDPose
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.concurrent.atomic.AtomicReference

private const val TAG = "PinchDrop"
private const val PANEL = "pinchdrop-controls"
private const val SPATIAL_PERMISSION = "com.picovr.permission.SPATIAL_DATA"
private const val HAND_PERMISSION = "com.picovr.permission.HAND_TRACKING"
private const val ACTION_PREVIEW = "com.xibihe.pinchdrop.pico.ACTION_PREVIEW"
private const val ACTION_RESET = "com.xibihe.pinchdrop.pico.ACTION_RESET"
private const val READY_HINT = "手机全屏显示照片，保持四边可见。"

// Pin the panel to eye height; nodding while reaching must not move a target.
private fun levelHeading(rotation: Quat): Quat? {
    val forward = rotation.rotateVector(Vector3(0f, 0f, -1f))
    if (forward.x * forward.x + forward.z * forward.z < 0.04f) return null
    val half = kotlin.math.atan2(-forward.x, -forward.z) * .5f
    return Quat(0f, kotlin.math.sin(half), 0f, kotlin.math.cos(half))
}

private data class Scene(
    val id: String,
    val title: String,
    val photo: String,
    val model: String,
    val prop: String?,
    val shells: List<GaussianShellSpec>,
    val revealSeeds: String?,
)

private fun AssetManager.gallery(): List<Scene> {
    val json = JSONArray(open("gallery/scenes.json").bufferedReader().use { it.readText() })
    return List(json.length()) { index ->
        val item = json.getJSONObject(index)
        val model = item.getString("model")
        val prop = item.optString("prop").ifEmpty { null }
        val shellsJson = item.optJSONArray("shells")
        val shells = if (shellsJson != null && shellsJson.length() > 0) {
            List(shellsJson.length()) { sIdx ->
                val entry = shellsJson.getJSONObject(sIdx)
                GaussianShellSpec(entry.getString("path"), entry.optDouble("arrival", 0.0).toFloat())
            }
        } else {
            buildList {
                add(GaussianShellSpec(model, 0f))
                if (prop != null) add(GaussianShellSpec(prop, 0f))
            }
        }
        Scene(
            id = item.getString("id"),
            title = item.getString("title"),
            photo = item.getString("photo"),
            model = model,
            prop = prop,
            shells = shells,
            revealSeeds = item.optString("revealSeeds").ifEmpty { null },
        )
    }
}

private fun AssetManager.samplePhoto(path: String): PhotoSample {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open(path).use { BitmapFactory.decodeStream(it, null, bounds) }
    val options = BitmapFactory.Options().apply {
        inSampleSize = (minOf(bounds.outWidth, bounds.outHeight) / 256).coerceAtLeast(1)
    }
    val bitmap = checkNotNull(open(path).use { BitmapFactory.decodeStream(it, null, options) })
    try {
        val aspect = bounds.outWidth.toFloat() / bounds.outHeight.coerceAtLeast(1)
        val w = bitmap.width
        val h = bitmap.height
        return PhotoChoreography.buildSample(aspect) { u, v ->
            val px = (u * w).toInt().coerceIn(0, w - 1)
            val py = (v * h).toInt().coerceIn(0, h - 1)
            bitmap.getPixel(px, py)
        }
    } finally {
        bitmap.recycle()
    }
}

private fun Entity.transform() = checkNotNull(components[TransformComponent::class.java])
private fun uniform(value: Float) = Vector3(value, value, value)

private class StageObjects(private val root: Entity) : AutoCloseable {
    private data class ShellLayer(
        val entity: Entity,
        val opacity: OpacityControllerComponent,
        val arrival: Float,
    )

    private val particles = DynamicParticleRenderer(
        root = root,
        maxSolid = PhotoChoreography.MAX_PARTICLES,
        maxGlow = PhotoChoreography.MAX_PARTICLES,
    )
    private val world = Entity().also { root.addChild(it); it.enabled = false }
    // The shared models use +Y down and +Z into the photo.
    private val modelBasis = Entity().also { world.addChild(it); it.transform().quaternion = Quat(1f, 0f, 0f, 0f) }
    private val resources = mutableListOf<GaussianSplattingResource>()
    private val shellLayers = mutableListOf<ShellLayer>()
    private lateinit var placement: RevealEffect.WalkIn
    private var worldRotation = Quat(0f, 0f, 0f, 1f)
    private var lastRevealCompleted = false
    private var checkAxesAt = Double.POSITIVE_INFINITY
    private var roomCalibration = false
    private var throwFacing = Vector3(0f, 0f, -1f)
    private var placementAnchor: AnchorEntity? = null
    private var worldParent = root

    fun addShell(resource: GaussianSplattingResource, arrival: Float) {
        resources.add(resource)
        val opacity = OpacityControllerComponent(0f)
        val entity = Entity().apply {
            components.set(GaussianSplattingComponent().apply { gaussianSplattingResource = resource })
            components.set(opacity)
            enabled = false
        }
        modelBasis.addChild(entity)
        shellLayers.add(ShellLayer(entity, opacity, arrival))
    }

    fun orientWorld(sceneId: String, head: HMDPose, releaseTarget: Vector3, seeds: RevealSeedCloud,
                    facing: Vector3): Vector3 {
        roomCalibration = sceneId == "christmas-room"
        checkAxesAt = Double.POSITIVE_INFINITY
        throwFacing = facing
        worldRotation = RevealEffect.throwRotation(sceneId, facing)
        placement = RevealEffect.stagePlacement(sceneId, head.position, releaseTarget, seeds, facing)
        Log.i(TAG, "Throw x=${facing.x} z=${facing.z} forwardFromHand=${dot(placement.entry - releaseTarget, facing)}")
        world.transform().quaternion = root.convertRotationFrom(worldRotation, null)
        lastRevealCompleted = false
        return placement.entry
    }

    suspend fun anchorPlacement(position: Vector3) {
        val context = currentCoroutineContext()
        // The native request may still create an anchor after reset. Keep its result so it can be removed.
        val result = withContext(NonCancellable) {
            WorldTrackingManager.createAnchor(position, EulerAngles(0f, 0f, 0f))
        }
        when (result) {
            is WorldTrackingResult.Error -> Log.w(TAG, "World anchor unavailable: ${result.errorMessage}")
            is WorldTrackingResult.Success -> {
                val uuid = checkNotNull(result.data) { "World anchor result contained no anchor" }.anchorUUID
                try {
                    context.ensureActive()
                    placementAnchor = AnchorEntity(AnchorTarget.createWorldAnchorTarget(uuid)).also { anchor ->
                        anchor.transform().apply {
                            this.position = root.convertPositionFrom(position, null)
                            quaternion = root.convertRotationFrom(Quat(0f, 0f, 0f, 1f), null)
                        }
                        root.addChild(anchor)
                    }
                    Log.i(TAG, "World anchor created")
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        val removal = WorldTrackingManager.removeAnchor(uuid)
                        if (removal is WorldTrackingResult.Error) {
                            Log.w(TAG, "World anchor cleanup failed: ${removal.errorMessage}")
                        }
                    }
                }
            }
        }
    }

    fun draw(
        choreography: PhotoChoreography,
        frame: ParticleFrame,
        seeds: RevealSeedCloud,
        head: HMDPose,
        now: Double,
    ) {
        val reveal = choreography.phase == PhotoChoreography.Phase.REVEAL
        if (reveal) {
            val age = now - (choreography.revealStartedAt ?: choreography.began)
            val pose = RevealEffect.computePose(age, choreography.releaseOrigin, placement.origin, placement.scale)
            if (!lastRevealCompleted || !world.enabled) {
                world.transform().apply {
                    position = root.convertPositionFrom(pose.worldPosition, null)
                    scaleVector = uniform(pose.worldScale)
                }
                for (layer in shellLayers) {
                    val alpha = RevealEffect.shellOpacity(pose.progress, layer.arrival)
                    val visible = alpha > 0.004f
                    if (visible) layer.opacity.opacity = alpha
                    if (layer.entity.enabled != visible) layer.entity.enabled = visible
                }
                if (pose.progress >= 1f) lastRevealCompleted = true
            }
            val anchor = placementAnchor
            if (lastRevealCompleted && anchor != null && worldParent == root) {
                root.removeChild(world)
                world.transform().apply {
                    position = anchor.convertPositionFrom(placement.origin, null)
                    quaternion = anchor.convertRotationFrom(worldRotation, null)
                    scaleVector = uniform(placement.scale)
                }
                anchor.addChild(world)
                worldParent = anchor
                checkAxesAt = now + 0.35
                Log.i(TAG, "Scene fixed to world anchor")
            }
            // Read the actual composed model transform, including its RDF basis
            // and the system anchor. Check after the anchor has settled.
            if (now >= checkAxesAt && roomCalibration && anchor != null) {
                val origin = modelBasis.convertPositionTo(Vector3(0f, 0f, 0f), null)
                fun axis(v: Vector3) = (modelBasis.convertPositionTo(v, null) - origin).unitOrZero()
                val up = axis(Vector3(0.00830163f, -0.99722356f, 0.07400201f))
                val back = axis(Vector3(0.15981444f, -0.07173019f, -0.98453754f))
                val alignment = -dot(back, throwFacing)
                Log.i(TAG, "Room axes upY=${up.y} throwAlignment=$alignment")
                checkAxesAt = Double.POSITIVE_INFINITY
                if (up.y < 0.99985f || alignment < 0.99985f) {
                    world.transform().quaternion = anchor.convertRotationFrom(worldRotation, null)
                    Log.i(TAG, "Reapplied stage axes after anchor settled")
                }
            }
            if (pose.progress < 1f) {
                RevealEffect.emitFrontierParticles(
                    cloud = seeds,
                    progress = pose.progress,
                    worldPosition = pose.worldPosition,
                    worldRotation = worldRotation,
                    worldScale = pose.worldScale,
                    headPosition = head.position,
                    seedOrigin = choreography.releaseOrigin,
                    outFrame = frame,
                )
            }
        } else if (world.enabled) {
            hideWorld()
        }
        if (reveal && !world.enabled) world.enabled = true
        particles.render(frame, head.rotation, choreography.overlaysPhone(now))
    }

    fun clear() {
        hideWorld()
        particles.hide()
        placementAnchor?.let { anchor ->
            if (worldParent == anchor) {
                anchor.removeChild(world)
                root.addChild(world)
                worldParent = root
            }
            root.removeChild(anchor)
            anchor.destroy()
            placementAnchor = null
        }
    }

    private fun hideWorld() {
        lastRevealCompleted = false
        for (layer in shellLayers) {
            layer.opacity.opacity = 0f
            if (layer.entity.enabled) layer.entity.enabled = false
        }
        if (world.enabled) world.enabled = false
    }

    override fun close() {
        clear()
        particles.close()
        for (layer in shellLayers) {
            modelBasis.removeChild(layer.entity)
            layer.entity.destroy()
        }
        shellLayers.clear()
        root.removeChild(world)
        world.destroy()
        resources.forEach { it.close() }
    }
}

private enum class Command { NONE, PREVIEW, RESET }

/**
 * Simulates the reference video's 0-2.8s sequence in front of the viewer:
 * phone held slightly down-left, right hand pinching ~20cm to the right,
 * full lock -> directional peel + screen darkening -> coherent flight -> palm gather -> release reveal.
 */
private class PreviewPickup(private val head: HMDPose, private val start: Double, aspect: Float, trackedPhone: PhotoPose?) {
    fun expired(now: Double) = now - start > 6.0
    val phonePose: PhotoPose = trackedPhone ?: run {
        val center = head.position + head.rotation.rotateVector(Vector3(-0.095f, -0.095f, -0.44f))
        val right = head.rotation.rotateVector(Vector3(1f, 0f, 0f)).unitOrZero()
        val toHead = (head.position - center).unitOrZero()
        val up = cross(toHead, right).unitOrZero().let { candidate ->
            val headUp = head.rotation.rotateVector(Vector3(0f, 1f, 0f))
            if (dot(candidate, headUp) >= 0f) candidate else candidate * -1f
        }
        val normal = cross(right, up).unitOrZero().let { candidate ->
            if (dot(candidate, toHead) >= 0f) candidate else candidate * -1f
        }
        val width = PhotoChoreography.SCREEN_WIDTH_METERS
        PhotoPose(center, right, up, normal, width, width / aspect.coerceIn(0.35f, 3.0f))
    }

    fun hand(now: Double): Hand {
        val age = now - start
        val lift = smoothRange(0.45f, 1.85f, age.toFloat())
        val tip = phonePose.center + head.rotation.rotateVector(
            Vector3(0.21f + 0.045f * lift, 0.035f * lift, 0.02f + 0.02f * lift),
        )
        val palm = tip + head.rotation.rotateVector(Vector3(0.038f, -0.038f, 0.018f))
        val gap = if (age < 0.14 || age >= 2.50) 0.07f else 0.018f
        return Hand(tip, palm, head.rotation, gap)
    }
}

@Composable
fun HomeStage() {
    val limbs = LocalStageUpperLimbRenderModelManager.current
    var photoInFront by remember { mutableStateOf(false) }
    if (photoInFront && LaunchActivity.foreground.value) {
        DisposableEffect(limbs) {
            fun applyMode(mode: UpperLimbRenderMode) {
                runCatching { limbs.setUpperLimbRenderMode(mode) }
                    .onSuccess { Log.i(TAG, "Photo overlay $mode: $it") }
                    .onFailure { Log.w(TAG, "Photo overlay unavailable: $mode", it) }
            }
            applyMode(UpperLimbRenderMode.Hidden)
            onDispose { applyMode(UpperLimbRenderMode.Default) }
        }
    }
    val context = LocalContext.current
    val assets = context.assets
    var handPermissionGranted by remember(context) {
        mutableStateOf(context.checkSelfPermission(HAND_PERMISSION) == PackageManager.PERMISSION_GRANTED)
    }
    val requestHandPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        handPermissionGranted = granted
        Log.i(TAG, "Hand tracking permission result: granted=$granted")
    }
    var cameraPermission by remember(context) {
        mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(SPATIAL_PERMISSION) == PackageManager.PERMISSION_GRANTED)
    }
    val requestCameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        cameraPermission = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(SPATIAL_PERMISSION) == PackageManager.PERMISSION_GRANTED
        Log.i(TAG, "Photo camera permission: granted=$granted")
    }
    val capturePermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            try {
                context.startForegroundService(Intent(context, SceneRecorder::class.java)
                    .putExtra(SceneRecorder.GRANT, result.data))
            } catch (e: Exception) {
                Log.e(TAG, "Recorder service unavailable", e)
                SceneRecorder.message.value = "录屏服务启动失败"
                SceneRecorder.busy.value = false
            }
        } else {
            SceneRecorder.message.value = "已取消录屏"
            SceneRecorder.busy.value = false
        }
    }
    val scenes = remember(assets) { assets.gallery() }
    var selected by remember { mutableIntStateOf(scenes.indexOfFirst { it.id == "christmas-room" }.coerceAtLeast(0)) }
    val scene = scenes[selected]
    val trigger = remember { GalleryTrigger() }
    var menu by remember { mutableStateOf(true) }
    var reload by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var showing by remember { mutableStateOf(false) }
    val panelId = remember { "$PANEL-${LaunchActivity.entry.intValue}" }
    val root = remember { Entity() }
    val target = remember { Entity().also { it.transform().position = Vector3(0f, 0f, -1.25f) } }
    val returnTarget = remember { Entity() }
    var mounted by remember { mutableStateOf(false) }
    var command by remember { mutableStateOf(Command.NONE) }
    var ready by remember(scene) { mutableStateOf(false) }
    var status by remember(scene) { mutableStateOf("正在加载场景…") }
    var handHint by remember(scene) { mutableStateOf<String?>(null) }
    val latestHead = remember { AtomicReference<HMDPose?>(null) }
    val pauseCamera = remember { AtomicReference(false) }
    var photoTargets by remember { mutableStateOf<List<RecognizedPhoto>>(emptyList()) }
    var cameraFailed by remember { mutableStateOf(false) }

    fun choose(index: Int?, lock: Boolean = true) {
        val id = index?.let { scenes[it].id }
        val at = SystemClock.elapsedRealtimeNanos() / 1e9
        if (index == null && !menu) trigger.markPlayed(scene.id, at)
        else trigger.reset(at, id.takeIf { lock })

        menu = index == null
        showing = false
        if (index != null) selected = index
        if (failed) reload++
        command = Command.RESET
        Log.i(TAG, "Gallery selection: $id mode=pinch")
    }

    LaunchedEffect(LaunchActivity.requested.value) {
        val id = LaunchActivity.requested.value ?: return@LaunchedEffect
        val index = scenes.indexOfFirst { it.id == id }
        if (index >= 0) choose(index)
        LaunchActivity.requested.value = null
    }

    androidx.activity.compose.BackHandler(enabled = !menu && !SceneRecorder.busy.value) { choose(null) }
    LaunchedEffect(menu, mounted, SceneRecorder.busy.value, LaunchActivity.foreground.value) {
        if (!mounted) return@LaunchedEffect
        returnTarget.enabled = !SceneRecorder.busy.value
        if (menu || SceneRecorder.busy.value || !LaunchActivity.foreground.value) return@LaunchedEffect
        var last: Vector3? = null
        while (isActive) {
            val pose = latestHead.get()
            if (pose != null) {
                val heading = levelHeading(pose.rotation)
                if (heading == null) { delay(100); continue }
                val point = pose.position + heading.rotateVector(Vector3(-0.32f, 0f, -1.0f))
                val prev = last
                if (prev == null || (point - prev).length() > 0.20f) {
                    returnTarget.transform().position = root.convertPositionFrom(point, null)
                    returnTarget.transform().quaternion = root.convertRotationFrom(heading, null)
                    returnTarget.enabled = true
                    last = point
                }
            }
            delay(100)
        }
    }
    LaunchedEffect(SceneRecorder.busy.value, mounted) {
        if (mounted) target.enabled = !SceneRecorder.busy.value
    }
    LaunchedEffect(Unit) {
        if (!SceneRecorder.busy.value) choose(null)
        cameraPermission = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(SPATIAL_PERMISSION) == PackageManager.PERMISSION_GRANTED
        handPermissionGranted = context.checkSelfPermission(HAND_PERMISSION) == PackageManager.PERMISSION_GRANTED
    }
    // Stay still while the user aims. Recenter on entry or if the panel leaves the field of view.
    LaunchedEffect(menu, showing, mounted, LaunchActivity.foreground.value) {
        if (!mounted || !LaunchActivity.foreground.value) return@LaunchedEffect
        val offset = if (menu) Vector3(0f, 0f, -1.15f)
            else if (showing) Vector3(0.32f, 0f, -1.05f)
            else Vector3(0.28f, 0f, -1.2f)
        var anchor: Vector3? = null
        var outsideSince = 0L
        while (isActive) {
            val head = latestHead.get()
            if (head != null) {
                val heading = levelHeading(head.rotation)
                if (heading == null) { delay(80); continue }
                val desired = head.position + heading.rotateVector(offset)
                val previous = anchor
                val now = SystemClock.elapsedRealtime()
                if (previous != null && (desired - previous).length() < (if (menu) 0.35f else 0.55f)) outsideSince = 0L
                else if (outsideSince == 0L) outsideSince = now
                if (previous == null || (outsideSince != 0L && now - outsideSince > 600)) {
                    target.transform().position = root.convertPositionFrom(desired, null)
                    target.transform().quaternion = root.convertRotationFrom(heading, null)
                    anchor = desired
                    outsideSince = 0L
                    Log.i(TAG, "Panel placed: menu=$menu showing=$showing")
                }
            }
            delay(80)
        }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    ACTION_PREVIEW -> command = Command.PREVIEW
                    ACTION_RESET -> choose(null)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(ACTION_PREVIEW)
            addAction(ACTION_RESET)
        }
        context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }

    LaunchedEffect(mounted, cameraPermission, LaunchActivity.foreground.value) {
        if (!mounted || !cameraPermission || !LaunchActivity.foreground.value) return@LaunchedEffect
        var matcher: PhotoMatcher? = null
        var loggedTargets = emptySet<String>()
        try {
            // PICO OS 6.2 can reject a native camera session while the stage is opening or headset is idle.
            while (latestHead.get() == null) delay(40)
            delay(650)
            while (isActive) {
                try {
                    val camera = withContext(Dispatchers.Default) {
                        PhotoMatcher.initialize()
                        PhotoCamera.open(context)
                    }
                    if (matcher == null) {
                        matcher = withContext(Dispatchers.Default) {
                            PhotoMatcher(context, scenes.associate { it.id to it.photo })
                        }
                    }
                    val activeMatcher = checkNotNull(matcher)
                    Log.i(TAG, "Photo camera ready")
                    cameraFailed = false
                    while (isActive) {
                        if (pauseCamera.get()) {
                            delay(100)
                            continue
                        }
                        val pose = latestHead.get()
                        val matches = pose?.let {
                            val observedAt = SystemClock.elapsedRealtimeNanos() / 1e9
                            withContext(Dispatchers.Default) { camera.capture(activeMatcher, pose, observedAt) }
                        }.orEmpty()
                        photoTargets = matches
                        val ids = matches.map { it.sceneId }.toSet()
                        if (ids != loggedTargets) {
                            for (id in ids - loggedTargets) Log.i(TAG, "Photo match: $id true")
                            for (id in loggedTargets - ids) Log.i(TAG, "Photo match: $id false")
                            loggedTargets = ids
                        }
                        delay(if (matches.isEmpty()) 60L else 16L)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    photoTargets = emptyList()
                    cameraFailed = true
                    Log.w(TAG, "Photo camera unavailable, retrying in 2.5s: ${failure.message}")
                    delay(2500)
                }
            }
        } finally {
            photoTargets = emptyList()
            matcher?.close()
        }
    }

    LaunchedEffect(mounted, scene, reload) {
        failed = false
        ready = false
        showing = false
        target.enabled = !SceneRecorder.busy.value
        if (!mounted) return@LaunchedEffect
        val hmd = HMDTrackingProvider()
        val hands = HandTrackingProvider()
        var stage: StageObjects? = null
        var handStarted = false
        var anchorJob: Job? = null
        try {
            command = Command.NONE
            val photo = withContext(Dispatchers.IO) { assets.samplePhoto(scene.photo) }
            val revealSeeds = withContext(Dispatchers.IO) {
                scene.revealSeeds?.let { path -> assets.open(path).use(RevealSeedCloud::read) } ?: RevealSeedCloud.EMPTY
            }
            val choreography = PhotoChoreography(photo)
            val particleFrame = ParticleFrame(PhotoChoreography.MAX_PARTICLES, PhotoChoreography.MAX_PARTICLES)
            val objects = StageObjects(root)
            stage = objects
            for (shell in scene.shells) {
                objects.addShell(GaussianSplattingResource.load(shell.path), shell.arrival)
            }
            val headResult = hmd.start()
            Log.i(
                TAG,
                "Scene ready: ${scene.id}; dots=${photo.dots.size} (${photo.columns}x${photo.rows}); " +
                    "shells=${scene.shells.size}; seeds=${revealSeeds.count}; head=$headResult handPermission=$handPermissionGranted",
            )
            ready = true
            status = READY_HINT

            var previousPhase = choreography.phase
            var previousReceived = false
            var previousHandData = hands.latestData
            var latestHandTime = Double.NEGATIVE_INFINITY
            var loggedHead = false
            var loggedHand = false
            var handState = hands.state
            var handSupport = hands.supportState
            var revealFinished = false
            var preview: PreviewPickup? = null
            var latestPlane: PhotoPose? = null
            var lastPoseObservedAt = Double.NEGATIVE_INFINITY
            while (isActive) {
                val now = SystemClock.elapsedRealtimeNanos() / 1e9
                val head = hmd.latestData?.hmdPose
                latestHead.set(head)
                if (handPermissionGranted && !handStarted) {
                    val result = hands.start()
                    handStarted = true
                    Log.i(TAG, "Hand tracking start: ${scene.id} $result support=${hands.supportState}")
                }
                val state = hands.state
                val support = hands.supportState
                if (state != handState || support != handSupport) {
                    handState = state
                    handSupport = support
                    Log.i(TAG, "Hand provider: ${scene.id} $state support=$support")
                }
                if (command == Command.RESET) {
                    command = Command.NONE
                    preview = null
                    showing = false
                    revealFinished = false
                    choreography.reset()
                    latestPlane = null
                    lastPoseObservedAt = Double.NEGATIVE_INFINITY
                    particleFrame.clear()
                    objects.clear()
                    anchorJob?.cancel()
                    pauseCamera.set(false)
                    target.enabled = !SceneRecorder.busy.value
                    status = READY_HINT
                    Log.i(TAG, "Reset cleared scene and particles: ${scene.id}")
                }
                if (head != null) {
                    if (!loggedHead) {
                        Log.i(TAG, "First headset pose: ${scene.id}")
                        loggedHead = true
                    }
                    val handData = hands.latestData
                    if (handData != previousHandData) latestHandTime = now
                    previousHandData = handData
                    val freshHandData = handData?.takeIf { now - latestHandTime < PhotoChoreography.HAND_GRACE }
                    val hand = freshHandData?.right?.let { pose ->
                        val index = pose[Index.INDEX_TIP].position
                        val thumb = pose[Index.THUMB_TIP].position
                        val palm = pose[Index.PALM]
                        val wrist = pose[Index.WRIST].position
                        fun straight(base: Index, joint: Index, tip: Index) =
                            extendedFinger(pose[base].position, pose[joint].position, pose[tip].position, wrist)
                        val spread = (index - thumb).length() >= PhotoChoreography.PINCH_OUT &&
                            straight(Index.THUMB_PROXIMAL, Index.THUMB_DISTAL, Index.THUMB_TIP) &&
                            straight(Index.INDEX_PROXIMAL, Index.INDEX_INTERMEDIATE, Index.INDEX_TIP) &&
                            straight(Index.MIDDLE_PROXIMAL, Index.MIDDLE_INTERMEDIATE, Index.MIDDLE_TIP) &&
                            straight(Index.RING_PROXIMAL, Index.RING_INTERMEDIATE, Index.RING_TIP) &&
                            straight(Index.LITTLE_PROXIMAL, Index.LITTLE_INTERMEDIATE, Index.LITTLE_TIP)
                        Hand((index + thumb) * 0.5f, palm.position, palm.rotation, (index - thumb).length(), spread, latestHandTime)
                    }
                    if (hand != null && !loggedHand) {
                        Log.i(TAG, "First right-hand sample: ${scene.id}")
                        loggedHand = true
                    }
                    when (command) {
                        Command.PREVIEW -> {
                            revealFinished = false
                            choreography.reset(preview = true)
                            objects.clear()
                            anchorJob?.cancel()
                            val trackedPhone = photoTargets.firstOrNull { it.sceneId == scene.id }?.target?.estimatePose(now)
                            menu = false
                            showing = false

                            trigger.markPlayed(scene.id, now)
                            preview = PreviewPickup(head, now, photo.aspect, trackedPhone?.takeUnless { it.estimatedDepth })
                            status = "正在预览 0–2 秒捏取剥离…"
                            Log.i(TAG, "Preview started: ${scene.id} trackedPhone=${trackedPhone != null}")
                        }
                        Command.NONE, Command.RESET -> Unit
                    }
                    command = Command.NONE

                    if (preview?.expired(now) == true) {
                        choose(null)
                        continue
                    }
                    val freshPhotos = photoTargets.filter { it.target.isFresh(now) }
                    val available = preview == null && (choreography.phase == PhotoChoreography.Phase.READY || revealFinished)
                    if (available) {
                        val identities = photoTargets.filter { it.target.recentIdentity(now) }
                        val observed = identities.firstOrNull { it.sceneId == scene.id } ?: identities.singleOrNull()
                        val id = trigger.accept(observed, true)
                        if (id != null) {
                            menu = false
                            Log.i(TAG, "Photo selected, waiting for pinch: $id")
                            if (id != scene.id) {
                                selected = scenes.indexOfFirst { it.id == id }
                                break
                            }
                        }
                    }
                    val demo = preview
                    val targetPhoto = freshPhotos.firstOrNull { it.sceneId == scene.id }?.target
                    val candidate = bestPhotoPoseForPickup(freshPhotos, hand?.tip, now, scene.id)
                    val matchedActive = candidate?.takeIf { it.first.sceneId == scene.id }
                    if (matchedActive != null) {
                        val rawPose = matchedActive.second
                        val observedAt = matchedActive.first.target.observedAt
                        if (observedAt > lastPoseObservedAt) {
                            latestPlane = rawPose
                            lastPoseObservedAt = observedAt
                        }
                    } else if (freshPhotos.any { it.sceneId != scene.id }) {
                        latestPlane = null
                    }

                    val activePose = demo?.phonePose ?: latestPlane?.takeIf {
                        pickupFrameCurrent(now, lastPoseObservedAt)
                    }
                    choreography.step(
                        hand = demo?.hand(now) ?: hand.takeUnless { menu },
                        headPos = head.position,
                        headRot = head.rotation,
                        now = now,
                        photoPose = activePose,
                        outFrame = particleFrame,
                    )

                    if (demo == null && previousPhase != choreography.phase &&
                        choreography.phase == PhotoChoreography.Phase.HELD) {
                        Log.i(TAG, "Pickup frame age=${((now - lastPoseObservedAt) * 1000).toInt()}ms")
                    }
                    photoInFront = choreography.overlaysPhone(now)
                    if (choreography.phase != previousPhase) {
                        status = when (choreography.phase) {
                            PhotoChoreography.Phase.READY -> READY_HINT
                            PhotoChoreography.Phase.HELD -> if (demo != null) "正在预览…" else "粒子正在飞向指尖，请保持捏合。"
                            PhotoChoreography.Phase.REVEAL -> {
                                preview = null
                                if (demo == null) Log.i(TAG, "Five fingers open: ${scene.id}")
                                val placement = objects.orientWorld(scene.id, head, choreography.releaseTarget, revealSeeds, choreography.throwFacing)
                                anchorJob = launch {
                                    try {
                                        objects.anchorPlacement(placement)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        Log.w(TAG, "World anchor unavailable", failure)
                                    }
                                }
                                revealFinished = false
                                "正在展开…"
                            }
                        }
                        Log.i(TAG, "Phase: ${scene.id} ${choreography.phase} solid=${particleFrame.solidCount} glow=${particleFrame.glowCount}")
                    }
                    if (choreography.hasReceived && !previousReceived) {
                        status = if (demo != null) "正在预览…" else "粒子已聚到指尖，摊开五指放置。"
                        Log.i(TAG, "Photo held: ${scene.id}")
                    }
                    if (choreography.phase == PhotoChoreography.Phase.REVEAL && !revealFinished &&
                        now - (choreography.revealStartedAt ?: choreography.began) > PhotoChoreography.REVEAL_SECONDS) {
                        revealFinished = true
                        showing = true
                        status = "场景已固定。先确认周围空旷，再靠近看。"
                        Log.i(TAG, "Reveal completed: ${scene.id}")
                    }
                    pauseCamera.set(choreography.phase == PhotoChoreography.Phase.REVEAL && !revealFinished)
                    target.enabled = !SceneRecorder.busy.value
                    previousPhase = choreography.phase
                    previousReceived = choreography.hasReceived

                    handHint = if (preview == null && choreography.phase == PhotoChoreography.Phase.READY) {
                        when {
                            !cameraPermission -> "请允许相机和空间数据权限。"
                            cameraFailed -> "正在重新连接相机…"
                            menu -> "选择场景或出示照片，右手捏起，五指摊开放置。"
                            !handPermissionGranted || support == DataProvider.SupportState.WITHOUT_PERMISSION ->
                                "请在系统提示或应用权限中允许手部追踪。"
                            targetPhoto == null && activePose == null -> "等待识别配对照片。"
                            activePose == null -> "已识别照片，请稳住手机，等待测距。"
                            hand == null -> "等待右手追踪。请放下手柄，将右手移入视野。"
                            else -> "已识别，右手拇指和食指捏起，摊开五指放置。"
                        }
                    } else null

                    objects.draw(choreography, particleFrame, revealSeeds, head, now)
                } else {
                    photoInFront = false
                    if (command != Command.NONE) status = "等待头显定位，请戴上头显。"
                }
                val periodMs = if (choreography.phase == PhotoChoreography.Phase.READY || revealFinished) 22L else 11L
                val elapsedMs = ((SystemClock.elapsedRealtimeNanos() / 1e9 - now) * 1000).toLong()
                delay((periodMs - elapsedMs).coerceAtLeast(1L))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.e(TAG, "Stage failed: ${scene.id}", failure)
            failed = true

            menu = true
            status = "加载失败，请重新点选场景。"
            ready = false
        } finally {
            photoInFront = false
            anchorJob?.cancel()
            pauseCamera.set(false)
            target.enabled = !SceneRecorder.busy.value
            latestHead.set(null)
            if (handStarted) hands.stop()
            hmd.stop()
            stage?.close()
        }
    }

    SpatialView(
        initial = { content, attachments ->
            content.addEntity(root)
            root.addChild(target)
            root.addChild(returnTarget)
            val back = attachments.entity("$panelId-return")
            back?.let(returnTarget::addChild)
            Log.i(TAG, "Return attached: ${back != null}")
            val panel = attachments.entity(panelId)
            Log.i(TAG, "Panel attached: ${panel != null}")
            panel?.let(target::addChild)
            mounted = true
        },
        attachments = {
            AttachmentPanel(id = "$panelId-return") {
                Column(Modifier.width(188.dp)) {
                    if (!menu && !SceneRecorder.busy.value) {
                        Button(onClick = {
                            Log.i(TAG, "Return to gallery")
                            choose(null)
                        }, modifier = Modifier.width(188.dp)) { Text("返回选场景", fontSize = 20.sp) }
                    } else {
                        Text(" ", color = Color.Transparent, fontSize = 1.sp)
                    }
                }
            }
            AttachmentPanel(id = panelId) {
                Column(
                    Modifier.width(if (menu) 550.dp else 440.dp)
                        .background(Color(0xF217232B), RoundedCornerShape(24.dp))
                        .padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(if (menu) "PinchDrop · 选择场景" else scene.title, color = Color.White, fontSize = 25.sp)
                    if (!menu || !ready) Text(status, color = Color(0xFFE6F1F4), fontSize = 18.sp)
                    handHint?.let { Text(it, color = Color(0xFF93D6E2), fontSize = 16.sp) }
                    if (menu) {
                        Button(onClick = {
                            val gallery = context.packageManager.getLaunchIntentForPackage(context.packageName)
                            if (gallery != null) context.startActivity(gallery.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        }) { Text("返回 Unity 相册") }
                        for (pair in scenes.indices.chunked(2)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                for (index in pair) {
                                    Button(onClick = { choose(index) }, modifier = Modifier.width(246.dp)) {
                                        Text(scenes[index].title, fontSize = 16.sp)
                                    }
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!cameraPermission) {
                            Button(
                                onClick = { requestCameraPermission.launch(arrayOf(Manifest.permission.CAMERA, SPATIAL_PERMISSION)) },
                                enabled = ready,
                            ) { Text("允许照片识别和测距") }
                        }
                        if (!handPermissionGranted) {
                            Button(
                                onClick = {
                                    command = Command.RESET
                                    handPermissionGranted = context.checkSelfPermission(HAND_PERMISSION) == PackageManager.PERMISSION_GRANTED
                                    if (!handPermissionGranted) requestHandPermission.launch(HAND_PERMISSION)
                                },
                                enabled = ready,
                            ) { Text("允许手部追踪") }
                        }
                    }
                    if (!menu) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { choose(null) }) { Text("返回菜单") }
                        Button(onClick = { command = Command.PREVIEW }, enabled = ready) { Text("直接预览") }
                        Button(onClick = { choose(selected) }, enabled = ready) { Text("重置") }
                    }
                    if (!menu) {
                        Button(onClick = {
                            if (!SceneRecorder.busy.value) {
                                SceneRecorder.message.value = ""
                                SceneRecorder.busy.value = true
                                target.enabled = false
                                returnTarget.enabled = false
                                try {
                                    capturePermission.launch(context.getSystemService(MediaProjectionManager::class.java)
                                        .createScreenCaptureIntent())
                                } catch (e: Exception) {
                                    Log.e(TAG, "Capture permission unavailable", e)
                                    SceneRecorder.message.value = "系统未提供录屏授权"
                                    SceneRecorder.busy.value = false
                                }
                            }
                        }, enabled = ready && !SceneRecorder.busy.value, modifier = Modifier.width(396.dp)) {
                            Text("开始拍摄")
                        }
                        Text(SceneRecorder.message.value.ifEmpty { "隐藏面板，录制 30 秒后自动保存" },
                            color = Color(0xFF93D6E2), fontSize = 15.sp)
                    }
                }
            }
        },
    )
}


