package com.example.game

import com.example.sensor.OrientationTracker
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Cardinal/diagonal sector metadata used to distribute enemies across the full 360° around the player.
 */
data class SectorSlot(
    val sectorName: String,
    val baseAngleDeg: Float, // 0° = Front, +90° = Right, 180° = Back, -90° = Left
    val baseDistanceMeters: Float,
)

/**
 * Result of placing an enemy in real AR world space using polar coordinates relative to the player's
 * initial position and camera heading.
 */
data class SpatialSpawnPoint(
    val sectorName: String,
    val angleFromFrontDeg: Float,
    val distanceMeters: Float,
    val worldX: Float,
    val worldY: Float,
    val worldZ: Float,
    val initialYawDeg: Float,
)

/**
 * Per-frame camera-relative visibility evaluation for a world-anchored 3D enemy.
 */
data class FovEvaluation(
    val relAzimuthDeg: Float,   // Positive = enemy is to the right (clockwise)
    val relPitchDeg: Float,     // Positive = enemy is above camera aim
    val distanceMeters: Float,  // True 3D distance from camera
    val isInFront: Boolean,
    val isInCameraFov: Boolean,
    val directionTagPt: String,
)

/**
 * Single source of truth for 360° polar ↔ ARCore/SceneView right-handed Y-up world coordinates.
 *
 * Axis convention (ARCore & SceneView / Filament):
 *   +Y = World Up
 *   Camera default forward = -Z -> (0, 0, -1)
 *   Camera default right   = +X -> (1, 0, 0)
 *
 * For any normalized horizontal forward vector hFwd = (hFwdX, 0, hFwdZ):
 *   hRight = hFwd × +Y = (-hFwdZ, 0, hFwdX)
 *
 * Polar angle convention:
 *     0° = Front (+hFwd)
 *   +90° = Right (+hRight)
 *   180° = Back  (-hFwd)
 *   -90° = Left  (-hRight)
 */
object SpatialRing360 {

    const val DEFAULT_HORIZONTAL_FOV_DEG = 60f
    const val DEFAULT_VERTICAL_FOV_DEG = 72f
    const val MIN_SAFE_SPAWN_DISTANCE_M = 2.2f

    /**
     * Ordered so the first 4 enemies always populate all 4 cardinal directions (Front, Right, Back, Left),
     * and enemies 5–8 populate all 4 diagonals across a true 360° perimeter.
     */
    val canonicalSectors: List<SectorSlot> = listOf(
        SectorSlot("FRENTE", 0f, 3.0f),
        SectorSlot("DIREITA", 90f, 5.0f),
        SectorSlot("ATRÁS", 180f, 4.0f),
        SectorSlot("ESQUERDA", -90f, 6.0f),
        SectorSlot("FRENTE-DIR", 45f, 5.5f),
        SectorSlot("ATRÁS-ESQ", -135f, 7.0f),
        SectorSlot("ATRÁS-DIR", 135f, 4.5f),
        SectorSlot("FRENTE-ESQ", -45f, 6.5f),
    )

    /**
     * Computes a right-handed normalized horizontal forward/right basis from any camera forward vector.
     * Returns Pair(Pair(hFwdX, hFwdZ), Pair(hRightX, hRightZ)).
     */
    fun horizontalBasis(rawFwdX: Float, rawFwdZ: Float): Pair<Pair<Float, Float>, Pair<Float, Float>> {
        val len = sqrt(rawFwdX * rawFwdX + rawFwdZ * rawFwdZ)
        val hFwdX: Float
        val hFwdZ: Float
        if (len < 0.001f) {
            // Standard OpenGL/ARCore forward fallback when looking straight up/down
            hFwdX = 0f
            hFwdZ = -1f
        } else {
            hFwdX = rawFwdX / len
            hFwdZ = rawFwdZ / len
        }
        // Right-handed Y-up: hFwd × (0, 1, 0) = (-hFwdZ, 0, hFwdX)
        val hRightX = -hFwdZ
        val hRightZ = hFwdX
        return (hFwdX to hFwdZ) to (hRightX to hRightZ)
    }

