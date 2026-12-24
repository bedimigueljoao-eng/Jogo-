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
    val orbitMetersPerSec: Float,
    val approachMetersPerSec: Float,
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
        orbitMetersPerSec = 5.5f,
        approachMetersPerSec = 2.6f,
        hitRadiusMultiplier = 1.18f,
        canShoot = false,
        shootCooldownSec = 99f,
        damage = 10,
        visualScale = 0.85f,
    ),
    ASSAULT(
        maxHp = 2,
        points = 200,
        orbitMetersPerSec = 3.8f,
        approachMetersPerSec = 1.9f,
        hitRadiusMultiplier = 1.15f,
        canShoot = true,
        shootCooldownSec = 4.2f,
        damage = 12,
        visualScale = 1.05f,
    ),
    HEAVY(
        maxHp = 3,
        points = 350,
        orbitMetersPerSec = 2.3f,
        approachMetersPerSec = 1.3f,
        hitRadiusMultiplier = 1.22f,
        canShoot = true,
        shootCooldownSec = 5.4f,
        damage = 18,
        visualScale = 1.32f,
    ),
    BANDIT(
        maxHp = 2,
        points = 250,
        orbitMetersPerSec = 3.1f,
        approachMetersPerSec = 1.7f,
        hitRadiusMultiplier = 1.25f,
        canShoot = true,
        shootCooldownSec = 3.8f,
        damage = 14,
        visualScale = 1.16f,
        isGroundUnit = true,
    ),
    WARRIOR(
        maxHp = 3,
        points = 400,
        orbitMetersPerSec = 2.6f,
        approachMetersPerSec = 2.0f,
        hitRadiusMultiplier = 1.30f,
        canShoot = true,
        shootCooldownSec = 4.8f,
        damage = 20,
        visualScale = 1.28f,
        isGroundUnit = true,
    ),
    ZOMBIE(
        maxHp = 3,
        points = 150,
        orbitMetersPerSec = 1.15f,
        approachMetersPerSec = 1.15f,
        hitRadiusMultiplier = 1.25f,
        canShoot = true,
        shootCooldownSec = 1.7f,
        damage = 12,
        visualScale = 1.0f,
        isGroundUnit = true,
    ),
    ZOMBIE_RUNNER(
        maxHp = 2,
        points = 220,
        orbitMetersPerSec = 1.75f,
        approachMetersPerSec = 1.75f,
        hitRadiusMultiplier = 1.20f,
        canShoot = true,
        shootCooldownSec = 1.35f,
        damage = 14,
        visualScale = 0.94f,
        isGroundUnit = true,
    ),
    ZOMBIE_BRUTE(
        maxHp = 6,
        points = 380,
        orbitMetersPerSec = 0.85f,
        approachMetersPerSec = 0.85f,
        hitRadiusMultiplier = 1.35f,
        canShoot = true,
        shootCooldownSec = 2.1f,
        damage = 22,
        visualScale = 1.18f,
        isGroundUnit = true,
    ),
    LION(
        maxHp = 4,
        points = 450,
        orbitMetersPerSec = 2.35f,
        approachMetersPerSec = 2.35f,
        hitRadiusMultiplier = 1.32f,
        canShoot = true,
        shootCooldownSec = 1.55f,
        damage = 24,
        visualScale = 1.05f,
        isGroundUnit = true,
    );

    val displayNamePt: String
        get() = when (this) {
            ZOMBIE -> "ZOMBIE"
            ZOMBIE_RUNNER -> "CORREDOR"
            ZOMBIE_BRUTE -> "BRUTAMONTES"
            LION -> "LEÃO"
            SCOUT -> "SCOUT"
            ASSAULT -> "ASSAULT"
            HEAVY -> "HEAVY"
            BANDIT -> "BANDIDO"
            WARRIOR -> "GUERREIRO"
        }
}

@Immutable
data class SpawnAnchor(
    val id: Long,
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val elevationDeg: Float,
    val bearingDeg: Float,      // Computed via Location.bearingTo()
    val distanceMeters: Float,  // Computed via Location.distanceTo()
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
    val latitude: Double,
    val longitude: Double,
    val elevationDeg: Float,    // Vertical angle relative to horizon
    val bearingDeg: Float,      // True compass bearing 0..360° from player
    val distanceMeters: Float,  // Live distance in meters (spawned 15..80m)
    val hp: Int,
    val maxHp: Int,
    val orbitDir: Float,        // -1 or +1
    val bobPhase: Float,
    val rotorAngle: Float,
    val hitFlash: Float = 0f,
    val shootTimer: Float,
    val chargeRatio: Float = 0f,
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
    val deltaAzimuthDeg: Float,
    val deltaPitchDeg: Float,
    val isLocked: Boolean,
)

@Immutable
data class OffScreenIndicator(
    val deltaAzimuthDeg: Float,
    val deltaPitchDeg: Float,
    val distanceMeters: Float,
    val type: DroneType,
    val isCharging: Boolean,
)

@Immutable
data class RadarBlip(
    val id: Long,
    val latitude: Double,
    val longitude: Double,
    val bearingDeg: Float,
    val relativeAzimuthDeg: Float,
    val distanceMeters: Float,
    val type: DroneType,
    val isCharging: Boolean,
    val isAnchor: Boolean = false,
    val label: String = "",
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
    val isMapExpanded: Boolean = false,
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
    val lockedDistanceMeters: Float = 0f,
    val lockedEnemyState: String? = null,
    val hasDangerAlert: Boolean = false,
    val isArTracking: Boolean = false,
    val isSensor3DMode: Boolean = false,
    val hasGlbModel: Boolean = false,
    val fireTriggerId: Long = 0L,
    val resetTriggerId: Long = 0L,
    val expandTriggerId: Long = 0L,
    val placeRequest: Pair<Long, Pair<Float, Float>>? = null,
    val damageFlash: Float = 0f,
    val hitMarkerFlash: Float = 0f,
    val screenShake: Float = 0f,
    val waveBannerText: String? = null,
    val waveBannerSubtitle: String? = null,
    val waveBannerAlpha: Float = 0f,
    val recoilOffset: Float = 0f,
    val isSoundEnabled: Boolean = true,
    val trackingSource: TrackingSource = TrackingSource.UNAVAILABLE,
    val hasHardwareSensor: Boolean = false,
    val azimuthDeg: Float = 0f,     // True compass heading 0..360°
    val pitchDeg: Float = 0f,       // Camera pitch (-85..85°)
    val playerLatitude: Double = 0.0,
    val playerLongitude: Double = 0.0,
    val gpsAccuracyMeters: Float = 0f,
    val hasGpsFix: Boolean = false,
    val projectedAnchors: List<ProjectedAnchor> = emptyList(),
    val projectedDrones: List<ProjectedDrone> = emptyList(),
    val offScreenIndicators: List<OffScreenIndicator> = emptyList(),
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
        const val MIN_SPAWN_DISTANCE_M = 15f
        const val MAX_SPAWN_DISTANCE_M = 80f
        const val RESPAWN_WALK_THRESHOLD_M = 40f
        const val COLLISION_DISTANCE_M = 6f
    }
}
