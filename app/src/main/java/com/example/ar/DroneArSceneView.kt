package com.example.ar

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.example.game.DeploySelection
import com.example.game.DroneType
import com.example.game.GamePhase
import com.example.game.GameUiState
import com.example.game.OffScreenIndicator
import com.example.game.RadarBlip
import com.example.sensor.OrientationTracker
import com.google.ar.core.Anchor
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import io.github.sceneview.ar.ARScene
import io.github.sceneview.ar.arcore.createAnchorOrNull
import io.github.sceneview.ar.arcore.isValid
import io.github.sceneview.ar.node.AnchorNode
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.node.Node
import io.github.sceneview.rememberEngine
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

private class ActiveArUnit(
    val id: Long,
    val type: DroneType,
    val anchorNode: AnchorNode,
    val rig: Drone3DRig,
    var hp: Int,
    val maxHp: Int,
    val baseHeightOffset: Float,
    val bobPhase: Float,
    var rotorAngle: Float = 0f,
    var shootTimer: Float,
    var chargeRatio: Float = 0f,
    var hitFlashTimer: Float = 0f,
    var orbitAngleRad: Float,
    var orbitRadiusMeters: Float,
    val orbitSpeed: Float,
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
    val maxLife: Float,
    val isEnemy: Boolean,
    val targetUnitId: Long? = null,
)

