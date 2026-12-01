package de.subpath.jayantic.device

import android.app.KeyguardManager
import android.content.Context
import de.subpath.jayantic.voice.LockState

/** Reads the lock state from the keyguard. */
fun newKeyguardLockState(context: Context): LockState {
    val keyguard = context.getSystemService(KeyguardManager::class.java)
    return LockState { keyguard.isKeyguardLocked }
}
