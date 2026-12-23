package com.example.game

import com.example.audio.GameAudioAndHaptics
import com.example.data.ScoreRepository
import com.example.sensor.OrientationState
import com.example.sensor.OrientationTracker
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

    fun startNewGame(orientation: OrientationState) {
        lastOrientation = orientation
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

        // Seed 2 subtle initial frontier portals slightly left and right in the room
        anchors.add(
            SpawnAnchor(
                id = nextAnchorId++,
                label = "BASE 01",
                yawDeg = OrientationTracker.wrapAngleDeg(orientation.yawDeg - 22f),
                pitchDeg = -8f,
                pulsePhase = 0f,
            )
        )
        anchors.add(
            SpawnAnchor(
                id = nextAnchorId++,
                label = "BASE 02",
                yawDeg = OrientationTracker.wrapAngleDeg(orientation.yawDeg + 22f),
                pitchDeg = -8f,
                pulsePhase = 2.1f,
            )
        )

        beginWave(wave)
    }

    fun returnToMenu() {
        phase = GamePhase.START
        isDeployMode = false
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
    }

    fun selectDeployType(selection: DeploySelection) {
        deploySelection = selection
    }

    /**
     * Expands the combat frontier inside the player's room, adding more simultaneous drones,
     * bandits, and warriors into the live environment.
     */
    fun expandFrontier(orientation: OrientationState) {
        if (phase != GamePhase.PLAYING) return
        lastOrientation = orientation

        if (frontierLevel < GameUiState.MAX_FRONTIER_LEVEL) {
            frontierLevel++
        }

        // Spawn a thrilling frontier reinforcement squad immediately around the room
        val squad = listOf(DroneType.SCOUT, DroneType.BANDIT, DroneType.WARRIOR, DroneType.ASSAULT)
        squad.take(2 + (frontierLevel / 2)).forEachIndexed { i, type ->
            val offset = (i - 1) * 28f + Random.nextFloat() * 14f - 7f
            val basePitch = if (type.isGroundUnit) -9f else (6f + Random.nextFloat() * 12f)
            spawnUnitAt(
                type = type,
                yawDeg = OrientationTracker.wrapAngleDeg(orientation.yawDeg + offset),
                pitchDeg = basePitch,
                distance = 0.86f + Random.nextFloat() * 0.14f,
            )
        }

        // Also queue extra enemies for the current wave
        waveSpawnQueue.add(DroneType.BANDIT)
        waveSpawnQueue.add(DroneType.WARRIOR)
        waveSpawnQueue.add(if (frontierLevel >= 3) DroneType.HEAVY else DroneType.ASSAULT)

        waveBannerText = "FRONTEIRA $frontierLevel"
        waveBannerSubtitle = "MAIS DRONES E GUERREIROS NO TEU ESPAÇO"
        waveBannerTimer = 2.3f
        audio.playWaveStart()
    }

    /**
     * Places a portal anchor, aerial drone, bandit, or warrior directly at the tapped location
     * inside the player's real camera environment.
     */
    fun placeAtScreenPoint(screenX: Float, screenY: Float, orientation: OrientationState) {
        if (phase != GamePhase.PLAYING || !isDeployMode) return
        lastOrientation = orientation

        val (worldYaw, worldPitch) = GameMath.screenToWorldAngles(
            screenX = screenX,
            screenY = screenY,
            playerYawDeg = orientation.yawDeg,
            playerPitchDeg = orientation.pitchDeg,
            screenWidth = viewportWidth,
            screenHeight = viewportHeight,
        )

        when (deploySelection) {
            DeploySelection.PORTAL -> {
                if (anchors.size >= GameUiState.MAX_ANCHORS) {
                    anchors.removeAt(0)
                }
                val num = nextAnchorId++
                anchors.add(
                    SpawnAnchor(
                        id = num,
                        label = "BASE ${num.toString().padStart(2, '0')}",
                        yawDeg = worldYaw,
                        pitchDeg = worldPitch.coerceIn(-18f, 18f),
                        pulsePhase = Random.nextFloat() * 6.28f,
                    )
                )
                spawnSparks(screenX, screenY, DroneType.SCOUT, count = 14)
                floatingScores.add(
                    FloatingScore(
                        text = "BASE FIXADA",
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
                val droneTypes = listOf(DroneType.SCOUT, DroneType.ASSAULT, DroneType.HEAVY)
                val chosen = droneTypes.random()
                spawnUnitAt(chosen, worldYaw, worldPitch.coerceIn(-6f, 26f), distance = 0.72f)
                spawnSparks(screenX, screenY, chosen, count = 10)
                floatingScores.add(
                    FloatingScore(
                        text = chosen.name,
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
                spawnUnitAt(DroneType.BANDIT, worldYaw, worldPitch.coerceIn(-18f, 10f), distance = 0.70f)
                spawnSparks(screenX, screenY, DroneType.BANDIT, count = 12)
                floatingScores.add(
                    FloatingScore(
                        text = "BANDIDO",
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
                spawnUnitAt(DroneType.WARRIOR, worldYaw, worldPitch.coerceIn(-18f, 10f), distance = 0.72f)
                spawnSparks(screenX, screenY, DroneType.WARRIOR, count = 14)
                floatingScores.add(
                    FloatingScore(
                        text = "GUERREIRO",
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
        if (isDeployMode) {
            // If user taps fire while in deploy mode, exit deploy mode and engage immediately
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
                    playerYawDeg = orientation.yawDeg,
                    playerPitchDeg = orientation.pitchDeg,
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

    fun step(dtRaw: Float, orientation: OrientationState): GameUiState {
        val dt = dtRaw.coerceIn(0.001f, 0.05f)
        elapsedTime += dt
        frameTick++
        lastOrientation = orientation

        damageFlash = (damageFlash - dt * 1.9f).coerceAtLeast(0f)
        hitMarkerFlash = (hitMarkerFlash - dt * 4.5f).coerceAtLeast(0f)
        screenShake = (screenShake - dt * 3.8f).coerceAtLeast(0f)
        recoilOffset = (recoilOffset - dt * 6.5f).coerceAtLeast(0f)
        if (waveBannerTimer > 0f) {
            waveBannerTimer = (waveBannerTimer - dt).coerceAtLeast(0f)
        }

        if (phase == GamePhase.PLAYING) {
            if (isReloading) {
                reloadTimer += dt
                if (reloadTimer >= GameUiState.RELOAD_DURATION_SEC) {
                    isReloading = false
                    reloadTimer = 0f
                    ammo = GameUiState.MAX_AMMO
                }
            }

            // Pause hostile pressure while the player is placing portals/enemies in their room
            if (!isDeployMode) {
                if (waveSpawnQueue.isNotEmpty()) {
                    spawnCooldown -= dt
                    val maxConcurrent = (4 + wave / 2 + (frontierLevel - 1)).coerceAtMost(10)
                    if (spawnCooldown <= 0f && drones.size < maxConcurrent) {
                        val nextType = waveSpawnQueue.removeAt(0)
                        spawnEnemyFromFrontier(nextType, orientation.yawDeg)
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

                updateDrones(dt, orientation)
            }
        }

        updateParticles(dt)
        updateLasers(dt)
        updateFloatingScores(dt)

        val projectedAnchors = anchors.mapNotNull { anchor ->
            GameMath.projectAnchor(
                anchor = anchor,
                playerYawDeg = orientation.yawDeg,
                playerPitchDeg = orientation.pitchDeg,
                screenWidth = viewportWidth,
                screenHeight = viewportHeight,
            )
        }

        val projected = drones.mapNotNull { drone ->
            val bob = if (drone.type.isGroundUnit) {
                sin(elapsedTime * 1.8f + drone.bobPhase) * 0.9f
            } else {
                sin(elapsedTime * 2.6f + drone.bobPhase) * 2.8f
            }
            GameMath.projectDrone(
                drone = drone,
                playerYawDeg = orientation.yawDeg,
                playerPitchDeg = orientation.pitchDeg,
                screenWidth = viewportWidth,
                screenHeight = viewportHeight,
                bobOffsetDeg = bob,
            )
        }.sortedByDescending { it.drone.distance }

        val centerX = viewportWidth * 0.5f
        val centerY = viewportHeight * 0.5f
        val closestLocked = if (!isDeployMode) {
            projected
                .filter { it.isLocked }
                .minByOrNull { hypot(it.screenX - centerX, it.screenY - centerY) }
        } else {
            null
        }

        val radarBlips = buildList {
            for (anchor in anchors) {
                add(
                    RadarBlip(
                        relativeYawDeg = OrientationTracker.wrapAngleDeg(anchor.yawDeg - orientation.yawDeg),
                        normalizedDistance = 0.88f,
                        type = DroneType.SCOUT,
                        isCharging = false,
                        isAnchor = true,
                    )
                )
            }
            for (drone in drones) {
                val relYaw = OrientationTracker.wrapAngleDeg(drone.yawDeg - orientation.yawDeg)
                add(
                    RadarBlip(
                        relativeYawDeg = relYaw,
                        normalizedDistance = drone.distance.coerceIn(0.18f, 1f),
                        type = drone.type,
                        isCharging = drone.chargeRatio > 0.35f,
                        isAnchor = false,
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
            dronesDestroyed = dronesDestroyed,
            dronesRemainingInWave = drones.size + waveSpawnQueue.size,
            anchorsCount = anchors.size,
            shield = shield,
            ammo = ammo,
            maxAmmo = GameUiState.MAX_AMMO,
            isReloading = isReloading,
            reloadProgress = (reloadTimer / GameUiState.RELOAD_DURATION_SEC).coerceIn(0f, 1f),
            hasTargetLock = closestLocked != null,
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
            yawDeg = orientation.yawDeg,
            pitchDeg = orientation.pitchDeg,
            projectedAnchors = projectedAnchors,
            projectedDrones = projected,
            radarBlips = radarBlips,
            particles = particles.toList(),
            lasers = lasers.toList(),
            floatingScores = floatingScores.toList(),
            frameTick = frameTick,
        )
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

        // Spawn first 3 targets right inside the player's current forward view so action starts immediately!
        val initialBurst = waveSpawnQueue.size.coerceAtMost(3)
        repeat(initialBurst) { idx ->
            val t = waveSpawnQueue.removeAt(0)
            val spread = when (idx) {
                0 -> -14f
                1 -> 12f
                else -> 0f
            }
            spawnEnemyFromFrontier(t, lastOrientation.yawDeg, explicitOffsetDeg = spread)
        }

        spawnCooldown = 1.05f
        waveBannerText = "ONDA $waveNum"
        waveBannerSubtitle = "FRONTEIRA $frontierLevel · $count ALVOS"
        waveBannerTimer = 2.3f
        audio.playWaveStart()
    }

    private fun spawnEnemyFromFrontier(
        type: DroneType,
        playerYawDeg: Float,
        explicitOffsetDeg: Float? = null,
    ) {
        val (spawnYaw, spawnPitch) = if (explicitOffsetDeg != null) {
            val yaw = OrientationTracker.wrapAngleDeg(playerYawDeg + explicitOffsetDeg)
            val pitch = if (type.isGroundUnit) -9f else (8f + Random.nextFloat() * 10f)
            yaw to pitch
        } else if (anchors.isNotEmpty() && Random.nextFloat() < 0.72f) {
            // Spawn right out of a portal placed in the user's real room!
            val anchor = anchors.random()
            val yawJitter = Random.nextFloat() * 14f - 7f
            val pitch = if (type.isGroundUnit) {
                (anchor.pitchDeg - 2f).coerceIn(-18f, 6f)
            } else {
                (anchor.pitchDeg + 14f + Random.nextFloat() * 8f).coerceIn(2f, 26f)
            }
            OrientationTracker.wrapAngleDeg(anchor.yawDeg + yawJitter) to pitch
        } else {
            val span = (120f + frontierLevel * 48f).coerceAtMost(360f)
            val offsetYaw = Random.nextFloat() * span - span * 0.5f
            val yaw = OrientationTracker.wrapAngleDeg(playerYawDeg + offsetYaw)
            val pitch = if (type.isGroundUnit) {
                (Random.nextFloat() * 10f - 14f)
            } else {
                (Random.nextFloat() * 20f + 2f)
            }
            yaw to pitch
        }

        spawnUnitAt(
            type = type,
            yawDeg = spawnYaw,
            pitchDeg = spawnPitch,
            distance = 0.86f + Random.nextFloat() * 0.16f,
        )
    }

    private fun spawnUnitAt(
        type: DroneType,
        yawDeg: Float,
        pitchDeg: Float,
        distance: Float,
    ) {
        drones.add(
            Drone(
                id = nextDroneId++,
                type = type,
                yawDeg = yawDeg,
                pitchDeg = pitchDeg,
                distance = distance,
                hp = type.maxHp,
                maxHp = type.maxHp,
                orbitDir = if (Random.nextBoolean()) 1f else -1f,
                bobPhase = Random.nextFloat() * 6.28f,
                rotorAngle = Random.nextFloat() * 360f,
                shootTimer = type.shootCooldownSec * (0.72f + Random.nextFloat() * 0.55f),
            )
        )
    }

    private fun updateDrones(dt: Float, orientation: OrientationState) {
        val speedScale = GameMath.computeWaveSpeedScale(wave)
        val iter = drones.listIterator()

        while (iter.hasNext()) {
            val d = iter.next()
            val newRotor = (d.rotorAngle + dt * (if (d.type == DroneType.SCOUT) 1150f else 820f)) % 360f
            val newHitFlash = (d.hitFlash - dt * 5.2f).coerceAtLeast(0f)

            val newYaw = OrientationTracker.wrapAngleDeg(
                d.yawDeg + d.orbitDir * d.type.baseSpeedDegPerSec * speedScale * dt
            )
            val targetElevation = if (d.type.isGroundUnit) -9f else 8f
            val pitchPull = (targetElevation - d.pitchDeg) * 0.18f * dt
            val newPitch = (d.pitchDeg + pitchPull).coerceIn(-20f, 28f)
            val newDist = d.distance - d.type.approachRate * speedScale * dt

            if (newDist <= 0.24f) {
                applyPlayerDamage(d.type.damage)
                val proj = GameMath.projectDrone(
                    d,
                    orientation.yawDeg,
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
                        orientation.yawDeg,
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
                    newShootTimer = (d.type.shootCooldownSec / speedScale.coerceAtMost(1.55f))
                    chargeRatio = 0f
                }
            }

            iter.set(
                d.copy(
                    yawDeg = newYaw,
                    pitchDeg = newPitch,
                    distance = newDist,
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
