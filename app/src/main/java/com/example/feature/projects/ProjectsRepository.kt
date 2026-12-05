package com.example.feature.projects

import com.example.core.data.local.ProjectDao
import com.example.core.data.local.ProjectEntity
import com.example.core.data.workspace.WorkspaceFileManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Abstraction for project persistence, local workspace file creation, deletion, and ZIP export.
 */
interface ProjectsRepository {
    fun observeAllProjects(): Flow<List<WorkspaceProject>>
    fun observeRecentProject(): Flow<WorkspaceProject?>
    fun searchProjects(query: String): Flow<List<WorkspaceProject>>
    suspend fun createLocalProject(name: String, template: LanguageTemplate): WorkspaceProject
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
}

/**
 * Production local repository backed by Room ([ProjectDao]) and on-device storage ([WorkspaceFileManager]).
 */
class LocalProjectsRepository(
    private val projectDao: ProjectDao,
    private val workspaceFileManager: WorkspaceFileManager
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
    ): WorkspaceProject {
        val trimmedName = name.trim()
        require(trimmedName.isNotEmpty()) { "Project name cannot be empty" }

        val projectDir = workspaceFileManager.createProjectFiles(
            name = trimmedName,
            template = template
        )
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
        return entity.toDomain()
    }

    override suspend fun registerClonedGitHubProject(
        name: String,
        owner: String,
        repo: String,
        branch: String,
        template: LanguageTemplate,
        workspaceDir: File
    ): WorkspaceProject {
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
        return entity.toDomain()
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

    override suspend fun deleteProject(project: WorkspaceProject) {
        workspaceFileManager.deleteProjectFiles(project.workspacePath)
        projectDao.deleteById(project.id)
    }

    override suspend fun exportProjectToZip(
        project: WorkspaceProject,
        outputStream: OutputStream
    ): Int {
        return workspaceFileManager.exportWorkspaceToZip(
            projectDir = File(project.workspacePath),
            outputStream = outputStream
        )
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
