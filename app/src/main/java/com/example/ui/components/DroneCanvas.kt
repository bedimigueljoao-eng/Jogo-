package com.example.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import com.example.game.Drone
import com.example.game.DroneType
import com.example.game.FloatingScore
import com.example.game.GameUiState
import com.example.game.LaserBeam
import com.example.game.OffScreenIndicator
import com.example.game.Particle
import com.example.game.ProjectedAnchor
import com.example.game.ProjectedDrone
import com.example.ui.theme.AbyssBlack
import com.example.ui.theme.BanditMagenta
import com.example.ui.theme.DangerRed
import com.example.ui.theme.DroneAssaultOrange
import com.example.ui.theme.DroneHeavyAmber
import com.example.ui.theme.DroneScoutCyan
import com.example.ui.theme.EnemyLaserRed
import com.example.ui.theme.FrontierPortalCyan
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonGreen
import com.example.ui.theme.PlayerLaserCyan
import com.example.ui.theme.SparkWhite
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarriorEmerald
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

@Composable
fun DroneBattleCanvas(
    state: GameUiState,
    modifier: Modifier = Modifier,
) {
    val scorePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
    }
    val distancePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        // Screen shake jitter
        val shakeMag = state.screenShake * 18.dp.toPx()
        val shakeX = if (shakeMag > 0.5f) (Random.nextFloat() * 2f - 1f) * shakeMag else 0f
        val shakeY = if (shakeMag > 0.5f) (Random.nextFloat() * 2f - 1f) * shakeMag else 0f

        drawContext.canvas.save()
        drawContext.canvas.translate(shakeX, shakeY)

        // Subtle floating AR frontier horizon ring anchored to player's real compass heading & pitch
        drawFrontierHorizonLine(
            yawDeg = state.azimuthDeg,
            pitchDeg = state.pitchDeg,
            frontierLevel = state.frontierLevel,
            isDeployMode = state.isDeployMode,
        )

        // Anchored real-space Spawn Portals inside camera FOV
        for (projectedAnchor in state.projectedAnchors) {
            drawSpawnAnchorPortal(projectedAnchor, state.frameTick, distancePaint)
        }

        // Strict FOV edge directional arrows showing which way to turn the phone
        drawOffScreenIndicators(state.offScreenIndicators, distancePaint)

        // Draw drones, bandits, and warriors (sorted far -> near by GameEngine)
        for (projected in state.projectedDrones) {
            drawProjectedDrone(projected, distancePaint)
        }

        // Draw laser beams
        for (beam in state.lasers) {
            drawLaserBeam(beam)
        }

        // Draw explosion particles & shockwaves
        for (particle in state.particles) {
            drawParticle(particle)
        }

        // Draw floating score/placement popups
        for (popup in state.floatingScores) {
            drawFloatingScore(popup, scorePaint)
        }

        drawContext.canvas.restore()

        // Red damage vignette around edges when player shield drops or is hit
        val lowShieldPulse = if (state.shield in 1..30) {
            0.16f + 0.14f * ((sin(state.frameTick * 0.22f) + 1f) * 0.5f)
        } else {
            0f
        }
        val dangerAlpha = (state.damageFlash * 0.62f + lowShieldPulse).coerceIn(0f, 0.72f)
        if (dangerAlpha > 0.01f) {
            val edgeBrush = Brush.radialGradient(
                colors = listOf(
                    Color.Transparent,
                    Color.Transparent,
                    DangerRed.copy(alpha = dangerAlpha * 0.65f),
                    DangerRed.copy(alpha = dangerAlpha),
                ),
                center = Offset(size.width * 0.5f, size.height * 0.5f),
                radius = size.maxDimension * 0.62f,
            )
            drawRect(brush = edgeBrush, size = size)
        }
    }
}

