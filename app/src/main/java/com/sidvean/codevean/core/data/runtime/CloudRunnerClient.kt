package com.sidvean.codevean.core.data.runtime

import com.google.firebase.auth.FirebaseAuth
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.core.util.suspendRunCatching
import com.sidvean.codevean.feature.tools.AdminEndpointPingStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal object CloudRunnerClient {
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val ALLOWED_CLEARTEXT_RUNNER_HOSTS = setOf("localhost", "127.0.0.1")
    private const val EMULATOR_LOOPBACK_HOST = "10.0.2.2"
    private const val INTERACTIVE_OUTPUT_BUFFER_CAP = 256 * 1024
    private val ANSI_ESCAPE_REGEX = Regex("""\u001B\[[0-9;?]*[ -/]*[@-~]""")
    private val runnerJson = Json { ignoreUnknownKeys = true }
    private val RUNNER_BEARER_REGEX = Regex(
        """(?i)(Authorization\s*:\s*Bearer\s+|Bearer\s+)([^\s"'`,;]+)"""
    )

    fun defaultCustomRunnerHttpClient(): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

    fun isCustomThirdPartyRunnerOverride(
        configuredRunnerUrl: String,
        defaultCloudRunnerUrl: String = ExecutionRuntimeManager.DEFAULT_CLOUD_RUNNER_URL
    ): Boolean {
        val trimmed = configuredRunnerUrl.trim()
        return trimmed.isNotEmpty() && !isDefaultCloudRunnerUrl(trimmed, defaultCloudRunnerUrl)
    }

    fun isCodeveanCloudRunnerTarget(
        rawUrl: String,
        defaultCloudRunnerUrl: String = ExecutionRuntimeManager.DEFAULT_CLOUD_RUNNER_URL
    ): Boolean {
        val trimmed = rawUrl.trim()
        return trimmed.isEmpty() || isDefaultCloudRunnerUrl(trimmed, defaultCloudRunnerUrl)
    }

    fun isVeanterHealthResponse(body: String): Boolean {
        if (body.isBlank()) return false
        return runCatching {
            val obj = runnerJson.parseToJsonElement(body).jsonObject
            obj["app"]?.jsonPrimitive?.contentOrNull?.trim().equals("veanter", ignoreCase = true)
        }.getOrDefault(false)
    }

    suspend fun probeVeanterLocalRunnerHttp(
        okHttpClient: OkHttpClient,
        veanterBaseUrl: String = ExecutionRuntimeManager.VEANTER_LOCAL_RUNNER_URL,
        timeoutMs: Long = ExecutionRuntimeManager.VEANTER_LOCAL_HEALTH_TIMEOUT_MS
    ): Boolean = withContext(Dispatchers.IO) {
        val healthUrl = normalizeCustomRunnerEndpoints(veanterBaseUrl).getOrNull()?.healthUrl
            ?: return@withContext false
        val probeClient = okHttpClient.newBuilder()
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
        val request = Request.Builder()
            .url(healthUrl)
            .header("Accept", "application/json")
            .get()
            .build()
        suspendRunCatching {
            probeClient.newCall(request).execute().use { response ->
                if (response.code != 200) return@use false
                val body = response.body?.string().orEmpty()
                isVeanterHealthResponse(body)
            }
        }.getOrDefault(false)
    }

    suspend fun resolveInteractiveRunnerTargetHttp(
        okHttpClient: OkHttpClient,
        configuredRunnerUrl: String,
        defaultCloudRunnerUrl: String = ExecutionRuntimeManager.DEFAULT_CLOUD_RUNNER_URL,
        veanterBaseUrl: String = ExecutionRuntimeManager.VEANTER_LOCAL_RUNNER_URL,
        timeoutMs: Long = ExecutionRuntimeManager.VEANTER_LOCAL_HEALTH_TIMEOUT_MS,
        language: String = "",
        isSingleFile: Boolean = true,
        preferOfflineRunner: Boolean = false,
        isDeviceOnline: Boolean = true,
        isBuiltInOfflineSupported: (String) -> Boolean = { false },
        isCloudRunnerSignedIn: Boolean = true
    ): ResolvedInteractiveRunnerTarget? {
        val trimmed = configuredRunnerUrl.trim()
        if (isCustomThirdPartyRunnerOverride(trimmed, defaultCloudRunnerUrl)) {
            return ResolvedInteractiveRunnerTarget(
                baseUrl = trimmed,
                isVeanterLocal = false,
                isBuiltInOffline = false,
                backendKind = RunnerBackendKind.CUSTOM_REMOTE
            )
        }
        if (probeVeanterLocalRunnerHttp(okHttpClient, veanterBaseUrl, timeoutMs)) {
            return ResolvedInteractiveRunnerTarget(
                baseUrl = veanterBaseUrl,
                isVeanterLocal = true,
                isBuiltInOffline = false,
                backendKind = RunnerBackendKind.VEANTER_LOCAL
            )
        }
        val offlineSupported = language.isNotBlank() && isBuiltInOfflineSupported(language)
        if (offlineSupported && (!isDeviceOnline || ((preferOfflineRunner || !isCloudRunnerSignedIn) && isSingleFile))) {
            return ResolvedInteractiveRunnerTarget(
                baseUrl = "",
                isVeanterLocal = false,
                isBuiltInOffline = true,
                backendKind = RunnerBackendKind.BUILT_IN_OFFLINE
            )
        }
        if (!isCloudRunnerSignedIn) {
            return null
        }
        val cloudFallback = trimmed.ifEmpty { defaultCloudRunnerUrl.trim() }
        return cloudFallback.takeIf { it.isNotEmpty() }?.let {
            ResolvedInteractiveRunnerTarget(
                baseUrl = it,
                isVeanterLocal = false,
                isBuiltInOffline = false,
                backendKind = RunnerBackendKind.CODEVEAN_CLOUD
            )
        }
    }

    fun isDefaultCloudRunnerUrl(
        rawUrl: String,
        defaultUrl: String = ExecutionRuntimeManager.DEFAULT_CLOUD_RUNNER_URL
    ): Boolean {
        val cleanDefault = defaultUrl.trim().trimEnd('/')
        val cleanRaw = rawUrl.trim().trimEnd('/')
        if (cleanDefault.isEmpty() || cleanRaw.isEmpty()) return false
        val normalizedDefault = normalizeCustomRunnerEndpoints(cleanDefault)
            .getOrNull()?.normalizedBaseString ?: cleanDefault
        val normalizedRaw = normalizeCustomRunnerEndpoints(cleanRaw)
            .getOrNull()?.normalizedBaseString ?: cleanRaw
        return normalizedRaw.equals(normalizedDefault, ignoreCase = true)
    }

    suspend fun fetchFirebaseIdTokenOrNull(forceRefresh: Boolean = false): String? {
        val currentUser = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
            ?: return null
        return suspendRunCatching {
            suspendCancellableCoroutine<String?> { cont ->
                currentUser.getIdToken(forceRefresh).addOnCompleteListener { task ->
                    if (!cont.isActive) return@addOnCompleteListener
                    val token = if (task.isSuccessful) task.result?.token?.trim() else null
                    cont.resume(token?.takeIf { it.isNotEmpty() }) {}
                }
            }
        }.getOrNull()
    }

    @Suppress("UNUSED_PARAMETER")
    suspend fun resolveCustomRunnerAuthToken(
        rawUrl: String,
        vaultToken: String?,
        forceRefreshFirebase: Boolean,
        defaultUrl: String,
        firebaseTokenProvider: suspend (Boolean) -> String?
    ): String = vaultToken?.trim().orEmpty()

    fun isAllowedCleartextRunnerHost(
        host: String,
        allowEmulatorHost: Boolean = BuildConfig.DEBUG
    ): Boolean {
        val normalized = host.lowercase(Locale.US)
        return normalized in ALLOWED_CLEARTEXT_RUNNER_HOSTS ||
            (allowEmulatorHost && normalized == EMULATOR_LOOPBACK_HOST)
    }

    fun normalizeCustomRunnerEndpoints(
        rawUrl: String,
        allowEmulatorHost: Boolean = BuildConfig.DEBUG
    ): Result<ExecutionRuntimeManager.Companion.NormalizedRunnerEndpoints> {
        val cleaned = rawUrl.trim().trimEnd('/')
        if (cleaned.isEmpty()) {
            return Result.failure(IllegalArgumentException("Cloud runner URL is empty."))
        }
        val parsed = cleaned.toHttpUrlOrNull()
            ?: return Result.failure(
                IllegalArgumentException("Invalid Cloud runner URL. Use a valid https:// URL.")
            )

        val scheme = parsed.scheme.lowercase(Locale.US)
        val host = parsed.host.lowercase(Locale.US)
        val isAllowed = when (scheme) {
            "https" -> true
            "http" -> isAllowedCleartextRunnerHost(host, allowEmulatorHost)
            else -> false
        }
        if (!isAllowed) {
            val allowedHostsMsg = if (allowEmulatorHost) {
                "localhost, 127.0.0.1, or 10.0.2.2"
            } else {
                "localhost or 127.0.0.1"
            }
            return Result.failure(
                IllegalArgumentException(
                    "Cloud runner URL must use https:// (http:// is only allowed for $allowedHostsMsg)."
                )
            )
        }

        val segments = parsed.pathSegments.filter { it.isNotEmpty() }.toMutableList()
        if (segments.lastOrNull()?.equals("run", ignoreCase = true) == true) {
            segments.removeAt(segments.lastIndex)
        }

        val baseUrl = parsed.newBuilder()
            .encodedPath("/")
            .query(null)
            .fragment(null)
            .apply { segments.forEach { addPathSegment(it) } }
            .build()
        val runUrl = baseUrl.newBuilder().addPathSegment("run").build()
        val healthUrl = baseUrl.newBuilder().addPathSegment("health").build()
        val wsHttpUrl = baseUrl.newBuilder()
            .addPathSegment("ws")
            .addPathSegment("run")
            .build()
        val wsScheme = if (scheme == "https") "wss" else "ws"
        val wsRunUrl = wsScheme + wsHttpUrl.toString().removePrefix(baseUrl.scheme)

        return Result.success(
            ExecutionRuntimeManager.Companion.NormalizedRunnerEndpoints(
                baseUrl = baseUrl,
                runUrl = runUrl,
                healthUrl = healthUrl,
                wsRunUrl = wsRunUrl
            )
        )
    }

    fun normalizeCustomRunnerWebSocketUrl(rawUrl: String): Result<String> =
        normalizeCustomRunnerEndpoints(rawUrl).map { it.wsRunUrl }

    fun shouldFallbackToHttpRun(httpCode: Int?): Boolean =
        httpCode in setOf(404, 405, 426, 501)

    fun stripAnsiEscapes(raw: String): String =
        ANSI_ESCAPE_REGEX.replace(raw, "")
            .replace("\r\n", "\n")
            .replace("\r", "\n")

    fun formatRunnerExitMessage(
        runnerLabel: String,
        exitCode: Int,
        timedOut: Boolean = false
    ): String {
        if (timedOut || exitCode == 124) {
            return "✗ $runnerLabel timed out."
        }
        if (exitCode == 0) {
            return "✓ $runnerLabel finished (exit 0)."
        }
        val signalLabel = when (exitCode) {
            -11, 139 -> "Segmentation fault (SIGSEGV)"
            -8, 136 -> "Arithmetic error (SIGFPE)"
            -6, 134 -> "Aborted (SIGABRT)"
            -9, 137 -> "Killed (SIGKILL)"
            -15, 143 -> "Terminated (SIGTERM)"
            -2, 130 -> "Interrupted (SIGINT)"
            else -> null
        }
        return if (signalLabel != null) {
            "✗ $runnerLabel exited with code $exitCode ($signalLabel)."
        } else {
            "✗ $runnerLabel exited with code $exitCode."
        }
    }

    fun buildInteractiveStartFrameJson(
        language: String,
        code: String,
        initialStdin: String = "",
        files: Map<String, String> = emptyMap(),
        entry: String = ""
    ): String {
        val cappedFiles = RuntimeProjectDetector.applyCustomRunnerPayloadCaps(files = files, entry = entry)
        val normalizedEntry = RuntimeProjectDetector.normalizeRunnerRelativePath(entry)
        return buildJsonObject {
            put("type", "start")
            put("language", language)
            put("code", code)
            if (initialStdin.isNotEmpty()) {
                put("initialStdin", initialStdin)
            }
            if (cappedFiles.isNotEmpty()) {
                put(
                    "files",
                    buildJsonObject {
                        cappedFiles.forEach { (path, content) ->
                            put(path, content)
                        }
                    }
                )
                val resolvedEntry = normalizedEntry?.takeIf { it in cappedFiles }
                    ?: cappedFiles.keys.first()
                put("entry", resolvedEntry)
            }
        }.toString()
    }

    fun buildInteractiveStdinFrameJson(data: String): String =
        buildJsonObject {
            put("type", "stdin")
            put("data", data)
        }.toString()

    fun buildInteractiveEofFrameJson(): String =
        buildJsonObject {
            put("type", "eof")
        }.toString()

    fun buildInteractiveKillFrameJson(): String =
        buildJsonObject {
            put("type", "kill")
        }.toString()

    fun parseInteractiveServerFrame(rawText: String): InteractiveRunnerServerFrame? {
        if (rawText.isBlank()) return null
        return runCatching {
            val obj = runnerJson.parseToJsonElement(rawText).jsonObject
            when (obj["type"]?.jsonPrimitive?.contentOrNull?.lowercase(Locale.US)) {
                "status" -> {
                    val msg = obj["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (msg.isNotEmpty()) InteractiveRunnerServerFrame.Status(msg) else null
                }
                "output" -> {
                    val data = obj["data"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val stream = obj["stream"]?.jsonPrimitive?.contentOrNull?.lowercase(Locale.US)
                    InteractiveRunnerServerFrame.Output(
                        data = data,
                        isError = stream == "stderr"
                    )
                }
                "exit" -> {
                    val exitCode = obj["exitCode"]?.jsonPrimitive?.intOrNull
                        ?: obj["exit_code"]?.jsonPrimitive?.intOrNull
                        ?: 0
                    val timedOut = obj["timedOut"]?.jsonPrimitive?.booleanOrNull
                        ?: obj["timed_out"]?.jsonPrimitive?.booleanOrNull
                        ?: false
                    InteractiveRunnerServerFrame.Exit(exitCode = exitCode, timedOut = timedOut)
                }
                "error" -> {
                    val msg = obj["message"]?.jsonPrimitive?.contentOrNull?.trim()
                        ?: obj["detail"]?.jsonPrimitive?.contentOrNull?.trim()
                        ?: "Interactive cloud runner error."
                    InteractiveRunnerServerFrame.Error(msg)
                }
                else -> null
            }
        }.getOrNull()
    }

    suspend fun executeInteractiveWithVeanterAutoDetectHttp(
        okHttpClient: OkHttpClient,
        configuredRunnerUrl: String,
        language: String,
        code: String,
        initialStdin: String,
        files: Map<String, String>,
        entry: String,
        defaultCloudRunnerUrl: String,
        veanterBaseUrl: String,
        veanterTimeoutMs: Long,
        isCloudRunnerSignedIn: Boolean,
        resolvedTargetOverride: ResolvedInteractiveRunnerTarget?,
        tokenResolver: suspend (targetUrl: String, forceRefresh: Boolean) -> String,
        canRefreshFirebaseToken: (targetUrl: String) -> Boolean,
        httpFallbackExecutor: suspend (targetUrl: String) -> CustomRunnerResult,
        onRunnerBackendResolved: (isVeanterLocal: Boolean) -> Unit,
        onStatus: (String) -> Unit,
        onSessionReady: (InteractiveCloudRunnerSession) -> Unit,
        onOutput: (chunk: String, isError: Boolean) -> Unit
    ): CustomRunnerResult {
        val target = resolvedTargetOverride ?: resolveInteractiveRunnerTargetHttp(
            okHttpClient = okHttpClient,
            configuredRunnerUrl = configuredRunnerUrl,
            defaultCloudRunnerUrl = defaultCloudRunnerUrl,
            veanterBaseUrl = veanterBaseUrl,
            timeoutMs = veanterTimeoutMs,
            isCloudRunnerSignedIn = isCloudRunnerSignedIn
        ) ?: return CustomRunnerResult.Failure(
            if (!isCloudRunnerSignedIn && isCodeveanCloudRunnerTarget(configuredRunnerUrl, defaultCloudRunnerUrl)) {
                ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE
            } else {
                "No code runner is configured."
            }
        )

        if (target.isVeanterLocal) {
            onRunnerBackendResolved(true)
            var sessionOpened = false
            val localAttempt = executeCustomRunnerWebSocket(
                okHttpClient = okHttpClient,
                rawUrl = target.baseUrl,
                language = language,
                code = code,
                initialStdin = initialStdin,
                files = files,
                entry = entry,
                bearerToken = "",
                emitWakingStatus = false,
                onStatus = onStatus,
                onSessionReady = { session ->
                    sessionOpened = true
                    onSessionReady(session)
                },
                onOutput = onOutput
            )
            if (sessionOpened) {
                return when (localAttempt) {
                    is ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Finished -> localAttempt.result
                    is ExecutionRuntimeManager.Companion.InteractiveWsAttempt.FallbackToHttp ->
                        CustomRunnerResult.Failure("Veanter local session ended unexpectedly.")
                    is ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Unauthorized ->
                        CustomRunnerResult.Failure(localAttempt.message)
                }
            }
            if (localAttempt is ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Finished &&
                localAttempt.result is CustomRunnerResult.Completed
            ) {
                return localAttempt.result
            }
            if (!isCloudRunnerSignedIn && isCodeveanCloudRunnerTarget(configuredRunnerUrl, defaultCloudRunnerUrl)) {
                onRunnerBackendResolved(false)
                return CustomRunnerResult.Failure(ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE)
            }
            val cloudFallbackUrl = configuredRunnerUrl.trim().ifEmpty { defaultCloudRunnerUrl.trim() }
            if (cloudFallbackUrl.isEmpty()) {
                return when (localAttempt) {
                    is ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Finished -> localAttempt.result
                    is ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Unauthorized ->
                        CustomRunnerResult.Failure(localAttempt.message)
                    is ExecutionRuntimeManager.Companion.InteractiveWsAttempt.FallbackToHttp ->
                        CustomRunnerResult.Failure("Veanter local runner is unavailable.")
                }
            }
            onRunnerBackendResolved(false)
            return executeCloudInteractiveRunnerWebSocketWithFallback(
                okHttpClient = okHttpClient,
                targetUrl = cloudFallbackUrl,
                language = language,
                code = code,
                initialStdin = initialStdin,
                files = files,
                entry = entry,
                tokenResolver = tokenResolver,
                canRefreshFirebaseToken = canRefreshFirebaseToken,
                httpFallbackExecutor = httpFallbackExecutor,
                onStatus = onStatus,
                onSessionReady = onSessionReady,
                onOutput = onOutput
            )
        }

        if (!isCloudRunnerSignedIn &&
            !target.isBuiltInOffline &&
            (target.backendKind == RunnerBackendKind.CODEVEAN_CLOUD ||
                isCodeveanCloudRunnerTarget(target.baseUrl, defaultCloudRunnerUrl))
        ) {
            onRunnerBackendResolved(false)
            return CustomRunnerResult.Failure(ExecutionRuntimeManager.CLOUD_RUNNER_LOGIN_REQUIRED_MESSAGE)
        }

        onRunnerBackendResolved(false)
        return executeCloudInteractiveRunnerWebSocketWithFallback(
            okHttpClient = okHttpClient,
            targetUrl = target.baseUrl,
            language = language,
            code = code,
            initialStdin = initialStdin,
            files = files,
            entry = entry,
            tokenResolver = tokenResolver,
            canRefreshFirebaseToken = canRefreshFirebaseToken,
            httpFallbackExecutor = httpFallbackExecutor,
            onStatus = onStatus,
            onSessionReady = onSessionReady,
            onOutput = onOutput
        )
    }

    private suspend fun executeCloudInteractiveRunnerWebSocketWithFallback(
        okHttpClient: OkHttpClient,
        targetUrl: String,
        language: String,
        code: String,
        initialStdin: String,
        files: Map<String, String>,
        entry: String,
        tokenResolver: suspend (targetUrl: String, forceRefresh: Boolean) -> String,
        canRefreshFirebaseToken: (targetUrl: String) -> Boolean,
        httpFallbackExecutor: suspend (targetUrl: String) -> CustomRunnerResult,
        onStatus: (String) -> Unit,
        onSessionReady: (InteractiveCloudRunnerSession) -> Unit,
        onOutput: (chunk: String, isError: Boolean) -> Unit
    ): CustomRunnerResult {
        val token = tokenResolver(targetUrl, false)
        val firstAttempt = executeCustomRunnerWebSocket(
            okHttpClient = okHttpClient,
            rawUrl = targetUrl,
            language = language,
            code = code,
            initialStdin = initialStdin,
            files = files,
            entry = entry,
            bearerToken = token,
            emitWakingStatus = true,
            onStatus = onStatus,
            onSessionReady = onSessionReady,
            onOutput = onOutput
        )

        return when (firstAttempt) {
            is ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Finished -> firstAttempt.result
            is ExecutionRuntimeManager.Companion.InteractiveWsAttempt.FallbackToHttp ->
                httpFallbackExecutor(targetUrl)
            is ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Unauthorized -> {
                if (canRefreshFirebaseToken(targetUrl)) {
                    val refreshedToken = tokenResolver(targetUrl, true)
                    if (refreshedToken.isNotBlank() && refreshedToken != token) {
                        return when (
                            val retryAttempt = executeCustomRunnerWebSocket(
                                okHttpClient = okHttpClient,
                                rawUrl = targetUrl,
                                language = language,
                                code = code,
                                initialStdin = initialStdin,
                                files = files,
                                entry = entry,
                                bearerToken = refreshedToken,
                                emitWakingStatus = false,
                                onStatus = {},
                                onSessionReady = onSessionReady,
                                onOutput = onOutput
                            )
                        ) {
                            is ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Finished -> retryAttempt.result
                            is ExecutionRuntimeManager.Companion.InteractiveWsAttempt.FallbackToHttp ->
                                httpFallbackExecutor(targetUrl)
                            is ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Unauthorized ->
                                CustomRunnerResult.Failure(retryAttempt.message)
                        }
                    }
                }
                CustomRunnerResult.Failure(firstAttempt.message)
            }
        }
    }

    suspend fun executeCustomRunnerWebSocket(
        okHttpClient: OkHttpClient,
        rawUrl: String,
        language: String,
        code: String,
        initialStdin: String = "",
        files: Map<String, String> = emptyMap(),
        entry: String = "",
        bearerToken: String = "",
        emitWakingStatus: Boolean = true,
        onStatus: (String) -> Unit = {},
        onSessionReady: (InteractiveCloudRunnerSession) -> Unit = {},
        onOutput: (chunk: String, isError: Boolean) -> Unit = { _, _ -> }
    ): ExecutionRuntimeManager.Companion.InteractiveWsAttempt {
        val endpoints = normalizeCustomRunnerEndpoints(rawUrl).getOrElse { err ->
            return ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Finished(
                CustomRunnerResult.Failure(err.message ?: "Invalid Cloud Runner URL.")
            )
        }

        val normalizedLanguage = normalizeCloudRunnerLanguage(language)
            ?: return ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Finished(
                CustomRunnerResult.Failure("Unsupported Cloud Runner language: $language")
            )

        if (emitWakingStatus) {
            onStatus(ExecutionRuntimeManager.STATUS_WAKING_CLOUD_RUNNER)
        }

        val startPayload = buildInteractiveStartFrameJson(
            language = normalizedLanguage,
            code = code,
            initialStdin = initialStdin,
            files = files,
            entry = entry
        )
        val token = bearerToken.trim()
        val requestBuilder = Request.Builder().url(endpoints.wsRunUrl)
        if (token.isNotEmpty()) {
            requestBuilder.header("Authorization", "Bearer $token")
        }

        val wsClient = okHttpClient.newBuilder()
            .connectTimeout(ExecutionRuntimeManager.CUSTOM_RUNNER_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()

        return withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { cont ->
                val settled = AtomicBoolean(false)
                val opened = AtomicBoolean(false)
                val stoppedByUser = AtomicBoolean(false)
                val stdoutBuf = StringBuilder()
                val stderrBuf = StringBuilder()
                var activeWebSocket: WebSocket? = null

                fun finish(attempt: ExecutionRuntimeManager.Companion.InteractiveWsAttempt) {
                    if (settled.compareAndSet(false, true) && cont.isActive) {
                        cont.resumeWith(Result.success(attempt))
                    }
                }

                val sessionHandle = object : InteractiveCloudRunnerSession {
                    override fun sendLine(text: String): Boolean = sendRaw(text + "\n")

                    override fun sendRaw(data: String): Boolean {
                        val ws = activeWebSocket ?: return false
                        return ws.send(buildInteractiveStdinFrameJson(data))
                    }

                    override fun sendEof(): Boolean {
                        val ws = activeWebSocket ?: return false
                        return ws.send(buildInteractiveEofFrameJson())
                    }

                    override fun stop() {
                        stoppedByUser.set(true)
                        activeWebSocket?.let { ws ->
                            runCatching { ws.send(buildInteractiveKillFrameJson()) }
                            runCatching { ws.close(1000, "Stopped by user") }
                        }
                    }
                }

                val listener = object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        activeWebSocket = webSocket
                        opened.set(true)
                        webSocket.send(startPayload)
                        onSessionReady(sessionHandle)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        when (val frame = parseInteractiveServerFrame(text)) {
                            is InteractiveRunnerServerFrame.Status -> {
                                onStatus(frame.message)
                            }
                            is InteractiveRunnerServerFrame.Output -> {
                                val clean = stripAnsiEscapes(frame.data)
                                if (clean.isNotEmpty()) {
                                    val targetBuf = if (frame.isError) stderrBuf else stdoutBuf
                                    if (targetBuf.length < INTERACTIVE_OUTPUT_BUFFER_CAP) {
                                        val remaining = INTERACTIVE_OUTPUT_BUFFER_CAP - targetBuf.length
                                        targetBuf.append(clean.take(remaining))
                                    }
                                    onOutput(clean, frame.isError)
                                }
                            }
                            is InteractiveRunnerServerFrame.Exit -> {
                                runCatching { webSocket.close(1000, "Completed") }
                                finish(
                                    ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Finished(
                                        CustomRunnerResult.Completed(
                                            exitCode = frame.exitCode,
                                            stdout = stdoutBuf.toString(),
                                            stderr = stderrBuf.toString(),
                                            timedOut = frame.timedOut,
                                            streamedLive = true
                                        )
                                    )
                                )
                            }
                            is InteractiveRunnerServerFrame.Error -> {
                                runCatching { webSocket.close(1000, "Error") }
                                finish(
                                    ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Finished(
                                        CustomRunnerResult.Failure(
                                            redactRunnerSecret(frame.message, token)
                                        )
                                    )
                                )
                            }
                            null -> Unit
                        }
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        runCatching { webSocket.close(1000, null) }
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        if (settled.get()) return
                        if (stoppedByUser.get()) {
                            finish(
                                ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Finished(
                                    CustomRunnerResult.Completed(
                                        exitCode = -15,
                                        stdout = stdoutBuf.toString(),
                                        stderr = stderrBuf.toString(),
                                        streamedLive = true
                                    )
                                )
                            )
                        } else {
                            val msg = reason.trim().ifEmpty {
                                "Interactive session closed unexpectedly (code $code)."
                            }
                            finish(
                                ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Finished(
                                    CustomRunnerResult.Failure(redactRunnerSecret(msg, token))
                                )
                            )
                        }
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        if (settled.get()) return
                        val httpCode = response?.code
                        if (!opened.get()) {
                            if (shouldFallbackToHttpRun(httpCode)) {
                                finish(ExecutionRuntimeManager.Companion.InteractiveWsAttempt.FallbackToHttp)
                                return
                            }
                            if (httpCode == 401) {
                                val detail = runCatching {
                                    extractRunnerErrorDetail(response.body?.string().orEmpty())
                                }.getOrNull()
                                val msg = buildString {
                                    append("Cloud runner returned HTTP 401")
                                    if (!detail.isNullOrBlank()) {
                                        append(": ")
                                        append(detail)
                                    }
                                }
                                finish(
                                    ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Unauthorized(
                                        redactRunnerSecret(msg, token)
                                    )
                                )
                                return
                            }
                            if (httpCode != null) {
                                val detail = runCatching {
                                    extractRunnerErrorDetail(response.body?.string().orEmpty())
                                }.getOrNull()
                                val msg = buildString {
                                    append("Cloud runner returned HTTP $httpCode")
                                    if (!detail.isNullOrBlank()) {
                                        append(": ")
                                        append(detail)
                                    }
                                }
                                finish(
                                    ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Finished(
                                        CustomRunnerResult.Failure(redactRunnerSecret(msg, token))
                                    )
                                )
                                return
                            }
                        }
                        if (stoppedByUser.get()) {
                            finish(
                                ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Finished(
                                    CustomRunnerResult.Completed(
                                        exitCode = -15,
                                        stdout = stdoutBuf.toString(),
                                        stderr = stderrBuf.toString(),
                                        streamedLive = true
                                    )
                                )
                            )
                        } else {
                            finish(
                                ExecutionRuntimeManager.Companion.InteractiveWsAttempt.Finished(
                                    CustomRunnerResult.Failure(
                                        redactRunnerSecret(sanitizeRunnerNetworkError(t), token)
                                    )
                                )
                            )
                        }
                    }
                }

                val ws = wsClient.newWebSocket(requestBuilder.build(), listener)
                activeWebSocket = ws

                cont.invokeOnCancellation {
                    stoppedByUser.set(true)
                    runCatching { ws.send(buildInteractiveKillFrameJson()) }
                    runCatching { ws.cancel() }
                }
            }
        }
    }

    fun normalizeCloudRunnerLanguage(language: String): String? =
        when (language.trim().lowercase(Locale.US)) {
            "c" -> "c"
            "cpp", "c++", "cc", "cxx" -> "cpp"
            "java" -> "java"
            "javascript", "js", "node", "nodejs", "mjs", "cjs" -> "javascript"
            "python", "py" -> "python"
            else -> null
        }

    suspend fun executeCustomRunnerHttp(
        okHttpClient: OkHttpClient,
        rawUrl: String,
        language: String,
        code: String,
        stdin: String = "",
        files: Map<String, String> = emptyMap(),
        entry: String = "",
        bearerToken: String = "",
        onStatus: (String) -> Unit = {}
    ): CustomRunnerResult {
        val endpoints = normalizeCustomRunnerEndpoints(rawUrl).getOrElse { err ->
            return CustomRunnerResult.Failure(err.message ?: "Invalid Cloud Runner URL.")
        }

        val normalizedLanguage = normalizeCloudRunnerLanguage(language)
            ?: return CustomRunnerResult.Failure("Unsupported Cloud Runner language: $language")

        onStatus(ExecutionRuntimeManager.STATUS_WAKING_CLOUD_RUNNER)

        val payload = RuntimeProjectDetector.buildCustomRunnerPayloadJson(
            language = normalizedLanguage,
            code = code,
            stdin = stdin,
            files = files,
            entry = entry
        )

        val token = bearerToken.trim()
        val requestBuilder = Request.Builder()
            .url(endpoints.runUrl)
            .header("Accept", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
        if (token.isNotEmpty()) {
            requestBuilder.header("Authorization", "Bearer $token")
        }

        val callClient = okHttpClient.newBuilder()
            .readTimeout(ExecutionRuntimeManager.CUSTOM_RUNNER_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

        return suspendRunCatching {
            callClient.awaitResponse(requestBuilder.build()).use { response ->
                val bodyText = withContext(Dispatchers.IO) {
                    response.body?.string().orEmpty()
                }
                if (!response.isSuccessful) {
                    val detail = extractRunnerErrorDetail(bodyText)
                    val msg = buildString {
                        append("Cloud runner returned HTTP ${response.code}")
                        if (!detail.isNullOrBlank()) {
                            append(": ")
                            append(detail)
                        }
                    }
                    return@use CustomRunnerResult.Failure(redactRunnerSecret(msg, token))
                }
                parseCustomRunnerExecutionBody(bodyText)
            }
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            CustomRunnerResult.Failure(redactRunnerSecret(sanitizeRunnerNetworkError(err), token))
        }
    }

    suspend fun probeCustomRunnerHealthHttp(
        okHttpClient: OkHttpClient,
        rawUrl: String,
        bearerToken: String = ""
    ): Result<String> {
        val endpoints = normalizeCustomRunnerEndpoints(rawUrl).getOrElse { err ->
            return Result.failure(err)
        }

        val token = bearerToken.trim()
        val requestBuilder = Request.Builder()
            .url(endpoints.healthUrl)
            .header("Accept", "application/json")
            .get()
        if (token.isNotEmpty()) {
            requestBuilder.header("Authorization", "Bearer $token")
        }

        val callClient = okHttpClient.newBuilder()
            .readTimeout(ExecutionRuntimeManager.CUSTOM_RUNNER_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

        return suspendRunCatching {
            callClient.awaitResponse(requestBuilder.build()).use { response ->
                val bodyText = withContext(Dispatchers.IO) {
                    response.body?.string().orEmpty()
                }
                if (!response.isSuccessful) {
                    val detail = extractRunnerErrorDetail(bodyText)
                    val msg = buildString {
                        append("Health check failed (HTTP ${response.code})")
                        if (!detail.isNullOrBlank()) {
                            append(": ")
                            append(detail)
                        }
                    }
                    error(redactRunnerSecret(msg, token))
                }
                val statusHint = extractRunnerHealthStatus(bodyText)
                if (!statusHint.isNullOrBlank()) {
                    "Runner healthy ($statusHint · HTTP ${response.code})"
                } else {
                    "Runner healthy (HTTP ${response.code})"
                }
            }
        }.fold(
            onSuccess = { Result.success(it) },
            onFailure = { err ->
                if (err is CancellationException) throw err
                Result.failure(
                    IllegalStateException(
                        redactRunnerSecret(sanitizeRunnerNetworkError(err), token)
                    )
                )
            }
        )
    }

    suspend fun pingServiceHealthHttp(
        okHttpClient: OkHttpClient,
        healthUrl: String
    ): AdminEndpointPingStatus {
        val startedNs = System.nanoTime()
        return suspendRunCatching {
            val request = Request.Builder()
                .url(healthUrl.trim())
                .header("Accept", "application/json, text/plain")
                .get()
                .build()
            val pingClient = okHttpClient.newBuilder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()

            pingClient.awaitResponse(request).use { response ->
                val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
                if (response.isSuccessful) {
                    AdminEndpointPingStatus.Reachable(
                        httpCode = response.code,
                        latencyMs = elapsedMs
                    )
                } else {
                    AdminEndpointPingStatus.HttpError(
                        httpCode = response.code,
                        latencyMs = elapsedMs
                    )
                }
            }
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            val elapsedMs = ((System.nanoTime() - startedNs) / 1_000_000L).coerceAtLeast(1L)
            AdminEndpointPingStatus.Failed(
                reason = sanitizeRunnerNetworkError(err).take(40),
                latencyMs = elapsedMs
            )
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

    private fun parseCustomRunnerExecutionBody(bodyText: String): CustomRunnerResult {
        if (bodyText.isBlank()) {
            return CustomRunnerResult.Failure("Cloud runner returned an empty response.")
        }
        return runCatching {
            val obj = runnerJson.parseToJsonElement(bodyText).jsonObject
            val stdout = obj["stdout"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val stderr = obj["stderr"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val exitCode = obj["exitCode"]?.jsonPrimitive?.intOrNull
                ?: obj["exit_code"]?.jsonPrimitive?.intOrNull
                ?: 0
            CustomRunnerResult.Completed(
                exitCode = exitCode,
                stdout = stdout,
                stderr = stderr
            )
        }.getOrElse {
            CustomRunnerResult.Failure("Cloud runner returned an invalid JSON payload.")
        }
    }

    private fun extractRunnerErrorDetail(bodyText: String): String? {
        val trimmed = bodyText.trim()
        if (trimmed.isEmpty()) return null
        val parsed = runCatching {
            val obj = runnerJson.parseToJsonElement(trimmed).jsonObject
            obj["error"]?.jsonPrimitive?.contentOrNull
                ?: obj["detail"]?.jsonPrimitive?.contentOrNull
                ?: obj["message"]?.jsonPrimitive?.contentOrNull
                ?: obj["stderr"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        val candidate = (parsed ?: trimmed).replace('\n', ' ').trim()
        return candidate.take(180).takeIf { it.isNotEmpty() }
    }

    private fun extractRunnerHealthStatus(bodyText: String): String? {
        val trimmed = bodyText.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            val obj = runnerJson.parseToJsonElement(trimmed).jsonObject
            obj["status"]?.jsonPrimitive?.contentOrNull
                ?: obj["state"]?.jsonPrimitive?.contentOrNull
                ?: obj["message"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()?.trim()?.take(48)?.takeIf { it.isNotEmpty() }
    }

    fun redactBuiltInRunnerUrl(
        text: String,
        defaultUrl: String = ExecutionRuntimeManager.DEFAULT_CLOUD_RUNNER_URL
    ): String {
        val cleanDefault = defaultUrl.trim().trimEnd('/')
        if (text.isBlank() || cleanDefault.isEmpty()) return text
        var sanitized = text.replace(cleanDefault, "Codevean Cloud Runner", ignoreCase = true)
        val parsedHost = normalizeCustomRunnerEndpoints(cleanDefault)
            .getOrNull()?.baseUrl?.host
            ?: runCatching { java.net.URI(cleanDefault).host }.getOrNull()
        if (!parsedHost.isNullOrBlank()) {
            sanitized = sanitized.replace(parsedHost, "Codevean Cloud Runner", ignoreCase = true)
        }
        return sanitized
    }

    fun redactRunnerSecret(text: String, secret: String): String {
        var sanitized = redactBuiltInRunnerUrl(text)
        val trimmed = secret.trim()
        if (trimmed.isNotEmpty()) {
            sanitized = sanitized.replace(trimmed, "[REDACTED]")
        }
        return RUNNER_BEARER_REGEX.replace(sanitized) { match ->
            "${match.groupValues[1]}[REDACTED]"
        }
    }

    private fun sanitizeRunnerNetworkError(err: Throwable): String {
        val raw = redactBuiltInRunnerUrl(err.message?.trim().orEmpty())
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
                "Cloud runner request failed: ${raw.take(160)}"
            else ->
                "Cloud runner request failed."
        }
    }
}
