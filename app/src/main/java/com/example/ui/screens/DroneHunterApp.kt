package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.camera.CameraBackground
import com.example.game.DeploySelection
import com.example.game.GamePhase
import com.example.game.GameUiState
import com.example.sensor.TrackingSource
import com.example.ui.components.BottomCombatControls
import com.example.ui.components.DroneBattleCanvas
import com.example.ui.components.FullScreenGpsMapOverlay
import com.example.ui.components.TacticalCrosshair
import com.example.ui.components.TopTacticalHud
import com.example.ui.theme.AbyssBlack
import com.example.ui.theme.BanditMagenta
import com.example.ui.theme.DangerRed
import com.example.ui.theme.DroneAssaultOrange
import com.example.ui.theme.DroneHeavyAmber
import com.example.ui.theme.DroneScoutCyan
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonGreen
import com.example.ui.theme.TacticalBorder
import com.example.ui.theme.TacticalPanel
import com.example.ui.theme.TacticalPanelStrong
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarriorEmerald

@Composable
fun DroneHunterApp(
    state: GameUiState,
    cameraGranted: Boolean,
    onStartGame: () -> Unit,
    onReturnToMenu: () -> Unit,
    onFire: () -> Unit,
    onReload: () -> Unit,
    onToggleDeployMode: () -> Unit,
    onSelectDeployType: (DeploySelection) -> Unit,
    onPlaceAt: (Float, Float) -> Unit,
    onExpandFrontier: () -> Unit,
    onSetMapExpanded: (Boolean) -> Unit,
    onToggleSound: () -> Unit,
    onViewportChanged: (Float, Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(enabled = state.phase != GamePhase.START || state.isMapExpanded) {
        when {
            state.isMapExpanded -> onSetMapExpanded(false)
            state.isDeployMode -> onToggleDeployMode()
            else -> onReturnToMenu()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(AbyssBlack)
            .onSizeChanged { size ->
                onViewportChanged(size.width.toFloat(), size.height.toFloat())
            }
            // NO drag/pan gestures anywhere! Tap only places items in explicit COLOCAR mode.
            .pointerInput(state.phase, state.isDeployMode, state.isMapExpanded) {
                if (state.phase == GamePhase.PLAYING && state.isDeployMode && !state.isMapExpanded) {
                    detectTapGestures { offset ->
                        onPlaceAt(offset.x, offset.y)
                    }
                }
            },
    ) {
        // 1. Live full-screen CameraX background filming the real world
        CameraBackground(
            cameraGranted = cameraGranted,
            yawDeg = state.azimuthDeg,
            pitchDeg = state.pitchDeg,
        )

        // 2. Ultra-light visor corner framing so the real environment stays crystal clear
        TacticalVisorFrame(isDimmed = state.phase != GamePhase.PLAYING)

        // 3. AR Drone, Bandit, Warrior, GPS Portal & Edge Arrow Canvas layer
        if (state.phase != GamePhase.START && !state.isMapExpanded) {
            DroneBattleCanvas(state = state)
        }

        // 4. Center animated Crosshair (turns red/yellow on target lock-on)
        if (state.phase == GamePhase.PLAYING && !state.isDeployMode && !state.isMapExpanded) {
            TacticalCrosshair(
                hasTargetLock = state.hasTargetLock,
                isReloading = state.isReloading,
                reloadProgress = state.reloadProgress,
                hitMarkerFlash = state.hitMarkerFlash,
                recoilOffset = state.recoilOffset,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // 5. Wave / Frontier / New GPS Zone Banner
        if (state.phase == GamePhase.PLAYING && !state.isMapExpanded && state.waveBannerText != null && state.waveBannerAlpha > 0.01f) {
            Surface(
                color = TacticalPanelStrong.copy(alpha = 0.88f * state.waveBannerAlpha),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.5.dp, NeonCyan.copy(alpha = state.waveBannerAlpha)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .safeDrawingPadding()
                    .padding(top = 186.dp),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = state.waveBannerText,
                        style = MaterialTheme.typography.headlineMedium,
                        color = NeonCyan.copy(alpha = state.waveBannerAlpha),
                    )
                    if (!state.waveBannerSubtitle.isNullOrBlank()) {
                        Text(
                            text = state.waveBannerSubtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = NeonGreen.copy(alpha = state.waveBannerAlpha),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }

        // 6. Active Gameplay HUD
        AnimatedVisibility(
            visible = state.phase == GamePhase.PLAYING && !state.isMapExpanded,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding(),
            ) {
                TopTacticalHud(
                    state = state,
                    onToggleSound = onToggleSound,
                    onExpandFrontier = onExpandFrontier,
                    onExpandMap = { onSetMapExpanded(true) },
                    modifier = Modifier.align(Alignment.TopCenter),
                )

                BottomCombatControls(
                    state = state,
                    onFire = onFire,
                    onReload = onReload,
                    onToggleDeployMode = onToggleDeployMode,
                    onSelectDeployType = onSelectDeployType,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }

        // 7. Fullscreen Tactical GPS Map Overlay (osmdroid OpenStreetMap + compass cone)
        AnimatedVisibility(
            visible = state.isMapExpanded,
            enter = fadeIn() + scaleIn(initialScale = 0.94f),
            exit = fadeOut() + scaleOut(targetScale = 0.96f),
            modifier = Modifier.fillMaxSize(),
        ) {
            FullScreenGpsMapOverlay(
                state = state,
                onClose = { onSetMapExpanded(false) },
            )
        }

        // 8. Start Screen Overlay
        AnimatedVisibility(
            visible = state.phase == GamePhase.START,
            enter = fadeIn() + scaleIn(initialScale = 0.96f),
            exit = fadeOut() + scaleOut(targetScale = 1.04f),
            modifier = Modifier.fillMaxSize(),
        ) {
            StartMenuOverlay(
                highScore = state.highScore,
                trackingSource = state.trackingSource,
                hasGpsFix = state.hasGpsFix,
                onPlay = onStartGame,
            )
        }

        // 9. Game Over Overlay
        AnimatedVisibility(
            visible = state.phase == GamePhase.GAME_OVER && !state.isMapExpanded,
            enter = fadeIn() + scaleIn(initialScale = 0.94f),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            GameOverOverlay(
                state = state,
                onPlayAgain = onStartGame,
                onMenu = onReturnToMenu,
            )
        }
    }
}

@Composable
private fun TacticalVisorFrame(isDimmed: Boolean) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        if (isDimmed) {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        AbyssBlack.copy(alpha = 0.25f),
                        AbyssBlack.copy(alpha = 0.56f),
                        AbyssBlack.copy(alpha = 0.74f),
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.5f),
                    radius = size.maxDimension * 0.68f,
                )
            )
        } else {
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color.Transparent,
                        AbyssBlack.copy(alpha = 0.20f),
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.5f),
                    radius = size.maxDimension * 0.72f,
                )
            )
        }

        val pad = 16.dp.toPx()
        val len = 22.dp.toPx()
        val stroke = 1.5.dp.toPx()
        val cornerColor = NeonCyan.copy(alpha = 0.42f)

        drawLine(cornerColor, Offset(pad, pad), Offset(pad + len, pad), stroke)
        drawLine(cornerColor, Offset(pad, pad), Offset(pad, pad + len), stroke)
        drawLine(cornerColor, Offset(size.width - pad, pad), Offset(size.width - pad - len, pad), stroke)
        drawLine(cornerColor, Offset(size.width - pad, pad), Offset(size.width - pad, pad + len), stroke)
        drawLine(cornerColor, Offset(pad, size.height - pad), Offset(pad + len, size.height - pad), stroke)
        drawLine(cornerColor, Offset(pad, size.height - pad), Offset(pad, size.height - pad - len), stroke)
        drawLine(cornerColor, Offset(size.width - pad, size.height - pad), Offset(size.width - pad - len, size.height - pad), stroke)
        drawLine(cornerColor, Offset(size.width - pad, size.height - pad), Offset(size.width - pad, size.height - pad - len), stroke)
    }
}

