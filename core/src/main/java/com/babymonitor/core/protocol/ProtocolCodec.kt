package com.babymonitor.core.protocol

import com.babymonitor.core.model.MonitoringType
import com.babymonitor.core.model.RemoteConfig
import com.babymonitor.core.model.TelemetryPayload

/**
 * Lightweight, dependency-free UTF-8 key=value serializer for Wearable Data Layer messages.
 * Keeps payloads small (< 200 bytes) for reliable Bluetooth LE transport and easy unit testing.
 */
object ProtocolCodec {

    fun encodeConfig(config: RemoteConfig): ByteArray {
        val normalized = config.normalized()
        return buildString {
            append("soundDb=").append(normalized.soundThresholdDb).append('\n')
            append("motionPct=").append(normalized.motionThresholdPercent).append('\n')
            append("type=").append(normalized.monitoringType.name).append('\n')
            append("alerts=").append(normalized.alertsEnabled).append('\n')
            append("autoAudio=").append(normalized.autoStreamAudioOnAlarm).append('\n')
            append("blackScreen=").append(normalized.isBlackScreenEnabled).append('\n')
            append("configId=").append(normalized.configId)
        }.toByteArray(Charsets.UTF_8)
    }

    fun decodeConfig(data: ByteArray, fallback: RemoteConfig = RemoteConfig()): RemoteConfig {
        val map = parseKeyValueMap(data)
        return RemoteConfig(
            soundThresholdDb = map["soundDb"]?.toIntOrNull() ?: fallback.soundThresholdDb,
            motionThresholdPercent = map["motionPct"]?.toIntOrNull() ?: fallback.motionThresholdPercent,
            monitoringType = parseMonitoringType(map["type"], fallback.monitoringType),
            alertsEnabled = map["alerts"]?.toBooleanStrictOrNull() ?: fallback.alertsEnabled,
            autoStreamAudioOnAlarm = map["autoAudio"]?.toBooleanStrictOrNull() ?: fallback.autoStreamAudioOnAlarm,
            isBlackScreenEnabled = map["blackScreen"]?.toBooleanStrictOrNull() ?: fallback.isBlackScreenEnabled,
            configId = map["configId"]?.toLongOrNull() ?: fallback.configId
        ).normalized()
    }

    fun encodeTelemetry(payload: TelemetryPayload): ByteArray {
        return buildString {
            append("db=").append(payload.currentDb.coerceIn(0, 100)).append('\n')
            append("motion=").append(payload.currentMotionPercent.coerceIn(0, 100)).append('\n')
            append("soundDb=").append(payload.soundThresholdDb).append('\n')
            append("motionPct=").append(payload.motionThresholdPercent).append('\n')
            append("type=").append(payload.monitoringType.name).append('\n')
            append("alerts=").append(payload.alertsEnabled).append('\n')
            append("autoAudio=").append(payload.autoStreamAudioOnAlarm).append('\n')
            append("audioStream=").append(payload.isAudioStreaming).append('\n')
            append("videoStream=").append(payload.isVideoStreaming).append('\n')
            append("torch=").append(payload.isTorchOn).append('\n')
            append("backCam=").append(payload.isBackCamera).append('\n')
            append("blackScreen=").append(payload.isBlackScreenEnabled).append('\n')
            append("hasCamera=").append(payload.babyHasCamera).append('\n')
            append("appliedConfigId=").append(payload.appliedConfigId)
        }.toByteArray(Charsets.UTF_8)
    }

    fun decodeTelemetry(data: ByteArray, fallback: TelemetryPayload = TelemetryPayload()): TelemetryPayload {
        val map = parseKeyValueMap(data)
        return TelemetryPayload(
            currentDb = (map["db"]?.toIntOrNull() ?: fallback.currentDb).coerceIn(0, 100),
            currentMotionPercent = (map["motion"]?.toIntOrNull() ?: fallback.currentMotionPercent).coerceIn(0, 100),
            soundThresholdDb = (map["soundDb"]?.toIntOrNull() ?: fallback.soundThresholdDb)
                .coerceIn(RemoteConfig.MIN_SOUND_THRESHOLD_DB, RemoteConfig.MAX_SOUND_THRESHOLD_DB),
            motionThresholdPercent = (map["motionPct"]?.toIntOrNull() ?: fallback.motionThresholdPercent)
                .coerceIn(RemoteConfig.MIN_MOTION_THRESHOLD_PERCENT, RemoteConfig.MAX_MOTION_THRESHOLD_PERCENT),
            monitoringType = parseMonitoringType(map["type"], fallback.monitoringType),
            alertsEnabled = map["alerts"]?.toBooleanStrictOrNull() ?: fallback.alertsEnabled,
            autoStreamAudioOnAlarm = map["autoAudio"]?.toBooleanStrictOrNull() ?: fallback.autoStreamAudioOnAlarm,
            isAudioStreaming = map["audioStream"]?.toBooleanStrictOrNull() ?: fallback.isAudioStreaming,
            isVideoStreaming = map["videoStream"]?.toBooleanStrictOrNull() ?: fallback.isVideoStreaming,
            isTorchOn = map["torch"]?.toBooleanStrictOrNull() ?: fallback.isTorchOn,
            isBackCamera = map["backCam"]?.toBooleanStrictOrNull() ?: fallback.isBackCamera,
            isBlackScreenEnabled = map["blackScreen"]?.toBooleanStrictOrNull() ?: fallback.isBlackScreenEnabled,
            babyHasCamera = map["hasCamera"]?.toBooleanStrictOrNull() ?: fallback.babyHasCamera,
            appliedConfigId = map["appliedConfigId"]?.toLongOrNull() ?: fallback.appliedConfigId
        )
    }

    private fun parseKeyValueMap(data: ByteArray): Map<String, String> {
        if (data.isEmpty()) return emptyMap()
        val text = data.toString(Charsets.UTF_8)
        val result = mutableMapOf<String, String>()
        for (line in text.lineSequence()) {
            val separatorIndex = line.indexOf('=')
            if (separatorIndex > 0) {
                val key = line.substring(0, separatorIndex).trim()
                val value = line.substring(separatorIndex + 1).trim()
                if (key.isNotEmpty()) {
                    result[key] = value
                }
            }
        }
        return result
    }

    private fun parseMonitoringType(raw: String?, fallback: MonitoringType): MonitoringType {
        if (raw.isNullOrBlank()) return fallback
        return MonitoringType.entries.firstOrNull { it.name == raw } ?: fallback
    }
}
