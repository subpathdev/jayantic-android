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
import de.subpath.jayantic.device.newCarMicrophone
import de.subpath.jayantic.parts
import de.subpath.jayantic.voice.Trigger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/** Car screen: a "start voice test" action and the latest results. */
class VoiceScreen(carContext: CarContext) : Screen(carContext) {
    private val parts = carContext.parts
    private var running = false

    init {
        lifecycleScope.launch {
            parts.log.results.drop(1).collect { invalidate() }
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
        val label = if (running) R.string.recording else R.string.start_voice_test
        pane.addAction(
            Action.Builder()
                .setTitle(carContext.getString(label))
                .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_mic)).build())
                .setFlags(Action.FLAG_PRIMARY)
                .setOnClickListener(::start)
                .setEnabled(!running)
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
        if (carContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            // The permission dialog can only be shown on the phone; ask there.
            carContext.requestPermissions(listOf(Manifest.permission.RECORD_AUDIO)) { granted, _ ->
                if (Manifest.permission.RECORD_AUDIO in granted) record(requestedAt)
            }
            return
        }
        record(requestedAt)
    }

    private fun record(requestedAt: Instant) {
        running = true
        invalidate()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                parts.probe.run(Trigger.CAR_SCREEN, requestedAt, newCarMicrophone(carContext))
            }
            Log.i(LOG_TAG, result.summary())
            running = false
            invalidate()
        }
    }

    private companion object {
        const val MAX_ROWS = 3
    }
}