@Composable
private fun StartMenuOverlay(
    highScore: Int,
    trackingSource: TrackingSource,
    hasGpsFix: Boolean,
    onPlay: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp),
    ) {
        Row(
            modifier = Modifier.align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                color = TacticalPanel,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, TacticalBorder),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Sensors,
                        contentDescription = null,
                        tint = if (trackingSource == TrackingSource.ROTATION_VECTOR) NeonGreen else NeonCyan,
                        modifier = Modifier.size(15.dp),
                    )
                    Text(
                        text = stringResource(
                            when (trackingSource) {
                                TrackingSource.ROTATION_VECTOR -> R.string.sensor_ready_label
                                TrackingSource.ACCEL_MAGNETOMETER -> R.string.sensor_mag_fallback_label
                                TrackingSource.UNAVAILABLE -> R.string.sensor_fallback_label
                            }
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonGreen,
                    )
                }
            }
            Surface(
                color = TacticalPanel,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, if (hasGpsFix) NeonGreen else WarningAmber),
            ) {
                Text(
                    text = stringResource(
                        if (hasGpsFix) R.string.gps_active_label else R.string.location_acquiring_label
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (hasGpsFix) NeonGreen else WarningAmber,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(R.string.game_title_top),
                    style = MaterialTheme.typography.displayLarge.copy(fontSize = 34.sp),
                    color = TextPrimary,
                    textAlign = TextAlign.Center,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .width(42.dp)
                            .height(2.dp)
                            .background(NeonCyan),
                    )
                    Text(
                        text = stringResource(R.string.game_title_ar),
                        style = MaterialTheme.typography.displayMedium,
                        color = NeonGreen,
                    )
                    Box(
                        modifier = Modifier
                            .width(42.dp)
                            .height(2.dp)
                            .background(NeonCyan),
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.game_subtitle),
                    style = MaterialTheme.typography.labelSmall,
                    color = NeonCyan,
                    textAlign = TextAlign.Center,
                )
            }

            Surface(
                color = TacticalPanelStrong,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, TacticalBorder),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.EmojiEvents,
                        contentDescription = null,
                        tint = WarningAmber,
                        modifier = Modifier.size(24.dp),
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.high_score_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                        )
                        Text(
                            text = highScore.toString().padStart(5, '0'),
                            style = MaterialTheme.typography.headlineMedium,
                            color = WarningAmber,
                            modifier = Modifier.testTag("start_high_score_text"),
                        )
                    }
                }
            }

            Surface(
                color = TacticalPanel,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, TacticalBorder.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DroneLegendRow(DroneScoutCyan, stringResource(R.string.drone_scout_name), stringResource(R.string.drone_scout_info))
                    DroneLegendRow(DroneAssaultOrange, stringResource(R.string.drone_assault_name), stringResource(R.string.drone_assault_info))
                    DroneLegendRow(DroneHeavyAmber, stringResource(R.string.drone_heavy_name), stringResource(R.string.drone_heavy_info))
                    DroneLegendRow(BanditMagenta, stringResource(R.string.unit_bandit_name), stringResource(R.string.unit_bandit_info))
                    DroneLegendRow(WarriorEmerald, stringResource(R.string.unit_warrior_name), stringResource(R.string.unit_warrior_info))
                }
            }
        }

        Button(
            onClick = onPlay,
            colors = ButtonDefaults.buttonColors(
                containerColor = NeonGreen,
                contentColor = AbyssBlack,
            ),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .widthIn(max = 360.dp)
                .height(60.dp)
                .padding(bottom = 4.dp)
                .testTag("play_button"),
        ) {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(28.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.play_button),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            )
        }
    }
}

