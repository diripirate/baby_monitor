package com.babymonitor.core.protocol

import com.babymonitor.core.model.MonitoringState
import com.babymonitor.core.model.MonitoringType
import com.babymonitor.core.model.RemoteConfig
import com.babymonitor.core.model.TelemetryPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolCodecTest {

    @Test
    fun remoteConfig_roundTripsAllFields() {
        val original = RemoteConfig(
            soundThresholdDb = 75,
            motionThresholdPercent = 25,
            monitoringType = MonitoringType.MOTION_ONLY,
            alertsEnabled = false,
            autoStreamAudioOnAlarm = false,
            isBlackScreenEnabled = true,
            configId = 42L
        )

        val encoded = ProtocolCodec.encodeConfig(original)
        val decoded = ProtocolCodec.decodeConfig(encoded)

        assertEquals(original, decoded)
    }

    @Test
    fun remoteConfig_clampsOutOfRangeValues() {
        val original = RemoteConfig(
            soundThresholdDb = 120,
            motionThresholdPercent = 1,
            monitoringType = MonitoringType.SOUND_ONLY
        )

        val decoded = ProtocolCodec.decodeConfig(ProtocolCodec.encodeConfig(original))

        assertEquals(RemoteConfig.MAX_SOUND_THRESHOLD_DB, decoded.soundThresholdDb)
        assertEquals(RemoteConfig.MIN_MOTION_THRESHOLD_PERCENT, decoded.motionThresholdPercent)
        assertEquals(MonitoringType.SOUND_ONLY, decoded.monitoringType)
    }

    @Test
    fun remoteConfig_fallsBackOnPartialOrUnknownPayload() {
        val fallback = RemoteConfig(
            soundThresholdDb = 70,
            motionThresholdPercent = 20,
            monitoringType = MonitoringType.SOUND_ONLY,
            alertsEnabled = false,
            autoStreamAudioOnAlarm = false,
            isBlackScreenEnabled = true,
            configId = 9L
        )

        val partial = "soundDb=55\ntype=INVALID\nunknownKey=foo".toByteArray(Charsets.UTF_8)
        val decoded = ProtocolCodec.decodeConfig(partial, fallback)

        assertEquals(55, decoded.soundThresholdDb)
        assertEquals(20, decoded.motionThresholdPercent)
        assertEquals(MonitoringType.SOUND_ONLY, decoded.monitoringType)
        assertFalse(decoded.alertsEnabled)
        assertFalse(decoded.autoStreamAudioOnAlarm)
        assertTrue(decoded.isBlackScreenEnabled)
        assertEquals(9L, decoded.configId)
    }

    @Test
    fun telemetryPayload_roundTripsAllFields() {
        val state = MonitoringState(
            isRunning = true,
            isAudioStreaming = true,
            isVideoStreaming = false,
            currentDb = 58,
            currentMotionPercent = 12,
            soundThresholdDb = 60,
            motionThresholdPercent = 30,
            monitoringType = MonitoringType.BOTH,
            alertsEnabled = true,
            autoStreamAudioOnAlarm = false,
            isTorchOn = true,
            isBackCamera = false,
            isBlackScreenEnabled = true,
            babyHasCamera = true
        )
        val payload = state.toTelemetryPayload(babyHasCamera = true, appliedConfigId = 7L)

        val decoded = ProtocolCodec.decodeTelemetry(ProtocolCodec.encodeTelemetry(payload))

        assertEquals(payload, decoded)
    }

    @Test
    fun telemetryPayload_handlesWatchWithoutCamera() {
        val payload = TelemetryPayload(
            currentDb = 48,
            currentMotionPercent = 0,
            soundThresholdDb = 55,
            monitoringType = MonitoringType.SOUND_ONLY,
            alertsEnabled = true,
            autoStreamAudioOnAlarm = true,
            babyHasCamera = false,
            appliedConfigId = 3L
        )

        val decoded = ProtocolCodec.decodeTelemetry(ProtocolCodec.encodeTelemetry(payload))

        assertFalse(decoded.babyHasCamera)
        assertEquals(MonitoringType.SOUND_ONLY, decoded.monitoringType)
        assertEquals(48, decoded.currentDb)
        assertEquals(55, decoded.soundThresholdDb)
        assertEquals(3L, decoded.appliedConfigId)
    }
}
