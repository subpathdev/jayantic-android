package de.subpath.jayantic.car

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import de.subpath.jayantic.CALL_LOG_TAG
import de.subpath.jayantic.R
import de.subpath.jayantic.call.CallAudio
import de.subpath.jayantic.call.CallLog
import de.subpath.jayantic.call.CallRunner
import de.subpath.jayantic.device.LocalNetwork
import de.subpath.jayantic.device.newCarCallEnvironment
import de.subpath.jayantic.device.newCarCallMicrophone
import de.subpath.jayantic.device.newCarCallSpeaker
import de.subpath.jayantic.parts
import de.subpath.jayantic.phone.CallService

/**
 * Starts and ends calls from the car's screen. The call itself runs in the phone's [CallService]
 * (a microphone foreground service) and in the app's [CallRunner]; the car only brings its own
 * audio (car microphone and speakers) and shows the state. One per car session.
 */
internal class CarCall(private val carContext: CarContext) {
    private val runner: CallRunner = carContext.parts.call

    /** True once this car session started the call that may still run. */
    private var owns = false

    val status get() = runner.status

    fun start() {
        val missing = (listOf(Manifest.permission.RECORD_AUDIO) + LocalNetwork.required())
            .filter { carContext.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) {
            launch()
            return
        }
        // The permission dialog can only be shown on the phone; ask there.
        CarToast.makeText(carContext, R.string.car_call_needs_permission, CarToast.LENGTH_LONG).show()
        carContext.requestPermissions(missing) { granted, _ ->
            if (Manifest.permission.RECORD_AUDIO in granted) launch()
        }
    }

    private fun launch() {
        val log = CallLog { Log.i(CALL_LOG_TAG, it) }
        runner.useAudio(
            CallAudio(
                microphone = newCarCallMicrophone(carContext, log),
                speaker = newCarCallSpeaker(),
                environment = newCarCallEnvironment(carContext, log),
            ),
        )
        owns = true
        try {
            CallService.start(carContext)
        } catch (e: IllegalStateException) {
            failed(e)
        } catch (e: SecurityException) {
            failed(e)
        }
    }

    private fun failed(e: Exception) {
        Log.w(CALL_LOG_TAG, "call could not be started from the car: ${e.javaClass.simpleName}: ${e.message}")
        runner.useAudio(null)
        owns = false
        CarToast.makeText(carContext, R.string.car_call_not_started, CarToast.LENGTH_LONG).show()
    }

    fun hangUp() = runner.hangUp()

    fun interrupt() = runner.interrupt()

    /**
     * The car session is over (the phone left the car): a call this session started has no
     * microphone or speakers any more, so it ends. A call started on the phone goes on.
     */
    fun release() {
        if (owns && runner.status.value.active) {
            Log.i(CALL_LOG_TAG, "car session ended: hanging up the call that used the car")
            runner.hangUp()
        }
        owns = false
    }
}
