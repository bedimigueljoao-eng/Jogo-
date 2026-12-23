package com.example.game

import com.example.sensor.OrientationTracker
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.tan

object GameMath {

    const val HORIZONTAL_FOV_DEG = 60f
    const val VERTICAL_FOV_DEG = 75f

    /**
     * Projects an enemy onto the CameraX screen strictly using angular difference:
     *   deltaAzimuth = normalizeAngle(droneBearing - cameraAzimuth)
     *   deltaPitch   = droneElevation - cameraPitch
     * Units outside FOV (~60° horizontal, ~75° vertical) return null so only edge arrows appear.
     */
    fun projectDrone(
        drone: Drone,
        cameraAzimuthDeg: Float,
        cameraPitchDeg: Float,
        screenWidth: Float,
        screenHeight: Float,
        bobOffsetDeg: Float,
    ): ProjectedDrone? {
        if (screenWidth <= 1f || screenHeight <= 1f) return null

        val deltaAzimuth = OrientationTracker.normalizeAngleSigned(drone.bearingDeg - cameraAzimuthDeg)
        val deltaPitch = (drone.elevationDeg + bobOffsetDeg) - cameraPitchDeg

        // Strict camera FOV culling
        if (abs(deltaAzimuth) > HORIZONTAL_FOV_DEG * 0.5f || abs(deltaPitch) > VERTICAL_FOV_DEG * 0.5f) {
            return null
        }

        val halfH = Math.toRadians((HORIZONTAL_FOV_DEG * 0.5).toDouble())
        val halfV = Math.toRadians((VERTICAL_FOV_DEG * 0.5).toDouble())
        val focalX = (screenWidth * 0.5f) / tan(halfH).toFloat()
        val focalY = (screenHeight * 0.5f) / tan(halfV).toFloat()

        val screenX = screenWidth * 0.5f + tan(Math.toRadians(deltaAzimuth.toDouble())).toFloat() * focalX
        val screenY = screenHeight * 0.5f - tan(Math.toRadians(deltaPitch.toDouble())).toFloat() * focalY

        // Depth scaling from real GPS meter distance (6m close .. 85m far)
        val normDist = (drone.distanceMeters / GameUiState.MAX_SPAWN_DISTANCE_M).coerceIn(0.10f, 1.15f)
        val baseSizePx = (screenWidth * 0.145f) * drone.type.visualScale
        val radiusPx = (baseSizePx / (0.38f + normDist * 1.15f)).coerceIn(26f, screenWidth * 0.30f)

        val lockMarginPx = (radiusPx * drone.type.hitRadiusMultiplier + screenWidth * 0.068f)
        val distFromCenter = hypot(screenX - screenWidth * 0.5f, screenY - screenHeight * 0.5f)
        val isLocked = distFromCenter <= lockMarginPx

        return ProjectedDrone(
            drone = drone,
            screenX = screenX,
            screenY = screenY,
            radiusPx = radiusPx,
            deltaAzimuthDeg = deltaAzimuth,
            deltaPitchDeg = deltaPitch,
            isLocked = isLocked,
        )
    }

    /**
     * Projects an anchored GPS Spawn Portal onto the CameraX screen using strict FOV culling.
     */
    fun projectAnchor(
        anchor: SpawnAnchor,
        cameraAzimuthDeg: Float,
        cameraPitchDeg: Float,
        screenWidth: Float,
        screenHeight: Float,
    ): ProjectedAnchor? {
        if (screenWidth <= 1f || screenHeight <= 1f) return null

        val deltaAzimuth = OrientationTracker.normalizeAngleSigned(anchor.bearingDeg - cameraAzimuthDeg)
        val deltaPitch = anchor.elevationDeg - cameraPitchDeg

        if (abs(deltaAzimuth) > HORIZONTAL_FOV_DEG * 0.5f || abs(deltaPitch) > VERTICAL_FOV_DEG * 0.5f) {
            return null
        }

        val halfH = Math.toRadians((HORIZONTAL_FOV_DEG * 0.5).toDouble())
        val halfV = Math.toRadians((VERTICAL_FOV_DEG * 0.5).toDouble())
        val focalX = (screenWidth * 0.5f) / tan(halfH).toFloat()
        val focalY = (screenHeight * 0.5f) / tan(halfV).toFloat()

        val screenX = screenWidth * 0.5f + tan(Math.toRadians(deltaAzimuth.toDouble())).toFloat() * focalX
        val screenY = screenHeight * 0.5f - tan(Math.toRadians(deltaPitch.toDouble())).toFloat() * focalY
        val normDist = (anchor.distanceMeters / GameUiState.MAX_SPAWN_DISTANCE_M).coerceIn(0.2f, 1.1f)
        val radiusPx = (screenWidth * 0.11f / (0.65f + normDist * 0.7f)).coerceIn(28f, 64f)

        return ProjectedAnchor(
            anchor = anchor,
            screenX = screenX,
            screenY = screenY,
            radiusPx = radiusPx,
        )
    }

    /**
     * Converts a tap inside the live camera view (when Deploy Mode is explicitly active)
     * into real-world compass bearing (0..360°) and elevation angle.
     */
    fun screenToBearingAndElevation(
        screenX: Float,
        screenY: Float,
        cameraAzimuthDeg: Float,
        cameraPitchDeg: Float,
        screenWidth: Float,
        screenHeight: Float,
    ): Pair<Float, Float> {
        if (screenWidth <= 1f || screenHeight <= 1f) return cameraAzimuthDeg to cameraPitchDeg

        val halfH = Math.toRadians((HORIZONTAL_FOV_DEG * 0.5).toDouble())
        val halfV = Math.toRadians((VERTICAL_FOV_DEG * 0.5).toDouble())
        val focalX = (screenWidth * 0.5f) / tan(halfH).toFloat()
        val focalY = (screenHeight * 0.5f) / tan(halfV).toFloat()

        val dx = screenX - screenWidth * 0.5f
        val dy = screenHeight * 0.5f - screenY

        val deltaAz = Math.toDegrees(kotlin.math.atan((dx / focalX).toDouble())).toFloat()
        val deltaPitch = Math.toDegrees(kotlin.math.atan((dy / focalY).toDouble())).toFloat()

        val bearing = OrientationTracker.normalizeAzimuth360(cameraAzimuthDeg + deltaAz)
        val elevation = (cameraPitchDeg + deltaPitch).coerceIn(-24f, 30f)
        return bearing to elevation
    }

    fun isInsideCrosshair(
        screenX: Float,
        screenY: Float,
        radiusPx: Float,
        screenWidth: Float,
        screenHeight: Float,
        hitMultiplier: Float = 1.15f,
    ): Boolean {
        val margin = radiusPx * hitMultiplier + screenWidth * 0.068f
        return hypot(screenX - screenWidth * 0.5f, screenY - screenHeight * 0.5f) <= margin
    }

    fun computeWaveDroneCount(wave: Int, frontierLevel: Int = 1): Int =
        (3 + wave * 2 + (frontierLevel - 1) * 3).coerceAtMost(32)

    fun computeWaveSpeedScale(wave: Int): Float =
        (1f + (wave - 1) * 0.11f).coerceAtMost(2.25f)
}
