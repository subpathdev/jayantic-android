package de.subpath.jayantic.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import de.subpath.jayantic.CALL_LOG_TAG
import de.subpath.jayantic.R
import de.subpath.jayantic.call.CallState
import de.subpath.jayantic.parts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Holds a call as a microphone foreground service, so it keeps going with the screen off and the
 * app in the background. The call itself runs in the app's [de.subpath.jayantic.call.CallRunner];
 * the service lives as long as it, shows its state in the notification and offers "hang up".
 */
class CallService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var call: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_HANG_UP) {
            parts.call.hangUp()
            if (call?.isActive != true) stopSelf() // started by the action alone: nothing to hold
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, notification(getString(R.string.call_state_connecting)), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        if (call?.isActive == true) return START_NOT_STICKY // a second start must not touch the running call
        val started = parts.call.start { reason -> Log.i(CALL_LOG_TAG, "call ended: $reason") }
        if (started == null) {
            // The runner still has a call that this service doesn't know (it was restarted): follow it.
            call = scope.launch { follow() }
        } else {
            call = started
            scope.launch { follow() }
            started.invokeOnCompletion { stopSelf() }
        }
        return START_NOT_STICKY
    }

    /** Keeps the notification's text in step with the call. */
    private suspend fun follow() {
        val manager = getSystemService(NotificationManager::class.java)
        parts.call.status.map { it.state }.distinctUntilChanged().collect { state ->
            if (state == CallState.ENDED) {
                stopSelf()
            } else if (state != CallState.IDLE) {
                manager.notify(NOTIFICATION_ID, notification(state.label(this@CallService)))
            }
        }
    }

    override fun onDestroy() {
        parts.call.hangUp()
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(text: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.channel_call), NotificationManager.IMPORTANCE_LOW),
        )
        val hangUp = PendingIntent.getService(
            this, 0,
            Intent(this, CallService::class.java).setAction(ACTION_HANG_UP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, CallActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_call)
            .setContentTitle(getString(R.string.notification_call))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            // Nothing private in it, and "Hang up" must work from the lock screen of a call that outlives the screen.
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.call_hang_up), hangUp).build())
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "call"
        private const val NOTIFICATION_ID = 2
        private const val ACTION_HANG_UP = "de.subpath.jayantic.HANG_UP"

        /** Starts a call; the caller must be in the foreground and hold RECORD_AUDIO. */
        fun start(context: Context) {
            context.startForegroundService(Intent(context, CallService::class.java))
        }

        /** Ends the call that is running. */
        fun hangUp(context: Context) {
            context.startService(Intent(context, CallService::class.java).setAction(ACTION_HANG_UP))
        }
    }
}
