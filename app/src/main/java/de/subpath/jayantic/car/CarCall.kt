package de.subpath.jayantic.car

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import de.subpath.jayantic.CALL_LOG_TAG
import de.subpath.jayantic.R
import de.subpath.jayantic.call.CallRunner
import de.subpath.jayantic.device.LocalNetwork
import de.subpath.jayantic.parts
import de.subpath.jayantic.phone.CallService

/**
 * Starts and ends calls from the car's screen. The call is the same as one started on the phone: it
 * runs in [CallService] as a telecom call, so the platform brings the car's microphone and speakers
 * and Android Auto shows its in-call view. One per car session.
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
        owns = false
        CarToast.makeText(carContext, R.string.car_call_not_started, CarToast.LENGTH_LONG).show()
    }

    fun hangUp() = runner.hangUp()

    fun interrupt() = runner.interrupt()

    /**
     * The car session is over (the phone left the car): a call this session started ends, rather
     * than going on from the phone's speaker. A call started on the phone goes on.
     */
    fun release() {
        if (owns && runner.status.value.active) {
            Log.i(CALL_LOG_TAG, "car session ended: hanging up the call that was started in the car")
            runner.hangUp()
        }
        owns = false
    }
}
