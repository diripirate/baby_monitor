package com.babymonitor.mobile.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.babymonitor.core.detection.AudioLevelDetector
import com.babymonitor.core.detection.MotionDetector
import com.babymonitor.core.model.DeviceRole
import com.babymonitor.core.model.MonitoringState
import com.babymonitor.core.model.MonitoringType
import com.babymonitor.core.model.RemoteConfig
import com.babymonitor.core.protocol.ProtocolCodec
import com.babymonitor.core.protocol.ProtocolConstants
import com.babymonitor.mobile.MainActivity
import com.babymonitor.mobile.audio.AudioRecorderManager
import com.babymonitor.mobile.audio.AudioTrackPlayer
import com.babymonitor.mobile.camera.CameraMotionStreamer
import com.babymonitor.mobile.communication.MobileWearableManager
import com.google.android.gms.wearable.ChannelClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.InputStream

class BabyMonitorMobileService : LifecycleService() {

    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var wearableManager: MobileWearableManager

    // Audio & Camera components
    private lateinit var audioDetector: AudioLevelDetector
    private lateinit var audioRecorder: AudioRecorderManager
    private lateinit var audioPlayer: AudioTrackPlayer

    private lateinit var motionDetector: MotionDetector
    private var cameraStreamer: CameraMotionStreamer? = null

    private var activeAudioChannel: ChannelClient.Channel? = null
    private var activeVideoChannel: ChannelClient.Channel? = null
    private var telemetryJob: Job? = null

    // Sync tracking to prevent stale telemetry from overwriting recent parent edits
    private var localConfigSequence = 0L
    private var pendingConfigId = 0L
    private var lastConfigSentAtMs = 0L
    private var lastAppliedConfigId = 0L

    companion object {
        const val ACTION_START_BABY_MODE = "action_start_baby_mode"
        const val ACTION_START_PARENT_MODE = "action_start_parent_mode"
        const val ACTION_STOP_SERVICE = "action_stop_service"
        const val ACTION_TOGGLE_LISTEN = "action_toggle_listen"
        const val ACTION_START_AUDIO_STREAM = "action_start_audio_stream"
        const val ACTION_STOP_AUDIO_STREAM = "action_stop_audio_stream"
        const val ACTION_AUDIO_STREAM_READY = "action_audio_stream_ready"
        const val ACTION_START_VIDEO_STREAM = "action_start_video_stream"
        const val ACTION_STOP_VIDEO_STREAM = "action_stop_video_stream"
        const val ACTION_TOGGLE_TORCH = "action_toggle_torch"
        const val ACTION_SWITCH_CAMERA = "action_switch_camera"
        const val ACTION_UPDATE_CONFIG = "action_update_config"
        const val ACTION_TELEMETRY_RECEIVED = "action_telemetry_received"
        const val ACTION_REQUEST_SYNC = "action_request_sync"

        const val EXTRA_CONFIG_BYTES = "extra_config_bytes"
        const val EXTRA_FROM_REMOTE = "extra_from_remote"
        const val EXTRA_TELEMETRY_BYTES = "extra_telemetry_bytes"

        private const val PREFS_NAME = "baby_monitor_mobile_service"
        private const val PREF_ACTIVE_ROLE = "active_role"
        private const val PREF_SOUND_THRESHOLD = "sound_threshold_db"
        private const val PREF_MOTION_THRESHOLD = "motion_threshold_percent"
        private const val PREF_MONITORING_TYPE = "monitoring_type"
        private const val PREF_ALERTS_ENABLED = "alerts_enabled"
        private const val PREF_AUTO_STREAM_AUDIO = "auto_stream_audio"
        private const val PREF_BLACK_SCREEN = "black_screen_enabled"
        private const val PREF_IS_BACK_CAMERA = "is_back_camera"
        private const val PENDING_CONFIG_TIMEOUT_MS = 2500L

        private val _monitoringState = MutableStateFlow(MonitoringState())
        val monitoringState = _monitoringState.asStateFlow()

        var activeRole = DeviceRole.UNSELECTED
            private set
    }

