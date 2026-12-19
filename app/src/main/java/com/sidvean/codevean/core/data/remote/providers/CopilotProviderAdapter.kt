package com.sidvean.codevean.core.data.remote.providers

import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.CopilotDraftReleaseNotes
import com.sidvean.codevean.core.data.remote.CopilotQuotaSnapshot
import com.sidvean.codevean.core.data.remote.CopilotUsageReport
import com.sidvean.codevean.core.data.remote.GeminiApiException
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale

internal class CopilotProviderAdapter(
    private val client: MultiProviderAiClient
) {
    /**
     * Fetches live GitHub Copilot plan & quota snapshots from `GET /v1/copilot/usage`.
     */
    suspend fun fetchCopilotUsage(): Result<CopilotUsageReport> = withContext(Dispatchers.IO) {
        val provider = AiProvider.GITHUB_COPILOT
        val token = client.resolveBearerToken(provider)
        if (token.isEmpty()) {
            return@withContext Result.failure(
                GeminiApiException.InvalidApiKey(
                    httpCode = 401,
                    providerName = provider.displayName,
                    customMessage = MultiProviderAiClient.GITHUB_COPILOT_401_MESSAGE
                )
            )
        }
        val baseUrl = client.resolveBaseUrl(provider, null)
            ?: return@withContext Result.failure(
                GeminiApiException.ServerError(
                    httpCode = 0,
                    detail = "Invalid GitHub Copilot bridge base URL."
                )
            )

        fun buildUsageRequest(bearerToken: String): Request =
            Request.Builder()
                .url("$baseUrl/copilot/usage")
                .header("Accept", "application/json")
                .header("Authorization", "Bearer $bearerToken")
                .get()
                .build()

        try {
            var currentToken = token
            var attempt = 0
            while (true) {
                var retryAfter401 = false
                var deferred401: GeminiApiException? = null
                var usageResult: Result<CopilotUsageReport>? = null

                client.restHttpClient.newCall(buildUsageRequest(currentToken)).execute().use { response ->
                    val rawBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val mappedErr = client.mapProviderHttpError(provider, response.code, rawBody)
                        if (response.code == 401 && attempt == 0) {
                            retryAfter401 = true
                            deferred401 = mappedErr
                            return@use
                        }
                        usageResult = Result.failure(mappedErr)
                        return@use
                    }
                    val root = client.json.parseToJsonElement(rawBody).jsonObject
                    usageResult = Result.success(parseCopilotUsageJson(root))
                }

                if (retryAfter401) {
                    val refreshedToken = client.attemptSilentRefreshFor401(provider)
                    if (!refreshedToken.isNullOrEmpty()) {
                        currentToken = refreshedToken
                        attempt += 1
                        continue
                    }
                    usageResult = Result.failure(
                        deferred401 ?: client.mapProviderHttpError(provider, 401, "")
                    )
                }
                return@withContext usageResult
                    ?: Result.failure(client.mapProviderHttpError(provider, 500, "Empty usage response"))
            }
            Result.failure(client.mapProviderHttpError(provider, 500, "Empty usage response"))
        } catch (ce: CancellationException) {
            throw ce
        } catch (ioe: IOException) {
            Result.failure(
                GeminiApiException.NetworkUnavailable(
                    client.sanitizeErrorReason(ioe.message ?: "offline or timed out")
                )
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(
                GeminiApiException.ServerError(
                    httpCode = 0,
                    detail = client.sanitizeErrorReason(e.message ?: "Failed to parse Copilot usage response")
                )
            )
        }
    }

    /**
     * Asks the Azure Copilot Bridge (`POST {bridgeBaseUrl}/v1/chat/completions`) to transform
     * filtered commit messages into concise, user-facing `"whatsNew"` and `"whatsFixed"` notes
     * with zero raw commit hashes or workflow filenames.
     */
    suspend fun draftReleaseNotesWithCopilot(
        commitMessages: List<String>,
        versionTag: String,
        bridgeBaseUrl: String
    ): Result<CopilotDraftReleaseNotes> = withContext(Dispatchers.IO) {
        val provider = AiProvider.GITHUB_COPILOT
        val token = client.resolveBearerToken(provider)
        if (token.isEmpty()) {
            return@withContext Result.failure(
                GeminiApiException.InvalidApiKey(
                    httpCode = 401,
                    providerName = provider.displayName,
                    customMessage = "Sign in with GitHub Copilot in AI Brain (or GitHub in Profile) to draft notes with Copilot."
                )
            )
        }

        val overrideBase = client.copilotBridgeBaseUrlOverride?.trim()?.takeIf { it.isNotEmpty() }
        val trustedOriginBase = (overrideBase ?: BuildConfig.DEFAULT_COPILOT_BRIDGE_URL)
            .trimEnd('/')
            .removeSuffix("/v1")
            .trimEnd('/')
        val effectiveRawUrl = if (!overrideBase.isNullOrBlank() &&
            bridgeBaseUrl.trim() == BuildConfig.DEFAULT_COPILOT_BRIDGE_URL
        ) {
            overrideBase
        } else {
            bridgeBaseUrl.trim()
        }.trimEnd('/').removeSuffix("/v1").trimEnd('/')

        val parsedHost = "$effectiveRawUrl/v1/chat/completions".toHttpUrlOrNull()
        val trustedHost = trustedOriginBase.toHttpUrlOrNull()
        val isTrustedOrigin = parsedHost != null && trustedHost != null &&
            parsedHost.scheme.equals(trustedHost.scheme, ignoreCase = true) &&
            parsedHost.host.equals(trustedHost.host, ignoreCase = true) &&
            parsedHost.port == trustedHost.port &&
            (parsedHost.scheme.equals("https", ignoreCase = true) ||
                (parsedHost.scheme.equals("http", ignoreCase = true) &&
                    client.isAllowedLocalHttpHost(parsedHost.host.lowercase())))
        if (!isTrustedOrigin || parsedHost == null) {
            return@withContext Result.failure(
                GeminiApiException.ServerError(
                    httpCode = 0,
                    detail = "Untrusted or invalid Copilot Bridge URL."
                )
            )
        }

        val cleanCommits = commitMessages
            .mapNotNull { sanitizeReleaseNoteBullet(it) }
            .distinct()
            .take(10)
        if (cleanCommits.isEmpty()) {
            return@withContext Result.success(
                CopilotDraftReleaseNotes(
                    whatsNew = emptyList(),
                    whatsFixed = listOf("General performance and stability improvements.")
                )
            )
        }

        val cleanTag = versionTag.trim().ifEmpty { "latest" }
        val systemPrompt = """
            You are writing concise, friendly mobile app release notes for Codevean $cleanTag.
            Respond with STRICT JSON ONLY (no markdown fences, no commentary) matching:
            {"whatsNew": ["..."], "whatsFixed": ["..."]}
            Rules:
            - Put new user-facing features or enhancements in "whatsNew" (2 to 4 items max, or [] if none).
            - Put bug fixes, reliability, performance, or crash fixes in "whatsFixed" (2 to 4 items max, or [] if none).
            - Write plain, clear English for Android developers.
            - NEVER include git commit hashes, PR numbers, file paths, or CI/workflow names.
        """.trimIndent()
        val userPrompt = buildString {
            appendLine("Target release: $cleanTag")
            appendLine("Recent changes:")
            cleanCommits.forEach { msg ->
                appendLine("- $msg")
            }
        }

        val payloadJson = buildJsonObject {
            put("model", AiProvider.COPILOT_AUTO_MODEL_ID)
            put("stream", false)
            put("temperature", 0.2)
            put(
                "messages",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "system")
                            put("content", systemPrompt)
                        }
                    )
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", userPrompt)
                        }
                    )
                }
            )
        }

        val request = Request.Builder()
            .url(parsedHost)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer $token")
            .post(payloadJson.toString().toRequestBody(MultiProviderAiClient.JSON_MEDIA_TYPE))
            .build()

        try {
            client.restHttpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        client.mapProviderHttpError(provider, response.code, rawBody)
                    )
                }
                val contentText = extractCopilotChatCompletionText(rawBody)
                    ?: return@withContext Result.failure(
                        GeminiApiException.ServerError(
                            httpCode = 0,
                            detail = "Copilot returned an empty response while drafting release notes."
                        )
                    )
                val parsed = parseCopilotDraftReleaseNotes(contentText)
                Result.success(parsed)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (ioe: IOException) {
            Result.failure(
                GeminiApiException.NetworkUnavailable(
                    client.sanitizeErrorReason(ioe.message ?: "offline or timed out")
                )
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Result.failure(
                GeminiApiException.ServerError(
                    httpCode = 0,
                    detail = client.sanitizeErrorReason(e.message ?: "Failed to draft release notes with Copilot")
                )
            )
        }
    }

    private fun extractCopilotChatCompletionText(rawBody: String): String? {
        val trimmed = rawBody.trimStart('\uFEFF').trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("{")) {
            val root = runCatching { client.json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
                ?: return null
            val choices = root["choices"] as? JsonArray ?: return null
            val first = choices.firstOrNull() as? JsonObject ?: return null
            val msgObj = first["message"] as? JsonObject
            val msgContent = (msgObj?.get("content") as? JsonPrimitive)?.contentOrNull
            if (!msgContent.isNullOrBlank()) return msgContent
            val deltaObj = first["delta"] as? JsonObject
            val deltaContent = (deltaObj?.get("content") as? JsonPrimitive)?.contentOrNull
            if (!deltaContent.isNullOrBlank()) return deltaContent
            return null
        }
        // Fallback if bridge streams SSE lines even when stream=false
        val acc = StringBuilder()
        trimmed.lineSequence().forEach { line ->
            val cleanLine = line.trim()
            if (cleanLine.startsWith("data:")) {
                val data = cleanLine.removePrefix("data:").trim()
                if (data.isNotEmpty() && data != "[DONE]" && data.startsWith("{")) {
                    runCatching {
                        val chunk = client.json.parseToJsonElement(data).jsonObject
                        val choices = chunk["choices"] as? JsonArray
                        val first = choices?.firstOrNull() as? JsonObject
                        val delta = first?.get("delta") as? JsonObject
                        val token = (delta?.get("content") as? JsonPrimitive)?.contentOrNull
                        if (!token.isNullOrEmpty()) acc.append(token)
                    }
                }
            }
        }
        return acc.toString().takeIf { it.isNotBlank() }
    }

    fun parseCopilotUsageJson(root: JsonObject): CopilotUsageReport {
        val plan = (
            (root["plan"] as? JsonPrimitive)?.contentOrNull
                ?: (root["copilot_plan"] as? JsonPrimitive)?.contentOrNull
            )?.trim().orEmpty()
        val resetDate = (
            (root["resetDate"] as? JsonPrimitive)?.contentOrNull
                ?: (root["reset_date"] as? JsonPrimitive)?.contentOrNull
                ?: (root["quota_reset_date"] as? JsonPrimitive)?.contentOrNull
            )?.trim()?.takeIf { it.isNotEmpty() }

        val snapshotsObj = root["snapshots"]?.let { runCatching { it.jsonObject }.getOrNull() }
            ?: root["quota_snapshots"]?.let { runCatching { it.jsonObject }.getOrNull() }

        val parsedSnapshots = linkedMapOf<String, CopilotQuotaSnapshot>()
        snapshotsObj?.forEach { (key, value) ->
            val obj = runCatching { value.jsonObject }.getOrNull() ?: return@forEach
            val unlimited = (obj["unlimited"] as? JsonPrimitive)?.booleanOrNull ?: false
            val entitlement = (obj["entitlement"] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(0) ?: 0
            val remaining = (obj["remaining"] as? JsonPrimitive)?.intOrNull?.coerceAtLeast(0) ?: 0
            val rawPercent = (obj["percentRemaining"] as? JsonPrimitive)?.doubleOrNull
                ?: (obj["percent_remaining"] as? JsonPrimitive)?.doubleOrNull
            val percentRemaining = when {
                unlimited -> 100.0
                rawPercent != null -> rawPercent.coerceIn(0.0, 100.0)
                entitlement > 0 -> ((remaining.toDouble() / entitlement.toDouble()) * 100.0).coerceIn(0.0, 100.0)
                else -> 0.0
            }
            parsedSnapshots[key.trim().lowercase()] = CopilotQuotaSnapshot(
                entitlement = entitlement,
                remaining = remaining,
                percentRemaining = percentRemaining,
                unlimited = unlimited
            )
        }

        return CopilotUsageReport(
            plan = plan,
            resetDate = resetDate,
            snapshots = parsedSnapshots
        )
    }

    companion object {
        private val DRAFT_COMMIT_HASH_REGEX = Regex("""\b[0-9a-f]{7,40}\b""", RegexOption.IGNORE_CASE)
        private val DRAFT_PARENS_HASH_REGEX = Regex("""\s*\(([0-9a-f]{7,40})\)\s*""", RegexOption.IGNORE_CASE)
        private val DRAFT_WORKFLOW_REGEX = Regex("""(?i)\b[\w.-]*\.ya?ml\b|\.github/workflows/?[\w./-]*""")

        private val LENIENT_JSON = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        fun sanitizeReleaseNoteBullet(raw: String): String? {
            var cleaned = raw.trim()
                .removePrefix("-")
                .removePrefix("*")
                .removePrefix("•")
                .trim()
            if (cleaned.isEmpty()) return null
            cleaned = cleaned
                .replace(DRAFT_PARENS_HASH_REGEX, " ")
                .replace(DRAFT_COMMIT_HASH_REGEX, "")
                .replace(DRAFT_WORKFLOW_REGEX, "")
                .replace(Regex("""\s{2,}"""), " ")
                .trim()
                .trimEnd(':', ';')
                .trim()
            if (cleaned.length < 3) return null
            return cleaned
        }

        fun parseCopilotDraftReleaseNotes(rawContent: String): CopilotDraftReleaseNotes {
            val unfenced = rawContent.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val jsonCandidate = run {
                val start = unfenced.indexOf('{')
                val end = unfenced.lastIndexOf('}')
                if (start >= 0 && end > start) unfenced.substring(start, end + 1) else unfenced
            }
            val parsedObj = runCatching {
                LENIENT_JSON.parseToJsonElement(jsonCandidate).jsonObject
            }.getOrNull()

            if (parsedObj != null) {
                val newItems = (parsedObj["whatsNew"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(::sanitizeReleaseNoteBullet) }
                    ?.distinct()
                    ?.take(6)
                    .orEmpty()
                val fixedItems = (parsedObj["whatsFixed"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(::sanitizeReleaseNoteBullet) }
                    ?.distinct()
                    ?.take(6)
                    .orEmpty()
                if (newItems.isNotEmpty() || fixedItems.isNotEmpty()) {
                    return CopilotDraftReleaseNotes(
                        whatsNew = newItems,
                        whatsFixed = fixedItems
                    )
                }
            }

            // Fallback: classify plain bullet lines if Copilot returned prose instead of strict JSON
            val fallbackBullets = rawContent.lineSequence()
                .mapNotNull(::sanitizeReleaseNoteBullet)
                .distinct()
                .take(8)
                .toList()
            val fixed = fallbackBullets.filter {
                val l = it.lowercase(Locale.US)
                l.startsWith("fix") || l.contains("bug") || l.contains("crash") || l.contains("resolv")
            }
            val added = fallbackBullets.filterNot { it in fixed }
            return CopilotDraftReleaseNotes(
                whatsNew = added,
                whatsFixed = if (fixed.isEmpty() && added.isEmpty()) {
                    listOf("General performance and stability improvements.")
                } else {
                    fixed
                }
            )
        }
    }
}
