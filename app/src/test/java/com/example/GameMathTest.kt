package com.example

import com.example.game.Drone
import com.example.game.DroneType
import com.example.game.GameMath
import com.example.sensor.OrientationTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameMathTest {

    @Test
    fun wrapAngleDeg_normalizesAcrossBoundaries() {
        assertEquals(0f, OrientationTracker.wrapAngleDeg(360f), 0.001f)
        assertEquals(-170f, OrientationTracker.wrapAngleDeg(190f), 0.001f)
        assertEquals(170f, OrientationTracker.wrapAngleDeg(-190f), 0.001f)
        assertEquals(45f, OrientationTracker.wrapAngleDeg(45f), 0.001f)
    }

    @Test
    fun projectDrone_directlyAheadProjectsToCenterAndLocks() {
        val drone = Drone(
            id = 1L,
            type = DroneType.SCOUT,
            yawDeg = 10f,
            pitchDeg = 0f,
            distance = 0.6f,
            hp = 1,
            maxHp = 1,
            orbitDir = 1f,
            bobPhase = 0f,
            rotorAngle = 0f,
            shootTimer = 5f,
        )
        val projected = GameMath.projectDrone(
            drone = drone,
            playerYawDeg = 10f,
            playerPitchDeg = 0f,
            screenWidth = 1080f,
            screenHeight = 2400f,
            bobOffsetDeg = 0f,
        )
        assertNotNull(projected)
        assertEquals(540f, projected!!.screenX, 1f)
        assertEquals(1200f, projected.screenY, 1f)
        assertTrue(projected.isLocked)
    }

    @Test
    fun projectDrone_behindCameraIsCulled() {
        val drone = Drone(
            id = 2L,
            type = DroneType.HEAVY,
            yawDeg = 180f,
            pitchDeg = 0f,
            distance = 0.5f,
            hp = 3,
            maxHp = 3,
            orbitDir = -1f,
            bobPhase = 0f,
            rotorAngle = 0f,
            shootTimer = 5f,
        )
        val projected = GameMath.projectDrone(
            drone = drone,
            playerYawDeg = 0f,
            playerPitchDeg = 0f,
            screenWidth = 1080f,
            screenHeight = 2400f,
            bobOffsetDeg = 0f,
        )
        assertNull(projected)
    }

    @Test
    fun waveScaling_increasesCountAndSpeed() {
        assertTrue(GameMath.computeWaveDroneCount(2, frontierLevel = 1) > GameMath.computeWaveDroneCount(1, frontierLevel = 1))
        assertTrue(GameMath.computeWaveDroneCount(1, frontierLevel = 3) > GameMath.computeWaveDroneCount(1, frontierLevel = 1))
        assertTrue(GameMath.computeWaveSpeedScale(3) > GameMath.computeWaveSpeedScale(1))
        assertFalse(GameMath.isInsideCrosshair(50f, 50f, 30f, 1080f, 2400f))
    }

    @Test
    fun screenToWorldAngles_centerMatchesPlayerLookDirection() {
        val (yaw, pitch) = GameMath.screenToWorldAngles(
            screenX = 540f,
            screenY = 1200f,
            playerYawDeg = 35f,
            playerPitchDeg = -6f,
            screenWidth = 1080f,
            screenHeight = 2400f,
        )
        assertEquals(35f, yaw, 0.1f)
        assertEquals(-6f, pitch, 0.1f)
        assertTrue(DroneType.BANDIT.isGroundUnit)
        assertTrue(DroneType.WARRIOR.isGroundUnit)
    }
}
