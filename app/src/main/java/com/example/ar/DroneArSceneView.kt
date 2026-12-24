package com.example.ar

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.game.DeploySelection
import com.example.game.DroneType
import com.example.game.EnemyAiAgent
import com.example.game.EnemyAiState
import com.example.game.GamePhase
import com.example.game.GameUiState
import com.example.game.OffScreenIndicator
import com.example.game.RadarBlip
import com.example.game.SpatialRing360
import com.example.sensor.OrientationTracker
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.NeonCyan
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import io.github.sceneview.ar.ARScene
import io.github.sceneview.ar.arcore.createAnchorOrNull
import io.github.sceneview.ar.arcore.isValid
import io.github.sceneview.ar.node.AnchorNode
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.math.Scale
import io.github.sceneview.node.Node
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberMaterialLoader
import io.github.sceneview.rememberModelLoader
import io.github.sceneview.rememberNodes
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val TAG = "DroneArSceneView"
private const val DEFAULT_PLAYER_EYE_HEIGHT_M = 1.35f

private class ActiveSurvivalUnit(
    val agent: EnemyAiAgent,
    val anchorNode: AnchorNode,
    val anchorWorldX: Float,
    val anchorWorldZ: Float,
    val rig: Creature3DRig,
)

private class ActiveProjectile(
    val node: Node,
    var x: Float,
    var y: Float,
    var z: Float,
    val vx: Float,
    val vy: Float,
    val vz: Float,
    var life: Float,
    val targetUnitId: Long? = null,
)

private class ActiveImpactParticle(
    val node: Node,
    var x: Float,
    var y: Float,
    var z: Float,
    var vx: Float,
    var vy: Float,
    var vz: Float,
    var rx: Float,
    var ry: Float,
    var life: Float,
    val maxLife: Float,
)

/**
 * Plain non-Compose mutable state holder used exclusively inside ARCore's frame callback
 * so zero Compose recompositions or stale Frame references occur at 60 fps.
 */
private class ArRuntimeState {
    val activeUnits = mutableListOf<ActiveSurvivalUnit>()
    val activeAnchors = mutableListOf<AnchorNode>()
    val activeProjectiles = mutableListOf<ActiveProjectile>()
    val activeParticles = mutableListOf<ActiveImpactParticle>()

    var nextUnitId: Long = 1L
    var lastFrameNanos: Long = 0L
    var elapsedSec: Float = 0f
    var lastDetectedFloorY: Float? = null
    var currentLockedId: Long? = null
    var currentLockedType: DroneType? = null
    var currentLockedDist: Float = 0f
    var currentLockedState: String? = null
    var hasSpawnedInitialWave: Boolean = false
    var loggedFrameError: Boolean = false

    // Pending one-shot commands queued by Compose and executed safely on the live AR frame
    var pendingReset: Boolean = false
    var pendingFireCount: Int = 0
    var pendingExpandCount: Int = 0
    var pendingPlaceTap: Pair<Float, Float>? = null
}

private enum class ArAvailabilityState {
    CHECKING,
    READY,
    SENSOR_FALLBACK,
}

data class ArFrameTelemetry(
    val isTracking: Boolean = false,
    val isSensor3DMode: Boolean = false,
    val hasGlbModel: Boolean = false,
    val lockedUnitId: Long? = null,
    val lockedUnitType: DroneType? = null,
    val lockedDistanceMeters: Float = 0f,
    val lockedEnemyState: String? = null,
    val hasDangerAlert: Boolean = false,
    val activeUnitsCount: Int = 0,
    val activeAnchorsCount: Int = 0,
    val arBlips: List<RadarBlip> = emptyList(),
    val offScreenIndicators: List<OffScreenIndicator> = emptyList(),
)

