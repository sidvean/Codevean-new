package com.sidvean.codevean

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sidvean.codevean.core.data.preferences.CodeveanSettings
import com.sidvean.codevean.core.data.preferences.ThemeFamily
import com.sidvean.codevean.core.data.preferences.ThemeSurfaceMode
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.CopilotQuotaSnapshot
import com.sidvean.codevean.core.data.remote.CopilotUsageReport
import com.sidvean.codevean.core.data.runtime.ExecutionRuntime
import com.sidvean.codevean.core.designsystem.CodeveanTheme
import com.sidvean.codevean.feature.core.components.CoreComposerBar
import com.sidvean.codevean.feature.onboarding.OnboardingScreen
import com.sidvean.codevean.feature.onboarding.OnboardingStarter
import com.sidvean.codevean.feature.projects.LanguageTemplate
import com.sidvean.codevean.feature.projects.ProjectSource
import com.sidvean.codevean.feature.projects.ProjectsLoadState
import com.sidvean.codevean.feature.projects.ProjectsScreen
import com.sidvean.codevean.feature.projects.ProjectsSheetState
import com.sidvean.codevean.feature.projects.ProjectsUiState
import com.sidvean.codevean.feature.projects.WorkspaceProject
import com.sidvean.codevean.feature.tools.AppSettingsScreen
import com.sidvean.codevean.feature.tools.ToolsScreenState
import com.sidvean.codevean.feature.tools.ToolsUiState
import com.sidvean.codevean.feature.weave.OpenEditorTab
import com.sidvean.codevean.feature.weave.RunBuildState
import com.sidvean.codevean.feature.weave.RunBuildStatus
import com.sidvean.codevean.feature.weave.RunBuildTab
import com.sidvean.codevean.feature.weave.RunExecutionScope
import com.sidvean.codevean.feature.weave.WeaveScreen
import com.sidvean.codevean.feature.weave.WeaveSurfaceMode
import com.sidvean.codevean.feature.weave.WeaveUiState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CriticalPathComposeUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun onboardingWizard_togglesCarbonAndPaperThemes_advancesOffline_andSelectsStarter() {
        var selectedTheme by mutableStateOf(ThemeFamily.DEFAULT)
        var selectedSurface by mutableStateOf(ThemeSurfaceMode.TRUE_DARK)
        var selectedStarter by mutableStateOf<OnboardingStarter?>(null)
        var completedToProjects by mutableStateOf(false)

        composeRule.setContent {
            CodeveanTheme(
                themeFamily = selectedTheme,
                themeSurfaceMode = selectedSurface
            ) {
                OnboardingScreen(
                    selectedThemeFamily = selectedTheme,
                    selectedThemeSurfaceMode = selectedSurface,
                    projectsUiState = ProjectsUiState(),
                    gitHubTokenDraft = "",
                    gitHubTokenError = null,
                    isSavingGitHubToken = false,
                    onSelectTheme = { family, mode ->
                        selectedTheme = family
                        selectedSurface = mode
                    },
                    onContinueWithGitHub = {},
                    onGitHubTokenDraftChanged = {},
                    onSaveGitHubPat = {},
                    onStarterSelected = { starter -> selectedStarter = starter },
                    onCompleteToProjects = { completedToProjects = true },
                    onSkip = {},
                    onDismissSheet = {},
                    onCloneRepoInputChanged = {},
                    onCloneBranchSelected = {},
                    onSubmitCloneRepo = {},
                    onCloneSearchModeChanged = {},
                    onGlobalSearchQueryChanged = {},
                    onGlobalLanguageFilterChanged = {},
                    onGlobalSortChanged = {},
                    onRetryGlobalSearch = {},
                    onSelectGlobalSearchRepo = {},
                    onQuickCloneGlobalSearchRepo = {}
                )
            }
        }

        // Toggle Carbon OLED -> Ryoku Paper -> Carbon OLED
        composeRule.onNodeWithTag("onboarding_theme_paper").performClick()
        composeRule.waitForIdle()
        assertEquals(ThemeFamily.PAPER, selectedTheme)

        composeRule.onNodeWithTag("onboarding_theme_carbon").performClick()
        composeRule.waitForIdle()
        assertEquals(ThemeFamily.DEFAULT, selectedTheme)

        // Advance Step 1 -> Step 2 (GitHub connect)
        composeRule.onNodeWithTag("onboarding_primary_cta").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodesWithTag("onboarding_continue_offline_button")
                .fetchSemanticsNodes().isNotEmpty()
        }

        // Continue offline -> Step 3 (Starter launcher)
        composeRule.onNodeWithTag("onboarding_continue_offline_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodesWithTag("onboarding_starter_c")
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("onboarding_starter_c").performClick()
        composeRule.waitForIdle()
        assertEquals(OnboardingStarter.C, selectedStarter)

        composeRule.onNodeWithTag("onboarding_primary_cta").performClick()
        composeRule.waitForIdle()
        assertTrue(completedToProjects)
    }

    @Test
    fun projectsToCreateToWeave_runsTxtDocumentPreview() {
        val existingProject = WorkspaceProject(
            id = "proj_existing",
            name = "Existing C",
            template = LanguageTemplate.C,
            source = ProjectSource.LOCAL,
            branch = "main",
            workspacePath = "/data/user/0/com.sidvean.codevean/files/workspaces/existing",
            lastOpenedLabel = "2m ago"
        )
        var projectsUiState by mutableStateOf(
            ProjectsUiState(
                loadState = ProjectsLoadState.Content(
                    recentProject = existingProject,
                    workspaces = listOf(existingProject)
                )
            )
        )
        var activeProject by mutableStateOf<WorkspaceProject?>(null)
        var weaveState by mutableStateOf(WeaveUiState())

        composeRule.setContent {
            CodeveanTheme {
                val currentProject = activeProject
                if (currentProject == null) {
                    ProjectsScreen(
                        uiState = projectsUiState,
                        onRetryLoad = {},
                        onToggleSearch = {},
                        onSearchQueryChanged = {},
                        onWorkspaceClick = {},
                        onExportWorkspaceZip = {},
                        onRequestDeleteWorkspace = {},
                        onCancelDeleteWorkspace = {},
                        onConfirmDeleteWorkspace = {},
                        onOpenAccountSheet = {},
                        onOpenCreateSheet = {
                            projectsUiState = projectsUiState.copy(
                                activeSheet = ProjectsSheetState.CreateLocalProject(
                                    selectedTemplate = LanguageTemplate.PYTHON,
                                    projectName = "",
                                    workspacePath = "/workspaces/new"
                                )
                            )
                        },
                        onOpenCloneSheet = {},
                        onDismissSheet = {
                            projectsUiState = projectsUiState.copy(activeSheet = ProjectsSheetState.None)
                        },
                        onTemplateSelected = {},
                        onCreateNameChanged = { typed ->
                            val sheet = projectsUiState.activeSheet as? ProjectsSheetState.CreateLocalProject
                            if (sheet != null) {
                                projectsUiState = projectsUiState.copy(
                                    activeSheet = sheet.copy(
                                        projectName = typed,
                                        workspacePath = "/workspaces/$typed"
                                    )
                                )
                            }
                        },
                        onSubmitCreateProject = {
                            val sheet = projectsUiState.activeSheet as? ProjectsSheetState.CreateLocalProject
                            if (sheet != null) {
                                val created = WorkspaceProject(
                                    id = "proj_created",
                                    name = sheet.projectName,
                                    template = sheet.selectedTemplate,
                                    source = ProjectSource.LOCAL,
                                    branch = "main",
                                    workspacePath = "/tmp/${sheet.projectName}",
                                    lastOpenedLabel = "just now"
                                )
                                projectsUiState = projectsUiState.copy(activeSheet = ProjectsSheetState.None)
                                activeProject = created
                                weaveState = WeaveUiState(
                                    activeProject = created,
                                    surfaceMode = WeaveSurfaceMode.FILES,
                                    openTabs = listOf(
                                        OpenEditorTab(
                                            relativePath = "notes.txt",
                                            fileName = "notes.txt",
                                            content = "Line 1: Arrays\nLine 2: Pointers"
                                        )
                                    ),
                                    activeTabPath = "notes.txt"
                                )
                            }
                        },
                        onCloneRepoInputChanged = {},
                        onCloneBranchSelected = {},
                        onSubmitCloneRepo = {}
                    )
                } else {
                    WeaveScreen(
                        uiState = weaveState,
                        quickAccessResults = emptyList(),
                        onNavigateToProjects = { activeProject = null },
                        onSetSurfaceMode = {},
                        onToggleFilesSearch = {},
                        onFilesSearchQueryChanged = {},
                        onOpenFile = { _, _, _ -> },
                        onConsumePendingJump = {},
                        onSelectTab = {},
                        onCloseTab = {},
                        onEditorTextChanged = { _, _ -> },
                        onCursorPositionChanged = { _, _ -> },
                        onSaveFile = {},
                        onToggleFindReplace = {},
                        onFindQueryChanged = {},
                        onReplaceTextChanged = {},
                        onToggleFindCaseSensitive = {},
                        onToggleFindShowReplace = {},
                        onToggleFolder = {},
                        onNewFileClick = {},
                        onNewFolderClick = {},
                        onRenameEntryClick = {},
                        onDeleteEntryClick = {},
                        onFilesDialogInputChanged = {},
                        onDismissFilesDialog = {},
                        onSubmitFilesDialog = {},
                        onOpenTerminal = {},
                        onDismissTerminal = {},
                        onSelectTerminalTab = {},
                        onShellInputChanged = {},
                        onSubmitShellCommand = {},
                        onStartRunAndBuild = { scope ->
                            val docText = weaveState.activeTab?.content.orEmpty()
                            val docPath = weaveState.activeTab?.relativePath ?: "notes.txt"
                            weaveState = weaveState.copy(
                                runBuild = RunBuildState(
                                    visible = true,
                                    activeTab = RunBuildTab.LIVE_PREVIEW,
                                    status = RunBuildStatus.PASSED,
                                    executionScope = scope,
                                    resolvedRuntime = ExecutionRuntime.TEXT_PREVIEW,
                                    targetFilePath = docPath,
                                    previewDocumentPath = docPath,
                                    previewDocumentContent = docText
                                )
                            )
                        },
                        onStopRunAndBuild = {},
                        onSelectRunBuildTab = { tab ->
                            weaveState = weaveState.copy(
                                runBuild = weaveState.runBuild.copy(activeTab = tab)
                            )
                        },
                        onDismissRunBuild = {
                            weaveState = weaveState.copy(
                                runBuild = weaveState.runBuild.copy(visible = false)
                            )
                        },
                        onOpenCommands = {},
                        onDismissCommands = {},
                        onCommandsQueryChanged = {},
                        onCommandsFilterSelected = {},
                        onQuickAccessItemSelected = {}
                    )
                }
            }
        }

        // Open Create Project modal sheet from Projects Home
        composeRule.onNodeWithTag("projects_new_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodesWithTag("create_project_name_input")
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("create_project_name_input").performTextInput("lab_notes")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("create_project_submit_button").performClick()

        // Wait for Weave screen and trigger Run -> This file (.txt preview)
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodesWithTag("weave_run_button")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("weave_run_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("weave_run_this_file_option").performClick()

        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodesWithTag("run_sheet_document_preview_card")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("run_sheet_document_preview_card").assertIsDisplayed()
        composeRule.onNodeWithTag("run_sheet_document_stats_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("run_sheet_text_preview_body").assertIsDisplayed()
    }

    @Test
    fun coreComposerBar_sendStopMorphAndQuotaPopoverWork() {
        val inputFlow = MutableStateFlow("")
        var isStreaming by mutableStateOf(false)
        var sendCount by mutableIntStateOf(0)
        var stopCount by mutableIntStateOf(0)
        var quotaRefreshCount by mutableIntStateOf(0)

        composeRule.setContent {
            CodeveanTheme {
                CoreComposerBar(
                    inputFlow = inputFlow,
                    selectedChips = emptySet(),
                    showExtraChips = false,
                    isStreaming = isStreaming,
                    onInputChanged = { inputFlow.value = it },
                    onToggleExtraChips = {},
                    onToggleContextChip = {},
                    onSend = {
                        sendCount++
                        isStreaming = true
                    },
                    onStop = {
                        stopCount++
                        isStreaming = false
                    },
                    selectedProvider = AiProvider.GITHUB_COPILOT,
                    copilotUsage = CopilotUsageReport(
                        plan = "pro",
                        resetDate = "2027-01-01",
                        snapshots = mapOf(
                            "premium_interactions" to CopilotQuotaSnapshot(
                                entitlement = 300,
                                remaining = 240,
                                percentRemaining = 80.0
                            )
                        )
                    ),
                    onRefreshQuota = { quotaRefreshCount++ }
                )
            }
        }

        // Disabled when prompt is blank
        composeRule.onNodeWithTag("core_composer_send_button").assertIsNotEnabled()

        // Typing enables send; tapping send switches into streaming Stop control
        composeRule.onNodeWithTag("core_composer_input").performTextInput("Explain pointers")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("core_composer_send_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(1, sendCount)
        assertTrue(isStreaming)

        composeRule.onNodeWithTag("core_composer_stop_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, stopCount)
        assertFalse(isStreaming)

        // Tap quota pill -> popover opens & refresh callback fires
        composeRule.onNodeWithTag("core_quota_micro_pill").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("core_quota_popover").assertIsDisplayed()
        composeRule.onNodeWithTag("core_quota_refresh_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, quotaRefreshCount)
    }

    @Test
    fun appSettingsScreen_searchFiltersSectionsAndTogglesDeveloperMode() {
        var settings by mutableStateOf(CodeveanSettings(developerModeEnabled = false))

        composeRule.setContent {
            CodeveanTheme {
                AppSettingsScreen(
                    uiState = ToolsUiState(
                        screenState = ToolsScreenState.Content,
                        settings = settings
                    ),
                    onNavigateBack = {},
                    onFontSizeChanged = {},
                    onTabWidthChanged = {},
                    onWordWrapChanged = {},
                    onAutoSaveChanged = {},
                    onThemeFamilyChanged = {},
                    onThemeSurfaceModeChanged = {},
                    onOpenKeyboardAccessory = {},
                    onClearOfflineCache = {},
                    onCustomRunnerUrlChanged = {},
                    onCustomRunnerTokenChanged = {},
                    onSaveCustomRunner = {},
                    onClearCustomRunnerToken = {},
                    onTestCustomRunnerHealth = {},
                    onDeveloperModeChanged = { enabled ->
                        settings = settings.copy(developerModeEnabled = enabled)
                    }
                )
            }
        }

        // Filter settings by "developer" so unrelated sections hide and row stays directly visible
        composeRule.onNodeWithTag("settings_search_input").performTextInput("developer")
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Appearance").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_developer_mode_row")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(settings.developerModeEnabled)

        composeRule.onNodeWithTag("settings_developer_mode_row").performClick()
        composeRule.waitForIdle()
        assertFalse(settings.developerModeEnabled)
    }
}