private fun DrawScope.drawFrontierHorizonLine(
    yawDeg: Float,
    pitchDeg: Float,
    frontierLevel: Int,
    isDeployMode: Boolean,
) {
    // Anchored slightly below eye level to represent the ground frontier inside the room
    val relPitchFromGround = -12f - pitchDeg
    if (abs(relPitchFromGround) > 48f) return

    val lineY = size.height * 0.5f - (relPitchFromGround / 58f) * size.height * 0.72f
    val alpha = if (isDeployMode) 0.55f else 0.26f
    val color = if (isDeployMode) NeonGreen else FrontierPortalCyan

    // Subtle segmented perimeter arc
    val tickSpacing = 44.dp.toPx()
    val shift = ((-yawDeg * 6f) % tickSpacing + tickSpacing) % tickSpacing

    drawLine(
        color = color.copy(alpha = alpha * 0.65f),
        start = Offset(0f, lineY),
        end = Offset(size.width, lineY),
        strokeWidth = 1.2.dp.toPx(),
    )

    var x = shift - tickSpacing
    while (x < size.width + tickSpacing) {
        val tickH = (4f + frontierLevel * 1.2f).dp.toPx()
        drawLine(
            color = color.copy(alpha = alpha),
            start = Offset(x, lineY - tickH * 0.5f),
            end = Offset(x, lineY + tickH * 0.5f),
            strokeWidth = 1.5.dp.toPx(),
        )
        x += tickSpacing
    }
}

private fun DrawScope.drawSpawnAnchorPortal(
    projected: ProjectedAnchor,
    frameTick: Long,
    labelPaint: Paint,
) {
    val c = Offset(projected.screenX, projected.screenY)
    val r = projected.radiusPx
    val pulse = 0.88f + 0.12f * sin(frameTick * 0.08f + projected.anchor.pulsePhase)

    // Soft glowing floor beacon radial gradient
    drawOval(
        brush = Brush.radialGradient(
            colors = listOf(
                FrontierPortalCyan.copy(alpha = 0.36f * pulse),
                Color.Transparent,
            ),
            center = c,
            radius = r * 1.2f,
        ),
        topLeft = Offset(c.x - r * 1.2f, c.y - r * 0.42f),
        size = Size(r * 2.4f, r * 0.84f),
    )

    // Outer & inner holographic portal rings
    drawOval(
        color = FrontierPortalCyan.copy(alpha = 0.85f),
        topLeft = Offset(c.x - r * pulse, c.y - r * 0.32f * pulse),
        size = Size(r * 2f * pulse, r * 0.64f * pulse),
        style = Stroke(width = 2.dp.toPx()),
    )
    drawOval(
        color = NeonGreen.copy(alpha = 0.72f),
        topLeft = Offset(c.x - r * 0.58f, c.y - r * 0.19f),
        size = Size(r * 1.16f, r * 0.38f),
        style = Stroke(width = 1.5.dp.toPx()),
    )

    // Subtle rising spawn beam column
    drawLine(
        brush = Brush.verticalGradient(
            colors = listOf(
                Color.Transparent,
                FrontierPortalCyan.copy(alpha = 0.25f * pulse),
            ),
            startY = c.y - r * 1.8f,
            endY = c.y,
        ),
        start = Offset(c.x, c.y - r * 1.8f),
        end = c,
        strokeWidth = r * 0.42f,
    )

    labelPaint.color = android.graphics.Color.argb(215, 43, 242, 255)
    labelPaint.textSize = 10.dp.toPx()
    drawContext.canvas.nativeCanvas.drawText(
        projected.anchor.label,
        c.x,
        c.y + r * 0.52f,
        labelPaint,
    )
}

