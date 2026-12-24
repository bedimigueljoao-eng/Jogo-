package com.example

import com.example.game.DroneType
import com.example.game.EnemyAiAgent
import com.example.game.EnemyAiState
import com.example.game.SpatialRing360
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Mandatory functional test for full 360° ARCore/SceneView spatial enemy distribution.
 * Verifies polar-to-world conversion, fixed anchors across 360° camera rotation,
 * real FOV entry/exit, off-screen persistence, and FOV-gated enemy AI stability.
 */
class Spatial360Test {

    @Test
    fun full360RotationRevealsAllSixEnemiesAtTheirOriginalDirectionsWithoutMoving() {
        val originX = 0f
        val originY = 1.35f
        val originZ = 0f
        val floorY = 0f

        // ARCore default forward is -Z
        val spawnPoints = SpatialRing360.generateDistribution(
            originX = originX,
            originZ = originZ,
            floorY = floorY,
            forwardX = 0f,
            forwardZ = -1f,
            count = 6,
            angleJitterDeg = 0f,
            distanceJitterMeters = 0f,
            random = null,
        )
        assertEquals(6, spawnPoints.size)

        // Create live AI agents at each anchored world position
        val agents = spawnPoints.mapIndexed { idx, pt ->
            EnemyAiAgent(
                id = (idx + 1).toLong(),
                type = EnemyAiAgent.chooseEnemyType(wave = 1, index = idx),
                worldX = pt.worldX,
                floorY = pt.worldY,
                worldZ = pt.worldZ,
                facingYawDeg = pt.initialYawDeg,
                initialState = EnemyAiState.IDLE,
            )
        }

        // Verify enemies span all 4 cardinal directions (Front, Right, Back, Left)
        val hasFront = spawnPoints.any { abs(it.angleFromFrontDeg) < 20f }
        val hasRight = spawnPoints.any { it.angleFromFrontDeg in 70f..110f }
        val hasBack = spawnPoints.any { abs(it.angleFromFrontDeg) > 160f }
        val hasLeft = spawnPoints.any { it.angleFromFrontDeg in -110f..-70f }
        assertTrue("Must have enemy in FRONT", hasFront)
        assertTrue("Must have enemy on RIGHT", hasRight)
        assertTrue("Must have enemy in BACK", hasBack)
        assertTrue("Must have enemy on LEFT", hasLeft)

        // Record original world positions and angles
        val recordedPositions = agents.map { Triple(it.worldX, it.floorY, it.worldZ) }
        val foundAtAngle = mutableMapOf<Long, Float>()
        val seenOffScreen = mutableSetOf<Long>()

        // Simulate rotating the camera a full 360° clockwise (0° = -Z/North, 90° = +X/East, 180° = +Z/South, 270° = -X/West)
        for (yawDeg in 0 until 360) {
            val rad = Math.toRadians(yawDeg.toDouble())
            val fwdX = sin(rad).toFloat()
            val fwdZ = -cos(rad).toFloat()

            for (agent in agents) {
                val vis = SpatialRing360.evaluateVisibility(
                    camX = originX,
                    camY = originY,
                    camZ = originZ,
                    fwdX = fwdX,
                    fwdY = 0f,
                    fwdZ = fwdZ,
                    targetX = agent.worldX,
                    targetY = agent.floorY + 1.0f,
                    targetZ = agent.worldZ,
                )

                if (vis.isInCameraFov) {
                    // Record angle where enemy is most centered in view
                    val prevBest = foundAtAngle[agent.id]
                    if (prevBest == null || abs(vis.relAzimuthDeg) < 1.0f) {
                        foundAtAngle[agent.id] = yawDeg.toFloat()
                    }
                } else {
                    seenOffScreen.add(agent.id)
                }

                // Confirm enemy remains alive and anchored at its exact original position during rotation
                assertTrue("Enemy ${agent.id} must remain alive while off-screen", agent.isAlive)
            }
        }

        // 1. Every single enemy MUST be discoverable by rotating 360°
        assertEquals("All 6 enemies must be seen during 360° sweep", 6, foundAtAngle.size)

        // 2. Every single enemy MUST also exit FOV when looking elsewhere (not stuck to screen!)
        assertEquals("All 6 enemies must leave FOV when turning away", 6, seenOffScreen.size)

        // 3. Verify each enemy appeared at its expected compass direction angle
        agents.forEachIndexed { idx, agent ->
            val expectedHeading = ((spawnPoints[idx].angleFromFrontDeg % 360f) + 360f) % 360f
            val actualHeading = foundAtAngle[agent.id]!!
            val diff = EnemyAiAgent.angleSeparationDeg(expectedHeading, actualHeading)
            assertTrue(
                "Enemy ${spawnPoints[idx].sectorName} expected at $expectedHeading° but found at $actualHeading°",
                diff <= 2.0f,
            )
        }

        // 4. Verify ZERO position drift occurred during the full 360° rotation
        agents.forEachIndexed { idx, agent ->
            val (ox, oy, oz) = recordedPositions[idx]
            assertEquals(ox, agent.worldX, 0.0001f)
            assertEquals(oy, agent.floorY, 0.0001f)
            assertEquals(oz, agent.worldZ, 0.0001f)
        }
    }

