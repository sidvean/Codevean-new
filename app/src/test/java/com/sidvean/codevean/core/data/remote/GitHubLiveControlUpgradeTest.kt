package com.sidvean.codevean.core.data.remote

import com.sidvean.codevean.core.data.workspace.GitSyncBaselineStore
import com.sidvean.codevean.core.data.workspace.WorkingTreeChangeKind
import com.sidvean.codevean.feature.projects.AuthorizedGitHubRepo
import com.sidvean.codevean.feature.projects.GitHubUrlValidationResult
import com.sidvean.codevean.feature.projects.LanguageTemplate
import com.sidvean.codevean.feature.projects.filterAuthorizedRepos
import com.sidvean.codevean.feature.projects.validateGitHubRepoInput
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubLiveControlUpgradeTest {

    @Test
    fun validateGitHubRepoInput_acceptsBareHostAndStripsCaseInsensitiveGitAfterTrailingSlash() {
        val bare = validateGitHubRepoInput("github.com/octocat/hello-world/")
        assertTrue(bare is GitHubUrlValidationResult.Valid)
        val bareValid = bare as GitHubUrlValidationResult.Valid
        assertEquals("octocat", bareValid.owner)
        assertEquals("hello-world", bareValid.repo)

        val upperGitWithSlash = validateGitHubRepoInput("https://github.com/octocat/My-Repo.GIT/")
        assertTrue(upperGitWithSlash is GitHubUrlValidationResult.Valid)
        val upperValid = upperGitWithSlash as GitHubUrlValidationResult.Valid
        assertEquals("octocat", upperValid.owner)
        assertEquals("My-Repo", upperValid.repo)

        val slugGit = validateGitHubRepoInput("octocat/sample.git/")
        assertTrue(slugGit is GitHubUrlValidationResult.Valid)
        val slugValid = slugGit as GitHubUrlValidationResult.Valid
        assertEquals("octocat", slugValid.owner)
        assertEquals("sample", slugValid.repo)
    }

    @Test
    fun validateGitHubRepoInput_rejectsDotAndParentTraversalSegments() {
        val invalidInputs = listOf(
            "octocat/..",
            "octocat/.",
            "../repo",
            "./repo",
            "https://github.com/octocat/..",
            "github.com/./repo",
            "octocat/.git"
        )
        invalidInputs.forEach { input ->
            val res = validateGitHubRepoInput(input)
            assertTrue("Expected '$input' to be Invalid", res is GitHubUrlValidationResult.Invalid)
        }
    }

    @Test
    fun filterAuthorizedRepos_handlesLargeUnboundedRepoLists() {
        val repos = (1..25).map { idx ->
            AuthorizedGitHubRepo(
                displaySlug = "owner / project-$idx",
                slug = "owner/project-$idx",
                defaultBranch = if (idx == 19) "release-v2" else "main",
                branches = listOf("main"),
                defaultDirectoryName = "Project$idx",
                template = LanguageTemplate.KOTLIN_ANDROID
            )
        }
        assertEquals(25, filterAuthorizedRepos(repos, "").size)
        val filtered = filterAuthorizedRepos(repos, "project-2")
        assertTrue(filtered.any { it.slug == "owner/project-2" })
        assertTrue(filtered.any { it.slug == "owner/project-20" })
        assertEquals(1, filterAuthorizedRepos(repos, "release-v2").size)
    }

    @Test
    fun computeWorkingTreeChanges_detectsAddedModifiedAndDeletedFiles() {
        val baseline = mapOf(
            "README.md" to "# Hello\n",
            "src/Main.kt" to "fun main() = println(1)\n",
            "src/Obsolete.kt" to "val old = true\n"
        )
        val current = mapOf(
            "README.md" to "# Hello\n",
            "src/Main.kt" to "fun main() = println(2)\n",
            "src/NewFeature.kt" to "fun feature() = Unit\n"
        )

        val changes = GitSyncBaselineStore.computeWorkingTreeChanges(baseline, current)
        assertEquals(3, changes.size)

        val byPath = changes.associateBy { it.relativePath }
        assertEquals(WorkingTreeChangeKind.MODIFIED, byPath["src/Main.kt"]?.kind)
        assertEquals("fun main() = println(1)\n", byPath["src/Main.kt"]?.beforeText)
        assertEquals("fun main() = println(2)\n", byPath["src/Main.kt"]?.afterText)

        assertEquals(WorkingTreeChangeKind.ADDED, byPath["src/NewFeature.kt"]?.kind)
        assertEquals("", byPath["src/NewFeature.kt"]?.beforeText)

        assertEquals(WorkingTreeChangeKind.DELETED, byPath["src/Obsolete.kt"]?.kind)
        assertEquals("val old = true\n", byPath["src/Obsolete.kt"]?.beforeText)
        assertEquals("", byPath["src/Obsolete.kt"]?.afterText)
    }

    @Test
    fun buildGitTreePayloadJson_emitsExplicitNullShaForDeletionsAndExecutableModeForScripts() {
        val payload = GitHubApiClient.buildGitTreePayloadJson(
            baseTreeSha = "base_tree_sha_123",
            blobShasByPath = linkedMapOf(
                "gradlew" to "sha_gradlew",
                "scripts/deploy.sh" to "sha_deploy",
                "app/Main.kt" to "sha_main"
            ),
            deletedPaths = setOf("old/Removed.kt")
        )

        val root = Json.parseToJsonElement(payload).jsonObject
        assertEquals("base_tree_sha_123", root["base_tree"]?.jsonPrimitive?.content)

        val treeEntries = root["tree"]!!.jsonArray.associateBy {
            it.jsonObject["path"]!!.jsonPrimitive.content
        }
        assertEquals("100755", treeEntries["gradlew"]?.jsonObject?.get("mode")?.jsonPrimitive?.content)
        assertEquals("100755", treeEntries["scripts/deploy.sh"]?.jsonObject?.get("mode")?.jsonPrimitive?.content)
        assertEquals("100644", treeEntries["app/Main.kt"]?.jsonObject?.get("mode")?.jsonPrimitive?.content)

        val deletedEntry = treeEntries["old/Removed.kt"]?.jsonObject
        assertNotNull(deletedEntry)
        assertTrue(deletedEntry!!.containsKey("sha"))
        assertEquals(JsonNull, deletedEntry["sha"])
    }

    @Test
    fun encodeRefPath_preservesBranchSlashesAndEncodesSegments() {
        assertEquals("feature/live-git/v2", GitHubApiClient.encodeRefPath("feature/live-git/v2"))
        assertEquals("release/1.0%2Brc1", GitHubApiClient.encodeRefPath("/release/1.0+rc1/"))
        assertEquals("main", GitHubApiClient.encodeRefPath(""))
    }

    @Test
    fun validateGitBranchName_acceptsValidAndRejectsInvalidRefs() {
        assertEquals("feature/real-git", GitHubApiClient.validateGitBranchName("feature/real-git"))
        assertEquals("fix/pr-flow", GitHubApiClient.validateGitBranchName("refs/heads/fix/pr-flow"))

        val invalidNames = listOf("", "bad..name", "has space", "/leading", "trailing/", "foo.lock")
        invalidNames.forEach { bad ->
            val result = runCatching { GitHubApiClient.validateGitBranchName(bad) }
            assertFalse("Expected '$bad' to be rejected", result.isSuccess)
        }
    }

    @Test
    fun computeGitBlobSha1_matchesCanonicalGitHash() {
        // Known git hash-object output for "hello\n" is ce013625030ba8dba906f756967f9e9ca394464a
        val sha = GitSyncBaselineStore.computeGitBlobSha1("hello\n".toByteArray(Charsets.UTF_8))
        assertEquals("ce013625030ba8dba906f756967f9e9ca394464a", sha)
    }
}