private fun DrawScope.drawOffScreenIndicators(
    indicators: List<OffScreenIndicator>,
    paint: Paint,
) {
    val margin = 24.dp.toPx()
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f

    for (item in indicators.take(6)) {
        val color = when {
            item.isCharging -> EnemyLaserRed
            item.type == DroneType.SCOUT -> DroneScoutCyan
            item.type == DroneType.ASSAULT -> DroneAssaultOrange
            item.type == DroneType.BANDIT -> BanditMagenta
            item.type == DroneType.WARRIOR -> WarriorEmerald
            else -> DroneHeavyAmber
        }

        val angleDeg = Math.toDegrees(kotlin.math.atan2(-item.deltaPitchDeg.toDouble(), item.deltaAzimuthDeg.toDouble())).toFloat()
        val rad = angleDeg * (PI / 180.0)
        val dx = cos(rad).toFloat()
        val dy = sin(rad).toFloat()

        // Clamp arrow cleanly onto the screen edge rectangle
        val maxX = cx - margin
        val maxY = cy - 110.dp.toPx()
        val scaleX = if (abs(dx) > 0.001f) maxX / abs(dx) else Float.MAX_VALUE
        val scaleY = if (abs(dy) > 0.001f) maxY / abs(dy) else Float.MAX_VALUE
        val t = minOf(scaleX, scaleY)
        val ax = cx + dx * t
        val ay = cy + dy * t

        rotate(degrees = angleDeg, pivot = Offset(ax, ay)) {
            val chevron = Path().apply {
                moveTo(ax + 14.dp.toPx(), ay)
                lineTo(ax - 7.dp.toPx(), ay - 9.dp.toPx())
                lineTo(ax - 2.dp.toPx(), ay)
                lineTo(ax - 7.dp.toPx(), ay + 9.dp.toPx())
                close()
            }
            drawPath(chevron, color = color.copy(alpha = 0.9f))
        }

        paint.color = android.graphics.Color.argb(235, 235, 250, 255)
        paint.textSize = 10.dp.toPx()
        drawContext.canvas.nativeCanvas.drawText(
            "${item.distanceMeters.toInt()}m",
            ax,
            ay + 18.dp.toPx(),
            paint,
        )
    }
}

private fun DrawScope.drawProjectedDrone(
    projected: ProjectedDrone,
    distancePaint: Paint,
) {
    val drone = projected.drone
    val center = Offset(projected.screenX, projected.screenY)
    val r = projected.radiusPx

    // Ground/ambient shadow beneath unit for realistic room anchoring
    val shadowOffsetY = if (drone.type.isGroundUnit) r * 1.15f else r * 0.85f
    drawOval(
        color = AbyssBlack.copy(alpha = if (drone.type.isGroundUnit) 0.52f else 0.36f),
        topLeft = Offset(center.x - r * 0.88f, center.y + shadowOffsetY),
        size = Size(r * 1.76f, r * 0.34f),
    )

    // Charge-up telegraph aura when enemy prepares to fire
    if (drone.chargeRatio > 0.05f) {
        val pulseR = r * (1.28f + (1f - drone.chargeRatio) * 0.52f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    EnemyLaserRed.copy(alpha = 0.44f * drone.chargeRatio),
                    Color.Transparent,
                ),
                center = center,
                radius = pulseR,
            ),
            radius = pulseR,
            center = center,
        )
        drawCircle(
            color = EnemyLaserRed.copy(alpha = 0.85f * drone.chargeRatio),
            radius = r * (1.16f + drone.chargeRatio * 0.14f),
            center = center,
            style = Stroke(width = (2.5f + drone.chargeRatio * 2.5f).dp.toPx()),
        )
    }

    // Lock-on bracket frame around targeted enemy (Red/Yellow alert!)
    if (projected.isLocked) {
        drawLockBrackets(center, r * 1.32f, WarningAmber)
    }

    // Draw detailed chassis / character by type
    when (drone.type) {
        DroneType.SCOUT -> drawScoutDrone(center, r, drone)
        DroneType.ASSAULT -> drawAssaultDrone(center, r, drone)
        DroneType.HEAVY -> drawHeavyDrone(center, r, drone)
        DroneType.BANDIT -> drawBanditUnit(center, r, drone)
        DroneType.WARRIOR -> drawWarriorUnit(center, r, drone)
    }

    // Health bar above enemy
    if (drone.maxHp > 1 || drone.hp < drone.maxHp) {
        val barWidth = r * 1.45f
        val barHeight = 6.dp.toPx()
        val barTop = center.y - r * (if (drone.type.isGroundUnit) 1.35f else 1.18f)
        val barLeft = center.x - barWidth * 0.5f
        val hpFraction = (drone.hp.toFloat() / drone.maxHp.toFloat()).coerceIn(0f, 1f)
        val hpColor = when {
            hpFraction > 0.6f -> NeonGreen
            hpFraction > 0.34f -> WarningAmber
            else -> DangerRed
        }

        drawRoundRect(
            color = AbyssBlack.copy(alpha = 0.78f),
            topLeft = Offset(barLeft - 1.dp.toPx(), barTop - 1.dp.toPx()),
            size = Size(barWidth + 2.dp.toPx(), barHeight + 2.dp.toPx()),
            cornerRadius = CornerRadius(3.dp.toPx()),
        )
        drawRoundRect(
            color = hpColor,
            topLeft = Offset(barLeft, barTop),
            size = Size(barWidth * hpFraction, barHeight),
            cornerRadius = CornerRadius(2.dp.toPx()),
        )
    }

    // Unit tag + real GPS distance in meters below enemy
    val meters = drone.distanceMeters.toInt().coerceAtLeast(1)
    val unitTag = when (drone.type) {
        DroneType.BANDIT -> "BANDIDO ${meters}m"
        DroneType.WARRIOR -> "GUERREIRO ${meters}m"
        else -> "${meters}m"
    }
    distancePaint.color = android.graphics.Color.argb(
        if (projected.isLocked) 252 else 210,
        if (projected.isLocked) 255 else 230,
        if (projected.isLocked) 196 else 250,
        if (projected.isLocked) 0 else 255,
    )
    distancePaint.textSize = (r * 0.25f).coerceIn(10.dp.toPx(), 13.dp.toPx())
    drawContext.canvas.nativeCanvas.drawText(
        unitTag,
        center.x,
        center.y + (if (drone.type.isGroundUnit) r * 1.48f else r * 1.16f),
        distancePaint,
    )
}

