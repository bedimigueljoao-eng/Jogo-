package com.example.game

import androidx.compose.runtime.Immutable
import com.example.sensor.TrackingSource

enum class GamePhase {
    START,
    PLAYING,
    GAME_OVER,
}

enum class DeploySelection {
    PORTAL,
    DRONE,
    BANDIT,
    WARRIOR,
}

enum class DroneType(
    val maxHp: Int,
    val points: Int,
    val baseSpeedDegPerSec: Float,
    val approachRate: Float,
    val hitRadiusMultiplier: Float,
    val canShoot: Boolean,
    val shootCooldownSec: Float,
    val damage: Int,
    val visualScale: Float,
    val isGroundUnit: Boolean = false,
) {
    SCOUT(
        maxHp = 1,
        points = 100,
        baseSpeedDegPerSec = 25f,
        approachRate = 0.048f,
        hitRadiusMultiplier = 1.15f,
        canShoot = false,
        shootCooldownSec = 99f,
        damage = 10,
        visualScale = 0.85f,
    ),
    ASSAULT(
        maxHp = 2,
        points = 200,
        baseSpeedDegPerSec = 17f,
        approachRate = 0.034f,
        hitRadiusMultiplier = 1.12f,
        canShoot = true,
        shootCooldownSec = 4.2f,
        damage = 12,
        visualScale = 1.05f,
    ),
    HEAVY(
        maxHp = 3,
        points = 350,
        baseSpeedDegPerSec = 10f,
        approachRate = 0.024f,
        hitRadiusMultiplier = 1.18f,
        canShoot = true,
        shootCooldownSec = 5.4f,
        damage = 18,
        visualScale = 1.30f,
    ),
    BANDIT(
        maxHp = 2,
        points = 250,
        baseSpeedDegPerSec = 14f,
        approachRate = 0.030f,
        hitRadiusMultiplier = 1.24f,
        canShoot = true,
        shootCooldownSec = 3.8f,
        damage = 14,
        visualScale = 1.14f,
        isGroundUnit = true,
    ),
    WARRIOR(
        maxHp = 3,
        points = 400,
        baseSpeedDegPerSec = 11f,
        approachRate = 0.036f,
        hitRadiusMultiplier = 1.28f,
        canShoot = true,
        shootCooldownSec = 4.8f,
        damage = 20,
        visualScale = 1.26f,
        isGroundUnit = true,
    ),
}

@Immutable
data class SpawnAnchor(
    val id: Long,
    val label: String,
    val yawDeg: Float,
    val pitchDeg: Float,
    val pulsePhase: Float,
)

@Immutable
data class ProjectedAnchor(
    val anchor: SpawnAnchor,
    val screenX: Float,
    val screenY: Float,
    val radiusPx: Float,
)

@Immutable
data class Drone(
    val id: Long,
    val type: DroneType,
    val yawDeg: Float,       // -180..180 world angle
    val pitchDeg: Float,     // world elevation angle anchored in player's real space
    val distance: Float,     // 0.22f (very close/impact) .. 1.0f (far)
    val hp: Int,
    val maxHp: Int,
    val orbitDir: Float,     // -1 or +1
    val bobPhase: Float,
    val rotorAngle: Float,
    val hitFlash: Float = 0f,
    val shootTimer: Float,
    val chargeRatio: Float = 0f, // 0..1 telegraph before enemy shoots
)

@Immutable
data class Particle(
    val x: Float,
    val y: Float,
    val vx: Float,
    val vy: Float,
    val radius: Float,
    val life: Float,
    val maxLife: Float,
    val colorHex: Long,
    val isRing: Boolean = false,
)

@Immutable
data class LaserBeam(
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val life: Float,
    val maxLife: Float,
    val isEnemy: Boolean,
)

@Immutable
data class FloatingScore(
    val text: String,
    val x: Float,
    val y: Float,
    val life: Float,
    val maxLife: Float,
    val colorHex: Long,
)

@Immutable
data class ProjectedDrone(
    val drone: Drone,
    val screenX: Float,
    val screenY: Float,
    val radiusPx: Float,
    val relativeYawDeg: Float,
    val relativePitchDeg: Float,
    val isLocked: Boolean,
)

@Immutable
data class RadarBlip(
    val relativeYawDeg: Float,
    val normalizedDistance: Float,
    val type: DroneType,
    val isCharging: Boolean,
    val isAnchor: Boolean = false,
)

@Immutable
data class GameUiState(
    val phase: GamePhase = GamePhase.START,
    val score: Int = 0,
    val highScore: Int = 0,
    val bestWave: Int = 0,
    val isNewRecord: Boolean = false,
    val wave: Int = 1,
    val frontierLevel: Int = 1,
    val isDeployMode: Boolean = false,
    val deploySelection: DeploySelection = DeploySelection.PORTAL,
    val dronesDestroyed: Int = 0,
    val dronesRemainingInWave: Int = 0,
    val anchorsCount: Int = 0,
    val shield: Int = 100,
    val ammo: Int = MAX_AMMO,
    val maxAmmo: Int = MAX_AMMO,
    val isReloading: Boolean = false,
    val reloadProgress: Float = 0f,
    val hasTargetLock: Boolean = false,
    val lockedDroneType: DroneType? = null,
    val damageFlash: Float = 0f,
    val hitMarkerFlash: Float = 0f,
    val screenShake: Float = 0f,
    val waveBannerText: String? = null,
    val waveBannerSubtitle: String? = null,
    val waveBannerAlpha: Float = 0f,
    val recoilOffset: Float = 0f,
    val isSoundEnabled: Boolean = true,
    val trackingSource: TrackingSource = TrackingSource.MANUAL_FALLBACK,
    val hasHardwareSensor: Boolean = false,
    val yawDeg: Float = 0f,
    val pitchDeg: Float = 0f,
    val projectedAnchors: List<ProjectedAnchor> = emptyList(),
    val projectedDrones: List<ProjectedDrone> = emptyList(),
    val radarBlips: List<RadarBlip> = emptyList(),
    val particles: List<Particle> = emptyList(),
    val lasers: List<LaserBeam> = emptyList(),
    val floatingScores: List<FloatingScore> = emptyList(),
    val frameTick: Long = 0L,
) {
    companion object {
        const val MAX_AMMO = 12
        const val RELOAD_DURATION_SEC = 1.05f
        const val MAX_ANCHORS = 6
        const val MAX_FRONTIER_LEVEL = 5
    }
}
