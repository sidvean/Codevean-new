package com.sidvean.codevean.core.data.workspace

import android.content.Context
import com.sidvean.codevean.feature.projects.LanguageTemplate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Result of safely inspecting and reading a workspace file on [Dispatchers.IO]
 * before loading into Sora Editor.
 */
sealed interface EditorFileLoadResult {
    data class Success(val text: String, val sizeBytes: Long) : EditorFileLoadResult
    data class TooLarge(val relativePath: String, val sizeBytes: Long, val limitBytes: Long) : EditorFileLoadResult
    data class BinaryOrInvalidUtf8(val relativePath: String, val reason: String) : EditorFileLoadResult
    data class Error(val message: String) : EditorFileLoadResult
}

/**
 * Immutable node representing a real file or directory inside a local Codevean workspace.
 */
data class WorkspaceFileNode(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val depth: Int,
    val sizeBytes: Long = 0L,
    val lastModifiedMs: Long = 0L
)

/**
 * Manages real on-device workspace folders and file CRUD inside app-scoped external storage
 * (zero Scoped Storage permission prompts on Android 11–15).
 * Every operation enforces strict canonical path confinement inside [workspacesRoot].
 */
class WorkspaceFileManager(context: Context) {

    private val appContext = context.applicationContext

    val appFilesDir: File
        get() = appContext.filesDir

    val workspacesRoot: File
        get() {
            val base = appContext.getExternalFilesDir("workspaces")
                ?: File(appContext.filesDir, "workspaces")
            if (!base.exists()) {
                base.mkdirs()
            }
            return base
        }

