package com.example.ar

import android.graphics.PixelFormat
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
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
import com.example.game.GamePhase
import com.example.game.OffScreenIndicator
import com.example.game.RadarBlip
import com.example.sensor.OrientationTracker
import com.example.ui.theme.DeepNavy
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

private class ActiveSensorUnit(
    val id: Long,
    val type: DroneType,
    val rootContainer: Node,
    val rig: Drone3DRig,
    var worldX: Float,
    var worldY: Float,
    var worldZ: Float,
    var hp: Int,
    val bobPhase: Float,
    var rotorAngle: Float = 0f,
    var shootTimer: Float,
    var chargeRatio: Float = 0f,
    var hitFlashTimer: Float = 0f,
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
    val isEnemy: Boolean,
    val targetUnitId: Long? = null,
)

private class ActiveSensorFragment(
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
    val activeUnits = mutableListOf<ActiveSensorUnit>()
    val activePortals = mutableListOf<Node>()
    val activeProjectiles = mutableListOf<ActiveSensorProjectile>()
    val activeFragments = mutableListOf<ActiveSensorFragment>()

    var nextUnitId: Long = 1L
    var lastFrameNanos: Long = 0L
    var elapsedSec: Float = 0f
    var currentLockedId: Long? = null
    var currentLockedType: DroneType? = null
    var currentLockedDist: Float = 0f
    var hasSpawnedInitialWave: Boolean = false
    var loggedError: Boolean = false

    var pendingReset: Boolean = false
    var pendingFireCount: Int = 0
    var pendingExpandCount: Int = 0
    var pendingPlaceTap: Pair<Float, Float>? = null
}

