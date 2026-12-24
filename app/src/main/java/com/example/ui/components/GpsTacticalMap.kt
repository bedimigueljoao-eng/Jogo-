package com.example.ui.components

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.game.GameMath
import com.example.game.GameUiState
import com.example.game.RadarBlip
import com.example.ui.theme.AbyssBlack
import com.example.ui.theme.DangerRed
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.FrontierPortalCyan
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonGreen
import com.example.ui.theme.TacticalBorder
import com.example.ui.theme.TacticalPanelStrong
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Circular tactical GPS minimap shown in the top-right HUD corner.
 * Displays OpenStreetMap tiles (via osmdroid) underneath a crisp live compass + FOV cone +
 * red enemy dots at their real GPS distances and bearings. Tapping expands to fullscreen.
 */
@Composable
fun CircularGpsMinimap(
    state: GameUiState,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    diameter: Dp = 104.dp,
) {
    val contentDesc = stringResource(R.string.minimap_expand_desc)
    val transition = rememberInfiniteTransition(label = "minimap_sweep")
    val sweepAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "sweep_angle",
    )

    val compassPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            color = android.graphics.Color.argb(235, 0, 229, 255)
        }
    }

    Box(
        modifier = modifier
            .size(diameter)
            .clip(CircleShape)
            .background(TacticalPanelStrong)
            .clickable(onClick = onExpand)
            .semantics { contentDescription = contentDesc }
            .testTag("gps_minimap_button"),
    ) {
        // Real OpenStreetMap tiles when a GPS fix is available
        if (state.hasGpsFix) {
            OsmTacticalMapBackground(
                latitude = state.playerLatitude,
                longitude = state.playerLongitude,
                zoomLevel = 18.0,
                mapOrientationDeg = -state.azimuthDeg,
                interactive = false,
                modifier = Modifier.fillMaxSize(),
            )
            // Subtle dark cyan tint so radar markers stay hyper legible over street tiles
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(DeepNavy.copy(alpha = 0.45f)),
            )
        }

        // Vector tactical GPS radar overlay (always visible even offline)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.minDimension * 0.5f - 2.dp.toPx()
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val maxMeters = GameUiState.MAX_SPAWN_DISTANCE_M

            // Concentric meter rings (40m & 80m)
            drawCircle(
                color = NeonCyan.copy(alpha = 0.28f),
                radius = radius * 0.5f,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
            drawCircle(
                color = NeonCyan.copy(alpha = 0.22f),
                radius = radius * 0.94f,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )

            // Camera FOV cone pointing UP (relative bearing 0° = where camera aims)
            drawArc(
                color = NeonGreen.copy(alpha = 0.28f),
                startAngle = -90f - GameMath.HORIZONTAL_FOV_DEG * 0.5f,
                sweepAngle = GameMath.HORIZONTAL_FOV_DEG,
                useCenter = true,
                topLeft = Offset(center.x - radius, center.y - radius),
                size = Size(radius * 2f, radius * 2f),
            )

            // Rotating radar sweep wedge
            drawArc(
                brush = Brush.sweepGradient(
                    colors = listOf(Color.Transparent, NeonCyan.copy(alpha = 0.22f)),
                    center = center,
                ),
                startAngle = sweepAngle - 45f,
                sweepAngle = 45f,
                useCenter = true,
                topLeft = Offset(center.x - radius, center.y - radius),
                size = Size(radius * 2f, radius * 2f),
            )

            // True North marker on the perimeter rotated by -azimuthDeg
            val northRad = (-state.azimuthDeg - 90f) * (PI / 180.0)
            val nx = center.x + (cos(northRad) * (radius - 9.dp.toPx())).toFloat()
            val ny = center.y + (sin(northRad) * (radius - 9.dp.toPx())).toFloat() + 3.5.dp.toPx()
            compassPaint.textSize = 9.dp.toPx()
            drawContext.canvas.nativeCanvas.drawText("N", nx, ny, compassPaint)

            // Outer ring border
            drawCircle(
                color = if (state.hasGpsFix) NeonGreen.copy(alpha = 0.9f) else NeonCyan.copy(alpha = 0.85f),
                radius = radius,
                center = center,
                style = Stroke(width = 2.dp.toPx()),
            )

            // Blips using dual-zone radial scale: 0..10m AR ring maps to 18%..62% of radar radius
            // so 360° enemies around the player are clearly visible in EVERY direction!
            for (blip in state.radarBlips) {
                val polarRad = (blip.relativeAzimuthDeg - 90f) * (PI / 180.0)
                val normDist = if (blip.distanceMeters <= 10f) {
                    0.18f + (blip.distanceMeters / 10f).coerceIn(0f, 1f) * 0.44f
                } else {
                    0.62f + ((blip.distanceMeters - 10f) / (maxMeters - 10f)).coerceIn(0f, 1f) * 0.32f
                }
                val bx = center.x + (cos(polarRad) * normDist * (radius - 6.dp.toPx())).toFloat()
                val by = center.y + (sin(polarRad) * normDist * (radius - 6.dp.toPx())).toFloat()

                if (blip.isAnchor) {
                    val d = 3.6.dp.toPx()
                    val diamond = Path().apply {
                        moveTo(bx, by - d)
                        lineTo(bx + d, by)
                        lineTo(bx, by + d)
                        lineTo(bx - d, by)
                        close()
                    }
                    drawPath(diamond, color = FrontierPortalCyan, style = Stroke(width = 1.4.dp.toPx()))
                } else {
                    // Red dot for every real-world hostile unit
                    if (blip.isCharging) {
                        drawCircle(DangerRed.copy(alpha = 0.45f), 6.5.dp.toPx(), Offset(bx, by))
                    }
                    drawCircle(
                        color = DangerRed,
                        radius = 3.8.dp.toPx(),
                        center = Offset(bx, by),
                    )
                }
            }

            // Player center marker
            drawCircle(color = NeonGreen, radius = 3.5.dp.toPx(), center = center)
        }

        // Small expand icon pill at bottom-right rim of minimap
        Surface(
            color = AbyssBlack.copy(alpha = 0.8f),
            shape = CircleShape,
            border = BorderStroke(1.dp, NeonCyan.copy(alpha = 0.7f)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(4.dp)
                .size(22.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.OpenInFull,
                    contentDescription = null,
                    tint = NeonCyan,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

/**
 * Fullscreen interactive tactical GPS map showing OpenStreetMap streets (when online)
 * plus a crisp compass/meter grid, player direction cone, red enemy markers, and exact distances.
 */
@Composable
fun FullScreenGpsMapOverlay(
    state: GameUiState,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val labelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(AbyssBlack),
    ) {
        // 1. OpenStreetMap background when GPS fix is active
        if (state.hasGpsFix) {
            OsmTacticalMapBackground(
                latitude = state.playerLatitude,
                longitude = state.playerLongitude,
                zoomLevel = 18.5,
                mapOrientationDeg = -state.azimuthDeg,
                interactive = false,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(DeepNavy.copy(alpha = 0.42f)),
            )
        }

        // 2. Fullscreen tactical GPS grid, compass rings, camera cone & enemy markers
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width * 0.5f, size.height * 0.5f)
            val maxRadius = size.minDimension * 0.44f
            val maxMeters = GameUiState.MAX_SPAWN_DISTANCE_M

            // Dual-zone meter rings (3m, 6m, 10m AR inner + 80m GPS outer)
            val rings = listOf(3 to 0.24f, 6 to 0.42f, 10 to 0.62f, 80 to 0.95f)
            for ((meters, frac) in rings) {
                val r = frac * maxRadius
                drawCircle(
                    color = NeonCyan.copy(alpha = if (meters == 10) 0.50f else 0.24f),
                    radius = r,
                    center = center,
                    style = Stroke(width = if (meters == 10) 1.6.dp.toPx() else 1.2.dp.toPx()),
                )
                labelPaint.color = android.graphics.Color.argb(200, 0, 229, 255)
                labelPaint.textSize = 11.dp.toPx()
                drawContext.canvas.nativeCanvas.drawText(
                    "${meters}m",
                    center.x + r * 0.72f,
                    center.y + r * 0.72f,
                    labelPaint,
                )
            }

            // Crosshair grid axes
            drawLine(NeonCyan.copy(alpha = 0.20f), Offset(center.x - maxRadius, center.y), Offset(center.x + maxRadius, center.y), 1.dp.toPx())
            drawLine(NeonCyan.copy(alpha = 0.20f), Offset(center.x, center.y - maxRadius), Offset(center.x, center.y + maxRadius), 1.dp.toPx())

            // Cardinal compass letters (N, E, S, O) rotated smoothly by real heading
            val cardinals = listOf(0f to "N", 90f to "E", 180f to "S", 270f to "O")
            for ((deg, letter) in cardinals) {
                val rad = (deg - state.azimuthDeg - 90f) * (PI / 180.0)
                val lx = center.x + (cos(rad) * (maxRadius + 18.dp.toPx())).toFloat()
                val ly = center.y + (sin(rad) * (maxRadius + 18.dp.toPx())).toFloat() + 5.dp.toPx()
                labelPaint.color = if (letter == "N") {
                    android.graphics.Color.argb(255, 57, 255, 20)
                } else {
                    android.graphics.Color.argb(220, 0, 229, 255)
                }
                labelPaint.textSize = 15.dp.toPx()
                drawContext.canvas.nativeCanvas.drawText(letter, lx, ly, labelPaint)
            }

            // Player camera direction cone (pointing UP)
            drawArc(
                brush = Brush.radialGradient(
                    colors = listOf(
                        NeonGreen.copy(alpha = 0.42f),
                        NeonGreen.copy(alpha = 0.08f),
                    ),
                    center = center,
                    radius = maxRadius,
                ),
                startAngle = -90f - GameMath.HORIZONTAL_FOV_DEG * 0.5f,
                sweepAngle = GameMath.HORIZONTAL_FOV_DEG,
                useCenter = true,
                topLeft = Offset(center.x - maxRadius, center.y - maxRadius),
                size = Size(maxRadius * 2f, maxRadius * 2f),
            )

            // Draw anchored bases + red enemy markers using dual-zone radial scale
            for (blip in state.radarBlips) {
                val polarRad = (blip.relativeAzimuthDeg - 90f) * (PI / 180.0)
                val normDist = if (blip.distanceMeters <= 10f) {
                    0.16f + (blip.distanceMeters / 10f).coerceIn(0f, 1f) * 0.46f
                } else {
                    0.62f + ((blip.distanceMeters - 10f) / (maxMeters - 10f)).coerceIn(0f, 1f) * 0.34f
                }
                val distPx = normDist * maxRadius
                val bx = center.x + (cos(polarRad) * distPx).toFloat()
                val by = center.y + (sin(polarRad) * distPx).toFloat()

                if (blip.isAnchor) {
                    val d = 7.dp.toPx()
                    val diamond = Path().apply {
                        moveTo(bx, by - d)
                        lineTo(bx + d, by)
                        lineTo(bx, by + d)
                        lineTo(bx - d, by)
                        close()
                    }
                    drawPath(diamond, color = FrontierPortalCyan, style = Stroke(width = 2.dp.toPx()))
                    labelPaint.color = android.graphics.Color.argb(225, 43, 242, 255)
                    labelPaint.textSize = 10.dp.toPx()
                    drawContext.canvas.nativeCanvas.drawText(
                        "${blip.label} (${blip.distanceMeters.toInt()}m)",
                        bx,
                        by + 18.dp.toPx(),
                        labelPaint,
                    )
                } else {
                    drawCircle(
                        color = DangerRed.copy(alpha = if (blip.isCharging) 0.55f else 0.30f),
                        radius = if (blip.isCharging) 16.dp.toPx() else 12.dp.toPx(),
                        center = Offset(bx, by),
                    )
                    drawCircle(
                        color = DangerRed,
                        radius = 6.dp.toPx(),
                        center = Offset(bx, by),
                    )
                    drawCircle(
                        color = WarningAmber,
                        radius = 6.dp.toPx(),
                        center = Offset(bx, by),
                        style = Stroke(width = 1.4.dp.toPx()),
                    )
                    labelPaint.color = android.graphics.Color.argb(245, 255, 220, 220)
                    labelPaint.textSize = 11.dp.toPx()
                    drawContext.canvas.nativeCanvas.drawText(
                        "${blip.label} · ${blip.distanceMeters.toInt()}m",
                        bx,
                        by - 12.dp.toPx(),
                        labelPaint,
                    )
                }
            }

            // Player center marker
            drawCircle(color = NeonGreen.copy(alpha = 0.25f), radius = 16.dp.toPx(), center = center)
            drawCircle(color = NeonGreen, radius = 7.dp.toPx(), center = center)
            drawCircle(color = Color.White, radius = 3.dp.toPx(), center = center)
        }

        // 3. Top Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                color = TacticalPanelStrong,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, TacticalBorder),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Explore,
                        contentDescription = null,
                        tint = NeonCyan,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.fullscreen_map_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = NeonCyan,
                        )
                        Text(
                            text = stringResource(R.string.hud_azimuth_label, state.azimuthDeg.toInt()),
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonGreen,
                        )
                    }
                }
            }

            Surface(
                color = TacticalPanelStrong,
                shape = CircleShape,
                border = BorderStroke(1.5.dp, DangerRed),
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("close_map_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.fullscreen_map_close_desc),
                        tint = DangerRed,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }

        // 4. Bottom GPS telemetry card
        Surface(
            color = TacticalPanelStrong,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, TacticalBorder),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .safeDrawingPadding()
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.GpsFixed,
                        contentDescription = null,
                        tint = if (state.hasGpsFix) NeonGreen else WarningAmber,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = if (state.hasGpsFix) {
                                stringResource(R.string.gps_active_label)
                            } else {
                                stringResource(R.string.location_acquiring_label)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.hasGpsFix) NeonGreen else WarningAmber,
                        )
                        if (state.hasGpsFix) {
                            Text(
                                text = "%.5f, %.5f (±%.0fm)".format(
                                    state.playerLatitude,
                                    state.playerLongitude,
                                    state.gpsAccuracyMeters,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = TextPrimary,
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.gps_radius_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.hud_drones_left, state.dronesRemainingInWave),
                    style = MaterialTheme.typography.labelMedium,
                    color = DangerRed,
                )
            }
        }
    }
}

