package com.example.ar

import android.graphics.PixelFormat
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.game.DeploySelection
import com.example.game.DroneType
import com.example.game.EnemyAiAgent
import com.example.game.EnemyAiState
import com.example.game.GamePhase
import com.example.game.OffScreenIndicator
import com.example.game.RadarBlip
import com.example.game.SpatialRing360
import com.example.sensor.OrientationTracker
import com.google.android.filament.Camera
import com.google.android.filament.View
import dev.romainguy.kotlin.math.Float3
import io.github.sceneview.Scene
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.math.Scale
import io.github.sceneview.node.Node
import io.github.sceneview.rememberCameraNode
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberEnvironment
import io.github.sceneview.rememberMainLightNode
import io.github.sceneview.rememberMaterialLoader
import io.github.sceneview.rememberModelLoader
import io.github.sceneview.rememberNodes
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private const val SENSOR_AR_TAG = "Sensor3DArSceneView"
private const val SENSOR_FLOOR_Y_M = -1.30f

private class ActiveSensorSurvivalUnit(
    val agent: EnemyAiAgent,
    val rootContainer: Node,
    val rig: Creature3DRig,
)

private class ActiveSensorProjectile(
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

private class ActiveSensorParticle(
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

private class SensorArRuntime {
    val activeUnits = mutableListOf<ActiveSensorSurvivalUnit>()
    val activePortals = mutableListOf<Node>()
    val activeProjectiles = mutableListOf<ActiveSensorProjectile>()
    val activeParticles = mutableListOf<ActiveSensorParticle>()

    var nextUnitId: Long = 1L
    var lastFrameNanos: Long = 0L
    var elapsedSec: Float = 0f
    var currentLockedId: Long? = null
    var currentLockedType: DroneType? = null
    var currentLockedDist: Float = 0f
    var currentLockedState: String? = null
    var hasSpawnedInitialWave: Boolean = false
    var loggedError: Boolean = false
    var viewportHorizontalFovDeg: Float = 42f
    var viewportVerticalFovDeg: Float = 74f

    var pendingReset: Boolean = false
    var pendingFireCount: Int = 0
    var pendingExpandCount: Int = 0
    var pendingPlaceTap: Pair<Float, Float>? = null
}

/**
 * Full-screen real CameraX live video background + transparent Filament PBR 3D SceneView overlay,
 * driven directly by the phone's physical orientation sensors (360° aiming, zero drag/pan).
 * Renders the exact same real animated GLB Zombies & realistic 3D Lions with full 7-state AI FSM
 * and 2m / 5m / 10m persistent world-space coordinates on non-ARCore phones.
 */
@Composable
fun Sensor3DArSceneView(
    phase: GamePhase,
    wave: Int,
    isDeployMode: Boolean,
    deploySelection: DeploySelection,
    isMapExpanded: Boolean,
    azimuthDeg: Float,
    pitchDeg: Float,
    playerLatitude: Double,
    playerLongitude: Double,
    fireTriggerId: Long,
    resetTriggerId: Long,
    expandTriggerId: Long,
    placeRequest: Pair<Long, Pair<Float, Float>>?,
    callbacks: ArCombatCallbacks,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize(),
    ) {
        LiveCameraXBackdrop(modifier = Modifier.fillMaxSize())

        TransparentFilament3DWorld(
            phase = phase,
            wave = wave,
            isDeployMode = isDeployMode,
            deploySelection = deploySelection,
            isMapExpanded = isMapExpanded,
            azimuthDeg = azimuthDeg,
            pitchDeg = pitchDeg,
            playerLatitude = playerLatitude,
            playerLongitude = playerLongitude,
            fireTriggerId = fireTriggerId,
            resetTriggerId = resetTriggerId,
            expandTriggerId = expandTriggerId,
            placeRequest = placeRequest,
            callbacks = callbacks,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun LiveCameraXBackdrop(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember(context) {
        PreviewView(context).apply {
            // PERFORMANCE uses a default-Z SurfaceView (Z=-2) so the transparent Filament 3D SceneView
            // with setZOrderMediaOverlay(true) (Z=-1) renders ON TOP of the camera and BELOW the HUD (Z=0).
            // (COMPATIBLE uses TextureView at Z=0, which completely hides a Z=-1 SurfaceView!)
            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(context, lifecycleOwner, previewView) {
        val future = runCatching { ProcessCameraProvider.getInstance(context) }.getOrNull()
        var boundProvider: ProcessCameraProvider? = null
        future?.addListener(
            {
                runCatching {
                    val provider = future.get()
                    boundProvider = provider
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                    )
                }.onFailure { err ->
                    Log.w(SENSOR_AR_TAG, "CameraX unavailable for backdrop", err)
                }
            },
            ContextCompat.getMainExecutor(context),
        )
        onDispose {
            runCatching { boundProvider?.unbindAll() }
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier,
    )
}

@Composable
private fun TransparentFilament3DWorld(
    phase: GamePhase,
    wave: Int,
    isDeployMode: Boolean,
    deploySelection: DeploySelection,
    isMapExpanded: Boolean,
    azimuthDeg: Float,
    pitchDeg: Float,
    playerLatitude: Double,
    playerLongitude: Double,
    fireTriggerId: Long,
    resetTriggerId: Long,
    expandTriggerId: Long,
    placeRequest: Pair<Long, Pair<Float, Float>>?,
    callbacks: ArCombatCallbacks,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val engine = rememberEngine()
    val modelLoader = rememberModelLoader(engine)
    val materialLoader = rememberMaterialLoader(engine)
    val environment = rememberEnvironment(engine = engine, isOpaque = false)
    val mainLightNode = rememberMainLightNode(engine = engine)
    val cameraNode = rememberCameraNode(engine = engine) {
        position = Position(0f, 0f, 0f)
    }
    val childNodes = rememberNodes()

    val factory = remember(context, engine, modelLoader, materialLoader) {
        Creature3DFactory(context, engine, materialLoader, modelLoader)
    }
    val runtime = remember { SensorArRuntime() }

    val currentPhase by rememberUpdatedState(phase)
    val currentWave by rememberUpdatedState(wave)
    val currentIsDeployMode by rememberUpdatedState(isDeployMode)
    val currentDeploySelection by rememberUpdatedState(deploySelection)
    val currentIsMapExpanded by rememberUpdatedState(isMapExpanded)
    val currentAzimuth by rememberUpdatedState(azimuthDeg)
    val currentPitch by rememberUpdatedState(pitchDeg)
    val currentLat by rememberUpdatedState(playerLatitude)
    val currentLon by rememberUpdatedState(playerLongitude)
    val currentCallbacks by rememberUpdatedState(callbacks)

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

    fun clearAllNodes() {
        for (u in runtime.activeUnits) {
            factory.releaseRig(u.rig)
            childNodes.remove(u.rootContainer)
        }
        runtime.activeUnits.clear()
        for (p in runtime.activePortals) childNodes.remove(p)
        runtime.activePortals.clear()
        for (b in runtime.activeProjectiles) childNodes.remove(b.node)
        runtime.activeProjectiles.clear()
        for (f in runtime.activeParticles) childNodes.remove(f.node)
        runtime.activeParticles.clear()
        runtime.currentLockedId = null
        runtime.currentLockedType = null
        runtime.currentLockedDist = 0f
        runtime.currentLockedState = null
    }

    fun livingEnemyCount(): Int = runtime.activeUnits.count { it.agent.isAlive }

    fun spawnCreatureAtWorld(type: DroneType, wx: Float, wz: Float): Boolean {
        if (livingEnemyCount() >= EnemyAiAgent.MAX_ACTIVE_ENEMIES) return false

        var sx = wx
        var sz = wz
        val dist = sqrt(sx * sx + sz * sz)
        if (dist < EnemyAiAgent.SPAWN_DIST_SHORT_M) {
            val len = dist.coerceAtLeast(0.01f)
            sx = (sx / len) * EnemyAiAgent.SPAWN_DIST_SHORT_M
            sz = (sz / len) * EnemyAiAgent.SPAWN_DIST_SHORT_M
        }

        val rig = factory.acquireRig(type)
        val yawToPlayer = Math.toDegrees(atan2((-sx).toDouble(), (-sz).toDouble())).toFloat()

        val agent = EnemyAiAgent(
            id = runtime.nextUnitId++,
            type = type,
            worldX = sx,
            floorY = SENSOR_FLOOR_Y_M,
            worldZ = sz,
            facingYawDeg = yawToPlayer,
            initialState = if (dist < 4.5f) EnemyAiState.PATROL else EnemyAiState.IDLE,
        )

        val container = Node(engine = engine).apply {
            position = Position(sx, SENSOR_FLOOR_Y_M, sz)
            rotation = Rotation(0f, yawToPlayer, 0f)
            addChildNode(rig.rootNode)
        }
        childNodes.add(container)

        runtime.activeUnits.add(
            ActiveSensorSurvivalUnit(
                agent = agent,
                rootContainer = container,
                rig = rig,
            )
        )
        return true
    }

    fun spawnSquadAround(headingDeg: Float, count: Int, waveNum: Int) {
        val baseRad = Math.toRadians(headingDeg.toDouble()).toFloat()
        val roomLeft = (EnemyAiAgent.MAX_ACTIVE_ENEMIES - livingEnemyCount()).coerceAtLeast(0)
        val toSpawn = count.coerceAtMost(roomLeft)

        // Compass convention: 0° = North (-Z), +90° = East (+X)
        val spawnPoints = SpatialRing360.generateDistribution(
            originX = 0f,
            originZ = 0f,
            floorY = SENSOR_FLOOR_Y_M,
            forwardX = sin(baseRad),
            forwardZ = -cos(baseRad),
            count = toSpawn,
        )

        spawnPoints.forEachIndexed { idx, pt ->
            val type = EnemyAiAgent.chooseEnemyType(waveNum, idx)
            val spawned = runCatching {
                spawnCreatureAtWorld(
                    type = type,
                    wx = pt.worldX,
                    wz = pt.worldZ,
                )
            }.onFailure { err ->
                Log.e(SENSOR_AR_TAG, "360 spawn[$idx] failed for $type", err)
            }.getOrDefault(false)
            Log.i(
                SENSOR_AR_TAG,
                "360 spawn[$idx] sector=${pt.sectorName} angle=${"%.1f".format(pt.angleFromFrontDeg)}° dist=${"%.1f".format(pt.distanceMeters)}m pos=(${"%.2f".format(pt.worldX)},$SENSOR_FLOOR_Y_M,${"%.2f".format(pt.worldZ)}) type=$type ok=$spawned",
            )
        }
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
                ActiveSensorParticle(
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
        val pitchAngleDeg = -Math.toDegrees(
            atan2(dirY.toDouble(), sqrt(dirX * dirX + dirZ * dirZ).toDouble())
        ).toFloat()

        val node = factory.createTracerBoltNode().apply {
            position = Position(sx, sy, sz)
            rotation = Rotation(x = pitchAngleDeg, y = yawDeg, z = 0f)
        }
        childNodes.add(node)
        runtime.activeProjectiles.add(
            ActiveSensorProjectile(
                node = node,
                x = sx,
                y = sy,
                z = sz,
                vx = dirX * speed,
                vy = dirY * speed,
                vz = dirZ * speed,
                life = (len / speed).coerceIn(0.06f, 0.9f),
                targetUnitId = targetUnitId,
            )
        )
    }

    val stableOnFrame = remember(factory) {
        { nowNanos: Long ->
            runCatching {
                val dt = if (runtime.lastFrameNanos == 0L) 0.016f else {
                    ((nowNanos - runtime.lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                }
                runtime.lastFrameNanos = nowNanos
                runtime.elapsedSec += dt

                if (runtime.pendingReset) {
                    runtime.pendingReset = false
                    clearAllNodes()
                    runtime.hasSpawnedInitialWave = false
                }

                val azDeg = currentAzimuth
                val ptDeg = currentPitch.coerceIn(-80f, 80f)
                val azRad = Math.toRadians(azDeg.toDouble())
                val ptRad = Math.toRadians(ptDeg.toDouble())
                val cosPt = cos(ptRad)
                val fwdX = (sin(azRad) * cosPt).toFloat()
                val fwdY = sin(ptRad).toFloat()
                val fwdZ = (-cos(azRad) * cosPt).toFloat()

                // Orient virtual 3D camera strictly from physical phone orientation sensors
                cameraNode.lookAt(
                    eye = Float3(0f, 0f, 0f),
                    center = Float3(fwdX, fwdY, fwdZ),
                    up = Float3(0f, 1f, 0f),
                )

                val phaseNow = currentPhase
                val waveNow = currentWave
                val deployNow = currentIsDeployMode
                val mapNow = currentIsMapExpanded

                if (phaseNow == GamePhase.PLAYING && !runtime.hasSpawnedInitialWave) {
                    runtime.hasSpawnedInitialWave = true
                    val count = (EnemyAiAgent.MIN_WAVE_ENEMIES + (waveNow - 1)).coerceIn(
                        EnemyAiAgent.MIN_WAVE_ENEMIES,
                        EnemyAiAgent.MAX_ACTIVE_ENEMIES,
                    )
                    spawnSquadAround(azDeg, count = count, waveNum = waveNow)
                }

                if (runtime.pendingExpandCount > 0) {
                    val calls = runtime.pendingExpandCount
                    runtime.pendingExpandCount = 0
                    if (phaseNow == GamePhase.PLAYING) {
                        repeat(calls.coerceAtMost(2)) {
                            spawnSquadAround(azDeg, count = 4, waveNum = waveNow)
                        }
                    }
                }

                val tap = runtime.pendingPlaceTap
                if (tap != null) {
                    runtime.pendingPlaceTap = null
                    if (phaseNow == GamePhase.PLAYING && deployNow) {
                        val hLen = sqrt(fwdX * fwdX + fwdZ * fwdZ).coerceAtLeast(0.01f)
                        val px = (fwdX / hLen) * 3.6f
                        val pz = (fwdZ / hLen) * 3.6f
                        if (currentDeploySelection == DeploySelection.PORTAL) {
                            if (runtime.activePortals.size >= 6) {
                                childNodes.remove(runtime.activePortals.removeAt(0))
                            }
                            val portalNode = factory.createPortalRingNode().apply {
                                position = Position(px, SENSOR_FLOOR_Y_M, pz)
                            }
                            childNodes.add(portalNode)
                            runtime.activePortals.add(portalNode)
                        } else {
                            val type = when (currentDeploySelection) {
                                DeploySelection.DRONE -> DroneType.ZOMBIE
                                DeploySelection.BANDIT -> DroneType.LION
                                DeploySelection.WARRIOR -> DroneType.ZOMBIE_BRUTE
                                else -> DroneType.ZOMBIE
                            }
                            spawnCreatureAtWorld(type, px, pz)
                        }
                    }
                }

                if (runtime.pendingFireCount > 0) {
                    val shots = runtime.pendingFireCount
                    runtime.pendingFireCount = 0
                    if (phaseNow == GamePhase.PLAYING) {
                        val sx = fwdX * 0.30f
                        val sy = -0.18f + fwdY * 0.30f
                        val sz = fwdZ * 0.30f
                        val target = runtime.activeUnits.firstOrNull {
                            it.agent.id == runtime.currentLockedId && it.agent.isAlive
                        }
                        repeat(shots.coerceAtMost(3)) {
                            if (target != null) {
                                launchTracerBolt3D(
                                    sx = sx, sy = sy, sz = sz,
                                    tx = target.agent.worldX,
                                    ty = target.agent.floorY + target.rig.hitCenterHeightMeters,
                                    tz = target.agent.worldZ,
                                    targetUnitId = target.agent.id,
                                )
                            } else {
                                launchTracerBolt3D(
                                    sx = sx, sy = sy, sz = sz,
                                    tx = fwdX * 12f, ty = fwdY * 12f, tz = fwdZ * 12f,
                                    targetUnitId = null,
                                )
                            }
                        }
                    }
                }

                val hFwdLen = sqrt(fwdX * fwdX + fwdZ * fwdZ).coerceAtLeast(0.001f)
                val hFwdX = fwdX / hFwdLen
                val hFwdZ = fwdZ / hFwdLen
                val hRightX = -hFwdZ
                val hRightZ = hFwdX

                var bestLockUnit: ActiveSensorSurvivalUnit? = null
                var bestLockDist = Float.MAX_VALUE
                var hasDangerAlert = false
                val blips = mutableListOf<RadarBlip>()
                val offScreen = mutableListOf<OffScreenIndicator>()

                val allowCombat = phaseNow == GamePhase.PLAYING && !deployNow && !mapNow
                val hFov = runtime.viewportHorizontalFovDeg
                val vFov = runtime.viewportVerticalFovDeg
                val unitIter = runtime.activeUnits.listIterator()
                while (unitIter.hasNext()) {
                    val u = unitIter.next()
                    val agent = u.agent

                    runCatching {
                        val fovPre = SpatialRing360.evaluateVisibility(
                            camX = 0f,
                            camY = 0f,
                            camZ = 0f,
                            fwdX = fwdX,
                            fwdY = fwdY,
                            fwdZ = fwdZ,
                            targetX = agent.worldX,
                            targetY = agent.floorY + u.rig.hitCenterHeightMeters,
                            targetZ = agent.worldZ,
                            horizontalFovDeg = hFov,
                            verticalFovDeg = vFov,
                        )
                        val isClearlySeen = fovPre.isInCameraFov && abs(fovPre.relAzimuthDeg) <= hFov * 0.36f

                        val tickRes = agent.tick(
                            dt = dt,
                            playerX = 0f,
                            playerZ = 0f,
                            allowCombatAttacks = allowCombat,
                            isInPlayerFov = isClearlySeen,
                        )
                        if (tickRes.didAttackPlayer && allowCombat) {
                            currentCallbacks.onEnemyShotPlayer(tickRes.attackDamage)
                        }
                        if (tickRes.isReadyToDespawn) {
                            factory.releaseRig(u.rig)
                            childNodes.remove(u.rootContainer)
                            unitIter.remove()
                            return@runCatching
                        }

                        u.rootContainer.position = Position(agent.worldX, agent.floorY, agent.worldZ)
                        u.rootContainer.rotation = Rotation(0f, agent.facingYawDeg, 0f)
                        factory.applyRigAnimation(u.rig, agent, runtime.elapsedSec)

                        if (!agent.isAlive) return@runCatching

                        val dx = agent.worldX
                        val dy = agent.floorY + u.rig.hitCenterHeightMeters
                        val dz = agent.worldZ
                        val fov = SpatialRing360.evaluateVisibility(
                            camX = 0f,
                            camY = 0f,
                            camZ = 0f,
                            fwdX = fwdX,
                            fwdY = fwdY,
                            fwdZ = fwdZ,
                            targetX = dx,
                            targetY = dy,
                            targetZ = dz,
                            horizontalFovDeg = hFov,
                            verticalFovDeg = vFov,
                        )
                        val distMeters = fov.distanceMeters

                        if (agent.state == EnemyAiState.ATTACK || (agent.state == EnemyAiState.CHASE && distMeters < 3.0f)) {
                            hasDangerAlert = true
                        }

                        val projDot = dx * fwdX + dy * fwdY + dz * fwdZ
                        val colliderRadius = u.rig.hitRadiusMeters + 0.18f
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
                                bearingDeg = OrientationTracker.normalizeAzimuth360(azDeg + fov.relAzimuthDeg),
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
                        Log.w(SENSOR_AR_TAG, "Unit update error id=${agent.id} type=${agent.type}", err)
                    }
                }

                runtime.currentLockedId = bestLockUnit?.agent?.id
                runtime.currentLockedType = bestLockUnit?.agent?.type
                runtime.currentLockedDist = bestLockUnit?.let { bestLockDist } ?: 0f
                runtime.currentLockedState = bestLockUnit?.agent?.state?.displayPt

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
                                val killed = hitUnit.agent.applyDamage(1, 0f, 0f)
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
                        isTracking = true,
                        isSensor3DMode = true,
                        hasGlbModel = factory.hasAllRealModels,
                        lockedUnitId = runtime.currentLockedId,
                        lockedUnitType = runtime.currentLockedType,
                        lockedDistanceMeters = runtime.currentLockedDist,
                        lockedEnemyState = runtime.currentLockedState,
                        hasDangerAlert = hasDangerAlert,
                        activeUnitsCount = livingEnemyCount(),
                        activeAnchorsCount = runtime.activePortals.size,
                        arBlips = blips,
                        offScreenIndicators = offScreen,
                    )
                )
            }.onFailure { err ->
                if (!runtime.loggedError) {
                    runtime.loggedError = true
                    Log.w(SENSOR_AR_TAG, "Sensor 3D frame error", err)
                }
            }
            Unit
        }
    }

    DisposableEffect(Unit) {
        onDispose { runCatching { clearAllNodes() } }
    }

    Scene(
        modifier = modifier.fillMaxSize(),
        engine = engine,
        modelLoader = modelLoader,
        materialLoader = materialLoader,
        environment = environment,
        mainLightNode = mainLightNode,
        cameraNode = cameraNode,
        childNodes = childNodes,
        isOpaque = false,
        cameraManipulator = null,
        onGestureListener = null,
        onFrame = stableOnFrame,
        onViewCreated = {
            runCatching {
                setZOrderMediaOverlay(true)
                holder.setFormat(PixelFormat.TRANSLUCENT)
                skybox = null
                view.blendMode = View.BlendMode.TRANSLUCENT
                renderer.clearOptions = renderer.clearOptions.apply {
                    clear = true
                    clearColor = floatArrayOf(0f, 0f, 0f, 0f)
                }
                val hFovTargetDeg = 52.0
                fun updateViewportProjection(w: Int, h: Int) {
                    if (w > 1 && h > 1) {
                        val aspect = w.toDouble() / h.toDouble()
                        runCatching {
                            cameraNode.setProjection(
                                fovInDegrees = hFovTargetDeg,
                                near = 0.05f,
                                far = 60f,
                                direction = Camera.Fov.HORIZONTAL,
                                aspect = aspect,
                            )
                        }
                        val hHalfRad = Math.toRadians(hFovTargetDeg * 0.5)
                        val vFov = Math.toDegrees(2.0 * kotlin.math.atan(kotlin.math.tan(hHalfRad) / aspect)).toFloat()
                        runtime.viewportHorizontalFovDeg = hFovTargetDeg.toFloat()
                        runtime.viewportVerticalFovDeg = vFov.coerceIn(55f, 105f)
                    }
                }
                updateViewportProjection(width, height)
                addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ ->
                    updateViewportProjection(right - left, bottom - top)
                }
            }
        },
    )
}
