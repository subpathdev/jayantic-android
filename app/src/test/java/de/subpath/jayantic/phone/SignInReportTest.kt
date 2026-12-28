package de.subpath.jayantic.phone

import de.subpath.jayantic.auth.Auth
import de.subpath.jayantic.auth.BearerToken
import de.subpath.jayantic.auth.SessionState
import de.subpath.jayantic.auth.SignInResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.coroutines.CoroutineContext

private class FakeAuth(private val result: SignInResult) : Auth {
    override val state: StateFlow<SessionState> = MutableStateFlow(SessionState.SignedOut())
    override suspend fun signIn(): SignInResult = result
    override suspend fun signOut() = Unit
    override suspend fun accessToken(): BearerToken = error("not used")
}

/** Stands for the main thread: says whether a block is running on it. */
private class FakeMain : CoroutineDispatcher() {
    var running = false
        private set

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        running = true
        try {
            block.run()
        } finally {
            running = false
        }
    }
}

class SignInReportTest {
    @Test
    fun `only a failed sign-in is reported, on the given context`() = runBlocking {
        for (result in SignInResult.entries) {
            val main = FakeMain()
            val reportedOnMain = mutableListOf<Boolean>()
            withContext(Dispatchers.Default) {
                FakeAuth(result).signIn(main) { reportedOnMain += main.running }
            }
            val expected = if (result == SignInResult.FAILED) listOf(true) else emptyList()
            assertEquals(result.name, expected, reportedOnMain)
        }
    }
}