    override fun onCreate() {
        super.onCreate()
        wearableManager = MobileWearableManager(this)
        val savedConfig = loadSavedConfig()
        val savedBackCamera = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getBoolean(PREF_IS_BACK_CAMERA, true)

        _monitoringState.update {
            it.copy(
                soundThresholdDb = savedConfig.soundThresholdDb,
                motionThresholdPercent = savedConfig.motionThresholdPercent,
                monitoringType = savedConfig.monitoringType,
                alertsEnabled = savedConfig.alertsEnabled,
                autoStreamAudioOnAlarm = savedConfig.autoStreamAudioOnAlarm,
                isBlackScreenEnabled = savedConfig.isBlackScreenEnabled,
                isBackCamera = savedBackCamera
            )
        }

        audioDetector = AudioLevelDetector(thresholdDb = savedConfig.soundThresholdDb)
        motionDetector = MotionDetector(sensitivityPercent = savedConfig.motionThresholdPercent)

        audioPlayer = AudioTrackPlayer()

        audioRecorder = AudioRecorderManager(
            audioLevelDetector = audioDetector,
            onLevelUpdate = { db ->
                _monitoringState.update { it.copy(currentDb = db) }
            },
            onAlarmTriggered = {
                handleBabySoundAlarm()
            }
        )

        acquireWakeLock()
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent == null) {
            when (getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(PREF_ACTIVE_ROLE, null)) {
                DeviceRole.BABY.name -> startBabyMode()
                DeviceRole.PARENT.name -> startParentMode()
                else -> {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
            }
            return START_STICKY
        }

        when (intent.action) {
            ACTION_START_BABY_MODE -> startBabyMode()
            ACTION_START_PARENT_MODE -> startParentMode()
            ACTION_STOP_SERVICE -> stopMonitoring()
            ACTION_TOGGLE_LISTEN -> toggleParentListening()
            ACTION_START_AUDIO_STREAM -> startAudioStreamingToWatch()
            ACTION_STOP_AUDIO_STREAM -> stopAudioStreamingToWatch()
            ACTION_AUDIO_STREAM_READY -> {
                val stream = MobileWearableListenerService.pendingAudioInputStream
                MobileWearableListenerService.pendingAudioInputStream = null
                if (stream != null && activeRole == DeviceRole.PARENT) {
                    onAudioStreamReceived(stream)
                } else {
                    try {
                        stream?.close()
                    } catch (_: Exception) {
                    }
                }
            }
            ACTION_START_VIDEO_STREAM -> startVideoStreamingToWatch()
            ACTION_STOP_VIDEO_STREAM -> stopVideoStreamingToWatch()
            ACTION_TOGGLE_TORCH -> toggleTorch()
            ACTION_SWITCH_CAMERA -> switchCamera()
            ACTION_UPDATE_CONFIG -> {
                val bytes = intent.getByteArrayExtra(EXTRA_CONFIG_BYTES)
                val fromRemote = intent.getBooleanExtra(EXTRA_FROM_REMOTE, false)
                if (bytes != null) {
                    val config = ProtocolCodec.decodeConfig(bytes, _monitoringState.value.toRemoteConfig())
                    applyConfigUpdate(config, fromRemote)
                }
            }
            ACTION_TELEMETRY_RECEIVED -> {
                val bytes = intent.getByteArrayExtra(EXTRA_TELEMETRY_BYTES)
                if (bytes != null) {
                    handleTelemetryReceived(bytes)
                }
            }
            ACTION_REQUEST_SYNC -> {
                if (activeRole == DeviceRole.BABY) {
                    pushTelemetryNow()
                }
            }
        }
        return START_STICKY
    }

    private fun startBabyMode() {
        activeRole = DeviceRole.BABY
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putString(PREF_ACTIVE_ROLE, activeRole.name)
            .apply()

        val savedConfig = loadSavedConfig()
        val savedBackCamera = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getBoolean(PREF_IS_BACK_CAMERA, true)

        audioDetector.thresholdDb = savedConfig.soundThresholdDb
        motionDetector.sensitivityPercent = savedConfig.motionThresholdPercent

        _monitoringState.update {
            it.copy(
                isRunning = true,
                isAudioStreaming = false,
                isVideoStreaming = false,
                currentDb = 0,
                currentMotionPercent = 0,
                soundThresholdDb = savedConfig.soundThresholdDb,
                motionThresholdPercent = savedConfig.motionThresholdPercent,
                monitoringType = savedConfig.monitoringType,
                alertsEnabled = savedConfig.alertsEnabled,
                autoStreamAudioOnAlarm = savedConfig.autoStreamAudioOnAlarm,
                isBlackScreenEnabled = savedConfig.isBlackScreenEnabled,
                isBackCamera = savedBackCamera,
                babyHasCamera = true
            )
        }

        startForegroundNotification("Modo Habitación del Bebé activo", buildBabyNotificationText())
        applyBabyDetectorsForCurrentState()
        startTelemetryTicker()
        pushTelemetryNow()
    }

