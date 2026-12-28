package com.babymonitor.mobile.service

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import com.babymonitor.core.model.DeviceRole
import com.babymonitor.core.protocol.ProtocolConstants
import com.babymonitor.mobile.MainActivity
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.io.InputStream

class MobileWearableListenerService : WearableListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        @Volatile var pendingAudioInputStream: InputStream? = null
    }

    override fun onMessageReceived(messageEvent: MessageEvent) {
        val path = messageEvent.path
        val data = String(messageEvent.data)
        Log.d("MobileWearableListener", "Message received: $path")

        when (path) {
            ProtocolConstants.PATH_ALERT_SOUND -> {
                showAlarmNotification("¡Ruido detectado!", "El bebé está haciendo ruido ($data dB)")
            }
            ProtocolConstants.PATH_ALERT_MOTION -> {
                showAlarmNotification("¡Movimiento detectado!", "Se ha detectado movimiento en la cuna")
            }
            // Watch (PARENT) asking mobile (BABY) to start/stop live audio stream
            ProtocolConstants.PATH_CMD_START_AUDIO -> {
                sendServiceAction(BabyMonitorMobileService.ACTION_START_AUDIO_STREAM)
            }
            ProtocolConstants.PATH_CMD_STOP_AUDIO -> {
                sendServiceAction(BabyMonitorMobileService.ACTION_STOP_AUDIO_STREAM)
            }
            // Watch (PARENT) asking mobile (BABY) to open/close live video feed
            ProtocolConstants.PATH_CMD_START_VIDEO -> {
                sendServiceAction(BabyMonitorMobileService.ACTION_START_VIDEO_STREAM)
            }
            ProtocolConstants.PATH_CMD_STOP_VIDEO -> {
                sendServiceAction(BabyMonitorMobileService.ACTION_STOP_VIDEO_STREAM)
            }
            // Remote controls sent from watch to mobile
            ProtocolConstants.PATH_CMD_TOGGLE_TORCH -> {
                sendServiceAction(BabyMonitorMobileService.ACTION_TOGGLE_TORCH)
            }
            ProtocolConstants.PATH_CMD_SWITCH_CAMERA -> {
                sendServiceAction(BabyMonitorMobileService.ACTION_SWITCH_CAMERA)
            }
            // Remote configuration sent from watch (PARENT) to mobile (BABY)
            ProtocolConstants.PATH_CONFIG_SYNC -> {
                sendServiceAction(BabyMonitorMobileService.ACTION_UPDATE_CONFIG) {
                    putExtra(BabyMonitorMobileService.EXTRA_CONFIG_BYTES, messageEvent.data)
                    putExtra(BabyMonitorMobileService.EXTRA_FROM_REMOTE, true)
                }
            }
            // Telemetry & config snapshot sent from watch (BABY) to mobile (PARENT)
            ProtocolConstants.PATH_STATUS_TELEMETRY -> {
                sendServiceAction(BabyMonitorMobileService.ACTION_TELEMETRY_RECEIVED) {
                    putExtra(BabyMonitorMobileService.EXTRA_TELEMETRY_BYTES, messageEvent.data)
                }
            }
            ProtocolConstants.PATH_CMD_REQUEST_SYNC -> {
                sendServiceAction(BabyMonitorMobileService.ACTION_REQUEST_SYNC)
            }
            ProtocolConstants.PATH_CMD_EXIT -> {
                sendServiceAction(BabyMonitorMobileService.ACTION_STOP_SERVICE)
            }
        }
    }

    override fun onChannelOpened(channel: ChannelClient.Channel) {
        Log.d("MobileWearableListener", "Channel opened: ${channel.path}")
        if (channel.path == ProtocolConstants.CHANNEL_AUDIO) {
            serviceScope.launch {
                try {
                    val inputStream = Wearable.getChannelClient(this@MobileWearableListenerService)
                        .getInputStream(channel).await()
                    pendingAudioInputStream = inputStream
                    sendServiceAction(BabyMonitorMobileService.ACTION_AUDIO_STREAM_READY)
                } catch (e: Exception) {
                    Log.e("MobileWearableListener", "Error reading audio channel stream", e)
                }
            }
        }
    }

    private fun sendServiceAction(actionName: String, configure: Intent.() -> Unit = {}) {
        if (BabyMonitorMobileService.activeRole == DeviceRole.UNSELECTED) {
            Log.d("MobileWearableListener", "Ignoring $actionName because mobile service is inactive")
            return
        }
        val intent = Intent(this, BabyMonitorMobileService::class.java).apply {
            action = actionName
            configure()
        }
        try {
            startService(intent)
        } catch (e: IllegalStateException) {
            Log.w("MobileWearableListener", "Could not forward $actionName to mobile service", e)
        }
    }

    private fun showAlarmNotification(title: String, message: String) {
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val openAppIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, openAppIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(this, ProtocolConstants.CHANNEL_ID_ALARM)
            .setContentTitle(title)
            .setContentText(message)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setVibrate(longArrayOf(0, 500, 200, 500, 200, 500))
            .setContentIntent(pendingIntent)
            .build()

        notificationManager.notify(ProtocolConstants.NOTIFICATION_ID_ALARM, notification)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