    fun sanitizeProjectFolderName(rawName: String): String {
        val tokens = rawName
            .trim()
            .split(Regex("[^A-Za-z0-9_-]+"))
            .filter { it.isNotEmpty() }
            .joinToString("") { token ->
                token.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
                }
            }
            .take(48)
        return tokens.ifEmpty { "Workspace" }
    }

    fun previewWorkspacePath(projectName: String): String {
        val folder = sanitizeProjectFolderName(projectName)
        return File(workspacesRoot, folder).absolutePath
    }

    suspend fun createProjectFiles(
        name: String,
        template: LanguageTemplate
    ): File = withContext(Dispatchers.IO) {
        val canonicalRoot = workspacesRoot.canonicalFile
        val baseFolderName = sanitizeProjectFolderName(name)
        val projectDir = allocateUniqueDirectory(canonicalRoot, baseFolderName)
        ensureConfined(canonicalRoot, projectDir)

        if (!projectDir.mkdirs() && !projectDir.isDirectory) {
            error("Unable to create workspace directory: ${projectDir.name}")
        }

        val starterFiles = buildStarterFiles(projectName = name.trim(), template = template)
        starterFiles.forEach { (relativePath, content) ->
            val targetFile = File(projectDir, relativePath).canonicalFile
            ensureConfined(projectDir.canonicalFile, targetFile)
            writeTextAtomically(targetFile, content)
        }

        projectDir
    }

    /**
     * Allocates a fresh, strictly confined empty directory under [workspacesRoot] for cloning
     * a remote repository archive on [Dispatchers.IO].
     */
    suspend fun allocateWorkspaceDirectory(name: String): File = withContext(Dispatchers.IO) {
        val canonicalRoot = workspacesRoot.canonicalFile
        val baseFolderName = sanitizeProjectFolderName(name)
        val projectDir = allocateUniqueDirectory(canonicalRoot, baseFolderName)
        ensureConfined(canonicalRoot, projectDir)
        if (!projectDir.mkdirs() && !projectDir.isDirectory) {
            error("Unable to allocate workspace directory: ${projectDir.name}")
        }
        projectDir
    }

    /**
     * Creates a strictly confined local workspace directory populated with an explicit
     * map of starter files (or empty when [files] is empty for a Blank workspace).
     */
    suspend fun createCustomStarterFiles(
        name: String,
        files: Map<String, String>
    ): File = withContext(Dispatchers.IO) {
        val projectDir = allocateWorkspaceDirectory(name)
        try {
            val canonicalProject = projectDir.canonicalFile
            files.forEach { (relativePath, content) ->
                val targetFile = File(canonicalProject, relativePath).canonicalFile
                ensureConfined(canonicalProject, targetFile)
                writeTextAtomically(targetFile, content)
            }
            projectDir
        } catch (t: Throwable) {
            runCatching { projectDir.deleteRecursively() }
            throw t
        }
    }

    suspend fun deleteProjectFiles(path: String): Boolean = withContext(Dispatchers.IO) {
        val canonicalRoot = workspacesRoot.canonicalFile
        val target = File(path).canonicalFile
        if (!isStrictlyInside(canonicalRoot, target)) {
            return@withContext false
        }
        if (!target.exists()) return@withContext true
        target.deleteRecursively()
    }

    suspend fun exportWorkspaceToZip(
        projectDir: File,
        outputStream: OutputStream
    ): Int = withContext(Dispatchers.IO) {
        val canonicalRoot = workspacesRoot.canonicalFile
        val canonicalProject = projectDir.canonicalFile
        require(isStrictlyInside(canonicalRoot, canonicalProject)) {
            "Refusing to export directory outside Codevean workspaces root"
        }
        require(canonicalProject.exists() && canonicalProject.isDirectory) {
            "Workspace directory does not exist on disk"
        }

        val confinedFiles = mutableListOf<File>()
        val visitedDirs = mutableSetOf<String>()

        fun collectExportableFiles(dir: File) {
            val canonicalDir = runCatching { dir.canonicalFile }.getOrNull() ?: return
            if (canonicalDir != canonicalProject && !isStrictlyInside(canonicalProject, canonicalDir)) return
            if (!visitedDirs.add(canonicalDir.path)) return

            val children = dir.listFiles()
                ?.sortedBy { it.name.lowercase(Locale.ROOT) }
                ?: return
            for (child in children) {
                val canonicalChild = runCatching { child.canonicalFile }.getOrNull() ?: continue
                if (!isStrictlyInside(canonicalProject, canonicalChild)) continue
                if (canonicalChild.isDirectory) {
                    collectExportableFiles(canonicalChild)
                } else if (canonicalChild.isFile) {
                    confinedFiles.add(canonicalChild)
                }
            }
        }

        collectExportableFiles(canonicalProject)

        var filesExported = 0
        ZipOutputStream(BufferedOutputStream(outputStream)).use { zipOut ->
            val buffer = ByteArray(ZIP_BUFFER_BYTES)
            for (canonicalFile in confinedFiles.distinctBy { it.path }) {
                val relativeEntryPath = canonicalFile
                    .relativeTo(canonicalProject)
                    .invariantSeparatorsPath
                zipOut.putNextEntry(ZipEntry(relativeEntryPath))
                BufferedInputStream(canonicalFile.inputStream()).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        zipOut.write(buffer, 0, read)
                    }
                }
                zipOut.closeEntry()
                filesExported++
            }
            zipOut.flush()
        }
        filesExported
    }

    /**
     * Returns the flattened recursive tree of directories and files inside [projectPath],
     * sorted directories-first then alphabetically at each level.
     */
    suspend fun listWorkspaceTree(projectPath: String): List<WorkspaceFileNode> =
        withContext(Dispatchers.IO) {
            val projectDir = resolveConfinedProjectDir(projectPath)
            if (!projectDir.isDirectory) return@withContext emptyList()
            val results = mutableListOf<WorkspaceFileNode>()
            collectNodes(
                rootDir = projectDir,
                currentDir = projectDir,
                depth = 0,
                out = results,
                visitedCanonicalDirs = mutableSetOf()
            )
            results
        }

    /**
     * Resolves a [File] strictly confined inside [projectPath] with path traversal protection.
     */
    fun resolveConfinedFile(projectPath: String, relativePath: String): File =
        resolveConfinedEntry(projectPath, relativePath)

    /**
     * Lists files and folders under an optional [relativeSubPath] inside [projectPath].
     */
    suspend fun listRelativeEntries(
        projectPath: String,
        relativeSubPath: String = ""
    ): List<WorkspaceFileNode> = withContext(Dispatchers.IO) {
        val projectDir = resolveConfinedProjectDir(projectPath)
        val cleanSub = relativeSubPath.trim().replace('\\', '/').trim('/')
        val baseDir = if (cleanSub.isEmpty() || cleanSub == ".") {
            projectDir
        } else {
            resolveConfinedEntry(projectPath, cleanSub)
        }
        if (!baseDir.isDirectory) return@withContext emptyList()
        val results = mutableListOf<WorkspaceFileNode>()
        collectNodes(
            rootDir = projectDir,
            currentDir = baseDir,
            depth = 0,
            out = results,
            visitedCanonicalDirs = mutableSetOf()
        )
        results
    }

    /**
     * Reads a UTF-8 text file safely confined inside [projectPath].
     */
    suspend fun readFileText(projectPath: String, relativePath: String): String =
        withContext(Dispatchers.IO) {
            val target = resolveConfinedEntry(projectPath, relativePath)
            require(target.isFile) { "File not found: $relativePath" }
            target.readText(Charsets.UTF_8)
        }

    /**
     * Safely validates size (<= [maxBytes], default 1 MB), binary content, and strict UTF-8
     * encoding on [Dispatchers.IO] before loading text into Sora Editor.
     */
    suspend fun readEditorFileSafe(
        projectPath: String,
        relativePath: String,
        maxBytes: Long = MAX_EDITOR_FILE_BYTES
    ): EditorFileLoadResult = withContext(Dispatchers.IO) {
        val target = runCatching {
            resolveConfinedEntry(projectPath, relativePath)
        }.getOrElse { err ->
            return@withContext EditorFileLoadResult.Error(err.message ?: "Invalid path: $relativePath")
        }
        validateAndReadEditorFile(
            target = target,
            relativePath = relativePath,
            maxBytes = maxBytes
        )
    }

    /**
     * Writes UTF-8 text to a file safely confined inside [projectPath].
     */
    suspend fun writeFileText(
        projectPath: String,
        relativePath: String,
        content: String
    ) = withContext(Dispatchers.IO) {
        val target = resolveConfinedEntry(projectPath, relativePath)
        writeTextAtomically(target, content)
    }

    /**
     * Creates a new file inside [projectPath] with sensible language boilerplate.
     */
    suspend fun createWorkspaceFile(
        projectPath: String,
        relativePath: String
    ): WorkspaceFileNode = withContext(Dispatchers.IO) {
        val sanitized = sanitizeRelativePath(relativePath)
        val projectDir = resolveConfinedProjectDir(projectPath)
        val target = resolveConfinedEntry(projectPath, sanitized)
        require(!target.exists()) { "A file or folder named '$sanitized' already exists." }
        writeTextAtomically(target, boilerplateForFilename(target.name))
        val normalizedRel = target.relativeTo(projectDir).invariantSeparatorsPath
        WorkspaceFileNode(
            name = target.name,
            relativePath = normalizedRel,
            isDirectory = false,
            depth = normalizedRel.count { it == '/' },
            sizeBytes = target.length(),
            lastModifiedMs = target.lastModified()
        )
    }

    /**
     * Creates a new directory inside [projectPath].
     */
    suspend fun createWorkspaceFolder(
        projectPath: String,
        relativePath: String
    ): WorkspaceFileNode = withContext(Dispatchers.IO) {
        val sanitized = sanitizeRelativePath(relativePath)
        val projectDir = resolveConfinedProjectDir(projectPath)
        val target = resolveConfinedEntry(projectPath, sanitized)
        require(!target.exists()) { "A file or folder named '$sanitized' already exists." }
        if (!target.mkdirs()) {
            error("Unable to create folder: $sanitized")
        }
        val normalizedRel = target.relativeTo(projectDir).invariantSeparatorsPath
        WorkspaceFileNode(
            name = target.name,
            relativePath = normalizedRel,
            isDirectory = true,
            depth = normalizedRel.count { it == '/' },
            lastModifiedMs = target.lastModified()
        )
    }

    /**
     * Deletes a file or folder strictly inside [projectPath].
     */
    suspend fun deleteWorkspaceEntry(projectPath: String, relativePath: String): Boolean =
        withContext(Dispatchers.IO) {
            val target = resolveConfinedEntry(projectPath, relativePath)
            if (!target.exists()) return@withContext true
            target.deleteRecursively()
        }

    /**
     * Renames a file or folder within its current parent directory inside [projectPath].
     */
    suspend fun renameWorkspaceEntry(
        projectPath: String,
        relativePath: String,
        newName: String
    ): String = withContext(Dispatchers.IO) {
        val cleanName = newName.trim()
        require(cleanName.isNotEmpty() && !cleanName.contains('/') && !cleanName.contains('\\') && cleanName != "." && cleanName != "..") {
            "Enter a valid file or folder name."
        }
        val projectDir = resolveConfinedProjectDir(projectPath)
        val source = resolveConfinedEntry(projectPath, relativePath)
        require(source.exists()) { "Entry not found: $relativePath" }
        if (source.name == cleanName) {
            return@withContext source.relativeTo(projectDir).invariantSeparatorsPath
        }
        val parentDir = source.parentFile?.canonicalFile
            ?: error("Missing parent directory for '${source.name}'.")
        if (parentDir != projectDir) {
            ensureConfined(projectDir, parentDir)
        }
        val isCaseOnlyRename = source.name.equals(cleanName, ignoreCase = true)
        if (isCaseOnlyRename) {
            val tempTarget = File(parentDir, ".codevean_rename_${System.nanoTime()}_${source.name}")
            val finalDestination = File(parentDir, cleanName)
            if (!source.renameTo(tempTarget)) {
                error("Could not stage case rename for '${source.name}'.")
            }
            if (!tempTarget.renameTo(finalDestination)) {
                tempTarget.renameTo(source)
                error("Could not rename '${source.name}' to '$cleanName'.")
            }
            return@withContext finalDestination.relativeTo(projectDir).invariantSeparatorsPath
        }
        val destination = File(parentDir, cleanName).canonicalFile
        ensureConfined(projectDir, destination)
        require(!destination.exists()) { "An entry named '$cleanName' already exists." }
        if (!source.renameTo(destination)) {
            error("Could not rename '${source.name}' to '$cleanName'.")
        }
        destination.relativeTo(projectDir).invariantSeparatorsPath
    }

    fun workspaceExists(path: String): Boolean {
        val canonicalRoot = workspacesRoot.canonicalFile
        val target = File(path).canonicalFile
        return isStrictlyInside(canonicalRoot, target) && target.isDirectory
    }

    private fun collectNodes(
        rootDir: File,
        currentDir: File,
        depth: Int,
        out: MutableList<WorkspaceFileNode>,
        visitedCanonicalDirs: MutableSet<String>
    ) {
        val canonicalCurrent = runCatching { currentDir.canonicalFile }.getOrNull() ?: return
        if (canonicalCurrent != rootDir && !isStrictlyInside(rootDir, canonicalCurrent)) return
        if (!visitedCanonicalDirs.add(canonicalCurrent.path)) return

        val children = currentDir.listFiles()
            ?.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
            ?: return
        for (child in children) {
            val canonicalChild = runCatching { child.canonicalFile }.getOrNull() ?: continue
            if (canonicalChild.name.startsWith(ATOMIC_TEMP_FILE_PREFIX)) continue
            if (!isStrictlyInside(rootDir, canonicalChild)) continue
            val relPath = canonicalChild.relativeTo(rootDir).invariantSeparatorsPath
            out.add(
                WorkspaceFileNode(
                    name = canonicalChild.name,
                    relativePath = relPath,
                    isDirectory = canonicalChild.isDirectory,
                    depth = depth,
                    sizeBytes = if (canonicalChild.isFile) canonicalChild.length() else 0L,
                    lastModifiedMs = canonicalChild.lastModified()
                )
            )
            if (canonicalChild.isDirectory) {
                collectNodes(
                    rootDir = rootDir,
                    currentDir = canonicalChild,
                    depth = depth + 1,
                    out = out,
                    visitedCanonicalDirs = visitedCanonicalDirs
                )
            }
        }
    }

    private fun resolveConfinedProjectDir(projectPath: String): File {
        val canonicalRoot = workspacesRoot.canonicalFile
        val projectDir = File(projectPath).canonicalFile
        ensureConfined(canonicalRoot, projectDir)
        return projectDir
    }

    private fun resolveConfinedEntry(projectPath: String, relativePath: String): File {
        val projectDir = resolveConfinedProjectDir(projectPath)
        val sanitized = sanitizeRelativePath(relativePath)
        val target = File(projectDir, sanitized).canonicalFile
        ensureConfined(projectDir, target)
        return target
    }

    private fun sanitizeRelativePath(raw: String): String {
        val normalized = raw.trim().replace('\\', '/').trim('/')
        require(normalized.isNotEmpty()) { "Path cannot be empty." }
        val segments = normalized.split('/').filter { it.isNotEmpty() }
        require(segments.none { it == "." || it == ".." }) {
            "Relative traversal segments are not allowed."
        }
        return segments.joinToString("/")
    }

    private fun allocateUniqueDirectory(canonicalRoot: File, baseFolder: String): File {
        var candidate = File(canonicalRoot, baseFolder).canonicalFile
        var suffix = 2
        while (candidate.exists()) {
            candidate = File(canonicalRoot, "${baseFolder}_$suffix").canonicalFile
            suffix++
        }
        return candidate
    }

    private fun ensureConfined(baseDir: File, target: File) {
        require(isStrictlyInside(baseDir, target)) {
            "Resolved path escapes workspace confinement boundary"
        }
    }

    private fun isStrictlyInside(baseDir: File, target: File): Boolean {
        val basePath = baseDir.canonicalPath.trimEnd(File.separatorChar) + File.separator
        val targetPath = target.canonicalPath
        return targetPath.startsWith(basePath)
    }

    private fun writeTextAtomically(target: File, content: String) {
        val parentDir = target.parentFile
        if (parentDir != null && !parentDir.exists()) {
            parentDir.mkdirs()
        }
        val bytes = content.toByteArray(Charsets.UTF_8)
        val tempDir = parentDir ?: target.absoluteFile.parentFile ?: workspacesRoot
        val tempFile = File(tempDir, "${ATOMIC_TEMP_FILE_PREFIX}${UUID.randomUUID()}")
        try {
            FileOutputStream(tempFile).use { fos ->
                fos.write(bytes)
                fos.flush()
                fos.fd.sync()
            }
            if (!tempFile.renameTo(target)) {
                tempFile.inputStream().use { input ->
                    FileOutputStream(target, false).use { out ->
                        input.copyTo(out)
                        out.flush()
                        out.fd.sync()
                    }
                }
            }
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    internal fun boilerplateForFilename(filename: String): String {
        val rawStem = filename.substringBeforeLast('.', filename)
            .replace(Regex("[^A-Za-z0-9_]"), "")
            .ifEmpty { "Module" }
        val stem = if (rawStem.first().isDigit()) "_$rawStem" else rawStem
        return when (filename.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "kt" -> "package dev.codevean\n\nclass $stem {\n    // Ready to implement\n}\n"
            "c" -> "#include <stdio.h>\n\nvoid ${stem.lowercase(Locale.ROOT)}_init(void) {\n    printf(\"$stem ready\\n\");\n}\n"
            "cpp", "cc", "cxx" -> "#include <iostream>\n\nint main() {\n    std::cout << \"$stem ready\" << std::endl;\n    return 0;\n}\n"
            "java" -> "public class $stem {\n    public static void main(String[] args) {\n        System.out.println(\"$stem ready\");\n    }\n}\n"
            "py" -> "def run() -> None:\n    print(\"$stem ready\")\n"
            "sql" -> "-- $filename\nSELECT 1 AS ok;\n"
            "html" -> "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n    <meta charset=\"UTF-8\" />\n    <title>$stem</title>\n</head>\n<body>\n    <h1>$stem</h1>\n</body>\n</html>\n"
            "css" -> "/* $filename */\n"
            "js", "mjs", "ts" -> "// $filename\nexport function init() {\n  console.log(\"$stem ready\");\n}\n"
            "md" -> "# $stem\n\n"
            else -> ""
        }
    }

    internal fun buildStarterFiles(
        projectName: String,
        template: LanguageTemplate
    ): Map<String, String> {
        val rawPackageSegment = sanitizeProjectFolderName(projectName)
            .lowercase(Locale.ROOT)
            .filter { it in 'a'..'z' || it in '0'..'9' }
            .ifEmpty { "app" }
        val safePackageSegment = if (rawPackageSegment.first().isDigit()) {
            "_$rawPackageSegment"
        } else {
            rawPackageSegment
        }

        val ktName = escapeKotlinString(projectName)
        val cName = escapeCString(projectName)
        val pyName = escapePythonString(projectName)
        val htmlName = escapeHtml(projectName)
        val jsName = escapeJsTemplateString(projectName)

        return when (template) {
            LanguageTemplate.KOTLIN_ANDROID -> mapOf(
                "MainScreen.kt" to """
                    package dev.codevean.$safePackageSegment

                    import androidx.compose.foundation.layout.Arrangement
                    import androidx.compose.foundation.layout.Column
                    import androidx.compose.foundation.layout.fillMaxSize
                    import androidx.compose.foundation.layout.padding
                    import androidx.compose.material3.MaterialTheme
                    import androidx.compose.material3.Scaffold
                    import androidx.compose.material3.Text
                    import androidx.compose.runtime.Composable
                    import androidx.compose.ui.Modifier
                    import androidx.compose.ui.unit.dp

                    @Composable
                    fun MainScreen() {
                        Scaffold { innerPadding ->
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(innerPadding)
                                    .padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "$ktName",
                                    style = MaterialTheme.typography.headlineMedium
                                )
                                Text(
                                    text = "Ready to build offline in Codevean.",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                """.trimIndent() + "\n",
                "build.gradle.kts" to """
                    plugins {
                        id("com.android.application")
                        id("org.jetbrains.kotlin.plugin.compose")
                    }

                    android {
                        namespace = "dev.codevean.$safePackageSegment"
                        compileSdk = 36

                        defaultConfig {
                            applicationId = "dev.codevean.$safePackageSegment"
                            minSdk = 26
                            targetSdk = 35
                            versionCode = 1
                            versionName = "1.0"
                        }
                    }
                """.trimIndent() + "\n",
                "README.md" to """
                    # $projectName

                    Kotlin Android workspace created with Codevean.

                    ## Files
                    - `MainScreen.kt` — Starter Jetpack Compose UI entry screen
                    - `build.gradle.kts` — Android application Gradle configuration
                """.trimIndent() + "\n"
            )

            LanguageTemplate.C -> mapOf(
                "main.c" to """
                    #include <stdio.h>

                    int main(void) {
                        printf("Hello from %s (Codevean C workspace)!\n", "$cName");
                        return 0;
                    }
                """.trimIndent() + "\n",
                "README.md" to """
                    # $projectName

                    C workspace created with Codevean.

                    ## Compile & Run
                    ```sh
                    cc -std=c17 -Wall -Wextra main.c -o app && ./app
                    ```
                """.trimIndent() + "\n"
            )

            LanguageTemplate.PYTHON -> mapOf(
                "main.py" to """
                    def main() -> None:
                        project = "$pyName"
                        print(f"Hello from {project} (Codevean Python workspace)!")


                    if __name__ == "__main__":
                        main()
                """.trimIndent() + "\n",
                "README.md" to """
                    # $projectName

                    Python workspace created with Codevean.

                    ## Run
                    ```sh
                    python3 main.py
                    ```
                """.trimIndent() + "\n"
            )

            LanguageTemplate.CPP -> mapOf(
                "main.cpp" to """
                    #include <iostream>

                    int main() {
                        std::cout << "Hello from $cName (Codevean C++ workspace)!" << std::endl;
                        return 0;
                    }
                """.trimIndent() + "\n",
                "README.md" to """
                    # $projectName

                    C++ workspace created with Codevean.
                """.trimIndent() + "\n"
            )

            LanguageTemplate.JAVA -> mapOf(
                "Main.java" to """
                    public class Main {
                        public static void main(String[] args) {
                            System.out.println("Hello from $ktName (Codevean Java workspace)!");
                        }
                    }
                """.trimIndent() + "\n",
                "README.md" to """
                    # $projectName

                    Java workspace created with Codevean.
                """.trimIndent() + "\n"
            )

            LanguageTemplate.SQL -> mapOf(
                "lab.sql" to """
                    CREATE TABLE students (
                        id INTEGER PRIMARY KEY,
                        name TEXT NOT NULL,
                        department TEXT NOT NULL,
                        score INTEGER NOT NULL
                    );

                    INSERT INTO students (name, department, score) VALUES
                        ('Aarav', 'CS', 94),
                        ('Diya', 'CS', 89),
                        ('Kabir', 'ECE', 91),
                        ('Meera', 'Math', 96);

                    SELECT department, COUNT(*) AS students, ROUND(AVG(score), 1) AS avg_score
                    FROM students
                    GROUP BY department
                    ORDER BY avg_score DESC;
                """.trimIndent() + "\n"
            )

            LanguageTemplate.WEB -> mapOf(
                "index.html" to """
                    <!DOCTYPE html>
                    <html lang="en">
                    <head>
                        <meta charset="UTF-8" />
                        <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                        <title>$htmlName</title>
                        <link rel="stylesheet" href="style.css" />
                    </head>
                    <body>
                        <main class="shell">
                            <h1>$htmlName</h1>
                            <p id="status">Local web workspace ready.</p>
                            <button id="ping-btn" type="button">Run check</button>
                        </main>
                        <script src="app.js"></script>
                    </body>
                    </html>
                """.trimIndent() + "\n",
                "style.css" to """
                    :root {
                        color-scheme: dark;
                        --bg: #0A0A0A;
                        --surface: #141414;
                        --border: #1E1E1E;
                        --text: #FFFFFF;
                        --muted: #8E8E98;
                    }

                    body {
                        margin: 0;
                        min-height: 100vh;
                        display: grid;
                        place-items: center;
                        background: var(--bg);
                        color: var(--text);
                        font-family: system-ui, -apple-system, sans-serif;
                    }

                    .shell {
                        padding: 24px;
                        border: 1px solid var(--border);
                        border-radius: 12px;
                        background: var(--surface);
                    }

                    button {
                        margin-top: 12px;
                        padding: 10px 18px;
                        border: none;
                        border-radius: 999px;
                        background: #FFFFFF;
                        color: #0A0A0A;
                        font-weight: 600;
                        cursor: pointer;
                    }
                """.trimIndent() + "\n",
                "app.js" to """
                    const statusEl = document.getElementById("status");
                    const buttonEl = document.getElementById("ping-btn");

                    let clicks = 0;
                    buttonEl?.addEventListener("click", () => {
                        clicks += 1;
                        if (statusEl) {
                            statusEl.textContent = `Check #${'$'}{clicks} passed in $jsName.`;
                        }
                    });
                """.trimIndent() + "\n",
                "README.md" to """
                    # $projectName

                    Static Web workspace created with Codevean.

                    ## Files
                    - `index.html`
                    - `style.css`
                    - `app.js`
                """.trimIndent() + "\n"
            )
        }
    }

    companion object {
        const val MAX_EDITOR_FILE_BYTES: Long = 1_048_576L // 1 MB
        internal const val ATOMIC_TEMP_FILE_PREFIX = ".codevean_tmp_"
        private const val BINARY_SAMPLE_BYTES = 8 * 1024
        private const val ZIP_BUFFER_BYTES = 8 * 1024

        private val KNOWN_BINARY_EXTENSIONS = setOf(
            "png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "heic", "avif",
            "mp3", "wav", "ogg", "flac", "aac", "mp4", "mkv", "webm", "mov",
            "pdf", "zip", "jar", "apk", "aab", "tar", "gz", "7z", "rar",
            "so", "dex", "class", "o", "a", "exe", "dll", "bin", "wasm",
            "ttf", "otf", "woff", "woff2", "db", "sqlite", "sqlite3", "keystore", "jks"
        )

        private fun escapeKotlinString(raw: String): String =
            raw.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("$", "\\$")
                .replace("\n", "\\n")
                .replace("\r", "")

        private fun escapeCString(raw: String): String =
            raw.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "")

        private fun escapePythonString(raw: String): String =
            raw.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "")

        private fun escapeHtml(raw: String): String =
            raw.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;")

        private fun escapeJsTemplateString(raw: String): String =
            raw.replace("\\", "\\\\")
                .replace("`", "\\`")
                .replace("$", "\\$")
                .replace("\n", "\\n")
                .replace("\r", "")

        /**
         * Pure file guard that blocks files larger than [maxBytes] (enforcing the cap directly
         * during stream reading to eliminate TOCTOU races) and rejects binary or malformed non-UTF-8 files.
         */
        fun validateAndReadEditorFile(
            target: File,
            relativePath: String,
            maxBytes: Long = MAX_EDITOR_FILE_BYTES
        ): EditorFileLoadResult {
            if (!target.exists() || !target.isFile) {
                return EditorFileLoadResult.Error("File not found: $relativePath")
            }

            val initialSizeBytes = target.length()
            if (initialSizeBytes > maxBytes) {
                return EditorFileLoadResult.TooLarge(
                    relativePath = relativePath,
                    sizeBytes = initialSizeBytes,
                    limitBytes = maxBytes
                )
            }

            val ext = target.name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (ext in KNOWN_BINARY_EXTENSIONS) {
                return EditorFileLoadResult.BinaryOrInvalidUtf8(
                    relativePath = relativePath,
                    reason = "Binary file (.$ext) cannot be edited as text."
                )
            }

            val bytes = try {
                BufferedInputStream(FileInputStream(target)).use { input ->
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(8 * 1024)
                    var totalRead = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        totalRead += read
                        if (totalRead > maxBytes) {
                            return EditorFileLoadResult.TooLarge(
                                relativePath = relativePath,
                                sizeBytes = maxOf(target.length(), totalRead),
                                limitBytes = maxBytes
                            )
                        }
                        out.write(buffer, 0, read)
                    }
                    out.toByteArray()
                }
            } catch (err: Throwable) {
                if (err is CancellationException) throw err
                return EditorFileLoadResult.Error(err.message ?: "Unable to read $relativePath")
            }

            val actualSizeBytes = bytes.size.toLong()
            if (actualSizeBytes == 0L) {
                return EditorFileLoadResult.Success(text = "", sizeBytes = 0L)
            }

            val sampleLen = bytes.size.coerceAtMost(BINARY_SAMPLE_BYTES)
            var suspiciousControlCount = 0
            for (i in 0 until sampleLen) {
                val b = bytes[i].toInt() and 0xFF
                if (b == 0x00) {
                    return EditorFileLoadResult.BinaryOrInvalidUtf8(
                        relativePath = relativePath,
                        reason = "Binary file detected (contains NUL bytes)."
                    )
                }
                if (b < 0x09 || (b in 0x0E..0x1F)) {
                    suspiciousControlCount++
                }
            }
            if (sampleLen > 0 && suspiciousControlCount * 10 > sampleLen) {
                return EditorFileLoadResult.BinaryOrInvalidUtf8(
                    relativePath = relativePath,
                    reason = "Binary or non-text control bytes detected."
                )
            }

            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)

            val decoded = try {
                decoder.decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                return EditorFileLoadResult.BinaryOrInvalidUtf8(
                    relativePath = relativePath,
                    reason = "File is not valid UTF-8 text."
                )
            }

            return EditorFileLoadResult.Success(text = decoded, sizeBytes = actualSizeBytes)
        }

        fun formatByteSize(bytes: Long): String {
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            return String.format(Locale.US, "%.2f MB", mb)
        }
    }
}