    private fun startParentMode() {
        activeRole = DeviceRole.PARENT
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putString(PREF_ACTIVE_ROLE, activeRole.name)
            .apply()

        pendingConfigId = 0L
        lastConfigSentAtMs = 0L
        telemetryJob?.cancel()
        telemetryJob = null

        _monitoringState.update {
            it.copy(
                isRunning = true,
                isAudioStreaming = false,
                isVideoStreaming = false,
                currentDb = 0,
                currentMotionPercent = 0,
                monitoringType = MonitoringType.SOUND_ONLY,
                babyHasCamera = false,
                isRemoteConnected = false
            )
        }
        startForegroundNotification("Modo Padre activo", "Esperando alertas de la habitación...")
        lifecycleScope.launch {
            wearableManager.sendMessageToWatch(ProtocolConstants.PATH_CMD_REQUEST_SYNC)
        }
    }

    private fun handleBabySoundAlarm() {
        if (activeRole != DeviceRole.BABY) return
        val state = _monitoringState.value
        if (!state.alertsEnabled || state.monitoringType == MonitoringType.MOTION_ONLY) return

        lifecycleScope.launch {
            wearableManager.sendAlert(isSound = true, value = _monitoringState.value.currentDb)
            if (_monitoringState.value.autoStreamAudioOnAlarm && !_monitoringState.value.isAudioStreaming) {
                startAudioStreamingToWatch()
            }
        }
    }

    private fun handleBabyMotionAlarm() {
        if (activeRole != DeviceRole.BABY) return
        val state = _monitoringState.value
        if (!state.alertsEnabled || state.monitoringType == MonitoringType.SOUND_ONLY) return

        lifecycleScope.launch {
            wearableManager.sendAlert(isSound = false, value = _monitoringState.value.currentMotionPercent)
        }
    }

    fun startAudioStreamingToWatch() {
        if (activeRole != DeviceRole.BABY) return
        if (activeAudioChannel != null && audioRecorder.isStreamingAudio) return

        if (!audioRecorder.isRunning) {
            audioRecorder.isSoundDetectionActive =
                _monitoringState.value.alertsEnabled && _monitoringState.value.monitoringType != MonitoringType.MOTION_ONLY
            audioRecorder.start(lifecycleScope)
        }

        lifecycleScope.launch {
            val channel = wearableManager.openStreamChannel(ProtocolConstants.CHANNEL_AUDIO)
            if (channel != null) {
                val out = wearableManager.getChannelOutputStream(channel)
                if (out == null || activeRole != DeviceRole.BABY) {
                    wearableManager.closeChannel(channel)
                    return@launch
                }
                activeAudioChannel?.let { wearableManager.closeChannel(it) }
                activeAudioChannel = channel
                audioRecorder.setStreamingTarget(out)
                audioRecorder.isStreamingAudio = true
                _monitoringState.update { it.copy(isAudioStreaming = true) }
                pushTelemetryNow()
            }
        }
    }

    fun stopAudioStreamingToWatch(sendTelemetryAfter: Boolean = true) {
        audioRecorder.isStreamingAudio = false
        audioRecorder.setStreamingTarget(null)
        activeAudioChannel?.let { wearableManager.closeChannel(it) }
        activeAudioChannel = null
        _monitoringState.update { it.copy(isAudioStreaming = false) }

        if (activeRole == DeviceRole.BABY && _monitoringState.value.monitoringType == MonitoringType.MOTION_ONLY) {
            audioRecorder.stop()
            _monitoringState.update { it.copy(currentDb = 0) }
        }
        if (sendTelemetryAfter && activeRole == DeviceRole.BABY) {
            pushTelemetryNow()
        }
    }

