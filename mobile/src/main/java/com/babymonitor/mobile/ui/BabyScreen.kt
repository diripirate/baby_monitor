package com.babymonitor.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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
fun BabyScreen(
    state: MonitoringState,
    onConfigChange: (RemoteConfig) -> Unit,
    onToggleTorch: () -> Unit,
    onSwitchCamera: () -> Unit,
    onExit: () -> Unit
) {
    if (state.isBlackScreenEnabled) {
        // OLED Black Screen mode: minimal battery usage and zero light in the baby's bedroom
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .clickable {
                    onConfigChange(state.toRemoteConfig().copy(isBlackScreenEnabled = false))
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Modo Ahorro Pantalla (Vigilancia activa)\nSe puede configurar desde el dispositivo padre\nToca para ver controles",
                color = Color.DarkGray,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(24.dp)
            )
        }
        return
    }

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
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Habitación del Bebé",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            Badge(
                containerColor = when {
                    !state.isRunning -> Color.Gray
                    !state.alertsEnabled -> Color(0xFFFFA000)
                    else -> Color(0xFF4CAF50)
                }
            ) {
                Text(
                    text = when {
                        !state.isRunning -> "DETENIDO"
                        !state.alertsEnabled -> "EN PAUSA"
                        else -> "ACTIVO"
                    },
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }

        Text(
            text = "Puedes dejar este móvil en la habitación y cambiar cualquier ajuste desde el reloj.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
        )

        Spacer(modifier = Modifier.height(16.dp))

        // Live sensors card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                if (state.monitoringType != MonitoringType.MOTION_ONLY) {
                    Text(
                        text = "Nivel de Ruido en directo: ${state.currentDb} dB",
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { (state.currentDb / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp),
                        color = if (state.currentDb >= soundDb) Color.Red else MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Umbral alarma sonido: ${soundDb.roundToInt()} dB",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (state.monitoringType == MonitoringType.BOTH) {
                    Spacer(modifier = Modifier.height(12.dp))
                }

                if (state.monitoringType != MonitoringType.SOUND_ONLY) {
                    Text(
                        text = "Movimiento en directo: ${state.currentMotionPercent}%",
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { (state.currentMotionPercent / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp),
                        color = if (state.currentMotionPercent >= motionPercent) Color.Red else MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = "Umbral alarma movimiento: ${motionPercent.roundToInt()}%",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Monitoring Mode Selection
        Text(text = "Tipo de Detección", fontWeight = FontWeight.Bold, modifier = Modifier.align(Alignment.Start))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                modifier = Modifier.weight(1f),
                selected = state.monitoringType == MonitoringType.BOTH,
                onClick = {
                    onConfigChange(state.toRemoteConfig().copy(monitoringType = MonitoringType.BOTH))
                },
                label = { Text("Audio + Vídeo", fontSize = 12.sp, maxLines = 1) }
            )
            FilterChip(
                modifier = Modifier.weight(1f),
                selected = state.monitoringType == MonitoringType.SOUND_ONLY,
                onClick = {
                    onConfigChange(state.toRemoteConfig().copy(monitoringType = MonitoringType.SOUND_ONLY))
                },
                label = { Text("Solo Audio", fontSize = 12.sp, maxLines = 1) }
            )
            FilterChip(
                modifier = Modifier.weight(1f),
                selected = state.monitoringType == MonitoringType.MOTION_ONLY,
                onClick = {
                    onConfigChange(state.toRemoteConfig().copy(monitoringType = MonitoringType.MOTION_ONLY))
                },
                label = { Text("Solo Vídeo", fontSize = 12.sp, maxLines = 1) }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Sound Threshold Slider
        if (state.monitoringType != MonitoringType.MOTION_ONLY) {
            Text(
                text = "Umbral de Sonido: ${soundDb.roundToInt()} dB",
                modifier = Modifier.align(Alignment.Start)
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

        // Motion Threshold Slider
        if (state.monitoringType != MonitoringType.SOUND_ONLY) {
            Text(
                text = "Umbral de Movimiento: ${motionPercent.roundToInt()}%",
                modifier = Modifier.align(Alignment.Start)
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

        // Alerts & Auto-Audio Toggles
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "Alertas activas", fontWeight = FontWeight.Medium)
            Switch(
                checked = state.alertsEnabled,
                onCheckedChange = { enabled ->
                    onConfigChange(state.toRemoteConfig().copy(alertsEnabled = enabled))
                }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = "Auto-audio al detectar ruido", fontWeight = FontWeight.Medium)
            Switch(
                checked = state.autoStreamAudioOnAlarm,
                onCheckedChange = { enabled ->
                    onConfigChange(state.toRemoteConfig().copy(autoStreamAudioOnAlarm = enabled))
                }
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Quick Controls: Torch & Camera Switch
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            FilledTonalButton(onClick = onToggleTorch) {
                Icon(
                    imageVector = if (state.isTorchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                    contentDescription = null
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (state.isTorchOn) "Linterna ON" else "Linterna OFF")
            }

            FilledTonalButton(onClick = onSwitchCamera) {
                Icon(imageVector = Icons.Default.Cameraswitch, contentDescription = null)
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (state.isBackCamera) "Cámara Trasera" else "Cámara Frontal")
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Black Screen Mode Button
        OutlinedButton(
            onClick = {
                onConfigChange(state.toRemoteConfig().copy(isBlackScreenEnabled = true))
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(imageVector = Icons.Default.NightlightRound, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Activar Pantalla Negra (Modo Noche OLED)")
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Exit / Stop Button
        Button(
            onClick = onExit,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(imageVector = Icons.Default.PowerSettingsNew, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Cerrar y Detener Monitor", fontSize = 16.sp)
        }
    }
}