@Composable
private fun DroneLegendRow(
    color: Color,
    name: String,
    info: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .background(color, CircleShape),
            )
            Text(
                text = name,
                style = MaterialTheme.typography.titleMedium,
                color = color,
            )
        }
        Text(
            text = info,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
        )
    }
}

@Composable
private fun GameOverOverlay(
    state: GameUiState,
    onPlayAgain: () -> Unit,
    onMenu: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AbyssBlack.copy(alpha = 0.65f))
            .safeDrawingPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = TacticalPanelStrong,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.5.dp, DangerRed.copy(alpha = 0.85f)),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp),
        ) {
            Column(
                modifier = Modifier.padding(26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = DangerRed,
                    modifier = Modifier.size(44.dp),
                )

                Text(
                    text = stringResource(R.string.game_over_title),
                    style = MaterialTheme.typography.displayMedium,
                    color = DangerRed,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.game_over_subtitle),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )

                if (state.isNewRecord) {
                    Surface(
                        color = WarningAmber.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, WarningAmber),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.EmojiEvents,
                                contentDescription = null,
                                tint = WarningAmber,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.new_record_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = WarningAmber,
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Surface(
                    color = AbyssBlack.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, TacticalBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.final_score_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                        )
                        Text(
                            text = state.score.toString().padStart(5, '0'),
                            style = MaterialTheme.typography.displayMedium,
                            color = NeonCyan,
                            modifier = Modifier.testTag("game_over_score_text"),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StatTile(
                        label = stringResource(R.string.wave_reached_label),
                        value = "${state.wave}",
                        valueColor = NeonGreen,
                        modifier = Modifier.weight(1f),
                    )
                    StatTile(
                        label = stringResource(R.string.drones_destroyed_label),
                        value = "${state.dronesDestroyed}",
                        valueColor = NeonCyan,
                        modifier = Modifier.weight(1f),
                    )
                    StatTile(
                        label = stringResource(R.string.high_score_label),
                        value = "${state.highScore}",
                        valueColor = WarningAmber,
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Button(
                    onClick = onPlayAgain,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeonGreen,
                        contentColor = AbyssBlack,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("play_again_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Replay,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.play_again_button),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                OutlinedButton(
                    onClick = onMenu,
                    border = BorderStroke(1.dp, TacticalBorder),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("menu_button"),
                ) {
                    Text(
                        text = stringResource(R.string.menu_button),
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = AbyssBlack.copy(alpha = 0.55f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, TacticalBorder.copy(alpha = 0.5f)),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = valueColor,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                color = TextSecondary,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
        }
    }
}
