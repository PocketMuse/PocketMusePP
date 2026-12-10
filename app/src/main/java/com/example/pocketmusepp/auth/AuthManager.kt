package com.example.pocketmusepp.auth

import java.io.IOException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

internal data class CivitaiProfile(val id: String, val username: String)

internal sealed interface AuthState {
    data object Initializing : AuthState
    data class Disconnected(val revocationUnconfirmed: Boolean = false) : AuthState
    data object Connecting : AuthState
    data class Connected(val profile: CivitaiProfile) : AuthState
    data object ReauthenticationRequired : AuthState
    data object Disconnecting : AuthState
    data class Error(val operation: AuthOperation, val hasSession: Boolean = false) : AuthState
}

internal enum class AuthOperation { Restore, Login, Session, Disconnect }

internal sealed interface BrowserResult {
    data object Canceled : BrowserResult
    data object Failed : BrowserResult
    class Code(val state: String, val code: String, val verifier: String) : BrowserResult
}

@Serializable
internal data class TokenPair(val accessToken: String, val refreshToken: String? = null, val expiresAtMillis: Long) {
    override fun toString() = "TokenPair(expiresAtMillis=$expiresAtMillis)"
}

internal interface SessionStore {
    suspend fun read(): TokenPair?
    suspend fun write(tokens: TokenPair?)
}

internal interface AuthRemote {
    suspend fun exchange(result: BrowserResult.Code): TokenPair
    suspend fun refresh(refreshToken: String): TokenPair
    suspend fun userInfo(accessToken: String): CivitaiProfile
    suspend fun revoke(tokens: TokenPair)
}

internal class SessionRejected : IOException()

/** Owns one Civitai session. Browser and UI events run on the same main thread as [scope]. */
internal class AuthManager(
    private val scope: CoroutineScope,
    private val store: SessionStore,
    private val remote: AuthRemote,
    private val nowMillis: () -> Long = System::currentTimeMillis
) {
    private val mutableState = MutableStateFlow<AuthState>(AuthState.Initializing)
    val state = mutableState.asStateFlow()

    private val sessionLock = Mutex()
    private var tokens: TokenPair? = null
    private var needsWrite = false
    private var profile: CivitaiProfile? = null
    private var expiry: Job? = null

    var pendingAuthorizationState: String? = null
        private set

    init {
        scope.launch { sessionLock.withLock { restore() } }
    }

    fun restoreAuthorization(savedState: String?) {
        if (savedState != null && state.value == AuthState.Initializing) {
            pendingAuthorizationState = savedState
            mutableState.value = AuthState.Connecting
        }
    }

    fun beginAuthorization(expectedState: String): Boolean {
        val current = state.value
        if (current !is AuthState.Disconnected && current != AuthState.ReauthenticationRequired &&
            current != AuthState.Error(AuthOperation.Login)
        ) return false
        pendingAuthorizationState = expectedState
        mutableState.value = AuthState.Connecting
        return true
    }

    fun finishAuthorization(result: BrowserResult) {
        val expectedState = pendingAuthorizationState ?: return
        pendingAuthorizationState = null
        when {
            result == BrowserResult.Canceled -> mutableState.value = AuthState.Disconnected()
            result is BrowserResult.Code && result.state == expectedState -> scope.launch {
                sessionLock.withLock {
                    val issued = try {
                        remote.exchange(result)
                    } catch (_: IOException) {
                        mutableState.value = AuthState.Error(AuthOperation.Login)
                        return@withLock
                    }
                    tokens = issued
                    needsWrite = true
                    updateSession()
                }
            }
            else -> mutableState.value = AuthState.Error(AuthOperation.Login)
        }
    }

    fun onForeground() {
        scope.launch {
            sessionLock.withLock {
                if (state.value is AuthState.Connected) updateSession()
            }
        }
    }

    fun retrySession() {
        scope.launch {
            sessionLock.withLock {
                when ((state.value as? AuthState.Error)?.operation) {
                    AuthOperation.Restore -> {
                        mutableState.value = AuthState.Initializing
                        restore()
                    }
                    AuthOperation.Session -> updateSession()
                    AuthOperation.Disconnect -> disconnectSession()
                    else -> Unit
                }
            }
        }
    }

    fun disconnect() {
        scope.launch {
            sessionLock.withLock { disconnectSession() }
        }
    }

    private suspend fun restore() {
        if (state.value != AuthState.Initializing) return
        val saved = try {
            store.read()
        } catch (_: SessionRejected) {
            if (state.value == AuthState.Initializing) {
                try {
                    invalidateSession()
                } catch (_: IOException) {
                    mutableState.value = AuthState.Error(AuthOperation.Restore)
                }
            }
            return
        } catch (_: IOException) {
            if (state.value == AuthState.Initializing) mutableState.value = AuthState.Error(AuthOperation.Restore)
            return
        }
        if (state.value != AuthState.Initializing) return
        tokens = saved
        if (saved == null) mutableState.value = AuthState.Disconnected()
        else updateSession()
    }

    private suspend fun updateSession() {
        var current = tokens ?: return
        try {
            persistPendingTokens()
            val remaining = current.expiresAtMillis - nowMillis()
            if (remaining <= 0 || (current.refreshToken != null && remaining <= REFRESH_WINDOW_MILLIS)) {
                current = rotate(current)
            }
            if (profile == null) {
                profile = try {
                    remote.userInfo(current.accessToken)
                } catch (_: SessionRejected) {
                    current = rotate(current)
                    remote.userInfo(current.accessToken)
                }
            }
            mutableState.value = AuthState.Connected(checkNotNull(profile))
            if (current.refreshToken == null) scheduleExpiry(current)
        } catch (_: SessionRejected) {
            try {
                invalidateSession()
            } catch (_: IOException) {
                mutableState.value = AuthState.Error(AuthOperation.Session, hasSession = true)
            }
        } catch (_: IOException) {
            mutableState.value = AuthState.Error(AuthOperation.Session, hasSession = true)
        }
    }

    private fun scheduleExpiry(session: TokenPair) {
        expiry?.cancel()
        expiry = scope.launch {
            delay((session.expiresAtMillis - nowMillis()).coerceAtLeast(0))
            sessionLock.withLock {
                if (tokens == session) updateSession()
            }
        }
    }

    private suspend fun rotate(current: TokenPair): TokenPair =
        remote.refresh(current.refreshToken ?: throw SessionRejected()).also { replaceTokens(it) }

    private suspend fun replaceTokens(replacement: TokenPair) {
        tokens = replacement
        needsWrite = true
        persistPendingTokens()
    }

    private suspend fun persistPendingTokens() {
        if (!needsWrite) return
        store.write(tokens)
        needsWrite = false
    }

    private suspend fun invalidateSession() {
        clearSession()
        mutableState.value = AuthState.ReauthenticationRequired
    }

    private suspend fun disconnectSession() {
        val current = tokens ?: return
        mutableState.value = AuthState.Disconnecting
        val revocationUnconfirmed = try {
            remote.revoke(current)
            false
        } catch (_: IOException) {
            true
        }
        try {
            clearSession()
            mutableState.value = AuthState.Disconnected(revocationUnconfirmed)
        } catch (_: IOException) {
            mutableState.value = AuthState.Error(AuthOperation.Disconnect, hasSession = true)
        }
    }

    private suspend fun clearSession() {
        store.write(null)
        expiry?.cancel()
        expiry = null
        tokens = null
        profile = null
        needsWrite = false
    }

    private companion object {
        const val REFRESH_WINDOW_MILLIS = 60_000L
    }
}
