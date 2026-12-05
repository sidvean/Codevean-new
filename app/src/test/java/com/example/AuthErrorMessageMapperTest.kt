package com.example

import com.example.core.data.auth.AuthErrorMessageMapper
import com.google.firebase.auth.FirebaseAuthException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthErrorMessageMapperTest {

    @Test
    fun `generic sign in errors are useful without exposing exception messages`() {
        val error = IllegalStateException("id_token=private-token oauth_access_token=private-access")

        val message = AuthErrorMessageMapper.map(error, "Google")

        assertTrue(message.contains("Google sign-in failed"))
        assertTrue(message.contains("Firebase setup"))
        assertFalse(message.contains("private-token"))
        assertFalse(message.contains("private-access"))
    }

    @Test
    fun `firebase error codes are shown without rendering server detail`() {
        val error = FirebaseAuthException(
            "ERROR_INVALID_CREDENTIAL",
            "id_token=private-token"
        )

        val message = AuthErrorMessageMapper.map(error, "Google")

        assertTrue(message.contains("ERROR_INVALID_CREDENTIAL"))
        assertFalse(message.contains("private-token"))
    }
}
