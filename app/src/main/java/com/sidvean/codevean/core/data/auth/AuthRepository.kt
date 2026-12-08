package com.sidvean.codevean.core.data.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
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
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.util.suspendRunCatching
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class AuthProvider {
    GITHUB,
    GOOGLE
}

sealed interface AuthMode {
    data object Offline : AuthMode

    data class SignedIn(
        val uid: String,
        val displayName: String?,
        val email: String?,
        val avatarUrl: String?,
        val primaryProvider: AuthProvider
    ) : AuthMode
}

data class AuthUiState(
    val mode: AuthMode = AuthMode.Offline,
    val isGitHubConnected: Boolean = false,
    val gitHubUsername: String? = null,
    val isFirebaseAvailable: Boolean = false,
    val isBusy: Boolean = false,
    val errorMessage: String? = null
)

internal data class AuthErrorDecision(
    val userMessage: String?,
    val isCancellation: Boolean = false
)

/**
 * Unified offline-first authentication repository for Codevean.
 *
 * - Default mode is [AuthMode.Offline]; local projects, Weave, and Core BYOK never require sign-in.
 * - GitHub OAuth via Firebase (`github.com`) stores the returned OAuth accessToken exclusively in
 *   [SecretVault] (AndroidKeyStore AES-256-GCM) and immediately connects [GitHubApiClient].
 * - Google Sign-In uses Jetpack [CredentialManager] (`GetSignInWithGoogleOption`, single option per
 *   request) and leaves GitHub connection state independent until linked or configured via PAT.
 * - Safely guards Firebase initialization so missing `google-services.json` or offline devices
 *   degrade cleanly to Offline Mode without crashing.
 */
