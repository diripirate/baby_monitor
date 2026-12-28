package com.babymonitor.mobile.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NightlightRound
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.babymonitor.core.model.MonitoringState
import com.babymonitor.core.model.MonitoringType
import com.babymonitor.core.model.RemoteConfig
import kotlin.math.roundToInt

@Composable
fun ParentScreen(
    state: MonitoringState,
    onToggleListen: () -> Unit,
    onConfigChange: (RemoteConfig) -> Unit,
    onToggleTorch: () -> Unit,
    onSwitchCamera: () -> Unit,
    onExit: () -> Unit
) {
    val buttonColor by animateColorAsState(
        targetValue = if (state.isAudioStreaming) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        label = "listen_btn_color"
    )

    var soundDb by remember { mutableFloatStateOf(state.soundThresholdDb.toFloat()) }
    var motionPercent by remember { mutableFloatStateOf(state.motionThresholdPercent.toFloat()) }

    LaunchedEffect(state.soundThresholdDb) {
        soundDb = state.soundThresholdDb.toFloat()
    }
    LaunchedEffect(state.motionThresholdPercent) {
        motionPercent = state.motionThresholdPercent.toFloat()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Modo Padre",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )
            Badge(
                containerColor = when {
                    !state.isRemoteConnected -> Color.Gray
                    !state.alertsEnabled -> Color(0xFFFFA000)
                    else -> Color(0xFF4CAF50)
                }
            ) {
                Text(
                    text = when {
                        !state.isRemoteConnected -> "ESPERANDO"
                        !state.alertsEnabled -> "EN PAUSA"
                        else -> "CONECTADO"
                    },
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }

        Text(
            text = if (state.babyHasCamera)
                "Controla el dispositivo de la habitación del bebé en remoto"
            else
                "El reloj está vigilando la habitación del bebé",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Live Telemetry Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (state.monitoringType != MonitoringType.MOTION_ONLY) {
                    Text(
                        text = "Nivel de ruido en la habitación",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "${state.currentDb} dB",
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (state.currentDb >= state.soundThresholdDb) Color.Red else MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { (state.currentDb / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp),
                        color = if (state.currentDb >= state.soundThresholdDb) Color.Red else MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Umbral configurado: ${state.soundThresholdDb} dB",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                if (state.babyHasCamera && state.monitoringType != MonitoringType.SOUND_ONLY) {
                    if (state.monitoringType == MonitoringType.BOTH) {
                        Spacer(modifier = Modifier.height(12.dp))
                    }
                    Text(
                        text = "Movimiento: ${state.currentMotionPercent}% (umbral ${state.motionThresholdPercent}%)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { (state.currentMotionPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp),
                        color = if (state.currentMotionPercent >= state.motionThresholdPercent) Color.Red else MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Live Audio Button
        Button(
            onClick = onToggleListen,
            modifier = Modifier.size(136.dp),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = buttonColor)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = if (state.isAudioStreaming) Icons.Default.Mic else Icons.Default.Hearing,
                    contentDescription = null,
                    modifier = Modifier.size(40.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (state.isAudioStreaming) "Detener\nEscucha" else "Escuchar\nDirecto",
                    textAlign = TextAlign.Center,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = if (state.isAudioStreaming)
                "Transmitiendo audio en tiempo real desde la habitación"
            else
                "Pulsa para escuchar en directo en cualquier momento",
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        Spacer(modifier = Modifier.height(20.dp))

        // Remote Baby Device Configuration Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Configuración del dispositivo del bebé",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Mode Selection (Audio / Video / Both)
                Text(
                    text = "Modo de monitorización",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        modifier = Modifier.weight(1f),
                        enabled = state.babyHasCamera,
                        selected = state.monitoringType == MonitoringType.BOTH,
                        onClick = {
                            onConfigChange(state.toRemoteConfig().copy(monitoringType = MonitoringType.BOTH))
                        },
                        label = { Text("Audio + Vídeo", fontSize = 11.sp, maxLines = 1) }
                    )
                    FilterChip(
                        modifier = Modifier.weight(1f),
                        selected = state.monitoringType == MonitoringType.SOUND_ONLY,
                        onClick = {
                            onConfigChange(state.toRemoteConfig().copy(monitoringType = MonitoringType.SOUND_ONLY))
                        },
                        label = { Text("Solo Audio", fontSize = 11.sp, maxLines = 1) }
                    )
                    FilterChip(
                        modifier = Modifier.weight(1f),
                        enabled = state.babyHasCamera,
                        selected = state.monitoringType == MonitoringType.MOTION_ONLY,
                        onClick = {
                            onConfigChange(state.toRemoteConfig().copy(monitoringType = MonitoringType.MOTION_ONLY))
                        },
                        label = { Text("Solo Vídeo", fontSize = 11.sp, maxLines = 1) }
                    )
                }

                if (!state.babyHasCamera) {
                    Text(
                        text = "El reloj en la habitación no tiene cámara, por lo que funciona en modo Solo Audio.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Sound threshold slider
                if (state.monitoringType != MonitoringType.MOTION_ONLY) {
                    Text(
                        text = "Umbral de sonido: ${soundDb.roundToInt()} dB",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Más bajo = más sensible a ruidos suaves",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = soundDb,
                        onValueChange = { soundDb = it },
                        onValueChangeFinished = {
                            onConfigChange(state.toRemoteConfig().copy(soundThresholdDb = soundDb.roundToInt()))
                        },
                        valueRange = RemoteConfig.MIN_SOUND_THRESHOLD_DB.toFloat()..RemoteConfig.MAX_SOUND_THRESHOLD_DB.toFloat(),
                        steps = 9
                    )
                }

                // Motion threshold slider (when baby device has a camera)
                if (state.babyHasCamera && state.monitoringType != MonitoringType.SOUND_ONLY) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Umbral de movimiento: ${motionPercent.roundToInt()}%",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Slider(
                        value = motionPercent,
                        onValueChange = { motionPercent = it },
                        onValueChangeFinished = {
                            onConfigChange(state.toRemoteConfig().copy(motionThresholdPercent = motionPercent.roundToInt()))
                        },
                        valueRange = RemoteConfig.MIN_MOTION_THRESHOLD_PERCENT.toFloat()..RemoteConfig.MAX_MOTION_THRESHOLD_PERCENT.toFloat(),
                        steps = 8
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Alerts enabled toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "Alertas activas", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = "Pausa o reactiva las notificaciones sin apagar el monitor",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.alertsEnabled,
                        onCheckedChange = { enabled ->
                            onConfigChange(state.toRemoteConfig().copy(alertsEnabled = enabled))
                        }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Auto-stream audio on alarm toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "Auto-escucha al detectar ruido", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = "Abre el audio automáticamente cuando salta una alarma",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = state.autoStreamAudioOnAlarm,
                        onCheckedChange = { enabled ->
                            onConfigChange(state.toRemoteConfig().copy(autoStreamAudioOnAlarm = enabled))
                        }
                    )
                }

                // Remote camera/screen controls when baby device has camera
                if (state.babyHasCamera) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilledTonalButton(
                            onClick = onToggleTorch,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (state.isTorchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                                contentDescription = null
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (state.isTorchOn) "Linterna ON" else "Linterna", fontSize = 12.sp)
                        }
                        FilledTonalButton(
                            onClick = onSwitchCamera,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(imageVector = Icons.Default.Cameraswitch, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (state.isBackCamera) "Trasera" else "Frontal", fontSize = 12.sp)
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            onConfigChange(state.toRemoteConfig().copy(isBlackScreenEnabled = !state.isBlackScreenEnabled))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(imageVector = Icons.Default.NightlightRound, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            if (state.isBlackScreenEnabled) "Desactivar Pantalla Negra OLED"
                            else "Activar Pantalla Negra OLED"
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Exit / Disconnect button
        Button(
            onClick = onExit,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(imageVector = Icons.Default.PowerSettingsNew, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Cerrar y Desconectar", fontSize = 16.sp)
        }
    }
}
