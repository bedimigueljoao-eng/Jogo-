package com.example.game

import com.example.audio.GameAudioAndHaptics
import com.example.data.ScoreRepository
import com.example.location.GeoFix
import com.example.location.GpsLocationTracker
import com.example.sensor.OrientationState
import com.example.sensor.OrientationTracker
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

class GameEngine(
    private val scoreRepository: ScoreRepository,
    private val audio: GameAudioAndHaptics,
) {
    private var nextDroneId = 1L
    private var nextAnchorId = 1L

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

    private var waveSpawnQueue = mutableListOf<DroneType>()
    private var spawnCooldown = 0f
    private var waveClearDelay = 0f

    private var waveBannerText: String? = null
    private var waveBannerSubtitle: String? = null
    private var waveBannerTimer = 0f

    private var damageFlash = 0f
    private var hitMarkerFlash = 0f
    private var screenShake = 0f
    private var recoilOffset = 0f
    private var elapsedTime = 0f
    private var frameTick = 0L

    private var wasTargetLocked = false

    // Real-world GPS origin for the current wave/zone
    private var zoneOriginLat = 0.0
    private var zoneOriginLon = 0.0
    private var hasAnchoredToRealGps = false
    private var lastGeoFix = GeoFix()

    private val anchors = mutableListOf<SpawnAnchor>()
    private val drones = mutableListOf<Drone>()
    private val particles = mutableListOf<Particle>()
    private val lasers = mutableListOf<LaserBeam>()
    private val floatingScores = mutableListOf<FloatingScore>()

    private var viewportWidth = 1080f
    private var viewportHeight = 2200f
    private var lastOrientation = OrientationState()

    fun setViewportSize(width: Float, height: Float) {
        if (width > 1f && height > 1f) {
            viewportWidth = width
            viewportHeight = height
        }
    }

    fun startNewGame(orientation: OrientationState, geoFix: GeoFix) {
        lastOrientation = orientation
        lastGeoFix = geoFix
        drones.clear()
        anchors.clear()
        particles.clear()
        lasers.clear()
        floatingScores.clear()
        waveSpawnQueue.clear()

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
        screenShake = 0f
        recoilOffset = 0f
        waveClearDelay = 0f
        wasTargetLocked = false

        zoneOriginLat = geoFix.latitude
        zoneOriginLon = geoFix.longitude
        hasAnchoredToRealGps = geoFix.hasRealFix

        // Seed 2 initial GPS frontier bases around the player's location (35m away)
        addAnchorAtOffset(
            bearingDeg = OrientationTracker.normalizeAzimuth360(orientation.azimuthDeg - 22f),
            distanceMeters = 35f,
            elevationDeg = -7f,
        )
        addAnchorAtOffset(
            bearingDeg = OrientationTracker.normalizeAzimuth360(orientation.azimuthDeg + 22f),
            distanceMeters = 38f,
            elevationDeg = -7f,
        )

        beginWave(wave)
    }

    fun returnToMenu() {
        phase = GamePhase.START
        isDeployMode = false
        isMapExpanded = false
        wasTargetLocked = false
        drones.clear()
        anchors.clear()
        particles.clear()
        lasers.clear()
        floatingScores.clear()
        waveSpawnQueue.clear()
        waveBannerTimer = 0f
        damageFlash = 0f
        screenShake = 0f
    }

    fun toggleDeployMode() {
        if (phase != GamePhase.PLAYING) return
        isDeployMode = !isDeployMode
        if (isDeployMode) isMapExpanded = false
    }

    fun setMapExpanded(expanded: Boolean) {
        isMapExpanded = expanded
    }

    fun selectDeployType(selection: DeploySelection) {
        deploySelection = selection
    }

    fun expandFrontier(orientation: OrientationState, geoFix: GeoFix) {
        if (phase != GamePhase.PLAYING) return
        lastOrientation = orientation
        lastGeoFix = geoFix

        if (frontierLevel < GameUiState.MAX_FRONTIER_LEVEL) {
            frontierLevel++
        }

        val squad = listOf(DroneType.SCOUT, DroneType.BANDIT, DroneType.WARRIOR, DroneType.ASSAULT)
        squad.take(2 + (frontierLevel / 2)).forEachIndexed { i, type ->
            val offset = (i - 1) * 26f + Random.nextFloat() * 12f - 6f
            val bearing = OrientationTracker.normalizeAzimuth360(orientation.azimuthDeg + offset)
            val dist = Random.nextFloat() * 35f + 22f // 22m..57m
            val elev = if (type.isGroundUnit) -8f else (6f + Random.nextFloat() * 14f)
            spawnUnitAtGps(type, bearing, dist, elev)
        }

        waveSpawnQueue.add(DroneType.BANDIT)
        waveSpawnQueue.add(DroneType.WARRIOR)
        waveSpawnQueue.add(if (frontierLevel >= 3) DroneType.HEAVY else DroneType.ASSAULT)

        waveBannerText = "FRONTEIRA $frontierLevel"
        waveBannerSubtitle = "MAIS DRONES E GUERREIROS NA TUA ÁREA GPS"
        waveBannerTimer = 2.3f
        audio.playWaveStart()
    }

    /**
     * Places a GPS portal, drone, bandit, or warrior directly at the tapped location
     * in the player's real compass direction (15m–45m away).
     */
    fun placeAtScreenPoint(
        screenX: Float,
        screenY: Float,
        orientation: OrientationState,
        geoFix: GeoFix,
    ) {
        if (phase != GamePhase.PLAYING || !isDeployMode) return
        lastOrientation = orientation
        lastGeoFix = geoFix

        val (bearing, elevation) = GameMath.screenToBearingAndElevation(
            screenX = screenX,
            screenY = screenY,
            cameraAzimuthDeg = orientation.azimuthDeg,
            cameraPitchDeg = orientation.pitchDeg,
            screenWidth = viewportWidth,
            screenHeight = viewportHeight,
        )

        val placeDistanceM = 28f + Random.nextFloat() * 18f

        when (deploySelection) {
            DeploySelection.PORTAL -> {
                if (anchors.size >= GameUiState.MAX_ANCHORS) {
                    anchors.removeAt(0)
                }
                addAnchorAtOffset(
                    bearingDeg = bearing,
                    distanceMeters = placeDistanceM,
                    elevationDeg = elevation.coerceIn(-16f, 16f),
                )
                spawnSparks(screenX, screenY, DroneType.SCOUT, count = 14)
                floatingScores.add(
                    FloatingScore(
                        text = "BASE GPS FIXADA",
                        x = screenX,
                        y = screenY - 26f,
                        life = 0.9f,
                        maxLife = 0.9f,
                        colorHex = 0xFF2BF2FFL,
                    )
                )
                audio.playReload()
            }
            DeploySelection.DRONE -> {
                val chosen = listOf(DroneType.SCOUT, DroneType.ASSAULT, DroneType.HEAVY).random()
                spawnUnitAtGps(chosen, bearing, placeDistanceM, elevation.coerceIn(-4f, 24f))
                spawnSparks(screenX, screenY, chosen, count = 10)
                floatingScores.add(
                    FloatingScore(
                        text = "${chosen.name} ${placeDistanceM.toInt()}m",
                        x = screenX,
                        y = screenY - 24f,
                        life = 0.75f,
                        maxLife = 0.75f,
                        colorHex = droneColorHex(chosen),
                    )
                )
                audio.playHit()
            }
            DeploySelection.BANDIT -> {
                spawnUnitAtGps(DroneType.BANDIT, bearing, placeDistanceM, elevation.coerceIn(-16f, 8f))
                spawnSparks(screenX, screenY, DroneType.BANDIT, count = 12)
                floatingScores.add(
                    FloatingScore(
                        text = "BANDIDO ${placeDistanceM.toInt()}m",
                        x = screenX,
                        y = screenY - 24f,
                        life = 0.75f,
                        maxLife = 0.75f,
                        colorHex = droneColorHex(DroneType.BANDIT),
                    )
                )
                audio.playHit()
            }
            DeploySelection.WARRIOR -> {
                spawnUnitAtGps(DroneType.WARRIOR, bearing, placeDistanceM, elevation.coerceIn(-16f, 8f))
                spawnSparks(screenX, screenY, DroneType.WARRIOR, count = 14)
                floatingScores.add(
                    FloatingScore(
                        text = "GUERREIRO ${placeDistanceM.toInt()}m",
                        x = screenX,
                        y = screenY - 24f,
                        life = 0.75f,
                        maxLife = 0.75f,
                        colorHex = droneColorHex(DroneType.WARRIOR),
                    )
                )
                audio.playHit()
            }
        }
    }

    fun reload() {
        if (phase != GamePhase.PLAYING) return
        if (isReloading || ammo >= GameUiState.MAX_AMMO) return
        isReloading = true
        reloadTimer = 0f
        audio.playReload()
    }

    fun toggleSound(): Boolean {
        audio.isSoundEnabled = !audio.isSoundEnabled
        return audio.isSoundEnabled
    }

    fun fire(orientation: OrientationState) {
        if (phase != GamePhase.PLAYING) return
        if (isMapExpanded) return
        if (isDeployMode) {
            isDeployMode = false
            return
        }
        if (isReloading) return
        if (ammo <= 0) {
            reload()
            return
        }

        lastOrientation = orientation
        ammo--
        recoilOffset = 1f
        audio.playLaserShot()

        val centerX = viewportWidth * 0.5f
        val centerY = viewportHeight * 0.5f

        lasers.add(
            LaserBeam(
                startX = viewportWidth * 0.72f,
                startY = viewportHeight * 0.94f,
                endX = centerX,
                endY = centerY,
                life = 0.14f,
                maxLife = 0.14f,
                isEnemy = false,
            )
        )
        lasers.add(
            LaserBeam(
                startX = viewportWidth * 0.28f,
                startY = viewportHeight * 0.94f,
                endX = centerX,
                endY = centerY,
                life = 0.11f,
                maxLife = 0.11f,
                isEnemy = false,
            )
        )

        val hitCandidate = drones
            .mapNotNull { d ->
                val bob = if (d.type.isGroundUnit) {
                    sin(elapsedTime * 1.8f + d.bobPhase) * 0.9f
                } else {
                    sin(elapsedTime * 2.6f + d.bobPhase) * 2.8f
                }
                GameMath.projectDrone(
                    drone = d,
                    cameraAzimuthDeg = orientation.azimuthDeg,
                    cameraPitchDeg = orientation.pitchDeg,
                    screenWidth = viewportWidth,
                    screenHeight = viewportHeight,
                    bobOffsetDeg = bob,
                )
            }
            .filter { it.isLocked }
            .minByOrNull { hypot(it.screenX - centerX, it.screenY - centerY) }

        if (hitCandidate != null) {
            val idx = drones.indexOfFirst { it.id == hitCandidate.drone.id }
            if (idx >= 0) {
                val target = drones[idx]
                val remainingHp = target.hp - 1
                hitMarkerFlash = 1f
                spawnSparks(hitCandidate.screenX, hitCandidate.screenY, target.type, count = 12)

                if (remainingHp <= 0) {
                    drones.removeAt(idx)
                    dronesDestroyed++
                    score += target.type.points
                    screenShake = (screenShake + 0.55f).coerceAtMost(1f)
                    audio.playExplosion()
                    spawnExplosion(hitCandidate.screenX, hitCandidate.screenY, target.type)
                    floatingScores.add(
                        FloatingScore(
                            text = "+${target.type.points}",
                            x = hitCandidate.screenX,
                            y = hitCandidate.screenY - hitCandidate.radiusPx * 0.4f,
                            life = 0.85f,
                            maxLife = 0.85f,
                            colorHex = droneColorHex(target.type),
                        )
                    )
                } else {
                    drones[idx] = target.copy(hp = remainingHp, hitFlash = 1f)
                    screenShake = (screenShake + 0.22f).coerceAtMost(1f)
                    audio.playHit()
                }
            }
        }

        if (ammo <= 0) {
            isReloading = true
            reloadTimer = 0f
            audio.playReload()
        }
    }

    fun step(dtRaw: Float, orientation: OrientationState, geoFix: GeoFix): GameUiState {
        val dt = dtRaw.coerceIn(0.001f, 0.05f)
        elapsedTime += dt
        frameTick++
        lastOrientation = orientation
        lastGeoFix = geoFix

        damageFlash = (damageFlash - dt * 1.9f).coerceAtLeast(0f)
        hitMarkerFlash = (hitMarkerFlash - dt * 4.5f).coerceAtLeast(0f)
        screenShake = (screenShake - dt * 3.8f).coerceAtLeast(0f)
        recoilOffset = (recoilOffset - dt * 6.5f).coerceAtLeast(0f)
        if (waveBannerTimer > 0f) {
            waveBannerTimer = (waveBannerTimer - dt).coerceAtLeast(0f)
        }

        if (phase == GamePhase.PLAYING) {
            // Re-anchor enemies seamlessly if real GPS fix arrives for the first time
            if (geoFix.hasRealFix && !hasAnchoredToRealGps) {
                reanchorZoneToRealGps(geoFix)
            } else if (geoFix.hasRealFix && hasAnchoredToRealGps) {
                val walkedMeters = GpsLocationTracker.distanceMeters(
                    zoneOriginLat,
                    zoneOriginLon,
                    geoFix.latitude,
                    geoFix.longitude,
                )
                // Walking more than 40m spawns a fresh squad around the new location!
                if (walkedMeters > GameUiState.RESPAWN_WALK_THRESHOLD_M) {
                    zoneOriginLat = geoFix.latitude
                    zoneOriginLon = geoFix.longitude
                    waveBannerText = "NOVA ZONA GPS"
                    waveBannerSubtitle = "INIMIGOS GERADOS À TUA VOLTA"
                    waveBannerTimer = 2.4f
                    audio.playWaveStart()
                    repeat(3) { idx ->
                        val type = listOf(DroneType.SCOUT, DroneType.BANDIT, DroneType.WARRIOR, DroneType.ASSAULT).random()
                        val b = OrientationTracker.normalizeAzimuth360(orientation.azimuthDeg + (idx - 1) * 40f)
                        val d = Random.nextFloat() * 45f + 20f
                        spawnUnitAtGps(type, b, d, if (type.isGroundUnit) -8f else 10f)
                    }
                }
            }

            if (isReloading) {
                reloadTimer += dt
                if (reloadTimer >= GameUiState.RELOAD_DURATION_SEC) {
                    isReloading = false
                    reloadTimer = 0f
                    ammo = GameUiState.MAX_AMMO
                }
            }

            if (!isDeployMode && !isMapExpanded) {
                if (waveSpawnQueue.isNotEmpty()) {
                    spawnCooldown -= dt
                    val maxConcurrent = (4 + wave / 2 + (frontierLevel - 1)).coerceAtMost(10)
                    if (spawnCooldown <= 0f && drones.size < maxConcurrent) {
                        val nextType = waveSpawnQueue.removeAt(0)
                        spawnEnemyFromFrontier(nextType, orientation.azimuthDeg)
                        spawnCooldown = (1.55f - wave * 0.08f - (frontierLevel - 1) * 0.1f)
                            .coerceIn(0.55f, 1.55f)
                    }
                } else if (drones.isEmpty()) {
                    waveClearDelay += dt
                    if (waveClearDelay >= 1.25f) {
                        waveClearDelay = 0f
                        wave++
                        if (wave % 2 == 1 && frontierLevel < GameUiState.MAX_FRONTIER_LEVEL) {
                            frontierLevel++
                        }
                        beginWave(wave)
                    }
                }

                updateDrones(dt, orientation, geoFix)
            } else {
                refreshBearingsAndDistances(geoFix)
            }
        }

        updateParticles(dt)
        updateLasers(dt)
        updateFloatingScores(dt)

        val projectedAnchors = anchors.mapNotNull { anchor ->
            GameMath.projectAnchor(
                anchor = anchor,
                cameraAzimuthDeg = orientation.azimuthDeg,
                cameraPitchDeg = orientation.pitchDeg,
                screenWidth = viewportWidth,
                screenHeight = viewportHeight,
            )
        }

        val projected = mutableListOf<ProjectedDrone>()
        val offScreen = mutableListOf<OffScreenIndicator>()

        for (drone in drones.sortedByDescending { it.distanceMeters }) {
            val bob = if (drone.type.isGroundUnit) {
                sin(elapsedTime * 1.8f + drone.bobPhase) * 0.9f
            } else {
                sin(elapsedTime * 2.6f + drone.bobPhase) * 2.8f
            }
            val p = GameMath.projectDrone(
                drone = drone,
                cameraAzimuthDeg = orientation.azimuthDeg,
                cameraPitchDeg = orientation.pitchDeg,
                screenWidth = viewportWidth,
                screenHeight = viewportHeight,
                bobOffsetDeg = bob,
            )
            if (p != null) {
                projected.add(p)
            } else {
                val dAz = OrientationTracker.normalizeAngleSigned(drone.bearingDeg - orientation.azimuthDeg)
                val dPitch = (drone.elevationDeg + bob) - orientation.pitchDeg
                offScreen.add(
                    OffScreenIndicator(
                        deltaAzimuthDeg = dAz,
                        deltaPitchDeg = dPitch,
                        distanceMeters = drone.distanceMeters,
                        type = drone.type,
                        isCharging = drone.chargeRatio > 0.35f,
                    )
                )
            }
        }

        val centerX = viewportWidth * 0.5f
        val centerY = viewportHeight * 0.5f
        val closestLocked = if (!isDeployMode && !isMapExpanded) {
            projected
                .filter { it.isLocked }
                .minByOrNull { hypot(it.screenX - centerX, it.screenY - centerY) }
        } else {
            null
        }

        val nowLocked = closestLocked != null
        // Gentle haptic vibration ONCE each time a target enters the crosshair!
        if (nowLocked && !wasTargetLocked && phase == GamePhase.PLAYING) {
            audio.playTargetLockPulse()
        }
        wasTargetLocked = nowLocked

        val radarBlips = buildList {
            for (anchor in anchors) {
                add(
                    RadarBlip(
                        id = anchor.id,
                        latitude = anchor.latitude,
                        longitude = anchor.longitude,
                        bearingDeg = anchor.bearingDeg,
                        relativeAzimuthDeg = OrientationTracker.normalizeAngleSigned(
                            anchor.bearingDeg - orientation.azimuthDeg
                        ),
                        distanceMeters = anchor.distanceMeters,
                        type = DroneType.SCOUT,
                        isCharging = false,
                        isAnchor = true,
                        label = anchor.label,
                    )
                )
            }
            for (drone in drones) {
                add(
                    RadarBlip(
                        id = drone.id,
                        latitude = drone.latitude,
                        longitude = drone.longitude,
                        bearingDeg = drone.bearingDeg,
                        relativeAzimuthDeg = OrientationTracker.normalizeAngleSigned(
                            drone.bearingDeg - orientation.azimuthDeg
                        ),
                        distanceMeters = drone.distanceMeters,
                        type = drone.type,
                        isCharging = drone.chargeRatio > 0.35f,
                        isAnchor = false,
                        label = drone.type.name,
                    )
                )
            }
        }

        val bannerAlpha = when {
            waveBannerTimer <= 0f -> 0f
            waveBannerTimer > 1.8f -> ((2.3f - waveBannerTimer) / 0.5f).coerceIn(0f, 1f)
            waveBannerTimer < 0.45f -> (waveBannerTimer / 0.45f).coerceIn(0f, 1f)
            else -> 1f
        }

        return GameUiState(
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
            dronesRemainingInWave = drones.size + waveSpawnQueue.size,
            anchorsCount = anchors.size,
            shield = shield,
            ammo = ammo,
            maxAmmo = GameUiState.MAX_AMMO,
            isReloading = isReloading,
            reloadProgress = (reloadTimer / GameUiState.RELOAD_DURATION_SEC).coerceIn(0f, 1f),
            hasTargetLock = nowLocked,
            lockedDroneType = closestLocked?.drone?.type,
            damageFlash = damageFlash,
            hitMarkerFlash = hitMarkerFlash,
            screenShake = screenShake,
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
            projectedAnchors = projectedAnchors,
            projectedDrones = projected,
            offScreenIndicators = offScreen,
            radarBlips = radarBlips,
            particles = particles.toList(),
            lasers = lasers.toList(),
            floatingScores = floatingScores.toList(),
            frameTick = frameTick,
        )
    }

    private fun reanchorZoneToRealGps(geoFix: GeoFix) {
        hasAnchoredToRealGps = true
        zoneOriginLat = geoFix.latitude
        zoneOriginLon = geoFix.longitude

        val reAnchored = anchors.map { anchor ->
            val (newLat, newLon) = GpsLocationTracker.offsetLatLon(
                geoFix.latitude,
                geoFix.longitude,
                anchor.bearingDeg.toDouble(),
                anchor.distanceMeters.toDouble(),
            )
            anchor.copy(latitude = newLat, longitude = newLon)
        }
        anchors.clear()
        anchors.addAll(reAnchored)

        val reDrones = drones.map { drone ->
            val (newLat, newLon) = GpsLocationTracker.offsetLatLon(
                geoFix.latitude,
                geoFix.longitude,
                drone.bearingDeg.toDouble(),
                drone.distanceMeters.toDouble(),
            )
            drone.copy(latitude = newLat, longitude = newLon)
        }
        drones.clear()
        drones.addAll(reDrones)
    }

    private fun refreshBearingsAndDistances(geoFix: GeoFix) {
        val originLat = geoFix.latitude
        val originLon = geoFix.longitude

        val ai = anchors.listIterator()
        while (ai.hasNext()) {
            val a = ai.next()
            ai.set(
                a.copy(
                    bearingDeg = GpsLocationTracker.bearingDegrees(originLat, originLon, a.latitude, a.longitude),
                    distanceMeters = GpsLocationTracker.distanceMeters(originLat, originLon, a.latitude, a.longitude),
                )
            )
        }

        val di = drones.listIterator()
        while (di.hasNext()) {
            val d = di.next()
            di.set(
                d.copy(
                    bearingDeg = GpsLocationTracker.bearingDegrees(originLat, originLon, d.latitude, d.longitude),
                    distanceMeters = GpsLocationTracker.distanceMeters(originLat, originLon, d.latitude, d.longitude),
                )
            )
        }
    }

    private fun beginWave(waveNum: Int) {
        waveSpawnQueue.clear()
        val count = GameMath.computeWaveDroneCount(waveNum, frontierLevel)

        repeat(count) { i ->
            val type = when {
                waveNum == 1 -> when {
                    i == 0 -> DroneType.SCOUT
                    i == 1 -> DroneType.BANDIT
                    i == count - 1 -> DroneType.WARRIOR
                    i % 3 == 0 -> DroneType.ASSAULT
                    else -> DroneType.SCOUT
                }
                waveNum == 2 -> when {
                    i % 4 == 0 -> DroneType.BANDIT
                    i % 4 == 1 -> DroneType.WARRIOR
                    i % 4 == 2 -> DroneType.ASSAULT
                    else -> DroneType.SCOUT
                }
                else -> {
                    val roll = Random.nextFloat()
                    when {
                        roll < 0.18f -> DroneType.WARRIOR
                        roll < 0.36f -> DroneType.BANDIT
                        roll < 0.54f -> DroneType.HEAVY
                        roll < 0.78f -> DroneType.ASSAULT
                        else -> DroneType.SCOUT
                    }
                }
            }
            waveSpawnQueue.add(type)
        }

        // First 3 targets spawn directly in front of the current compass heading (18m–42m away)
        val initialBurst = waveSpawnQueue.size.coerceAtMost(3)
        repeat(initialBurst) { idx ->
            val t = waveSpawnQueue.removeAt(0)
            val spread = when (idx) {
                0 -> -14f
                1 -> 12f
                else -> 0f
            }
            val bearing = OrientationTracker.normalizeAzimuth360(lastOrientation.azimuthDeg + spread)
            val dist = 20f + idx * 9f
            val elev = if (t.isGroundUnit) -8f else (7f + Random.nextFloat() * 11f)
            spawnUnitAtGps(t, bearing, dist, elev)
        }

        spawnCooldown = 1.05f
        waveBannerText = "ONDA $waveNum"
        waveBannerSubtitle = "FRONTEIRA $frontierLevel · $count ALVOS (15–80m)"
        waveBannerTimer = 2.3f
        audio.playWaveStart()
    }

    private fun spawnEnemyFromFrontier(type: DroneType, cameraAzimuthDeg: Float) {
        val distMeters = GameUiState.MIN_SPAWN_DISTANCE_M +
            Random.nextFloat() * (GameUiState.MAX_SPAWN_DISTANCE_M - GameUiState.MIN_SPAWN_DISTANCE_M)

        val (bearing, elev) = if (anchors.isNotEmpty() && Random.nextFloat() < 0.65f) {
            val anchor = anchors.random()
            val jitter = Random.nextFloat() * 14f - 7f
            val e = if (type.isGroundUnit) {
                (anchor.elevationDeg - 2f).coerceIn(-18f, 6f)
            } else {
                (anchor.elevationDeg + 12f + Random.nextFloat() * 10f).coerceIn(2f, 24f)
            }
            OrientationTracker.normalizeAzimuth360(anchor.bearingDeg + jitter) to e
        } else {
            val b = OrientationTracker.normalizeAzimuth360(
                cameraAzimuthDeg + (Random.nextFloat() * 360f - 180f)
            )
            val e = if (type.isGroundUnit) {
                Random.nextFloat() * 10f - 14f
            } else {
                Random.nextFloat() * 20f + 2f
            }
            b to e
        }

        spawnUnitAtGps(type, bearing, distMeters, elev)
    }

    private fun addAnchorAtOffset(
        bearingDeg: Float,
        distanceMeters: Float,
        elevationDeg: Float,
    ) {
        val (lat, lon) = GpsLocationTracker.offsetLatLon(
            lastGeoFix.latitude,
            lastGeoFix.longitude,
            bearingDeg.toDouble(),
            distanceMeters.toDouble(),
        )
        val num = nextAnchorId++
        anchors.add(
            SpawnAnchor(
                id = num,
                label = "BASE ${num.toString().padStart(2, '0')}",
                latitude = lat,
                longitude = lon,
                elevationDeg = elevationDeg,
                bearingDeg = bearingDeg,
                distanceMeters = distanceMeters,
                pulsePhase = Random.nextFloat() * 6.28f,
            )
        )
    }

    private fun spawnUnitAtGps(
        type: DroneType,
        bearingDeg: Float,
        distanceMeters: Float,
        elevationDeg: Float,
    ) {
        val (lat, lon) = GpsLocationTracker.offsetLatLon(
            lastGeoFix.latitude,
            lastGeoFix.longitude,
            bearingDeg.toDouble(),
            distanceMeters.toDouble(),
        )
        drones.add(
            Drone(
                id = nextDroneId++,
                type = type,
                latitude = lat,
                longitude = lon,
                elevationDeg = elevationDeg,
                bearingDeg = bearingDeg,
                distanceMeters = distanceMeters,
                hp = type.maxHp,
                maxHp = type.maxHp,
                orbitDir = if (Random.nextBoolean()) 1f else -1f,
                bobPhase = Random.nextFloat() * 6.28f,
                rotorAngle = Random.nextFloat() * 360f,
                shootTimer = type.shootCooldownSec * (0.72f + Random.nextFloat() * 0.55f),
            )
        )
    }

    private fun updateDrones(dt: Float, orientation: OrientationState, geoFix: GeoFix) {
        val speedScale = GameMath.computeWaveSpeedScale(wave)
        val originLat = geoFix.latitude
        val originLon = geoFix.longitude
        val iter = drones.listIterator()

        while (iter.hasNext()) {
            val d = iter.next()
            val newRotor = (d.rotorAngle + dt * (if (d.type == DroneType.SCOUT) 1150f else 820f)) % 360f
            val newHitFlash = (d.hitFlash - dt * 5.2f).coerceAtLeast(0f)

            // Recompute real GPS bearing & distance from player's current location
            val currentBearing = GpsLocationTracker.bearingDegrees(originLat, originLon, d.latitude, d.longitude)
            val currentDist = GpsLocationTracker.distanceMeters(originLat, originLon, d.latitude, d.longitude)

            // Advance drone's real GPS position: orbit tangentially while closing toward player
            val targetDist = (currentDist - d.type.approachMetersPerSec * speedScale * dt)
                .coerceAtLeast(GameUiState.COLLISION_DISTANCE_M - 1f)
            val angularStepDeg = (d.type.orbitMetersPerSec * speedScale * dt / currentDist.coerceAtLeast(10f)) *
                (180f / Math.PI.toFloat())
            val nextBearing = OrientationTracker.normalizeAzimuth360(
                currentBearing + d.orbitDir * angularStepDeg
            )
            val (nextLat, nextLon) = GpsLocationTracker.offsetLatLon(
                originLat,
                originLon,
                nextBearing.toDouble(),
                targetDist.toDouble(),
            )

            val targetElevation = if (d.type.isGroundUnit) -8f else 8f
            val newElev = (d.elevationDeg + (targetElevation - d.elevationDeg) * 0.16f * dt)
                .coerceIn(-20f, 28f)

            if (targetDist <= GameUiState.COLLISION_DISTANCE_M) {
                applyPlayerDamage(d.type.damage)
                val proj = GameMath.projectDrone(
                    d,
                    orientation.azimuthDeg,
                    orientation.pitchDeg,
                    viewportWidth,
                    viewportHeight,
                    0f,
                )
                spawnExplosion(
                    proj?.screenX ?: viewportWidth * 0.5f,
                    proj?.screenY ?: viewportHeight * 0.5f,
                    d.type,
                )
                iter.remove()
                continue
            }

            var newShootTimer = d.shootTimer
            var chargeRatio = 0f
            if (d.type.canShoot) {
                newShootTimer -= dt
                if (newShootTimer <= 1.25f) {
                    chargeRatio = ((1.25f - newShootTimer) / 1.25f).coerceIn(0f, 1f)
                }
                if (newShootTimer <= 0f) {
                    audio.playEnemyLaser()
                    applyPlayerDamage(d.type.damage)
                    val proj = GameMath.projectDrone(
                        d,
                        orientation.azimuthDeg,
                        orientation.pitchDeg,
                        viewportWidth,
                        viewportHeight,
                        0f,
                    )
                    if (proj != null) {
                        lasers.add(
                            LaserBeam(
                                startX = proj.screenX,
                                startY = proj.screenY,
                                endX = viewportWidth * 0.5f,
                                endY = viewportHeight * 0.92f,
                                life = 0.22f,
                                maxLife = 0.22f,
                                isEnemy = true,
                            )
                        )
                    }
                    newShootTimer = d.type.shootCooldownSec / speedScale.coerceAtMost(1.55f)
                    chargeRatio = 0f
                }
            }

            iter.set(
                d.copy(
                    latitude = nextLat,
                    longitude = nextLon,
                    elevationDeg = newElev,
                    bearingDeg = nextBearing,
                    distanceMeters = targetDist,
                    rotorAngle = newRotor,
                    hitFlash = newHitFlash,
                    shootTimer = newShootTimer,
                    chargeRatio = chargeRatio,
                )
            )
        }
    }

    private fun applyPlayerDamage(amount: Int) {
        if (phase != GamePhase.PLAYING) return
        shield = (shield - amount).coerceAtLeast(0)
        damageFlash = 1f
        screenShake = (screenShake + 0.85f).coerceAtMost(1f)
        audio.playPlayerDamage()

        if (shield <= 0) {
            phase = GamePhase.GAME_OVER
            isDeployMode = false
            isMapExpanded = false
            wasTargetLocked = false
            val newRec = scoreRepository.saveRunResult(score, wave)
            isNewRecord = newRec
            highScore = scoreRepository.getHighScore()
            bestWave = scoreRepository.getBestWave()
            audio.playGameOver()
        }
    }

    private fun spawnSparks(x: Float, y: Float, type: DroneType, count: Int) {
        val color = droneColorHex(type)
        repeat(count) {
            val angle = Random.nextFloat() * 6.28318f
            val speed = 180f + Random.nextFloat() * 440f
            particles.add(
                Particle(
                    x = x,
                    y = y,
                    vx = cos(angle) * speed,
                    vy = sin(angle) * speed,
                    radius = 3f + Random.nextFloat() * 5f,
                    life = 0.28f + Random.nextFloat() * 0.22f,
                    maxLife = 0.5f,
                    colorHex = if (it % 3 == 0) 0xFFEFFFFFL else color,
                )
            )
        }
    }

    private fun spawnExplosion(x: Float, y: Float, type: DroneType) {
        val mainColor = droneColorHex(type)
        particles.add(
            Particle(
                x = x,
                y = y,
                vx = 0f,
                vy = 0f,
                radius = if (type == DroneType.HEAVY || type == DroneType.WARRIOR) 185f else 130f,
                life = 0.42f,
                maxLife = 0.42f,
                colorHex = mainColor,
                isRing = true,
            )
        )
        val count = if (type == DroneType.HEAVY || type == DroneType.WARRIOR) 34 else 22
        repeat(count) { i ->
            val angle = Random.nextFloat() * 6.28318f
            val speed = 110f + Random.nextFloat() * 620f
            val life = 0.35f + Random.nextFloat() * 0.48f
            val col = when {
                i % 4 == 0 -> 0xFFEFFFFFL
                i % 4 == 1 -> 0xFFFFB300L
                i % 4 == 2 -> 0xFFFF2A4BL
                else -> mainColor
            }
            particles.add(
                Particle(
                    x = x,
                    y = y,
                    vx = cos(angle) * speed,
                    vy = sin(angle) * speed,
                    radius = 5f + Random.nextFloat() * 10f,
                    life = life,
                    maxLife = life,
                    colorHex = col,
                )
            )
        }
    }

    private fun updateParticles(dt: Float) {
        val iter = particles.listIterator()
        while (iter.hasNext()) {
            val p = iter.next()
            val newLife = p.life - dt
            if (newLife <= 0f) {
                iter.remove()
            } else {
                iter.set(
                    p.copy(
                        x = p.x + p.vx * dt,
                        y = p.y + p.vy * dt,
                        vx = p.vx * 0.94f,
                        vy = p.vy * 0.94f + if (p.isRing) 0f else 220f * dt,
                        life = newLife,
                    )
                )
            }
        }
    }

    private fun updateLasers(dt: Float) {
        val iter = lasers.listIterator()
        while (iter.hasNext()) {
            val l = iter.next()
            val newLife = l.life - dt
            if (newLife <= 0f) iter.remove() else iter.set(l.copy(life = newLife))
        }
    }

    private fun updateFloatingScores(dt: Float) {
        val iter = floatingScores.listIterator()
        while (iter.hasNext()) {
            val f = iter.next()
            val newLife = f.life - dt
            if (newLife <= 0f) {
                iter.remove()
            } else {
                iter.set(f.copy(y = f.y - 95f * dt, life = newLife))
            }
        }
    }

    private fun droneColorHex(type: DroneType): Long = when (type) {
        DroneType.SCOUT -> 0xFF00F0FFL
        DroneType.ASSAULT -> 0xFFFF5E3AL
        DroneType.HEAVY -> 0xFFFFC400L
        DroneType.BANDIT -> 0xFFFF2E93L
        DroneType.WARRIOR -> 0xFF00FF9CL
    }
}
