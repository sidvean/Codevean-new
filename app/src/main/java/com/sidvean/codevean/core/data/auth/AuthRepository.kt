package com.sidvean.codevean.core.data.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.memory.UserMemoryStore
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiException
import com.sidvean.codevean.core.data.remote.GitHubUserDto
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.util.suspendRunCatching
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthCredential
import com.google.firebase.auth.OAuthProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class AuthProvider {
    GITHUB,
    GOOGLE
}

sealed interface AuthOutcome<out T> {
    data class Success<T>(val value: T) : AuthOutcome<T>
    data object Canceled : AuthOutcome<Nothing>
    data class Failure(val message: String, val cause: Throwable? = null) : AuthOutcome<Nothing>
}

enum class GitHubTokenSource { NONE, OAUTH, PAT }

enum class GitHubConnectionHealth { DISCONNECTED, UNKNOWN, VALID, EXPIRED, OFFLINE }

sealed interface AuthMode {
    data object Offline : AuthMode

    data class SignedIn(
        val uid: String,
        val displayName: String?,
        val email: String?,
        val avatarUrl: String?,
        val primaryProvider: AuthProvider,
        val linkedProviders: Set<AuthProvider> = setOf(primaryProvider)
    ) : AuthMode
}

data class AuthUiState(
    val mode: AuthMode = AuthMode.Offline,
    val isGitHubConnected: Boolean = false,
    val gitHubUsername: String? = null,
    val gitHubDisplayName: String? = null,
    val gitHubAvatarUrl: String? = null,
    val gitHubTokenSource: GitHubTokenSource = GitHubTokenSource.NONE,
    val gitHubHealth: GitHubConnectionHealth = GitHubConnectionHealth.DISCONNECTED,
    val gitHubScopes: Set<String> = emptySet(),
    val pendingCollisionEmail: String? = null,
    val isFirebaseAvailable: Boolean = false,
    val isBusy: Boolean = false,
    val errorMessage: String? = null
)

internal data class AuthErrorDecision(
    val userMessage: String?,
    val isCancellation: Boolean = false
)

internal interface GitHubTokenStore {
    suspend fun saveGitHubToken(token: String, source: GitHubTokenSource)
    suspend fun clearGitHubToken()
    fun hasGitHubToken(): Boolean
    fun getGitHubTokenSource(): GitHubTokenSource
    suspend fun getGitHubToken(): String? = null
    suspend fun getCopilotBridgeToken(): String? = null
    suspend fun saveCopilotBridgeToken(token: String) {}
    suspend fun clearCopilotBridgeToken() {}
    val vaultChanges: Flow<String> get() = emptyFlow()
}

private class SecretVaultGitHubTokenStore(
    private val secretVault: SecretVault
) : GitHubTokenStore {
    override suspend fun saveGitHubToken(token: String, source: GitHubTokenSource) {
        secretVault.saveGitHubToken(token, source)
    }

    override suspend fun clearGitHubToken() {
        secretVault.clearGitHubToken()
    }

    override fun hasGitHubToken(): Boolean = secretVault.hasGitHubToken()

    override fun getGitHubTokenSource(): GitHubTokenSource = secretVault.getGitHubTokenSource()

    override suspend fun getGitHubToken(): String? = secretVault.getGitHubToken()

    override suspend fun getCopilotBridgeToken(): String? = secretVault.getCopilotBridgeToken()

    override suspend fun saveCopilotBridgeToken(token: String) {
        secretVault.saveCopilotBridgeToken(token)
    }

    override suspend fun clearCopilotBridgeToken() {
        secretVault.clearCopilotBridgeToken()
    }

    override val vaultChanges: Flow<String>
        get() = secretVault.vaultChanges
}

/**
 * Unified offline-first authentication repository for Codevean.
 *
 * - Default mode is [AuthMode.Offline]; local projects, Weave, and Core BYOK never require sign-in.
 * - App identity ([AuthMode.SignedIn]) is strictly backed by a real [FirebaseUser] and decoupled
 *   from GitHub API token state (PAT or OAuth).
 * - GitHub OAuth via Firebase (`github.com`) stores the returned OAuth accessToken exclusively in
 *   [SecretVault] (AndroidKeyStore AES-256-GCM) with provenance [GitHubTokenSource.OAUTH].
 * - Google Sign-In uses Jetpack [CredentialManager] (`GetSignInWithGoogleOption`, single option per
 *   request) and leaves GitHub connection state independent until linked or configured via PAT.
 * - Safely guards Firebase initialization so missing `google-services.json` or offline devices
 *   degrade cleanly to Offline Mode without crashing.
 */
