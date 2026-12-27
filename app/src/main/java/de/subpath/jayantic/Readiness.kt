package de.subpath.jayantic

import de.subpath.jayantic.auth.SessionState

/** Whether Ask and Call have a credential to run with: both use the Pocket ID login. */
data class Readiness(val ask: Boolean, val call: Boolean) {
    companion object {
        val NONE = Readiness(ask = false, call = false)

        fun of(session: SessionState): Readiness {
            val signedIn = session is SessionState.SignedIn
            return Readiness(ask = signedIn, call = signedIn)
        }
    }
}
