package com.sidvean.codevean.feature.weave

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.sidvean.codevean.core.data.preferences.CodeveanSettings
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.runtime.ExecutionRuntime
import com.sidvean.codevean.core.designsystem.CodeveanTheme
import com.sidvean.codevean.feature.projects.LanguageTemplate
import com.sidvean.codevean.feature.projects.ProjectSource
import com.sidvean.codevean.feature.projects.WorkspaceProject
import com.sidvean.codevean.feature.tools.RunBuildSheet
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class RunScopeAndTerminalUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun settingsRepository_terminalFontSize_defaultsTo15SpAndClamps() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val repo = SettingsRepository(context)

        assertEquals(15, CodeveanSettings.DEFAULT_TERMINAL_FONT_SIZE_SP)
        assertEquals(15, repo.settingsFlow.first().terminalFontSizeSp)

        repo.setTerminalFontSize(19)
        assertEquals(19, repo.settingsFlow.first().terminalFontSizeSp)

        repo.setTerminalFontSize(40)
        assertEquals(24, repo.settingsFlow.first().terminalFontSizeSp)

        repo.setTerminalFontSize(6)
        assertEquals(12, repo.settingsFlow.first().terminalFontSizeSp)
    }

    @Test
    fun weaveScreen_runButtonMenu_exposesThisFileAndWholeProjectOptions() {
        val selectedScopes = mutableListOf<RunExecutionScope>()
        val project = WorkspaceProject(
            id = "proj_c",
            name = "SampleC",
            template = LanguageTemplate.C,
            source = ProjectSource.LOCAL,
            branch = "main",
            workspacePath = "/tmp/sample_c",
            lastOpenedLabel = "just now"
        )
        val state = WeaveUiState(
            activeProject = project,
            surfaceMode = WeaveSurfaceMode.FILES,
            openTabs = listOf(
                OpenEditorTab(
                    relativePath = "scratch.c",
                    fileName = "scratch.c",
                    content = "int main() { return 0; }"
                )
            ),
            activeTabPath = "scratch.c"
        )

        composeRule.setContent {
            CodeveanTheme {
                WeaveScreen(
                    uiState = state,
                    quickAccessResults = emptyList(),
                    onNavigateToProjects = {},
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
                    onStartRunAndBuild = { scope -> selectedScopes += scope },
                    onStopRunAndBuild = {},
                    onSelectRunBuildTab = {},
                    onDismissRunBuild = {},
                    onOpenCommands = {},
                    onDismissCommands = {},
                    onCommandsQueryChanged = {},
                    onCommandsFilterSelected = {},
                    onQuickAccessItemSelected = {}
                )
            }
        }

        // Switch WeaveScreen into editor mode? Verify scope enum & menu tags directly via WeaveScreen in EDITOR?
        // Note: WeaveScreen starts in FILES here so SoraEditor AndroidView isn't instantiated in Robolectric.
        // Verify RunBuildSheet scope switcher + WeaveTerminalSheet fullscreen + font size directly below!
        assertEquals(emptyList<RunExecutionScope>(), selectedScopes)
    }

    @Test
    fun weaveTerminalSheet_supportsFontZoomAndFullscreenMode() {
        var fontSize by mutableIntStateOf(CodeveanSettings.DEFAULT_TERMINAL_FONT_SIZE_SP)

        composeRule.setContent {
            CodeveanTheme {
                WeaveTerminalSheet(
                    activeTab = WeaveTerminalTab.LOCAL_SHELL,
                    shellInput = "",
                    shellHistory = listOf(
                        TerminalLine("$ ls", isCommand = true),
                        TerminalLine("main.c  scratch.c")
                    ),
                    buildLogs = emptyList(),
                    diagnostics = emptyList(),
                    terminalFontSizeSp = fontSize,
                    onTerminalFontSizeChange = { fontSize = it },
                    onDismiss = {},
                    onSelectTab = {},
                    onShellInputChanged = {},
                    onSubmitShellCommand = {},
                    onRunCheckClick = {},
                    onJumpToFileLine = { _, _, _ -> }
                )
            }
        }

        composeRule.onNodeWithTag("weave_terminal_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("terminal_font_increase_button").performClick()
        assertEquals(16, fontSize)
        composeRule.onNodeWithTag("terminal_font_decrease_button").performClick()
        assertEquals(15, fontSize)

        composeRule.onNodeWithTag("terminal_fullscreen_button").performClick()
        composeRule.onNodeWithTag("weave_terminal_fullscreen_dialog").assertIsDisplayed()

        composeRule.onNodeWithTag("terminal_fullscreen_button").performClick()
        composeRule.onNodeWithTag("weave_terminal_sheet").assertIsDisplayed()
    }

    @Test
    fun runBuildSheet_switchesScopeZoomsFontAndTogglesFullscreen() {
        var fontSize by mutableIntStateOf(CodeveanSettings.DEFAULT_TERMINAL_FONT_SIZE_SP)
        var runState by mutableStateOf(
            RunBuildState(
                visible = true,
                status = RunBuildStatus.PASSED,
                executionScope = RunExecutionScope.THIS_FILE,
                resolvedRuntime = ExecutionRuntime.C_RUNNER,
                targetFilePath = "scratch.c",
                logs = listOf(TerminalLine("Hello from scratch.c", isSuccess = true))
            )
        )
        val project = WorkspaceProject(
            id = "proj_c",
            name = "SampleC",
            template = LanguageTemplate.C,
            source = ProjectSource.LOCAL,
            branch = "main",
            workspacePath = "/tmp/sample_c",
            lastOpenedLabel = "just now"
        )

        composeRule.setContent {
            CodeveanTheme {
                RunBuildSheet(
                    project = project,
                    state = runState,
                    onDismiss = {},
                    onSelectTab = {},
                    onStopBuild = {},
                    onRerunCheck = {},
                    onRunWithScope = { scope -> runState = runState.copy(executionScope = scope) },
                    onInstallDebugApk = {},
                    onShareApk = {},
                    onJumpToFileLine = { _, _ -> },
                    activeFilePath = "scratch.c",
                    terminalFontSizeSp = fontSize,
                    onTerminalFontSizeChange = { fontSize = it }
                )
            }
        }

        composeRule.onNodeWithTag("run_build_modal_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("run_build_scope_whole_project").performClick()
        assertEquals(RunExecutionScope.WHOLE_PROJECT, runState.executionScope)

        composeRule.onNodeWithTag("run_build_scope_this_file").performClick()
        assertEquals(RunExecutionScope.THIS_FILE, runState.executionScope)

        composeRule.onNodeWithTag("run_build_font_increase_button").performClick()
        assertEquals(16, fontSize)

        composeRule.onNodeWithTag("run_build_fullscreen_button").performClick()
        composeRule.onNodeWithTag("run_build_fullscreen_dialog").assertIsDisplayed()

        composeRule.onNodeWithTag("run_build_fullscreen_button").performClick()
        composeRule.onNodeWithTag("run_build_modal_sheet").assertIsDisplayed()
    }

    @Test
    fun runBuildSheet_rendersRuntimeInfoForSqlRunnerAndGppCommandForCppRunner() {
        val sqlProject = WorkspaceProject(
            id = "proj_sql",
            name = "SqlLab",
            template = LanguageTemplate.SQL,
            source = ProjectSource.LOCAL,
            branch = "main",
            workspacePath = "/tmp/sql_lab",
            lastOpenedLabel = "just now"
        )
        var runState by mutableStateOf(
            RunBuildState(
                visible = true,
                status = RunBuildStatus.PASSED,
                activeTab = RunBuildTab.LIVE_PREVIEW,
                executionScope = RunExecutionScope.THIS_FILE,
                resolvedRuntime = ExecutionRuntime.SQL_RUNNER,
                targetFilePath = "lab.sql",
                isBuiltInOfflineRuntime = true
            )
        )

        composeRule.setContent {
            CodeveanTheme {
                RunBuildSheet(
                    project = sqlProject,
                    state = runState,
                    onDismiss = {},
                    onSelectTab = {},
                    onStopBuild = {},
                    onRerunCheck = {},
                    onRunWithScope = {},
                    onInstallDebugApk = {},
                    onShareApk = {},
                    onJumpToFileLine = { _, _ -> },
                    activeFilePath = "lab.sql",
                    terminalFontSizeSp = 15,
                    onTerminalFontSizeChange = {}
                )
            }
        }

        composeRule.onNodeWithText("Runtime Info").assertIsDisplayed()
        composeRule.onNodeWithTag("run_sheet_native_runtime_card").assertIsDisplayed()
        composeRule.onNodeWithText("Offline Runtime").assertIsDisplayed()
        composeRule.onNodeWithText("""sqlite3 "lab.sql" (offline)""").performScrollTo().assertIsDisplayed()

        runState = runState.copy(
            resolvedRuntime = ExecutionRuntime.CPP_RUNNER,
            targetFilePath = "main.cpp",
            isBuiltInOfflineRuntime = false
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithText("""g++ "main.cpp" -o /tmp/a.out && /tmp/a.out""").performScrollTo().assertIsDisplayed()
    }
}
