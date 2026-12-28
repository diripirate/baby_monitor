package com.babymonitor.core.model

/**
 * Roles for devices in the baby monitor system.
 */
enum class DeviceRole {
    BABY,       // Device is in the baby's room (transmitting audio/video, detecting alerts)
    PARENT,     // Device is with the parent (receiving alerts, listening/watching stream)
    UNSELECTED
}

/**
 * Monitoring mode for the baby station.
 */
enum class MonitoringType {
    SOUND_ONLY,
    MOTION_ONLY,
    BOTH
}

/**
 * Types of alarms triggered by the baby station.
 */
enum class AlertType {
    SOUND,
    MOTION
}

/**
 * Remote configuration sent from a parent device to the baby device.
 */
data class RemoteConfig(
    val soundThresholdDb: Int = 65,
    val motionThresholdPercent: Int = 15,
    val monitoringType: MonitoringType = MonitoringType.BOTH,
    val alertsEnabled: Boolean = true,
    val autoStreamAudioOnAlarm: Boolean = true,
    val isBlackScreenEnabled: Boolean = false,
    val configId: Long = 0L
) {
    fun normalized(): RemoteConfig = copy(
        soundThresholdDb = soundThresholdDb.coerceIn(MIN_SOUND_THRESHOLD_DB, MAX_SOUND_THRESHOLD_DB),
        motionThresholdPercent = motionThresholdPercent.coerceIn(MIN_MOTION_THRESHOLD_PERCENT, MAX_MOTION_THRESHOLD_PERCENT)
    )

    companion object {
        const val MIN_SOUND_THRESHOLD_DB = 40
        const val MAX_SOUND_THRESHOLD_DB = 90
        const val SOUND_THRESHOLD_STEP = 5

        const val MIN_MOTION_THRESHOLD_PERCENT = 5
        const val MAX_MOTION_THRESHOLD_PERCENT = 50
        const val MOTION_THRESHOLD_STEP = 5
    }
}

/**
 * Telemetry and current configuration snapshot sent from the baby device to the parent device.
 */
data class TelemetryPayload(
    val currentDb: Int = 0,
    val currentMotionPercent: Int = 0,
    val soundThresholdDb: Int = 65,
    val motionThresholdPercent: Int = 15,
    val monitoringType: MonitoringType = MonitoringType.BOTH,
    val alertsEnabled: Boolean = true,
    val autoStreamAudioOnAlarm: Boolean = true,
    val isAudioStreaming: Boolean = false,
    val isVideoStreaming: Boolean = false,
    val isTorchOn: Boolean = false,
    val isBackCamera: Boolean = true,
    val isBlackScreenEnabled: Boolean = false,
    val babyHasCamera: Boolean = true,
    val appliedConfigId: Long = 0L
)

/**
 * Telemetry and state shared between devices.
 */
data class MonitoringState(
    val isRunning: Boolean = false,
    val isAudioStreaming: Boolean = false,
    val isVideoStreaming: Boolean = false,
    val currentDb: Int = 0,
    val currentMotionPercent: Int = 0,
    val soundThresholdDb: Int = 65,
    val motionThresholdPercent: Int = 15,
    val monitoringType: MonitoringType = MonitoringType.BOTH,
    val alertsEnabled: Boolean = true,
    val autoStreamAudioOnAlarm: Boolean = true,
    val isTorchOn: Boolean = false,
    val isBackCamera: Boolean = true,
    val isBlackScreenEnabled: Boolean = false,
    val babyHasCamera: Boolean = true,
    val isRemoteConnected: Boolean = false
) {
    fun toRemoteConfig(configId: Long = 0L): RemoteConfig = RemoteConfig(
        soundThresholdDb = soundThresholdDb,
        motionThresholdPercent = motionThresholdPercent,
        monitoringType = monitoringType,
        alertsEnabled = alertsEnabled,
        autoStreamAudioOnAlarm = autoStreamAudioOnAlarm,
        isBlackScreenEnabled = isBlackScreenEnabled,
        configId = configId
    ).normalized()

    fun toTelemetryPayload(
        babyHasCamera: Boolean = this.babyHasCamera,
        appliedConfigId: Long = 0L
    ): TelemetryPayload = TelemetryPayload(
        currentDb = currentDb,
        currentMotionPercent = currentMotionPercent,
        soundThresholdDb = soundThresholdDb,
        motionThresholdPercent = motionThresholdPercent,
        monitoringType = monitoringType,
        alertsEnabled = alertsEnabled,
        autoStreamAudioOnAlarm = autoStreamAudioOnAlarm,
        isAudioStreaming = isAudioStreaming,
        isVideoStreaming = isVideoStreaming,
        isTorchOn = isTorchOn,
        isBackCamera = isBackCamera,
        isBlackScreenEnabled = isBlackScreenEnabled,
        babyHasCamera = babyHasCamera,
        appliedConfigId = appliedConfigId
    )
}