interface ArCombatCallbacks {
    fun onTelemetry(telemetry: ArFrameTelemetry)
    fun onUnitHit(unitId: Long, type: DroneType, destroyed: Boolean)
    fun onEnemyShotPlayer(damage: Int)
    fun onZoneCleared()
    fun onGlbStatus(hasGlb: Boolean)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Full-screen Google ARCore + SceneView 3D Survival engine with:
 * - Real ARCore World Tracking Anchors at 2m / 5m / 10m distance tiers
 * - Tracking-loss freeze & seamless recovery without enemy drift
 * - Real animated GLB Zombies & realistic 3D Lions via instanced Filament pooling
 * - Full 7-state enemy AI FSM (IDLE, PATROL, DETECT, CHASE, ATTACK, DAMAGE, DEAD)
 * - Automatic fallback to CameraX + transparent Filament 3D Sensor AR on non-ARCore devices
 * - Zero drag/pan gestures — only the physical camera moves the view.
 */
@Composable
fun DroneArSceneView(
    state: GameUiState,
    fireTriggerId: Long,
    resetTriggerId: Long,
    expandTriggerId: Long,
    placeRequest: Pair<Long, Pair<Float, Float>>?,
    callbacks: ArCombatCallbacks,
    onArBlockedChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var arState by remember { mutableStateOf(ArAvailabilityState.CHECKING) }

    LaunchedEffect(arState) {
        onArBlockedChanged(false)
    }

    LaunchedEffect(Unit) {
        var availability = runCatching {
            ArCoreApk.getInstance().checkAvailability(context)
        }.getOrElse { err ->
            Log.w(TAG, "ARCore unavailable, falling back to 3D Sensor AR", err)
            arState = ArAvailabilityState.SENSOR_FALLBACK
            return@LaunchedEffect
        }

        var attempts = 0
        while (availability.isTransient && attempts < 8) {
            delay(200L)
            availability = runCatching {
                ArCoreApk.getInstance().checkAvailability(context)
            }.getOrDefault(ArCoreApk.Availability.UNKNOWN_ERROR)
            attempts++
        }

        arState = if (availability == ArCoreApk.Availability.SUPPORTED_INSTALLED) {
            ArAvailabilityState.READY
        } else {
            Log.i(TAG, "ARCore availability=$availability; starting CameraX + 3D PBR Sensor AR")
            ArAvailabilityState.SENSOR_FALLBACK
        }
    }

    when (arState) {
        ArAvailabilityState.READY -> {
            ArCoreActiveScene(
                phase = state.phase,
                wave = state.wave,
                isDeployMode = state.isDeployMode,
                deploySelection = state.deploySelection,
                isMapExpanded = state.isMapExpanded,
                azimuthDeg = state.azimuthDeg,
                playerLatitude = state.playerLatitude,
                playerLongitude = state.playerLongitude,
                fireTriggerId = fireTriggerId,
                resetTriggerId = resetTriggerId,
                expandTriggerId = expandTriggerId,
                placeRequest = placeRequest,
                callbacks = callbacks,
                onSessionFailure = { error ->
                    Log.w(TAG, "ARCore session failed, switching to 3D Sensor AR", error)
                    arState = ArAvailabilityState.SENSOR_FALLBACK
                },
                modifier = modifier,
            )
        }

        ArAvailabilityState.SENSOR_FALLBACK -> {
            Sensor3DArSceneView(
                phase = state.phase,
                wave = state.wave,
                isDeployMode = state.isDeployMode,
                deploySelection = state.deploySelection,
                isMapExpanded = state.isMapExpanded,
                azimuthDeg = state.azimuthDeg,
                pitchDeg = state.pitchDeg,
                playerLatitude = state.playerLatitude,
                playerLongitude = state.playerLongitude,
                fireTriggerId = fireTriggerId,
                resetTriggerId = resetTriggerId,
                expandTriggerId = expandTriggerId,
                placeRequest = placeRequest,
                callbacks = callbacks,
                modifier = modifier,
            )
        }

        ArAvailabilityState.CHECKING -> {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .background(DeepNavy),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(color = NeonCyan)
                    Text(
                        text = stringResource(R.string.ar_checking_status),
                        style = MaterialTheme.typography.labelMedium,
                        color = NeonCyan,
                    )
                }
            }
        }
    }
}