    fun startVideoStreamingToWatch() {
        if (activeRole != DeviceRole.BABY) return
        val streamer = ensureCameraStreamer()
        lifecycleScope.launch {
            val channel = wearableManager.openStreamChannel(ProtocolConstants.CHANNEL_VIDEO)
            if (channel != null) {
                val out = wearableManager.getChannelOutputStream(channel)
                if (out == null || activeRole != DeviceRole.BABY) {
                    wearableManager.closeChannel(channel)
                    return@launch
                }
                activeVideoChannel?.let { wearableManager.closeChannel(it) }
                activeVideoChannel = channel
                streamer.setStreamingTarget(out)
                streamer.isVideoStreaming = true
                _monitoringState.update { it.copy(isVideoStreaming = true) }
                pushTelemetryNow()
            }
        }
    }

    fun stopVideoStreamingToWatch(sendTelemetryAfter: Boolean = true) {
        cameraStreamer?.isVideoStreaming = false
        cameraStreamer?.setStreamingTarget(null)
        activeVideoChannel?.let { wearableManager.closeChannel(it) }
        activeVideoChannel = null
        _monitoringState.update { it.copy(isVideoStreaming = false) }
        if (_monitoringState.value.monitoringType == MonitoringType.SOUND_ONLY) {
            cameraStreamer?.stop()
            cameraStreamer = null
            _monitoringState.update { it.copy(isTorchOn = false, currentMotionPercent = 0) }
        }
        if (sendTelemetryAfter && activeRole == DeviceRole.BABY) {
            pushTelemetryNow()
        }
    }

    fun toggleParentListening() {
        if (activeRole != DeviceRole.PARENT) return
        val currentlyStreaming = _monitoringState.value.isAudioStreaming
        lifecycleScope.launch {
            if (currentlyStreaming) {
                wearableManager.sendMessageToWatch(ProtocolConstants.PATH_CMD_STOP_AUDIO)
                audioPlayer.stopPlayback()
                _monitoringState.update { it.copy(isAudioStreaming = false) }
            } else {
                wearableManager.sendMessageToWatch(ProtocolConstants.PATH_CMD_START_AUDIO)
                _monitoringState.update { it.copy(isAudioStreaming = true) }
            }
        }
    }

    private fun onAudioStreamReceived(inputStream: InputStream) {
        _monitoringState.update { it.copy(isAudioStreaming = true) }
        audioPlayer.startPlayback(inputStream, lifecycleScope) {
            _monitoringState.update { it.copy(isAudioStreaming = false) }
        }
    }

    fun toggleTorch(): Boolean {
        if (activeRole == DeviceRole.PARENT) {
            lifecycleScope.launch {
                wearableManager.sendMessageToWatch(ProtocolConstants.PATH_CMD_TOGGLE_TORCH)
            }
            return _monitoringState.value.isTorchOn
        }
        if (activeRole != DeviceRole.BABY) return false
        val newState = cameraStreamer?.toggleTorch() ?: false
        _monitoringState.update { it.copy(isTorchOn = newState) }
        pushTelemetryNow()
        return newState
    }

    fun switchCamera() {
        if (activeRole == DeviceRole.PARENT) {
            lifecycleScope.launch {
                wearableManager.sendMessageToWatch(ProtocolConstants.PATH_CMD_SWITCH_CAMERA)
            }
            return
        }
        if (activeRole != DeviceRole.BABY) return
        val streamer = cameraStreamer
        if (streamer == null) {
            val nextBackCamera = !_monitoringState.value.isBackCamera
            _monitoringState.update {
                it.copy(
                    isBackCamera = nextBackCamera,
                    isTorchOn = if (!nextBackCamera) false else it.isTorchOn
                )
            }
            saveBackCamera(nextBackCamera)
        } else {
            streamer.switchCamera(this)
            _monitoringState.update {
                it.copy(
                    isBackCamera = streamer.isBackCamera,
                    isTorchOn = streamer.isTorchEnabled
                )
            }
            saveBackCamera(streamer.isBackCamera)
        }
        pushTelemetryNow()
    }

