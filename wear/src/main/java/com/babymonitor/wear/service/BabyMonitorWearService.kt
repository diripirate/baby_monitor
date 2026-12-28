package com.babymonitor.wear.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.babymonitor.core.detection.AudioLevelDetector
import com.babymonitor.core.model.DeviceRole
import com.babymonitor.core.model.MonitoringState
import com.babymonitor.core.model.MonitoringType
import com.babymonitor.core.model.RemoteConfig
import com.babymonitor.core.protocol.ProtocolCodec
import com.babymonitor.core.protocol.ProtocolConstants
import com.babymonitor.wear.MainActivity
import com.babymonitor.wear.audio.WearAudioPlayer
import com.babymonitor.wear.audio.WearAudioRecorder
import com.babymonitor.wear.communication.WearManager
import com.google.android.gms.wearable.ChannelClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.InputStream
import java.nio.ByteBuffer

class BabyMonitorWearService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var wearManager: WearManager

    private lateinit var audioDetector: AudioLevelDetector
    private lateinit var audioRecorder: WearAudioRecorder
    private lateinit var audioPlayer: WearAudioPlayer

    private var activeAudioChannel: ChannelClient.Channel? = null
    private var videoJob: Job? = null
    private var telemetryJob: Job? = null
    private var videoWatchRequested = false

    // Sync tracking to prevent stale telemetry from overwriting recent parent edits
    private var localConfigSequence = 0L
    private var pendingConfigId = 0L
    private var lastConfigSentAtMs = 0L
    private var lastAppliedConfigId = 0L

    companion object {
        const val ACTION_START_BABY_MODE = "action_start_baby_mode"
        const val ACTION_START_PARENT_MODE = "action_start_parent_mode"
        const val ACTION_STOP_SERVICE = "action_stop_service"
        const val ACTION_TOGGLE_AUDIO = "action_toggle_audio"
        const val ACTION_TOGGLE_VIDEO = "action_toggle_video"
        const val ACTION_TOGGLE_TORCH = "action_toggle_torch"
        const val ACTION_SWITCH_CAMERA = "action_switch_camera"
        const val ACTION_UPDATE_CONFIG = "action_update_config"
        const val ACTION_TELEMETRY_RECEIVED = "action_telemetry_received"
        const val ACTION_REQUEST_SYNC = "action_request_sync"
        // Fired by WearListenerService when a channel InputStream is ready
        const val ACTION_AUDIO_STREAM_READY = "action_audio_stream_ready"
        const val ACTION_VIDEO_STREAM_READY = "action_video_stream_ready"
        // Fired by WearListenerService in response to phone messages
        const val ACTION_START_AUDIO_STREAM = "action_start_audio_stream"
        const val ACTION_STOP_AUDIO_STREAM = "action_stop_audio_stream"

        const val EXTRA_CONFIG_BYTES = "extra_config_bytes"
        const val EXTRA_FROM_REMOTE = "extra_from_remote"
        const val EXTRA_TELEMETRY_BYTES = "extra_telemetry_bytes"

        private const val PREFS_NAME = "baby_monitor_wear_service"
        private const val PREF_ACTIVE_ROLE = "active_role"
        private const val PREF_SOUND_THRESHOLD = "sound_threshold_db"
        private const val PREF_ALERTS_ENABLED = "alerts_enabled"
        private const val PREF_AUTO_STREAM_AUDIO = "auto_stream_audio"
        private const val PENDING_CONFIG_TIMEOUT_MS = 2500L

        private val _monitoringState = MutableStateFlow(MonitoringState())
        val monitoringState = _monitoringState.asStateFlow()

        private val _latestVideoFrame = MutableStateFlow<Bitmap?>(null)
        val latestVideoFrame = _latestVideoFrame.asStateFlow()

        var activeRole = DeviceRole.UNSELECTED
            private set
    }

    override fun onCreate() {
        super.onCreate()
        wearManager = WearManager(this)
        val savedConfig = loadSavedBabyConfig()
        audioDetector = AudioLevelDetector(thresholdDb = savedConfig.soundThresholdDb)
        audioPlayer = WearAudioPlayer()

        audioRecorder = WearAudioRecorder(
            audioDetector = audioDetector,
            onLevelUpdate = { db ->
                _monitoringState.update { it.copy(currentDb = db) }
            },
            onAlarmTriggered = {
                handleWatchBabyAlarm()
            }
        )

        acquireWakeLock()
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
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
            ACTION_TOGGLE_AUDIO -> toggleAudioListening()
            ACTION_TOGGLE_VIDEO -> toggleVideoWatching()
            ACTION_TOGGLE_TORCH -> toggleRemoteTorch()
            ACTION_SWITCH_CAMERA -> switchRemoteCamera()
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
            // Triggered by WearListenerService when a channel is ready with an InputStream
            ACTION_AUDIO_STREAM_READY -> {
                val stream = WearListenerService.pendingAudioInputStream
                WearListenerService.pendingAudioInputStream = null
                if (stream != null && activeRole == DeviceRole.PARENT) {
                    onAudioStreamReceived(stream)
                } else {
                    try {
                        stream?.close()
                    } catch (_: Exception) {
                    }
                }
            }
            ACTION_VIDEO_STREAM_READY -> {
                val stream = WearListenerService.pendingVideoInputStream
                WearListenerService.pendingVideoInputStream = null
                if (stream != null && activeRole == DeviceRole.PARENT && videoWatchRequested) {
                    _monitoringState.update { it.copy(isVideoStreaming = true) }
                    onVideoStreamReceived(stream)
                } else {
                    try {
                        stream?.close()
                    } catch (e: Exception) {
                        Log.e("BabyMonitorWearService", "Error closing unused video stream", e)
                    }
                }
            }
            // Triggered when the phone explicitly asks watch to start/stop mic streaming
            ACTION_START_AUDIO_STREAM -> startAudioStreamingToPhone()
            ACTION_STOP_AUDIO_STREAM -> stopAudioStreamingToPhone()
        }
        return START_STICKY
    }

    private fun startBabyMode() {
        activeRole = DeviceRole.BABY
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putString(PREF_ACTIVE_ROLE, activeRole.name)
            .apply()
        videoWatchRequested = false

        val savedConfig = loadSavedBabyConfig()
        audioDetector.thresholdDb = savedConfig.soundThresholdDb
        audioRecorder.isSoundDetectionActive = savedConfig.alertsEnabled

        _monitoringState.update {
            it.copy(
                isRunning = true,
                isAudioStreaming = false,
                isVideoStreaming = false,
                currentDb = 0,
                currentMotionPercent = 0,
                soundThresholdDb = savedConfig.soundThresholdDb,
                monitoringType = MonitoringType.SOUND_ONLY,
                alertsEnabled = savedConfig.alertsEnabled,
                autoStreamAudioOnAlarm = savedConfig.autoStreamAudioOnAlarm,
                isBlackScreenEnabled = false,
                babyHasCamera = false
            )
        }
        startForegroundNotification("Reloj en Habitación", buildBabyNotificationText())
        audioRecorder.start(serviceScope)
        startTelemetryTicker()
        pushTelemetryNow()
    }

    private fun startParentMode() {
        activeRole = DeviceRole.PARENT
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putString(PREF_ACTIVE_ROLE, activeRole.name)
            .apply()
        videoWatchRequested = false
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
                babyHasCamera = true,
                isRemoteConnected = false
            )
        }
        startForegroundNotification("Modo Receptor Reloj", "Vigilando al bebé...")
        serviceScope.launch {
            wearManager.sendMessageToPhone(ProtocolConstants.PATH_CMD_REQUEST_SYNC)
        }
    }

    private fun handleWatchBabyAlarm() {
        if (activeRole != DeviceRole.BABY) return
        val state = _monitoringState.value
        if (!state.alertsEnabled) return

        serviceScope.launch {
            wearManager.sendMessageToPhone(
                ProtocolConstants.PATH_ALERT_SOUND,
                _monitoringState.value.currentDb.toString().toByteArray()
            )
            if (_monitoringState.value.autoStreamAudioOnAlarm && !_monitoringState.value.isAudioStreaming) {
                startAudioStreamingToPhone()
            }
        }
    }

    fun startAudioStreamingToPhone() {
        if (activeRole != DeviceRole.BABY) return
        if (activeAudioChannel != null && audioRecorder.isStreamingAudio) return

        if (!audioRecorder.isRunning) {
            audioRecorder.isSoundDetectionActive = _monitoringState.value.alertsEnabled
            audioRecorder.start(serviceScope)
        }

        serviceScope.launch {
            val channel = wearManager.openStreamChannel(ProtocolConstants.CHANNEL_AUDIO)
            if (channel != null) {
                val out = wearManager.getChannelOutputStream(channel)
                if (out == null || activeRole != DeviceRole.BABY) {
                    wearManager.closeChannel(channel)
                    return@launch
                }
                activeAudioChannel?.let { wearManager.closeChannel(it) }
                activeAudioChannel = channel
                audioRecorder.setStreamingTarget(out)
                audioRecorder.isStreamingAudio = true
                _monitoringState.update { it.copy(isAudioStreaming = true) }
                pushTelemetryNow()
            }
        }
    }

    fun stopAudioStreamingToPhone() {
        audioRecorder.isStreamingAudio = false
        audioRecorder.setStreamingTarget(null)
        activeAudioChannel?.let { wearManager.closeChannel(it) }
        activeAudioChannel = null
        _monitoringState.update { it.copy(isAudioStreaming = false) }
        if (activeRole == DeviceRole.BABY) {
            pushTelemetryNow()
        }
    }

    private fun toggleAudioListening() {
        if (activeRole != DeviceRole.PARENT) return
        val currentlyListening = _monitoringState.value.isAudioStreaming
        serviceScope.launch {
            if (currentlyListening) {
                wearManager.sendMessageToPhone(ProtocolConstants.PATH_CMD_STOP_AUDIO)
                audioPlayer.stopPlayback()
                _monitoringState.update { it.copy(isAudioStreaming = false) }
            } else {
                wearManager.sendMessageToPhone(ProtocolConstants.PATH_CMD_START_AUDIO)
                _monitoringState.update { it.copy(isAudioStreaming = true) }
            }
        }
    }

    private fun toggleVideoWatching() {
        if (activeRole != DeviceRole.PARENT) return
        val currentlyWatching = _monitoringState.value.isVideoStreaming
        serviceScope.launch {
            if (currentlyWatching) {
                stopLocalVideoWatch(notifyPhone = true)
            } else {
                videoWatchRequested = true
                wearManager.sendMessageToPhone(ProtocolConstants.PATH_CMD_START_VIDEO)
                _monitoringState.update { it.copy(isVideoStreaming = true) }
            }
        }
    }

    private fun stopLocalVideoWatch(notifyPhone: Boolean) {
        videoWatchRequested = false
        videoJob?.cancel()
        videoJob = null
        _latestVideoFrame.value = null
        _monitoringState.update { it.copy(isVideoStreaming = false) }
        if (notifyPhone) {
            serviceScope.launch {
                wearManager.sendMessageToPhone(ProtocolConstants.PATH_CMD_STOP_VIDEO)
            }
        }
    }

    fun onVideoStreamReceived(inputStream: InputStream) {
        videoJob?.cancel()
        videoJob = serviceScope.launch(Dispatchers.IO) {
            val lengthBuffer = ByteArray(4)
            try {
                while (isActive && _monitoringState.value.isVideoStreaming) {
                    var read = 0
                    while (read < 4) {
                        val r = inputStream.read(lengthBuffer, read, 4 - read)
                        if (r == -1) return@launch
                        read += r
                    }
                    val frameLength = ByteBuffer.wrap(lengthBuffer).int
                    if (frameLength in 1..500_000) {
                        val frameBuffer = ByteArray(frameLength)
                        var frameRead = 0
                        while (frameRead < frameLength) {
                            val r = inputStream.read(frameBuffer, frameRead, frameLength - frameRead)
                            if (r == -1) return@launch
                            frameRead += r
                        }
                        val bitmap = BitmapFactory.decodeByteArray(frameBuffer, 0, frameLength)
                        if (bitmap != null) {
                            _latestVideoFrame.value = bitmap
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("BabyMonitorWearService", "Error decoding video stream", e)
            } finally {
                try {
                    inputStream.close()
                } catch (_: Exception) {
                }
                if (!videoWatchRequested || !isActive) {
                    _latestVideoFrame.value = null
                    _monitoringState.update { it.copy(isVideoStreaming = false) }
                }
            }
        }
    }

    fun onAudioStreamReceived(inputStream: InputStream) {
        _monitoringState.update { it.copy(isAudioStreaming = true) }
        audioPlayer.startPlayback(inputStream, serviceScope) {
            _monitoringState.update { it.copy(isAudioStreaming = false) }
        }
    }

    private fun toggleRemoteTorch() {
        if (activeRole != DeviceRole.PARENT) return
        serviceScope.launch {
            wearManager.sendMessageToPhone(ProtocolConstants.PATH_CMD_TOGGLE_TORCH)
            _monitoringState.update { it.copy(isTorchOn = !it.isTorchOn) }
        }
    }

    private fun switchRemoteCamera() {
        if (activeRole != DeviceRole.PARENT) return
        serviceScope.launch {
            wearManager.sendMessageToPhone(ProtocolConstants.PATH_CMD_SWITCH_CAMERA)
            _monitoringState.update {
                val nextBack = !it.isBackCamera
                it.copy(
                    isBackCamera = nextBack,
                    isTorchOn = if (!nextBack) false else it.isTorchOn
                )
            }
        }
    }

    private fun applyConfigUpdate(rawConfig: RemoteConfig, fromRemote: Boolean) {
        val config = rawConfig.normalized()
        when (activeRole) {
            DeviceRole.BABY -> {
                if (fromRemote && config.configId > 0L) {
                    lastAppliedConfigId = config.configId
                }
                // Wear OS watch in baby mode has microphone only
                val watchConfig = config.copy(
                    monitoringType = MonitoringType.SOUND_ONLY,
                    isBlackScreenEnabled = false
                )
                audioDetector.thresholdDb = watchConfig.soundThresholdDb
                audioRecorder.isSoundDetectionActive = watchConfig.alertsEnabled
                saveBabyConfig(watchConfig)

                _monitoringState.update {
                    it.copy(
                        soundThresholdDb = watchConfig.soundThresholdDb,
                        monitoringType = MonitoringType.SOUND_ONLY,
                        alertsEnabled = watchConfig.alertsEnabled,
                        autoStreamAudioOnAlarm = watchConfig.autoStreamAudioOnAlarm,
                        isBlackScreenEnabled = false,
                        babyHasCamera = false
                    )
                }
                startForegroundNotification("Reloj en Habitación", buildBabyNotificationText())
                pushTelemetryNow()
            }
            DeviceRole.PARENT -> {
                if (fromRemote) return
                val previousType = _monitoringState.value.monitoringType
                val nextId = ++localConfigSequence
                pendingConfigId = nextId
                lastConfigSentAtMs = System.currentTimeMillis()

                val outgoing = config.copy(configId = nextId).normalized()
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

                // Cleanly close local streams that are disabled by a mode switch
                if (previousType != outgoing.monitoringType) {
                    if (outgoing.monitoringType == MonitoringType.SOUND_ONLY && _monitoringState.value.isVideoStreaming) {
                        stopLocalVideoWatch(notifyPhone = false)
                    } else if (outgoing.monitoringType == MonitoringType.MOTION_ONLY && _monitoringState.value.isAudioStreaming) {
                        audioPlayer.stopPlayback()
                        _monitoringState.update { it.copy(isAudioStreaming = false) }
                    }
                }

                serviceScope.launch {
                    wearManager.sendMessageToPhone(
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
                monitoringType = if (acceptConfigFields) telemetry.monitoringType else state.monitoringType,
                alertsEnabled = if (acceptConfigFields) telemetry.alertsEnabled else state.alertsEnabled,
                autoStreamAudioOnAlarm = if (acceptConfigFields) telemetry.autoStreamAudioOnAlarm else state.autoStreamAudioOnAlarm,
                isBlackScreenEnabled = if (acceptConfigFields) telemetry.isBlackScreenEnabled else state.isBlackScreenEnabled
            )
        }
    }

    private fun startTelemetryTicker() {
        telemetryJob?.cancel()
        telemetryJob = serviceScope.launch {
            while (isActive && activeRole == DeviceRole.BABY) {
                delay(ProtocolConstants.TELEMETRY_INTERVAL_MS)
                sendTelemetrySnapshot()
            }
        }
    }

    private fun pushTelemetryNow() {
        if (activeRole != DeviceRole.BABY) return
        serviceScope.launch {
            sendTelemetrySnapshot()
        }
    }

    private suspend fun sendTelemetrySnapshot() {
        if (activeRole != DeviceRole.BABY) return
        val payload = _monitoringState.value.toTelemetryPayload(
            babyHasCamera = false,
            appliedConfigId = lastAppliedConfigId
        )
        wearManager.sendMessageToPhone(
            ProtocolConstants.PATH_STATUS_TELEMETRY,
            ProtocolCodec.encodeTelemetry(payload)
        )
    }

    private fun buildBabyNotificationText(): String {
        val state = _monitoringState.value
        return if (!state.alertsEnabled) {
            "Alertas en pausa"
        } else {
            "Detectando sonido (umbral ${state.soundThresholdDb} dB)"
        }
    }

    private fun loadSavedBabyConfig(): RemoteConfig {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        return RemoteConfig(
            soundThresholdDb = prefs.getInt(PREF_SOUND_THRESHOLD, ProtocolConstants.DEFAULT_SOUND_THRESHOLD_DB),
            monitoringType = MonitoringType.SOUND_ONLY,
            alertsEnabled = prefs.getBoolean(PREF_ALERTS_ENABLED, true),
            autoStreamAudioOnAlarm = prefs.getBoolean(PREF_AUTO_STREAM_AUDIO, true),
            isBlackScreenEnabled = false
        ).normalized()
    }

    private fun saveBabyConfig(config: RemoteConfig) {
        val normalized = config.normalized()
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putInt(PREF_SOUND_THRESHOLD, normalized.soundThresholdDb)
            .putBoolean(PREF_ALERTS_ENABLED, normalized.alertsEnabled)
            .putBoolean(PREF_AUTO_STREAM_AUDIO, normalized.autoStreamAudioOnAlarm)
            .apply()
    }

    fun stopMonitoring() {
        val wasRunning = activeRole != DeviceRole.UNSELECTED
        if (wasRunning) {
            serviceScope.launch {
                wearManager.sendMessageToPhone(ProtocolConstants.PATH_CMD_EXIT)
            }
        }

        telemetryJob?.cancel()
        telemetryJob = null

        audioRecorder.stop()
        audioPlayer.stopPlayback()
        videoJob?.cancel()
        videoJob = null
        videoWatchRequested = false
        _latestVideoFrame.value = null

        activeAudioChannel?.let { wearManager.closeChannel(it) }
        activeAudioChannel = null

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
        val stopIntent = Intent(this, BabyMonitorWearService::class.java).apply {
            action = ACTION_STOP_SERVICE
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 2, stopIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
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
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Salir", stopPendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val serviceType = when (activeRole) {
                DeviceRole.BABY -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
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
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BabyMonitor:WearWakeLock")
        wakeLock?.acquire(24 * 60 * 60 * 1000L)
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (e: Exception) {
            Log.e("BabyMonitorWearService", "Error releasing wake lock", e)
        }
        wakeLock = null
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val serviceChannel = NotificationChannel(
                ProtocolConstants.CHANNEL_ID_SERVICE,
                "Monitor Bebé Reloj",
                NotificationManager.IMPORTANCE_LOW
            )
            val alarmChannel = NotificationChannel(
                ProtocolConstants.CHANNEL_ID_ALARM,
                "Alarmas Bebé",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                enableVibration(true)
            }
            manager.createNotificationChannel(serviceChannel)
            manager.createNotificationChannel(alarmChannel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopMonitoring()
        serviceScope.cancel()
        super.onDestroy()
    }
}
