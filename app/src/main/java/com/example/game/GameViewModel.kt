package com.example.game

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ar.ArCombatCallbacks
import com.example.ar.ArFrameTelemetry
import com.example.audio.GameAudioAndHaptics
import com.example.data.ScoreRepository
import com.example.location.GpsLocationTracker
import com.example.sensor.OrientationTracker
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Coordinates the real 3D ARCore + SceneView engine with the GPS tactical minimap,
 * weapon ammo/reload rules, progressive wave counter, audio, haptics, and high score persistence.
 */
class GameViewModel(application: Application) : AndroidViewModel(application), ArCombatCallbacks {

    private val scoreRepository = ScoreRepository(application)
    private val audio = GameAudioAndHaptics(application)
    private val orientationTracker = OrientationTracker(application)
    private val gpsTracker = GpsLocationTracker(application)

    private var phase = GamePhase.START
    private var score = 0
    private var highScore = scoreRepository.getHighScore()
    private var bestWave = scoreRepository.getBestWave()
    private var isNewRecord = false
    private var wave = 1
    private var frontierLevel = 1
    private var isDeployMode = false
    private var isMapExpanded = false
    private var deploySelection = DeploySelection.PORTAL
    private var dronesDestroyed = 0
    private var shield = 100
    private var ammo = GameUiState.MAX_AMMO
    private var isReloading = false
    private var reloadTimer = 0f
    private var damageFlash = 0f
    private var hitMarkerFlash = 0f
    private var recoilOffset = 0f
    private var waveBannerText: String? = null
    private var waveBannerSubtitle: String? = null
    private var waveBannerTimer = 0f
    private var wasTargetLocked = false
    private var frameTick = 0L

    private var fireTriggerId = 0L
    private var resetTriggerId = 0L
    private var expandTriggerId = 0L
    private var nextPlaceId = 1L
    private var placeRequest: Pair<Long, Pair<Float, Float>>? = null

    @Volatile
    private var latestArTelemetry = ArFrameTelemetry()

    // Distant GPS threats (15m–80m) rendered on the tactical minimap outside the 8m ARCore zone
    private val distantGpsBlips = mutableListOf<RadarBlip>()
    private var zoneOriginLat = 0.0
    private var zoneOriginLon = 0.0
    private var hasZoneOrigin = false

    private val _uiState = MutableStateFlow(
        GameUiState(
            highScore = highScore,
            bestWave = bestWave,
        )
    )
    val uiState: StateFlow<GameUiState> = _uiState.asStateFlow()

    init {
        startUiTickLoop()
    }

    fun startSensorsAndGps() {
        orientationTracker.start()
        gpsTracker.start()
    }

    fun stopSensorsAndGps() {
        orientationTracker.stop()
        gpsTracker.stop()
    }

    fun startGame() {
        phase = GamePhase.PLAYING
        score = 0
        isNewRecord = false
        wave = 1
        frontierLevel = 1
        isDeployMode = false
        isMapExpanded = false
        deploySelection = DeploySelection.PORTAL
        dronesDestroyed = 0
        shield = 100
        ammo = GameUiState.MAX_AMMO
        isReloading = false
        reloadTimer = 0f
        damageFlash = 0f
        hitMarkerFlash = 0f
        recoilOffset = 0f
        wasTargetLocked = false
        resetTriggerId++
        placeRequest = null

        val fix = gpsTracker.location.value
        zoneOriginLat = fix.latitude
        zoneOriginLon = fix.longitude
        hasZoneOrigin = fix.hasRealFix
        seedDistantGpsThreats(fix.latitude, fix.longitude)

        waveBannerText = "ONDA 1"
        waveBannerSubtitle = "360° À TUA VOLTA · ZOMBIES E LEÕES"
        waveBannerTimer = 2.4f
        audio.playWaveStart()
    }

    fun returnToMenu() {
        phase = GamePhase.START
        isDeployMode = false
        isMapExpanded = false
        wasTargetLocked = false
        resetTriggerId++
        waveBannerTimer = 0f
        damageFlash = 0f
    }

    fun fire() {
        if (phase != GamePhase.PLAYING || isMapExpanded) return
        if (isDeployMode) {
            isDeployMode = false
            return
        }
        if (isReloading) return
        if (ammo <= 0) {
            reload()
            return
        }

        ammo--
        recoilOffset = 1f
        fireTriggerId++
        audio.playLaserShot()

        if (ammo <= 0) {
            isReloading = true
            reloadTimer = 0f
            audio.playReload()
        }
    }

    fun reload() {
        if (phase != GamePhase.PLAYING || isReloading || ammo >= GameUiState.MAX_AMMO) return
        isReloading = true
        reloadTimer = 0f
        audio.playReload()
    }

    fun toggleDeployMode() {
        if (phase != GamePhase.PLAYING) return
        isDeployMode = !isDeployMode
        if (isDeployMode) isMapExpanded = false
    }

    fun selectDeployType(selection: DeploySelection) {
        deploySelection = selection
    }

