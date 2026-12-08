package com.sidvean.codevean.core.data.security

import android.app.Application
import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.InvalidKeyException
import java.security.KeyStoreException
import javax.crypto.AEADBadTagException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class SecretVaultHardeningTest {

    @Test
    fun `isDeterministicDecryptionFailure only matches permanent crypto or key errors`() {
        assertTrue(SecretVault.isDeterministicDecryptionFailure(AEADBadTagException("bad tag")))
        assertTrue(SecretVault.isDeterministicDecryptionFailure(KeyPermanentlyInvalidatedException("invalidated")))
        assertTrue(SecretVault.isDeterministicDecryptionFailure(InvalidKeyException("invalid key")))

        assertFalse(SecretVault.isDeterministicDecryptionFailure(KeyStoreException("transient keystore failure")))
        assertFalse(SecretVault.isDeterministicDecryptionFailure(IllegalStateException("transient")))
    }

    @Test
    fun `putSecret clears key on whitespace-only plaintext`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("codevean_secret_vault", Context.MODE_PRIVATE)
        prefs.edit().putString("test_key", "c29tZV9jX2J5dGVzXzEyMzQ1Njc4OTA=").commit()

        val vault = SecretVault(context)
        assertTrue(vault.hasSecret("test_key"))

        vault.putSecret("test_key", "   \n\t  ")
        assertFalse(vault.hasSecret("test_key"))
    }

    @Test
    fun `getSecret deletes truncated payloads but preserves ciphertext on transient keystore failure`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("codevean_secret_vault", Context.MODE_PRIVATE)
        val vault = SecretVault(context)

        // Truncated payload (<= 12-byte GCM IV) must be deleted
        val shortPayload = Base64.encodeToString(ByteArray(12), Base64.NO_WRAP)
        prefs.edit().putString("short_key", shortPayload).commit()
        assertNull(vault.getSecret("short_key"))
        assertFalse("Truncated payload should be cleaned up", vault.hasSecret("short_key"))

        // Corrupt Base64 must be deleted
        prefs.edit().putString("corrupt_key", "%%%not-valid-base64%%%").commit()
        assertNull(vault.getSecret("corrupt_key"))
        assertFalse("Corrupt Base64 should be cleaned up", vault.hasSecret("corrupt_key"))

        // Valid-length ciphertext hitting transient KeyStoreException (Robolectric lacks AndroidKeyStore)
        // must NOT delete stored ciphertext
        val validLengthPayload = Base64.encodeToString(ByteArray(32) { it.toByte() }, Base64.NO_WRAP)
        prefs.edit().putString("preserved_key", validLengthPayload).commit()
        assertNull(vault.getSecret("preserved_key"))
        assertTrue(
            "Transient keystore failure must never delete stored ciphertext",
            vault.hasSecret("preserved_key")
        )
    }
}
