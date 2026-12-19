package com.sidvean.codevean.feature.core.engine

import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale

enum class ToolTier {
    READ_ONLY,
    SAFE_EDIT,
    DESTRUCTIVE_OR_WIDE
}

sealed interface ToolPermissionDecision {
    data object Allow : ToolPermissionDecision
    data class Deny(val reason: String) : ToolPermissionDecision
    data object RequireApproval : ToolPermissionDecision
}

/**
 * Centralized single source of truth for tool permission tiers and runtime policy evaluation.
 * Invoked once inside `AgentEngine.executeToolCall(...)` before dispatching to any tool handler,
 * and reused by `AgentPromptBuilder.declaredTools(...)` for physical read-only schema stripping.
 */
object ToolPermissionGate {

    val READ_ONLY_TIER: Set<String> = setOf(
        AgentEngineDefaults.TOOL_READ_FILE,
        AgentEngineDefaults.TOOL_READ_FILES,
        AgentEngineDefaults.TOOL_LIST_FILES,
        AgentEngineDefaults.TOOL_SEARCH_FILES,
        AgentEngineDefaults.TOOL_GET_DIAGNOSTICS,
        AgentEngineDefaults.TOOL_GET_BUILD_LOGS,
        AgentEngineDefaults.TOOL_GIT_STATUS,
        AgentEngineDefaults.TOOL_GIT_DIFF,
        AgentEngineDefaults.TOOL_GET_FILE_SYMBOLS,
        AgentEngineDefaults.TOOL_LIST_CHECKPOINTS
    )

    val SAFE_EDIT_TIER: Set<String> = setOf(
        "write_file",
        AgentEngineDefaults.TOOL_PATCH_FILE,
        AgentEngineDefaults.TOOL_PROPOSE_EDIT,
        AgentEngineDefaults.TOOL_WRITE_FILES,
        AgentEngineDefaults.TOOL_CREATE_DIRECTORY,
        AgentEngineDefaults.TOOL_RENAME_FILE,
        AgentEngineDefaults.TOOL_UPDATE_PLAN
    )

    val DESTRUCTIVE_OR_WIDE_TIER: Set<String> = setOf(
        AgentEngineDefaults.TOOL_DELETE_FILE,
        AgentEngineDefaults.TOOL_REPLACE_IN_WORKSPACE,
        AgentEngineDefaults.TOOL_RESTORE_CHECKPOINT,
        AgentEngineDefaults.TOOL_RUN_CODE,
        AgentEngineDefaults.TOOL_RUN_COMMAND,
        AgentEngineDefaults.TOOL_DISPATCH_BACKGROUND_JOB,
        AgentEngineDefaults.TOOL_GIT_COMMIT_AND_PUSH,
        AgentEngineDefaults.TOOL_TRIGGER_APK_BUILD,
        AgentEngineDefaults.TOOL_START_WEB_PREVIEW,
        AgentEngineDefaults.TOOL_RENAME_PROJECT,
        AgentEngineDefaults.TOOL_SAVE_USER_MEMORY,
        AgentEngineDefaults.TOOL_DELETE_USER_MEMORY,
        AgentEngineDefaults.TOOL_MANAGE_ISSUES
    )

    /**
     * Tools that always require explicit user confirmation even when `AUTO_EDIT` is enabled.
     */
    val ALWAYS_CONFIRM_IN_AUTO_EDIT: Set<String> = setOf(
        AgentEngineDefaults.TOOL_DELETE_FILE,
        AgentEngineDefaults.TOOL_REPLACE_IN_WORKSPACE,
        AgentEngineDefaults.TOOL_RESTORE_CHECKPOINT,
        AgentEngineDefaults.TOOL_DELETE_USER_MEMORY,
        AgentEngineDefaults.TOOL_RUN_CODE,
        AgentEngineDefaults.TOOL_RUN_COMMAND,
        AgentEngineDefaults.TOOL_DISPATCH_BACKGROUND_JOB,
        AgentEngineDefaults.TOOL_GIT_COMMIT_AND_PUSH,
        AgentEngineDefaults.TOOL_TRIGGER_APK_BUILD,
        AgentEngineDefaults.TOOL_START_WEB_PREVIEW
    )

    /**
     * Tools physically stripped from declared schemas in `PLAN_READ_ONLY` and `LEARN` modes.
     * Keeps all `READ_ONLY` tools plus `update_plan`.
     */
    val READ_ONLY_STRIPPED_TOOLS: Set<String> =
        (SAFE_EDIT_TIER - AgentEngineDefaults.TOOL_UPDATE_PLAN) + DESTRUCTIVE_OR_WIDE_TIER

    fun classifyTier(toolName: String): ToolTier = when (toolName) {
        in READ_ONLY_TIER -> ToolTier.READ_ONLY
        in SAFE_EDIT_TIER -> ToolTier.SAFE_EDIT
        in DESTRUCTIVE_OR_WIDE_TIER -> ToolTier.DESTRUCTIVE_OR_WIDE
        else -> ToolTier.DESTRUCTIVE_OR_WIDE
    }

