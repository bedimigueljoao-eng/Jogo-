package com.example

import com.example.game.Drone
import com.example.game.DroneType
import com.example.game.GameMath
import com.example.location.GpsLocationTracker
import com.example.sensor.OrientationTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameMathTest {

    @Test
    fun normalizeAngles_wrapsProperlyAcrossCompassSeam() {
        assertEquals(0f, OrientationTracker.normalizeAzimuth360(360f), 0.001f)
        assertEquals(350f, OrientationTracker.normalizeAzimuth360(-10f), 0.001f)
        assertEquals(-20f, OrientationTracker.normalizeAngleSigned(350f - 10f), 0.001f)
        assertEquals(20f, OrientationTracker.normalizeAngleSigned(10f - 350f), 0.001f)
    }

    @Test
    fun projectDrone_alignedWithCameraBearingProjectsToCenterAndLocks() {
        val drone = Drone(
            id = 1L,
            type = DroneType.SCOUT,
            latitude = 38.7225,
            longitude = -9.1393,
            elevationDeg = 0f,
            bearingDeg = 120f,
            distanceMeters = 32f,
            hp = 1,
            maxHp = 1,
            orbitDir = 1f,
            bobPhase = 0f,
            rotorAngle = 0f,
            shootTimer = 5f,
        )
        val projected = GameMath.projectDrone(
            drone = drone,
            cameraAzimuthDeg = 120f,
            cameraPitchDeg = 0f,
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
    fun projectDrone_outsideFovIsCulledStrictly() {
        val drone = Drone(
            id = 2L,
            type = DroneType.HEAVY,
            latitude = 38.7225,
            longitude = -9.1393,
            elevationDeg = 0f,
            bearingDeg = 45f, // 45° away > 30° half-horizontal FOV
            distanceMeters = 40f,
            hp = 3,
            maxHp = 3,
            orbitDir = -1f,
            bobPhase = 0f,
            rotorAngle = 0f,
            shootTimer = 5f,
        )
        val projected = GameMath.projectDrone(
            drone = drone,
            cameraAzimuthDeg = 0f,
            cameraPitchDeg = 0f,
            screenWidth = 1080f,
            screenHeight = 2400f,
            bobOffsetDeg = 0f,
        )
        assertNull(projected)
    }

    @Test
    fun offsetLatLon_createsCoordinateWithinExpectedRange() {
        val (lat, lon) = GpsLocationTracker.offsetLatLon(
            originLat = 38.7223,
            originLon = -9.1393,
            bearingDeg = 90.0,
            distanceMeters = 50.0,
        )
        assertEquals(38.7223, lat, 0.0001)
        assertTrue(lon > -9.1393)
    }

    @Test
    fun screenToBearingAndElevation_centerMatchesCameraHeading() {
        val (bearing, elevation) = GameMath.screenToBearingAndElevation(
            screenX = 540f,
            screenY = 1200f,
            cameraAzimuthDeg = 35f,
            cameraPitchDeg = -6f,
            screenWidth = 1080f,
            screenHeight = 2400f,
        )
        assertEquals(35f, bearing, 0.1f)
        assertEquals(-6f, elevation, 0.1f)
        assertTrue(DroneType.BANDIT.isGroundUnit)
        assertTrue(DroneType.WARRIOR.isGroundUnit)
        assertFalse(GameMath.isInsideCrosshair(50f, 50f, 30f, 1080f, 2400f))
    }
}