    private fun applyConfigUpdate(rawConfig: RemoteConfig, fromRemote: Boolean) {
        val config = rawConfig.normalized()
        when (activeRole) {
            DeviceRole.BABY -> {
                if (fromRemote && config.configId > 0L) {
                    lastAppliedConfigId = config.configId
                }
                val previousType = _monitoringState.value.monitoringType
                audioDetector.thresholdDb = config.soundThresholdDb
                motionDetector.sensitivityPercent = config.motionThresholdPercent

                _monitoringState.update {
                    it.copy(
                        soundThresholdDb = config.soundThresholdDb,
                        motionThresholdPercent = config.motionThresholdPercent,
                        monitoringType = config.monitoringType,
                        alertsEnabled = config.alertsEnabled,
                        autoStreamAudioOnAlarm = config.autoStreamAudioOnAlarm,
                        isBlackScreenEnabled = config.isBlackScreenEnabled,
                        babyHasCamera = true
                    )
                }
                saveConfig(config)

                if (previousType != config.monitoringType) {
                    if (config.monitoringType == MonitoringType.SOUND_ONLY && _monitoringState.value.isVideoStreaming) {
                        stopVideoStreamingToWatch(sendTelemetryAfter = false)
                    } else if (config.monitoringType == MonitoringType.MOTION_ONLY && _monitoringState.value.isAudioStreaming) {
                        stopAudioStreamingToWatch(sendTelemetryAfter = false)
                    }
                }

                applyBabyDetectorsForCurrentState()
                startForegroundNotification("Modo Habitación del Bebé activo", buildBabyNotificationText())
                pushTelemetryNow()
            }
            DeviceRole.PARENT -> {
                if (fromRemote) return
                val effectiveType = if (_monitoringState.value.babyHasCamera) {
                    config.monitoringType
                } else {
                    MonitoringType.SOUND_ONLY
                }
                val nextId = ++localConfigSequence
                pendingConfigId = nextId
                lastConfigSentAtMs = System.currentTimeMillis()

                val outgoing = config.copy(
                    monitoringType = effectiveType,
                    configId = nextId
                ).normalized()

                _monitoringState.update {
                    it.copy(
                        soundThresholdDb = outgoing.soundThresholdDb,
                        motionThresholdPercent = outgoing.motionThresholdPercent,
                        monitoringType = outgoing.monitoringType,
                        alertsEnabled = outgoing.alertsEnabled,
                        autoStreamAudioOnAlarm = outgoing.autoStreamAudioOnAlarm,
                        isBlackScreenEnabled = outgoing.isBlackScreenEnabled
                    )
                }

                lifecycleScope.launch {
                    wearableManager.sendMessageToWatch(
                        ProtocolConstants.PATH_CONFIG_SYNC,
                        ProtocolCodec.encodeConfig(outgoing)
                    )
                }
            }
            DeviceRole.UNSELECTED -> Unit
        }
    }

    private fun handleTelemetryReceived(bytes: ByteArray) {
        if (activeRole != DeviceRole.PARENT) return
        val current = _monitoringState.value
        val telemetry = ProtocolCodec.decodeTelemetry(
            bytes,
            current.toTelemetryPayload(babyHasCamera = current.babyHasCamera)
        )
        val now = System.currentTimeMillis()
        val acceptConfigFields = pendingConfigId == 0L ||
            telemetry.appliedConfigId == pendingConfigId ||
            (now - lastConfigSentAtMs) > PENDING_CONFIG_TIMEOUT_MS

        if (pendingConfigId != 0L && (telemetry.appliedConfigId == pendingConfigId || (now - lastConfigSentAtMs) > PENDING_CONFIG_TIMEOUT_MS)) {
            pendingConfigId = 0L
        }

        _monitoringState.update { state ->
            state.copy(
                currentDb = telemetry.currentDb,
                currentMotionPercent = telemetry.currentMotionPercent,
                isTorchOn = telemetry.isTorchOn,
                isBackCamera = telemetry.isBackCamera,
                babyHasCamera = telemetry.babyHasCamera,
                isRemoteConnected = true,
                soundThresholdDb = if (acceptConfigFields) telemetry.soundThresholdDb else state.soundThresholdDb,
                motionThresholdPercent = if (acceptConfigFields) telemetry.motionThresholdPercent else state.motionThresholdPercent,
                monitoringType = if (acceptConfigFields) {
                    if (telemetry.babyHasCamera) telemetry.monitoringType else MonitoringType.SOUND_ONLY
                } else {
                    state.monitoringType
                },
                alertsEnabled = if (acceptConfigFields) telemetry.alertsEnabled else state.alertsEnabled,
                autoStreamAudioOnAlarm = if (acceptConfigFields) telemetry.autoStreamAudioOnAlarm else state.autoStreamAudioOnAlarm,
                isBlackScreenEnabled = if (acceptConfigFields) telemetry.isBlackScreenEnabled else state.isBlackScreenEnabled
            )
        }
    }