    fun placeAtScreenPoint(screenX: Float, screenY: Float) {
        if (phase != GamePhase.PLAYING || !isDeployMode) return
        placeRequest = (nextPlaceId++) to (screenX to screenY)
        audio.playReload()
    }

    fun expandFrontier() {
        if (phase != GamePhase.PLAYING) return
        if (frontierLevel < GameUiState.MAX_FRONTIER_LEVEL) frontierLevel++
        expandTriggerId++
        val fix = gpsTracker.location.value
        seedDistantGpsThreats(fix.latitude, fix.longitude)
        waveBannerText = "FRONTEIRA $frontierLevel"
        waveBannerSubtitle = "MAIS ZOMBIES E LEÕES NA ZONA"
        waveBannerTimer = 2.3f
        audio.playWaveStart()
    }

    fun setMapExpanded(expanded: Boolean) {
        isMapExpanded = expanded
    }

    fun toggleSound() {
        audio.isSoundEnabled = !audio.isSoundEnabled
    }

    override fun onTelemetry(telemetry: ArFrameTelemetry) {
        latestArTelemetry = telemetry
        val nowLocked = telemetry.lockedUnitId != null &&
            phase == GamePhase.PLAYING &&
            !isDeployMode &&
            !isMapExpanded

        // Gentle haptic vibration ONCE when acquiring a 3D target in crosshair
        if (nowLocked && !wasTargetLocked) {
            audio.playTargetLockPulse()
        }
        wasTargetLocked = nowLocked
    }

    override fun onUnitHit(unitId: Long, type: DroneType, destroyed: Boolean) {
        hitMarkerFlash = 1f
        if (destroyed) {
            dronesDestroyed++
            score += type.points
            audio.playExplosion()
        } else {
            audio.playHit()
        }
    }

    override fun onEnemyShotPlayer(damage: Int) {
        if (phase != GamePhase.PLAYING) return
        shield = (shield - damage).coerceAtLeast(0)
        damageFlash = 1f
        audio.playPlayerDamage()

        if (shield <= 0) {
            phase = GamePhase.GAME_OVER
            isDeployMode = false
            isMapExpanded = false
            wasTargetLocked = false
            isNewRecord = scoreRepository.saveRunResult(score, wave)
            highScore = scoreRepository.getHighScore()
            bestWave = scoreRepository.getBestWave()
            audio.playGameOver()
        }
    }

    override fun onZoneCleared() {
        if (phase != GamePhase.PLAYING) return
        wave++
        if (wave % 2 == 1 && frontierLevel < GameUiState.MAX_FRONTIER_LEVEL) {
            frontierLevel++
        }
        waveBannerText = "ONDA $wave"
        waveBannerSubtitle = "FRONTEIRA $frontierLevel · ZOMBIES E LEÕES"
        waveBannerTimer = 2.3f
        audio.playWaveStart()
    }

    override fun onGlbStatus(hasGlb: Boolean) {
        latestArTelemetry = latestArTelemetry.copy(hasGlbModel = hasGlb)
    }

    private fun seedDistantGpsThreats(originLat: Double, originLon: Double) {
        distantGpsBlips.clear()
        val count = 4 + frontierLevel
        repeat(count) { i ->
            val bearing = (i * (360f / count) + Math.random().toFloat() * 25f) % 360f
            val dist = 18f + Math.random().toFloat() * 58f // 18m..76m real GPS perimeter
            val (lat, lon) = GpsLocationTracker.offsetLatLon(
                originLat,
                originLon,
                bearing.toDouble(),
                dist.toDouble(),
            )
            distantGpsBlips.add(
                RadarBlip(
                    id = 9000L + i,
                    latitude = lat,
                    longitude = lon,
                    bearingDeg = bearing,
                    relativeAzimuthDeg = 0f,
                    distanceMeters = dist,
                    type = when (i % 3) {
                        0 -> DroneType.ZOMBIE
                        1 -> DroneType.LION
                        else -> DroneType.ZOMBIE_RUNNER
                    },
                    isCharging = false,
                    isAnchor = true, // Shows as outer GPS zone marker on minimap
                    label = "ZONA ${i + 1}",
                )
            )
        }
    }

