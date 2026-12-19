package com.sidvean.codevean.core.data.runtime

import android.app.PendingIntent
import android.os.Build
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileNode
import com.sidvean.codevean.core.util.suspendRunCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.Locale

internal object RuntimeProjectDetector {
    private val IGNORED_SCAN_DIRS = setOf(".git", ".gradle", "build", "node_modules", ".idea")
    private val RUNNER_SKIP_DIRS = setOf(".git", "build", "node_modules")
    private val C_RUNNER_EXTENSIONS = setOf("c", "h")
    private val CPP_RUNNER_EXTENSIONS = setOf("cpp", "cc", "cxx", "c", "h", "hh", "hpp")
    private val PYTHON_RUNNER_EXTENSIONS = setOf("py", "txt", "json", "csv")
    private val JAVA_RUNNER_EXTENSIONS = setOf("java")
    private val JS_RUNNER_EXTENSIONS = setOf("js", "mjs", "cjs", "json")

    private val WORKFLOW_PATH_REGEX = Regex(
        """\.github/workflows/[A-Za-z0-9._\-]+\.ya?ml""",
        RegexOption.IGNORE_CASE
    )
    private val WORKFLOW_DISPATCH_TRIGGER_REGEX = Regex(
        """(?i)workflow\s+does\s+not\s+have\s+['"]?workflow_dispatch['"]?\s+trigger"""
    )
    private val HTTP_422_WORKFLOW_REGEX = Regex(
        """(?i)(?:http\s*422|status\s*(?:code\s*)?422|\(422\)|error\s*422|api\s*422|422\s+unprocessable|workflow[^:\n]*\b422\b|\b422\b[^:\n]*workflow)"""
    )
    private val STANDALONE_422_REGEX = Regex("""(?<![:\w])422(?![:\w])""")
    private val PYTHON_TRACEBACK_FILE_REGEX = Regex(
        """File\s+"([^"\r\n]+\.py)",\s*line\s+(\d+)""",
        RegexOption.IGNORE_CASE
    )
    private val COMPILER_FILE_LINE_REGEX = Regex(
        """(?:file://)?((?:[A-Za-z]:)?[A-Za-z0-9_./\\\-]+\.(?:kt|kts|java|c|cc|cpp|cxx|h|hh|hpp|py)):(\d+)(?::\d+)?""",
        RegexOption.IGNORE_CASE
    )
    private val JVM_STACKTRACE_FILE_LINE_REGEX = Regex(
        """\(([A-Za-z0-9_.\-]+\.(?:kt|java)):(\d+)\)"""
    )