private class ActiveFragment(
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

data class ArFrameTelemetry(
    val isTracking: Boolean = false,
    val hasGlbModel: Boolean = false,
    val lockedUnitId: Long? = null,
    val lockedUnitType: DroneType? = null,
    val lockedDistanceMeters: Float = 0f,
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

/**
 * Full-screen Google ARCore + SceneView 3D Augmented Reality combat engine.
 * Anchors metallic PBR 3D drones (or assets/models/drone.glb), bandits, and warriors in real
 * 6DoF world space (2m–8m away, 1.2m–2.5m height) with Environmental HDR Light Estimation,
 * Depth occlusion, Plane Detection, 3D raycast lock-on, traveling 3D laser bolts, and 3D debris.
 * Zero drag/pan gestures — only the physical camera moves the view.
 */
@Composable
fun DroneArSceneView(
    state: GameUiState,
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
    val childNodes = rememberNodes()

    val factory = remember(context, engine, modelLoader, materialLoader) {
        Drone3DFactory(context, engine, materialLoader, modelLoader)
    }

    LaunchedEffect(factory.hasGlbModel) {
        callbacks.onGlbStatus(factory.hasGlbModel)
    }

    val activeUnits = remember { mutableListOf<ActiveArUnit>() }
    val activeAnchors = remember { mutableListOf<AnchorNode>() }
    val activeProjectiles = remember { mutableListOf<ActiveProjectile>() }
    val activeFragments = remember { mutableListOf<ActiveFragment>() }

    var latestSession by remember { mutableStateOf<Session?>(null) }
    var latestFrame by remember { mutableStateOf<Frame?>(null) }
    var nextUnitId by remember { mutableStateOf(1L) }
    var lastFrameNanos by remember { mutableStateOf(0L) }
    var elapsedSec by remember { mutableStateOf(0f) }
    var currentLockedId by remember { mutableStateOf<Long?>(null) }
    var currentLockedType by remember { mutableStateOf<DroneType?>(null) }
    var currentLockedDist by remember { mutableStateOf(0f) }
    var hasSpawnedInitialWave by remember { mutableStateOf(false) }

    fun clearAllArNodes() {
        for (u in activeUnits) {
            childNodes.remove(u.anchorNode)
            runCatching { u.anchorNode.anchor.detach() }
        }
        activeUnits.clear()
        for (a in activeAnchors) {
            childNodes.remove(a)
            runCatching { a.anchor.detach() }
        }
        activeAnchors.clear()
        for (p in activeProjectiles) {
            childNodes.remove(p.node)
        }
        activeProjectiles.clear()
        for (f in activeFragments) {
            childNodes.remove(f.node)
        }
        activeFragments.clear()
        currentLockedId = null
        currentLockedType = null
        currentLockedDist = 0f
    }

    fun spawnExplosion3D(wx: Float, wy: Float, wz: Float, type: DroneType) {
        val accent = factory.materials.accentFor(type)
        val count = if (type == DroneType.HEAVY || type == DroneType.WARRIOR) 20 else 14
        repeat(count) { i ->
            val node = factory.createFragmentNode(isBright = i % 2 == 0, accent = accent)
            node.position = Position(wx, wy, wz)
            val theta = Random.nextFloat() * 2f * PI.toFloat()
            val speed = 1.6f + Random.nextFloat() * 3.8f
            val vy = 0.8f + Random.nextFloat() * 3.4f
            childNodes.add(node)
            activeFragments.add(
                ActiveFragment(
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

    fun spawnUnitInWorld(
        session: Session,
        type: DroneType,
        worldX: Float,
        worldY: Float,
        worldZ: Float,
        orbitAngleRad: Float,
        orbitRadius: Float,
    ) {
        val anchor: Anchor = runCatching {
            session.createAnchor(Pose.makeTranslation(worldX, worldY, worldZ))
        }.getOrNull() ?: return

        val anchorNode = AnchorNode(engine = engine, anchor = anchor)
        val rig = factory.createUnitRig(type)
        anchorNode.addChildNode(rig.rootNode)
        childNodes.add(anchorNode)

        activeUnits.add(
            ActiveArUnit(
                id = nextUnitId++,
                type = type,
                anchorNode = anchorNode,
                rig = rig,
                hp = type.maxHp,
                maxHp = type.maxHp,
                baseHeightOffset = 0f,
                bobPhase = Random.nextFloat() * 6.28f,
                shootTimer = type.shootCooldownSec * (0.75f + Random.nextFloat() * 0.55f),
                orbitAngleRad = orbitAngleRad,
                orbitRadiusMeters = orbitRadius,
                orbitSpeed = (if (Random.nextBoolean()) 1f else -1f) * (0.18f + Random.nextFloat() * 0.16f),
            )
        )
    }

    fun spawnWaveSquad(session: Session, camPose: Pose, count: Int, wave: Int) {
        val camX = camPose.tx()
        val camY = camPose.ty()
        val camZ = camPose.tz()
        val forward = camPose.zAxis // ARCore camera forward is -Z
        val fwdX = -forward[0]
        val fwdZ = -forward[2]
        val baseYawRad = atan2(fwdX.toDouble(), fwdZ.toDouble()).toFloat()

        repeat(count) { idx ->
            val type = when {
                wave == 1 && idx == 0 -> DroneType.SCOUT
                wave == 1 && idx == 1 -> DroneType.BANDIT
                wave == 1 && idx == count - 1 -> DroneType.WARRIOR
                else -> listOf(
                    DroneType.SCOUT,
                    DroneType.ASSAULT,
                    DroneType.HEAVY,
                    DroneType.BANDIT,
                    DroneType.WARRIOR,
                ).random()
            }

            // Spawn first 2 straight ahead (2.5m..5.5m), rest around 360° perimeter (2.5m..8.0m)
            val spreadRad = if (idx < 2) {
                (if (idx == 0) -0.25f else 0.28f)
            } else {
                Random.nextFloat() * 2f * PI.toFloat() - PI.toFloat()
            }
            val angle = baseYawRad + spreadRad
            val distMeters = 2.4f + Random.nextFloat() * 5.2f // 2.4m .. 7.6m
            // Realistic standing height (1.2m–2.5m world height mapped relative to phone eye-level)
            val heightY = camY + if (type.isGroundUnit) {
                -0.25f + Random.nextFloat() * 0.35f
            } else {
                0.05f + Random.nextFloat() * 0.85f
            }

            spawnUnitInWorld(
                session = session,
                type = type,
                worldX = camX + sin(angle) * distMeters,
                worldY = heightY,
                worldZ = camZ + cos(angle) * distMeters,
                orbitAngleRad = angle,
                orbitRadius = distMeters,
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
        val pitchDeg = -Math.toDegrees(atan2(dirY.toDouble(), sqrt(dirX * dirX + dirZ * dirZ).toDouble())).toFloat()

        val node = factory.createLaserBoltNode(isEnemy).apply {
            position = Position(sx, sy, sz)
            rotation = Rotation(x = pitchDeg, y = yawDeg, z = 0f)
        }
        childNodes.add(node)
        activeProjectiles.add(
            ActiveProjectile(
                node = node,
                x = sx,
                y = sy,
                z = sz,
                vx = dirX * speed,
                vy = dirY * speed,
                vz = dirZ * speed,
                life = (len / speed).coerceIn(0.08f, 1.4f),
                maxLife = (len / speed).coerceIn(0.08f, 1.4f),
                isEnemy = isEnemy,
                targetUnitId = targetUnitId,
            )
        )
    }

    // Reset 3D arena when starting a new game or returning to menu
    LaunchedEffect(resetTriggerId) {
        if (resetTriggerId > 0L) {
            clearAllArNodes()
            hasSpawnedInitialWave = false
        }
    }
    LaunchedEffect(state.phase) {
        if (state.phase == GamePhase.START || state.phase == GamePhase.GAME_OVER) {
            clearAllArNodes()
            hasSpawnedInitialWave = false
        }
    }

    // Handle Frontier expansion button (spawns extra 3D drones/bandits/warriors in the room!)
    LaunchedEffect(expandTriggerId) {
        if (expandTriggerId > 0L && state.phase == GamePhase.PLAYING) {
            val session = latestSession
            val frame = latestFrame
            if (session != null && frame != null && frame.camera.trackingState == TrackingState.TRACKING) {
                spawnWaveSquad(session, frame.camera.pose, count = 4, wave = state.wave)
            }
        }
    }

    // Handle explicit tap placement in COLOCAR mode using ARCore hitTest on real planes
    LaunchedEffect(placeRequest) {
        val req = placeRequest ?: return@LaunchedEffect
        val (tapX, tapY) = req.second
        val session = latestSession ?: return@LaunchedEffect
        val frame = latestFrame ?: return@LaunchedEffect
        if (frame.camera.trackingState != TrackingState.TRACKING) return@LaunchedEffect

        val hitAnchor = frame.hitTest(tapX, tapY)
            .firstOrNull { it.isValid(depthPoint = true, point = true) }
            ?.createAnchorOrNull()

        val camPose = frame.camera.pose
        val forward = camPose.zAxis
        val fallbackX = camPose.tx() - forward[0] * 3.4f
        val fallbackY = camPose.ty() + if (state.deploySelection == DeploySelection.DRONE) 0.35f else -0.15f
        val fallbackZ = camPose.tz() - forward[2] * 3.4f

        val finalAnchor = hitAnchor ?: runCatching {
            session.createAnchor(Pose.makeTranslation(fallbackX, fallbackY, fallbackZ))
        }.getOrNull() ?: return@LaunchedEffect

        if (state.deploySelection == DeploySelection.PORTAL) {
            if (activeAnchors.size >= 6) {
                val oldest = activeAnchors.removeAt(0)
                childNodes.remove(oldest)
                runCatching { oldest.anchor.detach() }
            }
            val portalNode = AnchorNode(engine = engine, anchor = finalAnchor).apply {
                addChildNode(factory.createPortalRingNode())
            }
            childNodes.add(portalNode)
            activeAnchors.add(portalNode)
        } else {
            val type = when (state.deploySelection) {
                DeploySelection.DRONE -> listOf(DroneType.SCOUT, DroneType.ASSAULT, DroneType.HEAVY).random()
                DeploySelection.BANDIT -> DroneType.BANDIT
                DeploySelection.WARRIOR -> DroneType.WARRIOR
                else -> DroneType.SCOUT
            }
            val p = finalAnchor.pose
            val dist = sqrt(
                (p.tx() - camPose.tx()) * (p.tx() - camPose.tx()) +
                    (p.tz() - camPose.tz()) * (p.tz() - camPose.tz())
            ).coerceIn(2f, 8f)
            val ang = atan2((p.tx() - camPose.tx()).toDouble(), (p.tz() - camPose.tz()).toDouble()).toFloat()
            runCatching { finalAnchor.detach() }
            spawnUnitInWorld(
                session = session,
                type = type,
                worldX = p.tx(),
                worldY = p.ty() + if (type.isGroundUnit) 0.45f else 0.75f,
                worldZ = p.tz(),
                orbitAngleRad = ang,
                orbitRadius = dist,
            )
        }
    }

    // Handle 3D Laser firing from camera center toward raycast-locked target
    LaunchedEffect(fireTriggerId) {
        if (fireTriggerId == 0L || state.phase != GamePhase.PLAYING) return@LaunchedEffect
        val frame = latestFrame ?: return@LaunchedEffect
        val camPose = frame.camera.pose
        val camX = camPose.tx()
        val camY = camPose.ty()
        val camZ = camPose.tz()
        val zAxis = camPose.zAxis
        val fwdX = -zAxis[0]
        val fwdY = -zAxis[1]
        val fwdZ = -zAxis[2]

        // Launch bolt slightly below eye level so the player sees the 3D beam flying away from them
        val startX = camX + fwdX * 0.3f
        val startY = camY - 0.16f + fwdY * 0.3f
        val startZ = camZ + fwdZ * 0.3f

        val target = activeUnits.firstOrNull { it.id == currentLockedId }
        if (target != null) {
            val tp = target.anchorNode.worldPosition
            launchProjectile3D(
                sx = startX,
                sy = startY,
                sz = startZ,
                tx = tp.x,
                ty = tp.y,
                tz = tp.z,
                isEnemy = false,
                targetUnitId = target.id,
            )
        } else {
            launchProjectile3D(
                sx = startX,
                sy = startY,
                sz = startZ,
                tx = camX + fwdX * 10f,
                ty = camY + fwdY * 10f,
                tz = camZ + fwdZ * 10f,
                isEnemy = false,
                targetUnitId = null,
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            clearAllArNodes()
        }
    }

    ARScene(
        modifier = modifier.fillMaxSize(),
        engine = engine,
        modelLoader = modelLoader,
        materialLoader = materialLoader,
        childNodes = childNodes,
        planeRenderer = state.isDeployMode,
        onGestureListener = null, // NO drag/pan gestures — only physical camera moves the view!
        sessionConfiguration = { session, config ->
            latestSession = session
            config.lightEstimationMode = Config.LightEstimationMode.ENVIRONMENTAL_HDR
            config.depthMode = if (session.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) {
                Config.DepthMode.AUTOMATIC
            } else {
                Config.DepthMode.DISABLED
            }
            config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
            config.focusMode = Config.FocusMode.AUTO
            config.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
        },
        onSessionUpdated = { session, frame ->
            latestSession = session
            latestFrame = frame

            val nowNanos = frame.timestamp
            val dt = if (lastFrameNanos == 0L) 0.016f else {
                ((nowNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            }
            lastFrameNanos = nowNanos
            elapsedSec += dt

            val isTracking = frame.camera.trackingState == TrackingState.TRACKING
            val camPose = frame.camera.pose
            val camX = camPose.tx()
            val camY = camPose.ty()
            val camZ = camPose.tz()
            val zAxis = camPose.zAxis
            val fwdX = -zAxis[0]
            val fwdY = -zAxis[1]
            val fwdZ = -zAxis[2]

            // Automatically spawn initial 3D wave around player when ARCore locks tracking!
            if (isTracking && state.phase == GamePhase.PLAYING && !hasSpawnedInitialWave) {
                hasSpawnedInitialWave = true
                spawnWaveSquad(session, camPose, count = (4 + state.wave).coerceAtMost(8), wave = state.wave)
            }

            // 1. Animate 3D drones + perform center-camera 3D raycast collision detection
            var bestLockUnit: ActiveArUnit? = null
            var bestLockDist = Float.MAX_VALUE
            val blips = mutableListOf<RadarBlip>()
            val offScreen = mutableListOf<OffScreenIndicator>()

            val unitIter = activeUnits.listIterator()
            while (unitIter.hasNext()) {
                val u = unitIter.next()
                // Spin 3D rotors smoothly
                u.rotorAngle = (u.rotorAngle + dt * (if (u.type == DroneType.SCOUT) 1400f else 980f)) % 360f
                for (rNode in u.rig.rotorNodes) {
                    rNode.rotation = Rotation(x = 0f, y = u.rotorAngle, z = 0f)
                }

                // Gentle hover bobbing + slight banking roll
                val bobY = sin(elapsedSec * 2.4f + u.bobPhase) * 0.14f
                val bankZ = sin(elapsedSec * 1.8f + u.bobPhase) * 7f
                u.rig.rootNode.position = Position(0f, bobY, 0f)

                // Face the player's real camera position smoothly
                val wp = u.anchorNode.worldPosition
                val toPlayerX = camX - wp.x
                val toPlayerZ = camZ - wp.z
                val yawToPlayer = Math.toDegrees(atan2(toPlayerX.toDouble(), toPlayerZ.toDouble())).toFloat()
                u.rig.rootNode.rotation = Rotation(x = 0f, y = yawToPlayer, z = bankZ)

                // Distance from real ARCore camera to drone (meters!)
                val dx = wp.x - camX
                val dy = (wp.y + bobY) - camY
                val dz = wp.z - camZ
                val distMeters = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.1f)

                // Hit-flash / crimson laser charge telegraph on glowing eye sphere
                if (u.hitFlashTimer > 0f) {
                    u.hitFlashTimer = (u.hitFlashTimer - dt).coerceAtLeast(0f)
                    u.rig.eyeSphereNode?.materialInstance = factory.materials.sparkWhite
                } else if (u.chargeRatio > 0.35f) {
                    u.rig.eyeSphereNode?.materialInstance = factory.materials.alertRed
                } else {
                    u.rig.eyeSphereNode?.materialInstance = u.rig.baseEyeMaterial
                }

                // Enemy shooting timer in active play
                if (state.phase == GamePhase.PLAYING && !state.isDeployMode && !state.isMapExpanded && u.type.canShoot) {
                    u.shootTimer -= dt
                    u.chargeRatio = if (u.shootTimer <= 1.25f) ((1.25f - u.shootTimer) / 1.25f).coerceIn(0f, 1f) else 0f
                    if (u.shootTimer <= 0f) {
                        u.shootTimer = u.type.shootCooldownSec
                        u.chargeRatio = 0f
                        launchProjectile3D(
                            sx = wp.x,
                            sy = wp.y + bobY,
                            sz = wp.z,
                            tx = camX,
                            ty = camY - 0.1f,
                            tz = camZ,
                            isEnemy = true,
                        )
                        callbacks.onEnemyShotPlayer(u.type.damage)
                    }
                }

                // 3D Center Camera Ray-vs-Sphere Lock-on check
                val projDot = dx * fwdX + dy * fwdY + dz * fwdZ
                val colliderRadius = when (u.type) {
                    DroneType.SCOUT -> 0.44f
                    DroneType.ASSAULT -> 0.52f
                    DroneType.HEAVY -> 0.68f
                    DroneType.BANDIT -> 0.56f
                    DroneType.WARRIOR -> 0.64f
                }
                if (projDot > 0.2f) {
                    val perpDistSq = (dx * dx + dy * dy + dz * dz) - (projDot * projDot)
                    if (perpDistSq <= colliderRadius * colliderRadius && distMeters < bestLockDist) {
                        bestLockDist = distMeters
                        bestLockUnit = u
                    }
                }

                // Compute relative bearing from camera forward (positive = right/clockwise) for GPS minimap & edge arrows
                val horizFwdLen = sqrt(fwdX * fwdX + fwdZ * fwdZ).coerceAtLeast(0.001f)
                val hFwdX = fwdX / horizFwdLen
                val hFwdZ = fwdZ / horizFwdLen
                // Right-handed Y-up: fwd x up = (-hFwdZ, 0, hFwdX)
                val hRightX = -hFwdZ
                val hRightZ = hFwdX
                val fwdDot = dx * hFwdX + dz * hFwdZ
                val rightDot = dx * hRightX + dz * hRightZ
                val relAzDeg = OrientationTracker.normalizeAngleSigned(
                    Math.toDegrees(atan2(rightDot.toDouble(), fwdDot.toDouble())).toFloat()
                )
                val horizDist = sqrt(dx * dx + dz * dz).coerceAtLeast(0.01f)
                val dronePitchDeg = Math.toDegrees(atan2(dy.toDouble(), horizDist.toDouble())).toFloat()
                val camPitchDeg = Math.toDegrees(atan2(fwdY.toDouble(), horizFwdLen.toDouble())).toFloat()
                val relPitchDeg = dronePitchDeg - camPitchDeg

                blips.add(
                    RadarBlip(
                        id = u.id,
                        latitude = state.playerLatitude,
                        longitude = state.playerLongitude,
                        bearingDeg = OrientationTracker.normalizeAzimuth360(state.azimuthDeg + relAzDeg),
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

            currentLockedId = bestLockUnit?.id
            currentLockedType = bestLockUnit?.type
            currentLockedDist = bestLockUnit?.let { bestLockDist } ?: 0f

            // 2. Advance traveling 3D laser bolts & check impact!
            val projIter = activeProjectiles.listIterator()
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
                    // Resolve player laser hit on impact
                    if (!p.isEnemy && p.targetUnitId != null) {
                        val hitUnit = activeUnits.firstOrNull { it.id == p.targetUnitId }
                        if (hitUnit != null) {
                            hitUnit.hp -= 1
                            hitUnit.hitFlashTimer = 0.14f
                            if (hitUnit.hp <= 0) {
                                val wp = hitUnit.anchorNode.worldPosition
                                spawnExplosion3D(wp.x, wp.y, wp.z, hitUnit.type)
                                childNodes.remove(hitUnit.anchorNode)
                                runCatching { hitUnit.anchorNode.anchor.detach() }
                                activeUnits.remove(hitUnit)
                                callbacks.onUnitHit(hitUnit.id, hitUnit.type, destroyed = true)
                                if (activeUnits.isEmpty()) {
                                    hasSpawnedInitialWave = false
                                    callbacks.onZoneCleared()
                                }
                            } else {
                                callbacks.onUnitHit(hitUnit.id, hitUnit.type, destroyed = false)
                            }
                        }
                    }
                }
            }

            // 3. Animate physical 3D explosion debris fragments with gravity & tumble
            val fragIter = activeFragments.listIterator()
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
                    f.node.scale = io.github.sceneview.math.Scale(scaleF)
                }
            }

            callbacks.onTelemetry(
                ArFrameTelemetry(
                    isTracking = isTracking,
                    hasGlbModel = factory.hasGlbModel,
                    lockedUnitId = currentLockedId,
                    lockedUnitType = currentLockedType,
                    lockedDistanceMeters = currentLockedDist,
                    activeUnitsCount = activeUnits.size,
                    activeAnchorsCount = activeAnchors.size,
                    arBlips = blips,
                    offScreenIndicators = offScreen,
                )
            )
        },
    )
}