    private fun applyBabyDetectorsForCurrentState() {
        val state = _monitoringState.value
        val shouldMonitorSound = state.monitoringType != MonitoringType.MOTION_ONLY
        val shouldMonitorMotion = state.monitoringType != MonitoringType.SOUND_ONLY

        // Audio recorder lifecycle
        audioRecorder.isSoundDetectionActive = shouldMonitorSound && state.alertsEnabled
        if (shouldMonitorSound) {
            if (!audioRecorder.isRunning) {
                audioRecorder.start(lifecycleScope)
            }
        } else if (!state.isAudioStreaming) {
            audioRecorder.stop()
            _monitoringState.update { it.copy(currentDb = 0) }
        }

        // Camera lifecycle
        if (shouldMonitorMotion) {
            val streamer = ensureCameraStreamer()
            streamer.isMotionDetectionActive = state.alertsEnabled
        } else {
            cameraStreamer?.isMotionDetectionActive = false
            if (!state.isVideoStreaming) {
                cameraStreamer?.stop()
                cameraStreamer = null
                _monitoringState.update { it.copy(isTorchOn = false, currentMotionPercent = 0) }
            }
        }
    }

    private fun startTelemetryTicker() {
        telemetryJob?.cancel()
        telemetryJob = lifecycleScope.launch {
            while (isActive && activeRole == DeviceRole.BABY) {
                delay(ProtocolConstants.TELEMETRY_INTERVAL_MS)
                sendTelemetrySnapshot()
            }
        }
    }

    private fun pushTelemetryNow() {
        if (activeRole != DeviceRole.BABY) return
        lifecycleScope.launch {
            sendTelemetrySnapshot()
        }
    }

    private suspend fun sendTelemetrySnapshot() {
        if (activeRole != DeviceRole.BABY) return
        val payload = _monitoringState.value.toTelemetryPayload(
            babyHasCamera = true,
            appliedConfigId = lastAppliedConfigId
        )
        wearableManager.sendMessageToWatch(
            ProtocolConstants.PATH_STATUS_TELEMETRY,
            ProtocolCodec.encodeTelemetry(payload)
        )
    }

    private fun buildBabyNotificationText(): String {
        val state = _monitoringState.value
        if (!state.alertsEnabled) {
            return "Alertas en pausa (configurable desde el dispositivo padre)"
        }
        return when (state.monitoringType) {
            MonitoringType.BOTH -> "Sonido (${state.soundThresholdDb} dB) y movimiento (${state.motionThresholdPercent}%)"
            MonitoringType.SOUND_ONLY -> "Solo sonido (umbral ${state.soundThresholdDb} dB)"
            MonitoringType.MOTION_ONLY -> "Solo vídeo/movimiento (umbral ${state.motionThresholdPercent}%)"
        }
    }

    private fun loadSavedConfig(): RemoteConfig {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val typeName = prefs.getString(PREF_MONITORING_TYPE, MonitoringType.BOTH.name)
        val type = MonitoringType.entries.firstOrNull { it.name == typeName } ?: MonitoringType.BOTH
        return RemoteConfig(
            soundThresholdDb = prefs.getInt(PREF_SOUND_THRESHOLD, ProtocolConstants.DEFAULT_SOUND_THRESHOLD_DB),
            motionThresholdPercent = prefs.getInt(PREF_MOTION_THRESHOLD, ProtocolConstants.DEFAULT_MOTION_THRESHOLD_PERCENT),
            monitoringType = type,
            alertsEnabled = prefs.getBoolean(PREF_ALERTS_ENABLED, true),
            autoStreamAudioOnAlarm = prefs.getBoolean(PREF_AUTO_STREAM_AUDIO, true),
            isBlackScreenEnabled = prefs.getBoolean(PREF_BLACK_SCREEN, false)
        ).normalized()
    }