private fun DrawScope.drawBanditUnit(center: Offset, r: Float, drone: Drone) {
    val accent = if (drone.hitFlash > 0.2f) SparkWhite else BanditMagenta
    val suitDark = Color(0xFF1A1021)
    val suitArmor = Color(0xFF331D3F)

    // Legs in tactical combat stance
    drawLine(
        color = suitDark,
        start = Offset(center.x - r * 0.22f, center.y + r * 0.28f),
        end = Offset(center.x - r * 0.36f, center.y + r * 1.10f),
        strokeWidth = (r * 0.24f).coerceAtLeast(6f),
        cap = StrokeCap.Round,
    )
    drawLine(
        color = suitDark,
        start = Offset(center.x + r * 0.22f, center.y + r * 0.28f),
        end = Offset(center.x + r * 0.38f, center.y + r * 1.10f),
        strokeWidth = (r * 0.24f).coerceAtLeast(6f),
        cap = StrokeCap.Round,
    )
    // Neon boot guards
    drawLine(accent, Offset(center.x - r * 0.36f, center.y + r * 0.90f), Offset(center.x - r * 0.36f, center.y + r * 1.10f), (r * 0.14f).coerceAtLeast(3f), StrokeCap.Round)
    drawLine(accent, Offset(center.x + r * 0.38f, center.y + r * 0.90f), Offset(center.x + r * 0.38f, center.y + r * 1.10f), (r * 0.14f).coerceAtLeast(3f), StrokeCap.Round)

    // Armored torso / vest
    val torso = Path().apply {
        moveTo(center.x - r * 0.44f, center.y - r * 0.36f)
        lineTo(center.x + r * 0.44f, center.y - r * 0.36f)
        lineTo(center.x + r * 0.34f, center.y + r * 0.42f)
        lineTo(center.x - r * 0.34f, center.y + r * 0.42f)
        close()
    }
    drawPath(torso, color = if (drone.hitFlash > 0.3f) SparkWhite else suitDark)
    drawPath(torso, color = accent, style = Stroke(width = 2.dp.toPx()))

    // Chest armor stripe
    drawRoundRect(
        color = suitArmor,
        topLeft = Offset(center.x - r * 0.28f, center.y - r * 0.18f),
        size = Size(r * 0.56f, r * 0.34f),
        cornerRadius = CornerRadius(r * 0.08f),
    )

    // Hooded cyber-helmet
    val headCenter = Offset(center.x, center.y - r * 0.68f)
    drawCircle(color = suitArmor, radius = r * 0.32f, center = headCenter)
    drawCircle(color = accent, radius = r * 0.32f, center = headCenter, style = Stroke(width = 1.8.dp.toPx()))

    // Glowing rogue visor mask
    val visorColor = if (drone.chargeRatio > 0.15f) EnemyLaserRed else accent
    drawRoundRect(
        color = visorColor,
        topLeft = Offset(headCenter.x - r * 0.22f, headCenter.y - r * 0.07f),
        size = Size(r * 0.44f, r * 0.14f),
        cornerRadius = CornerRadius(r * 0.06f),
    )

    // Aiming energy rifle pointing forward-left/right
    val rifleStart = Offset(center.x - r * 0.10f, center.y - r * 0.02f)
    val rifleEnd = Offset(center.x + r * 0.82f, center.y - r * 0.12f)
    drawLine(
        color = suitArmor,
        start = rifleStart,
        end = rifleEnd,
        strokeWidth = (r * 0.15f).coerceAtLeast(4f),
        cap = StrokeCap.Round,
    )
    drawLine(
        color = visorColor,
        start = Offset(center.x + r * 0.16f, center.y - r * 0.05f),
        end = rifleEnd,
        strokeWidth = 2.dp.toPx(),
        cap = StrokeCap.Round,
    )
    // Muzzle flash glow while charging shot
    drawCircle(
        color = visorColor.copy(alpha = 0.45f + drone.chargeRatio * 0.55f),
        radius = r * (0.10f + drone.chargeRatio * 0.16f),
        center = rifleEnd,
    )
}