    /**
     * Converts polar coordinates (angleDeg relative to front, distanceMeters) to AR world XZ coordinates.
     */
    fun polarToWorldXZ(
        originX: Float,
        originZ: Float,
        forwardX: Float,
        forwardZ: Float,
        angleFromFrontDeg: Float,
        distanceMeters: Float,
    ): Pair<Float, Float> {
        val (fwd, right) = horizontalBasis(forwardX, forwardZ)
        val rad = Math.toRadians(angleFromFrontDeg.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        val dist = distanceMeters.coerceAtLeast(MIN_SAFE_SPAWN_DISTANCE_M)
        val worldX = originX + (fwd.first * c + right.first * s) * dist
        val worldZ = originZ + (fwd.second * c + right.second * s) * dist
        return worldX to worldZ
    }

    /**
     * Generates `count` evenly distributed 360° spawn points anchored around the player's initial
     * camera position and heading. Each enemy gets its own distinct compass sector.
     */
    fun generateDistribution(
        originX: Float,
        originZ: Float,
        floorY: Float,
        forwardX: Float,
        forwardZ: Float,
        count: Int,
        angleJitterDeg: Float = 8f,
        distanceJitterMeters: Float = 0.25f,
        random: Random? = Random.Default,
    ): List<SpatialSpawnPoint> {
        if (count <= 0) return emptyList()
        val out = ArrayList<SpatialSpawnPoint>(count)

        for (i in 0 until count) {
            val slot = if (i < canonicalSectors.size) {
                canonicalSectors[i]
            } else {
                // Extra enemies beyond 8 subdivide the circle evenly
                val extraAngle = OrientationTracker.normalizeAngleSigned(
                    (i.toFloat() / count.toFloat()) * 360f
                )
                SectorSlot("SETOR-${i + 1}", extraAngle, 4.0f + (i % 4) * 1.1f)
            }

            val jitterA = if (random != null && angleJitterDeg > 0f) {
                (random.nextFloat() * 2f - 1f) * angleJitterDeg
            } else 0f
            val jitterD = if (random != null && distanceJitterMeters > 0f) {
                (random.nextFloat() * 2f - 1f) * distanceJitterMeters
            } else 0f

            val finalAngle = OrientationTracker.normalizeAngleSigned(slot.baseAngleDeg + jitterA)
            val finalDist = (slot.baseDistanceMeters + jitterD).coerceAtLeast(MIN_SAFE_SPAWN_DISTANCE_M)
            val (wx, wz) = polarToWorldXZ(
                originX = originX,
                originZ = originZ,
                forwardX = forwardX,
                forwardZ = forwardZ,
                angleFromFrontDeg = finalAngle,
                distanceMeters = finalDist,
            )
            val yawToPlayer = Math.toDegrees(
                atan2((originX - wx).toDouble(), (originZ - wz).toDouble())
            ).toFloat()

            out.add(
                SpatialSpawnPoint(
                    sectorName = slot.sectorName,
                    angleFromFrontDeg = finalAngle,
                    distanceMeters = finalDist,
                    worldX = wx,
                    worldY = floorY,
                    worldZ = wz,
                    initialYawDeg = yawToPlayer,
                )
            )
        }
        return out
    }

    /**
     * Evaluates whether a world-space enemy is inside the camera's real field of view.
     */
    fun evaluateVisibility(
        camX: Float,
        camY: Float,
        camZ: Float,
        fwdX: Float,
        fwdY: Float,
        fwdZ: Float,
        targetX: Float,
        targetY: Float,
        targetZ: Float,
        horizontalFovDeg: Float = DEFAULT_HORIZONTAL_FOV_DEG,
        verticalFovDeg: Float = DEFAULT_VERTICAL_FOV_DEG,
    ): FovEvaluation {
        val dx = targetX - camX
        val dy = targetY - camY
        val dz = targetZ - camZ
        val dist3D = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.01f)

        val fwdLen = sqrt(fwdX * fwdX + fwdY * fwdY + fwdZ * fwdZ).coerceAtLeast(0.001f)
        val nFwdX = fwdX / fwdLen
        val nFwdY = fwdY / fwdLen
        val nFwdZ = fwdZ / fwdLen

        val (hFwd, hRight) = horizontalBasis(nFwdX, nFwdZ)
        val hFwdDot = dx * hFwd.first + dz * hFwd.second
        val hRightDot = dx * hRight.first + dz * hRight.second
        val relAzDeg = OrientationTracker.normalizeAngleSigned(
            Math.toDegrees(atan2(hRightDot.toDouble(), hFwdDot.toDouble())).toFloat()
        )

        val camH = sqrt(nFwdX * nFwdX + nFwdZ * nFwdZ).coerceAtLeast(0.001f)
        val camPitchDeg = Math.toDegrees(atan2(nFwdY.toDouble(), camH.toDouble())).toFloat()
        val targetH = sqrt(dx * dx + dz * dz).coerceAtLeast(0.001f)
        val targetPitchDeg = Math.toDegrees(atan2(dy.toDouble(), targetH.toDouble())).toFloat()
        val relPitchDeg = targetPitchDeg - camPitchDeg

        val forwardDot3D = dx * nFwdX + dy * nFwdY + dz * nFwdZ
        val isInFront = forwardDot3D > 0.1f
        val isInFov = isInFront &&
            abs(relAzDeg) <= horizontalFovDeg * 0.5f &&
            abs(relPitchDeg) <= verticalFovDeg * 0.5f

        val dirTag = when {
            abs(relAzDeg) <= 22.5f -> "FRENTE"
            relAzDeg in 22.5f..67.5f -> "F-DIR"
            relAzDeg in 67.5f..112.5f -> "DIR"
            relAzDeg in 112.5f..157.5f -> "T-DIR"
            relAzDeg in -67.5f..-22.5f -> "F-ESQ"
            relAzDeg in -112.5f..-67.5f -> "ESQ"
            relAzDeg in -157.5f..-112.5f -> "T-ESQ"
            else -> "TRÁS"
        }

        return FovEvaluation(
            relAzimuthDeg = relAzDeg,
            relPitchDeg = relPitchDeg,
            distanceMeters = dist3D,
            isInFront = isInFront,
            isInCameraFov = isInFov,
            directionTagPt = dirTag,
        )
    }
}
