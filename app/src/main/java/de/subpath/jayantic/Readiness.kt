package de.subpath.jayantic

import de.subpath.jayantic.auth.SessionState

/**
 * Which of Ask and Call have a credential to run with. They differ because their services do:
 * the call service takes the Pocket ID login, the home gateway behind Ask only an API key.
 */
data class Readiness(val ask: Boolean, val call: Boolean) {
    companion object {
        val NONE = Readiness(ask = false, call = false)

        /** [devKey] is true if the build carries the development key (debug builds only). */
        fun of(session: SessionState, devKey: Boolean): Readiness {
            val signedIn = session is SessionState.SignedIn
            return Readiness(
                ask = signedIn || devKey,
                call = signedIn || (devKey && session is SessionState.SignedOut),
            )
        }
    }
}