    private fun saveConfig(config: RemoteConfig) {
        val normalized = config.normalized()
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putInt(PREF_SOUND_THRESHOLD, normalized.soundThresholdDb)
            .putInt(PREF_MOTION_THRESHOLD, normalized.motionThresholdPercent)
            .putString(PREF_MONITORING_TYPE, normalized.monitoringType.name)
            .putBoolean(PREF_ALERTS_ENABLED, normalized.alertsEnabled)
            .putBoolean(PREF_AUTO_STREAM_AUDIO, normalized.autoStreamAudioOnAlarm)
            .putBoolean(PREF_BLACK_SCREEN, normalized.isBlackScreenEnabled)
            .apply()
    }

    private fun saveBackCamera(isBackCamera: Boolean) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putBoolean(PREF_IS_BACK_CAMERA, isBackCamera)
            .apply()
    }

    private fun ensureCameraStreamer(): CameraMotionStreamer {
        cameraStreamer?.let { return it }
        return CameraMotionStreamer(
            context = this,
            motionDetector = motionDetector,
            onMotionResult = { result ->
                _monitoringState.update { it.copy(currentMotionPercent = result.changedPercent) }
            },
            onAlarmTriggered = { handleBabyMotionAlarm() }
        ).apply {
            isBackCamera = _monitoringState.value.isBackCamera
            isMotionDetectionActive =
                _monitoringState.value.alertsEnabled && _monitoringState.value.monitoringType != MonitoringType.SOUND_ONLY
            cameraStreamer = this
            startCamera(this@BabyMonitorMobileService)
        }
    }

    fun stopMonitoring() {
        val wasRunning = activeRole != DeviceRole.UNSELECTED
        if (wasRunning) {
            lifecycleScope.launch {
                wearableManager.sendMessageToWatch(ProtocolConstants.PATH_CMD_EXIT)
            }
        }

        telemetryJob?.cancel()
        telemetryJob = null

        audioRecorder.stop()
        audioPlayer.stopPlayback()
        cameraStreamer?.stop()
        cameraStreamer = null

        activeAudioChannel?.let { wearableManager.closeChannel(it) }
        activeAudioChannel = null
        activeVideoChannel?.let { wearableManager.closeChannel(it) }
        activeVideoChannel = null

        releaseWakeLock()
        activeRole = DeviceRole.UNSELECTED
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .remove(PREF_ACTIVE_ROLE)
            .apply()
        _monitoringState.update {
            it.copy(
                isRunning = false,
                isAudioStreaming = false,
                isVideoStreaming = false,
                isTorchOn = false,
                currentDb = 0,
                currentMotionPercent = 0,
                isRemoteConnected = false
            )
        }

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundNotification(title: String, content: String) {
        val stopIntent = Intent(this, BabyMonitorMobileService::class.java).apply {
            action = ACTION_STOP_SERVICE
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val activityIntent = Intent(this, MainActivity::class.java)
        val activityPendingIntent = PendingIntent.getActivity(
            this, 0, activityIntent, PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, ProtocolConstants.CHANNEL_ID_SERVICE)
            .setContentTitle(title)
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
            .setContentIntent(activityPendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Salir y Apagar", stopPendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val serviceType = when (activeRole) {
                DeviceRole.BABY -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                DeviceRole.PARENT -> ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                DeviceRole.UNSELECTED -> ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            }
            startForeground(ProtocolConstants.NOTIFICATION_ID_FOREGROUND_SERVICE, notification, serviceType)
        } else {
            startForeground(ProtocolConstants.NOTIFICATION_ID_FOREGROUND_SERVICE, notification)
        }
    }

    private fun acquireWakeLock() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BabyMonitor:ServiceWakeLock")
        wakeLock?.acquire(24 * 60 * 60 * 1000L) // 24 hours max
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (e: Exception) {
            Log.e("BabyMonitorMobileService", "Error releasing wake lock", e)
        }
        wakeLock = null
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)

            val serviceChannel = NotificationChannel(
                ProtocolConstants.CHANNEL_ID_SERVICE,
                "Monitor de Bebé - Estado",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Notificación persistente mientras el monitor de bebé está en ejecución"
            }

            val alarmChannel = NotificationChannel(
                ProtocolConstants.CHANNEL_ID_ALARM,
                "Monitor de Bebé - Alarmas",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notificaciones de alerta por sonido o movimiento del bebé"
                enableVibration(true)
            }

            manager.createNotificationChannel(serviceChannel)
            manager.createNotificationChannel(alarmChannel)
        }
    }

    override fun onDestroy() {
        stopMonitoring()
        super.onDestroy()
    }
}
