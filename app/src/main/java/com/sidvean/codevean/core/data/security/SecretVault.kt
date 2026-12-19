package com.sidvean.codevean.core.data.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import java.security.InvalidKeyException
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Local encrypted secret vault backed directly by native AndroidKeyStore (AES/GCM/NoPadding, 256-bit).
 * Stores a fresh random 12-byte GCM IV prepended to ciphertext, Base64-encoded in private SharedPreferences.
 * Never logs or prints secret material.
 */
class SecretVault internal constructor(
    context: Context,
    private val keyProvider: VaultKeyProvider = AndroidKeyStoreVaultKeyProvider
) {

    constructor(context: Context) : this(context, AndroidKeyStoreVaultKeyProvider)

    private val appContext: Context = context.applicationContext

    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(
            PREFS_NAME,
            Context.MODE_PRIVATE
        )
    }

    private val _vaultChanges = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val vaultChanges: SharedFlow<String> = _vaultChanges.asSharedFlow()

    internal interface VaultKeyProvider {
        fun getOrCreateAesKey(): SecretKey
        fun deleteKey()
        fun generateFreshAesKey(): SecretKey
    }

    private object AndroidKeyStoreVaultKeyProvider : VaultKeyProvider {
        override fun getOrCreateAesKey(): SecretKey {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) return existing
            return generateFreshAesKey()
        }

        override fun deleteKey() {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) {
                keyStore.deleteEntry(KEY_ALIAS)
            }
        }

        override fun generateFreshAesKey(): SecretKey {
            val keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                ANDROID_KEYSTORE
            )
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(AES_KEY_SIZE_BITS)
                .setRandomizedEncryptionRequired(true)
                .build()

            keyGenerator.init(spec)
            return keyGenerator.generateKey()
        }
    }

    suspend fun putSecret(key: String, plaintext: String) = withContext(Dispatchers.IO) {
        require(key.isNotBlank()) { "Secret key alias must not be blank" }
        val trimmed = plaintext.trim()
        if (trimmed.isEmpty()) {
            prefs.edit().remove(key).apply()
            _vaultChanges.tryEmit(key)
            return@withContext
        }
        val encoded = encryptWithAutoReset(trimmed)
        prefs.edit().putString(key, encoded).apply()
        _vaultChanges.tryEmit(key)
    }

    private fun encryptWithAutoReset(trimmed: String): String = try {
        encryptPlaintext(trimmed, getOrCreateAesKey())
    } catch (err: Throwable) {
        if (err is CancellationException) throw err
        if (isKeyInvalidationFailure(err)) {
            val freshKey = resetInvalidatedKeyAndVault()
            encryptPlaintext(trimmed, freshKey)
        } else {
            throw err
        }
    }

    suspend fun getSecret(key: String): String? = withContext(Dispatchers.IO) {
        val encoded = prefs.getString(key, null) ?: return@withContext null
        if (encoded.isBlank()) {
            prefs.edit().remove(key).apply()
            return@withContext null
        }
        try {
            val payload = try {
                Base64.decode(encoded, Base64.NO_WRAP)
            } catch (_: IllegalArgumentException) {
                prefs.edit().remove(key).apply()
                return@withContext null
            }
            if (payload.size <= GCM_IV_LENGTH_BYTES) {
                prefs.edit().remove(key).apply()
                return@withContext null
            }

            val iv = payload.copyOfRange(0, GCM_IV_LENGTH_BYTES)
            val ciphertext = payload.copyOfRange(GCM_IV_LENGTH_BYTES, payload.size)

            val secretKey = getOrCreateAesKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)

            val plaintextBytes = cipher.doFinal(ciphertext)
            String(plaintextBytes, StandardCharsets.UTF_8)
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            if (isKeyInvalidationFailure(err)) {
                runCatching { resetInvalidatedKeyAndVault() }
            } else if (isDeterministicDecryptionFailure(err)) {
                // Only remove stored ciphertext on deterministic decryption failure,
                // never on transient Keystore errors or coroutine cancellation.
                prefs.edit().remove(key).apply()
                _vaultChanges.tryEmit("VAULT_RESET_NOTICE")
            }
            null
        }
    }

    suspend fun removeSecret(key: String) = withContext(Dispatchers.IO) {
        prefs.edit().remove(key).apply()
        _vaultChanges.tryEmit(key)
    }

    fun hasSecret(key: String): Boolean = !prefs.getString(key, null).isNullOrBlank()

    suspend fun saveGitHubToken(
        token: String,
        source: com.sidvean.codevean.core.data.auth.GitHubTokenSource =
            com.sidvean.codevean.core.data.auth.GitHubTokenSource.PAT
    ) {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            clearGitHubToken()
            return
        }
        val effectiveSource = if (source == com.sidvean.codevean.core.data.auth.GitHubTokenSource.NONE) {
            com.sidvean.codevean.core.data.auth.GitHubTokenSource.PAT
        } else {
            source
        }
        withContext(Dispatchers.IO) {
            val encoded = encryptWithAutoReset(trimmed)
            prefs.edit()
                .putString(KEY_GITHUB_OAUTH_TOKEN, encoded)
                .putString(KEY_GITHUB_TOKEN_SOURCE, effectiveSource.name)
                .commit()
            _vaultChanges.tryEmit(KEY_GITHUB_OAUTH_TOKEN)
        }
    }

    suspend fun getGitHubToken(): String? = getSecret(KEY_GITHUB_OAUTH_TOKEN)

    fun getGitHubTokenSource(): com.sidvean.codevean.core.data.auth.GitHubTokenSource {
        if (!hasGitHubToken()) {
            return com.sidvean.codevean.core.data.auth.GitHubTokenSource.NONE
        }
        val raw = prefs.getString(KEY_GITHUB_TOKEN_SOURCE, null)
        return raw?.let {
            runCatching {
                com.sidvean.codevean.core.data.auth.GitHubTokenSource.valueOf(it)
            }.getOrNull()
        }?.takeIf { it != com.sidvean.codevean.core.data.auth.GitHubTokenSource.NONE }
            ?: com.sidvean.codevean.core.data.auth.GitHubTokenSource.PAT
    }

    suspend fun clearGitHubToken() {
        withContext(Dispatchers.IO) {
            prefs.edit()
                .remove(KEY_GITHUB_OAUTH_TOKEN)
                .remove(KEY_GITHUB_TOKEN_SOURCE)
                .commit()
            _vaultChanges.tryEmit(KEY_GITHUB_OAUTH_TOKEN)
        }
    }

    fun hasGitHubToken(): Boolean = hasSecret(KEY_GITHUB_OAUTH_TOKEN)

    suspend fun saveCustomRunnerToken(token: String) {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            removeSecret(KEY_CUSTOM_RUNNER_TOKEN)
        } else {
            putSecret(KEY_CUSTOM_RUNNER_TOKEN, trimmed)
        }
    }

    suspend fun getCustomRunnerToken(): String? = getSecret(KEY_CUSTOM_RUNNER_TOKEN)

    suspend fun clearCustomRunnerToken() {
        removeSecret(KEY_CUSTOM_RUNNER_TOKEN)
    }

    fun hasCustomRunnerToken(): Boolean = hasSecret(KEY_CUSTOM_RUNNER_TOKEN)

    suspend fun saveCopilotBridgeToken(token: String) {
        val trimmed = token.trim()
        if (trimmed.isEmpty()) {
            removeSecret(KEY_COPILOT_BRIDGE_TOKEN)
        } else {
            putSecret(KEY_COPILOT_BRIDGE_TOKEN, trimmed)
        }
    }

    suspend fun getCopilotBridgeToken(): String? = getSecret(KEY_COPILOT_BRIDGE_TOKEN)

    suspend fun clearCopilotBridgeToken() {
        removeSecret(KEY_COPILOT_BRIDGE_TOKEN)
    }

    fun hasCopilotBridgeToken(): Boolean = hasSecret(KEY_COPILOT_BRIDGE_TOKEN)

    /**
     * Returns true when GitHub Copilot can authenticate via either a dedicated Copilot bridge
     * token or the user's primary GitHub OAuth sign-in token.
     */
    fun hasCopilotCredential(): Boolean = hasCopilotBridgeToken() || hasGitHubToken()

    /**
     * Resolves the active bearer token for GitHub Copilot, preferring a dedicated bridge token
     * when present and falling back to the primary GitHub OAuth token.
     */
    suspend fun getEffectiveCopilotToken(): String? =
        getCopilotBridgeToken()?.trim()?.takeIf { it.isNotEmpty() }
            ?: getGitHubToken()?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * Single source of truth for whether an [AiProvider] currently has a usable stored credential.
     */
    fun hasCredentialFor(provider: com.sidvean.codevean.core.data.remote.AiProvider): Boolean =
        when (provider) {
            com.sidvean.codevean.core.data.remote.AiProvider.GITHUB_COPILOT -> hasCopilotCredential()
            else -> hasSecret(provider.vaultKey)
        }

    /**
     * Returns only the trailing 4 characters masked for UI display (never exposes full credentials).
     */
    suspend fun getMaskedSuffix(key: String): String? {
        val value = getSecret(key)?.trim().orEmpty()
        if (value.length < 4) return null
        return value.takeLast(4)
    }

    fun hasAnyByokApiKey(): Boolean =
        hasSecret(KEY_COPILOT_BRIDGE_TOKEN) ||
            hasSecret(KEY_GEMINI_API_KEY) ||
            hasSecret(KEY_OPENROUTER_API_KEY) ||
            hasSecret(KEY_ANTHROPIC_API_KEY) ||
            hasSecret(KEY_OPENAI_API_KEY) ||
            hasSecret(KEY_CUSTOM_OPENAI_API_KEY)

    fun hasAnyAiApiKey(): Boolean =
        hasAnyByokApiKey() || hasGitHubToken()

    private fun encryptPlaintext(plaintext: String, secretKey: SecretKey): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)

        val iv = cipher.iv
        require(iv.size == GCM_IV_LENGTH_BYTES) { "Unexpected GCM IV length" }

        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        val payload = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, payload, 0, iv.size)
        System.arraycopy(ciphertext, 0, payload, iv.size, ciphertext.size)

        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    internal fun resetInvalidatedKeyAndVault(): SecretKey = synchronized(keyLock) {
        runCatching { keyProvider.deleteKey() }
        prefs.edit().clear().commit()
        _vaultChanges.tryEmit(KEY_VAULT_RESET)
        keyProvider.generateFreshAesKey()
    }

    private fun getOrCreateAesKey(): SecretKey = synchronized(keyLock) {
        keyProvider.getOrCreateAesKey()
    }

    companion object {
        private val keyLock = Any()
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "codevean_secret_vault_aes_256_gcm"
        private const val PREFS_NAME = "codevean_secret_vault"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val AES_KEY_SIZE_BITS = 256
        private const val GCM_IV_LENGTH_BYTES = 12
        private const val GCM_TAG_LENGTH_BITS = 128

        const val KEY_COPILOT_BRIDGE_TOKEN = "byok_copilot_bridge_token"
        const val KEY_GEMINI_API_KEY = "byok_gemini_api_key"
        const val KEY_OPENROUTER_API_KEY = "byok_openrouter_api_key"
        const val KEY_ANTHROPIC_API_KEY = "byok_anthropic_api_key"
        const val KEY_OPENAI_API_KEY = "byok_openai_api_key"
        const val KEY_CUSTOM_OPENAI_API_KEY = "byok_custom_openai_api_key"
        const val KEY_GITHUB_OAUTH_TOKEN = "github_oauth_token"
        const val KEY_GITHUB_TOKEN_SOURCE = "github_token_source"
        const val KEY_CUSTOM_RUNNER_TOKEN = "custom_runner_token"
        const val KEY_VAULT_RESET = "__vault_reset__"

        internal fun isKeyInvalidationFailure(err: Throwable): Boolean =
            err is KeyPermanentlyInvalidatedException ||
                err is InvalidKeyException

        internal fun isDeterministicDecryptionFailure(err: Throwable): Boolean =
            err is AEADBadTagException ||
                isKeyInvalidationFailure(err)
    }
}
