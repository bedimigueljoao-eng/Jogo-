package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.game.DroneType
import com.example.game.GameMath
import com.example.game.RadarBlip
import com.example.ui.theme.DroneAssaultOrange
import com.example.ui.theme.DroneHeavyAmber
import com.example.ui.theme.DroneScoutCyan
import com.example.ui.theme.EnemyLaserRed
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonGreen
import com.example.ui.theme.TacticalPanelStrong
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun TacticalRadar(
    blips: List<RadarBlip>,
    modifier: Modifier = Modifier,
    diameter: Dp = 96.dp,
) {
    val contentDesc = stringResource(R.string.radar_content_desc)
    val transition = rememberInfiniteTransition(label = "radar_sweep")
    val sweepAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "sweep_angle",
    )

    Box(
        modifier = modifier
            .size(diameter)
            .semantics { contentDescription = contentDesc },
    ) {
        Canvas(modifier = Modifier.size(diameter)) {
            val radius = size.minDimension * 0.5f - 2.dp.toPx()
            val center = Offset(size.width * 0.5f, size.height * 0.5f)

            // Translucent dark radar disc
            drawCircle(
                color = TacticalPanelStrong,
                radius = radius,
                center = center,
            )

            // FOV vision cone pointing UP (-90° center)
            drawArc(
                color = NeonCyan.copy(alpha = 0.22f),
                startAngle = -90f - GameMath.HORIZONTAL_FOV_DEG * 0.5f,
                sweepAngle = GameMath.HORIZONTAL_FOV_DEG,
                useCenter = true,
                topLeft = Offset(center.x - radius, center.y - radius),
                size = Size(radius * 2f, radius * 2f),
            )

            // Concentric range rings
            drawCircle(
                color = NeonCyan.copy(alpha = 0.26f),
                radius = radius * 0.66f,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
            drawCircle(
                color = NeonCyan.copy(alpha = 0.26f),
                radius = radius * 0.33f,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )

            // Cross axis hairlines
            drawLine(
                color = NeonCyan.copy(alpha = 0.20f),
                start = Offset(center.x, center.y - radius),
                end = Offset(center.x, center.y + radius),
                strokeWidth = 1.dp.toPx(),
            )
            drawLine(
                color = NeonCyan.copy(alpha = 0.20f),
                start = Offset(center.x - radius, center.y),
                end = Offset(center.x + radius, center.y),
                strokeWidth = 1.dp.toPx(),
            )

            // Rotating radar sweep wedge + bright leading ray
            drawArc(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        Color.Transparent,
                        NeonGreen.copy(alpha = 0.26f),
                    ),
                    center = center,
                ),
                startAngle = sweepAngle - 52f,
                sweepAngle = 52f,
                useCenter = true,
                topLeft = Offset(center.x - radius, center.y - radius),
                size = Size(radius * 2f, radius * 2f),
            )
            val rayRad = sweepAngle * (PI / 180.0)
            drawLine(
                color = NeonGreen.copy(alpha = 0.85f),
                start = center,
                end = Offset(
                    center.x + (cos(rayRad) * radius).toFloat(),
                    center.y + (sin(rayRad) * radius).toFloat(),
                ),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
            )

            // Outer ring border
            drawCircle(
                color = NeonCyan.copy(alpha = 0.85f),
                radius = radius,
                center = center,
                style = Stroke(width = 2.dp.toPx()),
            )

            // Player center marker
            drawCircle(
                color = NeonGreen,
                radius = 3.dp.toPx(),
                center = center,
            )

            // Drone, Bandit, Warrior & Portal blips positioned by relative bearing (0° = straight ahead / UP)
            for (blip in blips) {
                val polarRad = (blip.relativeYawDeg - 90f) * (PI / 180.0)
                val distPx = (blip.normalizedDistance.coerceIn(0.18f, 0.94f)) * (radius - 6.dp.toPx())
                val bx = center.x + (cos(polarRad) * distPx).toFloat()
                val by = center.y + (sin(polarRad) * distPx).toFloat()
                if (blip.isAnchor) {
                    val d = 4.dp.toPx()
                    val diamond = androidx.compose.ui.graphics.Path().apply {
                        moveTo(bx, by - d)
                        lineTo(bx + d, by)
                        lineTo(bx, by + d)
                        lineTo(bx - d, by)
                        close()
                    }
                    drawPath(
                        path = diamond,
                        color = com.example.ui.theme.FrontierPortalCyan.copy(alpha = 0.85f),
                        style = Stroke(width = 1.4.dp.toPx()),
                    )
                    continue
                }
                val blipColor = when {
                    blip.isCharging -> EnemyLaserRed
                    blip.type == DroneType.SCOUT -> DroneScoutCyan
                    blip.type == DroneType.ASSAULT -> DroneAssaultOrange
                    blip.type == DroneType.BANDIT -> com.example.ui.theme.BanditMagenta
                    blip.type == DroneType.WARRIOR -> com.example.ui.theme.WarriorEmerald
                    else -> DroneHeavyAmber
                }
                if (blip.isCharging) {
                    drawCircle(
                        color = EnemyLaserRed.copy(alpha = 0.42f),
                        radius = 7.dp.toPx(),
                        center = Offset(bx, by),
                    )
                }
                drawCircle(
                    color = blipColor,
                    radius = if (blip.type == DroneType.HEAVY || blip.type == DroneType.WARRIOR) 4.2.dp.toPx() else 3.2.dp.toPx(),
                    center = Offset(bx, by),
                )
            }
        }
    }
}