    fun isReadOnlyCall(toolName: String, args: JsonObject): Boolean {
        if (toolName in READ_ONLY_TIER || toolName == AgentEngineDefaults.TOOL_UPDATE_PLAN) {
            return true
        }
        if (toolName == AgentEngineDefaults.TOOL_MANAGE_ISSUES) {
            val action = args["action"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT)
            return action == null || action == "list" || action == "get" || action == "read"
        }
        return false
    }

    fun requiresConfirmationInAutoEdit(toolName: String): Boolean =
        toolName in ALWAYS_CONFIRM_IN_AUTO_EDIT

    fun evaluate(
        toolName: String,
        args: JsonObject,
        permissionMode: CorePermissionMode
    ): ToolPermissionDecision {
        // `manage_issues` supports read-only listing inside read-only modes.
        val isIssueReadAction = toolName == AgentEngineDefaults.TOOL_MANAGE_ISSUES &&
            run {
                val action = args["action"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT)
                action == null || action == "list" || action == "get" || action == "read"
            }

        if (isIssueReadAction) return ToolPermissionDecision.Allow

        val tier = classifyTier(toolName)
        if (tier == ToolTier.READ_ONLY || toolName == AgentEngineDefaults.TOOL_UPDATE_PLAN) {
            return ToolPermissionDecision.Allow
        }

        return when (permissionMode) {
            CorePermissionMode.PLAN_READ_ONLY,
            CorePermissionMode.LEARN -> ToolPermissionDecision.Deny(
                reason = AgentEngineDefaults.readOnlyBlockedReason(
                    permissionMode = permissionMode,
                    planReason = planReadOnlyReason(toolName, args)
                )
            )
            CorePermissionMode.AUTO_EDIT -> {
                if (toolName in ALWAYS_CONFIRM_IN_AUTO_EDIT) {
                    ToolPermissionDecision.RequireApproval
                } else {
                    ToolPermissionDecision.Allow
                }
            }
            CorePermissionMode.DEFAULT -> {
                if (toolName == AgentEngineDefaults.TOOL_SAVE_USER_MEMORY) {
                    ToolPermissionDecision.Allow
                } else {
                    ToolPermissionDecision.RequireApproval
                }
            }
        }
    }

    private fun planReadOnlyReason(toolName: String, args: JsonObject): String = when (toolName) {
        AgentEngineDefaults.TOOL_PATCH_FILE,
        AgentEngineDefaults.TOOL_PROPOSE_EDIT,
        AgentEngineDefaults.TOOL_WRITE_FILES,
        "write_file" -> "Plan / Read-Only mode is active. Explain the edit in markdown instead of modifying files."
        AgentEngineDefaults.TOOL_DELETE_FILE -> "Plan / Read-Only mode prohibits deleting files."
        AgentEngineDefaults.TOOL_RENAME_FILE -> "Plan / Read-Only mode prohibits renaming files."
        AgentEngineDefaults.TOOL_RENAME_PROJECT -> "Plan / Read-Only mode prohibits renaming projects."
        AgentEngineDefaults.TOOL_CREATE_DIRECTORY -> "Plan / Read-Only mode prohibits creating directories."
        AgentEngineDefaults.TOOL_REPLACE_IN_WORKSPACE -> "Plan / Read-Only mode prohibits workspace replacements."
        AgentEngineDefaults.TOOL_RESTORE_CHECKPOINT -> "Plan / Read-Only mode prohibits restoring checkpoints."
        AgentEngineDefaults.TOOL_RUN_CODE -> "Plan / Read-Only mode prohibits executing code."
        AgentEngineDefaults.TOOL_RUN_COMMAND -> "Plan / Read-Only mode prohibits command execution."
        AgentEngineDefaults.TOOL_DISPATCH_BACKGROUND_JOB -> "Plan / Read-Only mode prohibits dispatching background jobs."
        AgentEngineDefaults.TOOL_GIT_COMMIT_AND_PUSH -> "Plan / Read-Only mode prohibits committing and pushing changes to GitHub."
        AgentEngineDefaults.TOOL_START_WEB_PREVIEW -> "Plan / Read-Only mode prohibits starting the local web preview server."
        AgentEngineDefaults.TOOL_TRIGGER_APK_BUILD -> "Plan / Read-Only mode prohibits dispatching GitHub Actions APK builds."
        AgentEngineDefaults.TOOL_SAVE_USER_MEMORY,
        AgentEngineDefaults.TOOL_DELETE_USER_MEMORY -> "Plan / Read-Only mode prohibits modifying saved user memory."
        AgentEngineDefaults.TOOL_MANAGE_ISSUES -> {
            val action = args["action"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT)
            when (action) {
                "create" -> "Plan / Read-Only mode prohibits creating project issues."
                "delete" -> "Plan / Read-Only mode prohibits deleting project issues."
                else -> "Plan / Read-Only mode prohibits updating project issues."
            }
        }
        else -> "Plan / Read-Only mode prohibits '$toolName'."
    }
}