private fun DrawScope.drawWarriorUnit(center: Offset, r: Float, drone: Drone) {
    val accent = if (drone.hitFlash > 0.2f) SparkWhite else WarriorEmerald
    val armorDark = Color(0xFF0A1F1D)
    val armorPlate = Color(0xFF173D38)

    // Heavy armored stance legs
    drawLine(armorDark, Offset(center.x - r * 0.28f, center.y + r * 0.34f), Offset(center.x - r * 0.42f, center.y + r * 1.12f), (r * 0.30f).coerceAtLeast(7f), StrokeCap.Round)
    drawLine(armorDark, Offset(center.x + r * 0.28f, center.y + r * 0.34f), Offset(center.x + r * 0.42f, center.y + r * 1.12f), (r * 0.30f).coerceAtLeast(7f), StrokeCap.Round)

    // Broad armored chest & waist
    val torso = Path().apply {
        moveTo(center.x - r * 0.60f, center.y - r * 0.40f)
        lineTo(center.x + r * 0.60f, center.y - r * 0.40f)
        lineTo(center.x + r * 0.42f, center.y + r * 0.46f)
        lineTo(center.x - r * 0.42f, center.y + r * 0.46f)
        close()
    }
    drawPath(torso, color = if (drone.hitFlash > 0.3f) SparkWhite else armorDark)
    drawPath(torso, color = accent, style = Stroke(width = 2.4.dp.toPx()))

    // Wide spiked shoulder pauldrons
    drawCircle(color = armorPlate, radius = r * 0.28f, center = Offset(center.x - r * 0.56f, center.y - r * 0.30f))
    drawCircle(color = accent, radius = r * 0.28f, center = Offset(center.x - r * 0.56f, center.y - r * 0.30f), style = Stroke(width = 1.8.dp.toPx()))
    drawCircle(color = armorPlate, radius = r * 0.28f, center = Offset(center.x + r * 0.56f, center.y - r * 0.30f))
    drawCircle(color = accent, radius = r * 0.28f, center = Offset(center.x + r * 0.56f, center.y - r * 0.30f), style = Stroke(width = 1.8.dp.toPx()))

    // Glowing reactor core on chest
    val coreColor = if (drone.chargeRatio > 0.15f) EnemyLaserRed else accent
    drawCircle(color = coreColor.copy(alpha = 0.35f), radius = r * 0.25f, center = Offset(center.x, center.y - r * 0.04f))
    drawCircle(color = coreColor, radius = r * 0.14f, center = Offset(center.x, center.y - r * 0.04f))
    drawCircle(color = SparkWhite, radius = r * 0.06f, center = Offset(center.x, center.y - r * 0.04f))

    // Armored warrior helmet with neon crest
    val head = Offset(center.x, center.y - r * 0.72f)
    val helm = Path().apply {
        moveTo(head.x, head.y - r * 0.36f)
        lineTo(head.x + r * 0.30f, head.y - r * 0.10f)
        lineTo(head.x + r * 0.24f, head.y + r * 0.26f)
        lineTo(head.x - r * 0.24f, head.y + r * 0.26f)
        lineTo(head.x - r * 0.30f, head.y - r * 0.10f)
        close()
    }
    drawPath(helm, color = armorPlate)
    drawPath(helm, color = accent, style = Stroke(width = 2.dp.toPx()))
    // T-Visor
    drawLine(coreColor, Offset(head.x - r * 0.18f, head.y - r * 0.02f), Offset(head.x + r * 0.18f, head.y - r * 0.02f), 3.dp.toPx(), StrokeCap.Round)

    // Left arm holographic energy shield
    drawRoundRect(
        color = WarriorEmerald.copy(alpha = 0.24f),
        topLeft = Offset(center.x - r * 1.02f, center.y - r * 0.34f),
        size = Size(r * 0.42f, r * 0.88f),
        cornerRadius = CornerRadius(r * 0.12f),
    )
    drawRoundRect(
        color = accent,
        topLeft = Offset(center.x - r * 1.02f, center.y - r * 0.34f),
        size = Size(r * 0.42f, r * 0.88f),
        cornerRadius = CornerRadius(r * 0.12f),
        style = Stroke(width = 2.2.dp.toPx()),
    )

    // Right arm glowing plasma blade
    val bladeStart = Offset(center.x + r * 0.72f, center.y + r * 0.12f)
    val bladeTip = Offset(center.x + r * 1.12f, center.y - r * 0.92f)
    drawLine(
        color = coreColor.copy(alpha = 0.45f),
        start = bladeStart,
        end = bladeTip,
        strokeWidth = 9.dp.toPx(),
        cap = StrokeCap.Round,
    )
    drawLine(
        color = SparkWhite,
        start = bladeStart,
        end = bladeTip,
        strokeWidth = 3.dp.toPx(),
        cap = StrokeCap.Round,
    )
}

