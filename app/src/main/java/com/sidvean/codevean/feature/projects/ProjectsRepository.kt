package com.sidvean.codevean.feature.projects

import com.sidvean.codevean.core.data.local.ProjectDao
import com.sidvean.codevean.core.data.local.ProjectEntity
import com.sidvean.codevean.core.data.local.TerminalCommandDao
import com.sidvean.codevean.core.data.workspace.GitSyncBaselineStore
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.data.workspace.ZipArchiveManager
import com.sidvean.codevean.core.util.suspendRunCatching
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Abstraction for project persistence, local workspace file creation, deletion, and ZIP export/import.
 */
interface ProjectsRepository {
    fun observeAllProjects(): Flow<List<WorkspaceProject>>
    fun observeRecentProject(): Flow<WorkspaceProject?>
    fun searchProjects(query: String): Flow<List<WorkspaceProject>>
    suspend fun createLocalProject(name: String, template: LanguageTemplate): WorkspaceProject
    suspend fun createLocalProjectWithFiles(
        name: String,
        template: LanguageTemplate,
        files: Map<String, String>
    ): WorkspaceProject = createLocalProject(name, template)
    suspend fun registerClonedGitHubProject(
        name: String,
        owner: String,
        repo: String,
        branch: String,
        template: LanguageTemplate,
        workspaceDir: File
    ): WorkspaceProject
    suspend fun updateProjectBranch(projectId: String, branch: String)
    suspend fun linkProjectToGitHub(projectId: String, remoteSlug: String, branch: String)
    suspend fun markProjectOpened(projectId: String)
    suspend fun deleteProject(project: WorkspaceProject)
    suspend fun exportProjectToZip(project: WorkspaceProject, outputStream: OutputStream): Int
    suspend fun renameProject(projectId: String, newName: String)
    suspend fun duplicateProject(project: WorkspaceProject): WorkspaceProject
    suspend fun importProjectFromZip(displayName: String, zipInputStream: InputStream): WorkspaceProject
}

/**
 * Production local repository backed by Room ([ProjectDao]) and on-device storage ([WorkspaceFileManager]).
 */
