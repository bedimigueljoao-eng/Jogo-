package com.example.game

import com.example.sensor.OrientationTracker
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.hypot
import kotlin.math.tan

object GameMath {

    const val HORIZONTAL_FOV_DEG = 58f

    /**
     * Projects a 3D spherical drone/warrior coordinate into 2D screen pixels relative to the
     * player's current look direction (yawDeg, pitchDeg). Returns null if behind the camera plane.
     */
    fun projectDrone(
        drone: Drone,
        playerYawDeg: Float,
        playerPitchDeg: Float,
        screenWidth: Float,
        screenHeight: Float,
        bobOffsetDeg: Float,
    ): ProjectedDrone? {
        if (screenWidth <= 1f || screenHeight <= 1f) return null

        val relYaw = OrientationTracker.wrapAngleDeg(drone.yawDeg - playerYawDeg)
        val relPitch = (drone.pitchDeg + bobOffsetDeg) - playerPitchDeg

        // Cull units outside the front hemisphere or way off-screen
        if (abs(relYaw) > 68f || abs(relPitch) > 65f) return null

        val halfH = Math.toRadians((HORIZONTAL_FOV_DEG * 0.5).toDouble())
        val focalLengthPx = (screenWidth * 0.5f) / tan(halfH).toFloat()

        val yawRad = Math.toRadians(relYaw.toDouble())
        val pitchRad = Math.toRadians(relPitch.toDouble())

        val screenX = screenWidth * 0.5f + (tan(yawRad).toFloat() * focalLengthPx)
        val screenY = screenHeight * 0.5f - (tan(pitchRad).toFloat() * focalLengthPx)

        // Depth scaling: closer targets appear larger inside the room
        val clampedDist = drone.distance.coerceIn(0.22f, 1.05f)
        val baseSizePx = (screenWidth * 0.145f) * drone.type.visualScale
        val radiusPx = (baseSizePx / (0.38f + clampedDist * 1.15f)).coerceIn(26f, screenWidth * 0.30f)

        val lockMarginPx = (radiusPx * drone.type.hitRadiusMultiplier + screenWidth * 0.068f)
        val distFromCenter = hypot(screenX - screenWidth * 0.5f, screenY - screenHeight * 0.5f)
        val isLocked = distFromCenter <= lockMarginPx

        return ProjectedDrone(
            drone = drone,
            screenX = screenX,
            screenY = screenY,
            radiusPx = radiusPx,
            relativeYawDeg = relYaw,
            relativePitchDeg = relPitch,
            isLocked = isLocked,
        )
    }

    /**
     * Projects an anchored real-space Frontier Spawn Portal into 2D screen coordinates.
     */
    fun projectAnchor(
        anchor: SpawnAnchor,
        playerYawDeg: Float,
        playerPitchDeg: Float,
        screenWidth: Float,
        screenHeight: Float,
    ): ProjectedAnchor? {
        if (screenWidth <= 1f || screenHeight <= 1f) return null

        val relYaw = OrientationTracker.wrapAngleDeg(anchor.yawDeg - playerYawDeg)
        val relPitch = anchor.pitchDeg - playerPitchDeg
        if (abs(relYaw) > 70f || abs(relPitch) > 65f) return null

        val halfH = Math.toRadians((HORIZONTAL_FOV_DEG * 0.5).toDouble())
        val focalLengthPx = (screenWidth * 0.5f) / tan(halfH).toFloat()

        val screenX = screenWidth * 0.5f + (tan(Math.toRadians(relYaw.toDouble())).toFloat() * focalLengthPx)
        val screenY = screenHeight * 0.5f - (tan(Math.toRadians(relPitch.toDouble())).toFloat() * focalLengthPx)
        val radiusPx = (screenWidth * 0.11f).coerceIn(34f, 64f)

        return ProjectedAnchor(
            anchor = anchor,
            screenX = screenX,
            screenY = screenY,
            radiusPx = radiusPx,
        )
    }

    /**
     * Converts a tap position (screenX, screenY) on the live camera view back into 3D spherical
     * world angles (yawDeg, pitchDeg) so players can place portals/drones/bandits right where they tap.
     */
    fun screenToWorldAngles(
        screenX: Float,
        screenY: Float,
        playerYawDeg: Float,
        playerPitchDeg: Float,
        screenWidth: Float,
        screenHeight: Float,
    ): Pair<Float, Float> {
        if (screenWidth <= 1f || screenHeight <= 1f) return playerYawDeg to playerPitchDeg

        val halfH = Math.toRadians((HORIZONTAL_FOV_DEG * 0.5).toDouble())
        val focalLengthPx = (screenWidth * 0.5f) / tan(halfH).toFloat()

        val dx = screenX - screenWidth * 0.5f
        val dy = screenHeight * 0.5f - screenY

        val relYawDeg = Math.toDegrees(atan((dx / focalLengthPx).toDouble())).toFloat()
        val relPitchDeg = Math.toDegrees(atan((dy / focalLengthPx).toDouble())).toFloat()

        val worldYaw = OrientationTracker.wrapAngleDeg(playerYawDeg + relYawDeg)
        val worldPitch = (playerPitchDeg + relPitchDeg).coerceIn(-24f, 30f)
        return worldYaw to worldPitch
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