private fun DrawScope.drawScoutDrone(center: Offset, r: Float, drone: Drone) {
    val accent = if (drone.hitFlash > 0.2f) SparkWhite else DroneScoutCyan
    val hullDark = Color(0xFF0D202E)
    val hullMid = Color(0xFF1A3A4F)

    val rotorPositions = listOf(
        Offset(center.x - r * 0.92f, center.y - r * 0.36f),
        Offset(center.x + r * 0.92f, center.y - r * 0.36f),
        Offset(center.x - r * 0.72f, center.y + r * 0.34f),
        Offset(center.x + r * 0.72f, center.y + r * 0.34f),
    )
    for (pos in rotorPositions) {
        drawLine(hullMid, center, pos, (r * 0.14f).coerceAtLeast(3f), StrokeCap.Round)
        drawSpinningRotor(pos, r * 0.36f, drone.rotorAngle, accent)
    }

    val body = Path().apply {
        moveTo(center.x, center.y - r * 0.62f)
        lineTo(center.x + r * 0.56f, center.y)
        lineTo(center.x, center.y + r * 0.44f)
        lineTo(center.x - r * 0.56f, center.y)
        close()
    }
    drawPath(body, color = if (drone.hitFlash > 0.3f) SparkWhite else hullDark)
    drawPath(body, color = accent, style = Stroke(width = 2.dp.toPx()))

    drawCircle(accent.copy(alpha = 0.35f), r * 0.30f, center)
    drawCircle(accent, r * 0.17f, center)
    drawCircle(SparkWhite, r * 0.08f, center)
}

