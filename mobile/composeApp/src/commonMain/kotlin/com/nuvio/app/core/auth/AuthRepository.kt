package com.nuvio.app.core.auth

import co.touchlab.kermit.Logger
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.core.storage.LocalAccountDataCleaner
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.exception.AuthRestException
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.auth.user.UserInfo
import io.github.jan.supabase.auth.user.UserSession
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.functions.functions
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString

object AuthRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val log = Logger.withTag("AuthRepository")

    private val _state = MutableStateFlow<AuthState>(AuthState.Loading)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private var initialized = false
    private var sessionStatusJob: Job? = null
    private var validatedRemoteUserId: String? = null
    private var explicitAuthScreenRequested = false
    private val guestPrefix = "guest:"

    val isExplicitAuthScreenRequested: Boolean
        get() = explicitAuthScreenRequested

    private fun loadExplicitGuestUserId(): String? {
        val raw = AuthStorage.loadAnonymousUserId() ?: return null
        return if (raw.startsWith(guestPrefix)) {
            raw.removePrefix(guestPrefix).takeIf { it.isNotBlank() }
        } else {
            // Clear legacy auto-created anonymous IDs from builds that bypassed the auth screen on launch.
            AuthStorage.clearAnonymousUserId()
            null
        }
    }

    fun initialize() {
        if (initialized) return
        initialized = true

        sessionStatusJob = scope.launch {
            SupabaseProvider.client.auth.sessionStatus.collect { status ->
                when (status) {
                    is SessionStatus.Authenticated -> {
                        val user = status.session.user
                        val userId = user?.id.orEmpty()
                        if (userId.isBlank()) return@collect
                        if (!validateRemoteSession(userId)) return@collect
                        AuthStorage.clearAnonymousUserId()
                        explicitAuthScreenRequested = false
                        com.nuvio.app.core.firebase.FirebaseRtdbBackend.setActiveSessionHint(userId, user?.email)
                        _state.value = AuthState.Authenticated(
                            userId = userId,
                            email = user?.email,
                            isAnonymous = false,
                        )
                    }
                    is SessionStatus.NotAuthenticated -> {
                        com.nuvio.app.core.firebase.FirebaseRtdbBackend.setActiveSessionHint(null, null)
                        val savedAnonId = loadExplicitGuestUserId()
                        if (!explicitAuthScreenRequested && savedAnonId != null) {
                            _state.value = AuthState.Authenticated(
                                userId = savedAnonId,
                                email = null,
                                isAnonymous = true,
                            )
                        } else {
                            _state.value = AuthState.Unauthenticated
                        }
                    }
                    is SessionStatus.Initializing -> {
                        val savedAnonId = loadExplicitGuestUserId()
                        if (savedAnonId != null && !explicitAuthScreenRequested) {
                            _state.value = AuthState.Authenticated(
                                userId = savedAnonId,
                                email = null,
                                isAnonymous = true,
                            )
                        } else if (_state.value !is AuthState.Authenticated) {
                            _state.value = AuthState.Loading
                        }
                    }
                    is SessionStatus.RefreshFailure -> {
                        com.nuvio.app.core.firebase.FirebaseRtdbBackend.setActiveSessionHint(null, null)
                        val savedAnonId = loadExplicitGuestUserId()
                        if (savedAnonId != null && !explicitAuthScreenRequested) {
                            _state.value = AuthState.Authenticated(
                                userId = savedAnonId,
                                email = null,
                                isAnonymous = true,
                            )
                        } else {
                            _state.value = AuthState.Unauthenticated
                        }
                    }
                }
            }
        }
    }

    fun openAccountAuthScreen() {
        _error.value = null
        explicitAuthScreenRequested = true
        AuthStorage.clearAnonymousUserId()
        _state.value = AuthState.Unauthenticated
    }

    private suspend fun validateRemoteSession(userId: String): Boolean {
        if (userId.isBlank() || validatedRemoteUserId == userId) return true

        return runCatching {
            SupabaseProvider.client.auth.retrieveUserForCurrentSession(false)
            validatedRemoteUserId = userId
            true
        }.getOrElse { e ->
            if (isInvalidRemoteSessionError(e)) {
                log.w(e) { "Stored Supabase session no longer belongs to an active account; clearing local auth" }
                clearLocalSessionAfterRemoteInvalidation()
                false
            } else {
                log.w(e) { "Unable to validate stored Supabase session; keeping cached auth state" }
                true
            }
        }
    }

    @OptIn(ExperimentalUuidApi::class)
    fun signInAnonymously() {
        _error.value = null
        explicitAuthScreenRequested = false
        val userId = Uuid.random().toString()
        AuthStorage.saveAnonymousUserId("$guestPrefix$userId")
        com.nuvio.app.core.firebase.FirebaseRtdbBackend.setActiveSessionHint(null, null)
        _state.value = AuthState.Authenticated(
            userId = userId,
            email = null,
            isAnonymous = true,
        )
    }

    suspend fun signUpWithEmail(email: String, password: String): Result<Unit> = runCatching {
        _error.value = null
        explicitAuthScreenRequested = false
        AuthStorage.clearAnonymousUserId()
        SupabaseProvider.client.auth.signUpWith(Email) {
            this.email = email
            this.password = password
        }
        val user = SupabaseProvider.client.auth.currentUserOrNull()
        if (user != null && user.id.isNotBlank()) {
            com.nuvio.app.core.firebase.FirebaseRtdbBackend.setActiveSessionHint(user.id, user.email ?: email)
            _state.value = AuthState.Authenticated(
                userId = user.id,
                email = user.email ?: email,
                isAnonymous = false,
            )
        }
        Unit
    }.onFailure { e ->
        log.e(e) { "Email sign-up failed" }
        _error.value = e.safeAuthErrorDescription()
            ?: getString(Res.string.auth_sign_up_failed)
    }

    private val googleExchangeJson = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class GoogleSignInExchangeResponse(
        @SerialName("access_token") val accessToken: String,
        @SerialName("refresh_token") val refreshToken: String,
        @SerialName("token_type") val tokenType: String? = null,
        @SerialName("expires_in") val expiresIn: Long = 3600L,
        val user: UserInfo? = null,
    )

    suspend fun signInWithGoogleIdToken(googleIdToken: String): Result<Unit> = runCatching {
        _error.value = null
        explicitAuthScreenRequested = false
        AuthStorage.clearAnonymousUserId()
        val payload = buildJsonObject {
            put("id_token", googleIdToken)
            put("provider", "google")
        }
        val response = SupabaseProvider.client.functions.invoke("google-signin", payload)
        val result = googleExchangeJson.decodeFromString<GoogleSignInExchangeResponse>(response.bodyAsText())
        val user = result.user ?: SupabaseProvider.client.auth.retrieveUser(result.accessToken)
        SupabaseProvider.client.auth.importSession(
            UserSession(
                accessToken = result.accessToken,
                refreshToken = result.refreshToken,
                expiresIn = result.expiresIn.coerceAtLeast(60L),
                tokenType = result.tokenType?.takeIf { it.isNotBlank() } ?: "bearer",
                user = user,
            ),
        )
        if (user.id.isNotBlank()) {
            com.nuvio.app.core.firebase.FirebaseRtdbBackend.setActiveSessionHint(user.id, user.email)
            _state.value = AuthState.Authenticated(
                userId = user.id,
                email = user.email,
                isAnonymous = false,
            )
        }
        Unit
    }.onFailure { e ->
        log.e(e) { "Google sign-in failed" }
        _error.value = e.safeAuthErrorDescription()
            ?: e.message?.takeIf { it.isNotBlank() }
            ?: getString(Res.string.auth_sign_in_failed)
    }

    suspend fun signInWithEmail(email: String, password: String): Result<Unit> = runCatching {
        _error.value = null
        explicitAuthScreenRequested = false
        AuthStorage.clearAnonymousUserId()
        SupabaseProvider.client.auth.signInWith(Email) {
            this.email = email
            this.password = password
        }
        val user = SupabaseProvider.client.auth.currentUserOrNull()
        if (user != null && user.id.isNotBlank()) {
            com.nuvio.app.core.firebase.FirebaseRtdbBackend.setActiveSessionHint(user.id, user.email ?: email)
            _state.value = AuthState.Authenticated(
                userId = user.id,
                email = user.email ?: email,
                isAnonymous = false,
            )
        }
        Unit
    }.onFailure { e ->
        log.e(e) { "Email sign-in failed" }
        _error.value = e.safeAuthErrorDescription()
            ?: getString(Res.string.auth_sign_in_failed)
    }

    suspend fun signOut(): Result<Unit> {
        _error.value = null
        val anonymousRead = runCatching { AuthStorage.loadAnonymousUserId() }
        val wasAnonymous = anonymousRead.getOrNull() != null
        val anonymousClear = runCatching { AuthStorage.clearAnonymousUserId() }
        validatedRemoteUserId = null
        val remoteSignOut = if (wasAnonymous) {
            Result.success(Unit)
        } else {
            runCatching { SupabaseProvider.client.auth.signOut() }
        }

        val fallbackSessionClear = if (remoteSignOut.isFailure) {
            runCatching { SupabaseProvider.client.auth.clearSession() }
                .onFailure { error -> log.w(error) { "Failed to clear Supabase session after sign-out failure" } }
        } else {
            Result.success(Unit)
        }
        val localCleanup = runCatching { LocalAccountDataCleaner.wipe() }
        explicitAuthScreenRequested = true
        com.nuvio.app.core.firebase.FirebaseRtdbBackend.setActiveSessionHint(null, null)
        _state.value = AuthState.Unauthenticated

        val failure = anonymousRead.exceptionOrNull()
            ?: anonymousClear.exceptionOrNull()
            ?: remoteSignOut.exceptionOrNull()
            ?: fallbackSessionClear.exceptionOrNull()
            ?: localCleanup.exceptionOrNull()
        val cancellation = remoteSignOut.exceptionOrNull() as? CancellationException
            ?: fallbackSessionClear.exceptionOrNull() as? CancellationException
        if (cancellation != null) throw cancellation
        return if (failure == null) {
            Result.success(Unit)
        } else {
            log.e(failure) { "Sign-out did not complete cleanly; all local cleanup steps were attempted" }
            _error.value = failure.message ?: runCatching {
                getString(Res.string.auth_sign_out_failed)
            }.getOrDefault("Sign out failed")
            Result.failure(failure)
        }
    }

    suspend fun prepareForServerSwitch(): Result<Unit> {
        _error.value = null
        val anonymousClear = runCatching { AuthStorage.clearAnonymousUserId() }
        validatedRemoteUserId = null
        val sessionClear = runCatching { SupabaseProvider.client.auth.clearSession() }
        _state.value = AuthState.Unauthenticated
        val failure = anonymousClear.exceptionOrNull() ?: sessionClear.exceptionOrNull()
        val cancellation = sessionClear.exceptionOrNull() as? CancellationException
        if (cancellation != null) throw cancellation
        return if (failure == null) Result.success(Unit) else Result.failure(failure)
    }

    fun reinitialize() {
        sessionStatusJob?.cancel()
        sessionStatusJob = null
        initialized = false
        validatedRemoteUserId = null
        _state.value = AuthState.Loading
        initialize()
    }

    suspend fun signOutIfSessionInvalid(error: Throwable, source: String): Boolean {
        if (!isInvalidRemoteSessionError(error)) return false

        log.w(error) { "$source failed because the current Supabase account/session is no longer valid; clearing local auth" }
        clearLocalSessionAfterRemoteInvalidation()
        return true
    }

    private suspend fun clearLocalSessionAfterRemoteInvalidation() {
        _error.value = null
        AuthStorage.clearAnonymousUserId()
        validatedRemoteUserId = null
        runCatching {
            SupabaseProvider.client.auth.clearSession()
        }.onFailure { e ->
            log.w(e) { "Failed to clear Supabase session after remote invalidation; continuing local reset" }
        }
        val localCleanup = runCatching { LocalAccountDataCleaner.wipe() }
        explicitAuthScreenRequested = true
        com.nuvio.app.core.firebase.FirebaseRtdbBackend.setActiveSessionHint(null, null)
        _state.value = AuthState.Unauthenticated
        localCleanup.onFailure { error ->
            log.e(error) { "Local account cleanup failed after remote session invalidation" }
        }
    }

    suspend fun deleteAccount(): Result<Unit> = runCatching {
        _error.value = null
        SupabaseProvider.client.functions.invoke("delete-account")
        SupabaseProvider.client.auth.signOut()
        validatedRemoteUserId = null
        try {
            LocalAccountDataCleaner.wipe()
        } finally {
            _state.value = AuthState.Unauthenticated
        }
    }.onFailure { e ->
        log.e(e) { "Account deletion failed" }
        _error.value = e.message ?: getString(Res.string.auth_account_deletion_failed)
    }

    fun clearError() {
        _error.value = null
    }

    private fun isInvalidRemoteSessionError(error: Throwable): Boolean {
        val restError = error.findCause<RestException>()
        if (restError?.statusCode == 401 || restError?.statusCode == 403) return true

        val message = buildString {
            append(error.message.orEmpty())
            if (restError != null) {
                append(' ')
                append(restError.error)
                append(' ')
                append(restError.description)
            }
        }.lowercase()

        return (
            "jwt" in message &&
                ("invalid" in message || "expired" in message || "malformed" in message)
            ) || (
            "user" in message &&
                ("does not exist" in message || "not found" in message || "deleted" in message)
            ) || (
            "foreign key" in message &&
                ("auth.users" in message || "user_id" in message)
            )
    }

    private inline fun <reified T : Throwable> Throwable.findCause(): T? {
        var current: Throwable? = this
        while (current != null) {
            if (current is T) return current
            current = current.cause
        }
        return null
    }

    private fun Throwable.safeAuthErrorDescription(): String? =
        findCause<AuthRestException>()
            ?.errorDescription
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: findCause<RestException>()
                ?.description
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
}
