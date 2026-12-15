package com.sidvean.codevean.core.data.runtime

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

class OfflineRuntimeManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .build()

    @Test
    fun `ensureCRuntimePrepared extracts tar gz safely and always writes Turbo C conio h`() {
        val nativeLibDir = tempFolder.newFolder("nativeLibs")
        val filesDir = tempFolder.newFolder("files")
        val tarGzBytes = buildTarGz(
            linkedMapOf(
                "include/stdio.h" to "/* mock stdio */\n",
                "lib/libtcc1.a" to "!<arch>\n",
                "../escaped_evil.txt" to "should never be extracted"
            )
        )

        val manager = OfflineRuntimeManager(
            nativeLibDir = nativeLibDir,
            filesDir = filesDir,
            openAsset = { name ->
                if (name == OfflineRuntimeManager.OFFLINE_C_ASSET_NAME) {
                    ByteArrayInputStream(tarGzBytes)
                } else {
                    null
                }
            },
            runtimeVersionTag = "test-v1",
            primaryAbiProvider = { "arm64-v8a" }
        )

        manager.ensureCRuntimePrepared()

        assertTrue(File(filesDir, "offline_c/include/stdio.h").isFile)
        assertTrue(File(filesDir, "offline_c/lib/libtcc1.a").isFile)
        assertFalse(File(filesDir, "escaped_evil.txt").exists())

        val conioHeader = File(filesDir, "offline_c/compat/conio.h")
        assertTrue(conioHeader.isFile)
        val headerText = conioHeader.readText(StandardCharsets.UTF_8)
        assertTrue(headerText.contains("clrscr"))
        assertTrue(headerText.contains("getch"))
        assertTrue(headerText.contains("getche"))
        assertTrue(headerText.contains("kbhit"))
        assertTrue(headerText.contains("gotoxy"))
        assertTrue(headerText.contains("textcolor"))
    }

    @Test
    fun `ensureCRuntimePrepared writes conio h even when tar gz asset is absent`() {
        val nativeLibDir = tempFolder.newFolder("nativeLibsNoAsset")
        val filesDir = tempFolder.newFolder("filesNoAsset")

        val manager = OfflineRuntimeManager(
            nativeLibDir = nativeLibDir,
            filesDir = filesDir,
            openAsset = { null },
            runtimeVersionTag = "test-v1"
        )

        manager.ensureCRuntimePrepared()

        val conioHeader = File(filesDir, "offline_c/compat/conio.h")
        assertTrue(conioHeader.isFile)
        assertTrue(conioHeader.readText(StandardCharsets.UTF_8).contains("void clrscr(void)"))
    }

    @Test
    fun `ensurePythonRuntimePrepared extracts stdlib zip and blocks zip slip`() {
        val nativeLibDir = tempFolder.newFolder("nativeLibsPy")
        val filesDir = tempFolder.newFolder("filesPy")
        val zipBytes = buildZip(
            linkedMapOf(
                "lib/python3.12/os.py" to "# mock os module\n",
                "../../zip_slip.py" to "evil"
            )
        )

        val manager = OfflineRuntimeManager(
            nativeLibDir = nativeLibDir,
            filesDir = filesDir,
            openAsset = { name ->
                if (name == OfflineRuntimeManager.OFFLINE_PYTHON_ASSET_NAME) {
                    ByteArrayInputStream(zipBytes)
                } else {
                    null
                }
            },
            runtimeVersionTag = "test-v1"
        )

        manager.ensurePythonRuntimePrepared()

        assertTrue(File(filesDir, "offline_python/lib/python3.12/os.py").isFile)
        assertFalse(File(filesDir, "zip_slip.py").exists())
        assertFalse(File(filesDir.parentFile, "zip_slip.py").exists())
    }

    @Test
    fun `normalizeTurboCMainIfNeeded converts void main safely without altering ISO C or comments`() {
        val turboC = """
            #include <stdio.h>
            #include <conio.h>
            void main() {
                clrscr();
                printf("void main() inside string");
                getch();
            }
        """.trimIndent()
        val normalized = OfflineRuntimeManager.normalizeTurboCMainIfNeeded(turboC)
        assertTrue(normalized.contains("int main() {"))
        assertTrue(normalized.contains("\"void main() inside string\""))
        assertEquals(turboC.lines().size, normalized.lines().size)

        val isoC = """
            #include <stdio.h>
            /* void main() in comment */
            int main(void) {
                return 0;
            }
        """.trimIndent()
        assertEquals(isoC, OfflineRuntimeManager.normalizeTurboCMainIfNeeded(isoC))
    }

    @Test
    fun `buildCProcessBuilder and buildPythonProcessBuilder set expected args and env`() {
        val nativeLibDir = tempFolder.newFolder("nativeLibsArgs")
        val filesDir = tempFolder.newFolder("filesArgs")
        val workDir = tempFolder.newFolder("workspace")
        File(filesDir, "offline_c/compat").mkdirs()
        File(filesDir, "offline_c/include/arm64-v8a").mkdirs()
        File(filesDir, "offline_c/lib/arm64-v8a").mkdirs()
        File(filesDir, "offline_python/lib/python3.12").mkdirs()

        val manager = OfflineRuntimeManager(
            nativeLibDir = nativeLibDir,
            filesDir = filesDir,
            openAsset = { null },
            primaryAbiProvider = { "arm64-v8a" }
        )

        val cFile = File(workDir, "main.c").apply { writeText("int main(){return 0;}") }
        val helperCFile = File(workDir, "math_helper.c").apply { writeText("double f(double x){return x;}") }
        manager.ensureCRuntimePrepared()
        val cPb = manager.buildCProcessBuilder(
            sourceFile = cFile,
            extraCFiles = listOf(helperCFile),
            workingDir = workDir
        )
        val cCmd = cPb.command()
        assertEquals(File(nativeLibDir, OfflineRuntimeManager.TINYCC_BINARY_NAME).absolutePath, cCmd[0])
        val runIndex = cCmd.indexOf("-run")
        assertTrue("Expected -run in command: $cCmd", runIndex > 0)
        assertEquals(cCmd.size - 2, runIndex)
        assertEquals(cFile.absolutePath, cCmd[runIndex + 1])

        assertEquals("-B${File(filesDir, "offline_c").absolutePath}", cCmd[1])
        val tccDirIdx = cCmd.indexOf("-B${File(filesDir, "offline_c").absolutePath}")
        val androidDefIdx = cCmd.indexOf("-D__ANDROID__")
        val apiDefIdx = cCmd.indexOf("-D__ANDROID_API__=24")
        val fortifyUndefIdx = cCmd.indexOf("-U_FORTIFY_SOURCE")
        val compatIdx = cCmd.indexOf("-I${File(filesDir, "offline_c/compat").absolutePath}")
        val includeIdx = cCmd.indexOf("-I${File(filesDir, "offline_c/include").absolutePath}")
        val isystemIdx = cCmd.indexOf("-isystem")
        val libIdx = cCmd.indexOf("-L${File(filesDir, "offline_c/lib").absolutePath}")
        val mathIdx = cCmd.indexOf("-lm")
        val stdioInitIdx = cCmd.indexOf(File(filesDir, "offline_c/compat/${OfflineRuntimeManager.STDIO_INIT_C_NAME}").absolutePath)
        val helperIdx = cCmd.indexOf(helperCFile.absolutePath)
        assertEquals(1, tccDirIdx)
        assertTrue(androidDefIdx in 1 until runIndex)
        assertTrue(apiDefIdx in 1 until runIndex)
        assertTrue(fortifyUndefIdx in 1 until runIndex)
        assertTrue(compatIdx in 1 until runIndex)
        assertTrue(includeIdx in 1 until runIndex)
        assertTrue(isystemIdx in 1 until mathIdx)
        assertEquals(File(filesDir, "offline_c/include").absolutePath, cCmd[isystemIdx + 1])
        assertTrue(libIdx in 1 until mathIdx)
        assertTrue(mathIdx in 1 until runIndex)
        assertTrue(stdioInitIdx in 1 until runIndex)
        assertTrue(helperIdx in 1 until runIndex)
        assertTrue(cPb.environment()["LD_LIBRARY_PATH"].orEmpty().contains(nativeLibDir.absolutePath))

        val pyFile = File(workDir, "main.py").apply { writeText("print('hi')") }
        val pyPb = manager.buildPythonProcessBuilder(sourceFile = pyFile, workingDir = workDir)
        val pyCmd = pyPb.command()
        assertEquals(
            listOf(
                File(nativeLibDir, OfflineRuntimeManager.PYTHON_BINARY_NAME).absolutePath,
                "-u",
                pyFile.absolutePath
            ),
            pyCmd
        )
        assertEquals(File(filesDir, "offline_python").absolutePath, pyPb.environment()["PYTHONHOME"])
        val pyPath = pyPb.environment()["PYTHONPATH"].orEmpty()
        assertTrue(pyPath.contains(File(filesDir, "offline_python/lib/python3.12").absolutePath))
        assertTrue(pyPath.contains(workDir.absolutePath))
        assertTrue(pyPb.environment()["LD_LIBRARY_PATH"].orEmpty().contains(nativeLibDir.absolutePath))
    }

    @Test
    fun `executeInteractive streams output accepts live stdin and destroys process on stop`() = runBlocking {
        val nativeLibDir = tempFolder.newFolder("nativeLibsExec")
        val filesDir = tempFolder.newFolder("filesExec")

        // Create a tiny POSIX shell stub posing as libpython3_cli.so
        val fakePython = File(nativeLibDir, OfflineRuntimeManager.PYTHON_BINARY_NAME)
        fakePython.writeText(
            """
            #!/bin/sh
            echo "READY"
            read NAME
            echo "HELLO_${'$'}NAME"
            echo "ERR_LINE" >&2
            """.trimIndent() + "\n",
            StandardCharsets.UTF_8
        )
        fakePython.setExecutable(true)

        val manager = OfflineRuntimeManager(
            nativeLibDir = nativeLibDir,
            filesDir = filesDir,
            openAsset = { null }
        )
        assertTrue(manager.isOfflinePythonAvailable())
        assertFalse(manager.isOfflineCAvailable())

        val streamedChunks = Collections.synchronizedList(mutableListOf<Pair<String, Boolean>>())
        val sessionRef = AtomicReference<InteractiveCloudRunnerSession?>()

        val result = manager.executeInteractive(
            language = "python",
            code = "print('stub')",
            timeoutMs = 5_000L,
            onSessionReady = { session ->
                sessionRef.set(session)
                session.sendLine("CODEVEAN")
            },
            onOutput = { chunk, isErr ->
                streamedChunks.add(chunk to isErr)
            }
        )

        assertTrue(result is CustomRunnerResult.Completed)
        val completed = result as CustomRunnerResult.Completed
        assertEquals(0, completed.exitCode)
        assertTrue(completed.streamedLive)
        assertTrue(completed.stdout.contains("READY"))
        assertTrue(completed.stdout.contains("HELLO_CODEVEAN"))
        assertTrue(completed.stderr.contains("ERR_LINE"))
        assertTrue(streamedChunks.any { !it.second && it.first.contains("HELLO_CODEVEAN") })
        assertTrue(streamedChunks.any { it.second && it.first.contains("ERR_LINE") })

        // Verify stop() calls destroyForcibly() on a long-running process immediately
        File(filesDir, "offline_c/include/stdio.h").apply {
            parentFile?.mkdirs()
            writeText("/* stub stdio */\n", StandardCharsets.UTF_8)
        }
        val longStub = File(nativeLibDir, OfflineRuntimeManager.TINYCC_BINARY_NAME)
        longStub.writeText("#!/bin/sh\necho RUNNING\nsleep 20\n", StandardCharsets.UTF_8)
        longStub.setExecutable(true)

        val stopSessionRef = AtomicReference<InteractiveCloudRunnerSession?>()
        val deferred = async {
            manager.executeInteractive(
                language = "c",
                code = "void main() {}",
                timeoutMs = 15_000L,
                onSessionReady = { stopSessionRef.set(it) }
            )
        }

        // Wait briefly for process to start, then invoke stop()
        repeat(30) {
            if (stopSessionRef.get() != null) return@repeat
            delay(50L)
        }
        assertNotNull(stopSessionRef.get())
        stopSessionRef.get()!!.stop()

        val stoppedResult = deferred.await()
        assertTrue(stoppedResult is CustomRunnerResult.Completed)
        assertFalse((stoppedResult as CustomRunnerResult.Completed).timedOut)
    }

    @Test
    fun `executeInteractive runs in workspaceDir for multi-file C projects so fopen outputs persist`() = runBlocking {
        val nativeLibDir = tempFolder.newFolder("nativeLibsFileIo")
        val filesDir = tempFolder.newFolder("filesFileIo")
        val workspaceDir = tempFolder.newFolder("cWorkspace")
        File(workspaceDir, "input.txt").writeText("EXISTING_DATA", StandardCharsets.UTF_8)

        // Stub TinyCC binary that reads ./input.txt and writes ./created_by_fopen.txt in cwd
        val fakeTcc = File(nativeLibDir, OfflineRuntimeManager.TINYCC_BINARY_NAME)
        fakeTcc.writeText(
            """
            #!/bin/sh
            cat input.txt
            printf 'WRITTEN_OK' > created_by_fopen.txt
            """.trimIndent() + "\n",
            StandardCharsets.UTF_8
        )
        fakeTcc.setExecutable(true)

        File(filesDir, "offline_c/include/stdio.h").apply {
            parentFile?.mkdirs()
            writeText("/* stub stdio */\n", StandardCharsets.UTF_8)
        }
        val manager = OfflineRuntimeManager(
            nativeLibDir = nativeLibDir,
            filesDir = filesDir,
            openAsset = { null },
            primaryAbiProvider = { "arm64-v8a" }
        )

        val result = manager.executeInteractive(
            language = "c",
            code = "int main(){return 0;}",
            files = mapOf(
                "main.c" to "#include \"helper.h\"\nint main(){return 0;}",
                "helper.h" to "#define X 1\n"
            ),
            entry = "main.c",
            workspaceDir = workspaceDir,
            timeoutMs = 5_000L
        )

        assertTrue(result is CustomRunnerResult.Completed)
        val completed = result as CustomRunnerResult.Completed
        assertEquals(0, completed.exitCode)
        assertTrue(completed.stdout.contains("EXISTING_DATA"))
        val persisted = File(workspaceDir, "created_by_fopen.txt")
        assertTrue("Expected file created in workspaceDir to persist after run", persisted.isFile)
        assertEquals("WRITTEN_OK", persisted.readText(StandardCharsets.UTF_8))
    }

    @Test
    fun `executeInteractive caps live output at 128 KB with single notice and kills flood above 512 KB`() = runBlocking {
        val nativeLibDir = tempFolder.newFolder("nativeLibsFlood")
        val filesDir = tempFolder.newFolder("filesFlood")

        // Shell stub simulating an infinite printf loop (> 512 KB output)
        val floodStub = File(nativeLibDir, OfflineRuntimeManager.PYTHON_BINARY_NAME)
        floodStub.writeText(
            """
            #!/bin/sh
            LINE="0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
            while true; do
              printf '%s%s%s%s%s%s%s%s\n' "${'$'}LINE" "${'$'}LINE" "${'$'}LINE" "${'$'}LINE" "${'$'}LINE" "${'$'}LINE" "${'$'}LINE" "${'$'}LINE"
            done
            """.trimIndent() + "\n",
            StandardCharsets.UTF_8
        )
        floodStub.setExecutable(true)

        val manager = OfflineRuntimeManager(
            nativeLibDir = nativeLibDir,
            filesDir = filesDir,
            openAsset = { null }
        )

        val emittedChunks = Collections.synchronizedList(mutableListOf<String>())
        val statuses = Collections.synchronizedList(mutableListOf<String>())

        val result = manager.executeInteractive(
            language = "python",
            code = "while True: print('x')",
            timeoutMs = 15_000L,
            onStatus = { statuses.add(it) },
            onOutput = { chunk, _ -> emittedChunks.add(chunk) }
        )

        assertTrue(result is CustomRunnerResult.Completed)
        val completed = result as CustomRunnerResult.Completed
        assertEquals(-15, completed.exitCode)
        assertFalse(completed.timedOut)

        val combinedLive = emittedChunks.joinToString("")
        val notice = "[Output truncated at 128 KB]"
        val noticeOccurrences = Regex(Regex.escape(notice)).findAll(combinedLive).count()
        assertEquals("Expected truncation notice exactly once", 1, noticeOccurrences)
        assertTrue(
            "Expected live emitted output to be capped near 128 KB + notice, got ${combinedLive.length}",
            combinedLive.length <= OfflineRuntimeManager.MAX_LIVE_EMIT_CHARS + OfflineRuntimeManager.OUTPUT_TRUNCATED_NOTICE.length
        )
        assertTrue(statuses.any { it.contains("512 KB") })
    }

    @Test
    fun `resolveInteractiveRunnerTargetHttp follows strict 3-tier priority`() = runBlocking {
        val azureDefault = "https://runner.65-52-164-114.sslip.io"
        val customRemote = "https://my-runner.example.com"
        val unusedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val unreachableVeanter = "http://127.0.0.1:$unusedPort"

        // Start a mock Veanter local health server
        val veanterServer = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val veanterUrl = "http://127.0.0.1:${veanterServer.localPort}"
        val serverThread = thread(isDaemon = true) {
            runCatching {
                while (!veanterServer.isClosed) {
                    veanterServer.accept().use { socket ->
                        socket.getInputStream().bufferedReader().readLine()
                        val response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\n\r\n{\"app\":\"veanter\"}"
                        socket.getOutputStream().write(response.toByteArray(StandardCharsets.UTF_8))
                        socket.getOutputStream().flush()
                    }
                }
            }
        }

        try {
            // Tier 1: Explicit custom third-party runner beats Veanter & Offline
            val tier1 = ExecutionRuntimeManager.resolveInteractiveRunnerTargetHttp(
                okHttpClient = client,
                configuredRunnerUrl = customRemote,
                defaultCloudRunnerUrl = azureDefault,
                veanterBaseUrl = veanterUrl,
                language = "c",
                isSingleFile = true,
                preferOfflineRunner = true,
                isDeviceOnline = true,
                isBuiltInOfflineSupported = { true }
            )
            assertNotNull(tier1)
            assertEquals(RunnerBackendKind.CUSTOM_REMOTE, tier1!!.backendKind)
            assertFalse(tier1.isVeanterLocal)
            assertFalse(tier1.isBuiltInOffline)

            // Tier 2: Veanter local runner beats Offline & Cloud
            val tier2 = ExecutionRuntimeManager.resolveInteractiveRunnerTargetHttp(
                okHttpClient = client,
                configuredRunnerUrl = azureDefault,
                defaultCloudRunnerUrl = azureDefault,
                veanterBaseUrl = veanterUrl,
                language = "python",
                isSingleFile = true,
                preferOfflineRunner = true,
                isDeviceOnline = true,
                isBuiltInOfflineSupported = { true }
            )
            assertNotNull(tier2)
            assertEquals(RunnerBackendKind.VEANTER_LOCAL, tier2!!.backendKind)
            assertTrue(tier2.isVeanterLocal)
            assertFalse(tier2.isBuiltInOffline)

            // Tier 3a: Built-in Offline wins when online + preferOfflineRunner + single-file
            val tier3Prefer = ExecutionRuntimeManager.resolveInteractiveRunnerTargetHttp(
                okHttpClient = client,
                configuredRunnerUrl = azureDefault,
                defaultCloudRunnerUrl = azureDefault,
                veanterBaseUrl = unreachableVeanter,
                language = "c",
                isSingleFile = true,
                preferOfflineRunner = true,
                isDeviceOnline = true,
                isBuiltInOfflineSupported = { true }
            )
            assertNotNull(tier3Prefer)
            assertEquals(RunnerBackendKind.BUILT_IN_OFFLINE, tier3Prefer!!.backendKind)
            assertTrue(tier3Prefer.isBuiltInOffline)

            // Tier 3b: Built-in Offline wins when device is offline even if preferOfflineRunner is false
            val tier3Offline = ExecutionRuntimeManager.resolveInteractiveRunnerTargetHttp(
                okHttpClient = client,
                configuredRunnerUrl = azureDefault,
                defaultCloudRunnerUrl = azureDefault,
                veanterBaseUrl = unreachableVeanter,
                language = "python",
                isSingleFile = false,
                preferOfflineRunner = false,
                isDeviceOnline = false,
                isBuiltInOfflineSupported = { true }
            )
            assertNotNull(tier3Offline)
            assertEquals(RunnerBackendKind.BUILT_IN_OFFLINE, tier3Offline!!.backendKind)
            assertTrue(tier3Offline.isBuiltInOffline)

            // Tier 4a: Falls back to Cloud when online + preferOfflineRunner = false
            val tier4Cloud = ExecutionRuntimeManager.resolveInteractiveRunnerTargetHttp(
                okHttpClient = client,
                configuredRunnerUrl = azureDefault,
                defaultCloudRunnerUrl = azureDefault,
                veanterBaseUrl = unreachableVeanter,
                language = "c",
                isSingleFile = true,
                preferOfflineRunner = false,
                isDeviceOnline = true,
                isBuiltInOfflineSupported = { true }
            )
            assertNotNull(tier4Cloud)
            assertEquals(RunnerBackendKind.CODEVEAN_CLOUD, tier4Cloud!!.backendKind)
            assertFalse(tier4Cloud.isBuiltInOffline)

            // Tier 4b: Falls back to Cloud when binary is not bundled in APK
            val tier4NoBinary = ExecutionRuntimeManager.resolveInteractiveRunnerTargetHttp(
                okHttpClient = client,
                configuredRunnerUrl = azureDefault,
                defaultCloudRunnerUrl = azureDefault,
                veanterBaseUrl = unreachableVeanter,
                language = "c",
                isSingleFile = true,
                preferOfflineRunner = true,
                isDeviceOnline = true,
                isBuiltInOfflineSupported = { false }
            )
            assertNotNull(tier4NoBinary)
            assertEquals(RunnerBackendKind.CODEVEAN_CLOUD, tier4NoBinary!!.backendKind)
            assertFalse(tier4NoBinary.isBuiltInOffline)
        } finally {
            runCatching { veanterServer.close() }
            serverThread.join(1000L)
        }
    }

    @Test
    fun `ensureCRuntimePrepared cleans stale marker re-extracts when stdio h is missing and omits marker if still absent`() {
        val nativeLibDir = tempFolder.newFolder("nativeLibsStale")
        val filesDir = tempFolder.newFolder("filesStale")
        val offlineCDir = File(filesDir, "offline_c").apply { mkdirs() }
        val staleMarker = File(offlineCDir, ".extracted_v99").apply { writeText("v99") }
        val staleTrash = File(offlineCDir, "include/stale_only.h").apply {
            parentFile?.mkdirs()
            writeText("// stale")
        }

        val tarWithStdio = buildTarGz(
            linkedMapOf(
                "include/stdio.h" to "/* restored stdio */\n",
                "include/sys/cdefs.h" to "/* cdefs */\n"
            )
        )

        var returnAsset = false
        val manager = OfflineRuntimeManager(
            nativeLibDir = nativeLibDir,
            filesDir = filesDir,
            openAsset = { name ->
                if (returnAsset && name == OfflineRuntimeManager.OFFLINE_C_ASSET_NAME) {
                    ByteArrayInputStream(tarWithStdio)
                } else {
                    null
                }
            },
            runtimeVersionTag = "v99"
        )

        // First call with missing asset must delete stale marker & stale headers, and NOT recreate marker
        manager.ensureCRuntimePrepared()
        assertFalse(staleMarker.isFile)
        assertFalse(staleTrash.exists())
        assertFalse(File(offlineCDir, "include/stdio.h").isFile)

        // Second call once asset is present restores stdio.h and writes marker
        returnAsset = true
        manager.ensureCRuntimePrepared()
        assertTrue(staleMarker.isFile)
        assertTrue(File(offlineCDir, "include/stdio.h").isFile)
        assertTrue(File(offlineCDir, "include/sys/cdefs.h").isFile)
    }

    @Test
    fun `executeInteractive returns Failure for C when stdio h is missing after prepare`() = runBlocking {
        val nativeLibDir = tempFolder.newFolder("nativeLibsMissingHdr")
        val filesDir = tempFolder.newFolder("filesMissingHdr")
        val fakeTcc = File(nativeLibDir, OfflineRuntimeManager.TINYCC_BINARY_NAME).apply {
            writeText("#!/bin/sh\necho SHOULD_NOT_RUN\n", StandardCharsets.UTF_8)
            setExecutable(true)
        }
        assertTrue(fakeTcc.canExecute())

        val manager = OfflineRuntimeManager(
            nativeLibDir = nativeLibDir,
            filesDir = filesDir,
            openAsset = { null }
        )

        val result = manager.executeInteractive(
            language = "c",
            code = "#include <stdio.h>\nint main(){return 0;}"
        )
        assertTrue("Expected Failure when stdio.h is missing, got $result", result is CustomRunnerResult.Failure)
        assertTrue((result as CustomRunnerResult.Failure).message.contains("stdio.h"))
    }

    @Test
    fun `extractTarGzSafely handles PAX global headers and confined symlinks without aborting`() {
        val destDir = tempFolder.newFolder("tarEdgeCases")
        val tarOut = ByteArrayOutputStream()

        // 1. PAX global extended header ('g')
        writeTarRawEntry(tarOut, "pax_global_header", 'g', "52 comment=git\n".toByteArray(StandardCharsets.UTF_8))
        // 2. Confined symlink ('2') before target file: include/stdio_alias.h -> stdio.h
        writeTarRawEntry(tarOut, "./include/stdio_alias.h", '2', ByteArray(0), linkName = "stdio.h")
        // 3. Escaping symlink ('2') that must be ignored
        writeTarRawEntry(tarOut, "include/evil_link.h", '2', ByteArray(0), linkName = "../../../etc/passwd")
        // 4. Nested regular file ('0')
        writeTarRawEntry(tarOut, "./include/stdio.h", '0', "/* real stdio */\n".toByteArray(StandardCharsets.UTF_8))
        tarOut.write(ByteArray(1024))

        val gzOut = ByteArrayOutputStream()
        GZIPOutputStream(gzOut).use { it.write(tarOut.toByteArray()) }

        OfflineRuntimeManager.extractTarGzSafely(ByteArrayInputStream(gzOut.toByteArray()), destDir)

        val extractedStdio = File(destDir, "include/stdio.h")
        val extractedAlias = File(destDir, "include/stdio_alias.h")
        assertTrue(extractedStdio.isFile)
        assertTrue(extractedAlias.isFile)
        assertEquals("/* real stdio */\n", extractedAlias.readText(StandardCharsets.UTF_8))
        assertFalse(File(destDir, "include/evil_link.h").exists())
    }

    private fun buildZip(entries: Map<String, String>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            entries.forEach { (path, content) ->
                zos.putNextEntry(ZipEntry(path))
                zos.write(content.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun buildTarGz(entries: Map<String, String>): ByteArray {
        val tarOut = ByteArrayOutputStream()
        entries.forEach { (name, content) ->
            writeTarRawEntry(tarOut, name, '0', content.toByteArray(StandardCharsets.UTF_8))
        }
        tarOut.write(ByteArray(1024))

        val gzOut = ByteArrayOutputStream()
        GZIPOutputStream(gzOut).use { it.write(tarOut.toByteArray()) }
        return gzOut.toByteArray()
    }

    private fun writeTarRawEntry(
        tarOut: ByteArrayOutputStream,
        name: String,
        typeFlag: Char,
        data: ByteArray,
        linkName: String = ""
    ) {
        val header = ByteArray(512)
        val nameBytes = name.toByteArray(StandardCharsets.UTF_8)
        System.arraycopy(nameBytes, 0, header, 0, minOf(nameBytes.size, 100))
        writeOctal(header, 100, 8, 0b110_100_100) // 0644
        writeOctal(header, 108, 8, 0)
        writeOctal(header, 116, 8, 0)
        writeOctal(header, 124, 12, data.size.toLong())
        writeOctal(header, 136, 12, 0)
        for (i in 148 until 156) header[i] = ' '.code.toByte()
        header[156] = typeFlag.code.toByte()
        if (linkName.isNotEmpty()) {
            val linkBytes = linkName.toByteArray(StandardCharsets.UTF_8)
            System.arraycopy(linkBytes, 0, header, 157, minOf(linkBytes.size, 100))
        }
        "ustar\u0000".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 257)
        "00".toByteArray(StandardCharsets.US_ASCII).copyInto(header, 263)
        var checksum = 0L
        for (b in header) checksum += (b.toInt() and 0xFF)
        writeOctal(header, 148, 7, checksum)
        header[155] = ' '.code.toByte()

        tarOut.write(header)
        if (data.isNotEmpty()) {
            tarOut.write(data)
            val pad = (512 - (data.size % 512)) % 512
            if (pad > 0) tarOut.write(ByteArray(pad))
        }
    }

    private fun writeOctal(buf: ByteArray, offset: Int, length: Int, value: Long) {
        val oct = java.lang.Long.toOctalString(value).padStart(length - 1, '0')
        val bytes = oct.takeLast(length - 1).toByteArray(StandardCharsets.US_ASCII)
        bytes.copyInto(buf, offset)
        buf[offset + length - 1] = 0
    }
}
