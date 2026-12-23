package com.example.ar

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.game.DeploySelection
import com.example.game.DroneType
import com.example.game.GamePhase
import com.example.game.GameUiState
import com.example.game.OffScreenIndicator
import com.example.game.RadarBlip
import com.example.sensor.OrientationTracker
import com.example.ui.theme.AbyssBlack
import com.example.ui.theme.DangerRed
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonGreen
import com.example.ui.theme.TacticalBorder
import com.example.ui.theme.TacticalPanelStrong
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber
import com.google.ar.core.Anchor
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Frame
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.UnavailableApkTooOldException
import com.google.ar.core.exceptions.UnavailableArcoreNotInstalledException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableSdkTooOldException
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

private class ActiveArUnit(
    val id: Long,
    val type: DroneType,
    val anchorNode: AnchorNode,
    val rig: Drone3DRig,
    var hp: Int,
    val maxHp: Int,
    val bobPhase: Float,
    var rotorAngle: Float = 0f,
    var shootTimer: Float,
    var chargeRatio: Float = 0f,
    var hitFlashTimer: Float = 0f,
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

/**
 * Plain non-Compose mutable state holder used exclusively inside ARCore's frame callback
 * so zero Compose recompositions or stale Frame references occur at 60 fps.
 */
private class ArRuntimeState {
    val activeUnits = mutableListOf<ActiveArUnit>()
    val activeAnchors = mutableListOf<AnchorNode>()
    val activeProjectiles = mutableListOf<ActiveProjectile>()
    val activeFragments = mutableListOf<ActiveFragment>()

    var nextUnitId: Long = 1L
    var lastFrameNanos: Long = 0L
    var elapsedSec: Float = 0f
    var currentLockedId: Long? = null
    var currentLockedType: DroneType? = null
    var currentLockedDist: Float = 0f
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
    NEEDS_INSTALL,
    UNSUPPORTED,
    SESSION_ERROR,
}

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

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Full-screen Google ARCore + SceneView 3D Augmented Reality combat engine with:
 * - Pre-flight ARCore availability check & install/retry UX (never crashes on unsupported devices
 *   or when the camera is busy during a call)
 * - Remembered stable ARScene callbacks (no per-frame session.configure() thrashing)
 * - All combat actions (fire, expand, reset, tap placement) executed on the live ARCore Frame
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
    var retryKey by remember { mutableIntStateOf(0) }
    var arState by remember { mutableStateOf(ArAvailabilityState.CHECKING) }
    var arErrorText by remember { mutableStateOf<String?>(null) }

    val cameraBusyMsg = stringResource(R.string.ar_camera_busy_message)
    val unavailableMsg = stringResource(R.string.ar_unavailable_message)

    LaunchedEffect(arState) {
        val blocked = arState == ArAvailabilityState.NEEDS_INSTALL ||
            arState == ArAvailabilityState.UNSUPPORTED ||
            arState == ArAvailabilityState.SESSION_ERROR
        onArBlockedChanged(blocked)
    }

    // Pre-flight check before mounting ARScene so SceneView never crashes on missing/busy ARCore
    LaunchedEffect(retryKey) {
        arState = ArAvailabilityState.CHECKING
        arErrorText = null

        var availability = runCatching {
            ArCoreApk.getInstance().checkAvailability(context)
        }.getOrElse { err ->
            Log.w(TAG, "ARCore checkAvailability failed", err)
            arErrorText = err.localizedMessage ?: unavailableMsg
            arState = ArAvailabilityState.UNSUPPORTED
            return@LaunchedEffect
        }

        // Wait briefly while Play Services checks device ARCore compatibility
        var attempts = 0
        while (availability.isTransient && attempts < 12) {
            delay(250L)
            availability = runCatching {
                ArCoreApk.getInstance().checkAvailability(context)
            }.getOrDefault(ArCoreApk.Availability.UNKNOWN_ERROR)
            attempts++
        }

        arState = when (availability) {
            ArCoreApk.Availability.SUPPORTED_INSTALLED -> ArAvailabilityState.READY
            ArCoreApk.Availability.SUPPORTED_NOT_INSTALLED,
            ArCoreApk.Availability.SUPPORTED_APK_TOO_OLD -> ArAvailabilityState.NEEDS_INSTALL
            else -> {
                arErrorText = unavailableMsg
                ArAvailabilityState.UNSUPPORTED
            }
        }
    }

    when (arState) {
        ArAvailabilityState.READY -> {
            key(retryKey) {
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
                        Log.e(TAG, "ARCore session failed", error)
                        when (error) {
                            is UnavailableArcoreNotInstalledException,
                            is UnavailableApkTooOldException,
                            is UnavailableSdkTooOldException -> {
                                arErrorText = unavailableMsg
                                arState = ArAvailabilityState.NEEDS_INSTALL
                            }
                            is UnavailableDeviceNotCompatibleException -> {
                                arErrorText = unavailableMsg
                                arState = ArAvailabilityState.UNSUPPORTED
                            }
                            is CameraNotAvailableException,
                            is SecurityException -> {
                                arErrorText = cameraBusyMsg
                                arState = ArAvailabilityState.SESSION_ERROR
                            }
                            else -> {
                                arErrorText = error.localizedMessage ?: unavailableMsg
                                arState = ArAvailabilityState.SESSION_ERROR
                            }
                        }
                    },
                    modifier = modifier,
                )
            }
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

        ArAvailabilityState.NEEDS_INSTALL,
        ArAvailabilityState.UNSUPPORTED,
        ArAvailabilityState.SESSION_ERROR -> {
            ArUnavailableCard(
                message = arErrorText ?: unavailableMsg,
                showInstallButton = arState == ArAvailabilityState.NEEDS_INSTALL,
                onInstallClick = {
                    val activity = context.findActivity()
                    if (activity != null) {
                        runCatching {
                            ArCoreApk.getInstance().requestInstall(activity, true)
                        }.onSuccess {
                            retryKey++
                        }.onFailure { err ->
                            Log.w(TAG, "ARCore requestInstall failed", err)
                            arErrorText = err.localizedMessage ?: unavailableMsg
                            arState = ArAvailabilityState.SESSION_ERROR
                        }
                    } else {
                        retryKey++
                    }
                },
                onRetryClick = { retryKey++ },
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun ArUnavailableCard(
    message: String,
    showInstallButton: Boolean,
    onInstallClick: () -> Unit,
    onRetryClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(AbyssBlack)
            .safeDrawingPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = TacticalPanelStrong,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.5.dp, WarningAmber),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = WarningAmber,
                    modifier = Modifier.size(44.dp),
                )
                Text(
                    text = stringResource(R.string.ar_unavailable_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = WarningAmber,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(4.dp))
                if (showInstallButton) {
                    Button(
                        onClick = onInstallClick,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = NeonGreen,
                            contentColor = AbyssBlack,
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .testTag("ar_install_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.ar_install_button),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
                OutlinedButton(
                    onClick = onRetryClick,
                    border = BorderStroke(1.dp, TacticalBorder),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("ar_retry_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = null,
                        tint = NeonCyan,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = stringResource(R.string.ar_retry_button),
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary,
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
        Drone3DFactory(context, engine, materialLoader, modelLoader)
    }

    val runtime = remember { ArRuntimeState() }

    // Latest snapshot holders read inside remembered callbacks (zero ARScene thrashing!)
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

    LaunchedEffect(factory.hasGlbModel) {
        currentCallbacks.onGlbStatus(factory.hasGlbModel)
    }

    // Queue commands into plain runtime state so they run on the LIVE valid ARCore Frame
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
        for (f in runtime.activeFragments) {
            childNodes.remove(f.node)
        }
        runtime.activeFragments.clear()
        runtime.currentLockedId = null
        runtime.currentLockedType = null
        runtime.currentLockedDist = 0f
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
    ) {
        val anchor: Anchor = runCatching {
            session.createAnchor(Pose.makeTranslation(worldX, worldY, worldZ))
        }.getOrNull() ?: return

        val anchorNode = AnchorNode(engine = engine, anchor = anchor)
        val rig = factory.createUnitRig(type)
        anchorNode.addChildNode(rig.rootNode)
        childNodes.add(anchorNode)

        runtime.activeUnits.add(
            ActiveArUnit(
                id = runtime.nextUnitId++,
                type = type,
                anchorNode = anchorNode,
                rig = rig,
                hp = type.maxHp,
                maxHp = type.maxHp,
                bobPhase = Random.nextFloat() * 6.28f,
                shootTimer = type.shootCooldownSec * (0.75f + Random.nextFloat() * 0.55f),
            )
        )
    }

    fun spawnWaveSquad(session: Session, camPose: Pose, count: Int, waveNum: Int) {
        val camX = camPose.tx()
        val camY = camPose.ty()
        val camZ = camPose.tz()
        val forward = camPose.zAxis // ARCore camera forward is -Z
        val fwdX = -forward[0]
        val fwdZ = -forward[2]
        val baseYawRad = atan2(fwdX.toDouble(), fwdZ.toDouble()).toFloat()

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
                if (idx == 0) -0.25f else 0.28f
            } else {
                Random.nextFloat() * 2f * PI.toFloat() - PI.toFloat()
            }
            val angle = baseYawRad + spreadRad
            val distMeters = 2.4f + Random.nextFloat() * 5.2f // 2.4m .. 7.6m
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
        val pitchDeg = -Math.toDegrees(
            atan2(dirY.toDouble(), sqrt(dirX * dirX + dirZ * dirZ).toDouble())
        ).toFloat()

        val node = factory.createLaserBoltNode(isEnemy).apply {
            position = Position(sx, sy, sz)
            rotation = Rotation(x = pitchDeg, y = yawDeg, z = 0f)
        }
        val travelLife = (len / speed).coerceIn(0.08f, 1.4f)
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
                isEnemy = isEnemy,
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
        val forward = camPose.zAxis
        val fallbackX = camPose.tx() - forward[0] * 3.4f
        val fallbackY = camPose.ty() + if (currentDeploySelection == DeploySelection.DRONE) 0.35f else -0.15f
        val fallbackZ = camPose.tz() - forward[2] * 3.4f

        val finalAnchor = hitAnchor ?: runCatching {
            session.createAnchor(Pose.makeTranslation(fallbackX, fallbackY, fallbackZ))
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
                DeploySelection.DRONE -> listOf(DroneType.SCOUT, DroneType.ASSAULT, DroneType.HEAVY).random()
                DeploySelection.BANDIT -> DroneType.BANDIT
                DeploySelection.WARRIOR -> DroneType.WARRIOR
                else -> DroneType.SCOUT
            }
            val p = finalAnchor.pose
            runCatching { finalAnchor.detach() }
            spawnUnitInWorld(
                session = session,
                type = type,
                worldX = p.tx(),
                worldY = p.ty() + if (type.isGroundUnit) 0.45f else 0.75f,
                worldZ = p.tz(),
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

                // Consume reset first before reading poses/units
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

                // Spawn initial wave on live tracking
                if (isTracking && phaseNow == GamePhase.PLAYING && !runtime.hasSpawnedInitialWave) {
                    runtime.hasSpawnedInitialWave = true
                    spawnWaveSquad(session, camPose, count = (4 + waveNow).coerceAtMost(8), waveNum = waveNow)
                }

                // Consume queued frontier expansions on live frame
                if (runtime.pendingExpandCount > 0) {
                    val expandCalls = runtime.pendingExpandCount
                    runtime.pendingExpandCount = 0
                    if (isTracking && phaseNow == GamePhase.PLAYING) {
                        repeat(expandCalls.coerceAtMost(2)) {
                            spawnWaveSquad(session, camPose, count = 4, waveNum = waveNow)
                        }
                    }
                }

                // Consume queued tap placement on live frame
                val tap = runtime.pendingPlaceTap
                if (tap != null) {
                    runtime.pendingPlaceTap = null
                    if (isTracking && phaseNow == GamePhase.PLAYING && deployNow) {
                        handleTapPlacement(session, frame, tap.first, tap.second)
                    }
                }

                // Consume queued player laser shots on live frame
                if (runtime.pendingFireCount > 0) {
                    val shots = runtime.pendingFireCount
                    runtime.pendingFireCount = 0
                    if (phaseNow == GamePhase.PLAYING) {
                        val startX = camX + fwdX * 0.3f
                        val startY = camY - 0.16f + fwdY * 0.3f
                        val startZ = camZ + fwdZ * 0.3f
                        val target = runtime.activeUnits.firstOrNull { it.id == runtime.currentLockedId }
                        repeat(shots.coerceAtMost(3)) {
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
                    }
                }

                // 1. Animate 3D units & perform center-camera 3D ray-vs-sphere lock-on
                var bestLockUnit: ActiveArUnit? = null
                var bestLockDist = Float.MAX_VALUE
                val blips = mutableListOf<RadarBlip>()
                val offScreen = mutableListOf<OffScreenIndicator>()

                val horizFwdLen = sqrt(fwdX * fwdX + fwdZ * fwdZ).coerceAtLeast(0.001f)
                val hFwdX = fwdX / horizFwdLen
                val hFwdZ = fwdZ / horizFwdLen
                val hRightX = -hFwdZ
                val hRightZ = hFwdX
                val camPitchDeg = Math.toDegrees(atan2(fwdY.toDouble(), horizFwdLen.toDouble())).toFloat()

                for (u in runtime.activeUnits) {
                    u.rotorAngle = (u.rotorAngle + dt * (if (u.type == DroneType.SCOUT) 1400f else 980f)) % 360f
                    for (rNode in u.rig.rotorNodes) {
                        rNode.rotation = Rotation(x = 0f, y = u.rotorAngle, z = 0f)
                    }

                    val bobY = sin(runtime.elapsedSec * 2.4f + u.bobPhase) * 0.14f
                    val bankZ = sin(runtime.elapsedSec * 1.8f + u.bobPhase) * 7f
                    u.rig.rootNode.position = Position(0f, bobY, 0f)

                    val wp = u.anchorNode.worldPosition
                    val yawToPlayer = Math.toDegrees(
                        atan2((camX - wp.x).toDouble(), (camZ - wp.z).toDouble())
                    ).toFloat()
                    u.rig.rootNode.rotation = Rotation(x = 0f, y = yawToPlayer, z = bankZ)

                    val dx = wp.x - camX
                    val dy = (wp.y + bobY) - camY
                    val dz = wp.z - camZ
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
                                sx = wp.x,
                                sy = wp.y + bobY,
                                sz = wp.z,
                                tx = camX,
                                ty = camY - 0.1f,
                                tz = camZ,
                                isEnemy = true,
                            )
                            currentCallbacks.onEnemyShotPlayer(u.type.damage)
                        }
                    }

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

                    // Positive relative azimuth = target is to the right / clockwise
                    val fwdDot = dx * hFwdX + dz * hFwdZ
                    val rightDot = dx * hRightX + dz * hRightZ
                    val relAzDeg = OrientationTracker.normalizeAngleSigned(
                        Math.toDegrees(atan2(rightDot.toDouble(), fwdDot.toDouble())).toFloat()
                    )
                    val horizDist = sqrt(dx * dx + dz * dz).coerceAtLeast(0.01f)
                    val dronePitchDeg = Math.toDegrees(atan2(dy.toDouble(), horizDist.toDouble())).toFloat()
                    val relPitchDeg = dronePitchDeg - camPitchDeg

                    blips.add(
                        RadarBlip(
                            id = u.id,
                            latitude = currentLat,
                            longitude = currentLon,
                            bearingDeg = OrientationTracker.normalizeAzimuth360(currentAzimuth + relAzDeg),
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

                // 2. Advance traveling 3D laser bolts & resolve impacts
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
                                    val wp = hitUnit.anchorNode.worldPosition
                                    spawnExplosion3D(wp.x, wp.y, wp.z, hitUnit.type)
                                    childNodes.remove(hitUnit.anchorNode)
                                    runCatching { hitUnit.anchorNode.anchor.detach() }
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

                // 3. Animate physical 3D explosion debris fragments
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
                        isTracking = isTracking,
                        hasGlbModel = factory.hasGlbModel,
                        lockedUnitId = runtime.currentLockedId,
                        lockedUnitType = runtime.currentLockedType,
                        lockedDistanceMeters = runtime.currentLockedDist,
                        activeUnitsCount = runtime.activeUnits.size,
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
