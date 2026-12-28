package de.subpath.jayantic.car

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import de.subpath.jayantic.LOG_TAG
import de.subpath.jayantic.R
import de.subpath.jayantic.label
import de.subpath.jayantic.device.newCarMicrophone
import de.subpath.jayantic.device.LocalNetwork
import de.subpath.jayantic.parts
import de.subpath.jayantic.voice.Trigger
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.Instant

/** Car screen: an "ask" action, the current turn's status and the latest results. */
internal class VoiceScreen(carContext: CarContext, private val call: CarCall) : Screen(carContext) {
    private val parts = carContext.parts

    init {
        lifecycleScope.launch {
            parts.log.results.drop(1).collect { invalidate() }
        }
        lifecycleScope.launch {
            parts.turn.status.drop(1).collect { invalidate() }
        }
        lifecycleScope.launch {
            parts.ready.map { it.ask }.distinctUntilChanged().drop(1).collect { invalidate() }
        }
        lifecycleScope.launch {
            // The call and a voice turn would share the car microphone: no "Ask" during a call.
            call.status.map { it.active }.distinctUntilChanged().drop(1).collect { invalidate() }
        }
    }

    override fun onGetTemplate(): Template {
        val pane = Pane.Builder()
        val results = parts.log.recent().take(MAX_ROWS)
        if (results.isEmpty()) {
            pane.addRow(Row.Builder().setTitle(carContext.getString(R.string.no_results)).build())
        }
        for (r in results) {
            pane.addRow(
                Row.Builder()
                    .setTitle("${r.outcome} via ${r.microphone}")
                    .addText(r.summary())
                    .build(),
            )
        }
        val status = parts.turn.status.value.label(carContext)
        // One tap starts the call: nothing else to do on the phone or the car screen.
        pane.addAction(
            Action.Builder()
                .setTitle(carContext.getString(R.string.call))
                .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_call)).build())
                .setFlags(Action.FLAG_PRIMARY)
                .setOnClickListener {
                    if (!call.status.value.active) call.start()
                    screenManager.push(CallScreen(carContext, call))
                }
                .build(),
        )
        pane.addAction(
            Action.Builder()
                .setTitle(status ?: carContext.getString(R.string.ask))
                .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_mic)).build())
                .setOnClickListener(::start)
                .setEnabled(parts.ready.value.ask && status == null && !call.status.value.active)
                .build(),
        )
        val header = Header.Builder()
            .setTitle(carContext.getString(R.string.app_name))
            .setStartHeaderAction(Action.APP_ICON)
            .build()
        return PaneTemplate.Builder(pane.build())
            .setHeader(header)
            .build()
    }

    private fun start() {
        val requestedAt = Instant.now()
        val missing = (listOf(Manifest.permission.RECORD_AUDIO) + LocalNetwork.required())
            .filter { carContext.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            // The permission dialog can only be shown on the phone; ask there.
            carContext.requestPermissions(missing) { granted, _ ->
                if (Manifest.permission.RECORD_AUDIO in granted) ask(requestedAt)
            }
            return
        }
        ask(requestedAt)
    }

    private fun ask(requestedAt: Instant) {
        // Runs on the app's scope, not the screen's: leaving the screen doesn't cancel the turn.
        parts.runner.start(Trigger.CAR_SCREEN, requestedAt, newCarMicrophone(carContext)) { result ->
            Log.i(LOG_TAG, result.summary())
        }
    }

    private companion object {
        const val MAX_ROWS = 3
    }
}
