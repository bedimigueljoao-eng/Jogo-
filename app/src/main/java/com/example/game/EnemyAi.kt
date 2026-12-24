package com.example.game

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Full 7-state Artificial Intelligence finite-state machine for 3D AR survival enemies.
 */
enum class EnemyAiState(val displayPt: String) {
    IDLE("PARADO"),
    PATROL("PATRULHA"),
    DETECT("DETETOU!"),
    CHASE("A PERSEGUIR"),
    ATTACK("A ATACAR!"),
    DAMAGE("ATINGIDO"),
    DEAD("ELIMINADO"),
}

data class EnemyAiTickResult(
    val didAttackPlayer: Boolean = false,
    val attackDamage: Int = 0,
    val didDetectPlayer: Boolean = false,
    val isReadyToDespawn: Boolean = false,
)

/**
 * World-space enemy AI controller operating strictly in real meters (X, Z floor plane + Y floor height).
 * Spawns at real 2m (short), 5m (medium), and 10m (long) tactical distances and stays anchored in
 * world space even when the player turns away or moves around.
 */
class EnemyAiAgent(
    val id: Long,
    val type: DroneType,
    var worldX: Float,
    var floorY: Float,
    var worldZ: Float,
    val patrolCenterX: Float = worldX,
    val patrolCenterZ: Float = worldZ,
    var facingYawDeg: Float = 0f,
    var hp: Int = type.maxHp,
    val maxHp: Int = type.maxHp,
    initialState: EnemyAiState = EnemyAiState.PATROL,
) {
    val anchorOriginX: Float = worldX
    val anchorOriginZ: Float = worldZ
    var state: EnemyAiState = initialState
        private set

    var stateTimer: Float = 0f
    var animTimeSec: Float = Random.nextFloat() * 4f
    var attackCooldownTimer: Float = 0.6f
    var hitFlashTimer: Float = 0f
    var lungeOffset: Float = 0f
    var patrolAngleRad: Float = Random.nextFloat() * (Math.PI.toFloat() * 2f)
    var patrolRadiusMeters: Float = if (type == DroneType.LION) 0.75f else 0.55f
    var maxLeashRadiusMeters: Float = if (type == DroneType.LION) 5.5f else 4.5f
    var deathProgress: Float = 0f // 0..1 collapse animation
    var stridePhase: Float = Random.nextFloat() * 6.28f

    var wasAlerted: Boolean = false
        private set
    private var idleDurationSec: Float = 1.6f + Random.nextFloat() * 1.4f
    private var patrolDurationSec: Float = 3.2f + Random.nextFloat() * 2.5f

    val detectRangeMeters: Float = when (type) {
        DroneType.LION -> 14.0f
        DroneType.ZOMBIE_RUNNER -> 12.5f
        DroneType.ZOMBIE_BRUTE -> 10.5f
        else -> 11.5f
    }

    val attackRangeMeters: Float = when (type) {
        DroneType.LION -> 2.15f
        DroneType.ZOMBIE_BRUTE -> 1.85f
        else -> 1.65f
    }

    val moveSpeedMetersPerSec: Float = when (type) {
        DroneType.LION -> 2.35f
        DroneType.ZOMBIE_RUNNER -> 1.75f
        DroneType.ZOMBIE_BRUTE -> 0.85f
        else -> 1.15f
    }

    val isAlive: Boolean
        get() = state != EnemyAiState.DEAD

    val isThreatening: Boolean
        get() = state == EnemyAiState.ATTACK || state == EnemyAiState.CHASE || state == EnemyAiState.DETECT

    val hpFraction: Float
        get() = (hp.toFloat() / maxHp.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)

    fun applyDamage(amount: Int, fromX: Float, fromZ: Float): Boolean {
        if (state == EnemyAiState.DEAD) return false
        hp = (hp - amount).coerceAtLeast(0)
        hitFlashTimer = 0.20f
        stateTimer = 0f
        wasAlerted = true

        // Physical knockback away from player shot
        val kx = worldX - fromX
        val kz = worldZ - fromZ
        val kLen = sqrt(kx * kx + kz * kz).coerceAtLeast(0.01f)
        val knockDist = when (type) {
            DroneType.LION -> 0.28f
            DroneType.ZOMBIE_BRUTE -> 0.14f
            else -> 0.34f
        }
        worldX += (kx / kLen) * knockDist
        worldZ += (kz / kLen) * knockDist

        return if (hp <= 0) {
            state = EnemyAiState.DEAD
            deathProgress = 0f
            true
        } else {
            state = EnemyAiState.DAMAGE
            false
        }
    }

    /**
     * Advances the AI FSM by `dt` seconds relative to the player's real camera world position.
     */
    fun tick(
        dt: Float,
        playerX: Float,
        playerZ: Float,
        allowCombatAttacks: Boolean,
        isInPlayerFov: Boolean = true,
    ): EnemyAiTickResult {
        if (hitFlashTimer > 0f) hitFlashTimer = (hitFlashTimer - dt).coerceAtLeast(0f)
        if (attackCooldownTimer > 0f) attackCooldownTimer = (attackCooldownTimer - dt).coerceAtLeast(0f)
        if (lungeOffset > 0f) lungeOffset = (lungeOffset - dt * 2.6f).coerceAtLeast(0f)

        stateTimer += dt

        val dx = playerX - worldX
        val dz = playerZ - worldZ
        val distMeters = sqrt(dx * dx + dz * dz).coerceAtLeast(0.01f)
        val yawToPlayer = Math.toDegrees(atan2(dx.toDouble(), dz.toDouble())).toFloat()

        var didAttack = false
        var didDetect = false
        var readyToDespawn = false

        when (state) {
            EnemyAiState.IDLE -> {
                animTimeSec += dt * 0.22f
                stridePhase += dt * 1.4f
                val canDetect = allowCombatAttacks && (
                    (isInPlayerFov && distMeters <= detectRangeMeters) ||
                        distMeters <= PROXIMITY_DETECT_RANGE_M
                    )
                if (canDetect) {
                    state = EnemyAiState.DETECT
                    stateTimer = 0f
                    if (!wasAlerted) {
                        wasAlerted = true
                        didDetect = true
                    }
                } else if (stateTimer >= idleDurationSec) {
                    state = EnemyAiState.PATROL
                    stateTimer = 0f
                    patrolDurationSec = 3.0f + Random.nextFloat() * 2.5f
                }
            }

            EnemyAiState.PATROL -> {
                animTimeSec += dt * 0.80f
                stridePhase += dt * 4.0f
                patrolAngleRad += dt * (if (type == DroneType.LION) 0.45f else 0.28f)
                val targetX = patrolCenterX + cos(patrolAngleRad) * patrolRadiusMeters
                val targetZ = patrolCenterZ + sin(patrolAngleRad) * patrolRadiusMeters
                val px = targetX - worldX
                val pz = targetZ - worldZ
                val pDist = sqrt(px * px + pz * pz).coerceAtLeast(0.01f)
                val step = (moveSpeedMetersPerSec * 0.35f * dt).coerceAtMost(pDist)
                worldX += (px / pDist) * step
                worldZ += (pz / pDist) * step
                facingYawDeg = lerpAngleDeg(
                    facingYawDeg,
                    Math.toDegrees(atan2(px.toDouble(), pz.toDouble())).toFloat(),
                    (dt * 4.5f).coerceIn(0f, 1f),
                )

                val canDetect = allowCombatAttacks && (
                    (isInPlayerFov && distMeters <= detectRangeMeters) ||
                        distMeters <= PROXIMITY_DETECT_RANGE_M
                    )
                if (canDetect) {
                    state = EnemyAiState.DETECT
                    stateTimer = 0f
                    if (!wasAlerted) {
                        wasAlerted = true
                        didDetect = true
                    }
                } else if (stateTimer >= patrolDurationSec) {
                    state = EnemyAiState.IDLE
                    stateTimer = 0f
                    idleDurationSec = 1.4f + Random.nextFloat() * 1.4f
                }
            }

            EnemyAiState.DETECT -> {
                animTimeSec += dt * 0.40f
                stridePhase += dt * 2.6f
                facingYawDeg = lerpAngleDeg(facingYawDeg, yawToPlayer, (dt * 6.5f).coerceIn(0f, 1f))
                if (stateTimer >= 0.55f) {
                    state = EnemyAiState.CHASE
                    stateTimer = 0f
                }
            }

            EnemyAiState.CHASE -> {
                val speedMult = if (type == DroneType.LION) 1.55f else 1.35f
                animTimeSec += dt * speedMult
                stridePhase += dt * (if (type == DroneType.LION) 9.8f else 6.2f)
                facingYawDeg = lerpAngleDeg(facingYawDeg, yawToPlayer, (dt * 7.5f).coerceIn(0f, 1f))

                if (distMeters > attackRangeMeters) {
                    val step = (moveSpeedMetersPerSec * dt).coerceAtMost(distMeters - attackRangeMeters * 0.85f)
                    worldX += (dx / distMeters) * step
                    worldZ += (dz / distMeters) * step
                }

                if (distMeters <= attackRangeMeters && allowCombatAttacks) {
                    state = EnemyAiState.ATTACK
                    stateTimer = 0f
                } else if (distMeters > detectRangeMeters + 6.0f && !wasAlerted) {
                    state = EnemyAiState.PATROL
                    stateTimer = 0f
                }
            }

            EnemyAiState.ATTACK -> {
                animTimeSec += dt * 1.85f
                stridePhase += dt * 8.5f
                facingYawDeg = lerpAngleDeg(facingYawDeg, yawToPlayer, (dt * 9.0f).coerceIn(0f, 1f))

                if (!allowCombatAttacks || distMeters > attackRangeMeters + 0.85f) {
                    state = EnemyAiState.CHASE
                    stateTimer = 0f
                } else if (attackCooldownTimer <= 0f) {
                    attackCooldownTimer = type.shootCooldownSec
                    lungeOffset = 0.45f
                    didAttack = true
                }
            }

            EnemyAiState.DAMAGE -> {
                animTimeSec += dt * 0.35f
                stridePhase += dt * 2.0f
                facingYawDeg = lerpAngleDeg(facingYawDeg, yawToPlayer, (dt * 5.0f).coerceIn(0f, 1f))
                if (stateTimer >= 0.34f) {
                    state = if (distMeters <= attackRangeMeters && allowCombatAttacks) {
                        EnemyAiState.ATTACK
                    } else {
                        EnemyAiState.CHASE
                    }
                    stateTimer = 0f
                }
            }

            EnemyAiState.DEAD -> {
                deathProgress = (deathProgress + dt * 1.55f).coerceIn(0f, 1f)
                if (stateTimer >= 2.2f) {
                    readyToDespawn = true
                }
            }
        }

        // Soft anchor leash: keep enemies tied to their original AR spatial sector so anchors stay stable
        if (state != EnemyAiState.DEAD) {
            val ldx = worldX - anchorOriginX
            val ldz = worldZ - anchorOriginZ
            val lDist = sqrt(ldx * ldx + ldz * ldz)
            if (lDist > maxLeashRadiusMeters && lDist > 0.001f) {
                worldX = anchorOriginX + (ldx / lDist) * maxLeashRadiusMeters
                worldZ = anchorOriginZ + (ldz / lDist) * maxLeashRadiusMeters
            }
        }

        // Hard minimum clearance so enemies never clip inside the player's phone camera
        val postDx = playerX - worldX
        val postDz = playerZ - worldZ
        val postDist = sqrt(postDx * postDx + postDz * postDz)
        if (state != EnemyAiState.DEAD && postDist < MIN_PLAYER_CLEARANCE_M && postDist > 0.001f) {
            val push = MIN_PLAYER_CLEARANCE_M - postDist
            worldX -= (postDx / postDist) * push
            worldZ -= (postDz / postDist) * push
        }

        return EnemyAiTickResult(
            didAttackPlayer = didAttack,
            attackDamage = if (didAttack) type.damage else 0,
            didDetectPlayer = didDetect,
            isReadyToDespawn = readyToDespawn,
        )
    }

    companion object {
        const val MIN_PLAYER_CLEARANCE_M = 1.35f
        const val PROXIMITY_DETECT_RANGE_M = 2.3f
        const val SPAWN_DIST_SHORT_M = 2.0f
        const val SPAWN_DIST_MEDIUM_M = 5.0f
        const val SPAWN_DIST_LONG_M = 10.0f
        const val MAX_ACTIVE_ENEMIES = 8
        const val MIN_WAVE_ENEMIES = 6

        /**
         * Returns the requested tactical AR survival spawn distance tiers (2m, 5m, 10m)
         * with slight natural variance while never spawning inside the player.
         */
        fun spawnTierDistanceMeters(index: Int): Float {
            val tier = when (index % 3) {
                0 -> SPAWN_DIST_SHORT_M + 0.4f   // ~2.4m (safe close range)
                1 -> SPAWN_DIST_MEDIUM_M         // 5.0m (mid range)
                else -> SPAWN_DIST_LONG_M - 0.5f // ~9.5m (long range)
            }
            return (tier + (Random.nextFloat() * 0.6f - 0.3f)).coerceAtLeast(2.0f)
        }

        fun lerpAngleDeg(current: Float, target: Float, t: Float): Float {
            var delta = (target - current) % 360f
            if (delta > 180f) delta -= 360f
            if (delta < -180f) delta += 360f
            return current + delta * t.coerceIn(0f, 1f)
        }

        fun chooseEnemyType(wave: Int, index: Int): DroneType = when {
            wave == 1 && index == 0 -> DroneType.ZOMBIE
            wave == 1 && index == 1 -> DroneType.LION
            wave == 1 && index == 2 -> DroneType.ZOMBIE
            index % 4 == 1 -> DroneType.LION
            index % 3 == 2 && wave >= 2 -> DroneType.ZOMBIE_BRUTE
            index % 3 == 1 -> DroneType.ZOMBIE_RUNNER
            else -> DroneType.ZOMBIE
        }

        fun angleSeparationDeg(a: Float, b: Float): Float {
            var d = abs((a - b) % 360f)
            if (d > 180f) d = 360f - d
            return d
        }
    }
}