@Composable
private fun ArCoreActiveScene(
    phase: GamePhase,
    wave: Int,
    isDeployMode: Boolean,
    deploySelection: DeploySelection,
    isMapExpanded: Boolean,
    azimuthDeg: Float,
    playerLatitude: Double,
    playerLongitude: Double,
    fireTriggerId: Long,
    resetTriggerId: Long,
    expandTriggerId: Long,
    placeRequest: Pair<Long, Pair<Float, Float>>?,
    callbacks: ArCombatCallbacks,
    onSessionFailure: (Exception) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val engine = rememberEngine()
    val modelLoader = rememberModelLoader(engine)
    val materialLoader = rememberMaterialLoader(engine)
    val childNodes = rememberNodes()

    val factory = remember(context, engine, modelLoader, materialLoader) {
        Creature3DFactory(context, engine, materialLoader, modelLoader)
    }

    val runtime = remember { ArRuntimeState() }

    val currentPhase by rememberUpdatedState(phase)
    val currentWave by rememberUpdatedState(wave)
    val currentIsDeployMode by rememberUpdatedState(isDeployMode)
    val currentDeploySelection by rememberUpdatedState(deploySelection)
    val currentIsMapExpanded by rememberUpdatedState(isMapExpanded)
    val currentAzimuth by rememberUpdatedState(azimuthDeg)
    val currentLat by rememberUpdatedState(playerLatitude)
    val currentLon by rememberUpdatedState(playerLongitude)
    val currentCallbacks by rememberUpdatedState(callbacks)
    val currentOnSessionFailure by rememberUpdatedState(onSessionFailure)

    LaunchedEffect(factory.hasAllRealModels) {
        currentCallbacks.onGlbStatus(factory.hasAllRealModels)
    }

    LaunchedEffect(resetTriggerId) {
        if (resetTriggerId > 0L) runtime.pendingReset = true
    }
    LaunchedEffect(phase) {
        if (phase == GamePhase.START || phase == GamePhase.GAME_OVER) {
            runtime.pendingReset = true
        }
    }
    LaunchedEffect(fireTriggerId) {
        if (fireTriggerId > 0L) runtime.pendingFireCount++
    }
    LaunchedEffect(expandTriggerId) {
        if (expandTriggerId > 0L) runtime.pendingExpandCount++
    }
    LaunchedEffect(placeRequest?.first) {
        val req = placeRequest ?: return@LaunchedEffect
        runtime.pendingPlaceTap = req.second
    }

    fun clearAllArNodes() {
        for (u in runtime.activeUnits) {
            factory.releaseRig(u.rig)
            childNodes.remove(u.anchorNode)
            runCatching { u.anchorNode.anchor.detach() }
        }
        runtime.activeUnits.clear()
        for (a in runtime.activeAnchors) {
            childNodes.remove(a)
            runCatching { a.anchor.detach() }
        }
        runtime.activeAnchors.clear()
        for (p in runtime.activeProjectiles) {
            childNodes.remove(p.node)
        }
        runtime.activeProjectiles.clear()
        for (f in runtime.activeParticles) {
            childNodes.remove(f.node)
        }
        runtime.activeParticles.clear()
        runtime.currentLockedId = null
        runtime.currentLockedType = null
        runtime.currentLockedDist = 0f
        runtime.currentLockedState = null
    }

    fun spawnImpactBurst3D(wx: Float, wy: Float, wz: Float, isLethal: Boolean) {
        val count = if (isLethal) 16 else 8
        repeat(count) { i ->
            val node = factory.createImpactParticleNode(
                isCrimson = i % 3 != 0,
                isBright = i % 4 == 0,
            )
            node.position = Position(wx, wy, wz)
            val theta = Random.nextFloat() * 2f * PI.toFloat()
            val speed = if (isLethal) 1.4f + Random.nextFloat() * 2.8f else 0.9f + Random.nextFloat() * 1.9f
            val vy = if (isLethal) 0.9f + Random.nextFloat() * 2.8f else 0.4f + Random.nextFloat() * 1.6f
            val life = if (isLethal) 0.65f + Random.nextFloat() * 0.45f else 0.35f + Random.nextFloat() * 0.25f
            childNodes.add(node)
            runtime.activeParticles.add(
                ActiveImpactParticle(
                    node = node,
                    x = wx,
                    y = wy,
                    z = wz,
                    vx = cos(theta) * speed,
                    vy = vy,
                    vz = sin(theta) * speed,
                    rx = Random.nextFloat() * 360f,
                    ry = Random.nextFloat() * 360f,
                    life = life,
                    maxLife = life,
                )
            )
        }
    }

    fun livingEnemyCount(): Int = runtime.activeUnits.count { it.agent.isAlive }

    fun spawnCreatureInWorld(
        session: Session,
        type: DroneType,
        worldX: Float,
        floorY: Float,
        worldZ: Float,
        playerX: Float,
        playerZ: Float,
    ): Boolean {
        if (livingEnemyCount() >= EnemyAiAgent.MAX_ACTIVE_ENEMIES) return false

        // Ensure minimum safe clearance from the player so enemies never spawn inside the camera
        var sx = worldX
        var sz = worldZ
        val dx = sx - playerX
        val dz = sz - playerZ
        val dist = sqrt(dx * dx + dz * dz)
        if (dist < EnemyAiAgent.SPAWN_DIST_SHORT_M) {
            val len = dist.coerceAtLeast(0.01f)
            sx = playerX + (dx / len) * EnemyAiAgent.SPAWN_DIST_SHORT_M
            sz = playerZ + (dz / len) * EnemyAiAgent.SPAWN_DIST_SHORT_M
        }

        val rig = factory.acquireRig(type)
        val anchor: Anchor = runCatching {
            session.createAnchor(Pose.makeTranslation(sx, floorY, sz))
        }.onFailure {
            factory.releaseRig(rig)
        }.getOrNull() ?: run {
            factory.releaseRig(rig)
            return false
        }

        val yawToPlayer = Math.toDegrees(
            atan2((playerX - sx).toDouble(), (playerZ - sz).toDouble())
        ).toFloat()

        val agent = EnemyAiAgent(
            id = runtime.nextUnitId++,
            type = type,
            worldX = sx,
            floorY = floorY,
            worldZ = sz,
            facingYawDeg = yawToPlayer,
            initialState = if (dist < 4.5f) EnemyAiState.PATROL else EnemyAiState.IDLE,
        )

        rig.rootNode.position = Position(0f, 0f, 0f)
        rig.rootNode.rotation = Rotation(0f, yawToPlayer, 0f)

        val anchorNode = AnchorNode(engine = engine, anchor = anchor)
        anchorNode.addChildNode(rig.rootNode)
        childNodes.add(anchorNode)

        runtime.activeUnits.add(
            ActiveSurvivalUnit(
                agent = agent,
                anchorNode = anchorNode,
                anchorWorldX = sx,
                anchorWorldZ = sz,
                rig = rig,
            )
        )
        return true
    }

    fun resolveRealFloorY(frame: Frame, camY: Float): Float {
        // Prefer real detected horizontal floor plane below camera height
        val floorPlane = runCatching {
            frame.getUpdatedTrackables(Plane::class.java)
                .filter {
                    it.trackingState == TrackingState.TRACKING &&
                        it.type == Plane.Type.HORIZONTAL_UPWARD_FACING &&
                        it.centerPose.ty() < camY - 0.55f
                }
                .minByOrNull { abs(it.centerPose.ty() - (camY - DEFAULT_PLAYER_EYE_HEIGHT_M)) }
        }.getOrNull()

        if (floorPlane != null) {
            runtime.lastDetectedFloorY = floorPlane.centerPose.ty()
            return floorPlane.centerPose.ty()
        }
        return runtime.lastDetectedFloorY ?: (camY - DEFAULT_PLAYER_EYE_HEIGHT_M)
    }

    fun spawnWaveSquad(session: Session, frame: Frame, camPose: Pose, count: Int, waveNum: Int) {
        val camX = camPose.tx()
        val camY = camPose.ty()
        val camZ = camPose.tz()
        val floorY = resolveRealFloorY(frame, camY)

        val forward = camPose.zAxis // ARCore camera forward is -Z
        val fwdX = -forward[0]
        val fwdZ = -forward[2]

        val roomLeft = (EnemyAiAgent.MAX_ACTIVE_ENEMIES - livingEnemyCount()).coerceAtLeast(0)
        val toSpawn = count.coerceAtMost(roomLeft)

        // Distribute every enemy across distinct 360° compass sectors around the player's
        // initial position and camera heading (Front, Right, Back, Left, and diagonals).
        val spawnPoints = SpatialRing360.generateDistribution(
            originX = camX,
            originZ = camZ,
            floorY = floorY,
            forwardX = fwdX,
            forwardZ = fwdZ,
            count = toSpawn,
        )

        spawnPoints.forEachIndexed { idx, pt ->
            val type = EnemyAiAgent.chooseEnemyType(waveNum, idx)
            runCatching {
                spawnCreatureInWorld(
                    session = session,
                    type = type,
                    worldX = pt.worldX,
                    floorY = pt.worldY,
                    worldZ = pt.worldZ,
                    playerX = camX,
                    playerZ = camZ,
                )
            }.onFailure { err ->
                Log.e(TAG, "ARCore 360 spawn[$idx] failed for $type", err)
            }
        }
    }

    fun launchTracerBolt3D(
        sx: Float,
        sy: Float,
        sz: Float,
        tx: Float,
        ty: Float,
        tz: Float,
        targetUnitId: Long? = null,
    ) {
        val dx = tx - sx
        val dy = ty - sy
        val dz = tz - sz
        val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.01f)
        val speed = 22.0f
        val dirX = dx / len
        val dirY = dy / len
        val dirZ = dz / len

        val yawDeg = Math.toDegrees(atan2(dirX.toDouble(), dirZ.toDouble())).toFloat()
        val pitchDeg = -Math.toDegrees(
            atan2(dirY.toDouble(), sqrt(dirX * dirX + dirZ * dirZ).toDouble())
        ).toFloat()

        val node = factory.createTracerBoltNode().apply {
            position = Position(sx, sy, sz)
            rotation = Rotation(x = pitchDeg, y = yawDeg, z = 0f)
        }
        val travelLife = (len / speed).coerceIn(0.06f, 0.9f)
        childNodes.add(node)
        runtime.activeProjectiles.add(
            ActiveProjectile(
                node = node,
                x = sx,
                y = sy,
                z = sz,
                vx = dirX * speed,
                vy = dirY * speed,
                vz = dirZ * speed,
                life = travelLife,
                targetUnitId = targetUnitId,
            )
        )
    }

    fun handleTapPlacement(session: Session, frame: Frame, tapX: Float, tapY: Float) {
        val hitAnchor = runCatching {
            frame.hitTest(tapX, tapY)
                .firstOrNull { it.isValid(depthPoint = true, point = true) }
                ?.createAnchorOrNull()
        }.getOrNull()

        val camPose = frame.camera.pose
        val camX = camPose.tx()
        val camY = camPose.ty()
        val camZ = camPose.tz()
        val forward = camPose.zAxis
        val floorY = resolveRealFloorY(frame, camY)

        val fallbackX = camX - forward[0] * 3.5f
        val fallbackZ = camZ - forward[2] * 3.5f

        val finalAnchor = hitAnchor ?: runCatching {
            session.createAnchor(Pose.makeTranslation(fallbackX, floorY, fallbackZ))
        }.getOrNull() ?: return

        if (currentDeploySelection == DeploySelection.PORTAL) {
            if (runtime.activeAnchors.size >= 6) {
                val oldest = runtime.activeAnchors.removeAt(0)
                childNodes.remove(oldest)
                runCatching { oldest.anchor.detach() }
            }
            val portalNode = AnchorNode(engine = engine, anchor = finalAnchor).apply {
                addChildNode(factory.createPortalRingNode())
            }
            childNodes.add(portalNode)
            runtime.activeAnchors.add(portalNode)
        } else {
            val type = when (currentDeploySelection) {
                DeploySelection.DRONE -> DroneType.ZOMBIE
                DeploySelection.BANDIT -> DroneType.LION
                DeploySelection.WARRIOR -> DroneType.ZOMBIE_BRUTE
                else -> DroneType.ZOMBIE
            }
            val p = finalAnchor.pose
            runCatching { finalAnchor.detach() }
            spawnCreatureInWorld(
                session = session,
                type = type,
                worldX = p.tx(),
                floorY = p.ty().coerceAtMost(camY - 0.6f),
                worldZ = p.tz(),
                playerX = camX,
                playerZ = camZ,
            )
        }
    }

    // Remembered ONCE so ARScene's update block NEVER calls session.configure() repeatedly per frame!
    val stableSessionConfig = remember {
        { session: Session, config: Config ->
            runCatching {
                config.lightEstimationMode = Config.LightEstimationMode.ENVIRONMENTAL_HDR
            }.onFailure {
                runCatching { config.lightEstimationMode = Config.LightEstimationMode.AMBIENT_INTENSITY }
            }
            runCatching {
                config.depthMode = if (session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) {
                    Config.DepthMode.AUTOMATIC
                } else {
                    Config.DepthMode.DISABLED
                }
            }.onFailure {
                runCatching { config.depthMode = Config.DepthMode.DISABLED }
            }
            runCatching {
                config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
            }.onFailure {
                runCatching { config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL }
            }
            runCatching { config.focusMode = Config.FocusMode.AUTO }
            runCatching { config.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE }
            Unit
        }
    }

    val stableOnSessionFailed = remember {
        { error: Exception ->
            currentOnSessionFailure(error)
        }
    }

    val stableOnSessionUpdated = remember(factory) {
        { session: Session, frame: Frame ->
            runCatching {
                val nowNanos = frame.timestamp
                val dt = if (runtime.lastFrameNanos == 0L) 0.016f else {
                    ((nowNanos - runtime.lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                }
                runtime.lastFrameNanos = nowNanos
                runtime.elapsedSec += dt

                if (runtime.pendingReset) {
                    runtime.pendingReset = false
                    clearAllArNodes()
                    runtime.hasSpawnedInitialWave = false
                }

                val isTracking = frame.camera.trackingState == TrackingState.TRACKING
                val camPose = frame.camera.pose
                val camX = camPose.tx()
                val camY = camPose.ty()
                val camZ = camPose.tz()
                val zAxis = camPose.zAxis
                val fwdX = -zAxis[0]
                val fwdY = -zAxis[1]
                val fwdZ = -zAxis[2]

                val phaseNow = currentPhase
                val waveNow = currentWave
                val deployNow = currentIsDeployMode
                val mapNow = currentIsMapExpanded

                // Spawn initial wave distributed across the full 360° around the player (6 to 8 enemies)
                if (isTracking && phaseNow == GamePhase.PLAYING && !runtime.hasSpawnedInitialWave) {
                    runtime.hasSpawnedInitialWave = true
                    val count = (EnemyAiAgent.MIN_WAVE_ENEMIES + (waveNow - 1)).coerceIn(
                        EnemyAiAgent.MIN_WAVE_ENEMIES,
                        EnemyAiAgent.MAX_ACTIVE_ENEMIES,
                    )
                    spawnWaveSquad(session, frame, camPose, count = count, waveNum = waveNow)
                }

                // Consume queued frontier expansions
                if (runtime.pendingExpandCount > 0) {
                    val expandCalls = runtime.pendingExpandCount
                    runtime.pendingExpandCount = 0
                    if (isTracking && phaseNow == GamePhase.PLAYING) {
                        repeat(expandCalls.coerceAtMost(2)) {
                            spawnWaveSquad(session, frame, camPose, count = 4, waveNum = waveNow)
                        }
                    }
                }

                // Consume queued tap placement
                val tap = runtime.pendingPlaceTap
                if (tap != null) {
                    runtime.pendingPlaceTap = null
                    if (isTracking && phaseNow == GamePhase.PLAYING && deployNow) {
                        handleTapPlacement(session, frame, tap.first, tap.second)
                    }
                }

                // Consume queued player shots on live frame
                if (runtime.pendingFireCount > 0) {
                    val shots = runtime.pendingFireCount
                    runtime.pendingFireCount = 0
                    if (phaseNow == GamePhase.PLAYING && isTracking) {
                        val startX = camX + fwdX * 0.28f
                        val startY = camY - 0.16f + fwdY * 0.28f
                        val startZ = camZ + fwdZ * 0.28f
                        val target = runtime.activeUnits.firstOrNull {
                            it.agent.id == runtime.currentLockedId && it.agent.isAlive
                        }
                        repeat(shots.coerceAtMost(3)) {
                            if (target != null) {
                                val ap = target.anchorNode.worldPosition
                                val tx = ap.x + (target.agent.worldX - target.anchorWorldX)
                                val ty = ap.y + target.rig.hitCenterHeightMeters
                                val tz = ap.z + (target.agent.worldZ - target.anchorWorldZ)
                                launchTracerBolt3D(startX, startY, startZ, tx, ty, tz, target.agent.id)
                            } else {
                                launchTracerBolt3D(
                                    sx = startX,
                                    sy = startY,
                                    sz = startZ,
                                    tx = camX + fwdX * 12f,
                                    ty = camY + fwdY * 12f,
                                    tz = camZ + fwdZ * 12f,
                                    targetUnitId = null,
                                )
                            }
                        }
                    }
                }

                // 1. Update Enemy AI FSM, world-anchored positions, animations & center raycast lock-on
                var bestLockUnit: ActiveSurvivalUnit? = null
                var bestLockDist = Float.MAX_VALUE
                var hasDangerAlert = false
                val blips = mutableListOf<RadarBlip>()
                val offScreen = mutableListOf<OffScreenIndicator>()

                val horizFwdLen = sqrt(fwdX * fwdX + fwdZ * fwdZ).coerceAtLeast(0.001f)
                val hFwdX = fwdX / horizFwdLen
                val hFwdZ = fwdZ / horizFwdLen
                val hRightX = -hFwdZ
                val hRightZ = hFwdX
                val camPitchDeg = Math.toDegrees(atan2(fwdY.toDouble(), horizFwdLen.toDouble())).toFloat()

                // Compute portrait horizontal/vertical FOV from ARCore camera intrinsics when valid
                val (camHFovDeg, camVFovDeg) = runCatching {
                    val intrinsics = frame.camera.imageIntrinsics
                    val dims = intrinsics.imageDimensions
                    val fl = intrinsics.focalLength
                    if (dims[0] > 0 && dims[1] > 0 && fl[0] > 1f && fl[1] > 1f) {
                        val fovSensorX = Math.toDegrees(2.0 * kotlin.math.atan((dims[0] / 2.0) / fl[0])).toFloat()
                        val fovSensorY = Math.toDegrees(2.0 * kotlin.math.atan((dims[1] / 2.0) / fl[1])).toFloat()
                        // Camera sensor is typically landscape, so swap for portrait display
                        minOf(fovSensorX, fovSensorY).coerceIn(38f, 68f) to
                            maxOf(fovSensorX, fovSensorY).coerceIn(52f, 82f)
                    } else {
                        SpatialRing360.DEFAULT_HORIZONTAL_FOV_DEG to SpatialRing360.DEFAULT_VERTICAL_FOV_DEG
                    }
                }.getOrDefault(SpatialRing360.DEFAULT_HORIZONTAL_FOV_DEG to SpatialRing360.DEFAULT_VERTICAL_FOV_DEG)

                val allowCombat = phaseNow == GamePhase.PLAYING && !deployNow && !mapNow
                val unitIter = runtime.activeUnits.listIterator()
                while (unitIter.hasNext()) {
                    val u = unitIter.next()
                    val agent = u.agent

                    runCatching {
                        // Live world position anchored to ARCore AnchorNode
                        val localXPre = agent.worldX - u.anchorWorldX
                        val localZPre = agent.worldZ - u.anchorWorldZ
                        val apPre = u.anchorNode.worldPosition
                        val fovPre = SpatialRing360.evaluateVisibility(
                            camX = camX,
                            camY = camY,
                            camZ = camZ,
                            fwdX = fwdX,
                            fwdY = fwdY,
                            fwdZ = fwdZ,
                            targetX = apPre.x + localXPre,
                            targetY = apPre.y + u.rig.hitCenterHeightMeters,
                            targetZ = apPre.z + localZPre,
                            horizontalFovDeg = camHFovDeg,
                            verticalFovDeg = camVFovDeg,
                        )
                        val isClearlySeen = fovPre.isInCameraFov && abs(fovPre.relAzimuthDeg) <= camHFovDeg * 0.36f

                        // Freeze AI simulation while ARCore loses tracking so world positions never drift;
                        // unalerted enemies outside central camera view remain patrolling their assigned sector!
                        if (isTracking) {
                            val tickRes = agent.tick(
                                dt = dt,
                                playerX = camX,
                                playerZ = camZ,
                                allowCombatAttacks = allowCombat,
                                isInPlayerFov = isClearlySeen,
                            )
                            if (tickRes.didAttackPlayer && allowCombat) {
                                currentCallbacks.onEnemyShotPlayer(tickRes.attackDamage)
                            }
                            if (tickRes.isReadyToDespawn) {
                                factory.releaseRig(u.rig)
                                childNodes.remove(u.anchorNode)
                                runCatching { u.anchorNode.anchor.detach() }
                                unitIter.remove()
                                return@runCatching
                            }
                        }

                        // Keep enemy anchored to its real ARCore floor anchor + local AI displacement
                        val localX = agent.worldX - u.anchorWorldX
                        val localZ = agent.worldZ - u.anchorWorldZ
                        u.rig.rootNode.position = Position(localX, 0f, localZ)
                        u.rig.rootNode.rotation = Rotation(0f, agent.facingYawDeg, 0f)

                        factory.applyRigAnimation(u.rig, agent, runtime.elapsedSec)

                        if (!agent.isAlive) return@runCatching

                        val ap = u.anchorNode.worldPosition
                        val wx = ap.x + localX
                        val wy = ap.y + u.rig.hitCenterHeightMeters
                        val wz = ap.z + localZ

                        val dx = wx - camX
                        val dy = wy - camY
                        val dz = wz - camZ
                        val fov = SpatialRing360.evaluateVisibility(
                            camX = camX,
                            camY = camY,
                            camZ = camZ,
                            fwdX = fwdX,
                            fwdY = fwdY,
                            fwdZ = fwdZ,
                            targetX = wx,
                            targetY = wy,
                            targetZ = wz,
                            horizontalFovDeg = camHFovDeg,
                            verticalFovDeg = camVFovDeg,
                        )
                        val distMeters = fov.distanceMeters

                        if (agent.state == EnemyAiState.ATTACK || (agent.state == EnemyAiState.CHASE && distMeters < 3.0f)) {
                            hasDangerAlert = true
                        }

                        // Center-camera 3D raycast sphere hit detection (only when target is in front)
                        val projDot = dx * fwdX + dy * fwdY + dz * fwdZ
                        val colliderRadius = u.rig.hitRadiusMeters + 0.14f
                        if (projDot > 0.25f) {
                            val perpDistSq = (dx * dx + dy * dy + dz * dz) - (projDot * projDot)
                            if (perpDistSq <= colliderRadius * colliderRadius && distMeters < bestLockDist) {
                                bestLockDist = distMeters
                                bestLockUnit = u
                            }
                        }

                        blips.add(
                            RadarBlip(
                                id = agent.id,
                                latitude = currentLat,
                                longitude = currentLon,
                                bearingDeg = OrientationTracker.normalizeAzimuth360(currentAzimuth + fov.relAzimuthDeg),
                                relativeAzimuthDeg = fov.relAzimuthDeg,
                                distanceMeters = distMeters,
                                type = agent.type,
                                isCharging = agent.isThreatening,
                                isAnchor = false,
                                label = agent.type.displayNamePt,
                            )
                        )

                        if (!fov.isInCameraFov) {
                            offScreen.add(
                                OffScreenIndicator(
                                    deltaAzimuthDeg = fov.relAzimuthDeg,
                                    deltaPitchDeg = fov.relPitchDeg,
                                    distanceMeters = distMeters,
                                    type = agent.type,
                                    isCharging = agent.isThreatening,
                                )
                            )
                        }
                    }.onFailure { err ->
                        Log.w(TAG, "ARCore unit update error id=${agent.id} type=${agent.type}", err)
                    }
                }

                runtime.currentLockedId = bestLockUnit?.agent?.id
                runtime.currentLockedType = bestLockUnit?.agent?.type
                runtime.currentLockedDist = bestLockUnit?.let { bestLockDist } ?: 0f
                runtime.currentLockedState = bestLockUnit?.agent?.state?.displayPt

                // 2. Advance 3D tracer bolts & resolve impacts
                val projIter = runtime.activeProjectiles.listIterator()
                while (projIter.hasNext()) {
                    val p = projIter.next()
                    p.x += p.vx * dt
                    p.y += p.vy * dt
                    p.z += p.vz * dt
                    p.life -= dt
                    p.node.position = Position(p.x, p.y, p.z)

                    if (p.life <= 0f) {
                        childNodes.remove(p.node)
                        projIter.remove()
                        if (p.targetUnitId != null) {
                            val hitUnit = runtime.activeUnits.firstOrNull {
                                it.agent.id == p.targetUnitId && it.agent.isAlive
                            }
                            if (hitUnit != null) {
                                val killed = hitUnit.agent.applyDamage(1, camX, camZ)
                                spawnImpactBurst3D(p.x, p.y, p.z, isLethal = killed)
                                currentCallbacks.onUnitHit(hitUnit.agent.id, hitUnit.agent.type, destroyed = killed)
                                if (killed && livingEnemyCount() == 0) {
                                    runtime.hasSpawnedInitialWave = false
                                    currentCallbacks.onZoneCleared()
                                }
                            }
                        } else {
                            spawnImpactBurst3D(p.x, p.y, p.z, isLethal = false)
                        }
                    }
                }

                // 3. Animate impact particles
                val partIter = runtime.activeParticles.listIterator()
                while (partIter.hasNext()) {
                    val f = partIter.next()
                    f.vy -= 7.2f * dt
                    f.x += f.vx * dt
                    f.y += f.vy * dt
                    f.z += f.vz * dt
                    f.rx += 240f * dt
                    f.ry += 190f * dt
                    f.life -= dt
                    if (f.life <= 0f) {
                        childNodes.remove(f.node)
                        partIter.remove()
                    } else {
                        val scaleF = (f.life / f.maxLife).coerceIn(0.05f, 1f)
                        f.node.position = Position(f.x, f.y, f.z)
                        f.node.rotation = Rotation(x = f.rx, y = f.ry, z = 0f)
                        f.node.scale = Scale(scaleF)
                    }
                }

                currentCallbacks.onTelemetry(
                    ArFrameTelemetry(
                        isTracking = isTracking,
                        isSensor3DMode = false,
                        hasGlbModel = factory.hasAllRealModels,
                        lockedUnitId = runtime.currentLockedId,
                        lockedUnitType = runtime.currentLockedType,
                        lockedDistanceMeters = runtime.currentLockedDist,
                        lockedEnemyState = runtime.currentLockedState,
                        hasDangerAlert = hasDangerAlert,
                        activeUnitsCount = livingEnemyCount(),
                        activeAnchorsCount = runtime.activeAnchors.size,
                        arBlips = blips,
                        offScreenIndicators = offScreen,
                    )
                )
            }.onFailure { err ->
                if (!runtime.loggedFrameError) {
                    runtime.loggedFrameError = true
                    Log.w(TAG, "Transient AR frame error suppressed", err)
                }
            }
            Unit
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { clearAllArNodes() }
        }
    }

    ARScene(
        modifier = modifier.fillMaxSize(),
        engine = engine,
        modelLoader = modelLoader,
        materialLoader = materialLoader,
        childNodes = childNodes,
        planeRenderer = isDeployMode,
        onGestureListener = null,
        sessionConfiguration = stableSessionConfig,
        onSessionFailed = stableOnSessionFailed,
        onSessionUpdated = stableOnSessionUpdated,
    )
}