    private fun startUiTickLoop() {
        viewModelScope.launch {
            var lastNs = System.nanoTime()
            while (isActive) {
                val nowNs = System.nanoTime()
                val dt = ((nowNs - lastNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                lastNs = nowNs
                frameTick++

                damageFlash = (damageFlash - dt * 1.9f).coerceAtLeast(0f)
                hitMarkerFlash = (hitMarkerFlash - dt * 4.5f).coerceAtLeast(0f)
                recoilOffset = (recoilOffset - dt * 6.5f).coerceAtLeast(0f)
                if (waveBannerTimer > 0f) waveBannerTimer = (waveBannerTimer - dt).coerceAtLeast(0f)

                if (phase == GamePhase.PLAYING && isReloading) {
                    reloadTimer += dt
                    if (reloadTimer >= GameUiState.RELOAD_DURATION_SEC) {
                        isReloading = false
                        reloadTimer = 0f
                        ammo = GameUiState.MAX_AMMO
                    }
                }

                val orientation = orientationTracker.getCurrentState()
                val geoFix = gpsTracker.location.value

                // Check if player walked > 40m to refresh distant GPS zone markers
                if (phase == GamePhase.PLAYING && geoFix.hasRealFix) {
                    if (!hasZoneOrigin) {
                        hasZoneOrigin = true
                        zoneOriginLat = geoFix.latitude
                        zoneOriginLon = geoFix.longitude
                        seedDistantGpsThreats(geoFix.latitude, geoFix.longitude)
                    } else if (GpsLocationTracker.distanceMeters(
                            zoneOriginLat,
                            zoneOriginLon,
                            geoFix.latitude,
                            geoFix.longitude,
                        ) > GameUiState.RESPAWN_WALK_THRESHOLD_M
                    ) {
                        zoneOriginLat = geoFix.latitude
                        zoneOriginLon = geoFix.longitude
                        seedDistantGpsThreats(geoFix.latitude, geoFix.longitude)
                        expandTriggerId++
                        waveBannerText = "NOVA ZONA GPS"
                        waveBannerSubtitle = "ZOMBIES E LEÕES GERADOS À TUA VOLTA"
                        waveBannerTimer = 2.4f
                    }
                }

                val updatedGpsBlips = distantGpsBlips.map { b ->
                    val realBearing = if (geoFix.hasRealFix) {
                        GpsLocationTracker.bearingDegrees(geoFix.latitude, geoFix.longitude, b.latitude, b.longitude)
                    } else b.bearingDeg
                    val realDist = if (geoFix.hasRealFix) {
                        GpsLocationTracker.distanceMeters(geoFix.latitude, geoFix.longitude, b.latitude, b.longitude)
                    } else b.distanceMeters
                    b.copy(
                        bearingDeg = realBearing,
                        distanceMeters = realDist,
                        relativeAzimuthDeg = OrientationTracker.normalizeAngleSigned(
                            realBearing - orientation.azimuthDeg
                        ),
                    )
                }

                val ar = latestArTelemetry
                val bannerAlpha = when {
                    waveBannerTimer <= 0f -> 0f
                    waveBannerTimer > 1.9f -> ((2.4f - waveBannerTimer) / 0.5f).coerceIn(0f, 1f)
                    waveBannerTimer < 0.45f -> (waveBannerTimer / 0.45f).coerceIn(0f, 1f)
                    else -> 1f
                }

                _uiState.value = GameUiState(
                    phase = phase,
                    score = score,
                    highScore = highScore,
                    bestWave = bestWave,
                    isNewRecord = isNewRecord,
                    wave = wave,
                    frontierLevel = frontierLevel,
                    isDeployMode = isDeployMode,
                    deploySelection = deploySelection,
                    isMapExpanded = isMapExpanded,
                    dronesDestroyed = dronesDestroyed,
                    dronesRemainingInWave = ar.activeUnitsCount,
                    anchorsCount = ar.activeAnchorsCount,
                    shield = shield,
                    ammo = ammo,
                    maxAmmo = GameUiState.MAX_AMMO,
                    isReloading = isReloading,
                    reloadProgress = (reloadTimer / GameUiState.RELOAD_DURATION_SEC).coerceIn(0f, 1f),
                    hasTargetLock = ar.lockedUnitId != null && !isDeployMode && !isMapExpanded,
                    lockedDroneType = ar.lockedUnitType,
                    lockedDistanceMeters = ar.lockedDistanceMeters,
                    lockedEnemyState = ar.lockedEnemyState,
                    hasDangerAlert = ar.hasDangerAlert && phase == GamePhase.PLAYING && !isDeployMode && !isMapExpanded,
                    isArTracking = ar.isTracking,
                    isSensor3DMode = ar.isSensor3DMode,
                    hasGlbModel = ar.hasGlbModel,
                    fireTriggerId = fireTriggerId,
                    resetTriggerId = resetTriggerId,
                    expandTriggerId = expandTriggerId,
                    placeRequest = placeRequest,
                    damageFlash = damageFlash,
                    hitMarkerFlash = hitMarkerFlash,
                    waveBannerText = if (waveBannerTimer > 0f) waveBannerText else null,
                    waveBannerSubtitle = if (waveBannerTimer > 0f) waveBannerSubtitle else null,
                    waveBannerAlpha = bannerAlpha,
                    recoilOffset = recoilOffset,
                    isSoundEnabled = audio.isSoundEnabled,
                    trackingSource = orientation.source,
                    hasHardwareSensor = orientation.hasHardwareSensor,
                    azimuthDeg = orientation.azimuthDeg,
                    pitchDeg = orientation.pitchDeg,
                    playerLatitude = geoFix.latitude,
                    playerLongitude = geoFix.longitude,
                    gpsAccuracyMeters = geoFix.accuracyMeters,
                    hasGpsFix = geoFix.hasRealFix,
                    offScreenIndicators = ar.offScreenIndicators,
                    radarBlips = ar.arBlips + updatedGpsBlips,
                    frameTick = frameTick,
                )

                delay(33L)
            }
        }
    }

    override fun onCleared() {
        orientationTracker.stop()
        gpsTracker.stop()
        super.onCleared()
    }
}