class AuthRepository(
    context: Context,
    private val secretVault: SecretVault,
    private val gitHubApiClient: GitHubApiClient
) {

    private val appContext: Context = context.applicationContext
    private val appCredentialManager: CredentialManager by lazy {
        CredentialManager.create(appContext)
    }

    private val firebaseAuth: FirebaseAuth? = resolveFirebaseAuthSafely()
    private val oAuthMutex = Mutex()

    @Volatile
    private var isGitHubOAuthInFlight: Boolean = false

    @Volatile
    private var pendingGitHubLinkCredential: AuthCredential? = null

    private val _authState = MutableStateFlow(
        run {
            val hasToken = secretVault.hasGitHubToken()
            val initialMode = firebaseAuth?.currentUser?.toAuthMode()
                ?: if (hasToken) {
                    AuthMode.SignedIn(
                        uid = GITHUB_SESSION_UID,
                        displayName = "GitHub",
                        email = null,
                        avatarUrl = null,
                        primaryProvider = AuthProvider.GITHUB
                    )
                } else {
                    AuthMode.Offline
                }
            AuthUiState(
                mode = initialMode,
                isGitHubConnected = hasToken,
                isFirebaseAvailable = firebaseAuth != null
            )
        }
    )
    val authState: StateFlow<AuthUiState> = _authState.asStateFlow()

    private val authStateListener = FirebaseAuth.AuthStateListener { auth ->
        val user = auth.currentUser
        _authState.update { state ->
            val hasToken = secretVault.hasGitHubToken()
            // Avoid clobbering GitHub connection state mid-OAuth before saveGitHubToken completes.
            val keepInFlightGitHub = isGitHubOAuthInFlight
            val existingSignedIn = state.mode as? AuthMode.SignedIn
            val resolvedMode = user?.toAuthMode(
                preferredProvider = existingSignedIn
                    ?.takeIf { it.uid == user.uid }
                    ?.primaryProvider
            ) ?: existingSignedIn?.takeIf { it.uid == GITHUB_SESSION_UID && (hasToken || keepInFlightGitHub) }
                ?: if (hasToken) {
                    AuthMode.SignedIn(
                        uid = GITHUB_SESSION_UID,
                        displayName = state.gitHubUsername ?: "GitHub",
                        email = null,
                        avatarUrl = null,
                        primaryProvider = AuthProvider.GITHUB
                    )
                } else {
                    AuthMode.Offline
                }

            state.copy(
                mode = resolvedMode,
                isGitHubConnected = if (keepInFlightGitHub) state.isGitHubConnected || hasToken else hasToken,
                gitHubUsername = when {
                    keepInFlightGitHub -> state.gitHubUsername
                    hasToken -> state.gitHubUsername
                    else -> null
                },
                isFirebaseAvailable = true
            )
        }
    }

    init {
        firebaseAuth?.addAuthStateListener(authStateListener)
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
            _authState.update { it.copy(isBusy = true, errorMessage = null) }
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
                val recovered = recoverFromGitHubCollision(
                    auth = auth,
                    collision = e,
                    fallbackUser = auth.currentUser
                )
                if (recovered == null) {
                    val decision = mapFirebaseAuthError(e, providerLabel = "GitHub")
                    _authState.update {
                        it.copy(
                            isBusy = false,
                            errorMessage = if (decision.isCancellation) {
                                null
                            } else {
                                decision.userMessage ?: GITHUB_CANCELED_DIAGNOSTIC_MESSAGE
                            }
                        )
                    }
                }
            } catch (e: CancellationException) {
                _authState.update { it.copy(isBusy = false) }
                throw e
            } catch (e: Exception) {
                val decision = mapFirebaseAuthError(e, providerLabel = "GitHub")
                Log.w(TAG, "Pending GitHub OAuth did not complete: ${e::class.java.simpleName}: ${e.message}")
                _authState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = if (decision.isCancellation) {
                            null
                        } else {
                            decision.userMessage ?: GITHUB_CANCELED_DIAGNOSTIC_MESSAGE
                        }
                    )
                }
            } finally {
                isGitHubOAuthInFlight = false
            }
        }
    }

    /**
     * Sign in with GitHub via Firebase OAuthProvider, saving the OAuth access token into
     * AndroidKeyStore [SecretVault] and immediately fetching the authenticated GitHub handle.
     */
    suspend fun signInWithGitHub(activity: Activity): Result<AuthMode.SignedIn> {
        val auth = firebaseAuth
        if (auth == null) {
            val msg = "Cloud sign-in is unavailable in this build. Continue offline or add a GitHub PAT in Tools."
            _authState.update { it.copy(isBusy = false, errorMessage = msg) }
            return Result.failure(IllegalStateException(msg))
        }

        return oAuthMutex.withLock {
            isGitHubOAuthInFlight = true
            _authState.update { it.copy(isBusy = true, errorMessage = null) }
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
                Result.success(signedIn)
            } catch (e: FirebaseAuthUserCollisionException) {
                val recovered = recoverFromGitHubCollision(
                    auth = auth,
                    collision = e,
                    fallbackUser = auth.currentUser
                )
                if (recovered != null) {
                    Result.success(recovered)
                } else {
                    val decision = mapFirebaseAuthError(e, providerLabel = "GitHub")
                    _authState.update {
                        it.copy(
                            isBusy = false,
                            errorMessage = if (decision.isCancellation) {
                                null
                            } else {
                                decision.userMessage ?: GITHUB_CANCELED_DIAGNOSTIC_MESSAGE
                            }
                        )
                    }
                    Result.failure(e)
                }
            } catch (e: CancellationException) {
                _authState.update { it.copy(isBusy = false, errorMessage = null) }
                throw e
            } catch (e: Exception) {
                val decision = mapFirebaseAuthError(e, providerLabel = "GitHub")
                Log.w(TAG, "GitHub sign-in did not complete: ${e::class.java.simpleName}: ${e.message}")
                _authState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = if (decision.isCancellation) {
                            null
                        } else {
                            decision.userMessage ?: GITHUB_CANCELED_DIAGNOSTIC_MESSAGE
                        }
                    )
                }
                Result.failure(e)
            } finally {
                isGitHubOAuthInFlight = false
            }
        }
    }

    /**
     * Sign in with Google via Jetpack [CredentialManager] (`GetSignInWithGoogleOption`, single option
     * per request) and authenticate into Firebase. Leaves [AuthUiState.isGitHubConnected] untouched.
     */
    suspend fun signInWithGoogle(activity: Activity): Result<AuthMode.SignedIn> {
        val auth = firebaseAuth
        if (auth == null) {
            val msg = "Google Sign-In is unavailable in this build. Local workspaces work fully offline."
            _authState.update { it.copy(isBusy = false, errorMessage = msg) }
            return Result.failure(IllegalStateException(msg))
        }

        val webClientId = resolveGoogleWebClientId()
        if (webClientId.isNullOrBlank()) {
            val msg = "Google Web Client ID is not configured for this build. Ensure google-services.json includes a Web OAuth client (client_type 3)."
            _authState.update { it.copy(isBusy = false, errorMessage = msg) }
            return Result.failure(IllegalStateException(msg))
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
                        return@withLock Result.failure(IllegalStateException(msg))
                    }

                    val firebaseCredential = GoogleAuthProvider.getCredential(idToken, null)
                    val preExistingUser = auth.currentUser
                    val authResult = if (preExistingUser != null &&
                        preExistingUser.providerData.any { it.providerId == GITHUB_PROVIDER_ID } &&
                        preExistingUser.providerData.none { it.providerId == GOOGLE_PROVIDER_ID }
                    ) {
                        try {
                            preExistingUser.linkWithCredential(firebaseCredential).awaitResult()
                        } catch (collision: FirebaseAuthUserCollisionException) {
                            auth.signInWithCredential(firebaseCredential).awaitResult()
                        }
                    } else {
                        auth.signInWithCredential(firebaseCredential).awaitResult()
                    }
                    var user = authResult.user ?: auth.currentUser

                    // If a GitHub OAuth credential was previously captured from a same-email collision,
                    // link it automatically to this Google Firebase user now.
                    val pendingToLink = pendingGitHubLinkCredential
                    val initialUser = user
                    if (initialUser != null && pendingToLink != null) {
                        pendingGitHubLinkCredential = null
                        suspendRunCatching {
                            val linked = initialUser.linkWithCredential(pendingToLink).awaitResult()
                            user = linked.user ?: initialUser
                            val linkedToken = (linked.credential as? OAuthCredential)?.accessToken?.trim()
                            if (!linkedToken.isNullOrBlank()) {
                                secretVault.saveGitHubToken(linkedToken)
                            }
                        }.onFailure { err ->
                            Log.w(TAG, "Best-effort pending GitHub credential link skipped: ${err.message}")
                        }
                    }

                    val baseSignedIn = user?.toAuthMode(preferredProvider = AuthProvider.GOOGLE)
                        ?: throw IllegalStateException("Google authentication succeeded without a Firebase user.")

                    val signedIn = baseSignedIn.copy(
                        displayName = baseSignedIn.displayName ?: googleCredential.displayName?.takeIf { it.isNotBlank() },
                        email = baseSignedIn.email ?: googleCredential.id.takeIf { it.contains("@") },
                        avatarUrl = baseSignedIn.avatarUrl ?: googleCredential.profilePictureUri?.toString()
                    )

                    val hasGitHubToken = secretVault.hasGitHubToken()
                    val resolvedGitHubUser = if (hasGitHubToken && _authState.value.gitHubUsername.isNullOrBlank()) {
                        gitHubApiClient.getAuthenticatedUser().getOrNull()?.login
                    } else {
                        _authState.value.gitHubUsername
                    }

                    _authState.update { state ->
                        state.copy(
                            mode = signedIn,
                            isGitHubConnected = hasGitHubToken,
                            gitHubUsername = resolvedGitHubUser,
                            isFirebaseAvailable = true,
                            isBusy = false,
                            errorMessage = null
                        )
                    }
                    Result.success(signedIn)
                } else {
                    val msg = "Unexpected Google credential type returned."
                    _authState.update { it.copy(isBusy = false, errorMessage = msg) }
                    Result.failure(IllegalStateException(msg))
                }
            } catch (e: CancellationException) {
                _authState.update { it.copy(isBusy = false, errorMessage = null) }
                throw e
            } catch (e: Exception) {
                val decision = mapGoogleCredentialError(e)
                Log.w(TAG, "Google sign-in did not complete: ${e::class.java.simpleName}: ${e.message}")
                _authState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = if (decision.isCancellation) {
                            null
                        } else {
                            decision.userMessage ?: GOOGLE_CANCELED_DIAGNOSTIC_MESSAGE
                        }
                    )
                }
                Result.failure(e)
            }
        }
    }

    /**
     * Links a GitHub account to the currently signed-in Google Firebase user, storing the returned
     * GitHub OAuth accessToken in [SecretVault] and fetching the GitHub handle.
     */
    suspend fun linkGitHubToCurrentAccount(activity: Activity): Result<String?> {
        val auth = firebaseAuth
        val currentUser = auth?.currentUser
        if (auth == null || currentUser == null) {
            return signInWithGitHub(activity).map { _authState.value.gitHubUsername }
        }

        return oAuthMutex.withLock {
            isGitHubOAuthInFlight = true
            _authState.update { it.copy(isBusy = true, errorMessage = null) }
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
                Result.success(_authState.value.gitHubUsername)
            } catch (e: FirebaseAuthUserCollisionException) {
                val recovered = recoverFromGitHubCollision(
                    auth = auth,
                    collision = e,
                    fallbackUser = currentUser
                )
                if (recovered != null) {
                    Result.success(_authState.value.gitHubUsername)
                } else {
                    val msg = "This GitHub account is already linked to another Codevean login. Sign out and choose Continue with GitHub, or paste a Personal Access Token."
                    Log.w(TAG, "GitHub link collision encountered without recoverable token")
                    _authState.update { it.copy(isBusy = false, errorMessage = msg) }
                    Result.failure(e)
                }
            } catch (e: CancellationException) {
                _authState.update { it.copy(isBusy = false, errorMessage = null) }
                throw e
            } catch (e: Exception) {
                val decision = mapFirebaseAuthError(e, providerLabel = "GitHub")
                Log.w(TAG, "GitHub link failed: ${e::class.java.simpleName}: ${e.message}")
                _authState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = if (decision.isCancellation) {
                            null
                        } else {
                            decision.userMessage ?: GITHUB_CANCELED_DIAGNOSTIC_MESSAGE
                        }
                    )
                }
                Result.failure(e)
            } finally {
                isGitHubOAuthInFlight = false
            }
        }
    }

    /**
     * Recovers the GitHub OAuth accessToken from [FirebaseAuthUserCollisionException.getUpdatedCredential]
     * when the user uses the same email address across Google and GitHub in Firebase.
     * Never falls back to a stale pre-existing token in [SecretVault].
     */
    private suspend fun recoverFromGitHubCollision(
        auth: FirebaseAuth,
        collision: FirebaseAuthUserCollisionException,
        fallbackUser: FirebaseUser?
    ): AuthMode.SignedIn? {
        val updatedCredential = collision.updatedCredential
        if (updatedCredential != null) {
            pendingGitHubLinkCredential = updatedCredential
        }

        // If the collision is ERROR_CREDENTIAL_ALREADY_IN_USE and no user is signed in,
        // try signing in directly with the updated credential.
        if (updatedCredential != null && fallbackUser == null && collision.errorCode == "ERROR_CREDENTIAL_ALREADY_IN_USE") {
            val directResult = suspendRunCatching {
                auth.signInWithCredential(updatedCredential).awaitResult()
            }.getOrNull()
            if (directResult != null) {
                pendingGitHubLinkCredential = null
                return completeGitHubAuthSuccess(
                    auth = auth,
                    authResult = directResult,
                    fallbackUser = directResult.user,
                    preferredProvider = AuthProvider.GITHUB
                )
            }
        }

        // Only authenticate against a freshly obtained token from updatedCredential.accessToken,
        // never a stale pre-existing token in SecretVault.
        val freshAccessToken = (updatedCredential as? OAuthCredential)?.accessToken?.trim()
        if (freshAccessToken.isNullOrBlank()) {
            return null
        }

        secretVault.saveGitHubToken(freshAccessToken)

        val ghUser = gitHubApiClient.getAuthenticatedUser().getOrNull()
        val resolvedHandle = ghUser?.login ?: _authState.value.gitHubUsername
        val existingSignedIn = _authState.value.mode as? AuthMode.SignedIn
        val signedIn = fallbackUser?.toAuthMode(preferredProvider = existingSignedIn?.primaryProvider)
            ?: existingSignedIn
            ?: AuthMode.SignedIn(
                uid = GITHUB_SESSION_UID,
                displayName = ghUser?.name?.takeIf { it.isNotBlank() } ?: resolvedHandle,
                email = collision.email?.takeIf { it.isNotBlank() },
                avatarUrl = ghUser?.avatarUrl?.takeIf { it.isNotBlank() },
                primaryProvider = AuthProvider.GITHUB
            )

        _authState.update { state ->
            state.copy(
                mode = signedIn,
                isGitHubConnected = true,
                gitHubUsername = resolvedHandle ?: state.gitHubUsername,
                isFirebaseAvailable = true,
                isBusy = false,
                errorMessage = null
            )
        }
        return signedIn
    }

    private suspend fun completeGitHubAuthSuccess(
        auth: FirebaseAuth,
        authResult: AuthResult,
        fallbackUser: FirebaseUser? = null,
        preferredProvider: AuthProvider?
    ): AuthMode.SignedIn {
        val accessToken = (authResult.credential as? OAuthCredential)?.accessToken?.trim()
        if (!accessToken.isNullOrBlank()) {
            secretVault.saveGitHubToken(accessToken)
        }

        val additionalHandle = authResult.additionalUserInfo?.username?.takeIf { it.isNotBlank() }
        val resolvedHandle = if (secretVault.hasGitHubToken()) {
            gitHubApiClient.getAuthenticatedUser().getOrNull()?.login ?: additionalHandle
        } else {
            additionalHandle
        }

        val user = authResult.user ?: fallbackUser ?: auth.currentUser
        val signedIn = user?.toAuthMode(preferredProvider = preferredProvider)
            ?: AuthMode.SignedIn(
                uid = GITHUB_SESSION_UID,
                displayName = resolvedHandle,
                email = null,
                avatarUrl = null,
                primaryProvider = AuthProvider.GITHUB
            )

        val hasToken = secretVault.hasGitHubToken()
        _authState.update { state ->
            state.copy(
                mode = signedIn,
                isGitHubConnected = hasToken,
                gitHubUsername = resolvedHandle ?: state.gitHubUsername,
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
     * Signs out of Firebase, clears Android Credential Manager state, and removes the GitHub token
     * from [SecretVault]. Local workspaces, Room records, and BYOK API keys remain untouched.
     */
    suspend fun signOut() {
        oAuthMutex.withLock {
            _authState.update { it.copy(isBusy = true, errorMessage = null) }
            withContext(NonCancellable) {
                pendingGitHubLinkCredential = null
                isGitHubOAuthInFlight = false

                suspendRunCatching {
                    appCredentialManager.clearCredentialState(ClearCredentialStateRequest())
                }.onFailure { err ->
                    Log.w(TAG, "Could not clear Credential Manager state: ${err.message}")
                }

                suspendRunCatching {
                    firebaseAuth?.signOut()
                }.onFailure { err ->
                    Log.w(TAG, "Firebase signOut warning: ${err.message}")
                }

                suspendRunCatching {
                    secretVault.clearGitHubToken()
                }

                _authState.update {
                    AuthUiState(
                        mode = AuthMode.Offline,
                        isGitHubConnected = false,
                        gitHubUsername = null,
                        isFirebaseAvailable = firebaseAuth != null,
                        isBusy = false,
                        errorMessage = null
                    )
                }
            }
        }
    }

    /**
     * Synchronizes GitHub token status across Screens 11 & 16 when a Fine-Grained PAT is added,
     * replaced, or revoked manually.
     */
    suspend fun syncGitHubConnectionState(usernameHint: String? = null) {
        val hasToken = secretVault.hasGitHubToken()
        val fetchedUser = if (hasToken && usernameHint.isNullOrBlank()) {
            gitHubApiClient.getAuthenticatedUser().getOrNull()
        } else {
            null
        }
        val username = when {
            !hasToken -> null
            !usernameHint.isNullOrBlank() -> usernameHint
            fetchedUser != null -> fetchedUser.login
            else -> _authState.value.gitHubUsername
        }
        _authState.update { state ->
            val currentSignedIn = state.mode as? AuthMode.SignedIn
            val updatedMode = when {
                !hasToken && currentSignedIn?.uid == GITHUB_SESSION_UID -> AuthMode.Offline
                hasToken && currentSignedIn?.uid == GITHUB_SESSION_UID -> currentSignedIn.copy(
                    displayName = fetchedUser?.name?.takeIf { it.isNotBlank() }
                        ?: username
                        ?: currentSignedIn.displayName
                )
                hasToken && state.mode is AuthMode.Offline && firebaseAuth?.currentUser == null -> {
                    AuthMode.SignedIn(
                        uid = GITHUB_SESSION_UID,
                        displayName = fetchedUser?.name?.takeIf { it.isNotBlank() } ?: username ?: "GitHub",
                        email = null,
                        avatarUrl = fetchedUser?.avatarUrl?.takeIf { it.isNotBlank() },
                        primaryProvider = AuthProvider.GITHUB
                    )
                }
                else -> state.mode
            }
            state.copy(
                mode = updatedMode,
                isGitHubConnected = hasToken,
                gitHubUsername = username
            )
        }
    }

    fun clearError() {
        _authState.update { it.copy(errorMessage = null) }
    }

    fun reportError(message: String) {
        _authState.update { it.copy(isBusy = false, errorMessage = message) }
    }

    private fun buildGitHubProvider(): OAuthProvider =
        OAuthProvider.newBuilder(GITHUB_PROVIDER_ID)
            .setScopes(listOf("read:user", "user:email", "repo", "workflow", "codespace"))
            .build()

    private fun resolveFirebaseAuthSafely(): FirebaseAuth? {
        return runCatching {
            val initialized = if (FirebaseApp.getApps(appContext).isNotEmpty()) {
                true
            } else {
                FirebaseApp.initializeApp(appContext) != null
            }
            if (!initialized) {
                Log.w(TAG, "FirebaseApp unavailable; degrading cleanly to Offline Mode.")
                null
            } else {
                FirebaseAuth.getInstance()
            }
        }.onFailure { err ->
            Log.w(TAG, "Firebase init guarded; running in Offline Mode: ${err.message}")
        }.getOrNull()
    }

    private fun resolveGoogleWebClientId(): String? {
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

    private fun FirebaseUser.toAuthMode(preferredProvider: AuthProvider? = null): AuthMode.SignedIn {
        val providerIds = providerData.mapNotNull { it.providerId }
        val resolvedProvider = preferredProvider ?: when {
            providerIds.contains(GITHUB_PROVIDER_ID) && !providerIds.contains(GOOGLE_PROVIDER_ID) -> AuthProvider.GITHUB
            providerIds.contains(GOOGLE_PROVIDER_ID) -> AuthProvider.GOOGLE
            providerIds.contains(GITHUB_PROVIDER_ID) -> AuthProvider.GITHUB
            else -> AuthProvider.GOOGLE
        }
        return AuthMode.SignedIn(
            uid = uid,
            displayName = displayName?.takeIf { it.isNotBlank() },
            email = email?.takeIf { it.isNotBlank() },
            avatarUrl = photoUrl?.toString(),
            primaryProvider = resolvedProvider
        )
    }

    companion object {
        private const val TAG = "CodeveanAuth"
        private const val GITHUB_PROVIDER_ID = "github.com"
        private const val GOOGLE_PROVIDER_ID = "google.com"
        internal const val GITHUB_SESSION_UID = "github_session"
        private const val GOOGLE_CLIENT_ID_SUFFIX = ".apps.googleusercontent.com"
        internal const val GOOGLE_CANCELED_DIAGNOSTIC_MESSAGE =
            "Google Sign-In did not complete. If it closed right after tapping an account, verify this APK's SHA-1/SHA-256 fingerprint and Web Client ID in Firebase Console for com.sidvean.codevean."
        internal const val GITHUB_CANCELED_DIAGNOSTIC_MESSAGE =
            "GitHub sign-in did not complete. Ensure a browser/Custom Tabs app is enabled and verify GitHub OAuth + SHA-1/SHA-256 in Firebase Console for com.sidvean.codevean."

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

        internal fun mapFirebaseAuthError(error: Exception, providerLabel: String): AuthErrorDecision {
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
                    providerLabel = providerLabel
                )
            }
            val msg = error.localizedMessage.orEmpty()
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
            providerLabel: String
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
