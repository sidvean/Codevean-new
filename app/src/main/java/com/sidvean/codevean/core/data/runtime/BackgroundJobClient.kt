package com.sidvean.codevean.core.data.runtime

import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.notifications.fetchFcmTokenOrNull
import com.sidvean.codevean.core.util.suspendRunCatching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class BackgroundJobRecord(
    @JsonNames("job_id", "id")
    val jobId: String,
    val type: String = "",
    val status: String = "queued",
    val title: String = "",
    val logs: List<String> = emptyList(),
    @JsonNames("result_summary", "summary")
    val resultSummary: String? = null,
    val error: String? = null,
    @JsonNames("created_at")
    val createdAt: String? = null,
    @JsonNames("updated_at")
    val updatedAt: String? = null
)

class BackgroundJobHttpException(
    val statusCode: Int,
    message: String
) : IllegalStateException(message)

/**
 * Cloud-agnostic HTTP client for the Custom Cloud Runner's `/jobs` background agent API.
 * Reuses [ExecutionRuntimeManager.normalizeCustomRunnerEndpoints], encrypted `custom_runner_token`,
 * a per-call 65-second read timeout derived from [okHttpClient], and automatic FCM token attachment.
 * Never logs or exposes `custom_runner_token` or FCM tokens.
 */
