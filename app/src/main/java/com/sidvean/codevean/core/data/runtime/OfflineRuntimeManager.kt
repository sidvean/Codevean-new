package com.sidvean.codevean.core.data.runtime

import android.content.Context
import android.os.Build
import com.sidvean.codevean.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/**
 * Built-in, zero-setup Offline C (TinyCC + Turbo C conio.h) and Offline Python (embedded CPython)
 * execution engine running directly from `applicationInfo.nativeLibraryDir`.
 *
 * Requires `packaging { jniLibs { useLegacyPackaging = true } }` so Android extracts
 * `libtcc_cli.so`, `libpython3_cli.so`, and `libpython3.so` with execute permissions on Android 7–16.
 */
class OfflineRuntimeManager internal constructor(
    private val nativeLibDir: File,
    private val filesDir: File,
    private val openAsset: (String) -> InputStream?,
    private val runtimeVersionTag: String = "${BuildConfig.VERSION_CODE}_${BuildConfig.VERSION_NAME}",
    private val primaryAbiProvider: () -> String = {
        runCatching { Build.SUPPORTED_ABIS?.firstOrNull().orEmpty() }.getOrDefault("")
    }
) {
    constructor(context: Context) : this(
        nativeLibDir = File(context.applicationContext.applicationInfo.nativeLibraryDir.orEmpty()),
        filesDir = context.applicationContext.filesDir,
        openAsset = { assetName ->
            runCatching { context.applicationContext.assets.open(assetName) }.getOrNull()
        }
    )

    private val cPrepareLock = Any()
    private val pythonPrepareLock = Any()

    val tccExecutable: File
        get() = File(nativeLibDir, TINYCC_BINARY_NAME)

    val pythonExecutable: File
        get() = File(nativeLibDir, PYTHON_BINARY_NAME)

    val offlineCDir: File
        get() = File(filesDir, OFFLINE_C_DIR_NAME)

    val offlineCCompatDir: File
        get() = File(offlineCDir, "compat")

    val offlineCIncludeDir: File
        get() = File(offlineCDir, "include")

    val offlineCLibDir: File
        get() = File(offlineCDir, "lib")

    val offlinePythonDir: File
        get() = File(filesDir, OFFLINE_PYTHON_DIR_NAME)

    fun isOfflineCAvailable(): Boolean {
        val bin = tccExecutable
        return bin.isFile && bin.canExecute()
    }

    fun isOfflinePythonAvailable(): Boolean {
        val bin = pythonExecutable
        return bin.isFile && bin.canExecute()
    }

    fun supportsLanguage(language: String): Boolean = when (normalizeLanguage(language)) {
        "c" -> isOfflineCAvailable()
        "python" -> isOfflinePythonAvailable()
        else -> false
    }

    /**
     * Extracts `assets/offline_c_runtime.tar.gz` (if present) into `filesDir/offline_c/` on first
     * run and ALWAYS writes the built-in Turbo C compatibility header `filesDir/offline_c/compat/conio.h`.
     */
    fun ensureCRuntimePrepared(): File = synchronized(cPrepareLock) {
        offlineCDir.mkdirs()
        offlineCCompatDir.mkdirs()

        val markerFile = File(offlineCDir, "$MARKER_PREFIX$runtimeVersionTag")
        val hasStdioHeader = File(offlineCIncludeDir, "stdio.h").isFile
        if (!markerFile.isFile || !hasStdioHeader) {
            runCatching { markerFile.delete() }
            val assetStream = openAsset(OFFLINE_C_ASSET_NAME)
            if (assetStream != null) {
                runCatching { offlineCIncludeDir.deleteRecursively() }
                runCatching { offlineCLibDir.deleteRecursively() }
                offlineCIncludeDir.mkdirs()
                offlineCLibDir.mkdirs()
                assetStream.use { raw ->
                    extractTarGzSafely(raw, offlineCDir)
                }
            } else if (!hasStdioHeader) {
                runCatching { offlineCIncludeDir.deleteRecursively() }
                runCatching { offlineCLibDir.deleteRecursively() }
                offlineCIncludeDir.mkdirs()
                offlineCLibDir.mkdirs()
            }
            if (File(offlineCIncludeDir, "stdio.h").isFile) {
                writeMarkerFile(offlineCDir, markerFile)
            }
        } else {
            offlineCIncludeDir.mkdirs()
            offlineCLibDir.mkdirs()
        }

        // Ensure TinyCC can also resolve libtcc1.a directly inside its -B root (offline_c/)
        val abi = resolveEffectiveAbi()
        val abiLibTcc = abi.takeIf { it.isNotEmpty() }?.let { File(offlineCLibDir, "$it/libtcc1.a") }
        val fallbackLibTcc = File(offlineCLibDir, "libtcc1.a")
        val sourceLibTcc = when {
            abiLibTcc != null && abiLibTcc.isFile -> abiLibTcc
            fallbackLibTcc.isFile -> fallbackLibTcc
            else -> null
        }
        val rootLibTcc = File(offlineCDir, "libtcc1.a")
        if (sourceLibTcc != null && (!rootLibTcc.isFile || rootLibTcc.length() != sourceLibTcc.length())) {
            runCatching { sourceLibTcc.copyTo(rootLibTcc, overwrite = true) }
        }

        // Always write/refresh built-in Turbo C conio.h compatibility header
        val conioHeader = File(offlineCCompatDir, "conio.h")
        val existing = runCatching { conioHeader.readText(StandardCharsets.UTF_8) }.getOrNull()
        if (existing != TURBO_C_CONIO_H) {
            conioHeader.writeText(TURBO_C_CONIO_H, StandardCharsets.UTF_8)
        }

        // Always write/refresh unbuffered stdio init companion unit so interactive printf()+scanf()
        // prompts flush immediately over pipes without buffering delays or modifying user line numbers.
        val stdioInitFile = File(offlineCCompatDir, STDIO_INIT_C_NAME)
        val existingInit = runCatching { stdioInitFile.readText(StandardCharsets.UTF_8) }.getOrNull()
        if (existingInit != CODEVEAN_STDIO_INIT_C) {
            stdioInitFile.writeText(CODEVEAN_STDIO_INIT_C, StandardCharsets.UTF_8)
        }
        offlineCDir
    }

    /**
     * Extracts `assets/offline_python_stdlib.zip` (if present) into `filesDir/offline_python/` on first run.
     */
    fun ensurePythonRuntimePrepared(): File = synchronized(pythonPrepareLock) {
        offlinePythonDir.mkdirs()
        val markerFile = File(offlinePythonDir, "$MARKER_PREFIX$runtimeVersionTag")
        if (!markerFile.isFile) {
            openAsset(OFFLINE_PYTHON_ASSET_NAME)?.use { raw ->
                extractZipSafely(raw, offlinePythonDir)
                writeMarkerFile(offlinePythonDir, markerFile)
            }
        }
        offlinePythonDir
    }

    /**
     * Runs C or Python 100% offline with streaming stdout/stderr, live interactive stdin support,
     * a 30s safety timeout, and immediate `Process.destroyForcibly()` on Stop or cancellation.
     */
    suspend fun executeInteractive(
        language: String,
        code: String,
        initialStdin: String = "",
        files: Map<String, String> = emptyMap(),
        entry: String = "",
        workspaceDir: File? = null,
        timeoutMs: Long = DEFAULT_EXECUTION_TIMEOUT_MS,
        closeStdinAfterInitial: Boolean = false,
        onStatus: (String) -> Unit = {},
        onSessionReady: (InteractiveCloudRunnerSession) -> Unit = {},
        onOutput: (chunk: String, isError: Boolean) -> Unit = { _, _ -> }
    ): CustomRunnerResult = withContext(Dispatchers.IO) {
        val normalizedLang = normalizeLanguage(language)
            ?: return@withContext CustomRunnerResult.Failure("Offline runner does not support language: $language")

        when (normalizedLang) {
            "c" -> {
                if (!isOfflineCAvailable()) {
                    return@withContext CustomRunnerResult.Failure(
                        "Built-in Offline C runtime is not present in this build."
                    )
                }
                ensureCRuntimePrepared()
                if (!File(offlineCIncludeDir, "stdio.h").isFile) {
                    return@withContext CustomRunnerResult.Failure(
                        "Offline C headers (stdio.h) are not bundled in this build."
                    )
                }
            }
            "python" -> {
                if (!isOfflinePythonAvailable()) {
                    return@withContext CustomRunnerResult.Failure(
                        "Built-in Offline Python runtime is not present in this build."
                    )
                }
                ensurePythonRuntimePrepared()
            }
        }

        val runsRoot = File(filesDir, OFFLINE_RUNS_DIR_NAME).apply { mkdirs() }
        val tempRunDir = File(runsRoot, "run_${UUID.randomUUID().toString().take(12)}").apply { mkdirs() }
        val tmpSubDir = File(tempRunDir, ".tmp").apply { mkdirs() }

        try {
            val staged = stageExecutionFiles(
                language = normalizedLang,
                code = code,
                files = files,
                entry = entry,
                tempRunDir = tempRunDir
            )
            // Always run inside the real writable workspaceDir when available so C file functions
            // (fopen, fprintf, fread, fwrite, remove, rename) read existing project files and persist
            // newly created files instead of writing into a temp directory that gets deleted on exit.
            val effectiveWorkDir = when {
                workspaceDir != null && workspaceDir.isDirectory -> workspaceDir
                else -> tempRunDir
            }

            val processBuilder = when (normalizedLang) {
                "c" -> buildCProcessBuilder(
                    sourceFile = staged.entryFile,
                    extraCFiles = staged.extraCFiles,
                    workingDir = effectiveWorkDir,
                    tempDir = tmpSubDir,
                    stagedDir = tempRunDir
                )
                "python" -> buildPythonProcessBuilder(
                    sourceFile = staged.entryFile,
                    workingDir = effectiveWorkDir,
                    tempDir = tmpSubDir,
                    stagedDir = tempRunDir
                )
                else -> return@withContext CustomRunnerResult.Failure("Unsupported offline language: $language")
            }

            runProcessInteractive(
                processBuilder = processBuilder,
                initialStdin = initialStdin,
                timeoutMs = timeoutMs,
                closeStdinAfterInitial = closeStdinAfterInitial,
                onStatus = onStatus,
                onSessionReady = onSessionReady,
                onOutput = onOutput
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Throwable) {
            CustomRunnerResult.Failure(
                "Offline runtime failed: ${err.message ?: err.javaClass.simpleName}"
            )
        } finally {
            runCatching { tempRunDir.deleteRecursively() }
        }
    }

    /**
     * Batch (non-interactive) execution wrapper that closes stdin after [stdin] so programs reading
     * until EOF complete cleanly without waiting for interactive user input.
     */
    suspend fun executeBatch(
        language: String,
        code: String,
        stdin: String = "",
        files: Map<String, String> = emptyMap(),
        entry: String = "",
        workspaceDir: File? = null,
        timeoutMs: Long = DEFAULT_EXECUTION_TIMEOUT_MS,
        onStatus: (String) -> Unit = {}
    ): CustomRunnerResult = executeInteractive(
        language = language,
        code = code,
        initialStdin = stdin,
        files = files,
        entry = entry,
        workspaceDir = workspaceDir,
        timeoutMs = timeoutMs,
        closeStdinAfterInitial = true,
        onStatus = onStatus
    )

    private fun resolveEffectiveAbi(): String {
        return when (nativeLibDir.name.lowercase(Locale.US)) {
            "arm64", "arm64-v8a" -> "arm64-v8a"
            "arm", "armeabi-v7a" -> "armeabi-v7a"
            else -> primaryAbiProvider().trim()
        }
    }

    internal fun buildCProcessBuilder(
        sourceFile: File,
        extraCFiles: List<File> = emptyList(),
        workingDir: File = sourceFile.parentFile ?: filesDir,
        tempDir: File = filesDir,
        stagedDir: File? = null
    ): ProcessBuilder {
        val abi = resolveEffectiveAbi()
        val abiIncludeDir = abi.takeIf { it.isNotEmpty() }?.let { File(offlineCIncludeDir, it) }
        val abiLibDir = abi.takeIf { it.isNotEmpty() }?.let { File(offlineCLibDir, it) }
        val systemLibDir = if (abi.contains("64")) "/system/lib64" else "/system/lib"
        val stdioInitFile = File(offlineCCompatDir, STDIO_INIT_C_NAME)

        val command = buildList {
            add(tccExecutable.absolutePath)
            // Point TinyCC at our Android offline_c root instead of /usr/local/lib/tcc
            add("-B${offlineCDir.absolutePath}")
            // Match Android NDK API 24 Bionic macros so <stdio.h>, <stdlib.h>, <math.h>, etc. parse cleanly
            add("-D__ANDROID__")
            add("-D__ANDROID_API__=24")
            add("-U_FORTIFY_SOURCE")
            add("-D_FORTIFY_SOURCE=0")
            add("-D_Nonnull=")
            add("-D_Nullable=")
            add("-D_Null_unspecified=")
            add("-I${offlineCCompatDir.absolutePath}")
            add("-I${offlineCIncludeDir.absolutePath}")
            add("-isystem")
            add(offlineCIncludeDir.absolutePath)
            if (abiIncludeDir != null && abiIncludeDir.isDirectory) {
                add("-I${abiIncludeDir.absolutePath}")
                add("-isystem")
                add(abiIncludeDir.absolutePath)
            }
            if (stagedDir != null && stagedDir.isDirectory && stagedDir.canonicalPath != workingDir.canonicalPath) {
                add("-I${stagedDir.absolutePath}")
            }
            if (workingDir.isDirectory) {
                add("-I${workingDir.absolutePath}")
            }
            if (abiLibDir != null && abiLibDir.isDirectory) {
                add("-L${abiLibDir.absolutePath}")
            }
            add("-L${offlineCLibDir.absolutePath}")
            add("-L$systemLibDir")
            add("-lm")
            // All compiler/linker flags and extra translation units must precede `-run <entry>` in TinyCC
            if (stdioInitFile.isFile) {
                add(stdioInitFile.absolutePath)
            }
            extraCFiles.forEach { add(it.absolutePath) }
            add("-run")
            add(sourceFile.absolutePath)
        }

        return ProcessBuilder(command).apply {
            directory(workingDir)
            val env = environment()
            val existingLd = env["LD_LIBRARY_PATH"].orEmpty()
            env["LD_LIBRARY_PATH"] = prependLibraryPath(nativeLibDir.absolutePath, existingLd)
            env["TMPDIR"] = tempDir.absolutePath
            env["HOME"] = workingDir.absolutePath
        }
    }

    internal fun buildPythonProcessBuilder(
        sourceFile: File,
        workingDir: File = sourceFile.parentFile ?: filesDir,
        tempDir: File = filesDir,
        stagedDir: File? = null
    ): ProcessBuilder {
        val command = listOf(
            pythonExecutable.absolutePath,
            "-u",
            sourceFile.absolutePath
        )
        return ProcessBuilder(command).apply {
            directory(workingDir)
            val env = environment()
            val existingLd = env["LD_LIBRARY_PATH"].orEmpty()
            env["LD_LIBRARY_PATH"] = prependLibraryPath(nativeLibDir.absolutePath, existingLd)
            env["PYTHONHOME"] = offlinePythonDir.absolutePath
            env["PYTHONPATH"] = buildPythonPath(offlinePythonDir, workingDir, stagedDir)
            env["PYTHONUNBUFFERED"] = "1"
            env["PYTHONIOENCODING"] = "utf-8"
            env["PYTHONDONTWRITEBYTECODE"] = "1"
            env["TMPDIR"] = tempDir.absolutePath
            env["HOME"] = workingDir.absolutePath
        }
    }

    private data class StagedFiles(
        val entryFile: File,
        val extraCFiles: List<File>
    )

    private fun stageExecutionFiles(
        language: String,
        code: String,
        files: Map<String, String>,
        entry: String,
        tempRunDir: File
    ): StagedFiles {
        val defaultEntry = if (language == "c") "main.c" else "main.py"
        val normalizedEntry = ExecutionRuntimeManager.normalizeRunnerRelativePath(entry)
            ?: defaultEntry

        if (files.isEmpty()) {
            val finalCode = if (language == "c") normalizeTurboCMainIfNeeded(code) else code
            val target = resolveSafeChildFile(tempRunDir, normalizedEntry) ?: File(tempRunDir, defaultEntry)
            target.parentFile?.mkdirs()
            target.writeText(finalCode, StandardCharsets.UTF_8)
            return StagedFiles(entryFile = target, extraCFiles = emptyList())
        }

        var entryFile: File? = null
        val extraCFiles = mutableListOf<File>()
        val canonicalEntryKey = normalizedEntry.takeIf { it in files } ?: files.keys.first()

        files.forEach { (rawRel, rawContent) ->
            val safeRel = ExecutionRuntimeManager.normalizeRunnerRelativePath(rawRel) ?: return@forEach
            val dest = resolveSafeChildFile(tempRunDir, safeRel) ?: return@forEach
            dest.parentFile?.mkdirs()
            val isEntry = safeRel == canonicalEntryKey
            val contentToWrite = if (language == "c" && isEntry) {
                normalizeTurboCMainIfNeeded(rawContent)
            } else {
                rawContent
            }
            dest.writeText(contentToWrite, StandardCharsets.UTF_8)
            if (isEntry) {
                entryFile = dest
            } else if (language == "c" && safeRel.endsWith(".c", ignoreCase = true)) {
                extraCFiles += dest
            }
        }

        val resolvedEntry = entryFile ?: run {
            val fallback = File(tempRunDir, defaultEntry)
            val contentToWrite = if (language == "c") normalizeTurboCMainIfNeeded(code) else code
            fallback.writeText(contentToWrite, StandardCharsets.UTF_8)
            fallback
        }
        return StagedFiles(entryFile = resolvedEntry, extraCFiles = extraCFiles)
    }

    private suspend fun runProcessInteractive(
        processBuilder: ProcessBuilder,
        initialStdin: String,
        timeoutMs: Long,
        closeStdinAfterInitial: Boolean,
        onStatus: (String) -> Unit,
        onSessionReady: (InteractiveCloudRunnerSession) -> Unit,
        onOutput: (chunk: String, isError: Boolean) -> Unit
    ): CustomRunnerResult = coroutineScope {
        val process = try {
            processBuilder.start()
        } catch (err: IOException) {
            return@coroutineScope CustomRunnerResult.Failure(
                "Could not launch offline runtime: ${err.message ?: "exec failed"}"
            )
        }

        val stoppedByUser = AtomicBoolean(false)
        val timedOut = AtomicBoolean(false)
        val killedForOutputFlood = AtomicBoolean(false)
        val outputStreamsDone = AtomicBoolean(false)
        val stdinLock = Any()
        val outputLock = Any()
        val stdoutBuf = StringBuilder()
        val stderrBuf = StringBuilder()
        var totalRawOutputChars = 0
        var totalLiveQueuedChars = 0
        var truncationNoticeQueued = false
        val pendingLiveSegments = ArrayDeque<Pair<Boolean, StringBuilder>>()

        val sessionHandle = object : InteractiveCloudRunnerSession {
            override fun sendLine(text: String): Boolean = sendRaw(text + "\n")

            override fun sendRaw(data: String): Boolean = synchronized(stdinLock) {
                if (!process.isAlive) return@synchronized false
                runCatching {
                    process.outputStream.write(data.toByteArray(StandardCharsets.UTF_8))
                    process.outputStream.flush()
                    true
                }.getOrDefault(false)
            }

            override fun sendEof(): Boolean = synchronized(stdinLock) {
                runCatching {
                    process.outputStream.flush()
                    process.outputStream.close()
                    true
                }.getOrDefault(false)
            }

            override fun stop() {
                stoppedByUser.set(true)
                runCatching { process.outputStream.close() }
                runCatching { process.destroyForcibly() }
            }
        }

        onSessionReady(sessionHandle)

        if (initialStdin.isNotEmpty()) {
            val payload = if (initialStdin.endsWith("\n")) initialStdin else "$initialStdin\n"
            sessionHandle.sendRaw(payload)
        }
        if (closeStdinAfterInitial) {
            sessionHandle.sendEof()
        }

        val watchdogJob = launch(Dispatchers.IO) {
            delay(timeoutMs.coerceAtLeast(1_000L))
            if (process.isAlive) {
                timedOut.set(true)
                onStatus("Offline program exceeded ${timeoutMs / 1_000L}s timeout — stopping...")
                runCatching { process.destroyForcibly() }
            }
        }

        fun appendCapped(target: StringBuilder, text: String) {
            if (target.length < MAX_OUTPUT_BUFFER_CHARS) {
                val remaining = MAX_OUTPUT_BUFFER_CHARS - target.length
                target.append(text.take(remaining))
            }
        }

        fun enqueueLiveTextLocked(isError: Boolean, text: String) {
            if (text.isEmpty()) return
            val last = pendingLiveSegments.lastOrNull()
            if (last != null && last.first == isError) {
                last.second.append(text)
            } else {
                pendingLiveSegments.addLast(isError to StringBuilder(text))
            }
        }

        fun drainPendingLiveOutput() {
            val batch: List<Pair<Boolean, String>> = synchronized(outputLock) {
                if (pendingLiveSegments.isEmpty()) {
                    emptyList()
                } else {
                    val drained = ArrayList<Pair<Boolean, String>>(pendingLiveSegments.size)
                    while (pendingLiveSegments.isNotEmpty()) {
                        val (err, sb) = pendingLiveSegments.removeFirst()
                        if (sb.isNotEmpty()) {
                            drained.add(err to sb.toString())
                        }
                    }
                    drained
                }
            }
            batch.forEach { (isError, text) ->
                onOutput(text, isError)
            }
        }

        fun handleStreamChunk(chunk: String, isError: Boolean) {
            val clean = ExecutionRuntimeManager.stripAnsiEscapes(chunk)
            if (clean.isEmpty()) return

            var shouldKillForFlood = false
            synchronized(outputLock) {
                totalRawOutputChars += clean.length
                val targetBuf = if (isError) stderrBuf else stdoutBuf
                appendCapped(targetBuf, clean)

                val liveRemaining = MAX_LIVE_EMIT_CHARS - totalLiveQueuedChars
                if (liveRemaining > 0) {
                    val toEmit = if (clean.length <= liveRemaining) {
                        clean
                    } else {
                        clean.substring(0, liveRemaining)
                    }
                    enqueueLiveTextLocked(isError, toEmit)
                    totalLiveQueuedChars += toEmit.length
                    if (clean.length > liveRemaining && !truncationNoticeQueued) {
                        truncationNoticeQueued = true
                        enqueueLiveTextLocked(isError = false, text = OUTPUT_TRUNCATED_NOTICE)
                    }
                } else if (!truncationNoticeQueued) {
                    truncationNoticeQueued = true
                    enqueueLiveTextLocked(isError = false, text = OUTPUT_TRUNCATED_NOTICE)
                }

                if (totalRawOutputChars > MAX_RAW_OUTPUT_CHARS &&
                    killedForOutputFlood.compareAndSet(false, true)
                ) {
                    shouldKillForFlood = true
                }
            }

            if (shouldKillForFlood) {
                onStatus("Offline program exceeded 512 KB output limit — stopping...")
                runCatching { process.destroyForcibly() }
            }
        }

        val outputFlushJob = launch(Dispatchers.IO) {
            while (!outputStreamsDone.get()) {
                delay(OUTPUT_COALESCE_INTERVAL_MS)
                drainPendingLiveOutput()
            }
        }

        val stdoutJob = async(Dispatchers.IO) {
            readStreamChunks(
                input = process.inputStream,
                shouldStop = { killedForOutputFlood.get() }
            ) { chunk ->
                handleStreamChunk(chunk, isError = false)
            }
        }

        val stderrJob = async(Dispatchers.IO) {
            readStreamChunks(
                input = process.errorStream,
                shouldStop = { killedForOutputFlood.get() }
            ) { chunk ->
                handleStreamChunk(chunk, isError = true)
            }
        }

        try {
            val rawExitCode = withContext(Dispatchers.IO) {
                process.waitFor()
            }
            stdoutJob.await()
            stderrJob.await()
            outputStreamsDone.set(true)
            outputFlushJob.cancel()
            runCatching { outputFlushJob.join() }
            drainPendingLiveOutput()
            watchdogJob.cancel()

            val effectiveExit = when {
                timedOut.get() -> 124
                stoppedByUser.get() || killedForOutputFlood.get() -> -15
                else -> rawExitCode
            }

            val (finalStdout, finalStderr) = synchronized(outputLock) {
                stdoutBuf.toString() to stderrBuf.toString()
            }

            CustomRunnerResult.Completed(
                exitCode = effectiveExit,
                stdout = finalStdout,
                stderr = finalStderr,
                timedOut = timedOut.get(),
                streamedLive = true
            )
        } catch (ce: CancellationException) {
            stoppedByUser.set(true)
            outputStreamsDone.set(true)
            outputFlushJob.cancel()
            watchdogJob.cancel()
            runCatching { process.destroyForcibly() }
            stdoutJob.cancel()
            stderrJob.cancel()
            throw ce
        } finally {
            outputStreamsDone.set(true)
            outputFlushJob.cancel()
            watchdogJob.cancel()
            if (process.isAlive) {
                runCatching { process.destroyForcibly() }
            }
            runCatching { process.inputStream.close() }
            runCatching { process.errorStream.close() }
            runCatching { process.outputStream.close() }
        }
    }

    private fun readStreamChunks(
        input: InputStream,
        shouldStop: () -> Boolean = { false },
        onChunk: (String) -> Unit
    ) {
        val buffer = ByteArray(1024)
        try {
            while (!shouldStop()) {
                val count = input.read(buffer)
                if (count <= 0) break
                val text = String(buffer, 0, count, StandardCharsets.UTF_8)
                onChunk(text)
            }
        } catch (_: IOException) {
            // Stream closed when process exits or is forcibly destroyed
        }
    }

    private fun writeMarkerFile(dir: File, markerFile: File) {
        dir.listFiles()?.forEach { child ->
            if (child.isFile && child.name.startsWith(MARKER_PREFIX) && child != markerFile) {
                runCatching { child.delete() }
            }
        }
        markerFile.writeText(runtimeVersionTag, StandardCharsets.UTF_8)
    }

    companion object {
        const val TINYCC_BINARY_NAME = "libtcc_cli.so"
        const val PYTHON_BINARY_NAME = "libpython3_cli.so"
        const val PYTHON_SHARED_LIB_NAME = "libpython3.so"
        const val OFFLINE_C_ASSET_NAME = "offline_c_runtime.tar.gz"
        const val OFFLINE_PYTHON_ASSET_NAME = "offline_python_stdlib.zip"
        const val DEFAULT_EXECUTION_TIMEOUT_MS = 30_000L

        private const val OFFLINE_C_DIR_NAME = "offline_c"
        private const val OFFLINE_PYTHON_DIR_NAME = "offline_python"
        private const val OFFLINE_RUNS_DIR_NAME = "offline_runs"
        private const val MARKER_PREFIX = ".extracted_"
        private const val MAX_OUTPUT_BUFFER_CHARS = 256 * 1024
        internal const val MAX_LIVE_EMIT_CHARS = 128 * 1024
        internal const val MAX_RAW_OUTPUT_CHARS = 512 * 1024
        internal const val OUTPUT_COALESCE_INTERVAL_MS = 50L
        internal const val OUTPUT_TRUNCATED_NOTICE = "\n[Output truncated at 128 KB]\n"

        private val INT_MAIN_REGEX = Regex("""\bint\s+main\s*\(""")
        private val VOID_MAIN_REGEX = Regex("""(^|[^\w])void(\s+main\s*\()""", RegexOption.MULTILINE)

        internal fun normalizeLanguage(language: String): String? =
            when (language.trim().lowercase(Locale.US)) {
                "c" -> "c"
                "python", "py" -> "python"
                else -> null
            }

        internal fun prependLibraryPath(dir: String, existing: String): String {
            val cleanDir = dir.trim()
            val cleanExisting = existing.trim()
            return when {
                cleanDir.isEmpty() -> cleanExisting
                cleanExisting.isEmpty() -> cleanDir
                cleanExisting.split(':').any { it == cleanDir } -> cleanExisting
                else -> "$cleanDir:$cleanExisting"
            }
        }

        internal const val STDIO_INIT_C_NAME = "codevean_stdio_init.c"

        internal fun buildPythonPath(
            pythonHome: File,
            workingDir: File,
            stagedDir: File? = null
        ): String {
            val paths = LinkedHashSet<String>()
            paths += pythonHome.absolutePath
            val libDir = File(pythonHome, "lib")
            if (libDir.isDirectory) {
                paths += libDir.absolutePath
                libDir.listFiles()?.forEach { child ->
                    if (child.isDirectory && child.name.startsWith("python3")) {
                        paths += child.absolutePath
                        val dynLoad = File(child, "lib-dynload")
                        if (dynLoad.isDirectory) {
                            paths += dynLoad.absolutePath
                        }
                    }
                }
            }
            val stdlibDir = File(pythonHome, "stdlib")
            if (stdlibDir.isDirectory) {
                paths += stdlibDir.absolutePath
            }
            if (stagedDir != null && stagedDir.isDirectory) {
                paths += stagedDir.absolutePath
            }
            if (workingDir.isDirectory) {
                paths += workingDir.absolutePath
            }
            return paths.joinToString(":")
        }

        /**
         * Normalizes classic Turbo C `void main(` signatures to ISO C `int main(` ONLY when the
         * source does not already define `int main(`. Leaves standard ISO C untouched and preserves
         * line numbers for compiler diagnostics.
         */
        internal fun normalizeTurboCMainIfNeeded(code: String): String {
            if (code.isBlank()) return code
            val stripped = stripCCommentsAndStrings(code)
            if (INT_MAIN_REGEX.containsMatchIn(stripped)) {
                return code
            }
            if (!VOID_MAIN_REGEX.containsMatchIn(stripped)) {
                return code
            }
            return replaceVoidMainOutsideCommentsAndStrings(code)
        }

        private fun stripCCommentsAndStrings(code: String): String {
            val out = StringBuilder(code.length)
            var i = 0
            val n = code.length
            while (i < n) {
                val c = code[i]
                when {
                    c == '/' && i + 1 < n && code[i + 1] == '/' -> {
                        out.append("  ")
                        i += 2
                        while (i < n && code[i] != '\n') {
                            out.append(' ')
                            i++
                        }
                    }
                    c == '/' && i + 1 < n && code[i + 1] == '*' -> {
                        out.append("  ")
                        i += 2
                        while (i < n) {
                            if (code[i] == '*' && i + 1 < n && code[i + 1] == '/') {
                                out.append("  ")
                                i += 2
                                break
                            }
                            out.append(if (code[i] == '\n') '\n' else ' ')
                            i++
                        }
                    }
                    c == '"' || c == '\'' -> {
                        val quote = c
                        out.append(' ')
                        i++
                        while (i < n) {
                            if (code[i] == '\\' && i + 1 < n) {
                                out.append("  ")
                                i += 2
                                continue
                            }
                            if (code[i] == quote) {
                                out.append(' ')
                                i++
                                break
                            }
                            out.append(if (code[i] == '\n') '\n' else ' ')
                            i++
                        }
                    }
                    else -> {
                        out.append(c)
                        i++
                    }
                }
            }
            return out.toString()
        }

        private fun replaceVoidMainOutsideCommentsAndStrings(code: String): String {
            val stripped = stripCCommentsAndStrings(code)
            val match = VOID_MAIN_REGEX.find(stripped) ?: return code
            val voidStart = match.range.first + match.groupValues[1].length
            val voidEnd = voidStart + 4
            if (voidEnd > code.length || code.substring(voidStart, voidEnd) != "void") {
                return code
            }
            return buildString(code.length) {
                append(code, 0, voidStart)
                append("int")
                append(code, voidEnd, code.length)
            }
        }

        internal fun resolveSafeChildFile(rootDir: File, relativePath: String): File? {
            val clean = relativePath.trim().replace('\\', '/').trimStart('/')
            if (clean.isEmpty()) return null
            val canonicalRoot = rootDir.canonicalFile
            val target = File(canonicalRoot, clean).canonicalFile
            val rootPrefix = canonicalRoot.path.trimEnd(File.separatorChar) + File.separator
            return if (target.path.startsWith(rootPrefix)) target else null
        }

        internal fun extractZipSafely(inputStream: InputStream, destDir: File) {
            destDir.mkdirs()
            val canonicalRoot = destDir.canonicalFile
            val rootPrefix = canonicalRoot.path.trimEnd(File.separatorChar) + File.separator
            val buffer = ByteArray(8192)
            ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val entryName = entry.name.replace('\\', '/').trimStart('/')
                    if (entryName.isEmpty()) {
                        zis.closeEntry()
                        continue
                    }
                    val target = File(canonicalRoot, entryName).canonicalFile
                    if (!target.path.startsWith(rootPrefix)) {
                        zis.closeEntry()
                        continue
                    }
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { fos ->
                            while (true) {
                                val read = zis.read(buffer)
                                if (read <= 0) break
                                fos.write(buffer, 0, read)
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }
        }

        /**
         * Pure-Kotlin safe `.tar.gz` extractor supporting standard USTAR, POSIX PAX `path`,
         * and GNU LongLink (`L`) headers with strict canonical path containment checks.
         */
        internal fun extractTarGzSafely(inputStream: InputStream, destDir: File) {
            destDir.mkdirs()
            val canonicalRoot = destDir.canonicalFile
            val rootPrefix = canonicalRoot.path.trimEnd(File.separatorChar) + File.separator
            val header = ByteArray(512)
            val copyBuf = ByteArray(8192)
            val deferredLinks = mutableListOf<Pair<File, File>>()

            GZIPInputStream(BufferedInputStream(inputStream)).use { gzis ->
                var pendingLongName: String? = null
                var pendingLongLinkName: String? = null
                while (true) {
                    if (!readFullyOrEof(gzis, header)) break
                    if (header.all { it == 0.toByte() }) break

                    val rawName = readTarString(header, 0, 100)
                    val prefix = readTarString(header, 345, 155)
                    val size = parseTarOctal(header, 124, 12)
                    val typeFlag = header[156].toInt().toChar()
                    val paddedSkip = ((512L - (size % 512L)) % 512L)

                    when (typeFlag) {
                        'L' -> {
                            // GNU long filename entry for next tar member
                            val nameBytes = readExactBytes(gzis, size.toInt().coerceAtMost(8192))
                            skipExact(gzis, (size - nameBytes.size).coerceAtLeast(0L) + paddedSkip)
                            pendingLongName = String(nameBytes, StandardCharsets.UTF_8)
                                .trimEnd('\u0000', '\n', '\r')
                            continue
                        }
                        'K' -> {
                            // GNU long linkname entry for next tar member
                            val linkBytes = readExactBytes(gzis, size.toInt().coerceAtMost(8192))
                            skipExact(gzis, (size - linkBytes.size).coerceAtLeast(0L) + paddedSkip)
                            pendingLongLinkName = String(linkBytes, StandardCharsets.UTF_8)
                                .trimEnd('\u0000', '\n', '\r')
                            continue
                        }
                        'x' -> {
                            // POSIX PAX extended header for next tar member
                            val paxBytes = readExactBytes(gzis, size.toInt().coerceAtMost(16_384))
                            skipExact(gzis, (size - paxBytes.size).coerceAtLeast(0L) + paddedSkip)
                            val paxText = String(paxBytes, StandardCharsets.UTF_8)
                            parsePaxField(paxText, "path")?.let { pendingLongName = it }
                            parsePaxField(paxText, "linkpath")?.let { pendingLongLinkName = it }
                            continue
                        }
                        'g' -> {
                            // POSIX PAX global extended header — skip safely without aborting or clearing names
                            skipExact(gzis, size + paddedSkip)
                            continue
                        }
                    }

                    val combinedName = pendingLongName ?: if (prefix.isNotEmpty()) {
                        "$prefix/$rawName"
                    } else {
                        rawName
                    }
                    val rawLinkName = pendingLongLinkName ?: readTarString(header, 157, 100)
                    pendingLongName = null
                    pendingLongLinkName = null

                    val cleanPath = normalizeTarEntryPath(combinedName)

                    when (typeFlag) {
                        '5' -> {
                            // Directory
                            skipExact(gzis, size + paddedSkip)
                            if (cleanPath != null) {
                                val target = File(canonicalRoot, cleanPath).canonicalFile
                                if (target.path.startsWith(rootPrefix)) {
                                    target.mkdirs()
                                }
                            }
                        }
                        '1', '2' -> {
                            // Hardlink ('1') or Symlink ('2'): never abort; resolve strictly inside canonicalRoot
                            skipExact(gzis, size + paddedSkip)
                            if (cleanPath != null && rawLinkName.isNotEmpty() && !rawLinkName.contains('\u0000')) {
                                val destFile = File(canonicalRoot, cleanPath).canonicalFile
                                val resolvedTarget = if (typeFlag == '1') {
                                    normalizeTarEntryPath(rawLinkName)?.let { File(canonicalRoot, it).canonicalFile }
                                } else if (!rawLinkName.startsWith('/')) {
                                    destFile.parentFile?.let { File(it, rawLinkName).canonicalFile }
                                } else {
                                    null
                                }
                                if (destFile.path.startsWith(rootPrefix) &&
                                    resolvedTarget != null &&
                                    resolvedTarget.path.startsWith(rootPrefix) &&
                                    destFile != resolvedTarget
                                ) {
                                    deferredLinks += destFile to resolvedTarget
                                }
                            }
                        }
                        '\u0000', '0' -> {
                            // Regular file
                            val target = cleanPath?.let { File(canonicalRoot, it).canonicalFile }
                            if (target != null && target.path.startsWith(rootPrefix)) {
                                target.parentFile?.mkdirs()
                                FileOutputStream(target).use { fos ->
                                    var remaining = size
                                    while (remaining > 0L) {
                                        val toRead = minOf(remaining, copyBuf.size.toLong()).toInt()
                                        val read = gzis.read(copyBuf, 0, toRead)
                                        if (read <= 0) break
                                        fos.write(copyBuf, 0, read)
                                        remaining -= read.toLong()
                                    }
                                }
                                skipExact(gzis, paddedSkip)
                            } else {
                                skipExact(gzis, size + paddedSkip)
                            }
                        }
                        else -> {
                            // Skip FIFOs, device nodes, or unknown extended tar types safely
                            skipExact(gzis, size + paddedSkip)
                        }
                    }
                }
            }

            // Materialize any confined symlinks/hardlinks as regular copies so Android filesDir always reads them
            for ((destFile, targetFile) in deferredLinks) {
                runCatching {
                    val canonicalDest = destFile.canonicalFile
                    val canonicalTarget = targetFile.canonicalFile
                    if (canonicalDest.path.startsWith(rootPrefix) &&
                        canonicalTarget.path.startsWith(rootPrefix) &&
                        !canonicalDest.exists() &&
                        canonicalTarget.exists()
                    ) {
                        canonicalDest.parentFile?.mkdirs()
                        if (canonicalTarget.isFile) {
                            canonicalTarget.copyTo(canonicalDest, overwrite = false)
                        } else if (canonicalTarget.isDirectory) {
                            canonicalTarget.copyRecursively(canonicalDest, overwrite = false)
                        }
                    }
                }
            }
        }

        private fun readFullyOrEof(input: InputStream, target: ByteArray): Boolean {
            var offset = 0
            while (offset < target.size) {
                val read = input.read(target, offset, target.size - offset)
                if (read < 0) return false
                offset += read
            }
            return true
        }

        private fun readExactBytes(input: InputStream, length: Int): ByteArray {
            if (length <= 0) return ByteArray(0)
            val out = ByteArray(length)
            var offset = 0
            while (offset < length) {
                val read = input.read(out, offset, length - offset)
                if (read < 0) break
                offset += read
            }
            return if (offset == length) out else out.copyOf(offset)
        }

        private fun skipExact(input: InputStream, bytesToSkip: Long) {
            var remaining = bytesToSkip
            val sink = ByteArray(4096)
            while (remaining > 0L) {
                val toRead = minOf(remaining, sink.size.toLong()).toInt()
                val read = input.read(sink, 0, toRead)
                if (read <= 0) break
                remaining -= read.toLong()
            }
        }

        private fun readTarString(header: ByteArray, offset: Int, maxLen: Int): String {
            var end = offset
            val limit = minOf(offset + maxLen, header.size)
            while (end < limit && header[end] != 0.toByte()) {
                end++
            }
            return String(header, offset, end - offset, StandardCharsets.UTF_8).trim()
        }

        private fun parseTarOctal(header: ByteArray, offset: Int, len: Int): Long {
            val raw = readTarString(header, offset, len).trim()
            if (raw.isEmpty()) return 0L
            return raw.toLongOrNull(8) ?: 0L
        }

        private fun normalizeTarEntryPath(rawPath: String): String? {
            if (rawPath.contains('\u0000')) return null
            val parts = rawPath.replace('\\', '/')
                .split('/')
                .filter { it.isNotEmpty() && it != "." }
            if (parts.isEmpty() || parts.any { it == ".." }) {
                return null
            }
            return parts.joinToString("/")
        }

        private fun parsePaxField(paxText: String, key: String): String? {
            val prefix = "$key="
            paxText.lineSequence().forEach { line ->
                val spaceIdx = line.indexOf(' ')
                if (spaceIdx > 0 && spaceIdx + 1 < line.length) {
                    val kv = line.substring(spaceIdx + 1)
                    if (kv.startsWith(prefix)) {
                        return kv.removePrefix(prefix).trim()
                    }
                }
            }
            return null
        }

        /**
         * Built-in Turbo C compatibility header written to `filesDir/offline_c/compat/conio.h`.
         * Provides `clrscr()`, safe non-hanging `getch()` / `getche()`, `kbhit()`,
         * `gotoxy(int x, int y)`, and `textcolor(int color)` with classic DOS color constants.
         */
        internal val TURBO_C_CONIO_H: String = """
            #ifndef CODEVEAN_COMPAT_CONIO_H
            #define CODEVEAN_COMPAT_CONIO_H

            #include <stdio.h>
            #include <stdlib.h>
            #if defined(__unix__) || defined(__ANDROID__) || defined(__linux__)
            #include <unistd.h>
            #include <sys/select.h>
            #endif

            #ifndef BLACK
            #define BLACK        0
            #define BLUE         1
            #define GREEN        2
            #define CYAN         3
            #define RED          4
            #define MAGENTA      5
            #define BROWN        6
            #define LIGHTGRAY    7
            #define DARKGRAY     8
            #define LIGHTBLUE    9
            #define LIGHTGREEN   10
            #define LIGHTCYAN    11
            #define LIGHTRED     12
            #define LIGHTMAGENTA 13
            #define YELLOW       14
            #define WHITE        15
            #endif

            static inline void clrscr(void) {
                printf("\033[2J\033[H");
                fflush(stdout);
            }

            static inline int kbhit(void) {
            #if defined(__unix__) || defined(__ANDROID__) || defined(__linux__)
                struct timeval tv;
                fd_set rfds;
                tv.tv_sec = 0;
                tv.tv_usec = 0;
                FD_ZERO(&rfds);
                FD_SET(STDIN_FILENO, &rfds);
                return select(STDIN_FILENO + 1, &rfds, NULL, NULL, &tv) > 0 ? 1 : 0;
            #else
                return 0;
            #endif
            }

            static inline int getch(void) {
                fflush(stdout);
                if (feof(stdin)) {
                    return 0;
                }
                int c = getchar();
                return (c == EOF) ? 0 : c;
            }

            static inline int getche(void) {
                int c = getch();
                if (c > 0) {
                    putchar(c);
                    fflush(stdout);
                }
                return c;
            }

            static inline void gotoxy(int x, int y) {
                if (x < 1) x = 1;
                if (y < 1) y = 1;
                printf("\033[%d;%dH", y, x);
                fflush(stdout);
            }

            static inline void textcolor(int color) {
                static const int ansi_fg[16] = {
                    30, 34, 32, 36, 31, 35, 33, 37,
                    90, 94, 92, 96, 91, 95, 93, 97
                };
                int idx = color & 0x0F;
                printf("\033[%dm", ansi_fg[idx]);
                fflush(stdout);
            }

            #define cprintf printf
            #define cputs(s) (fputs((s), stdout), fflush(stdout))
            #define putch(c) (putchar(c), fflush(stdout))

            #endif /* CODEVEAN_COMPAT_CONIO_H */
        """.trimIndent() + "\n"

        /**
         * Companion translation unit linked before `-run` so `stdout` and `stderr` are unbuffered
         * over Android pipes (`printf("Enter x: "); scanf("%d", &x);` displays immediately).
         */
        internal val CODEVEAN_STDIO_INIT_C: String = """
            #include <stdio.h>
            __attribute__((constructor))
            static void __codevean_stdio_init(void) {
                setvbuf(stdout, NULL, _IONBF, 0);
                setvbuf(stderr, NULL, _IONBF, 0);
            }
        """.trimIndent() + "\n"
    }
}