    @Test
    fun polarToWorldSupportsNonZeroOriginAndRotatedInitialHeading() {
        // Player standing at (4, -2) looking East (+X)
        val (rightX, rightZ) = SpatialRing360.polarToWorldXZ(
            originX = 4f,
            originZ = -2f,
            forwardX = 1f,
            forwardZ = 0f,
            angleFromFrontDeg = 90f,
            distanceMeters = 5f,
        )
        // Right of East (+X) in right-handed Y-up is South (+Z)
        assertEquals(4f, rightX, 0.01f)
        assertEquals(3f, rightZ, 0.01f)

        // Front of East (+X) is (+X)
        val (frontX, frontZ) = SpatialRing360.polarToWorldXZ(
            originX = 4f,
            originZ = -2f,
            forwardX = 1f,
            forwardZ = 0f,
            angleFromFrontDeg = 0f,
            distanceMeters = 3f,
        )
        assertEquals(7f, frontX, 0.01f)
        assertEquals(-2f, frontZ, 0.01f)

        // Left of East (+X) is North (-Z)
        val (leftX, leftZ) = SpatialRing360.polarToWorldXZ(
            originX = 4f,
            originZ = -2f,
            forwardX = 1f,
            forwardZ = 0f,
            angleFromFrontDeg = -90f,
            distanceMeters = 6f,
        )
        assertEquals(4f, leftX, 0.01f)
        assertEquals(-8f, leftZ, 0.01f)
    }

    @Test
    fun unalertedOffScreenEnemyStaysAnchoredInItsSectorUntilPlayerLooksAtIt() {
        // Zombie placed 4m behind the player
        val behindZombie = EnemyAiAgent(
            id = 99L,
            type = DroneType.ZOMBIE,
            worldX = 0f,
            floorY = 0f,
            worldZ = 4.0f,
            initialState = EnemyAiState.PATROL,
        )

        // Simulate 4 full seconds while the player looks forward (enemy is NOT in FOV)
        repeat(80) {
            behindZombie.tick(
                dt = 0.05f,
                playerX = 0f,
                playerZ = 0f,
                allowCombatAttacks = true,
                isInPlayerFov = false,
            )
        }

        // Enemy must NOT have aggroed or sprinted to the player's front!
        assertFalse("Off-screen unalerted enemy must not alert immediately", behindZombie.wasAlerted)
        assertTrue(
            "Enemy must stay near its anchor at +Z=4.0m (was z=${behindZombie.worldZ})",
            behindZombie.worldZ > 3.1f,
        )
        val anchorDrift = sqrt(
            (behindZombie.worldX - behindZombie.anchorOriginX) * (behindZombie.worldX - behindZombie.anchorOriginX) +
                (behindZombie.worldZ - behindZombie.anchorOriginZ) * (behindZombie.worldZ - behindZombie.anchorOriginZ)
        )
        assertTrue("Patrol drift $anchorDrift must stay small around anchor", anchorDrift <= 0.7f)

        // Once the player turns around and spots it inside FOV, it detects and engages!
        val detectRes = behindZombie.tick(
            dt = 0.05f,
            playerX = 0f,
            playerZ = 0f,
            allowCombatAttacks = true,
            isInPlayerFov = true,
        )
        assertTrue("Enemy must detect player when entering camera FOV", detectRes.didDetectPlayer)
        assertEquals(EnemyAiState.DETECT, behindZombie.state)
    }
}
