package de.subpath.jayantic.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Header
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import de.subpath.jayantic.R
import de.subpath.jayantic.call.CallState
import de.subpath.jayantic.phone.label
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * The call on the car screen: its state, the last words, a big Start or Hang up action and
 * Interrupt for the answer that is being spoken. It only shows and controls; the call runs on the
 * phone, so leaving this screen does not end it.
 */
internal class CallScreen(carContext: CarContext, private val call: CarCall) : Screen(carContext) {
    init {
        lifecycleScope.launch {
            // Only what the screen shows: not the level or the timing that change all the time.
            call.status
                .map { carCallView(it) }
                .distinctUntilChanged()
                .collect { invalidate() }
        }
    }

    override fun onGetTemplate(): Template {
        val view = carCallView(call.status.value)
        val pane = Pane.Builder()
        pane.addRow(stateRow(view))
        view.transcript?.let { pane.addRow(Row.Builder().setTitle(carContext.getString(R.string.you_said, it)).build()) }
        view.reply?.let { pane.addRow(Row.Builder().setTitle(carContext.getString(R.string.answer, it)).build()) }
        pane.addAction(primary(view))
        pane.addAction(
            Action.Builder()
                .setTitle(carContext.getString(R.string.call_interrupt))
                .setEnabled(view.canInterrupt)
                .setOnClickListener { call.interrupt() }
                .build(),
        )
        return PaneTemplate.Builder(pane.build())
            .setHeader(
                Header.Builder()
                    .setTitle(carContext.getString(R.string.call_title))
                    .setStartHeaderAction(Action.BACK)
                    .build(),
            )
            .build()
    }

    private fun stateRow(view: CarCallView): Row {
        val row = Row.Builder().setTitle(view.state.label(carContext))
        view.ended?.let { row.addText(it.label(carContext)) }
        view.notice?.let { row.addText(it.label(carContext)) }
        return row.build()
    }

    private fun primary(view: CarCallView): Action {
        val hangUp = view.action == CarCallAction.HANG_UP
        val builder = Action.Builder()
            .setTitle(carContext.getString(if (hangUp) R.string.call_hang_up else R.string.call_start))
            .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, R.drawable.ic_call)).build())
            .setFlags(Action.FLAG_PRIMARY)
            .setOnClickListener { if (hangUp) call.hangUp() else call.start() }
        if (hangUp) builder.setBackgroundColor(CarColor.RED)
        // While the call is being set up there is nothing to start twice.
        return builder.setEnabled(!(view.state == CallState.CONNECTING && !hangUp)).build()
    }
}
