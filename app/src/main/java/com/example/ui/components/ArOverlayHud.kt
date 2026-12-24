package com.example.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import com.example.game.DroneType
import com.example.game.GameUiState
import com.example.ui.theme.BanditMagenta
import com.example.ui.theme.DangerRed
import com.example.ui.theme.DroneAssaultOrange
import com.example.ui.theme.DroneHeavyAmber
import com.example.ui.theme.DroneScoutCyan
import com.example.ui.theme.EnemyLaserRed
import com.example.ui.theme.WarriorEmerald
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight transparent overlay strictly for off-screen edge directional arrows
 * (showing ARCore real meters) and the red shield-damage vignette.
 * Zero 2D drones are drawn here — all enemies, lasers, and explosions are 3D Filament nodes!
 */
@Composable
fun ArEdgeIndicatorsOverlay(
    state: GameUiState,
    modifier: Modifier = Modifier,
) {
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val margin = 24.dp.toPx()
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f

        for (item in state.offScreenIndicators.take(8)) {
            val color = when {
                item.isCharging -> EnemyLaserRed
                item.type == DroneType.ZOMBIE -> WarriorEmerald
                item.type == DroneType.ZOMBIE_RUNNER -> DroneAssaultOrange
                item.type == DroneType.ZOMBIE_BRUTE -> BanditMagenta
                item.type == DroneType.LION -> DroneHeavyAmber
                item.type == DroneType.SCOUT -> DroneScoutCyan
                item.type == DroneType.ASSAULT -> DroneAssaultOrange
                item.type == DroneType.BANDIT -> BanditMagenta
                item.type == DroneType.WARRIOR -> WarriorEmerald
                else -> DroneHeavyAmber
            }

            val angleDeg = Math.toDegrees(
                atan2(-item.deltaPitchDeg.toDouble(), item.deltaAzimuthDeg.toDouble())
            ).toFloat()
            val rad = angleDeg * (PI / 180.0)
            val dx = cos(rad).toFloat()
            val dy = sin(rad).toFloat()

            val maxX = cx - margin
            val maxY = cy - 110.dp.toPx()
            val scaleX = if (abs(dx) > 0.001f) maxX / abs(dx) else Float.MAX_VALUE
            val scaleY = if (abs(dy) > 0.001f) maxY / abs(dy) else Float.MAX_VALUE
            val t = minOf(scaleX, scaleY)
            val ax = cx + dx * t
            val ay = cy + dy * t

            rotate(degrees = angleDeg, pivot = Offset(ax, ay)) {
                val chevron = Path().apply {
                    moveTo(ax + 16.dp.toPx(), ay)
                    lineTo(ax - 8.dp.toPx(), ay - 11.dp.toPx())
                    lineTo(ax - 2.dp.toPx(), ay)
                    lineTo(ax - 8.dp.toPx(), ay + 11.dp.toPx())
                    close()
                }
                drawPath(chevron, color = color.copy(alpha = 0.96f))
            }

            val shortType = when (item.type) {
                DroneType.LION -> "LEÃO"
                DroneType.ZOMBIE_RUNNER -> "CORR"
                DroneType.ZOMBIE_BRUTE -> "BRUTO"
                else -> "ZUMBI"
            }
            val labelText = "$shortType %.1fm".format(item.distanceMeters)
            labelPaint.color = android.graphics.Color.argb(250, 245, 252, 255)
            labelPaint.textSize = 10.dp.toPx()
            val textW = labelPaint.measureText(labelText)
            val padX = 5.dp.toPx()
            val pillTop = ay + 10.dp.toPx()
            drawRoundRect(
                color = Color(0xCC060D14),
                topLeft = Offset(ax - textW * 0.5f - padX, pillTop),
                size = androidx.compose.ui.geometry.Size(textW + padX * 2f, 15.dp.toPx()),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx(), 6.dp.toPx()),
            )
            drawContext.canvas.nativeCanvas.drawText(
                labelText,
                ax,
                pillTop + 11.dp.toPx(),
                labelPaint,
            )
        }

        // Red damage/danger edge vignette on hit, enemy chasing/attacking close, or low shield
        val lowShieldPulse = if (state.shield in 1..30) {
            0.16f + 0.14f * ((sin(state.frameTick * 0.22f) + 1f) * 0.5f)
        } else {
            0f
        }
        val threatPulse = if (state.hasDangerAlert) {
            0.12f + 0.16f * ((sin(state.frameTick * 0.30f) + 1f) * 0.5f)
        } else {
            0f
        }
        val dangerAlpha = (state.damageFlash * 0.62f + maxOf(lowShieldPulse, threatPulse)).coerceIn(0f, 0.72f)
        if (dangerAlpha > 0.01f) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color.Transparent,
                        DangerRed.copy(alpha = dangerAlpha * 0.65f),
                        DangerRed.copy(alpha = dangerAlpha),
                    ),
                    center = Offset(cx, cy),
                    radius = size.maxDimension * 0.62f,
                ),
                size = size,
            )
        }
    }
}
