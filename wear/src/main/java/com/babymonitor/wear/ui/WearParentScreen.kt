package com.babymonitor.wear.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.*
import com.babymonitor.core.model.MonitoringState
import com.babymonitor.core.model.MonitoringType
import com.babymonitor.core.model.RemoteConfig

@Composable
fun WearParentScreen(
    state: MonitoringState,
    latestFrame: Bitmap?,
    isVideoFullscreen: Boolean,
    onToggleAudio: () -> Unit,
    onToggleVideo: () -> Unit,
    onToggleVideoFullscreen: () -> Unit,
    onToggleTorch: () -> Unit,
    onSwitchCamera: () -> Unit,
    onConfigChange: (RemoteConfig) -> Unit,
    onExit: () -> Unit
) {
    var isSettingsOpen by remember { mutableStateOf(false) }

    if (isVideoFullscreen) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable(onClick = onToggleVideoFullscreen),
            contentAlignment = Alignment.Center
        ) {
            if (latestFrame != null) {
                Image(
                    bitmap = latestFrame.asImageBitmap(),
                    contentDescription = "Vídeo en directo. Toca para volver a los controles",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = "Conectando vídeo...",
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    color = Color.LightGray
                )
            }
        }
        return
    }

    if (isSettingsOpen) {
        BackHandler { isSettingsOpen = false }
        WearRemoteSettingsView(
            state = state,
            onConfigChange = onConfigChange,
            onBack = { isSettingsOpen = false }
        )
        return
    }

    val modeLabel = when (state.monitoringType) {
        MonitoringType.BOTH -> "Audio + Vídeo"
        MonitoringType.SOUND_ONLY -> "Solo Audio"
        MonitoringType.MOTION_ONLY -> "Solo Vídeo"
    }

    val telemetrySummary = when (state.monitoringType) {
        MonitoringType.MOTION_ONLY -> "Mov ${state.currentMotionPercent}% · $modeLabel"
        MonitoringType.SOUND_ONLY -> "${state.currentDb} dB · $modeLabel"
        MonitoringType.BOTH -> "${state.currentDb} dB · $modeLabel"
    }

    val settingsSummary = when (state.monitoringType) {
        MonitoringType.SOUND_ONLY -> "Audio · ${state.soundThresholdDb} dB"
        MonitoringType.MOTION_ONLY -> "Vídeo · Mov ${state.motionThresholdPercent}%"
        MonitoringType.BOTH -> "${state.soundThresholdDb} dB · Mov ${state.motionThresholdPercent}%"
    }

    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Video Preview (if active and frame available)
        if (state.isVideoStreaming) {
            item {
                Box(
                    modifier = Modifier
                        .size(130.dp)
                        .clip(CircleShape)
                        .background(Color.Black)
                        .clickable(onClick = onToggleVideoFullscreen),
                    contentAlignment = Alignment.Center
                ) {
                    if (latestFrame != null) {
                        Image(
                            bitmap = latestFrame.asImageBitmap(),
                            contentDescription = "Vídeo en directo. Toca para ampliar",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text(
                            text = "Conectando vídeo...",
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                            color = Color.LightGray
                        )
                    }
                }
            }
        } else {
            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (state.alertsEnabled) "Bebé vigilado" else "Alertas en pausa",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (state.alertsEnabled) Color.White else Color(0xFFFFB300)
                    )
                    Text(
                        text = telemetrySummary,
                        fontSize = 11.sp,
                        color = if (state.monitoringType != MonitoringType.MOTION_ONLY && state.currentDb >= state.soundThresholdDb)
                            Color(0xFFFF5252)
                        else
                            Color.LightGray,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        item {
            Spacer(modifier = Modifier.height(6.dp))
        }

        // Live Audio Toggle
        item {
            Chip(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                onClick = onToggleAudio,
                label = {
                    Text(
                        text = if (state.isAudioStreaming) "Silenciar Audio" else "Escuchar Directo",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = if (state.isAudioStreaming)
                    ChipDefaults.chipColors(backgroundColor = Color(0xFFD32F2F))
                else
                    ChipDefaults.primaryChipColors()
            )
        }

        // Live Video Toggle
        item {
            Chip(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                onClick = onToggleVideo,
                label = {
                    Text(
                        text = if (state.isVideoStreaming) "Ocultar Vídeo" else "Ver Vídeo Directo",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = ChipDefaults.secondaryChipColors()
            )
        }

        // Remote Baby Configuration Screen Trigger
        item {
            Chip(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                onClick = { isSettingsOpen = true },
                label = {
                    Text(
                        text = "Ajustes del Bebé",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                secondaryLabel = {
                    Text(
                        text = settingsSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                colors = ChipDefaults.chipColors(backgroundColor = Color(0xFF263238))
            )
        }

        // Remote Torch Toggle
        item {
            CompactChip(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                onClick = onToggleTorch,
                label = {
                    Text(if (state.isTorchOn) "Linterna ON" else "Linterna OFF")
                },
                colors = if (state.isTorchOn)
                    ChipDefaults.chipColors(backgroundColor = Color(0xFFFFA000))
                else
                    ChipDefaults.chipColors()
            )
        }

        // Remote Switch Camera
        item {
            CompactChip(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                onClick = onSwitchCamera,
                label = {
                    Text(if (state.isBackCamera) "Cámara: Trasera" else "Cámara: Frontal")
                },
                colors = ChipDefaults.chipColors()
            )
        }

        item {
            Spacer(modifier = Modifier.height(4.dp))
        }

        // Exit Button
        item {
            CompactChip(
                onClick = onExit,
                label = { Text("Salir", color = Color.White) },
                colors = ChipDefaults.chipColors(backgroundColor = Color(0xFFB00020))
            )
        }
    }
}

@Composable
private fun WearRemoteSettingsView(
    state: MonitoringState,
    onConfigChange: (RemoteConfig) -> Unit,
    onBack: () -> Unit
) {
    ScalingLazyColumn(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Text(
                text = "Ajustes del Bebé",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                textAlign = TextAlign.Center
            )
        }

        // Monitoring Type Section
        item {
            Text(
                text = "Modo de vigilancia",
                fontSize = 11.sp,
                color = Color.LightGray,
                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
            )
        }

        item {
            ModeSelectionChip(
                label = "Audio + Vídeo",
                selected = state.monitoringType == MonitoringType.BOTH,
                onClick = {
                    onConfigChange(state.toRemoteConfig().copy(monitoringType = MonitoringType.BOTH))
                }
            )
        }

        item {
            ModeSelectionChip(
                label = "Solo Audio",
                selected = state.monitoringType == MonitoringType.SOUND_ONLY,
                onClick = {
                    onConfigChange(state.toRemoteConfig().copy(monitoringType = MonitoringType.SOUND_ONLY))
                }
            )
        }

        item {
            ModeSelectionChip(
                label = "Solo Vídeo",
                selected = state.monitoringType == MonitoringType.MOTION_ONLY,
                onClick = {
                    onConfigChange(state.toRemoteConfig().copy(monitoringType = MonitoringType.MOTION_ONLY))
                }
            )
        }

        // Sound Threshold Stepper
        if (state.monitoringType != MonitoringType.MOTION_ONLY) {
            item {
                ThresholdStepper(
                    title = "Umbral Sonido",
                    valueText = "${state.soundThresholdDb} dB",
                    canDecrease = state.soundThresholdDb > RemoteConfig.MIN_SOUND_THRESHOLD_DB,
                    canIncrease = state.soundThresholdDb < RemoteConfig.MAX_SOUND_THRESHOLD_DB,
                    onDecrease = {
                        val next = (state.soundThresholdDb - RemoteConfig.SOUND_THRESHOLD_STEP)
                            .coerceAtLeast(RemoteConfig.MIN_SOUND_THRESHOLD_DB)
                        onConfigChange(state.toRemoteConfig().copy(soundThresholdDb = next))
                    },
                    onIncrease = {
                        val next = (state.soundThresholdDb + RemoteConfig.SOUND_THRESHOLD_STEP)
                            .coerceAtMost(RemoteConfig.MAX_SOUND_THRESHOLD_DB)
                        onConfigChange(state.toRemoteConfig().copy(soundThresholdDb = next))
                    }
                )
            }
        }

        // Motion Threshold Stepper
        if (state.monitoringType != MonitoringType.SOUND_ONLY) {
            item {
                ThresholdStepper(
                    title = "Umbral Movimiento",
                    valueText = "${state.motionThresholdPercent}%",
                    canDecrease = state.motionThresholdPercent > RemoteConfig.MIN_MOTION_THRESHOLD_PERCENT,
                    canIncrease = state.motionThresholdPercent < RemoteConfig.MAX_MOTION_THRESHOLD_PERCENT,
                    onDecrease = {
                        val next = (state.motionThresholdPercent - RemoteConfig.MOTION_THRESHOLD_STEP)
                            .coerceAtLeast(RemoteConfig.MIN_MOTION_THRESHOLD_PERCENT)
                        onConfigChange(state.toRemoteConfig().copy(motionThresholdPercent = next))
                    },
                    onIncrease = {
                        val next = (state.motionThresholdPercent + RemoteConfig.MOTION_THRESHOLD_STEP)
                            .coerceAtMost(RemoteConfig.MAX_MOTION_THRESHOLD_PERCENT)
                        onConfigChange(state.toRemoteConfig().copy(motionThresholdPercent = next))
                    }
                )
            }
        }

        // Alerts Active Toggle
        item {
            ToggleChip(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp),
                checked = state.alertsEnabled,
                onCheckedChange = { enabled ->
                    onConfigChange(state.toRemoteConfig().copy(alertsEnabled = enabled))
                },
                label = { Text("Alertas", fontSize = 12.sp) },
                secondaryLabel = { Text(if (state.alertsEnabled) "Activas" else "En pausa", fontSize = 10.sp) },
                toggleControl = {
                    Switch(checked = state.alertsEnabled)
                }
            )
        }

        // Auto Audio Stream on Alarm Toggle
        item {
            ToggleChip(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp),
                checked = state.autoStreamAudioOnAlarm,
                onCheckedChange = { enabled ->
                    onConfigChange(state.toRemoteConfig().copy(autoStreamAudioOnAlarm = enabled))
                },
                label = { Text("Auto-audio", fontSize = 12.sp) },
                secondaryLabel = { Text(if (state.autoStreamAudioOnAlarm) "Al detectar ruido" else "Manual", fontSize = 10.sp) },
                toggleControl = {
                    Switch(checked = state.autoStreamAudioOnAlarm)
                }
            )
        }

        // Baby Phone OLED Black Screen Toggle
        item {
            ToggleChip(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp),
                checked = state.isBlackScreenEnabled,
                onCheckedChange = { enabled ->
                    onConfigChange(state.toRemoteConfig().copy(isBlackScreenEnabled = enabled))
                },
                label = { Text("Pantalla OLED", fontSize = 12.sp) },
                secondaryLabel = { Text(if (state.isBlackScreenEnabled) "Negra en móvil" else "Encendida", fontSize = 10.sp) },
                toggleControl = {
                    Switch(checked = state.isBlackScreenEnabled)
                }
            )
        }

        item {
            Spacer(modifier = Modifier.height(4.dp))
        }

        item {
            CompactChip(
                onClick = onBack,
                label = { Text("Volver") },
                colors = ChipDefaults.secondaryChipColors()
            )
        }
    }
}

@Composable
private fun ModeSelectionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    CompactChip(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        onClick = onClick,
        label = {
            Text(
                text = if (selected) "✓ $label" else label,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        colors = if (selected)
            ChipDefaults.primaryChipColors()
        else
            ChipDefaults.chipColors()
    )
}

@Composable
private fun ThresholdStepper(
    title: String,
    valueText: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title,
            fontSize = 11.sp,
            color = Color.LightGray
        )
        Spacer(modifier = Modifier.height(2.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CompactButton(
                onClick = onDecrease,
                enabled = canDecrease,
                colors = ButtonDefaults.secondaryButtonColors()
            ) {
                Text("-", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                text = valueText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
            CompactButton(
                onClick = onIncrease,
                enabled = canIncrease,
                colors = ButtonDefaults.secondaryButtonColors()
            ) {
                Text("+", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