@Composable
private fun OsmTacticalMapBackground(
    latitude: Double,
    longitude: Double,
    zoomLevel: Double,
    mapOrientationDeg: Float,
    interactive: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val mapView = remember(context) {
        runCatching {
            val baseDir = java.io.File(context.cacheDir, "osmdroid").apply { mkdirs() }
            val tileCache = java.io.File(baseDir, "tiles").apply { mkdirs() }
            Configuration.getInstance().apply {
                userAgentValue = context.packageName
                osmdroidBasePath = baseDir
                osmdroidTileCache = tileCache
            }
            MapView(context).apply {
                setTileSource(TileSourceFactory.MAPNIK)
                setMultiTouchControls(interactive)
                zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                isTilesScaledToDpi = true
                // Dark inverted cyan-tinted matrix for sleek military night-vision map style
                val matrix = ColorMatrix(
                    floatArrayOf(
                        -0.35f, 0f, 0f, 0f, 80f,
                        0f, -0.55f, 0f, 0f, 155f,
                        0f, 0f, -0.65f, 0f, 190f,
                        0f, 0f, 0f, 1f, 0f,
                    )
                )
                overlayManager.tilesOverlay.setColorFilter(ColorMatrixColorFilter(matrix))
            }
        }.getOrNull()
    }

    if (mapView == null) return

    DisposableEffect(mapView) {
        runCatching { mapView.onResume() }
        onDispose {
            runCatching { mapView.onPause() }
            runCatching { mapView.onDetach() }
        }
    }

    AndroidView(
        factory = { mapView },
        update = { view ->
            runCatching {
                view.controller.setZoom(zoomLevel)
                view.controller.setCenter(GeoPoint(latitude, longitude))
                view.mapOrientation = mapOrientationDeg
            }
        },
        modifier = modifier,
    )
}
