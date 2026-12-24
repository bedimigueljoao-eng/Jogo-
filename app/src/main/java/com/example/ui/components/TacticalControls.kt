package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.game.DeploySelection
import com.example.game.GameUiState
import com.example.ui.theme.AbyssBlack
import com.example.ui.theme.BanditMagenta
import com.example.ui.theme.DangerRed
import com.example.ui.theme.DroneScoutCyan
import com.example.ui.theme.FrontierPortalCyan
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
fun TopTacticalHud(
    state: GameUiState,
    onToggleSound: () -> Unit,
    onExpandFrontier: () -> Unit,
    onExpandMap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        // Left column: Score, Wave, Shield, Ammo
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                color = TacticalPanelStrong,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, TacticalBorder),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column {
                            Text(
                                text = stringResource(R.string.hud_score_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                            )
                            Text(
                                text = state.score.toString().padStart(5, '0'),
                                style = MaterialTheme.typography.headlineMedium,
                                color = NeonCyan,
                                modifier = Modifier.testTag("hud_score_text"),
                            )
                        }
                        Column {
                            Text(
                                text = stringResource(R.string.hud_wave_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                            )
                            Text(
                                text = "${state.wave}",
                                style = MaterialTheme.typography.headlineMedium,
                                color = NeonGreen,
                                modifier = Modifier.testTag("hud_wave_text"),
                            )
                        }
                    }

                    // Shield bar
                    val shieldFraction = (state.shield / 100f).coerceIn(0f, 1f)
                    val shieldColor = when {
                        state.shield > 60 -> NeonGreen
                        state.shield > 30 -> WarningAmber
                        else -> DangerRed
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Shield,
                            contentDescription = stringResource(R.string.hud_shield_label),
                            tint = shieldColor,
                            modifier = Modifier.size(16.dp),
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(AbyssBlack.copy(alpha = 0.8f))
                                .border(1.dp, shieldColor.copy(alpha = 0.45f), RoundedCornerShape(4.dp)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(shieldFraction)
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(shieldColor),
                            )
                        }
                        Text(
                            text = "${state.shield}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = shieldColor,
                            modifier = Modifier.testTag("hud_shield_text"),
                        )
                    }

                    // 12-round ammo pips
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        for (i in 0 until state.maxAmmo) {
                            val active = i < state.ammo && !state.isReloading
                            Box(
                                modifier = Modifier
                                    .width(7.dp)
                                    .height(10.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(
                                        when {
                                            state.isReloading -> WarningAmber.copy(alpha = 0.45f)
                                            active -> NeonCyan
                                            else -> TextSecondary.copy(alpha = 0.2f)
                                        }
                                    ),
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (state.isReloading) {
                                "..."
                            } else {
                                "${state.ammo}/${state.maxAmmo}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.isReloading) WarningAmber else TextPrimary,
                            modifier = Modifier.testTag("hud_ammo_text"),
                        )
                    }
                }
            }

            // Compact quick utility buttons row
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = TacticalPanel,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, TacticalBorder),
                ) {
                    IconButton(
                        onClick = onToggleSound,
                        modifier = Modifier.testTag("sound_toggle_button"),
                    ) {
                        Icon(
                            imageVector = if (state.isSoundEnabled) {
                                Icons.AutoMirrored.Filled.VolumeUp
                            } else {
                                Icons.AutoMirrored.Filled.VolumeOff
                            },
                            contentDescription = stringResource(
                                if (state.isSoundEnabled) R.string.hud_sound_on_desc else R.string.hud_sound_off_desc
                            ),
                            tint = if (state.isSoundEnabled) NeonCyan else TextSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Surface(
                    color = TacticalPanel,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, if (state.hasGpsFix) NeonGreen.copy(alpha = 0.7f) else WarningAmber.copy(alpha = 0.7f)),
                ) {
                    Text(
                        text = stringResource(R.string.hud_azimuth_label, state.azimuthDeg.toInt()),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.hasGpsFix) NeonGreen else WarningAmber,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    )
                }
                Surface(
                    onClick = onExpandFrontier,
                    color = TacticalPanelStrong,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, WarriorEmerald),
                    modifier = Modifier.testTag("expand_frontier_button"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.OpenInFull,
                            contentDescription = stringResource(R.string.hud_expand_desc),
                            tint = WarriorEmerald,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.expand_frontier_button),
                            style = MaterialTheme.typography.labelSmall,
                            color = WarriorEmerald,
                        )
                    }
                }
            }

            // Compact frontier & remaining targets pills
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    color = TacticalPanel,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, FrontierPortalCyan.copy(alpha = 0.6f)),
                ) {
                    Text(
                        text = stringResource(R.string.hud_frontier_badge, state.frontierLevel),
                        style = MaterialTheme.typography.labelSmall,
                        color = FrontierPortalCyan,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Surface(
                    color = TacticalPanel,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, TacticalBorder),
                ) {
                    Text(
                        text = stringResource(R.string.hud_drones_left, state.dronesRemainingInWave),
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        // Top-right Expandable Circular GPS Minimap + bases count
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            CircularGpsMinimap(
                state = state,
                onExpand = onExpandMap,
                diameter = 104.dp,
            )
            Surface(
                color = TacticalPanel,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, FrontierPortalCyan.copy(alpha = 0.45f)),
            ) {
                Text(
                    text = stringResource(R.string.hud_anchors_count, state.anchorsCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = FrontierPortalCyan,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
fun BottomCombatControls(
    state: GameUiState,
    onFire: () -> Unit,
    onReload: () -> Unit,
    onToggleDeployMode: () -> Unit,
    onSelectDeployType: (DeploySelection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val fireInteraction = remember { MutableInteractionSource() }
    val isPressed by fireInteraction.collectIsPressedAsState()
    val fireScale by animateFloatAsState(
        targetValue = if (isPressed) 0.90f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 500f),
        label = "fire_scale",
    )

    val fireRingColor = when {
        state.isDeployMode -> NeonGreen
        state.isReloading -> WarningAmber
        state.hasTargetLock -> DangerRed
        else -> NeonCyan
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Real-space deployment selector bar when user enters COLOCAR mode
        AnimatedVisibility(
            visible = state.isDeployMode,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
        ) {
            Surface(
                color = TacticalPanelStrong,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.5.dp, NeonGreen),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.hud_deploy_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonGreen,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DeployChip(
                            label = stringResource(R.string.hud_deploy_portal),
                            accent = FrontierPortalCyan,
                            selected = state.deploySelection == DeploySelection.PORTAL,
                            onClick = { onSelectDeployType(DeploySelection.PORTAL) },
                            testTag = "deploy_portal_chip",
                        )
                        DeployChip(
                            label = stringResource(R.string.hud_deploy_drone),
                            accent = WarriorEmerald,
                            selected = state.deploySelection == DeploySelection.DRONE,
                            onClick = { onSelectDeployType(DeploySelection.DRONE) },
                            testTag = "deploy_drone_chip",
                        )
                        DeployChip(
                            label = stringResource(R.string.hud_deploy_bandit),
                            accent = WarningAmber,
                            selected = state.deploySelection == DeploySelection.BANDIT,
                            onClick = { onSelectDeployType(DeploySelection.BANDIT) },
                            testTag = "deploy_bandit_chip",
                        )
                        DeployChip(
                            label = stringResource(R.string.hud_deploy_warrior),
                            accent = BanditMagenta,
                            selected = state.deploySelection == DeploySelection.WARRIOR,
                            onClick = { onSelectDeployType(DeploySelection.WARRIOR) },
                            testTag = "deploy_warrior_chip",
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            // Bottom-left: status pill + Reload & Deploy buttons
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.Start,
            ) {
                if (state.hasTargetLock && !state.isReloading && !state.isDeployMode) {
                    Surface(
                        color = DangerRed.copy(alpha = 0.24f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.5.dp, WarningAmber),
                    ) {
                        Text(
                            text = if (state.lockedDistanceMeters > 0f && state.lockedDroneType != null) {
                                stringResource(
                                    R.string.ar_locked_distance,
                                    state.lockedDroneType.displayNamePt,
                                    state.lockedDistanceMeters,
                                    state.lockedEnemyState ?: "ALVO",
                                )
                            } else {
                                stringResource(R.string.lock_on_fire_hint)
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = WarningAmber,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                } else if (state.isReloading && !state.isDeployMode) {
                    Surface(
                        color = WarningAmber.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, WarningAmber),
                    ) {
                        Text(
                            text = stringResource(R.string.hud_reloading),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = WarningAmber,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = onReload,
                        color = TacticalPanelStrong,
                        shape = CircleShape,
                        border = BorderStroke(1.5.dp, if (state.ammo < state.maxAmmo) WarningAmber else TacticalBorder),
                        modifier = Modifier
                            .size(56.dp)
                            .testTag("reload_button"),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = stringResource(R.string.hud_reload_desc),
                                tint = if (state.ammo < state.maxAmmo) WarningAmber else NeonCyan,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }

                    Surface(
                        onClick = onToggleDeployMode,
                        color = if (state.isDeployMode) NeonGreen else TacticalPanelStrong,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(
                            width = 1.5.dp,
                            color = if (state.isDeployMode) NeonGreen else FrontierPortalCyan,
                        ),
                        modifier = Modifier
                            .height(52.dp)
                            .testTag("deploy_mode_button"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = if (state.isDeployMode) {
                                    Icons.Filled.Check
                                } else {
                                    Icons.Filled.AddLocationAlt
                                },
                                contentDescription = stringResource(R.string.hud_deploy_desc),
                                tint = if (state.isDeployMode) AbyssBlack else FrontierPortalCyan,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = stringResource(
                                    if (state.isDeployMode) {
                                        R.string.hud_deploy_done
                                    } else {
                                        R.string.hud_deploy_button
                                    }
                                ),
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (state.isDeployMode) AbyssBlack else FrontierPortalCyan,
                            )
                        }
                    }
                }
            }

            // Bottom-right Large Ergonomic Fire Trigger Button
            Box(
                modifier = Modifier
                    .scale(fireScale)
                    .size(102.dp)
                    .clip(CircleShape)
                    .background(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                fireRingColor.copy(alpha = if (isPressed) 0.55f else 0.30f),
                                TacticalPanelStrong,
                            )
                        )
                    )
                    .border(
                        width = if (state.hasTargetLock || state.isDeployMode) 3.5.dp else 2.5.dp,
                        color = fireRingColor,
                        shape = CircleShape,
                    )
                    .clickable(
                        interactionSource = fireInteraction,
                        indication = null,
                        onClick = onFire,
                    )
                    .testTag("fire_button"),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(74.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, fireRingColor.copy(alpha = 0.55f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (state.isDeployMode) Icons.Filled.Check else Icons.Filled.GpsFixed,
                        contentDescription = stringResource(R.string.hud_fire_desc),
                        tint = fireRingColor,
                        modifier = Modifier.size(38.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DeployChip(
    label: String,
    accent: Color,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    Surface(
        onClick = onClick,
        color = if (selected) accent.copy(alpha = 0.24f) else AbyssBlack.copy(alpha = 0.65f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(if (selected) 1.8.dp else 1.dp, if (selected) accent else accent.copy(alpha = 0.45f)),
        modifier = Modifier
            .height(48.dp)
            .testTag(testTag),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = if (selected) accent else TextSecondary,
            )
        }
    }
}