/**
 * Full-screen real CameraX live video background + transparent Filament PBR 3D SceneView overlay,
 * driven directly by the phone's physical orientation sensors (360° aiming, zero drag/pan).
 * Activates automatically on phones where Google ARCore is not supported or unavailable so
 * every player can still fight real metallic 3D drones, bandits, and warriors in their space.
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
        modifier = modifier
            .fillMaxSize()
            .background(DeepNavy),
    ) {
        // Layer 1 (Z = -2): Real rear camera feed via CameraX SurfaceView
        LiveCameraXBackdrop(modifier = Modifier.fillMaxSize())

        // Layer 2 (Z = -1): Transparent Filament PBR 3D SceneView driven by OrientationTracker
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
        Drone3DFactory(context, engine, materialLoader, modelLoader)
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

    LaunchedEffect(factory.hasGlbModel) {
        currentCallbacks.onGlbStatus(factory.hasGlbModel)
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
        for (u in runtime.activeUnits) childNodes.remove(u.rootContainer)
        runtime.activeUnits.clear()
        for (p in runtime.activePortals) childNodes.remove(p)
        runtime.activePortals.clear()
        for (b in runtime.activeProjectiles) childNodes.remove(b.node)
        runtime.activeProjectiles.clear()
        for (f in runtime.activeFragments) childNodes.remove(f.node)
        runtime.activeFragments.clear()
        runtime.currentLockedId = null
        runtime.currentLockedType = null
        runtime.currentLockedDist = 0f
    }

    fun spawnUnitAtWorld(type: DroneType, wx: Float, wy: Float, wz: Float) {
        val container = Node(engine = engine).apply {
            position = Position(wx, wy, wz)
        }
        val rig = factory.createUnitRig(type)
        container.addChildNode(rig.rootNode)
        childNodes.add(container)
        runtime.activeUnits.add(
            ActiveSensorUnit(
                id = runtime.nextUnitId++,
                type = type,
                rootContainer = container,
                rig = rig,
                worldX = wx,
                worldY = wy,
                worldZ = wz,
                hp = type.maxHp,
                bobPhase = Random.nextFloat() * 6.28f,
                shootTimer = type.shootCooldownSec * (0.75f + Random.nextFloat() * 0.55f),
            )
        )
    }

    fun spawnSquadAround(headingDeg: Float, count: Int, waveNum: Int) {
        val baseRad = Math.toRadians(headingDeg.toDouble()).toFloat()
        repeat(count) { idx ->
            val type = when {
                waveNum == 1 && idx == 0 -> DroneType.SCOUT
                waveNum == 1 && idx == 1 -> DroneType.BANDIT
                waveNum == 1 && idx == count - 1 -> DroneType.WARRIOR
                else -> listOf(
                    DroneType.SCOUT,
                    DroneType.ASSAULT,
                    DroneType.HEAVY,
                    DroneType.BANDIT,
                    DroneType.WARRIOR,
                ).random()
            }
            val spreadRad = if (idx < 2) {
                if (idx == 0) -0.26f else 0.28f
            } else {
                Random.nextFloat() * 2f * PI.toFloat() - PI.toFloat()
            }
            val az = baseRad + spreadRad
            val dist = 2.6f + Random.nextFloat() * 4.8f // 2.6m..7.4m
            val heightY = if (type.isGroundUnit) {
                -0.30f + Random.nextFloat() * 0.40f
            } else {
                0.10f + Random.nextFloat() * 0.90f
            }
            // Compass convention: 0° = North (-Z), +90° = East (+X)
            spawnUnitAtWorld(
                type = type,
                wx = sin(az) * dist,
                wy = heightY,
                wz = -cos(az) * dist,
            )
        }
    }

    fun spawnExplosion3D(wx: Float, wy: Float, wz: Float, type: DroneType) {
        val accent = factory.materials.accentFor(type)
        val count = if (type == DroneType.HEAVY || type == DroneType.WARRIOR) 18 else 12
        repeat(count) { i ->
            val node = factory.createFragmentNode(isBright = i % 2 == 0, accent = accent)
            node.position = Position(wx, wy, wz)
            val theta = Random.nextFloat() * 2f * PI.toFloat()
            val speed = 1.6f + Random.nextFloat() * 3.8f
            val vy = 0.8f + Random.nextFloat() * 3.4f
            childNodes.add(node)
            runtime.activeFragments.add(
                ActiveSensorFragment(
                    node = node,
                    x = wx,
                    y = wy,
                    z = wz,
                    vx = cos(theta) * speed,
                    vy = vy,
                    vz = sin(theta) * speed,
                    rx = Random.nextFloat() * 360f,
                    ry = Random.nextFloat() * 360f,
                    life = 0.85f + Random.nextFloat() * 0.45f,
                    maxLife = 1.3f,
                )
            )
        }
    }

    fun launchProjectile3D(
        sx: Float,
        sy: Float,
        sz: Float,
        tx: Float,
        ty: Float,
        tz: Float,
        isEnemy: Boolean,
        targetUnitId: Long? = null,
    ) {
        val dx = tx - sx
        val dy = ty - sy
        val dz = tz - sz
        val len = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.01f)
        val speed = if (isEnemy) 7.5f else 18.0f
        val dirX = dx / len
        val dirY = dy / len
        val dirZ = dz / len
        val yawDeg = Math.toDegrees(atan2(dirX.toDouble(), dirZ.toDouble())).toFloat()
        val pitchAngleDeg = -Math.toDegrees(
            atan2(dirY.toDouble(), sqrt(dirX * dirX + dirZ * dirZ).toDouble())
        ).toFloat()

        val node = factory.createLaserBoltNode(isEnemy).apply {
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
                life = (len / speed).coerceIn(0.08f, 1.4f),
                isEnemy = isEnemy,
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
                    spawnSquadAround(azDeg, count = (4 + waveNow).coerceAtMost(8), waveNum = waveNow)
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
                        val px = fwdX * 3.6f
                        val pz = fwdZ * 3.6f
                        if (currentDeploySelection == DeploySelection.PORTAL) {
                            if (runtime.activePortals.size >= 6) {
                                childNodes.remove(runtime.activePortals.removeAt(0))
                            }
                            val portalNode = factory.createPortalRingNode().apply {
                                position = Position(px, -0.85f, pz)
                            }
                            childNodes.add(portalNode)
                            runtime.activePortals.add(portalNode)
                        } else {
                            val type = when (currentDeploySelection) {
                                DeploySelection.DRONE -> listOf(DroneType.SCOUT, DroneType.ASSAULT, DroneType.HEAVY).random()
                                DeploySelection.BANDIT -> DroneType.BANDIT
                                DeploySelection.WARRIOR -> DroneType.WARRIOR
                                else -> DroneType.SCOUT
                            }
                            val py = if (type.isGroundUnit) -0.15f else 0.40f
                            spawnUnitAtWorld(type, px, py, pz)
                        }
                    }
                }

                if (runtime.pendingFireCount > 0) {
                    val shots = runtime.pendingFireCount
                    runtime.pendingFireCount = 0
                    if (phaseNow == GamePhase.PLAYING) {
                        val sx = fwdX * 0.35f
                        val sy = -0.18f + fwdY * 0.35f
                        val sz = fwdZ * 0.35f
                        val target = runtime.activeUnits.firstOrNull { it.id == runtime.currentLockedId }
                        repeat(shots.coerceAtMost(3)) {
                            if (target != null) {
                                launchProjectile3D(
                                    sx = sx, sy = sy, sz = sz,
                                    tx = target.worldX, ty = target.worldY, tz = target.worldZ,
                                    isEnemy = false,
                                    targetUnitId = target.id,
                                )
                            } else {
                                launchProjectile3D(
                                    sx = sx, sy = sy, sz = sz,
                                    tx = fwdX * 10f, ty = fwdY * 10f, tz = fwdZ * 10f,
                                    isEnemy = false,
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

                var bestLockUnit: ActiveSensorUnit? = null
                var bestLockDist = Float.MAX_VALUE
                val blips = mutableListOf<RadarBlip>()
                val offScreen = mutableListOf<OffScreenIndicator>()

                for (u in runtime.activeUnits) {
                    u.rotorAngle = (u.rotorAngle + dt * (if (u.type == DroneType.SCOUT) 1400f else 980f)) % 360f
                    for (rNode in u.rig.rotorNodes) {
                        rNode.rotation = Rotation(x = 0f, y = u.rotorAngle, z = 0f)
                    }

                    val bobY = sin(runtime.elapsedSec * 2.4f + u.bobPhase) * 0.14f
                    val bankZ = sin(runtime.elapsedSec * 1.8f + u.bobPhase) * 7f
                    u.rig.rootNode.position = Position(0f, bobY, 0f)

                    val yawToPlayer = Math.toDegrees(
                        atan2((-u.worldX).toDouble(), (-u.worldZ).toDouble())
                    ).toFloat()
                    u.rig.rootNode.rotation = Rotation(x = 0f, y = yawToPlayer, z = bankZ)

                    val dx = u.worldX
                    val dy = u.worldY + bobY
                    val dz = u.worldZ
                    val distMeters = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.1f)

                    if (u.hitFlashTimer > 0f) {
                        u.hitFlashTimer = (u.hitFlashTimer - dt).coerceAtLeast(0f)
                        u.rig.eyeSphereNode?.materialInstance = factory.materials.sparkWhite
                    } else if (u.chargeRatio > 0.35f) {
                        u.rig.eyeSphereNode?.materialInstance = factory.materials.alertRed
                    } else {
                        u.rig.eyeSphereNode?.materialInstance = u.rig.baseEyeMaterial
                    }

                    if (phaseNow == GamePhase.PLAYING && !deployNow && !mapNow && u.type.canShoot) {
                        u.shootTimer -= dt
                        u.chargeRatio = if (u.shootTimer <= 1.25f) {
                            ((1.25f - u.shootTimer) / 1.25f).coerceIn(0f, 1f)
                        } else 0f
                        if (u.shootTimer <= 0f) {
                            u.shootTimer = u.type.shootCooldownSec
                            u.chargeRatio = 0f
                            launchProjectile3D(
                                sx = dx, sy = dy, sz = dz,
                                tx = 0f, ty = -0.15f, tz = 0f,
                                isEnemy = true,
                            )
                            currentCallbacks.onEnemyShotPlayer(u.type.damage)
                        }
                    }

                    val projDot = dx * fwdX + dy * fwdY + dz * fwdZ
                    val colliderRadius = when (u.type) {
                        DroneType.SCOUT -> 0.56f
                        DroneType.ASSAULT -> 0.64f
                        DroneType.HEAVY -> 0.80f
                        DroneType.BANDIT -> 0.68f
                        DroneType.WARRIOR -> 0.76f
                    }
                    if (projDot > 0.2f) {
                        val perpDistSq = (dx * dx + dy * dy + dz * dz) - (projDot * projDot)
                        if (perpDistSq <= colliderRadius * colliderRadius && distMeters < bestLockDist) {
                            bestLockDist = distMeters
                            bestLockUnit = u
                        }
                    }

                    val fwdDot = dx * hFwdX + dz * hFwdZ
                    val rightDot = dx * hRightX + dz * hRightZ
                    val relAzDeg = OrientationTracker.normalizeAngleSigned(
                        Math.toDegrees(atan2(rightDot.toDouble(), fwdDot.toDouble())).toFloat()
                    )
                    val horizDist = sqrt(dx * dx + dz * dz).coerceAtLeast(0.01f)
                    val dronePitchDeg = Math.toDegrees(atan2(dy.toDouble(), horizDist.toDouble())).toFloat()
                    val relPitchDeg = dronePitchDeg - ptDeg

                    blips.add(
                        RadarBlip(
                            id = u.id,
                            latitude = currentLat,
                            longitude = currentLon,
                            bearingDeg = OrientationTracker.normalizeAzimuth360(azDeg + relAzDeg),
                            relativeAzimuthDeg = relAzDeg,
                            distanceMeters = distMeters,
                            type = u.type,
                            isCharging = u.chargeRatio > 0.35f,
                            isAnchor = false,
                            label = u.type.name,
                        )
                    )

                    if (abs(relAzDeg) > 30f || abs(relPitchDeg) > 37.5f) {
                        offScreen.add(
                            OffScreenIndicator(
                                deltaAzimuthDeg = relAzDeg,
                                deltaPitchDeg = relPitchDeg,
                                distanceMeters = distMeters,
                                type = u.type,
                                isCharging = u.chargeRatio > 0.35f,
                            )
                        )
                    }
                }

                runtime.currentLockedId = bestLockUnit?.id
                runtime.currentLockedType = bestLockUnit?.type
                runtime.currentLockedDist = bestLockUnit?.let { bestLockDist } ?: 0f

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
                        if (!p.isEnemy && p.targetUnitId != null) {
                            val hitUnit = runtime.activeUnits.firstOrNull { it.id == p.targetUnitId }
                            if (hitUnit != null) {
                                hitUnit.hp -= 1
                                hitUnit.hitFlashTimer = 0.14f
                                if (hitUnit.hp <= 0) {
                                    spawnExplosion3D(hitUnit.worldX, hitUnit.worldY, hitUnit.worldZ, hitUnit.type)
                                    childNodes.remove(hitUnit.rootContainer)
                                    runtime.activeUnits.remove(hitUnit)
                                    currentCallbacks.onUnitHit(hitUnit.id, hitUnit.type, destroyed = true)
                                    if (runtime.activeUnits.isEmpty()) {
                                        runtime.hasSpawnedInitialWave = false
                                        currentCallbacks.onZoneCleared()
                                    }
                                } else {
                                    currentCallbacks.onUnitHit(hitUnit.id, hitUnit.type, destroyed = false)
                                }
                            }
                        }
                    }
                }

                val fragIter = runtime.activeFragments.listIterator()
                while (fragIter.hasNext()) {
                    val f = fragIter.next()
                    f.vy -= 6.5f * dt
                    f.x += f.vx * dt
                    f.y += f.vy * dt
                    f.z += f.vz * dt
                    f.rx += 280f * dt
                    f.ry += 220f * dt
                    f.life -= dt
                    if (f.life <= 0f) {
                        childNodes.remove(f.node)
                        fragIter.remove()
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
                        hasGlbModel = factory.hasGlbModel,
                        lockedUnitId = runtime.currentLockedId,
                        lockedUnitType = runtime.currentLockedType,
                        lockedDistanceMeters = runtime.currentLockedDist,
                        activeUnitsCount = runtime.activeUnits.size,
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
                cameraNode.setProjection(
                    fovInDegrees = 70.0,
                    near = 0.05f,
                    far = 60f,
                    direction = Camera.Fov.VERTICAL,
                )
            }
        },
    )
}
