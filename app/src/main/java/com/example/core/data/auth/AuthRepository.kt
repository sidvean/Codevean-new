package com.example.core.data.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.example.core.data.remote.GitHubApiClient
import com.example.core.data.security.SecretVault
import com.google.android.gms.tasks.Task
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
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
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    private val credentialManager: CredentialManager by lazy {
        CredentialManager.create(appContext)
    }

    private val firebaseAuth: FirebaseAuth? = resolveFirebaseAuthSafely()
    private val gitHubOAuthMutex = Mutex()

    private val _authState = MutableStateFlow(
        AuthUiState(
            mode = firebaseAuth?.currentUser?.toAuthMode() ?: AuthMode.Offline,
            isGitHubConnected = secretVault.hasGitHubToken(),
            isFirebaseAvailable = firebaseAuth != null
        )
    )
    val authState: StateFlow<AuthUiState> = _authState.asStateFlow()

    private val authStateListener = FirebaseAuth.AuthStateListener { auth ->
        val user = auth.currentUser
        _authState.update { state ->
            state.copy(
                mode = user?.toAuthMode() ?: AuthMode.Offline,
                isGitHubConnected = secretVault.hasGitHubToken(),
                gitHubUsername = if (secretVault.hasGitHubToken()) state.gitHubUsername else null,
                isFirebaseAvailable = true
            )
        }
    }

    init {
        firebaseAuth?.addAuthStateListener(authStateListener)
    }

    /**
     * Sign in with GitHub via Firebase OAuthProvider, saving the OAuth access token into
     * AndroidKeyStore [SecretVault] and immediately fetching the authenticated GitHub handle.
     */
    suspend fun signInWithGitHub(activity: Activity): Result<AuthMode.SignedIn> =
        gitHubOAuthMutex.withLock { signInWithGitHubLocked(activity) }

    private suspend fun signInWithGitHubLocked(activity: Activity): Result<AuthMode.SignedIn> {
        val auth = firebaseAuth
        if (auth == null) {
            val msg = "Cloud sign-in is unavailable in this build. Continue offline or add a GitHub PAT in Tools."
            _authState.update { it.copy(isBusy = false, errorMessage = msg) }
            return Result.failure(IllegalStateException(msg))
        }

        _authState.update { it.copy(isBusy = true, errorMessage = null) }
        return try {
            val provider = buildGitHubProvider()
            val pending = auth.pendingAuthResult
            val authResult = if (pending != null) {
                pending.awaitResult()
            } else {
                auth.startActivityForSignInWithProvider(activity, provider).awaitResult()
            }
            val signedIn = completeGitHubSignIn(authResult, auth.currentUser)
            Result.success(signedIn)
        } catch (e: CancellationException) {
            _authState.update { it.copy(isBusy = false) }
            throw e
        } catch (e: Exception) {
            val friendly = AuthErrorMessageMapper.map(e, providerLabel = "GitHub")
            Log.w(TAG, "GitHub sign-in did not complete: ${e::class.java.simpleName}")
            _authState.update { it.copy(isBusy = false, errorMessage = friendly) }
            Result.failure(e)
        } finally {
            _authState.update { if (it.isBusy) it.copy(isBusy = false) else it }
        }
    }

    /**
     * Completes an OAuth redirect that Firebase restored after activity or process recreation.
     * This runs when the host activity resumes, not only after another sign-in button tap.
     */
    suspend fun resumePendingGitHubAuthResult() {
        gitHubOAuthMutex.withLock {
            val auth = firebaseAuth ?: return@withLock
            try {
                val pending = auth.pendingAuthResult ?: return@withLock
                _authState.update { it.copy(isBusy = true, errorMessage = null) }
                val preferredProvider =
                    (_authState.value.mode as? AuthMode.SignedIn)?.primaryProvider
                        ?: AuthProvider.GITHUB
                completeGitHubSignIn(
                    pending.awaitResult(),
                    auth.currentUser,
                    preferredProvider
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val friendly = AuthErrorMessageMapper.map(error, providerLabel = "GitHub")
                Log.w(TAG, "Restored GitHub sign-in did not complete: ${error::class.java.simpleName}")
                _authState.update { it.copy(errorMessage = friendly) }
            } finally {
                _authState.update { if (it.isBusy) it.copy(isBusy = false) else it }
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
            val msg = "Google Web Client ID is not configured for this build. Continue offline or configure Firebase."
            _authState.update { it.copy(isBusy = false, errorMessage = msg) }
            return Result.failure(IllegalStateException(msg))
        }

        _authState.update { it.copy(isBusy = true, errorMessage = null) }
        return try {
            val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = webClientId)
                .build()
            val request = GetCredentialRequest.Builder()
                .addCredentialOption(signInOption)
                .build()

            val credentialResponse = credentialManager.getCredential(
                context = activity,
                request = request
            )
            val credential = credentialResponse.credential
            if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val idToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
                val firebaseCredential = GoogleAuthProvider.getCredential(idToken, null)
                val authResult = auth.signInWithCredential(firebaseCredential).awaitResult()
                val user = authResult.user ?: auth.currentUser
                val signedIn = user?.toAuthMode(preferredProvider = AuthProvider.GOOGLE)
                    ?: throw IllegalStateException("Google authentication succeeded without a Firebase user.")

                _authState.update { state ->
                    state.copy(
                        mode = signedIn,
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
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "Google Sign-In cancelled or dismissed")
            _authState.update { it.copy(isBusy = false, errorMessage = null) }
            Result.failure(e)
        } catch (e: NoCredentialException) {
            val msg = "No Google account found on this device. Add a Google account in Android Settings or continue offline."
            Log.w(TAG, "Google Sign-In found no credentials")
            _authState.update { it.copy(isBusy = false, errorMessage = msg) }
            Result.failure(e)
        } catch (e: CancellationException) {
            _authState.update { it.copy(isBusy = false) }
            throw e
        } catch (e: Exception) {
            val friendly = AuthErrorMessageMapper.map(e, providerLabel = "Google")
            Log.w(TAG, "Google sign-in failed: ${e::class.java.simpleName}")
            _authState.update { it.copy(isBusy = false, errorMessage = friendly) }
            Result.failure(e)
        } finally {
            _authState.update { if (it.isBusy) it.copy(isBusy = false) else it }
        }
    }

    /**
     * Links a GitHub account to the currently signed-in Google Firebase user, storing the returned
     * GitHub OAuth accessToken in [SecretVault] and fetching the GitHub handle.
     */
    suspend fun linkGitHubToCurrentAccount(activity: Activity): Result<String?> =
        gitHubOAuthMutex.withLock { linkGitHubToCurrentAccountLocked(activity) }

    private suspend fun linkGitHubToCurrentAccountLocked(activity: Activity): Result<String?> {
        val auth = firebaseAuth
        val currentUser = auth?.currentUser
        if (auth == null || currentUser == null) {
            return signInWithGitHubLocked(activity).map { _authState.value.gitHubUsername }
        }

        _authState.update { it.copy(isBusy = true, errorMessage = null) }
        return try {
            val provider = buildGitHubProvider()
            val pending = auth.pendingAuthResult
            val authResult = if (pending != null) {
                pending.awaitResult()
            } else {
                currentUser.startActivityForLinkWithProvider(activity, provider).awaitResult()
            }

            val accessToken = (authResult.credential as? OAuthCredential)?.accessToken
            if (!accessToken.isNullOrBlank()) {
                secretVault.saveGitHubToken(accessToken)
            }

            val resolvedHandle = if (secretVault.hasGitHubToken()) {
                gitHubApiClient.getAuthenticatedUser().getOrNull()?.login
            } else {
                null
            }

            _authState.update { state ->
                state.copy(
                    mode = (authResult.user ?: currentUser).toAuthMode(),
                    isGitHubConnected = secretVault.hasGitHubToken(),
                    gitHubUsername = resolvedHandle ?: state.gitHubUsername,
                    isBusy = false,
                    errorMessage = if (accessToken.isNullOrBlank() && !secretVault.hasGitHubToken()) {
                        "GitHub sign-in completed without an API token. Add a GitHub PAT to access repositories."
                    } else {
                        null
                    }
                )
            }
            Result.success(resolvedHandle)
        } catch (e: FirebaseAuthUserCollisionException) {
            val msg = "This GitHub account is already linked to another Codevean login. Sign out and choose Continue with GitHub, or paste a Personal Access Token."
            Log.w(TAG, "GitHub link collision encountered")
            _authState.update { it.copy(isBusy = false, errorMessage = msg) }
            Result.failure(e)
        } catch (e: CancellationException) {
            _authState.update { it.copy(isBusy = false) }
            throw e
        } catch (e: Exception) {
            val friendly = AuthErrorMessageMapper.map(e, providerLabel = "GitHub")
            Log.w(TAG, "GitHub link failed: ${e::class.java.simpleName}")
            _authState.update { it.copy(isBusy = false, errorMessage = friendly) }
            Result.failure(e)
        } finally {
            _authState.update { if (it.isBusy) it.copy(isBusy = false) else it }
        }
    }

    /**
     * Signs out of Firebase, clears Android Credential Manager state, and removes the GitHub token
     * from [SecretVault]. Local workspaces, Room records, and Gemini BYOK keys remain untouched.
     */
    suspend fun signOut() {
        _authState.update { it.copy(isBusy = true, errorMessage = null) }
        withContext(NonCancellable) {
            runCatching {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            }.onFailure { err ->
                Log.w(TAG, "Could not clear Credential Manager state: ${err::class.java.simpleName}")
            }

            runCatching {
                firebaseAuth?.signOut()
            }.onFailure { err ->
                Log.w(TAG, "Firebase signOut warning: ${err::class.java.simpleName}")
            }

            runCatching {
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

    /**
     * Synchronizes GitHub token status across Screens 11 & 16 when a Fine-Grained PAT is added,
     * replaced, or revoked manually.
     */
    suspend fun syncGitHubConnectionState(usernameHint: String? = null) {
        val hasToken = secretVault.hasGitHubToken()
        val username = when {
            !hasToken -> null
            !usernameHint.isNullOrBlank() -> usernameHint
            !_authState.value.gitHubUsername.isNullOrBlank() -> _authState.value.gitHubUsername
            else -> gitHubApiClient.getAuthenticatedUser().getOrNull()?.login
        }
        _authState.update { state ->
            state.copy(
                isGitHubConnected = hasToken,
                gitHubUsername = username
            )
        }
    }

    fun clearError() {
        _authState.update { it.copy(errorMessage = null) }
    }

    private fun buildGitHubProvider(): OAuthProvider =
        OAuthProvider.newBuilder(GITHUB_PROVIDER_ID)
            .setScopes(listOf("repo", "workflow", "codespace", "read:user"))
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
            Log.w(TAG, "Firebase init guarded; running in Offline Mode: ${err::class.java.simpleName}")
        }.getOrNull()
    }

    private fun resolveGoogleWebClientId(): String? {
        return runCatching {
            val resourceId = appContext.resources.getIdentifier(
                "default_web_client_id",
                "string",
                appContext.packageName
            )
            if (resourceId == 0) null else appContext.getString(resourceId).trim()
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private suspend fun completeGitHubSignIn(
        authResult: com.google.firebase.auth.AuthResult,
        fallbackUser: FirebaseUser?,
        preferredProvider: AuthProvider = AuthProvider.GITHUB
    ): AuthMode.SignedIn {
        val accessToken = (authResult.credential as? OAuthCredential)?.accessToken
        if (!accessToken.isNullOrBlank()) {
            secretVault.saveGitHubToken(accessToken)
        }

        val resolvedHandle = if (secretVault.hasGitHubToken()) {
            gitHubApiClient.getAuthenticatedUser().getOrNull()?.login
        } else {
            null
        }
        val user = authResult.user ?: fallbackUser
        val signedIn = user?.toAuthMode(preferredProvider = preferredProvider)
            ?: throw IllegalStateException("Firebase completed GitHub sign-in without a user.")

        _authState.update { state ->
            state.copy(
                mode = signedIn,
                isGitHubConnected = secretVault.hasGitHubToken(),
                gitHubUsername = resolvedHandle ?: state.gitHubUsername,
                isFirebaseAvailable = true,
                isBusy = false,
                errorMessage = if (accessToken.isNullOrBlank() && !secretVault.hasGitHubToken()) {
                    "Signed in, but GitHub did not return an API access token. Add a GitHub PAT to access repositories."
                } else {
                    null
                }
            )
        }
        return signedIn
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
    }
}

internal object AuthErrorMessageMapper {
    private val firebaseErrorCode = Regex("[A-Z0-9_]{1,80}")

    fun map(error: Exception, providerLabel: String): String {
        if (error is FirebaseNetworkException) {
            return "You appear to be offline. Local workspaces still work — reconnect to sign in with $providerLabel."
        }
        if (error is FirebaseAuthUserCollisionException) {
            return "An account already exists with a different sign-in provider. Sign in with your original provider or paste a GitHub Personal Access Token."
        }
        if (error is FirebaseAuthException) {
            return mapFirebaseAuthCode(error.errorCode, providerLabel)
        }
        return "$providerLabel sign-in failed (${error::class.java.simpleName}). Check your connection and Firebase setup, or continue offline."
    }

    fun mapFirebaseAuthCode(errorCode: String, providerLabel: String): String =
        when (errorCode) {
            "ERROR_OPERATION_NOT_ALLOWED" ->
                "$providerLabel sign-in is not enabled yet in Firebase Console. You can continue offline or paste a GitHub Personal Access Token."
            "ERROR_WEB_CONTEXT_CANCELED" ->
                "$providerLabel sign-in was cancelled."
            "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" ->
                "This email is already registered under another sign-in provider. Sign in with that provider or paste a GitHub Personal Access Token."
            else -> {
                val code = errorCode.takeIf { it.matches(firebaseErrorCode) }
                if (code != null) {
                    "$providerLabel sign-in failed ($code). Check the Firebase provider configuration and try again."
                } else {
                    "$providerLabel sign-in failed. Check the Firebase provider configuration and try again."
                }
            }
        }
}

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { result ->
        if (cont.isActive) cont.resume(result)
    }
    addOnFailureListener { exception ->
        if (cont.isActive) cont.resumeWithException(exception)
    }
    addOnCanceledListener {
        cont.cancel()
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
