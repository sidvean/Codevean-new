package com.sidvean.codevean

import android.app.Application
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GeminiApiClient
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.remote.MultiProviderAiClient
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.security.SecretVault
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.feature.core.AgentEngine
import com.sidvean.codevean.feature.core.CoreModelOption
import com.sidvean.codevean.feature.core.CoreUiState
import com.sidvean.codevean.feature.core.ToolIntent
import com.sidvean.codevean.feature.core.ToolIntentRouter
import com.sidvean.codevean.feature.core.engine.AgentEngineDefaults
import com.sidvean.codevean.feature.weave.computeSelectionLineRangeLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class CoreLearnModeTest {

    private fun createEngine(): AgentEngine {
        val context = RuntimeEnvironment.getApplication()
        val vault = SecretVault(context)
        val workspaceFileManager = WorkspaceFileManager(context)
        val gitHubApiClient = GitHubApiClient(secretVault = vault)
        val settingsRepository = SettingsRepository(context)
        val runtimeManager = ExecutionRuntimeManager(
            context = context,
            gitHubApiClient = gitHubApiClient,
            workspaceFileManager = workspaceFileManager,
            secretVault = vault,
            settingsRepository = settingsRepository
        )
        val aiClient = MultiProviderAiClient(
            secretVault = vault,
            geminiApiClient = GeminiApiClient(secretVault = vault)
        )
        return AgentEngine(
            multiProviderAiClient = aiClient,
            workspaceFileManager = workspaceFileManager,
            executionRuntimeManager = runtimeManager
        )
    }

    @Test
    fun isTeachingIntent_detectsPositiveTeachingPrompts() {
        assertTrue(ToolIntentRouter.isTeachingIntent("teach me pointers"))
        assertTrue(ToolIntentRouter.isTeachingIntent("explain why fseek failed"))
        assertTrue(ToolIntentRouter.isTeachingIntent("dry run this loop"))
        assertTrue(ToolIntentRouter.isTeachingIntent("give me a hint"))
        assertTrue(ToolIntentRouter.isTeachingIntent("walk me through recursion without editing my file"))
        assertTrue(ToolIntentRouter.isTeachingIntent("ask me a viva question on structs"))
        assertTrue(ToolIntentRouter.isTeachingIntent("quiz me on Big-O"))
    }

    @Test
    fun isTeachingIntent_rejectsExplicitBuildAndEditCommands() {
        assertFalse(ToolIntentRouter.isTeachingIntent("fix hello.c"))
        assertFalse(ToolIntentRouter.isTeachingIntent("rewrite main.c"))
        assertFalse(ToolIntentRouter.isTeachingIntent("add a navbar"))
        assertFalse(ToolIntentRouter.isTeachingIntent("explain why it failed and fix hello.c"))
        assertFalse(ToolIntentRouter.isTeachingIntent("teach me then edit main.c"))
        assertFalse(ToolIntentRouter.isTeachingIntent("give me a hint and apply the fix"))
        assertFalse(ToolIntentRouter.isTeachingIntent(""))
    }

    @Test
    fun corePermissionMode_learnAndPlanAreReadOnlyLocked() {
        assertTrue(CorePermissionMode.LEARN.isReadOnlyLocked)
        assertTrue(CorePermissionMode.PLAN_READ_ONLY.isReadOnlyLocked)
        assertFalse(CorePermissionMode.DEFAULT.isReadOnlyLocked)
        assertFalse(CorePermissionMode.AUTO_EDIT.isReadOnlyLocked)
    }

    @Test
    fun declaredTools_readOnlyLockedStripsAllMutatingAndExecuteTools() {
        val engine = createEngine()
        for (intent in ToolIntent.entries) {
            val tools = engine.declaredTools(
                includeRunCommand = true,
                intent = intent,
                forceIncludeRunCommand = true,
                readOnlyLocked = true
            ).map { it.name }.toSet()

            val leaked = tools.intersect(AgentEngineDefaults.READ_ONLY_BLOCKED_TOOLS)
            assertTrue(
                "Intent $intent leaked mutating/execute tools when readOnlyLocked=true: $leaked",
                leaked.isEmpty()
            )
        }
        val generalReadOnly = engine.declaredTools(
            includeRunCommand = true,
            intent = ToolIntent.GENERAL,
            readOnlyLocked = true
        ).map { it.name }.toSet()
        assertTrue(AgentEngineDefaults.TOOL_READ_FILE in generalReadOnly)
        assertTrue(AgentEngineDefaults.TOOL_LIST_FILES in generalReadOnly)
        assertTrue(AgentEngineDefaults.TOOL_GET_DIAGNOSTICS in generalReadOnly)
        assertFalse(AgentEngineDefaults.TOOL_PROPOSE_EDIT in generalReadOnly)
        assertFalse(AgentEngineDefaults.TOOL_PATCH_FILE in generalReadOnly)
        assertFalse(AgentEngineDefaults.TOOL_DELETE_FILE in generalReadOnly)
        assertFalse(AgentEngineDefaults.TOOL_RUN_CODE in generalReadOnly)
        assertFalse(AgentEngineDefaults.TOOL_RUN_COMMAND in generalReadOnly)
    }

    @Test
    fun readOnlyBlockedReason_returnsLearnMessageForLearnMode() {
        assertEquals(
            AgentEngineDefaults.LEARN_MODE_READ_ONLY_REASON,
            AgentEngineDefaults.readOnlyBlockedReason(
                CorePermissionMode.LEARN,
                "Plan / Read-Only mode prohibits deleting files."
            )
        )
        assertEquals(
            "Plan / Read-Only mode prohibits deleting files.",
            AgentEngineDefaults.readOnlyBlockedReason(
                CorePermissionMode.PLAN_READ_ONLY,
                "Plan / Read-Only mode prohibits deleting files."
            )
        )
    }

    @Test
    fun buildSystemPrompt_includesLearnPedagogyInBothFullAndCompactModes() {
        val engine = createEngine()
        val fullPrompt = engine.buildSystemPrompt(
            workspaceName = "ds_lab",
            permissionMode = CorePermissionMode.LEARN,
            compactForSmallContext = false
        )
        assertTrue(fullPrompt.contains("Learn mode (read-only tutor)"))
        assertTrue(fullPrompt.contains("Strict One-Step-Per-Turn Pacing"))
        assertTrue(fullPrompt.contains("```hint```"))
        assertTrue(fullPrompt.contains("```trace```"))
        assertTrue(fullPrompt.contains("[!TAKEAWAY]"))

        val compactPrompt = engine.buildSystemPrompt(
            workspaceName = "ds_lab",
            permissionMode = CorePermissionMode.LEARN,
            compactForSmallContext = true
        )
        assertTrue(compactPrompt.contains("Socratic Tutor Rules (Learn mode)"))
        assertTrue(compactPrompt.contains("```hint```"))
        assertTrue(compactPrompt.contains("```trace```"))

        val defaultPrompt = engine.buildSystemPrompt(
            workspaceName = "ds_lab",
            permissionMode = CorePermissionMode.DEFAULT,
            compactForSmallContext = false
        )
        assertTrue(defaultPrompt.contains("[!TAKEAWAY]"))
    }

    @Test
    fun coreUiState_modelPillLabelShowsLearnSuffix() {
        val model = CoreModelOption.DEFAULT
        val learnState = CoreUiState(
            selectedProvider = AiProvider.GITHUB_COPILOT,
            selectedModel = model,
            permissionMode = CorePermissionMode.LEARN
        )
        assertEquals("${model.displayName} · Learn", learnState.modelPillLabel)

        val readOnlyState = learnState.copy(permissionMode = CorePermissionMode.PLAN_READ_ONLY)
        assertEquals("${model.displayName} · Read-Only", readOnlyState.modelPillLabel)
    }

    @Test
    fun computeSelectionLineRangeLabel_handlesSingleMultiLineAndMissingSelections() {
        val source = "int main() {\n    int x = 1;\n    int y = 2;\n    return x + y;\n}\n"
        assertEquals("line 2", computeSelectionLineRangeLabel(source, "int x = 1;"))
        assertEquals("lines 2-3", computeSelectionLineRangeLabel(source, "    int x = 1;\n    int y = 2;"))
        assertNull(computeSelectionLineRangeLabel(source, "nonexistent line"))
        assertNull(computeSelectionLineRangeLabel(source, "   "))
    }
}
