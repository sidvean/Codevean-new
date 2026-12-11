package com.sidvean.codevean.core.data.auth

import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialCustomException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import com.sidvean.codevean.BuildConfig
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.android.gms.tasks.Tasks
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthRepositoryTest {

    @Test
    fun `application id is com sidvean codevean`() {
        assertEquals("com.sidvean.codevean", BuildConfig.APPLICATION_ID)
    }

    @Test
    fun `selectGoogleWebClientId prefers google services resource over build config`() {
        val fromGoogleServices = "1072584551586-webclient.apps.googleusercontent.com"
        val fromBuildConfig = "999999999999-stale.apps.googleusercontent.com"

        val selected = AuthRepository.selectGoogleWebClientId(
            googleServicesWebClientId = fromGoogleServices,
            buildConfigWebClientId = fromBuildConfig
        )

        assertEquals(fromGoogleServices, selected)
    }

    @Test
    fun `selectGoogleWebClientId falls back to build config and rejects malformed ids`() {
        val fallback = "1072584551586-fallback.apps.googleusercontent.com"
        assertEquals(
            fallback,
            AuthRepository.selectGoogleWebClientId(
                googleServicesWebClientId = "   ",
                buildConfigWebClientId = fallback
            )
        )
        assertNull(
            AuthRepository.selectGoogleWebClientId(
                googleServicesWebClientId = "not-a-valid-client-id",
                buildConfigWebClientId = "1234567890"
            )
        )
    }

    @Test
    fun `google credential cancellation clears error cleanly`() {
        val decision = AuthRepository.mapGoogleCredentialError(
            GetCredentialCancellationException("User cancelled the selector")
        )
        assertTrue(decision.isCancellation)
        assertNull(decision.userMessage)
    }

    @Test
    fun `google credential developer console mismatch reports sha1 and package guidance`() {
        val decision = AuthRepository.mapGoogleCredentialError(
            GetCredentialCustomException(
                type = "android.credentials.GetCredentialException.TYPE_UNKNOWN",
                errorMessage = "[28444] Developer console is not set up correctly."
            )
        )
        assertFalse(decision.isCancellation)
        val message = decision.userMessage
        assertNotNull(message)
        assertTrue(message!!.contains("SHA-1/SHA-256"))
        assertTrue(message.contains("com.sidvean.codevean"))
    }

    @Test
    fun `google no credential without config error prompts to add google account`() {
        val decision = AuthRepository.mapGoogleCredentialError(
            NoCredentialException("No credentials available")
        )
        assertFalse(decision.isCancellation)
        assertTrue(decision.userMessage.orEmpty().contains("No Google account"))
    }

    @Test
    fun `google provider config, interrupted, and token parsing errors map cleanly`() {
        val providerDecision = AuthRepository.mapGoogleCredentialError(
            GetCredentialProviderConfigurationException("Provider missing")
        )
        assertTrue(providerDecision.userMessage.orEmpty().contains("Google Play Services"))

        val interruptedDecision = AuthRepository.mapGoogleCredentialError(
            GetCredentialInterruptedException("Interrupted")
        )
        assertTrue(interruptedDecision.userMessage.orEmpty().contains("interrupted", ignoreCase = true))

        val parsingDecision = AuthRepository.mapGoogleCredentialError(
            GoogleIdTokenParsingException(IllegalArgumentException("bad token"))
        )
        assertTrue(parsingDecision.userMessage.orEmpty().contains("invalid sign-in token", ignoreCase = true))
    }

    @Test
    fun `github web context cancellation is treated as clean cancellation`() {
        val decision = AuthRepository.mapFirebaseErrorCode(
            errorCode = "ERROR_WEB_CONTEXT_CANCELED",
            fallbackMessage = "Canceled by user",
            providerLabel = "GitHub"
        )
        assertTrue(decision.isCancellation)
        assertNull(decision.userMessage)
    }

    @Test
    fun `github account collision instructs linking after google sign in`() {
        val decision = AuthRepository.mapFirebaseErrorCode(
            errorCode = "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL",
            fallbackMessage = "Account exists with different credential",
            providerLabel = "GitHub"
        )
        assertFalse(decision.isCancellation)
        val message = decision.userMessage.orEmpty()
        assertTrue(message.contains("Google"))
        assertTrue(message.contains("Connect GitHub account"))
    }

    @Test
    fun `firebase operation not allowed, app not authorized, web internal, and network errors produce clear guidance`() {
        val disabledDecision = AuthRepository.mapFirebaseErrorCode(
            errorCode = "ERROR_OPERATION_NOT_ALLOWED",
            fallbackMessage = "Provider disabled",
            providerLabel = "GitHub"
        )
        assertTrue(disabledDecision.userMessage.orEmpty().contains("Firebase Console"))

        val authzDecision = AuthRepository.mapFirebaseErrorCode(
            errorCode = "ERROR_APP_NOT_AUTHORIZED",
            fallbackMessage = "Not authorized",
            providerLabel = "GitHub"
        )
        assertTrue(authzDecision.userMessage.orEmpty().contains("com.sidvean.codevean"))

        val webDecision = AuthRepository.mapFirebaseErrorCode(
            errorCode = "ERROR_WEB_INTERNAL_ERROR",
            fallbackMessage = "Web error",
            providerLabel = "GitHub"
        )
        assertTrue(webDecision.userMessage.orEmpty().contains("callback URL"))

        val networkDecision = AuthRepository.mapFirebaseErrorCode(
            errorCode = "ERROR_NETWORK_REQUEST_FAILED",
            fallbackMessage = "Network error",
            providerLabel = "Google"
        )
        assertTrue(networkDecision.userMessage.orEmpty().contains("Network error"))

        val certHashDecision = AuthRepository.mapFirebaseErrorCode(
            errorCode = "ERROR_INVALID_CERT_HASH",
            fallbackMessage = "There was an error while trying to get your package certificate hash.",
            providerLabel = "GitHub",
            installedSha1 = "1C:D3:04:5D:75:73:B8:8B:29:19:AB:53:57:B7:E6:69:B0:44:15:72"
        )
        assertFalse(certHashDecision.isCancellation)
        assertTrue(certHashDecision.userMessage.orEmpty().contains("1C:D3:04:5D"))
        assertTrue(certHashDecision.userMessage.orEmpty().contains("com.sidvean.codevean"))
    }

    @Test
    fun `cancellation exception carrying sha1 or mismatch details is never silently swallowed`() {
        val decision = AuthRepository.mapGoogleCredentialError(
            GetCredentialCancellationException("Canceled: [28444] Developer console is not set up correctly.")
        )
        assertFalse(decision.isCancellation)
        assertTrue(decision.userMessage.orEmpty().contains("SHA-1/SHA-256"))
        assertTrue(decision.userMessage.orEmpty().contains("com.sidvean.codevean"))
    }

    @Test
    fun `custom credential exception containing cancel and error 16 reports config mismatch`() {
        val decision = AuthRepository.mapGoogleCredentialError(
            GetCredentialCustomException(
                type = "android.credentials.GetCredentialException.TYPE_UNKNOWN",
                errorMessage = "Request canceled: [16] Cannot find a matching credential."
            )
        )
        assertFalse(decision.isCancellation)
        assertTrue(decision.userMessage.orEmpty().contains("SHA-1/SHA-256"))
    }

    @Test
    fun `canceled GMS task throws AuthTaskCanceledException rather than coroutine CancellationException`() = runTest {
        val canceledTask = Tasks.forCanceled<String>()
        var caught: Throwable? = null
        try {
            canceledTask.awaitResult()
        } catch (t: Throwable) {
            caught = t
        }
        assertTrue(caught is AuthTaskCanceledException)
        val decision = AuthRepository.mapFirebaseAuthError(caught as Exception, providerLabel = "GitHub")
        assertTrue(decision.isCancellation)
        assertNull(decision.userMessage)
    }

    private class InMemoryGitHubTokenStore(
        private var token: String? = null,
        private var source: GitHubTokenSource = GitHubTokenSource.NONE
    ) : GitHubTokenStore {
        override suspend fun saveGitHubToken(token: String, source: GitHubTokenSource) {
            this.token = token
            this.source = source
        }

        override suspend fun clearGitHubToken() {
            this.token = null
            this.source = GitHubTokenSource.NONE
        }

        override fun hasGitHubToken(): Boolean = !token.isNullOrBlank()

        override fun getGitHubTokenSource(): GitHubTokenSource =
            if (hasGitHubToken()) source else GitHubTokenSource.NONE
    }

    private fun createTestRepository(
        tokenStore: GitHubTokenStore = InMemoryGitHubTokenStore(),
        fetchGitHubUser: suspend () -> Result<com.sidvean.codevean.core.data.remote.GitHubUserDto> = {
            Result.success(
                com.sidvean.codevean.core.data.remote.GitHubUserDto(
                    login = "octocat",
                    name = "The Octocat",
                    scopes = setOf("repo", "workflow")
                )
            )
        },
        clockMs: () -> Long = { 1_000_000L }
    ): AuthRepository = AuthRepository(
        tokenStore = tokenStore,
        fetchGitHubUser = fetchGitHubUser,
        firebaseAuth = null,
        clearCredentialManagerState = {},
        resolveGoogleWebClientIdFn = { null },
        clockMs = clockMs
    )

    @Test
    fun `user cancellation returns AuthOutcome Canceled with null errorMessage`() {
        val repo = createTestRepository()

        val googleOutcome = repo.handleGoogleError(
            GetCredentialCancellationException("User cancelled the selector")
        )
        assertEquals(AuthOutcome.Canceled, googleOutcome)
        assertNull(repo.authState.value.errorMessage)
        assertFalse(repo.authState.value.isBusy)

        val gitHubOutcome = repo.handleProviderError(
            AuthTaskCanceledException("Canceled by user"),
            providerLabel = "GitHub"
        )
        assertEquals(AuthOutcome.Canceled, gitHubOutcome)
        assertNull(repo.authState.value.errorMessage)
        assertFalse(repo.authState.value.isBusy)
    }

    @Test
    fun `adding a PAT while offline keeps AuthMode Offline with PAT token source`() = runTest {
        val store = InMemoryGitHubTokenStore()
        val repo = createTestRepository(tokenStore = store)

        store.saveGitHubToken("github_pat_example_123456", GitHubTokenSource.PAT)
        repo.syncGitHubConnectionState()

        val state = repo.authState.value
        assertEquals(AuthMode.Offline, state.mode)
        assertTrue(state.isGitHubConnected)
        assertEquals(GitHubTokenSource.PAT, state.gitHubTokenSource)
        assertEquals(GitHubConnectionHealth.VALID, state.gitHubHealth)
        assertEquals("octocat", state.gitHubUsername)
        assertEquals(setOf("repo", "workflow"), state.gitHubScopes)
    }

    @Test
    fun `signOut preserves manual PAT by default, removes PAT when opted in, and always clears OAuth token`() = runTest {
        // 1. Manual PAT preserved when clearManualPat = false
        val patStore = InMemoryGitHubTokenStore(
            token = "github_pat_manual_123456",
            source = GitHubTokenSource.PAT
        )
        val patRepo = createTestRepository(tokenStore = patStore)
        patRepo.syncGitHubConnectionState()

        patRepo.signOut(clearManualPat = false)
        assertTrue(patStore.hasGitHubToken())
        assertEquals(AuthMode.Offline, patRepo.authState.value.mode)
        assertTrue(patRepo.authState.value.isGitHubConnected)
        assertEquals(GitHubTokenSource.PAT, patRepo.authState.value.gitHubTokenSource)
        assertEquals("octocat", patRepo.authState.value.gitHubUsername)

        // 2. Manual PAT removed when clearManualPat = true
        patRepo.signOut(clearManualPat = true)
        assertFalse(patStore.hasGitHubToken())
        assertFalse(patRepo.authState.value.isGitHubConnected)
        assertEquals(GitHubTokenSource.NONE, patRepo.authState.value.gitHubTokenSource)
        assertEquals(GitHubConnectionHealth.DISCONNECTED, patRepo.authState.value.gitHubHealth)

        // 3. OAuth token ALWAYS cleared on signOut() even when clearManualPat = false
        val oauthStore = InMemoryGitHubTokenStore(
            token = "gho_oauth_token_123456",
            source = GitHubTokenSource.OAUTH
        )
        val oauthRepo = createTestRepository(tokenStore = oauthStore)
        oauthRepo.syncGitHubConnectionState()

        oauthRepo.signOut(clearManualPat = false)
        assertFalse(oauthStore.hasGitHubToken())
        assertFalse(oauthRepo.authState.value.isGitHubConnected)
        assertEquals(GitHubTokenSource.NONE, oauthRepo.authState.value.gitHubTokenSource)
        assertEquals(GitHubConnectionHealth.DISCONNECTED, oauthRepo.authState.value.gitHubHealth)
    }

    @Test
    fun `reportGitHubAuthExpired transitions gitHubHealth to EXPIRED`() = runTest {
        val store = InMemoryGitHubTokenStore(
            token = "github_pat_expired_123456",
            source = GitHubTokenSource.PAT
        )
        val repo = createTestRepository(tokenStore = store)
        repo.syncGitHubConnectionState()
        assertEquals(GitHubConnectionHealth.VALID, repo.authState.value.gitHubHealth)

        repo.reportGitHubAuthExpired()

        assertEquals(GitHubConnectionHealth.EXPIRED, repo.authState.value.gitHubHealth)
        assertTrue(repo.authState.value.isGitHubConnected)
        assertEquals(GitHubTokenSource.PAT, repo.authState.value.gitHubTokenSource)
    }

    @Test
    fun `pending GitHub link enforces 5 minute TTL and email match`() {
        val capturedAt = 1_000_000L

        // Matching email (case-insensitive) within 5 minutes -> allowed
        assertTrue(
            AuthRepository.canAutoLinkPendingGitHub(
                expectedEmail = "dev@codevean.dev",
                capturedAtMs = capturedAt,
                signedInEmail = "DEV@codevean.dev",
                nowMs = capturedAt + AuthRepository.PENDING_LINK_TTL_MS
            )
        )

        // Mismatched email -> rejected
        assertFalse(
            AuthRepository.canAutoLinkPendingGitHub(
                expectedEmail = "alice@codevean.dev",
                capturedAtMs = capturedAt,
                signedInEmail = "bob@codevean.dev",
                nowMs = capturedAt + 10_000L
            )
        )

        // Missing signed-in email when expectedEmail is set -> rejected
        assertFalse(
            AuthRepository.canAutoLinkPendingGitHub(
                expectedEmail = "alice@codevean.dev",
                capturedAtMs = capturedAt,
                signedInEmail = null,
                nowMs = capturedAt + 10_000L
            )
        )

        // Missing or blank expected collision email -> rejected (never auto-link arbitrary Google account)
        assertFalse(
            AuthRepository.canAutoLinkPendingGitHub(
                expectedEmail = null,
                capturedAtMs = capturedAt,
                signedInEmail = "alice@codevean.dev",
                nowMs = capturedAt + 10_000L
            )
        )
        assertFalse(
            AuthRepository.canAutoLinkPendingGitHub(
                expectedEmail = "   ",
                capturedAtMs = capturedAt,
                signedInEmail = "alice@codevean.dev",
                nowMs = capturedAt + 10_000L
            )
        )

        // Expired (> 5 minutes) -> rejected even when email matches
        assertFalse(
            AuthRepository.canAutoLinkPendingGitHub(
                expectedEmail = "alice@codevean.dev",
                capturedAtMs = capturedAt,
                signedInEmail = "alice@codevean.dev",
                nowMs = capturedAt + AuthRepository.PENDING_LINK_TTL_MS + 1L
            )
        )
    }
}