class AuthRepository internal constructor(
    private val tokenStore: GitHubTokenStore,
    private val fetchGitHubUser: suspend () -> Result<GitHubUserDto>,
    private val firebaseAuth: FirebaseAuth?,
    private val clearCredentialManagerState: suspend () -> Unit,
    private val resolveGoogleWebClientIdFn: () -> String?,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val resolveSigningSha1Fn: () -> String? = { null },
    private val profileCache: SharedAuthProfileCache? = null
) {

    constructor(
        context: Context,
        secretVault: SecretVault,
        gitHubApiClient: GitHubApiClient,
        userMemoryStore: UserMemoryStore? = null
    ) : this(
        tokenStore = SecretVaultGitHubTokenStore(secretVault),
        fetchGitHubUser = {
            gitHubApiClient.getAuthenticatedUser().also { result ->
                result.onSuccess { ghUser ->
                    runCatching {
                        userMemoryStore?.seedFromGitHub(
                            name = ghUser.name,
                            login = ghUser.login
                        )
                    }
                }
            }
        },
        firebaseAuth = resolveFirebaseAuthSafely(context.applicationContext),
        clearCredentialManagerState = {
            CredentialManager.create(context.applicationContext)
                .clearCredentialState(ClearCredentialStateRequest())
        },
        resolveGoogleWebClientIdFn = { resolveGoogleWebClientId(context.applicationContext) },
        clockMs = { System.currentTimeMillis() },
        resolveSigningSha1Fn = { resolveInstalledAppSha1(context.applicationContext) },
        profileCache = SharedAuthProfileCache(context.applicationContext)
    )

    private data class PendingGitHubLink(
        val credential: AuthCredential,
        val expectedEmail: String?,
        val capturedAtMs: Long
    )

    private val oAuthMutex = Mutex()
    private val silentRefreshMutex = Mutex()

    @Volatile
    private var isGitHubOAuthInFlight: Boolean = false

    @Volatile
    private var pendingGitHubLink: PendingGitHubLink? = null

    private val _authState = MutableStateFlow(
        run {
            val hasToken = tokenStore.hasGitHubToken()
            val tokenSource = if (hasToken) tokenStore.getGitHubTokenSource() else GitHubTokenSource.NONE
            val cachedProfile = if (hasToken) profileCache?.read() else null
            AuthUiState(
                mode = firebaseAuth?.currentUser?.toAuthMode() ?: AuthMode.Offline,
                isGitHubConnected = hasToken,
                gitHubUsername = cachedProfile?.username?.takeIf { it.isNotEmpty() },
                gitHubDisplayName = cachedProfile?.displayName?.takeIf { it.isNotEmpty() },
                gitHubAvatarUrl = cachedProfile?.avatarUrl?.takeIf { it.isNotEmpty() },
                gitHubTokenSource = tokenSource,
                gitHubHealth = if (hasToken) GitHubConnectionHealth.UNKNOWN else GitHubConnectionHealth.DISCONNECTED,
                isFirebaseAvailable = firebaseAuth != null
            )
        }
    )
    val authState: StateFlow<AuthUiState> = _authState.asStateFlow()

    private val authStateListener = FirebaseAuth.AuthStateListener { auth ->
        val user = auth.currentUser
        _authState.update { state ->
            val hasToken = tokenStore.hasGitHubToken()
            val tokenSource = if (hasToken) tokenStore.getGitHubTokenSource() else GitHubTokenSource.NONE
            // Avoid clobbering GitHub connection state mid-OAuth before saveGitHubToken completes.
            val keepInFlightGitHub = isGitHubOAuthInFlight
            val existingSignedIn = state.mode as? AuthMode.SignedIn
            val resolvedMode = user?.toAuthMode(
                preferredProvider = existingSignedIn
                    ?.takeIf { it.uid == user.uid }
                    ?.primaryProvider
            ) ?: AuthMode.Offline

            state.copy(
                mode = resolvedMode,
                isGitHubConnected = if (keepInFlightGitHub) state.isGitHubConnected || hasToken else hasToken,
                gitHubUsername = when {
                    keepInFlightGitHub -> state.gitHubUsername
                    hasToken -> state.gitHubUsername
                    else -> null
                },
                gitHubTokenSource = when {
                    keepInFlightGitHub -> if (hasToken) tokenSource else state.gitHubTokenSource
                    hasToken -> tokenSource
                    else -> GitHubTokenSource.NONE
                },
                gitHubHealth = when {
                    keepInFlightGitHub -> state.gitHubHealth
                    hasToken -> if (state.gitHubHealth == GitHubConnectionHealth.DISCONNECTED) {
                        GitHubConnectionHealth.UNKNOWN
                    } else {
                        state.gitHubHealth
                    }
                    else -> GitHubConnectionHealth.DISCONNECTED
                },
                gitHubScopes = if (keepInFlightGitHub || hasToken) state.gitHubScopes else emptySet(),
                isFirebaseAvailable = true
            )
        }
    }

    private val vaultObserverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        firebaseAuth?.addAuthStateListener(authStateListener)
        vaultObserverScope.launch {
            tokenStore.vaultChanges.collect { changedKey ->
                if (changedKey == SecretVault.KEY_VAULT_RESET && !tokenStore.hasGitHubToken()) {
                    profileCache?.clear()
                    _authState.update { state ->
                        state.copy(
                            isGitHubConnected = false,
                            gitHubUsername = null,
                            gitHubDisplayName = null,
                            gitHubAvatarUrl = null,
                            gitHubTokenSource = GitHubTokenSource.NONE,
                            gitHubHealth = GitHubConnectionHealth.DISCONNECTED,
                            gitHubScopes = emptySet()
                        )
                    }
                }
            }
        }
    }

    /**
     * Recovers a pending Firebase OAuth result if Android recreated [Activity] while the user was
     * completing GitHub sign-in or 2FA in Chrome Custom Tabs. Safe to call from `onResume()`.
     */
    suspend fun consumePendingAuthResult() {
        val auth = firebaseAuth ?: return
        if (isGitHubOAuthInFlight) return
        if (auth.pendingAuthResult == null) return

        oAuthMutex.withLock {
            if (isGitHubOAuthInFlight) return
            val currentPending = auth.pendingAuthResult ?: return
            isGitHubOAuthInFlight = true
            _authState.update { it.copy(isBusy = true, errorMessage = null, pendingCollisionEmail = null) }
            try {
                val authResult = currentPending.awaitResult()
                completeGitHubAuthSuccess(
                    auth = auth,
                    authResult = authResult,
                    preferredProvider = if (auth.currentUser?.providerData?.any { it.providerId == GOOGLE_PROVIDER_ID } == true) {
                        null
                    } else {
                        AuthProvider.GITHUB
                    }
                )
            } catch (e: FirebaseAuthUserCollisionException) {
                recoverFromGitHubCollision(
                    auth = auth,
                    collision = e,
                    fallbackUser = auth.currentUser
                )
            } catch (e: CancellationException) {
                _authState.update { it.copy(isBusy = false) }
                throw e
            } catch (e: Exception) {
                logWarning("Pending GitHub OAuth did not complete: ${e::class.java.simpleName}: ${e.message}")
                handleProviderError(e, providerLabel = "GitHub")
            } finally {
                isGitHubOAuthInFlight = false
            }
        }
    }

    /**
     * Sign in with GitHub via Firebase OAuthProvider, saving the OAuth access token into
     * AndroidKeyStore [SecretVault] and immediately fetching the authenticated GitHub handle and scopes.
     */
    suspend fun signInWithGitHub(activity: Activity): AuthOutcome<AuthMode.SignedIn> {
        val auth = firebaseAuth
        if (auth == null) {
            val msg = "Cloud sign-in is unavailable in this build. Continue offline or add a GitHub PAT in Tools."
            _authState.update { it.copy(isBusy = false, errorMessage = msg, pendingCollisionEmail = null) }
            return AuthOutcome.Failure(msg)
        }

        return oAuthMutex.withLock {
            isGitHubOAuthInFlight = true
            _authState.update { it.copy(isBusy = true, errorMessage = null, pendingCollisionEmail = null) }
            try {
                val provider = buildGitHubProvider()
                val currentUser = auth.currentUser
                val hasGoogleProvider = currentUser?.providerData?.any { it.providerId == GOOGLE_PROVIDER_ID } == true
                val hasGitHubProvider = currentUser?.providerData?.any { it.providerId == GITHUB_PROVIDER_ID } == true
                val authResult = when {
                    currentUser != null && hasGoogleProvider && !hasGitHubProvider -> {
                        currentUser.startActivityForLinkWithProvider(activity, provider).awaitResult()
                    }
                    currentUser != null && hasGitHubProvider -> {
                        try {
                            currentUser.startActivityForReauthenticateWithProvider(activity, provider).awaitResult()
                        } catch (reauthCancel: CancellationException) {
                            throw reauthCancel
                        } catch (reauthError: Exception) {
                            val decision = mapFirebaseAuthError(reauthError, providerLabel = "GitHub")
                            if (decision.isCancellation) throw reauthError
                            auth.startActivityForSignInWithProvider(activity, provider).awaitResult()
                        }
                    }
                    else -> {
                        auth.startActivityForSignInWithProvider(activity, provider).awaitResult()
                    }
                }

                val signedIn = completeGitHubAuthSuccess(
                    auth = auth,
                    authResult = authResult,
                    fallbackUser = currentUser,
                    preferredProvider = if (hasGoogleProvider) {
                        AuthProvider.GOOGLE
                    } else {
                        AuthProvider.GITHUB
                    }
                )
                AuthOutcome.Success(signedIn)
            } catch (e: FirebaseAuthUserCollisionException) {
                recoverFromGitHubCollision(
                    auth = auth,
                    collision = e,
                    fallbackUser = auth.currentUser
                )
            } catch (e: CancellationException) {
                _authState.update { it.copy(isBusy = false, errorMessage = null) }
                throw e
            } catch (e: Exception) {
                logWarning("GitHub sign-in did not complete: ${e::class.java.simpleName}: ${e.message}")
                handleProviderError(e, providerLabel = "GitHub")
            } finally {
                isGitHubOAuthInFlight = false
            }
        }
    }

    /**
     * Sign in with Google via Jetpack [CredentialManager] (`GetSignInWithGoogleOption`, single option
     * per request) and authenticate into Firebase. Leaves [AuthUiState.isGitHubConnected] untouched
     * unless a valid, non-expired, email-matching pending GitHub OAuth credential is auto-linked.
     */
    suspend fun signInWithGoogle(activity: Activity): AuthOutcome<AuthMode.SignedIn> {
        val auth = firebaseAuth
        if (auth == null) {
            val msg = "Google Sign-In is unavailable in this build. Local workspaces work fully offline."
            _authState.update { it.copy(isBusy = false, errorMessage = msg) }
            return AuthOutcome.Failure(msg)
        }

        val webClientId = resolveGoogleWebClientIdFn()
        if (webClientId.isNullOrBlank()) {
            val msg = "Google Web Client ID is not configured for this build. Ensure google-services.json includes a Web OAuth client (client_type 3)."
            _authState.update { it.copy(isBusy = false, errorMessage = msg) }
            return AuthOutcome.Failure(msg)
        }

        return oAuthMutex.withLock {
            _authState.update { it.copy(isBusy = true, errorMessage = null) }
            try {
                val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = webClientId)
                    .build()
                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(signInOption)
                    .build()

                val activityCredentialManager = CredentialManager.create(activity)
                val credentialResponse = activityCredentialManager.getCredential(
                    context = activity,
                    request = request
                )
                val credential = credentialResponse.credential
                if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val googleCredential = GoogleIdTokenCredential.createFrom(credential.data)
                    val idToken = googleCredential.idToken.trim()
                    if (idToken.isEmpty()) {
                        val msg = "Google did not return a valid ID token. Please try again."
                        _authState.update { it.copy(isBusy = false, errorMessage = msg) }
                        return@withLock AuthOutcome.Failure(msg)
                    }

                    val firebaseCredential = GoogleAuthProvider.getCredential(idToken, null)
                    val preExistingUser = auth.currentUser
                    val authResult = if (preExistingUser != null &&
                        preExistingUser.providerData.any { it.providerId == GITHUB_PROVIDER_ID } &&
                        preExistingUser.providerData.none { it.providerId == GOOGLE_PROVIDER_ID }
                    ) {
                        try {
                            preExistingUser.linkWithCredential(firebaseCredential).awaitResult()
                        } catch (_: FirebaseAuthUserCollisionException) {
                            auth.signInWithCredential(firebaseCredential).awaitResult()
                        }
                    } else {
                        auth.signInWithCredential(firebaseCredential).awaitResult()
                    }
                    var user = authResult.user ?: auth.currentUser

                    // Only auto-link a pending GitHub OAuth credential within the 5-minute TTL
                    // AND when the Google account email matches the collision email.
                    val pendingToLink = pendingGitHubLink
                    pendingGitHubLink = null
                    val initialUser = user
                    val effectiveSignedInEmail = initialUser?.email?.takeIf { it.isNotBlank() }
                        ?: googleCredential.id.takeIf { it.contains("@") }
                    if (initialUser != null && pendingToLink != null &&
                        canAutoLinkPendingGitHub(
                            expectedEmail = pendingToLink.expectedEmail,
                            capturedAtMs = pendingToLink.capturedAtMs,
                            signedInEmail = effectiveSignedInEmail,
                            nowMs = clockMs()
                        )
                    ) {
                        suspendRunCatching {
                            val linked = initialUser.linkWithCredential(pendingToLink.credential).awaitResult()
                            user = linked.user ?: initialUser
                            val linkedToken = (linked.credential as? OAuthCredential)?.accessToken?.trim()
                            if (!linkedToken.isNullOrBlank()) {
                                tokenStore.saveGitHubToken(linkedToken, GitHubTokenSource.OAUTH)
                            }
                        }.onFailure { err ->
                            logWarning("Best-effort pending GitHub credential link skipped: ${err.message}")
                        }
                    }

                    val baseSignedIn = user?.toAuthMode(preferredProvider = AuthProvider.GOOGLE)
                        ?: throw IllegalStateException("Google authentication succeeded without a Firebase user.")

                    val signedIn = baseSignedIn.copy(
                        displayName = baseSignedIn.displayName ?: googleCredential.displayName?.takeIf { it.isNotBlank() },
                        email = baseSignedIn.email ?: googleCredential.id.takeIf { it.contains("@") },
                        avatarUrl = baseSignedIn.avatarUrl ?: googleCredential.profilePictureUri?.toString()
                    )

                    val hasGitHubToken = tokenStore.hasGitHubToken()
                    val tokenSource = if (hasGitHubToken) tokenStore.getGitHubTokenSource() else GitHubTokenSource.NONE
                    var resolvedGitHubUser = _authState.value.gitHubUsername
                    var resolvedHealth = if (hasGitHubToken) {
                        _authState.value.gitHubHealth.takeIf { it != GitHubConnectionHealth.DISCONNECTED }
                            ?: GitHubConnectionHealth.UNKNOWN
                    } else {
                        GitHubConnectionHealth.DISCONNECTED
                    }
                    var resolvedScopes = if (hasGitHubToken) _authState.value.gitHubScopes else emptySet()

                    if (hasGitHubToken && (resolvedGitHubUser.isNullOrBlank() || resolvedHealth == GitHubConnectionHealth.UNKNOWN)) {
                        val userResult = fetchGitHubUser()
                        userResult.onSuccess { ghUser ->
                            resolvedGitHubUser = ghUser.login
                            resolvedHealth = GitHubConnectionHealth.VALID
                            resolvedScopes = ghUser.scopes
                        }.onFailure { err ->
                            resolvedHealth = classifyGitHubFailureHealth(err)
                        }
                    }

                    _authState.update { state ->
                        state.copy(
                            mode = signedIn,
                            isGitHubConnected = hasGitHubToken,
                            gitHubUsername = if (hasGitHubToken) resolvedGitHubUser else null,
                            gitHubTokenSource = tokenSource,
                            gitHubHealth = resolvedHealth,
                            gitHubScopes = resolvedScopes,
                            pendingCollisionEmail = null,
                            isFirebaseAvailable = true,
                            isBusy = false,
                            errorMessage = null
                        )
                    }
                    AuthOutcome.Success(signedIn)
                } else {
                    val msg = "Unexpected Google credential type returned."
                    _authState.update { it.copy(isBusy = false, errorMessage = msg) }
                    AuthOutcome.Failure(msg)
                }
            } catch (e: CancellationException) {
                _authState.update { it.copy(isBusy = false, errorMessage = null) }
                throw e
            } catch (e: Exception) {
                logWarning("Google sign-in did not complete: ${e::class.java.simpleName}: ${e.message}")
                handleGoogleError(e)
            }
        }
    }

    /**
     * Links a GitHub account to the currently signed-in Google Firebase user, storing the returned
     * GitHub OAuth accessToken in [SecretVault] and fetching the GitHub handle and scopes.
     */
    suspend fun linkGitHubToCurrentAccount(activity: Activity): AuthOutcome<String?> {
        val auth = firebaseAuth
        val currentUser = auth?.currentUser
        if (auth == null || currentUser == null) {
            return when (val outcome = signInWithGitHub(activity)) {
                is AuthOutcome.Success -> AuthOutcome.Success(_authState.value.gitHubUsername)
                is AuthOutcome.Canceled -> AuthOutcome.Canceled
                is AuthOutcome.Failure -> outcome
            }
        }

        return oAuthMutex.withLock {
            isGitHubOAuthInFlight = true
            _authState.update { it.copy(isBusy = true, errorMessage = null, pendingCollisionEmail = null) }
            try {
                val provider = buildGitHubProvider()
                val hasGitHubProvider = currentUser.providerData.any { it.providerId == GITHUB_PROVIDER_ID }
                val authResult = if (hasGitHubProvider) {
                    try {
                        currentUser.startActivityForReauthenticateWithProvider(activity, provider).awaitResult()
                    } catch (reauthCancel: CancellationException) {
                        throw reauthCancel
                    } catch (reauthError: Exception) {
                        val decision = mapFirebaseAuthError(reauthError, providerLabel = "GitHub")
                        if (decision.isCancellation) throw reauthError
                        auth.startActivityForSignInWithProvider(activity, provider).awaitResult()
                    }
                } else {
                    currentUser.startActivityForLinkWithProvider(activity, provider).awaitResult()
                }

                completeGitHubAuthSuccess(
                    auth = auth,
                    authResult = authResult,
                    fallbackUser = currentUser,
                    preferredProvider = null
                )
                AuthOutcome.Success(_authState.value.gitHubUsername)
            } catch (e: FirebaseAuthUserCollisionException) {
                when (
                    val recovered = recoverFromGitHubCollision(
                        auth = auth,
                        collision = e,
                        fallbackUser = currentUser
                    )
                ) {
                    is AuthOutcome.Success -> AuthOutcome.Success(_authState.value.gitHubUsername)
                    is AuthOutcome.Canceled -> AuthOutcome.Canceled
                    is AuthOutcome.Failure -> recovered
                }
            } catch (e: CancellationException) {
                _authState.update { it.copy(isBusy = false, errorMessage = null) }
                throw e
            } catch (e: Exception) {
                logWarning("GitHub link failed: ${e::class.java.simpleName}: ${e.message}")
                handleProviderError(e, providerLabel = "GitHub")
            } finally {
                isGitHubOAuthInFlight = false
            }
        }
    }

    /**
     * Handles Firebase GitHub OAuth account collisions without ever synthesizing a fake Firebase
     * [AuthMode.SignedIn] session.
     *
     * - Captures a 5-minute, email-scoped [PendingGitHubLink] credential when provided.
     * - For `ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL` while signed out, records
     *   [AuthUiState.pendingCollisionEmail] so the UI can show a one-tap "Continue with Google to link"
     *   CTA while keeping [AuthMode.Offline] intact.
     */
    private suspend fun recoverFromGitHubCollision(
        auth: FirebaseAuth,
        collision: FirebaseAuthUserCollisionException,
        fallbackUser: FirebaseUser?
    ): AuthOutcome<AuthMode.SignedIn> {
        val updatedCredential = collision.updatedCredential
        val collisionEmail = collision.email?.trim()?.takeIf { it.isNotEmpty() }
        if (updatedCredential != null) {
            pendingGitHubLink = PendingGitHubLink(
                credential = updatedCredential,
                expectedEmail = collisionEmail,
                capturedAtMs = clockMs()
            )
        }

        // If the collision is ERROR_CREDENTIAL_ALREADY_IN_USE and no user is signed in,
        // try signing in directly with the updated credential.
        if (updatedCredential != null && fallbackUser == null && collision.errorCode == "ERROR_CREDENTIAL_ALREADY_IN_USE") {
            val directResult = suspendRunCatching {
                auth.signInWithCredential(updatedCredential).awaitResult()
            }.getOrNull()
            if (directResult != null) {
                pendingGitHubLink = null
                val signedIn = completeGitHubAuthSuccess(
                    auth = auth,
                    authResult = directResult,
                    fallbackUser = directResult.user,
                    preferredProvider = AuthProvider.GITHUB
                )
                return AuthOutcome.Success(signedIn)
            }
        }

        val isDifferentProviderCollision =
            collision.errorCode == "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL"
        val existingSignedIn = _authState.value.mode as? AuthMode.SignedIn
        val realSignedIn = fallbackUser?.toAuthMode(preferredProvider = existingSignedIn?.primaryProvider)
            ?: auth.currentUser?.toAuthMode(preferredProvider = existingSignedIn?.primaryProvider)

        val decision = mapFirebaseAuthError(collision, providerLabel = "GitHub")
        val errorMessage = if (fallbackUser != null && !isDifferentProviderCollision) {
            "This GitHub account is already linked to another Codevean login. Sign out and choose Continue with GitHub, or paste a Personal Access Token."
        } else {
            decision.userMessage ?: GITHUB_CANCELED_DIAGNOSTIC_MESSAGE
        }
        val hasToken = tokenStore.hasGitHubToken()
        val source = if (hasToken) tokenStore.getGitHubTokenSource() else GitHubTokenSource.NONE

        _authState.update { state ->
            state.copy(
                mode = realSignedIn ?: AuthMode.Offline,
                isGitHubConnected = hasToken,
                gitHubUsername = if (hasToken) state.gitHubUsername else null,
                gitHubTokenSource = source,
                gitHubHealth = if (hasToken) {
                    state.gitHubHealth.takeIf { it != GitHubConnectionHealth.DISCONNECTED }
                        ?: GitHubConnectionHealth.UNKNOWN
                } else {
                    GitHubConnectionHealth.DISCONNECTED
                },
                gitHubScopes = if (hasToken) state.gitHubScopes else emptySet(),
                pendingCollisionEmail = if (isDifferentProviderCollision) {
                    collisionEmail ?: ""
                } else {
                    null
                },
                isFirebaseAvailable = true,
                isBusy = false,
                errorMessage = errorMessage
            )
        }
        return AuthOutcome.Failure(errorMessage, collision)
    }

    private suspend fun completeGitHubAuthSuccess(
        auth: FirebaseAuth,
        authResult: AuthResult,
        fallbackUser: FirebaseUser? = null,
        preferredProvider: AuthProvider?
    ): AuthMode.SignedIn {
        val user = authResult.user ?: fallbackUser ?: auth.currentUser
            ?: throw IllegalStateException("GitHub authentication succeeded without a Firebase user.")
        val signedIn = user.toAuthMode(preferredProvider = preferredProvider)

        val accessToken = (authResult.credential as? OAuthCredential)?.accessToken?.trim()
        if (!accessToken.isNullOrBlank()) {
            tokenStore.saveGitHubToken(accessToken, GitHubTokenSource.OAUTH)
        }

        val additionalHandle = authResult.additionalUserInfo?.username?.takeIf { it.isNotBlank() }
        val hasToken = tokenStore.hasGitHubToken()
        val tokenSource = if (hasToken) tokenStore.getGitHubTokenSource() else GitHubTokenSource.NONE
        var resolvedHandle = additionalHandle
        var resolvedDisplayName = signedIn.displayName?.takeIf { it.isNotBlank() }
        var resolvedAvatarUrl = signedIn.avatarUrl?.takeIf { it.isNotBlank() }
        var resolvedHealth = if (hasToken) GitHubConnectionHealth.UNKNOWN else GitHubConnectionHealth.DISCONNECTED
        var resolvedScopes = emptySet<String>()

        if (hasToken) {
            val ghResult = fetchGitHubUser()
            ghResult.onSuccess { ghUser ->
                resolvedHandle = ghUser.login
                resolvedDisplayName = ghUser.name?.takeIf { it.isNotBlank() } ?: resolvedDisplayName
                resolvedAvatarUrl = ghUser.avatarUrl?.takeIf { it.isNotBlank() } ?: resolvedAvatarUrl
                resolvedHealth = GitHubConnectionHealth.VALID
                resolvedScopes = ghUser.scopes
            }.onFailure { err ->
                resolvedHealth = classifyGitHubFailureHealth(err)
            }
            profileCache?.save(
                username = resolvedHandle,
                displayName = resolvedDisplayName,
                avatarUrl = resolvedAvatarUrl
            )
        } else {
            profileCache?.clear()
        }

        pendingGitHubLink = null
        _authState.update { state ->
            state.copy(
                mode = signedIn,
                isGitHubConnected = hasToken,
                gitHubUsername = resolvedHandle ?: state.gitHubUsername,
                gitHubDisplayName = resolvedDisplayName ?: state.gitHubDisplayName,
                gitHubAvatarUrl = resolvedAvatarUrl ?: state.gitHubAvatarUrl,
                gitHubTokenSource = tokenSource,
                gitHubHealth = resolvedHealth,
                gitHubScopes = if (hasToken) resolvedScopes else emptySet(),
                pendingCollisionEmail = null,
                isFirebaseAvailable = true,
                isBusy = false,
                errorMessage = if (accessToken.isNullOrBlank() && !hasToken) {
                    "Signed in, but GitHub did not return an API access token. Add a PAT in Tools if needed."
                } else {
                    null
                }
            )
        }
        return signedIn
    }

    /**
     * Signs out of Firebase and clears Android Credential Manager state.
     *
     * - Always removes OAuth-acquired GitHub tokens from [SecretVault].
     * - Preserves manually added GitHub PATs unless [clearManualPat] is `true`.
     * - Local workspaces, Room records, and BYOK API keys always remain untouched.
     */
    suspend fun signOut(clearManualPat: Boolean = false) {
        oAuthMutex.withLock {
            _authState.update { it.copy(isBusy = true, errorMessage = null) }
            withContext(NonCancellable) {
                pendingGitHubLink = null
                isGitHubOAuthInFlight = false

                suspendRunCatching {
                    clearCredentialManagerState()
                }.onFailure { err ->
                    logWarning("Could not clear Credential Manager state: ${err.message}")
                }

                suspendRunCatching {
                    firebaseAuth?.signOut()
                }.onFailure { err ->
                    logWarning("Firebase signOut warning: ${err.message}")
                }

                val previousState = _authState.value
                val currentTokenSource = tokenStore.getGitHubTokenSource()
                val shouldClearToken = currentTokenSource == GitHubTokenSource.OAUTH || clearManualPat
                if (shouldClearToken) {
                    suspendRunCatching {
                        tokenStore.clearGitHubToken()
                    }
                }

                val hasRemainingToken = tokenStore.hasGitHubToken()
                if (!hasRemainingToken) {
                    profileCache?.clear()
                }
                val remainingSource = if (hasRemainingToken) {
                    tokenStore.getGitHubTokenSource()
                } else {
                    GitHubTokenSource.NONE
                }

                _authState.update {
                    AuthUiState(
                        mode = AuthMode.Offline,
                        isGitHubConnected = hasRemainingToken,
                        gitHubUsername = if (hasRemainingToken) previousState.gitHubUsername else null,
                        gitHubDisplayName = if (hasRemainingToken) previousState.gitHubDisplayName else null,
                        gitHubAvatarUrl = if (hasRemainingToken) previousState.gitHubAvatarUrl else null,
                        gitHubTokenSource = remainingSource,
                        gitHubHealth = if (hasRemainingToken) {
                            previousState.gitHubHealth.takeIf { it != GitHubConnectionHealth.DISCONNECTED }
                                ?: GitHubConnectionHealth.UNKNOWN
                        } else {
                            GitHubConnectionHealth.DISCONNECTED
                        },
                        gitHubScopes = if (hasRemainingToken) previousState.gitHubScopes else emptySet(),
                        pendingCollisionEmail = null,
                        isFirebaseAvailable = firebaseAuth != null,
                        isBusy = false,
                        errorMessage = null
                    )
                }
            }
        }
    }

    /**
     * Marks the currently stored GitHub token as expired (e.g., after an HTTP 401 Unauthorized).
     */
    fun reportGitHubAuthExpired() {
        _authState.update { state ->
            if (!tokenStore.hasGitHubToken() && !state.isGitHubConnected) {
                state.copy(
                    isGitHubConnected = false,
                    gitHubTokenSource = GitHubTokenSource.NONE,
                    gitHubHealth = GitHubConnectionHealth.DISCONNECTED,
                    gitHubScopes = emptySet()
                )
            } else {
                state.copy(
                    isGitHubConnected = true,
                    gitHubTokenSource = tokenStore.getGitHubTokenSource().takeIf { it != GitHubTokenSource.NONE }
                        ?: state.gitHubTokenSource,
                    gitHubHealth = GitHubConnectionHealth.EXPIRED
                )
            }
        }
    }

    /**
     * Attempts ONE silent session recovery for [AiProvider.CODEVEAN_CLOUD] or
     * [AiProvider.GITHUB_COPILOT] after an HTTP 401 before surfacing an auth error to the UI:
     * 1. Consumes any pending Firebase GitHub OAuth result and refreshes the Firebase ID token.
     * 2. Verifies the stored GitHub OAuth token against `api.github.com/user`.
     *    If GitHub itself returns 401/403 (revoked/expired), marks auth expired and returns `false`.
     * 3. For GitHub Copilot, tries a silent token re-exchange at the trusted Copilot Bridge origin
     *    using the verified GitHub OAuth token; if unavailable and a stale dedicated bridge token
     *    was masking the valid GitHub OAuth token, clears the stale bridge token so requests fall
     *    back cleanly to the verified GitHub OAuth token.
     * 4. For Codevean Cloud, returns `true` when the GitHub OAuth token is verified live so the
     *    client can retry the request once silently.
     */
    suspend fun silentlyRefreshCloudOrCopilotSession(
        provider: AiProvider,
        httpClient: OkHttpClient? = null,
        copilotBridgeBaseUrl: String = BuildConfig.DEFAULT_COPILOT_BRIDGE_URL
    ): Boolean {
        if (provider != AiProvider.CODEVEAN_CLOUD && provider != AiProvider.GITHUB_COPILOT) {
            return false
        }
        return silentRefreshMutex.withLock {
            val tokenBefore = suspendRunCatching { tokenStore.getGitHubToken()?.trim().orEmpty() }
                .getOrDefault("")

            // Best-effort pickup of any pending Firebase GitHub OAuth result + ID token refresh.
            suspendRunCatching { consumePendingAuthResult() }
            suspendRunCatching { firebaseAuth?.currentUser?.getIdToken(true)?.awaitResult() }

            val gitHubToken = suspendRunCatching { tokenStore.getGitHubToken()?.trim().orEmpty() }
                .getOrDefault("")
            if (gitHubToken.isEmpty()) {
                if (_authState.value.isGitHubConnected) {
                    reportGitHubAuthExpired()
                }
                return@withLock false
            }

            val tokenUpdatedByPendingResult = gitHubToken != tokenBefore

            // Verify whether the stored GitHub OAuth token itself is still valid.
            val userResult = suspendRunCatching { fetchGitHubUser() }.getOrElse { Result.failure(it) }
            val ghUser = userResult.getOrNull()
            if (ghUser == null) {
                val err = userResult.exceptionOrNull()
                if (err is GitHubApiException.Unauthorized && (err.httpCode == 401 || err.httpCode == 403)) {
                    reportGitHubAuthExpired()
                }
                return@withLock false
            }

            // GitHub OAuth token is valid — sync healthy state immediately.
            suspendRunCatching {
                syncGitHubConnectionState(
                    usernameHint = ghUser.login,
                    health = GitHubConnectionHealth.VALID,
                    scopes = ghUser.scopes
                )
            }

            when (provider) {
                AiProvider.GITHUB_COPILOT -> {
                    val staleBridgeToken = suspendRunCatching {
                        tokenStore.getCopilotBridgeToken()?.trim().orEmpty()
                    }.getOrDefault("")

                    // Try silent re-exchange with the trusted Copilot Bridge origin first.
                    val exchangedToken = if (httpClient != null) {
                        exchangeGitHubTokenForCopilotBridge(
                            httpClient = httpClient,
                            gitHubToken = gitHubToken,
                            copilotBridgeBaseUrl = copilotBridgeBaseUrl
                        )
                    } else {
                        null
                    }
                    if (!exchangedToken.isNullOrBlank()) {
                        suspendRunCatching { tokenStore.saveCopilotBridgeToken(exchangedToken) }
                        return@withLock true
                    }

                    // If a stale dedicated bridge token was masking a live GitHub OAuth token,
                    // clear the expired bridge token so Copilot falls back to the verified GitHub token.
                    if (staleBridgeToken.isNotEmpty() && staleBridgeToken != gitHubToken) {
                        suspendRunCatching { tokenStore.clearCopilotBridgeToken() }
                        return@withLock true
                    }

                    // Allow retry if a fresh GitHub token was recovered during this refresh.
                    tokenUpdatedByPendingResult
                }

                AiProvider.CODEVEAN_CLOUD -> {
                    // Stored GitHub OAuth token is confirmed valid by api.github.com;
                    // allow one automatic retry against Codevean Cloud.
                    true
                }

                else -> false
            }
        }
    }

    private suspend fun exchangeGitHubTokenForCopilotBridge(
        httpClient: OkHttpClient,
        gitHubToken: String,
        copilotBridgeBaseUrl: String
    ): String? = withContext(Dispatchers.IO) {
        val rawOrigin = copilotBridgeBaseUrl.trim().trimEnd('/').removeSuffix("/v1")
        val parsedOrigin = rawOrigin.toHttpUrlOrNull() ?: return@withContext null
        val isTrusted = parsedOrigin.scheme.equals("https", ignoreCase = true) ||
            parsedOrigin.host == "127.0.0.1" ||
            parsedOrigin.host.equals("localhost", ignoreCase = true)
        if (!isTrusted) return@withContext null

        val exchangePaths = listOf("/auth/exchange", "/auth/refresh")
        val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }
        val jsonMediaType = "application/json; charset=utf-8".toMediaType()
        val emptyBody = "{}".toRequestBody(jsonMediaType)

        for (path in exchangePaths) {
            val targetUrl = "$rawOrigin$path"
            val parsedTarget = targetUrl.toHttpUrlOrNull() ?: continue
            if (!parsedTarget.scheme.equals(parsedOrigin.scheme, ignoreCase = true) ||
                !parsedTarget.host.equals(parsedOrigin.host, ignoreCase = true) ||
                parsedTarget.port != parsedOrigin.port
            ) {
                continue
            }
            val request = Request.Builder()
                .url(parsedTarget)
                .header("Accept", "application/json")
                .header("Authorization", "Bearer $gitHubToken")
                .post(emptyBody)
                .build()
            val refreshed = suspendRunCatching {
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    val bodyText = response.body?.string().orEmpty()
                    if (bodyText.isBlank()) return@use null
                    val obj = jsonParser.parseToJsonElement(bodyText) as? JsonObject ?: return@use null
                    listOf("token", "bridge_token", "bridgeToken", "access_token", "accessToken")
                        .firstNotNullOfOrNull { key ->
                            (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                        }
                }
            }.getOrNull()
            if (!refreshed.isNullOrBlank()) {
                return@withContext refreshed
            }
        }
        null
    }

    /**
     * Synchronizes GitHub token status across Screens 11 & 16 when a Fine-Grained PAT or OAuth
     * token is added, replaced, validated, or revoked. Never synthesizes [AuthMode.SignedIn].
     */
    suspend fun syncGitHubConnectionState(
        usernameHint: String? = null,
        health: GitHubConnectionHealth? = null,
        scopes: Set<String>? = null
    ) {
        val hasToken = tokenStore.hasGitHubToken()
        val tokenSource = if (hasToken) tokenStore.getGitHubTokenSource() else GitHubTokenSource.NONE
        if (!hasToken) {
            profileCache?.clear()
            _authState.update { state ->
                state.copy(
                    isGitHubConnected = false,
                    gitHubUsername = null,
                    gitHubDisplayName = null,
                    gitHubAvatarUrl = null,
                    gitHubTokenSource = GitHubTokenSource.NONE,
                    gitHubHealth = GitHubConnectionHealth.DISCONNECTED,
                    gitHubScopes = emptySet()
                )
            }
            return
        }

        val shouldFetch = health == null && usernameHint.isNullOrBlank()
        val fetchedResult = if (shouldFetch) fetchGitHubUser() else null
        val fetchedUser = fetchedResult?.getOrNull()

        val resolvedUsername = when {
            !usernameHint.isNullOrBlank() -> usernameHint
            fetchedUser != null -> fetchedUser.login
            else -> _authState.value.gitHubUsername
        }
        val resolvedDisplayName = fetchedUser?.name?.takeIf { it.isNotBlank() }
            ?: _authState.value.gitHubDisplayName
        val resolvedAvatarUrl = fetchedUser?.avatarUrl?.takeIf { it.isNotBlank() }
            ?: _authState.value.gitHubAvatarUrl
        val resolvedHealth = when {
            health != null -> health
            fetchedResult != null -> fetchedResult.fold(
                onSuccess = { GitHubConnectionHealth.VALID },
                onFailure = { classifyGitHubFailureHealth(it) }
            )
            else -> _authState.value.gitHubHealth.takeIf { it != GitHubConnectionHealth.DISCONNECTED }
                ?: GitHubConnectionHealth.UNKNOWN
        }
        val resolvedScopes = when {
            scopes != null -> scopes
            fetchedUser != null -> fetchedUser.scopes
            else -> _authState.value.gitHubScopes
        }

        profileCache?.save(
            username = resolvedUsername,
            displayName = resolvedDisplayName,
            avatarUrl = resolvedAvatarUrl
        )

        _authState.update { state ->
            state.copy(
                isGitHubConnected = true,
                gitHubUsername = resolvedUsername,
                gitHubDisplayName = resolvedDisplayName,
                gitHubAvatarUrl = resolvedAvatarUrl,
                gitHubTokenSource = tokenSource,
                gitHubHealth = resolvedHealth,
                gitHubScopes = resolvedScopes
            )
        }
    }

    internal fun handleProviderError(
        error: Exception,
        providerLabel: String
    ): AuthOutcome<Nothing> {
        val decision = mapFirebaseAuthError(
            error = error,
            providerLabel = providerLabel,
            installedSha1 = resolveSigningSha1Fn()
        )
        if (decision.isCancellation) {
            _authState.update { it.copy(isBusy = false, errorMessage = null) }
            return AuthOutcome.Canceled
        }
        val fallback = if (providerLabel.equals("GitHub", ignoreCase = true)) {
            GITHUB_CANCELED_DIAGNOSTIC_MESSAGE
        } else {
            GOOGLE_CANCELED_DIAGNOSTIC_MESSAGE
        }
        val message = decision.userMessage ?: fallback
        _authState.update { it.copy(isBusy = false, errorMessage = message) }
        return AuthOutcome.Failure(message, error)
    }

    internal fun handleGoogleError(error: Exception): AuthOutcome<Nothing> {
        val decision = mapGoogleCredentialError(error)
        if (decision.isCancellation) {
            _authState.update { it.copy(isBusy = false, errorMessage = null) }
            return AuthOutcome.Canceled
        }
        val message = decision.userMessage ?: GOOGLE_CANCELED_DIAGNOSTIC_MESSAGE
        _authState.update { it.copy(isBusy = false, errorMessage = message) }
        return AuthOutcome.Failure(message, error)
    }

    fun clearError() {
        _authState.update { it.copy(errorMessage = null, pendingCollisionEmail = null) }
    }

    fun reportError(message: String) {
        _authState.update { it.copy(isBusy = false, errorMessage = message) }
    }

    private fun buildGitHubProvider(): OAuthProvider =
        OAuthProvider.newBuilder(GITHUB_PROVIDER_ID)
            .setScopes(listOf("read:user", "user:email", "repo", "workflow", "codespace"))
            .build()

    private fun FirebaseUser.toAuthMode(preferredProvider: AuthProvider? = null): AuthMode.SignedIn {
        val providerIds = providerData.mapNotNull { it.providerId }
        val resolvedProvider = preferredProvider ?: when {
            providerIds.contains(GITHUB_PROVIDER_ID) && !providerIds.contains(GOOGLE_PROVIDER_ID) -> AuthProvider.GITHUB
            providerIds.contains(GOOGLE_PROVIDER_ID) -> AuthProvider.GOOGLE
            providerIds.contains(GITHUB_PROVIDER_ID) -> AuthProvider.GITHUB
            else -> AuthProvider.GOOGLE
        }
        val linkedProviders = buildSet {
            if (providerIds.contains(GOOGLE_PROVIDER_ID)) add(AuthProvider.GOOGLE)
            if (providerIds.contains(GITHUB_PROVIDER_ID)) add(AuthProvider.GITHUB)
            add(resolvedProvider)
        }
        return AuthMode.SignedIn(
            uid = uid,
            displayName = displayName?.takeIf { it.isNotBlank() },
            email = email?.takeIf { it.isNotBlank() },
            avatarUrl = photoUrl?.toString(),
            primaryProvider = resolvedProvider,
            linkedProviders = linkedProviders
        )
    }

    private fun logWarning(message: String) {
        runCatching { Log.w(TAG, message) }
    }

    companion object {
        private const val TAG = "CodeveanAuth"
        private const val GITHUB_PROVIDER_ID = "github.com"
        private const val GOOGLE_PROVIDER_ID = "google.com"
        private const val GOOGLE_CLIENT_ID_SUFFIX = ".apps.googleusercontent.com"
        internal const val PENDING_LINK_TTL_MS = 5 * 60_000L
        internal const val GOOGLE_CANCELED_DIAGNOSTIC_MESSAGE =
            "Google Sign-In did not complete. If it closed right after tapping an account, verify this APK's SHA-1/SHA-256 fingerprint and Web Client ID in Firebase Console for com.sidvean.codevean."
        internal const val GITHUB_CANCELED_DIAGNOSTIC_MESSAGE =
            "GitHub sign-in did not complete. Ensure a browser/Custom Tabs app is enabled and verify GitHub OAuth + SHA-1/SHA-256 in Firebase Console for com.sidvean.codevean."

        private fun resolveFirebaseAuthSafely(appContext: Context): FirebaseAuth? {
            return runCatching {
                val initialized = if (FirebaseApp.getApps(appContext).isNotEmpty()) {
                    true
                } else {
                    FirebaseApp.initializeApp(appContext) != null
                }
                if (!initialized) {
                    runCatching { Log.w(TAG, "FirebaseApp unavailable; degrading cleanly to Offline Mode.") }
                    null
                } else {
                    FirebaseAuth.getInstance()
                }
            }.onFailure { err ->
                runCatching { Log.w(TAG, "Firebase init guarded; running in Offline Mode: ${err.message}") }
            }.getOrNull()
        }

        private fun resolveGoogleWebClientId(appContext: Context): String? {
            val resId = appContext.resources.getIdentifier(
                "default_web_client_id",
                "string",
                appContext.packageName
            )
            val fromGoogleServices = if (resId != 0) {
                runCatching { appContext.getString(resId) }.getOrNull()
            } else {
                null
            }
            return selectGoogleWebClientId(
                googleServicesWebClientId = fromGoogleServices,
                buildConfigWebClientId = BuildConfig.GOOGLE_WEB_CLIENT_ID
            )
        }

        internal fun classifyGitHubFailureHealth(error: Throwable): GitHubConnectionHealth = when (error) {
            is GitHubApiException.Unauthorized -> {
                if (error.httpCode == 401) GitHubConnectionHealth.EXPIRED else GitHubConnectionHealth.UNKNOWN
            }
            is GitHubApiException.NetworkFailure -> GitHubConnectionHealth.OFFLINE
            else -> GitHubConnectionHealth.UNKNOWN
        }

        internal fun canAutoLinkPendingGitHub(
            expectedEmail: String?,
            capturedAtMs: Long,
            signedInEmail: String?,
            nowMs: Long
        ): Boolean {
            val ageMs = nowMs - capturedAtMs
            if (ageMs < 0L || ageMs > PENDING_LINK_TTL_MS) return false
            val normalizedExpected = expectedEmail?.trim().orEmpty()
            if (normalizedExpected.isEmpty()) return false
            val normalizedSignedIn = signedInEmail?.trim().orEmpty()
            return normalizedSignedIn.isNotEmpty() &&
                normalizedExpected.equals(normalizedSignedIn, ignoreCase = true)
        }

        /**
         * Prefers the `default_web_client_id` auto-generated from `google-services.json`
         * (`client_type: 3`), falling back to `BuildConfig.GOOGLE_WEB_CLIENT_ID` only when absent.
         */
        internal fun selectGoogleWebClientId(
            googleServicesWebClientId: String?,
            buildConfigWebClientId: String?
        ): String? {
            val fromRes = googleServicesWebClientId?.trim().orEmpty()
            if (isValidGoogleOAuthClientId(fromRes)) return fromRes

            val fromBuildConfig = buildConfigWebClientId?.trim().orEmpty()
            if (isValidGoogleOAuthClientId(fromBuildConfig)) return fromBuildConfig

            return null
        }

        internal fun isValidGoogleOAuthClientId(candidate: String): Boolean =
            candidate.isNotBlank() &&
                candidate.endsWith(GOOGLE_CLIENT_ID_SUFFIX, ignoreCase = true) &&
                !candidate.contains(" ")

        internal fun mapGoogleCredentialError(error: Exception): AuthErrorDecision {
            if (error is GetCredentialCancellationException) {
                val raw = "${error.errorMessage?.toString().orEmpty()} ${error.message.orEmpty()}".trim()
                if (looksLikeDeveloperConsoleMismatch(raw)) {
                    return AuthErrorDecision(
                        userMessage = "Google Sign-In configuration mismatch. Verify this APK's SHA-1/SHA-256 fingerprint and Web Client ID in Firebase Console for com.sidvean.codevean."
                    )
                }
                if (raw.contains("network", ignoreCase = true) || raw.contains("offline", ignoreCase = true)) {
                    return AuthErrorDecision(
                        userMessage = "You appear to be offline. Local workspaces still work — reconnect to sign in with Google."
                    )
                }
                return AuthErrorDecision(userMessage = null, isCancellation = true)
            }
            if (error is GetCredentialProviderConfigurationException) {
                return AuthErrorDecision(
                    userMessage = "Google Play Services is unavailable or outdated on this device. Update Google Play Services or continue offline."
                )
            }
            if (error is GetCredentialInterruptedException) {
                return AuthErrorDecision(
                    userMessage = "Google Sign-In was interrupted. Please try again."
                )
            }
            if (error is GoogleIdTokenParsingException) {
                return AuthErrorDecision(
                    userMessage = "Google returned an invalid sign-in token. Please try again."
                )
            }
            if (error is NoCredentialException) {
                val raw = "${error.errorMessage?.toString().orEmpty()} ${error.message.orEmpty()}"
                return if (looksLikeDeveloperConsoleMismatch(raw)) {
                    AuthErrorDecision(
                        userMessage = "Google Sign-In configuration mismatch. Verify this APK's SHA-1/SHA-256 fingerprint and Web Client ID in Firebase Console for com.sidvean.codevean."
                    )
                } else {
                    AuthErrorDecision(
                        userMessage = "No Google account found on this device. Add a Google account in Android Settings or continue offline."
                    )
                }
            }
            if (error is GetCredentialException) {
                val raw = "${error.errorMessage?.toString().orEmpty()} ${error.message.orEmpty()}".trim()
                if (looksLikeDeveloperConsoleMismatch(raw)) {
                    return AuthErrorDecision(
                        userMessage = "Google Sign-In configuration mismatch. Verify this APK's SHA-1/SHA-256 fingerprint and Web Client ID in Firebase Console for com.sidvean.codevean."
                    )
                }
                if (raw.contains("network", ignoreCase = true) || raw.contains("offline", ignoreCase = true)) {
                    return AuthErrorDecision(
                        userMessage = "You appear to be offline. Local workspaces still work — reconnect to sign in with Google."
                    )
                }
                if (looksLikePureUserCancellation(raw)) {
                    return AuthErrorDecision(userMessage = null, isCancellation = true)
                }
                val cleanDetail = error.errorMessage?.toString()?.takeIf { it.isNotBlank() }
                    ?: error.localizedMessage?.takeIf { it.isNotBlank() }
                return AuthErrorDecision(
                    userMessage = cleanDetail
                        ?: "Google Sign-In failed. Local workspaces remain available offline."
                )
            }
            return mapFirebaseAuthError(error, providerLabel = "Google")
        }

        internal fun resolveInstalledAppSha1(appContext: Context): String? = runCatching {
            val pm = appContext.packageManager
            val pkg = appContext.packageName
            val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo
                val sigs = if (signingInfo?.hasMultipleSigners() == true) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo?.signingCertificateHistory
                }
                sigs?.firstOrNull()?.toByteArray()
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES)
                @Suppress("DEPRECATION")
                info.signatures?.firstOrNull()?.toByteArray()
            }
            certBytes?.let { bytes ->
                MessageDigest.getInstance("SHA-1")
                    .digest(bytes)
                    .joinToString(":") { b -> "%02X".format(Locale.US, b) }
            }
        }.getOrNull()

        internal fun mapFirebaseAuthError(
            error: Exception,
            providerLabel: String,
            installedSha1: String? = null
        ): AuthErrorDecision {
            if (error is AuthTaskCanceledException) {
                return AuthErrorDecision(userMessage = null, isCancellation = true)
            }
            if (error is FirebaseNetworkException) {
                return AuthErrorDecision(
                    userMessage = "You appear to be offline. Local workspaces still work — reconnect to sign in with $providerLabel."
                )
            }
            if (error is FirebaseAuthUserCollisionException) {
                val msg = if (providerLabel.equals("GitHub", ignoreCase = true)) {
                    "This email is already registered with another provider (such as Google). Sign in with Google first, then tap Connect GitHub account to link both."
                } else {
                    "An account already exists with a different sign-in provider. Sign in with your original provider first."
                }
                return AuthErrorDecision(userMessage = msg)
            }
            if (error is FirebaseAuthException) {
                return mapFirebaseErrorCode(
                    errorCode = error.errorCode,
                    fallbackMessage = error.localizedMessage,
                    providerLabel = providerLabel,
                    installedSha1 = installedSha1
                )
            }
            val msg = error.localizedMessage.orEmpty()
            if (msg.contains("package certificate hash", ignoreCase = true)) {
                return mapFirebaseErrorCode(
                    errorCode = "ERROR_INVALID_CERT_HASH",
                    fallbackMessage = msg,
                    providerLabel = providerLabel,
                    installedSha1 = installedSha1
                )
            }
            if (looksLikePureUserCancellation(msg)) {
                return AuthErrorDecision(userMessage = null, isCancellation = true)
            }
            return AuthErrorDecision(
                userMessage = msg.takeIf { it.isNotBlank() }
                    ?: "$providerLabel sign-in failed. Local workspaces remain available offline."
            )
        }

        internal fun mapFirebaseErrorCode(
            errorCode: String,
            fallbackMessage: String?,
            providerLabel: String,
            installedSha1: String? = null
        ): AuthErrorDecision = when (errorCode) {
            "ERROR_OPERATION_NOT_ALLOWED" -> AuthErrorDecision(
                userMessage = "$providerLabel sign-in is not enabled yet in Firebase Console. Enable the $providerLabel provider in Firebase Authentication or continue offline."
            )
            "ERROR_WEB_CONTEXT_CANCELED" -> AuthErrorDecision(
                userMessage = null,
                isCancellation = true
            )
            "ERROR_WEB_CONTEXT_ALREADY_PRESENTED" -> AuthErrorDecision(
                userMessage = "A $providerLabel sign-in window is already open. Complete or close it and try again."
            )
            "ERROR_WEB_INTERNAL_ERROR",
            "ERROR_WEB_STORAGE_UNSUPPORTED" -> AuthErrorDecision(
                userMessage = "Unable to finish $providerLabel browser sign-in. Ensure a browser/Custom Tabs app is enabled and the GitHub OAuth callback URL matches Firebase."
            )
            "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" -> AuthErrorDecision(
                userMessage = if (providerLabel.equals("GitHub", ignoreCase = true)) {
                    "This email is already registered with another provider (such as Google). Sign in with Google first, then tap Connect GitHub account to link both."
                } else {
                    "This email is already registered under another sign-in provider. Sign in with your original provider first, then link $providerLabel."
                }
            )
            "ERROR_CREDENTIAL_ALREADY_IN_USE" -> AuthErrorDecision(
                userMessage = "This $providerLabel account is already linked to another Codevean login. Sign out and choose Continue with $providerLabel."
            )
            "ERROR_INVALID_CREDENTIAL" -> AuthErrorDecision(
                userMessage = "$providerLabel credentials were rejected by Firebase. Check OAuth provider settings in Firebase Console and try again."
            )
            "ERROR_INVALID_CERT_HASH" -> AuthErrorDecision(
                userMessage = buildString {
                    append("Firebase rejected this APK's signing certificate")
                    if (!installedSha1.isNullOrBlank()) {
                        append(" (SHA-1: $installedSha1)")
                    }
                    append(". Verify this SHA-1 is added in Firebase Console for com.sidvean.codevean, refresh google-services.json, and check Google Cloud API key Android restrictions.")
                }
            )
            "ERROR_APP_NOT_AUTHORIZED",
            "ERROR_UNAUTHORIZED_DOMAIN" -> AuthErrorDecision(
                userMessage = "This app package or signing certificate is not authorized in Firebase Console. Verify SHA-1/SHA-256 and Authorized Domains for com.sidvean.codevean."
            )
            "ERROR_NETWORK_REQUEST_FAILED" -> AuthErrorDecision(
                userMessage = "Network error while signing in with $providerLabel. Check your connection and try again."
            )
            else -> AuthErrorDecision(
                userMessage = fallbackMessage?.takeIf { it.isNotBlank() }
                    ?: "$providerLabel sign-in failed ($errorCode). Local workspaces remain available offline."
            )
        }

        private fun looksLikeDeveloperConsoleMismatch(raw: String): Boolean {
            val lower = raw.lowercase()
            return lower.contains("28444") ||
                lower.contains("12500") ||
                lower.contains("developer console") ||
                lower.contains("developer_error") ||
                lower.contains("[10]") ||
                lower.contains("[16]") ||
                lower.contains("reauth failed") ||
                lower.contains("caller not whitelisted") ||
                lower.contains("cannot find a matching credential") ||
                lower.contains("sha-1") ||
                lower.contains("sha1") ||
                lower.contains("sha-256") ||
                lower.contains("misconfigured")
        }

        private fun looksLikePureUserCancellation(raw: String): Boolean {
            val lower = raw.lowercase()
            return lower.contains("user cancel") ||
                lower.contains("user_canceled") ||
                lower.contains("cancelled by user") ||
                lower.contains("canceled by user") ||
                lower.contains("cancelled by the user") ||
                lower.contains("canceled by the user") ||
                lower.contains("user dismissed")
        }
    }
}

internal class AuthTaskCanceledException(message: String) : Exception(message)

internal suspend fun <T> Task<T>.awaitResult(): T {
    if (isComplete) {
        val e = exception
        return if (e == null) {
            if (isCanceled) throw AuthTaskCanceledException("Firebase auth task was canceled before completing.")
            result
        } else {
            throw e
        }
    }
    return suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result ->
            if (cont.isActive) cont.resume(result)
        }
        addOnFailureListener { exception ->
            if (cont.isActive) cont.resumeWithException(exception)
        }
        addOnCanceledListener {
            if (cont.isActive) {
                cont.resumeWithException(
                    AuthTaskCanceledException("Firebase auth task was canceled before completing.")
                )
            }
        }
    }
}

/**
 * Unwraps a Compose [Context] to the hosting [Activity] required by Firebase OAuth & Credential Manager.
 */
tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
