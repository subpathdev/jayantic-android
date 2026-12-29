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
import kotlinx.coroutines.Job
import java.time.Instant

/**
 * Keeps a voice turn from the phone running as a microphone foreground service, so it keeps
 * listening and answering when the screen turns off or the phone locks. The turn itself runs
 * in the app's [de.subpath.jayantic.voice.TurnRunner]; the service lives as long as its turn.
 */
class VoiceSessionService : Service() {
    private var turn: Job? = null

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
        val started = parts.runner.start(Trigger.PHONE_BUTTON, requestedAt, newPhoneMicrophone()) { result ->
            Log.i(LOG_TAG, result.summary())
        }
        if (started != null) {
            turn = started
            // Not stopSelf(startId): a later, ignored start would make that id stale.
            started.invokeOnCompletion { stopSelf() }
        } else if (turn?.isActive != true) {
            // The microphone is taken (a call runs) and this service has no turn of its own.
            stopSelf()
        }
        // Otherwise our own turn is still running: ignore this start, don't cancel it.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        turn?.cancel()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.channel_voice), NotificationManager.IMPORTANCE_LOW),
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(getString(R.string.notification_turn))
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