private fun DrawScope.drawAssaultDrone(center: Offset, r: Float, drone: Drone) {
    val accent = if (drone.hitFlash > 0.2f) SparkWhite else DroneAssaultOrange
    val hullDark = Color(0xFF231315)
    val hullArmor = Color(0xFF3D2226)

    val rotors = listOf(
        Offset(center.x - r * 0.98f, center.y - r * 0.25f),
        Offset(center.x + r * 0.98f, center.y - r * 0.25f),
    )
    for (pos in rotors) {
        drawLine(hullArmor, center, pos, (r * 0.20f).coerceAtLeast(4f), StrokeCap.Round)
        drawSpinningRotor(pos, r * 0.44f, drone.rotorAngle, accent)
    }

    val wings = Path().apply {
        moveTo(center.x - r * 0.90f, center.y + r * 0.14f)
        lineTo(center.x - r * 0.48f, center.y - r * 0.50f)
        lineTo(center.x + r * 0.48f, center.y - r * 0.50f)
        lineTo(center.x + r * 0.90f, center.y + r * 0.14f)
        lineTo(center.x + r * 0.52f, center.y + r * 0.46f)
        lineTo(center.x - r * 0.52f, center.y + r * 0.46f)
        close()
    }
    drawPath(wings, color = if (drone.hitFlash > 0.3f) SparkWhite else hullDark)
    drawPath(wings, color = accent, style = Stroke(width = 2.2.dp.toPx()))

    val cannonGlow = if (drone.chargeRatio > 0.1f) EnemyLaserRed else accent
    drawCircle(cannonGlow, r * (0.12f + drone.chargeRatio * 0.09f), Offset(center.x - r * 0.50f, center.y + r * 0.42f))
    drawCircle(cannonGlow, r * (0.12f + drone.chargeRatio * 0.09f), Offset(center.x + r * 0.50f, center.y + r * 0.42f))

    drawRoundRect(
        color = cannonGlow.copy(alpha = 0.32f),
        topLeft = Offset(center.x - r * 0.42f, center.y - r * 0.18f),
        size = Size(r * 0.84f, r * 0.28f),
        cornerRadius = CornerRadius(r * 0.08f),
    )
    drawRoundRect(
        color = cannonGlow,
        topLeft = Offset(center.x - r * 0.34f, center.y - r * 0.10f),
        size = Size(r * 0.68f, r * 0.13f),
        cornerRadius = CornerRadius(r * 0.06f),
    )
}

private fun DrawScope.drawHeavyDrone(center: Offset, r: Float, drone: Drone) {
    val accent = if (drone.hitFlash > 0.2f) SparkWhite else DroneHeavyAmber
    val hullDark = Color(0xFF1D1B14)
    val hullPlate = Color(0xFF3A3424)

    val rotors = listOf(
        Offset(center.x - r * 0.92f, center.y - r * 0.46f),
        Offset(center.x + r * 0.92f, center.y - r * 0.46f),
        Offset(center.x - r * 0.92f, center.y + r * 0.36f),
        Offset(center.x + r * 0.92f, center.y + r * 0.36f),
    )
    for (pos in rotors) {
        drawLine(hullPlate, center, pos, (r * 0.22f).coerceAtLeast(5f), StrokeCap.Round)
        drawSpinningRotor(pos, r * 0.42f, drone.rotorAngle, accent)
        drawCircle(hullPlate, r * 0.46f, pos, style = Stroke(width = 3.dp.toPx()))
    }

    val hex = Path().apply {
        moveTo(center.x - r * 0.44f, center.y - r * 0.60f)
        lineTo(center.x + r * 0.44f, center.y - r * 0.60f)
        lineTo(center.x + r * 0.78f, center.y)
        lineTo(center.x + r * 0.44f, center.y + r * 0.56f)
        lineTo(center.x - r * 0.44f, center.y + r * 0.56f)
        lineTo(center.x - r * 0.78f, center.y)
        close()
    }
    drawPath(hex, color = if (drone.hitFlash > 0.3f) SparkWhite else hullDark)
    drawPath(hex, color = accent, style = Stroke(width = 2.8.dp.toPx()))

    drawRoundRect(
        color = hullPlate,
        topLeft = Offset(center.x - r * 0.46f, center.y - r * 0.32f),
        size = Size(r * 0.92f, r * 0.62f),
        cornerRadius = CornerRadius(r * 0.14f),
    )

    val coreColor = if (drone.chargeRatio > 0.1f) EnemyLaserRed else accent
    drawCircle(coreColor.copy(alpha = 0.3f), r * 0.34f, center)
    drawCircle(coreColor, r * 0.21f, center)
    drawCircle(SparkWhite, r * 0.10f, center)
}

