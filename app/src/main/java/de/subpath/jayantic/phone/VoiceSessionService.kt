package de.subpath.jayantic.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import de.subpath.jayantic.LOG_TAG
import de.subpath.jayantic.R
import de.subpath.jayantic.device.newPhoneMicrophone
import de.subpath.jayantic.parts
import de.subpath.jayantic.voice.Trigger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * Runs one voice session from the phone as a microphone foreground service,
 * so it keeps recording when the screen turns off or the phone locks.
 */
class VoiceSessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val requestedAt = intent?.getLongExtra(EXTRA_REQUESTED_AT, 0L)
            ?.takeIf { it > 0 }
            ?.let(Instant::ofEpochMilli)
            ?: Instant.now()
        startForeground(
            NOTIFICATION_ID,
            notification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
        )
        scope.launch {
            val result = parts.probe.run(Trigger.PHONE_BUTTON, requestedAt, newPhoneMicrophone())
            Log.i(LOG_TAG, result.summary())
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.channel_voice), NotificationManager.IMPORTANCE_LOW),
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(getString(R.string.notification_recording))
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "voice"
        private const val NOTIFICATION_ID = 1
        private const val EXTRA_REQUESTED_AT = "requestedAt"

        /** Starts a session; the caller must be in the foreground and hold RECORD_AUDIO. */
        fun start(context: Context, requestedAt: Instant) {
            val intent = Intent(context, VoiceSessionService::class.java)
                .putExtra(EXTRA_REQUESTED_AT, requestedAt.toEpochMilli())
            context.startForegroundService(intent)
        }
    }
}
