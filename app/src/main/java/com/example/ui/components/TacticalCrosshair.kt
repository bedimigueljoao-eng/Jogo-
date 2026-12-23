package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.DangerRed
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonGreen
import com.example.ui.theme.SparkWhite
import com.example.ui.theme.WarningAmber

@Composable
fun TacticalCrosshair(
    hasTargetLock: Boolean,
    isReloading: Boolean,
    reloadProgress: Float,
    hitMarkerFlash: Float,
    recoilOffset: Float,
    modifier: Modifier = Modifier,
) {
    val contentDesc = stringResource(R.string.crosshair_content_desc)
    val transition = rememberInfiniteTransition(label = "crosshair")
    val idleRotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "idle_rot",
    )
    val lockPulse by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.09f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 360, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "lock_pulse",
    )

    val reticleColor by animateColorAsState(
        targetValue = when {
            isReloading -> WarningAmber
            hasTargetLock -> DangerRed
            else -> NeonCyan
        },
        animationSpec = tween(durationMillis = 120),
        label = "reticle_color",
    )

    val secondaryAccent by animateColorAsState(
        targetValue = when {
            hasTargetLock -> WarningAmber
            else -> NeonCyan
        },
        animationSpec = tween(durationMillis = 120),
        label = "reticle_accent",
    )

    val targetScale by animateFloatAsState(
        targetValue = if (hasTargetLock) 0.88f * lockPulse else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 420f),
        label = "reticle_scale",
    )

    Box(
        modifier = modifier
            .size(132.dp)
            .semantics { contentDescription = contentDesc },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(132.dp)) {
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val baseRadius = (42.dp.toPx() + recoilOffset * 14.dp.toPx()) * targetScale
            val stroke = (if (hasTargetLock) 2.8.dp else 1.8.dp).toPx()

            // Outer rotating segmented tactical ring
            rotate(degrees = if (hasTargetLock) 0f else idleRotation, pivot = center) {
                val arcSize = Size(baseRadius * 2f, baseRadius * 2f)
                val topLeft = Offset(center.x - baseRadius, center.y - baseRadius)
                for (start in listOf(18f, 108f, 198f, 288f)) {
                    drawArc(
                        color = reticleColor.copy(alpha = if (hasTargetLock) 0.96f else 0.72f),
                        startAngle = start,
                        sweepAngle = 54f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                }
            }

            // Inner precision tick marks (N, S, E, W)
            val gap = (12.dp.toPx() + recoilOffset * 8.dp.toPx())
            val outerTick = baseRadius + 10.dp.toPx()
            drawLine(secondaryAccent, Offset(center.x, center.y - outerTick), Offset(center.x, center.y - gap), stroke)
            drawLine(secondaryAccent, Offset(center.x, center.y + gap), Offset(center.x, center.y + outerTick), stroke)
            drawLine(secondaryAccent, Offset(center.x - outerTick, center.y), Offset(center.x - gap, center.y), stroke)
            drawLine(secondaryAccent, Offset(center.x + gap, center.y), Offset(center.x + outerTick, center.y), stroke)

            // Center dot
            drawCircle(
                color = if (hasTargetLock) WarningAmber else SparkWhite.copy(alpha = 0.9f),
                radius = if (hasTargetLock) 4.5.dp.toPx() else 2.5.dp.toPx(),
                center = center,
            )

            // Reload progress arc right around crosshair
            if (isReloading) {
                val r = baseRadius + 14.dp.toPx()
                drawArc(
                    color = WarningAmber.copy(alpha = 0.25f),
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(center.x - r, center.y - r),
                    size = Size(r * 2f, r * 2f),
                    style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round),
                )
                drawArc(
                    color = WarningAmber,
                    startAngle = -90f,
                    sweepAngle = 360f * reloadProgress,
                    useCenter = false,
                    topLeft = Offset(center.x - r, center.y - r),
                    size = Size(r * 2f, r * 2f),
                    style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round),
                )
            }

            // Crisp diagonal X hit marker on successful hit
            if (hitMarkerFlash > 0.05f) {
                val alpha = hitMarkerFlash.coerceIn(0f, 1f)
                val inner = 10.dp.toPx()
                val outer = 24.dp.toPx()
                val hitStroke = 3.2.dp.toPx()
                val hitColor = DangerRed.copy(alpha = alpha)
                drawLine(hitColor, Offset(center.x - outer, center.y - outer), Offset(center.x - inner, center.y - inner), hitStroke, StrokeCap.Round)
                drawLine(hitColor, Offset(center.x + outer, center.y - outer), Offset(center.x + inner, center.y - inner), hitStroke, StrokeCap.Round)
                drawLine(hitColor, Offset(center.x - outer, center.y + outer), Offset(center.x - inner, center.y + inner), hitStroke, StrokeCap.Round)
                drawLine(hitColor, Offset(center.x + outer, center.y + outer), Offset(center.x + inner, center.y + inner), hitStroke, StrokeCap.Round)
            }
        }
    }
}
