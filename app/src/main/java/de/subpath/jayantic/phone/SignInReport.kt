package de.subpath.jayantic.phone

import de.subpath.jayantic.auth.Auth
import de.subpath.jayantic.auth.SignInResult
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * Signs in and runs [onFailed] in [onFailedContext] if that failed. The sign-in runs on the
 * caller's background scope, but what tells the person (a toast) needs the main thread.
 */
internal suspend fun Auth.signIn(onFailedContext: CoroutineContext, onFailed: () -> Unit) {
    if (signIn() == SignInResult.FAILED) withContext(onFailedContext) { onFailed() }
}
