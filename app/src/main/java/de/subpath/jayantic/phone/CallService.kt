package de.subpath.jayantic.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.IBinder
import android.util.Log
import de.subpath.jayantic.CALL_LOG_TAG
import de.subpath.jayantic.R
import de.subpath.jayantic.call.CallAudioException
import de.subpath.jayantic.call.CallEnvironment
import de.subpath.jayantic.call.CallState
import de.subpath.jayantic.parts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Holds a call as a foreground service (phone call and microphone), so it keeps going with the
 * screen off and the app in the background. The service adds the call to Android's telecom
 * ([SystemCalls][de.subpath.jayantic.call.SystemCalls]), runs it in the app's
 * [CallRunner][de.subpath.jayantic.call.CallRunner] and lives as long as both. The notification is
 * a call notification with "Hang up".
 */
class CallService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var call: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_HANG_UP) {
            parts.call.hangUp()
            if (!parts.call.status.value.active) {
                call?.cancel() // still being added to telecom
                stopSelf()
            }
            return START_NOT_STICKY
        }
        foreground(notification(getString(R.string.call_state_connecting)))
        if (call?.isActive == true) return START_NOT_STICKY // a second start must not touch the running call
        call = scope.launch {
            try {
                parts.systemCalls.place(onHangUp = { parts.call.hangUp() }, inCall = ::run)
            } catch (e: CallAudioException) {
                Log.w(CALL_LOG_TAG, "${e.message}")
                // Run it into the refusal, so every screen shows why there is no call.
                run(refused(e))
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private suspend fun run(environment: CallEnvironment) {
        val running = parts.call.start(environment) { Log.i(CALL_LOG_TAG, "call ended: $it") } ?: return
        coroutineScope {
            val notifying = launch { follow() }
            running.join()
            notifying.cancel()
        }
    }

    private fun refused(e: CallAudioException) = object : CallEnvironment {
        override fun enter(): Nothing = throw e
    }

    /** Keeps the notification's text in step with the call. */
    private suspend fun follow() {
        val manager = getSystemService(NotificationManager::class.java)
        parts.call.status.map { it.state }.distinctUntilChanged().collect { state ->
            if (state != CallState.IDLE && state != CallState.ENDED) {
                manager.notify(NOTIFICATION_ID, notification(state.label(this@CallService)))
            }
        }
    }

    override fun onDestroy() {
        parts.call.hangUp()
        scope.cancel()
        super.onDestroy()
    }

    private fun foreground(notification: Notification) {
        try {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } catch (e: SecurityException) {
            // The microphone type is refused to an app in the background (a start from the car);
            // telecom gives a call's app the microphone itself.
            Log.i(CALL_LOG_TAG, "foreground without the microphone type: ${e.javaClass.simpleName}")
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL)
        }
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
            .setStyle(
                Notification.CallStyle.forOngoingCall(
                    Person.Builder()
                        .setName(getString(R.string.app_name))
                        .setIcon(Icon.createWithResource(this, R.drawable.ic_call_icon))
                        .setImportant(true)
                        .build(),
                    hangUp,
                ),
            )
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            // Nothing private in it, and "Hang up" must work from the lock screen of a call that outlives the screen.
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(true)
            .setCategory(Notification.CATEGORY_CALL)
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