private fun DrawScope.drawSpinningRotor(
    center: Offset,
    radius: Float,
    angleDeg: Float,
    accent: Color,
) {
    drawOval(
        color = accent.copy(alpha = 0.22f),
        topLeft = Offset(center.x - radius, center.y - radius * 0.36f),
        size = Size(radius * 2f, radius * 0.72f),
    )
    drawOval(
        color = accent.copy(alpha = 0.75f),
        topLeft = Offset(center.x - radius, center.y - radius * 0.36f),
        size = Size(radius * 2f, radius * 0.72f),
        style = Stroke(width = 1.6.dp.toPx()),
    )
    val bladeLen = radius * (0.45f + 0.52f * abs(cos(Math.toRadians(angleDeg.toDouble())).toFloat()))
    drawLine(
        color = SparkWhite.copy(alpha = 0.8f),
        start = Offset(center.x - bladeLen, center.y),
        end = Offset(center.x + bladeLen, center.y),
        strokeWidth = 2.dp.toPx(),
        cap = StrokeCap.Round,
    )
    drawCircle(color = accent, radius = radius * 0.18f, center = center)
}

private fun DrawScope.drawLockBrackets(center: Offset, halfSize: Float, color: Color) {
    val cornerLen = halfSize * 0.36f
    val stroke = 2.6.dp.toPx()
    val l = center.x - halfSize
    val r = center.x + halfSize
    val t = center.y - halfSize
    val b = center.y + halfSize

    drawLine(color, Offset(l, t), Offset(l + cornerLen, t), stroke)
    drawLine(color, Offset(l, t), Offset(l, t + cornerLen), stroke)
    drawLine(color, Offset(r, t), Offset(r - cornerLen, t), stroke)
    drawLine(color, Offset(r, t), Offset(r, t + cornerLen), stroke)
    drawLine(color, Offset(l, b), Offset(l + cornerLen, b), stroke)
    drawLine(color, Offset(l, b), Offset(l, b - cornerLen), stroke)
    drawLine(color, Offset(r, b), Offset(r - cornerLen, b), stroke)
    drawLine(color, Offset(r, b), Offset(r, b - cornerLen), stroke)
}

private fun DrawScope.drawLaserBeam(beam: LaserBeam) {
    val alpha = (beam.life / beam.maxLife).coerceIn(0f, 1f)
    val glowColor = if (beam.isEnemy) EnemyLaserRed else PlayerLaserCyan
    val outerWidth = (if (beam.isEnemy) 16.dp else 13.dp).toPx() * alpha
    val innerWidth = (if (beam.isEnemy) 5.dp else 4.dp).toPx() * alpha

    drawLine(
        color = glowColor.copy(alpha = alpha * 0.52f),
        start = Offset(beam.startX, beam.startY),
        end = Offset(beam.endX, beam.endY),
        strokeWidth = outerWidth,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = SparkWhite.copy(alpha = alpha),
        start = Offset(beam.startX, beam.startY),
        end = Offset(beam.endX, beam.endY),
        strokeWidth = innerWidth,
        cap = StrokeCap.Round,
    )

    if (!beam.isEnemy) {
        drawCircle(
            color = NeonCyan.copy(alpha = alpha * 0.6f),
            radius = 24.dp.toPx() * alpha,
            center = Offset(beam.endX, beam.endY),
        )
    }
}

private fun DrawScope.drawParticle(p: Particle) {
    val progress = 1f - (p.life / p.maxLife).coerceIn(0f, 1f)
    val alpha = (p.life / p.maxLife).coerceIn(0f, 1f)
    val color = Color(p.colorHex)

    if (p.isRing) {
        val currentR = p.radius * (0.2f + progress * 0.9f)
        drawCircle(
            color = color.copy(alpha = alpha * 0.85f),
            radius = currentR,
            center = Offset(p.x, p.y),
            style = Stroke(width = (8.dp.toPx() * alpha).coerceAtLeast(1f)),
        )
    } else {
        drawCircle(
            color = color.copy(alpha = alpha),
            radius = p.radius * (0.4f + alpha * 0.6f),
            center = Offset(p.x, p.y),
        )
    }
}

private fun DrawScope.drawFloatingScore(popup: FloatingScore, paint: Paint) {
    val alpha = ((popup.life / popup.maxLife).coerceIn(0f, 1f) * 255).toInt()
    val base = Color(popup.colorHex)
    paint.color = android.graphics.Color.argb(
        alpha,
        (base.red * 255).toInt(),
        (base.green * 255).toInt(),
        (base.blue * 255).toInt(),
    )
    paint.textSize = 18.dp.toPx()
    drawContext.canvas.nativeCanvas.drawText(
        popup.text,
        popup.x,
        popup.y,
        paint,
    )
}