class BackgroundJobClient(
    private val settingsRepository: SettingsRepository,
    private val secretVault: SecretVault,
    private val okHttpClient: OkHttpClient = ExecutionRuntimeManager.defaultCustomRunnerHttpClient(),
    private val fcmTokenProvider: suspend () -> String? = { fetchFcmTokenOrNull() },
    private val isSignedInProvider: () -> Boolean = {
        runCatching { com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null }.getOrDefault(false)
    }
) {

    suspend fun getConfiguredRunnerUrl(): String =
        settingsRepository.settingsFlow.first().customRunnerUrl.trim().trimEnd('/')

    private fun ensureCloudRunnerAccess(rawUrl: String): Result<Unit> {
        return if (ExecutionRuntimeManager.isCodeveanCloudRunnerTarget(rawUrl) && !isSignedInProvider()) {
            Result.failure(IllegalStateException(ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE))
        } else {
            Result.success(Unit)
        }
    }

    suspend fun dispatchJob(
        type: String,
        title: String,
        payloadJson: String
    ): Result<BackgroundJobRecord> {
        val rawUrl = getConfiguredRunnerUrl()
        ensureCloudRunnerAccess(rawUrl).onFailure { return Result.failure(it) }
        val bearerToken = ExecutionRuntimeManager.resolveCustomRunnerAuthToken(
            rawUrl = rawUrl,
            vaultToken = secretVault.getCustomRunnerToken()
        )
        val fcmToken = fcmTokenProvider()?.trim()?.takeIf { it.isNotEmpty() }
        return dispatchJobHttp(
            okHttpClient = okHttpClient,
            rawUrl = rawUrl,
            type = type,
            title = title,
            payloadJson = payloadJson,
            fcmToken = fcmToken,
            bearerToken = bearerToken
        )
    }

    suspend fun listJobs(): Result<List<BackgroundJobRecord>> {
        val rawUrl = getConfiguredRunnerUrl()
        ensureCloudRunnerAccess(rawUrl).onFailure { return Result.failure(it) }
        val bearerToken = ExecutionRuntimeManager.resolveCustomRunnerAuthToken(
            rawUrl = rawUrl,
            vaultToken = secretVault.getCustomRunnerToken()
        )
        return listJobsHttp(
            okHttpClient = okHttpClient,
            rawUrl = rawUrl,
            bearerToken = bearerToken
        )
    }

    suspend fun getJob(jobId: String): Result<BackgroundJobRecord> {
        val rawUrl = getConfiguredRunnerUrl()
        ensureCloudRunnerAccess(rawUrl).onFailure { return Result.failure(it) }
        val bearerToken = ExecutionRuntimeManager.resolveCustomRunnerAuthToken(
            rawUrl = rawUrl,
            vaultToken = secretVault.getCustomRunnerToken()
        )
        return getJobHttp(
            okHttpClient = okHttpClient,
            rawUrl = rawUrl,
            jobId = jobId,
            bearerToken = bearerToken
        )
    }

    suspend fun respondToJobApproval(
        jobId: String,
        approved: Boolean
    ): Result<BackgroundJobRecord> {
        val rawUrl = getConfiguredRunnerUrl()
        ensureCloudRunnerAccess(rawUrl).onFailure { return Result.failure(it) }
        val bearerToken = ExecutionRuntimeManager.resolveCustomRunnerAuthToken(
            rawUrl = rawUrl,
            vaultToken = secretVault.getCustomRunnerToken()
        )
        return respondToJobApprovalHttp(
            okHttpClient = okHttpClient,
            rawUrl = rawUrl,
            jobId = jobId,
            approved = approved,
            bearerToken = bearerToken
        )
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
        }

        internal suspend fun dispatchJobHttp(
            okHttpClient: OkHttpClient,
            rawUrl: String,
            type: String,
            title: String,
            payloadJson: String,
            fcmToken: String? = null,
            bearerToken: String = ""
        ): Result<BackgroundJobRecord> {
            val cleanType = type.trim()
            val cleanTitle = title.trim()
            if (cleanType.isEmpty()) {
                return Result.failure(IllegalArgumentException("Background job type is required."))
            }
            if (cleanTitle.isEmpty()) {
                return Result.failure(IllegalArgumentException("Background job title is required."))
            }
            val endpoints = ExecutionRuntimeManager.normalizeCustomRunnerEndpoints(rawUrl).getOrElse {
                return Result.failure(
                    IllegalStateException(
                        "Configure a valid Cloud Code Runner URL in Tools -> App settings first."
                    )
                )
            }

            val jobsUrl = endpoints.baseUrl.newBuilder()
                .addPathSegment("jobs")
                .build()

            val payloadElement: JsonElement = parsePayloadElement(payloadJson)
            val requestJson = buildJsonObject {
                put("type", cleanType)
                put("title", cleanTitle)
                put("payload", payloadElement)
                val cleanFcm = fcmToken?.trim().orEmpty()
                if (cleanFcm.isNotEmpty()) {
                    put("fcmToken", cleanFcm)
                }
            }.toString()

            val requestBuilder = Request.Builder()
                .url(jobsUrl)
                .header("Accept", "application/json")
                .post(requestJson.toRequestBody(JSON_MEDIA_TYPE))
            val cleanBearer = bearerToken.trim()
            if (cleanBearer.isNotEmpty()) {
                requestBuilder.header("Authorization", "Bearer $cleanBearer")
            }

            return executeJsonRequest(
                okHttpClient = okHttpClient,
                request = requestBuilder.build(),
                secretsToRedact = listOfNotNull(
                    cleanBearer.takeIf { it.isNotEmpty() },
                    fcmToken?.trim()?.takeIf { it.isNotEmpty() }
                ),
                parser = ::parseJobRecord
            )
        }

        internal suspend fun listJobsHttp(
            okHttpClient: OkHttpClient,
            rawUrl: String,
            bearerToken: String = ""
        ): Result<List<BackgroundJobRecord>> {
            val endpoints = ExecutionRuntimeManager.normalizeCustomRunnerEndpoints(rawUrl).getOrElse {
                return Result.failure(
                    IllegalStateException(
                        "Configure a valid Cloud Code Runner URL in Tools -> App settings first."
                    )
                )
            }

            val jobsUrl = endpoints.baseUrl.newBuilder()
                .addPathSegment("jobs")
                .build()

            val requestBuilder = Request.Builder()
                .url(jobsUrl)
                .header("Accept", "application/json")
                .get()
            val cleanBearer = bearerToken.trim()
            if (cleanBearer.isNotEmpty()) {
                requestBuilder.header("Authorization", "Bearer $cleanBearer")
            }

            return executeJsonRequest(
                okHttpClient = okHttpClient,
                request = requestBuilder.build(),
                secretsToRedact = listOfNotNull(cleanBearer.takeIf { it.isNotEmpty() }),
                parser = ::parseJobList
            )
        }

        internal suspend fun getJobHttp(
            okHttpClient: OkHttpClient,
            rawUrl: String,
            jobId: String,
            bearerToken: String = ""
        ): Result<BackgroundJobRecord> {
            val cleanJobId = jobId.trim()
            if (cleanJobId.isEmpty()) {
                return Result.failure(IllegalArgumentException("Background job ID is required."))
            }
            val endpoints = ExecutionRuntimeManager.normalizeCustomRunnerEndpoints(rawUrl).getOrElse {
                return Result.failure(
                    IllegalStateException(
                        "Configure a valid Cloud Code Runner URL in Tools -> App settings first."
                    )
                )
            }

            val jobUrl = endpoints.baseUrl.newBuilder()
                .addPathSegment("jobs")
                .addPathSegment(cleanJobId)
                .build()

            val requestBuilder = Request.Builder()
                .url(jobUrl)
                .header("Accept", "application/json")
                .get()
            val cleanBearer = bearerToken.trim()
            if (cleanBearer.isNotEmpty()) {
                requestBuilder.header("Authorization", "Bearer $cleanBearer")
            }

            return executeJsonRequest(
                okHttpClient = okHttpClient,
                request = requestBuilder.build(),
                secretsToRedact = listOfNotNull(cleanBearer.takeIf { it.isNotEmpty() }),
                parser = ::parseJobRecord
            )
        }

        internal suspend fun respondToJobApprovalHttp(
            okHttpClient: OkHttpClient,
            rawUrl: String,
            jobId: String,
            approved: Boolean,
            bearerToken: String = ""
        ): Result<BackgroundJobRecord> {
            val cleanJobId = jobId.trim()
            if (cleanJobId.isEmpty()) {
                return Result.failure(IllegalArgumentException("Background job ID is required."))
            }
            val endpoints = ExecutionRuntimeManager.normalizeCustomRunnerEndpoints(rawUrl).getOrElse {
                return Result.failure(
                    IllegalStateException(
                        "Configure a valid Cloud Code Runner URL in Tools -> App settings first."
                    )
                )
            }

            val approveUrl = endpoints.baseUrl.newBuilder()
                .addPathSegment("jobs")
                .addPathSegment(cleanJobId)
                .addPathSegment("approve")
                .build()

            val bodyJson = buildJsonObject {
                put("approved", approved)
            }.toString()

            val requestBuilder = Request.Builder()
                .url(approveUrl)
                .header("Accept", "application/json")
                .post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
            val cleanBearer = bearerToken.trim()
            if (cleanBearer.isNotEmpty()) {
                requestBuilder.header("Authorization", "Bearer $cleanBearer")
            }

            return executeJsonRequest(
                okHttpClient = okHttpClient,
                request = requestBuilder.build(),
                secretsToRedact = listOfNotNull(cleanBearer.takeIf { it.isNotEmpty() }),
                parser = ::parseJobRecord
            )
        }

        private suspend fun <T> executeJsonRequest(
            okHttpClient: OkHttpClient,
            request: Request,
            secretsToRedact: List<String>,
            parser: (String) -> T
        ): Result<T> {
            val callClient = okHttpClient.newBuilder()
                .readTimeout(
                    ExecutionRuntimeManager.CUSTOM_RUNNER_READ_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS
                )
                .build()

            return suspendRunCatching {
                callClient.awaitResponse(request).use { response ->
                    val bodyText = withContext(Dispatchers.IO) {
                        response.body?.string().orEmpty()
                    }
                    if (!response.isSuccessful) {
                        val detail = extractErrorDetail(bodyText)
                        val msg = buildString {
                            append("Background job runner returned HTTP ${response.code}")
                            if (!detail.isNullOrBlank()) {
                                append(": ")
                                append(detail)
                            }
                        }
                        throw BackgroundJobHttpException(
                            statusCode = response.code,
                            message = redactSecrets(msg, secretsToRedact)
                        )
                    }
                    parser(bodyText)
                }
            }.fold(
                onSuccess = { Result.success(it) },
                onFailure = { err ->
                    val safeMsg = redactSecrets(sanitizeNetworkError(err), secretsToRedact)
                    val failureErr: Throwable = if (err is BackgroundJobHttpException) {
                        BackgroundJobHttpException(err.statusCode, safeMsg)
                    } else {
                        IllegalStateException(safeMsg)
                    }
                    Result.failure(failureErr)
                }
            )
        }

        internal fun parsePayloadElement(payloadJson: String): JsonElement {
            val trimmed = payloadJson.trim()
            if (trimmed.isEmpty()) return buildJsonObject {}
            return runCatching {
                json.parseToJsonElement(trimmed)
            }.getOrElse {
                JsonPrimitive(trimmed)
            }
        }

        internal fun parseJobRecord(bodyText: String): BackgroundJobRecord {
            val trimmed = bodyText.trim()
            if (trimmed.isEmpty()) {
                error("Cloud runner returned an empty job response.")
            }
            val root = json.parseToJsonElement(trimmed)
            val target = when (root) {
                is JsonObject -> {
                    val jobEl = root["job"]
                    when {
                        jobEl is JsonObject -> jobEl
                        jobEl is JsonNull -> error("Cloud runner returned a null job payload.")
                        jobEl != null -> error("Cloud runner returned an unexpected job payload.")
                        else -> root
                    }
                }
                else -> error("Cloud runner returned an unexpected job payload.")
            }
            return json.decodeFromJsonElement<BackgroundJobRecord>(target)
        }

        internal fun parseJobList(bodyText: String): List<BackgroundJobRecord> {
            val trimmed = bodyText.trim()
            if (trimmed.isEmpty()) return emptyList()
            val root = json.parseToJsonElement(trimmed)
            val array = when (root) {
                is JsonArray -> root
                is JsonObject -> {
                    val jobsEl = root["jobs"]
                    val itemsEl = root["items"]
                    when {
                        jobsEl is JsonArray -> jobsEl
                        itemsEl is JsonArray -> itemsEl
                        jobsEl is JsonNull || itemsEl is JsonNull -> return emptyList()
                        else -> error("Cloud runner jobs response is missing a jobs array.")
                    }
                }
                else -> error("Cloud runner returned an unexpected jobs list payload.")
            }
            return array.mapNotNull { element ->
                if (element is JsonObject) {
                    json.decodeFromJsonElement<BackgroundJobRecord>(element)
                } else {
                    null
                }
            }
        }

        private fun extractErrorDetail(bodyText: String): String? {
            val trimmed = bodyText.trim()
            if (trimmed.isEmpty()) return null
            val parsed = runCatching {
                val obj = json.parseToJsonElement(trimmed) as? JsonObject ?: return@runCatching null
                obj["error"]?.jsonPrimitive?.contentOrNull
                    ?: obj["detail"]?.jsonPrimitive?.contentOrNull
                    ?: obj["message"]?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            return (parsed ?: trimmed)
                .replace('\n', ' ')
                .trim()
                .take(180)
                .takeIf { it.isNotEmpty() }
        }

        private fun sanitizeNetworkError(err: Throwable): String {
            val raw = err.message?.trim().orEmpty()
            return when {
                err is java.net.SocketTimeoutException ->
                    "Cloud runner timed out after ${ExecutionRuntimeManager.CUSTOM_RUNNER_READ_TIMEOUT_SECONDS}s while waking up."
                err is java.net.UnknownHostException ->
                    "Could not resolve cloud runner host. Check the URL and internet connection."
                err is java.net.ConnectException ->
                    "Could not connect to cloud runner endpoint."
                err is IllegalStateException && raw.isNotEmpty() ->
                    raw.take(200)
                raw.isNotEmpty() ->
                    "Background job request failed: ${raw.take(160)}"
                else ->
                    "Background job request failed."
            }
        }

        private val BEARER_TOKEN_REGEX = Regex(
            """(?i)(Authorization\s*:\s*Bearer\s+|Bearer\s+)([^\s"'`,;]+)"""
        )
        private val KEY_VALUE_SECRET_REGEX = Regex(
            """(?i)\b(token|access_token|api_key|apikey|secret|password)\s*([=:])\s*([^\s&"'`,;]+)"""
        )

        internal fun redactSecrets(text: String, secrets: List<String>): String {
            var sanitized = ExecutionRuntimeManager.redactBuiltInRunnerUrl(text)
            secrets.forEach { secret ->
                if (secret.isNotBlank()) {
                    sanitized = sanitized.replace(secret, "[REDACTED]")
                }
            }
            sanitized = BEARER_TOKEN_REGEX.replace(sanitized) { match ->
                "${match.groupValues[1]}[REDACTED]"
            }
            return KEY_VALUE_SECRET_REGEX.replace(sanitized) { match ->
                "${match.groupValues[1]}${match.groupValues[2]}[REDACTED]"
            }
        }

        private suspend fun OkHttpClient.awaitResponse(request: Request): Response =
            withContext(Dispatchers.IO) {
                suspendCancellableCoroutine { cont ->
                    val call = newCall(request)
                    cont.invokeOnCancellation { call.cancel() }
                    call.enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            if (cont.isActive) {
                                cont.resumeWith(Result.failure(e))
                            }
                        }

                        override fun onResponse(call: Call, response: Response) {
                            if (cont.isActive) {
                                cont.resumeWith(Result.success(response))
                            } else {
                                response.close()
                            }
                        }
                    })
                }
            }
    }
}