class LocalProjectsRepository(
    private val projectDao: ProjectDao,
    private val workspaceFileManager: WorkspaceFileManager,
    private val workspaceCheckpointManager: WorkspaceCheckpointManager? = null,
    private val terminalCommandDao: TerminalCommandDao? = null
) : ProjectsRepository {

    override fun observeAllProjects(): Flow<List<WorkspaceProject>> =
        projectDao.observeAll().map { entities ->
            entities.map { it.toDomain() }
        }

    override fun observeRecentProject(): Flow<WorkspaceProject?> =
        projectDao.observeRecent().map { it?.toDomain() }

    override fun searchProjects(query: String): Flow<List<WorkspaceProject>> =
        projectDao.searchByName(query).map { entities ->
            entities.map { it.toDomain() }
        }

    override suspend fun createLocalProject(
        name: String,
        template: LanguageTemplate
    ): WorkspaceProject = withContext(Dispatchers.IO) {
        val trimmedName = name.trim()
        require(trimmedName.isNotEmpty()) { "Project name cannot be empty" }

        val projectDir = workspaceFileManager.createProjectFiles(
            name = trimmedName,
            template = template
        )
        try {
            val now = System.currentTimeMillis()
            val entity = ProjectEntity(
                id = UUID.randomUUID().toString(),
                name = trimmedName,
                templateId = template.name,
                source = ProjectSource.LOCAL.name,
                branch = template.defaultBranch,
                remoteSlug = null,
                workspacePath = projectDir.absolutePath,
                createdAt = now,
                lastOpenedAt = now,
                isOfflineReady = true,
                gitStatusSymbol = null
            )
            projectDao.insert(entity)
            entity.toDomain()
        } catch (t: Throwable) {
            runCatching { projectDir.deleteRecursively() }
            if (t is kotlinx.coroutines.CancellationException) throw t
            throw t
        }
    }

    override suspend fun createLocalProjectWithFiles(
        name: String,
        template: LanguageTemplate,
        files: Map<String, String>
    ): WorkspaceProject = withContext(Dispatchers.IO) {
        val trimmedName = name.trim()
        require(trimmedName.isNotEmpty()) { "Project name cannot be empty" }

        val projectDir = workspaceFileManager.createCustomStarterFiles(
            name = trimmedName,
            files = files
        )
        try {
            val now = System.currentTimeMillis()
            val entity = ProjectEntity(
                id = UUID.randomUUID().toString(),
                name = trimmedName,
                templateId = template.name,
                source = ProjectSource.LOCAL.name,
                branch = template.defaultBranch,
                remoteSlug = null,
                workspacePath = projectDir.absolutePath,
                createdAt = now,
                lastOpenedAt = now,
                isOfflineReady = true,
                gitStatusSymbol = null
            )
            projectDao.insert(entity)
            entity.toDomain()
        } catch (t: Throwable) {
            runCatching { projectDir.deleteRecursively() }
            if (t is kotlinx.coroutines.CancellationException) throw t
            throw t
        }
    }

    override suspend fun registerClonedGitHubProject(
        name: String,
        owner: String,
        repo: String,
        branch: String,
        template: LanguageTemplate,
        workspaceDir: File
    ): WorkspaceProject = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val entity = ProjectEntity(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifEmpty { repo },
            templateId = template.name,
            source = ProjectSource.GITHUB.name,
            branch = branch.trim().ifEmpty { "main" },
            remoteSlug = "${owner.trim()}/${repo.trim()}",
            workspacePath = workspaceDir.absolutePath,
            createdAt = now,
            lastOpenedAt = now,
            isOfflineReady = true,
            gitStatusSymbol = null
        )
        projectDao.insert(entity)
        entity.toDomain()
    }

    override suspend fun updateProjectBranch(projectId: String, branch: String) {
        projectDao.updateBranch(id = projectId, branch = branch.trim().ifEmpty { "main" })
    }

    override suspend fun linkProjectToGitHub(projectId: String, remoteSlug: String, branch: String) {
        projectDao.updateRemoteLink(
            id = projectId,
            remoteSlug = remoteSlug.trim(),
            source = ProjectSource.GITHUB.name,
            branch = branch.trim().ifEmpty { "main" }
        )
    }

    override suspend fun markProjectOpened(projectId: String) {
        projectDao.updateLastOpened(
            id = projectId,
            timestamp = System.currentTimeMillis()
        )
    }

    override suspend fun deleteProject(project: WorkspaceProject): Unit = withContext(Dispatchers.IO) {
        projectDao.deleteById(project.id)
        suspendRunCatching { terminalCommandDao?.deleteByProject(project.id) }
        suspendRunCatching { workspaceCheckpointManager?.deleteProjectCheckpoints(project.id) }
        suspendRunCatching { GitSyncBaselineStore.deleteBaseline(workspaceFileManager.appFilesDir, project.id) }
        workspaceFileManager.deleteProjectFiles(project.workspacePath)
    }

    override suspend fun exportProjectToZip(
        project: WorkspaceProject,
        outputStream: OutputStream
    ): Int = withContext(Dispatchers.IO) {
        ZipArchiveManager.exportWorkspaceToStream(
            workspaceDir = File(project.workspacePath),
            outputStream = outputStream
        ).getOrThrow()
    }

    override suspend fun renameProject(projectId: String, newName: String) {
        val trimmed = newName.trim()
        require(trimmed.isNotEmpty()) { "Project name cannot be empty." }
        projectDao.updateName(
            id = projectId,
            name = trimmed
        )
    }

    override suspend fun duplicateProject(project: WorkspaceProject): WorkspaceProject =
        withContext(Dispatchers.IO) {
            val copyName = "${project.name} (Copy)"
            val destDir = workspaceFileManager.allocateWorkspaceDirectory(copyName)
            try {
                val srcDir = File(project.workspacePath)
                if (srcDir.exists() && srcDir.isDirectory) {
                    val copied = srcDir.copyRecursively(destDir, overwrite = true)
                    check(copied) { "Failed to copy workspace files." }
                }
                val now = System.currentTimeMillis()
                val entity = ProjectEntity(
                    id = UUID.randomUUID().toString(),
                    name = copyName,
                    templateId = project.template.name,
                    source = ProjectSource.LOCAL.name,
                    branch = project.branch.ifBlank { "main" },
                    remoteSlug = null,
                    workspacePath = destDir.absolutePath,
                    createdAt = now,
                    lastOpenedAt = now,
                    isOfflineReady = true,
                    gitStatusSymbol = null
                )
                projectDao.insert(entity)
                entity.toDomain()
            } catch (t: Throwable) {
                runCatching { destDir.deleteRecursively() }
                if (t is kotlinx.coroutines.CancellationException) throw t
                throw t
            }
        }

    override suspend fun importProjectFromZip(
        displayName: String,
        zipInputStream: InputStream
    ): WorkspaceProject = withContext(Dispatchers.IO) {
        val cleanName = displayName.trim()
            .replace(Regex("(?i)\\.zip$"), "")
            .trim()
            .ifBlank { "Imported Workspace" }
        val destDir = workspaceFileManager.allocateWorkspaceDirectory(cleanName)
        try {
            ZipArchiveManager.importZipFromStream(
                inputStream = zipInputStream,
                targetWorkspaceDir = destDir
            ).getOrThrow()

            val detectedTemplate = detectTemplateFromDirectory(destDir)
            val now = System.currentTimeMillis()
            val entity = ProjectEntity(
                id = UUID.randomUUID().toString(),
                name = cleanName,
                templateId = detectedTemplate.name,
                source = ProjectSource.LOCAL.name,
                branch = "main",
                remoteSlug = null,
                workspacePath = destDir.absolutePath,
                createdAt = now,
                lastOpenedAt = now,
                isOfflineReady = true,
                gitStatusSymbol = null
            )
            projectDao.insert(entity)
            entity.toDomain()
        } catch (t: Throwable) {
            runCatching { destDir.deleteRecursively() }
            if (t is kotlinx.coroutines.CancellationException) throw t
            throw t
        }
    }

    private fun detectTemplateFromDirectory(dir: File): LanguageTemplate =
        Companion.detectTemplateFromDirectory(dir)

    companion object {
        internal fun detectTemplateFromDirectory(dir: File): LanguageTemplate {
            var hasKtOrGradle = false
            var hasJava = false
            var hasWeb = false
            var hasPy = false
            var hasSql = false
            var hasCpp = false
            var hasC = false
            dir.walkTopDown()
                .onEnter { sub ->
                    val n = sub.name
                    n != ".git" && n != "node_modules" && n != "build" && n != ".gradle"
                }
                .filter { it.isFile }
                .forEach { file ->
                    val nameLower = file.name.lowercase()
                    val ext = file.extension.lowercase()
                    when {
                        ext == "kt" || ext == "kts" ||
                            nameLower == "build.gradle" || nameLower == "build.gradle.kts" ||
                            nameLower == "androidmanifest.xml" ->
                            hasKtOrGradle = true
                        ext == "java" -> hasJava = true
                        ext == "html" || ext == "htm" ||
                            ext == "js" || ext == "jsx" || ext == "mjs" || ext == "cjs" ||
                            ext == "ts" || ext == "tsx" ||
                            nameLower == "package.json" ->
                            hasWeb = true
                        ext == "py" || nameLower == "pyproject.toml" || nameLower == "requirements.txt" ->
                            hasPy = true
                        ext == "sql" -> hasSql = true
                        ext == "cpp" || ext == "cc" || ext == "cxx" ||
                            ext == "hpp" || ext == "hh" || ext == "hxx" ->
                            hasCpp = true
                        ext == "c" || ext == "h" || nameLower == "cmakelists.txt" ->
                            hasC = true
                    }
                }
            return when {
                hasKtOrGradle -> LanguageTemplate.KOTLIN_ANDROID
                hasWeb -> LanguageTemplate.WEB
                hasPy -> LanguageTemplate.PYTHON
                hasSql -> LanguageTemplate.SQL
                hasCpp -> LanguageTemplate.CPP
                hasC -> LanguageTemplate.C
                hasJava -> LanguageTemplate.JAVA
                else -> LanguageTemplate.KOTLIN_ANDROID
            }
        }
    }

    private fun ProjectEntity.toDomain(): WorkspaceProject = WorkspaceProject(
        id = id,
        name = name,
        template = LanguageTemplate.fromId(templateId),
        source = runCatching { ProjectSource.valueOf(source) }.getOrDefault(ProjectSource.LOCAL),
        branch = branch,
        remoteSlug = remoteSlug,
        workspacePath = workspacePath,
        createdAt = createdAt,
        lastOpenedAt = lastOpenedAt,
        lastOpenedLabel = formatRelativeOpenedLabel(lastOpenedAt),
        isOfflineReady = isOfflineReady && workspaceFileManager.workspaceExists(workspacePath),
        gitBadge = GitStatusBadge.fromSymbol(gitStatusSymbol)
    )

    private fun formatRelativeOpenedLabel(timestampMs: Long): String {
        val elapsedMs = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
        val minutes = TimeUnit.MILLISECONDS.toMinutes(elapsedMs)
        val hours = TimeUnit.MILLISECONDS.toHours(elapsedMs)
        val days = TimeUnit.MILLISECONDS.toDays(elapsedMs)
        return when {
            minutes < 1L -> "opened just now"
            minutes < 60L -> "opened ${minutes}m ago"
            hours < 24L -> "opened ${hours}h ago"
            days == 1L -> "opened yesterday"
            else -> "opened $days days ago"
        }
    }
}