    fun computeTermuxPendingIntentFlags(sdkInt: Int = Build.VERSION.SDK_INT): Int {
        var flags = PendingIntent.FLAG_UPDATE_CURRENT
        if (sdkInt >= Build.VERSION_CODES.S) {
            flags = flags or PendingIntent.FLAG_MUTABLE
        }
        if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            flags = flags or PendingIntent.FLAG_ALLOW_UNSAFE_IMPLICIT_INTENT
        }
        return flags
    }

    fun normalizePreviewRelativePath(raw: String?): String? {
        if (raw == null) return null
        var cleaned = raw.trim().replace('\\', '/')
        while (cleaned.startsWith("./") || cleaned.startsWith("/")) {
            cleaned = when {
                cleaned.startsWith("./") -> cleaned.removePrefix("./")
                cleaned.startsWith("/") -> cleaned.removePrefix("/")
                else -> cleaned
            }
        }
        return cleaned.takeIf { it.isNotEmpty() }
    }

    private fun isDeprioritizedWebAssetPath(relativePath: String): Boolean {
        val segments = relativePath.replace('\\', '/').trim('/').split('/')
        if (segments.size <= 1) return false
        val parentSegments = segments.dropLast(1)
        return parentSegments.any { seg ->
            seg.equals("dist", ignoreCase = true) ||
                seg.equals("node_modules", ignoreCase = true) ||
                seg.equals("build", ignoreCase = true) ||
                seg.equals(".git", ignoreCase = true)
        }
    }

    suspend fun resolveWebPreviewForWorkspace(
        workspaceFileManager: WorkspaceFileManager,
        localWebPreviewServer: LocalWebPreviewServer,
        workspacePath: String,
        activeFilePath: String? = null
    ): WebPreviewHandle? {
        val tree = suspendRunCatching {
            workspaceFileManager.listWorkspaceTree(workspacePath)
        }.getOrDefault(emptyList())

        val normalizedActive = normalizePreviewRelativePath(activeFilePath)
        val activeIsHtml = normalizedActive != null && (
            normalizedActive.endsWith(".html", ignoreCase = true) ||
                normalizedActive.endsWith(".htm", ignoreCase = true)
            )

        val filesOnly = tree.filterNot { it.isDirectory }
        val preferredIndexHtml = filesOnly
            .filter { it.name.equals("index.html", ignoreCase = true) }
            .sortedWith(
                compareBy<WorkspaceFileNode> {
                    val norm = normalizePreviewRelativePath(it.relativePath).orEmpty()
                    when {
                        norm.equals("index.html", ignoreCase = true) -> 0
                        isDeprioritizedWebAssetPath(norm) -> 2
                        else -> 1
                    }
                }.thenBy { it.depth }.thenBy { it.relativePath.length }
            )
            .firstOrNull()

        val targetFile = when {
            activeIsHtml -> {
                filesOnly.firstOrNull {
                    normalizePreviewRelativePath(it.relativePath)
                        .equals(normalizedActive, ignoreCase = true)
                } ?: preferredIndexHtml
            }
            else -> {
                preferredIndexHtml ?: filesOnly
                    .filter {
                        it.name.endsWith(".html", ignoreCase = true) ||
                            it.name.endsWith(".htm", ignoreCase = true)
                    }
                    .sortedWith(
                        compareBy<WorkspaceFileNode> {
                            if (isDeprioritizedWebAssetPath(it.relativePath)) 1 else 0
                        }.thenBy { it.depth }.thenBy { it.relativePath.length }
                    )
                    .firstOrNull()
            }
        } ?: return null

        val html = suspendRunCatching {
            workspaceFileManager.readFileText(workspacePath, targetFile.relativePath)
        }.getOrNull() ?: return null
        val workspaceDir = File(workspacePath)
        val serverUrl = withContext(Dispatchers.IO) {
            try {
                val port = localWebPreviewServer.ensureStarted(workspaceDir)
                LocalWebPreviewServer.buildUrl(port, targetFile.relativePath)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                null
            }
        }
        val targetParentDir = File(workspacePath, targetFile.relativePath).parentFile
            ?: workspaceDir
        val baseUrl = serverUrl ?: targetParentDir.toURI().toString()
        return WebPreviewHandle(
            htmlContent = html,
            baseUrl = baseUrl,
            entryPath = targetFile.relativePath,
            serverUrl = serverUrl
        )
    }

    fun isAndroidGradleWorkspace(workspaceDir: File): Boolean {
        if (!workspaceDir.exists() || !workspaceDir.isDirectory) return false
        val markerRelativePaths = listOf(
            "build.gradle.kts",
            "build.gradle",
            "settings.gradle.kts",
            "settings.gradle",
            "app/build.gradle.kts",
            "app/build.gradle",
            "AndroidManifest.xml",
            "app/src/main/AndroidManifest.xml"
        )
        return markerRelativePaths.any { rel -> File(workspaceDir, rel).isFile }
    }

    fun resolveRuntime(
        activeFilePath: String?,
        workspaceDir: File,
        projectTemplate: String
    ): ExecutionRuntime {
        val activeExt = activeFilePath
            ?.trim()
            ?.replace('\\', '/')
            ?.substringAfterLast('/')
            ?.takeIf { '.' in it }
            ?.substringAfterLast('.')
            ?.lowercase()

        when (activeExt) {
            "c" -> return ExecutionRuntime.C_RUNNER
            "cpp", "cc", "cxx" -> return ExecutionRuntime.CPP_RUNNER
            "py" -> return ExecutionRuntime.PYTHON_RUNNER
            "sql" -> return ExecutionRuntime.SQL_RUNNER
            "js", "mjs" -> return ExecutionRuntime.JS_RUNNER
            "java" -> return if (isAndroidGradleWorkspace(workspaceDir)) {
                ExecutionRuntime.ANDROID_APK
            } else {
                ExecutionRuntime.JAVA_RUNNER
            }
            "html", "htm" -> return ExecutionRuntime.WEB_PREVIEW
            "txt" -> return ExecutionRuntime.TEXT_PREVIEW
            "md", "markdown" -> return ExecutionRuntime.MARKDOWN_PREVIEW
            "kt", "kts" -> return ExecutionRuntime.ANDROID_APK
        }

        if (workspaceDir.exists() && workspaceDir.isDirectory) {
            var hasIndexHtml = false
            var hasGradleOrManifest = isAndroidGradleWorkspace(workspaceDir)
            var hasCFile = false
            var hasCppFile = false
            var hasPyFile = false
            var hasSqlFile = false
            var hasJavaFile = false
            var hasJsFile = false
            var hasMarkdownFile = false
            var hasTextFile = false
            var scanned = 0

            workspaceDir.walkTopDown()
                .onEnter { dir -> dir == workspaceDir || dir.name !in IGNORED_SCAN_DIRS }
                .forEach { file ->
                    if (scanned >= 400) return@forEach
                    if (!file.isFile) return@forEach
                    scanned++
                    val name = file.name.lowercase()
                    when {
                        name == "index.html" -> hasIndexHtml = true
                        name == "build.gradle.kts" || name == "build.gradle" || name == "androidmanifest.xml" ->
                            hasGradleOrManifest = true
                        name.endsWith(".c") -> hasCFile = true
                        name.endsWith(".cpp") || name.endsWith(".cc") || name.endsWith(".cxx") ->
                            hasCppFile = true
                        name.endsWith(".py") -> hasPyFile = true
                        name.endsWith(".sql") -> hasSqlFile = true
                        name.endsWith(".java") -> hasJavaFile = true
                        name.endsWith(".js") || name.endsWith(".mjs") -> hasJsFile = true
                        name.endsWith(".md") || name.endsWith(".markdown") -> hasMarkdownFile = true
                        name.endsWith(".txt") -> hasTextFile = true
                    }
                }

            when {
                hasIndexHtml -> return ExecutionRuntime.WEB_PREVIEW
                hasGradleOrManifest -> return ExecutionRuntime.ANDROID_APK
                hasCFile -> return ExecutionRuntime.C_RUNNER
                hasCppFile -> return ExecutionRuntime.CPP_RUNNER
                hasPyFile -> return ExecutionRuntime.PYTHON_RUNNER
                hasSqlFile -> return ExecutionRuntime.SQL_RUNNER
                hasJavaFile -> return ExecutionRuntime.JAVA_RUNNER
                hasJsFile -> return ExecutionRuntime.JS_RUNNER
                hasMarkdownFile -> return ExecutionRuntime.MARKDOWN_PREVIEW
                hasTextFile -> return ExecutionRuntime.TEXT_PREVIEW
            }
        }

        return resolveRuntimeFromTemplate(projectTemplate)
    }

    fun resolveRuntimeFromExtensionOrTemplate(
        activeFilePath: String?,
        projectTemplate: String
    ): ExecutionRuntime {
        val activeExt = activeFilePath
            ?.trim()
            ?.replace('\\', '/')
            ?.substringAfterLast('/')
            ?.takeIf { '.' in it }
            ?.substringAfterLast('.')
            ?.lowercase()

        return when (activeExt) {
            "c" -> ExecutionRuntime.C_RUNNER
            "cpp", "cc", "cxx" -> ExecutionRuntime.CPP_RUNNER
            "py" -> ExecutionRuntime.PYTHON_RUNNER
            "sql" -> ExecutionRuntime.SQL_RUNNER
            "js", "mjs" -> ExecutionRuntime.JS_RUNNER
            "java" -> ExecutionRuntime.JAVA_RUNNER
            "html", "htm" -> ExecutionRuntime.WEB_PREVIEW
            "txt" -> ExecutionRuntime.TEXT_PREVIEW
            "md", "markdown" -> ExecutionRuntime.MARKDOWN_PREVIEW
            "kt", "kts" -> ExecutionRuntime.ANDROID_APK
            else -> resolveRuntimeFromTemplate(projectTemplate)
        }
    }

    fun resolveRuntimeFromTemplate(projectTemplate: String): ExecutionRuntime =
        when (projectTemplate.trim().lowercase()) {
            "c" -> ExecutionRuntime.C_RUNNER
            "cpp", "c++" -> ExecutionRuntime.CPP_RUNNER
            "python", "py" -> ExecutionRuntime.PYTHON_RUNNER
            "java" -> ExecutionRuntime.JAVA_RUNNER
            "js", "javascript", "node", "nodejs" -> ExecutionRuntime.JS_RUNNER
            "sql" -> ExecutionRuntime.SQL_RUNNER
            "web", "html" -> ExecutionRuntime.WEB_PREVIEW
            else -> ExecutionRuntime.ANDROID_APK
        }

    fun buildTermuxCRunCommand(relativeFilePath: String): String {
        val escaped = escapeForDoubleQuotes(relativeFilePath)
        return """if ! command -v clang >/dev/null 2>&1; then echo "clang is not installed in Termux. Run: pkg install clang" >&2; exit 127; fi; OUT="${'$'}(mktemp "${'$'}{TMPDIR:-/tmp}/codevean_c_XXXXXX")" || exit 1; trap 'rm -f "${'$'}OUT"' EXIT; clang "$escaped" -o "${'$'}OUT" && "${'$'}OUT""""
    }

    fun buildTermuxPythonRunCommand(relativeFilePath: String): String {
        val escaped = escapeForDoubleQuotes(relativeFilePath)
        return """if ! command -v python3 >/dev/null 2>&1; then echo "python3 is not installed in Termux. Run: pkg install python" >&2; exit 127; fi; python3 "$escaped""""
    }

    private fun escapeForDoubleQuotes(raw: String): String =
        raw.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("$", "\\$")
            .replace("`", "\\`")

    fun normalizeRunnerRelativePath(raw: String): String? {
        var cleaned = raw.trim().replace('\\', '/')
        while (cleaned.startsWith("./") || cleaned.startsWith("/")) {
            cleaned = when {
                cleaned.startsWith("./") -> cleaned.removePrefix("./")
                cleaned.startsWith("/") -> cleaned.removePrefix("/")
                else -> cleaned
            }
        }
        if (cleaned.isEmpty()) return null
        val segments = cleaned.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
        return segments.joinToString("/")
    }

    fun isRunnerWorkspaceFileEligible(
        relativePath: String,
        runtime: ExecutionRuntime
    ): Boolean {
        val normalized = normalizeRunnerRelativePath(relativePath) ?: return false
        val segments = normalized.split('/')
        if (segments.dropLast(1).any { it.lowercase(Locale.US) in RUNNER_SKIP_DIRS }) {
            return false
        }
        val fileName = segments.last()
        val dotIndex = fileName.lastIndexOf('.')
        if (dotIndex <= 0 || dotIndex == fileName.lastIndex) return false
        val ext = fileName.substring(dotIndex + 1).lowercase(Locale.US)
        return when (runtime) {
            ExecutionRuntime.C_RUNNER -> ext in C_RUNNER_EXTENSIONS
            ExecutionRuntime.CPP_RUNNER -> ext in CPP_RUNNER_EXTENSIONS
            ExecutionRuntime.PYTHON_RUNNER -> ext in PYTHON_RUNNER_EXTENSIONS
            ExecutionRuntime.JAVA_RUNNER -> ext in JAVA_RUNNER_EXTENSIONS
            ExecutionRuntime.JS_RUNNER -> ext in JS_RUNNER_EXTENSIONS
            else -> false
        }
    }

    fun applyCustomRunnerPayloadCaps(
        files: Map<String, String>,
        entry: String = "",
        maxFiles: Int = ExecutionRuntimeManager.CUSTOM_RUNNER_MAX_FILES,
        maxTotalBytes: Int = ExecutionRuntimeManager.CUSTOM_RUNNER_MAX_TOTAL_BYTES
    ): Map<String, String> {
        if (files.isEmpty() || maxFiles <= 0 || maxTotalBytes <= 0) return emptyMap()
        val normalizedMap = LinkedHashMap<String, String>()
        files.forEach { (rawPath, content) ->
            val norm = normalizeRunnerRelativePath(rawPath) ?: return@forEach
            normalizedMap[norm] = content
        }
        if (normalizedMap.isEmpty()) return emptyMap()

        val normalizedEntry = normalizeRunnerRelativePath(entry)
        val result = LinkedHashMap<String, String>()
        var totalBytes = 0

        fun tryAdd(path: String, content: String) {
            if (result.size >= maxFiles) return
            val byteCount = content.toByteArray(Charsets.UTF_8).size
            if (totalBytes + byteCount > maxTotalBytes) return
            result[path] = content
            totalBytes += byteCount
        }

        if (normalizedEntry != null && normalizedMap.containsKey(normalizedEntry)) {
            tryAdd(normalizedEntry, normalizedMap.getValue(normalizedEntry))
        }

        normalizedMap.keys.sorted().forEach { path ->
            if (result.size >= maxFiles) return@forEach
            if (path == normalizedEntry) return@forEach
            tryAdd(path, normalizedMap.getValue(path))
        }
        return result
    }

    fun buildCustomRunnerPayloadJson(
        language: String,
        code: String,
        stdin: String = "",
        files: Map<String, String> = emptyMap(),
        entry: String = ""
    ): String {
        val cappedFiles = applyCustomRunnerPayloadCaps(files = files, entry = entry)
        val normalizedEntry = normalizeRunnerRelativePath(entry)
        return buildJsonObject {
            put("language", language)
            put("code", code)
            put("stdin", stdin)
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

    fun collectCustomRunnerWorkspaceFiles(
        workspaceDir: File,
        runtime: ExecutionRuntime,
        activeEntryPath: String,
        activeEntryContent: String,
        openTabBuffers: Map<String, String> = emptyMap(),
        maxFiles: Int = ExecutionRuntimeManager.CUSTOM_RUNNER_MAX_FILES,
        maxTotalBytes: Int = ExecutionRuntimeManager.CUSTOM_RUNNER_MAX_TOTAL_BYTES
    ): Map<String, String> {
        val normalizedBuffers = LinkedHashMap<String, String>()
        openTabBuffers.forEach { (rawPath, content) ->
            val norm = normalizeRunnerRelativePath(rawPath) ?: return@forEach
            normalizedBuffers[norm] = content
        }
        val normalizedEntry = normalizeRunnerRelativePath(activeEntryPath)
        val collected = LinkedHashMap<String, String>()

        if (normalizedEntry != null) {
            collected[normalizedEntry] = activeEntryContent
        }

        normalizedBuffers.forEach { (path, content) ->
            if (path != normalizedEntry && isRunnerWorkspaceFileEligible(path, runtime)) {
                collected[path] = content
            }
        }

        if (workspaceDir.exists() && workspaceDir.isDirectory) {
            val canonicalRoot = workspaceDir.canonicalFile
            workspaceDir.walkTopDown()
                .onEnter { dir ->
                    dir == workspaceDir || dir.name.lowercase(Locale.US) !in RUNNER_SKIP_DIRS
                }
                .forEach { file ->
                    if (!file.isFile) return@forEach
                    val relRaw = runCatching {
                        file.canonicalFile.relativeTo(canonicalRoot).invariantSeparatorsPath
                    }.getOrNull() ?: return@forEach
                    val relPath = normalizeRunnerRelativePath(relRaw) ?: return@forEach
                    if (relPath in collected) return@forEach
                    if (!isRunnerWorkspaceFileEligible(relPath, runtime)) return@forEach

                    val len = file.length()
                    if (len < 0L || len > maxTotalBytes.toLong()) return@forEach
                    val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@forEach
                    if (isLikelyBinaryBytes(bytes)) return@forEach
                    collected[relPath] = bytes.toString(Charsets.UTF_8)
                }
        }

        return applyCustomRunnerPayloadCaps(
            files = collected,
            entry = normalizedEntry.orEmpty(),
            maxFiles = maxFiles,
            maxTotalBytes = maxTotalBytes
        )
    }

    private fun isLikelyBinaryBytes(bytes: ByteArray): Boolean {
        val limit = minOf(bytes.size, 4096)
        for (i in 0 until limit) {
            if (bytes[i] == 0.toByte()) return true
        }
        return false
    }

    fun isWorkflowDispatchTriggerError(
        errorText: String,
        activeWorkflowPath: String? = null,
        resolvedRuntime: ExecutionRuntime? = null
    ): Boolean {
        if (errorText.isBlank()) return false
        if (WORKFLOW_DISPATCH_TRIGGER_REGEX.containsMatchIn(errorText)) return true
        if (HTTP_422_WORKFLOW_REGEX.containsMatchIn(errorText)) return true
        val isWorkflowContext = errorText.contains("workflow_dispatch", ignoreCase = true) ||
            errorText.contains("github actions", ignoreCase = true) ||
            !activeWorkflowPath.isNullOrBlank() ||
            resolvedRuntime == ExecutionRuntime.ANDROID_APK
        return isWorkflowContext && STANDALONE_422_REGEX.containsMatchIn(errorText)
    }

    fun resolveActiveWorkflowPath(
        errorText: String,
        activeWorkflowPath: String? = null,
        workspacePath: String? = null
    ): String? {
        normalizeWorkflowPath(activeWorkflowPath)?.let { return it }
        WORKFLOW_PATH_REGEX.find(errorText)?.value?.let { match ->
            normalizeWorkflowPath(match)?.let { return it }
        }
        if (!workspacePath.isNullOrBlank()) {
            val workflowsDir = File(workspacePath, ".github/workflows")
            if (workflowsDir.isDirectory) {
                val yamlFiles = workflowsDir.listFiles()
                    ?.filter {
                        it.isFile && (it.name.endsWith(".yml", ignoreCase = true) ||
                            it.name.endsWith(".yaml", ignoreCase = true))
                    }
                    ?.sortedBy { it.name.lowercase(Locale.US) }
                    .orEmpty()
                val preferred = yamlFiles.firstOrNull { f ->
                    val lower = f.name.lowercase(Locale.US)
                    lower.contains("apk") || lower.contains("android") || lower.contains("build")
                } ?: yamlFiles.firstOrNull()
                if (preferred != null) {
                    return ".github/workflows/${preferred.name}"
                }
            }
        }
        return null
    }

    private fun normalizeWorkflowPath(raw: String?): String? {
        val cleaned = raw?.trim()?.replace('\\', '/')?.removePrefix("./")?.removePrefix("/")
            ?.takeIf { it.isNotEmpty() } ?: return null
        if (cleaned.contains("..")) return null
        return if (cleaned.startsWith(".github/workflows/", ignoreCase = true)) {
            ".github/workflows/" + cleaned.substringAfterLast('/')
        } else if (cleaned.endsWith(".yml", ignoreCase = true) || cleaned.endsWith(".yaml", ignoreCase = true)) {
            ".github/workflows/${cleaned.substringAfterLast('/')}"
        } else {
            null
        }
    }

    fun extractErrorFileReferences(
        errorText: String,
        workspacePath: String? = null,
        candidateRelativePaths: List<String> = emptyList(),
        maxHints: Int = ExecutionRuntimeManager.MAX_FIX_WITH_CORE_FILE_HINTS
    ): List<ErrorFileHint> {
        if (errorText.isBlank() || maxHints <= 0) return emptyList()

        val normalizedRootPrefixes = buildList {
            if (!workspacePath.isNullOrBlank()) {
                val rawNorm = workspacePath.replace('\\', '/').trimEnd('/') + "/"
                add(rawNorm)
                runCatching { File(workspacePath).canonicalPath }.getOrNull()?.let { canonical ->
                    val canonNorm = canonical.replace('\\', '/').trimEnd('/') + "/"
                    if (canonNorm != rawNorm) add(canonNorm)
                }
            }
        }
        val cleanCandidates = candidateRelativePaths
            .mapNotNull { it.trim().replace('\\', '/').removePrefix("./").takeIf { p -> p.isNotEmpty() } }
            .distinct()

        val found = linkedMapOf<String, ErrorFileHint>()

        fun recordCandidate(rawPath: String, lineNum: Int?) {
            if (found.size >= maxHints) return
            val normalized = normalizeExtractedFilePath(
                rawPath = rawPath,
                rootPrefixes = normalizedRootPrefixes,
                workspacePath = workspacePath,
                candidateRelativePaths = cleanCandidates
            ) ?: return
            val key = normalized.lowercase(Locale.US)
            val existing = found[key]
            if (existing == null) {
                found[key] = ErrorFileHint(path = normalized, line = lineNum)
            } else if (existing.line == null && lineNum != null) {
                found[key] = existing.copy(line = lineNum)
            }
        }

        PYTHON_TRACEBACK_FILE_REGEX.findAll(errorText).forEach { match ->
            recordCandidate(
                rawPath = match.groupValues[1],
                lineNum = match.groupValues[2].toIntOrNull()
            )
        }
        COMPILER_FILE_LINE_REGEX.findAll(errorText).forEach { match ->
            recordCandidate(
                rawPath = match.groupValues[1],
                lineNum = match.groupValues[2].toIntOrNull()
            )
        }
        JVM_STACKTRACE_FILE_LINE_REGEX.findAll(errorText).forEach { match ->
            recordCandidate(
                rawPath = match.groupValues[1],
                lineNum = match.groupValues[2].toIntOrNull()
            )
        }

        return found.values.take(maxHints)
    }

    private fun normalizeExtractedFilePath(
        rawPath: String,
        rootPrefixes: List<String>,
        workspacePath: String?,
        candidateRelativePaths: List<String>
    ): String? {
        var p = rawPath.trim()
            .removePrefix("file://")
            .replace('\\', '/')
        if (p.isEmpty() || p.startsWith("<")) return null

        var strippedWorkspaceRoot = false
        for (prefix in rootPrefixes) {
            if (p.startsWith(prefix, ignoreCase = false)) {
                p = p.removePrefix(prefix)
                strippedWorkspaceRoot = true
                break
            }
        }

        if (!strippedWorkspaceRoot && p.startsWith("/")) {
            val repoSubpath = Regex("""^/(?:home/runner/work/[^/]+/[^/]+|github/workspace)/(.+)$""")
                .find(p)
                ?.groupValues
                ?.getOrNull(1)
            if (!repoSubpath.isNullOrBlank()) {
                p = repoSubpath
            } else {
                val fileName = p.substringAfterLast('/')
                val matchedCandidate = candidateRelativePaths.firstOrNull {
                    it.equals(fileName, ignoreCase = true) || it.endsWith("/$fileName", ignoreCase = true)
                }
                if (matchedCandidate != null) {
                    p = matchedCandidate
                } else {
                    return null
                }
            }
        }

        p = p.removePrefix("./").trimStart('/')
        if (p.isEmpty() || p.contains("..")) return null

        if (!p.contains('/')) {
            val matchedCandidate = candidateRelativePaths.firstOrNull {
                it.equals(p, ignoreCase = true) || it.endsWith("/$p", ignoreCase = true)
            }
            if (matchedCandidate != null) {
                p = matchedCandidate
            } else if (!workspacePath.isNullOrBlank()) {
                val direct = File(workspacePath, p)
                if (!direct.isFile) {
                    return p
                }
            }
        }
        return p
    }

    fun buildSmartFixWithCorePrompt(
        errorSummary: String,
        allLogsText: String = errorSummary,
        workspacePath: String? = null,
        activeWorkflowPath: String? = null,
        targetFilePath: String? = null,
        activeFilePath: String? = null,
        resolvedRuntime: ExecutionRuntime? = null,
        preParsedFileHints: List<ErrorFileHint> = emptyList()
    ): String {
        val cleanSummary = CloudRunnerClient.redactBuiltInRunnerUrl(
            GitHubApiClient.redactSensitiveTokens(errorSummary.trim())
        ).take(4_000)
        val analysisText = buildString {
            append(errorSummary)
            if (allLogsText.isNotBlank() && allLogsText != errorSummary) {
                append('\n')
                append(allLogsText)
            }
        }

        if (isWorkflowDispatchTriggerError(analysisText, activeWorkflowPath, resolvedRuntime)) {
            val pinnedWorkflow = resolveActiveWorkflowPath(
                errorText = analysisText,
                activeWorkflowPath = activeWorkflowPath,
                workspacePath = workspacePath
            )
            return buildString {
                appendLine("GitHub Actions workflow dispatch failed (422 / missing `workflow_dispatch` trigger).")
                appendLine()
                if (pinnedWorkflow != null) {
                    appendLine("Target workflow file: `$pinnedWorkflow` (in `.github/workflows/`).")
                    appendLine("Inspect ONLY `$pinnedWorkflow` using `read_file` (do not scan other workspace files) and use `patch_file` to add `workflow_dispatch:` under `on:`.")
                } else {
                    appendLine("Target workflow directory: `.github/workflows/`.")
                    appendLine("List `.github/workflows/` with `list_files`, inspect ONLY the active workflow file with `read_file` (do not scan the rest of the workspace), and use `patch_file` to add `workflow_dispatch:` under `on:`.")
                }
                if (cleanSummary.isNotBlank()) {
                    appendLine()
                    appendLine("Error output:")
                    appendLine("```text")
                    appendLine(cleanSummary)
                    append("```")
                }
            }.trim()
        }

        val candidates = listOfNotNull(targetFilePath, activeFilePath)
        val combinedHints = linkedMapOf<String, ErrorFileHint>()
        val normalizedRootPrefixes = buildList {
            if (!workspacePath.isNullOrBlank()) {
                add(workspacePath.replace('\\', '/').trimEnd('/') + "/")
                runCatching { File(workspacePath).canonicalPath }.getOrNull()?.let { canon ->
                    add(canon.replace('\\', '/').trimEnd('/') + "/")
                }
            }
        }
        preParsedFileHints.forEach { hint ->
            if (combinedHints.size < ExecutionRuntimeManager.MAX_FIX_WITH_CORE_FILE_HINTS) {
                val norm = normalizeExtractedFilePath(
                    rawPath = hint.path,
                    rootPrefixes = normalizedRootPrefixes,
                    workspacePath = workspacePath,
                    candidateRelativePaths = candidates
                )
                if (norm != null) {
                    combinedHints.putIfAbsent(norm.lowercase(Locale.US), ErrorFileHint(norm, hint.line))
                }
            }
        }
        extractErrorFileReferences(
            errorText = analysisText,
            workspacePath = workspacePath,
            candidateRelativePaths = candidates,
            maxHints = ExecutionRuntimeManager.MAX_FIX_WITH_CORE_FILE_HINTS
        ).forEach { hint ->
            if (combinedHints.size < ExecutionRuntimeManager.MAX_FIX_WITH_CORE_FILE_HINTS) {
                val key = hint.path.lowercase(Locale.US)
                val existing = combinedHints[key]
                if (existing == null) {
                    combinedHints[key] = hint
                } else if (existing.line == null && hint.line != null) {
                    combinedHints[key] = existing.copy(line = hint.line)
                }
            }
        }

        val finalHints = combinedHints.values.take(ExecutionRuntimeManager.MAX_FIX_WITH_CORE_FILE_HINTS)
        if (finalHints.isNotEmpty()) {
            return buildString {
                appendLine("Fix this build/run error.")
                appendLine()
                appendLine("Referenced file(s) from error output:")
                finalHints.forEach { hint ->
                    val lineSuffix = hint.line?.let { " (line $it)" }.orEmpty()
                    appendLine("- `${hint.path}`$lineSuffix")
                }
                appendLine()
                if (finalHints.size == 1) {
                    val only = finalHints.first()
                    val aroundLine = only.line?.let { " around line $it" }.orEmpty()
                    appendLine("Open `${only.path}` immediately on Turn 1 with `read_file`$aroundLine (do not scan the entire workspace), diagnose the root cause, and apply a targeted fix with `patch_file`.")
                } else {
                    val pathList = finalHints.joinToString(", ") { "`${it.path}`" }
                    appendLine("Open $pathList immediately on Turn 1 with `read_files` (do not scan the entire workspace), diagnose the root cause, and apply a targeted fix with `patch_file`.")
                }
                if (cleanSummary.isNotBlank()) {
                    appendLine()
                    appendLine("Error output:")
                    appendLine("```text")
                    appendLine(cleanSummary)
                    append("```")
                }
            }.trim()
        }

        val fallbackFile = targetFilePath?.takeIf { it.isNotBlank() }
            ?: activeFilePath?.takeIf { it.isNotBlank() }
        return buildString {
            if (fallbackFile != null) {
                appendLine("Fix this build/run error while running `$fallbackFile`:")
            } else {
                appendLine("Fix this build/run error:")
            }
            if (cleanSummary.isNotBlank()) {
                appendLine()
                appendLine("```text")
                appendLine(cleanSummary)
                append("```")
            }
        }.trim()
    }
}
