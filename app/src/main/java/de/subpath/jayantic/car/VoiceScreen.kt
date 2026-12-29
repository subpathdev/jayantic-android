package de.subpath.jayantic.car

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
import de.subpath.jayantic.R

/** The app's first car screen: one action that starts a call, or goes back to the running one. */
internal class VoiceScreen(carContext: CarContext, private val call: CarCall) : Screen(carContext) {
    override fun onGetTemplate(): Template {
        // One tap starts the call: nothing else to do on the phone or the car screen.
        val pane = Pane.Builder()
            .addRow(Row.Builder().setTitle(carContext.getString(R.string.car_home_hint)).build())
            .addAction(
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
            .build()
        val header = Header.Builder()
            .setTitle(carContext.getString(R.string.app_name))
            .setStartHeaderAction(Action.APP_ICON)
            .build()
        return PaneTemplate.Builder(pane)
            .setHeader(header)
            .build()
    }
}
