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
}
