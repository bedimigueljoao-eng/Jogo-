package com.example

import com.example.game.DroneType
import com.example.game.EnemyAiAgent
import com.example.game.EnemyAiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class EnemyAiTest {

    @Test
    fun patrolDetectsChasesAndAttacksPlayer() {
        val agent = EnemyAiAgent(
            id = 1L,
            type = DroneType.ZOMBIE,
            worldX = 0f,
            floorY = -1.35f,
            worldZ = -5.0f,
            initialState = EnemyAiState.PATROL,
        )

        // Patrol tick detects player inside 11.5m range
        val detectRes = agent.tick(dt = 0.05f, playerX = 0f, playerZ = 0f, allowCombatAttacks = true)
        assertTrue(detectRes.didDetectPlayer)
        assertEquals(EnemyAiState.DETECT, agent.state)

        // After detect delay, transitions to CHASE
        repeat(15) {
            agent.tick(dt = 0.05f, playerX = 0f, playerZ = 0f, allowCombatAttacks = true)
        }
        assertEquals(EnemyAiState.CHASE, agent.state)

        // Continues advancing until within attack range and triggers attack
        var attacked = false
        repeat(100) {
            val r = agent.tick(dt = 0.05f, playerX = 0f, playerZ = 0f, allowCombatAttacks = true)
            if (r.didAttackPlayer) {
                attacked = true
                assertEquals(DroneType.ZOMBIE.damage, r.attackDamage)
            }
        }
        assertTrue("Enemy should close distance and attack player", attacked)
        assertEquals(EnemyAiState.ATTACK, agent.state)

        // Verify minimum clearance prevents clipping inside player camera
        val dist = sqrt(agent.worldX * agent.worldX + agent.worldZ * agent.worldZ)
        assertTrue("Enemy distance $dist must respect clearance", dist >= EnemyAiAgent.MIN_PLAYER_CLEARANCE_M - 0.01f)
    }

    @Test
    fun damageTriggersRecoilAndLethalHitTransitionsToDeadThenDespawn() {
        val lion = EnemyAiAgent(
            id = 2L,
            type = DroneType.LION,
            worldX = 0f,
            floorY = -1.35f,
            worldZ = -3.0f,
            initialState = EnemyAiState.CHASE,
        )

        // Non-lethal hit
        val killed1 = lion.applyDamage(amount = 1, fromX = 0f, fromZ = 0f)
        assertFalse(killed1)
        assertEquals(EnemyAiState.DAMAGE, lion.state)
        assertEquals(DroneType.LION.maxHp - 1, lion.hp)
        assertTrue("Lion should be knocked back away from player", lion.worldZ < -3.0f)

        // Lethal damage
        val killedFinal = lion.applyDamage(amount = 10, fromX = 0f, fromZ = 0f)
        assertTrue(killedFinal)
        assertEquals(EnemyAiState.DEAD, lion.state)
        assertFalse(lion.isAlive)

        // Collapse progresses and eventually becomes ready to despawn
        var despawned = false
        repeat(60) {
            val res = lion.tick(dt = 0.05f, playerX = 0f, playerZ = 0f, allowCombatAttacks = true)
            if (res.isReadyToDespawn) despawned = true
        }
        assertTrue("Dead enemy must become ready to despawn after collapse", despawned)
        assertEquals(1f, lion.deathProgress, 0.01f)
    }

    @Test
    fun spawnTierDistancesMatchShortMediumLongRings() {
        repeat(10) {
            val shortDist = EnemyAiAgent.spawnTierDistanceMeters(0)
            val medDist = EnemyAiAgent.spawnTierDistanceMeters(1)
            val longDist = EnemyAiAgent.spawnTierDistanceMeters(2)
            assertTrue("Short tier $shortDist out of range", shortDist in 2.0f..2.8f)
            assertTrue("Medium tier $medDist out of range", medDist in 4.6f..5.4f)
            assertTrue("Long tier $longDist out of range", longDist in 9.1f..9.9f)
        }
    }

    @Test
    fun chooseEnemyTypeIncludesZombiesAndLionsInWaveOne() {
        val waveOne = (0..5).map { EnemyAiAgent.chooseEnemyType(wave = 1, index = it) }
        assertTrue(waveOne.contains(DroneType.ZOMBIE))
        assertTrue(waveOne.contains(DroneType.LION))
    }
}
