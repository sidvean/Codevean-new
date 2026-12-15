package com.sidvean.codevean.feature.weave

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.CodeveanSettings
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle

/**
 * Screen 04 — Terminal & logs modal bottom sheet (with full-screen toggle & zoomable output).
 * Provides sandboxed Local shell, Build logs, and interactive Problems jump list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeaveTerminalSheet(
    activeTab: WeaveTerminalTab,
    shellInput: String,
    shellHistory: List<TerminalLine>,
    buildLogs: List<TerminalLine>,
    diagnostics: List<CodeDiagnostic>,
    isGitHubConnected: Boolean = false,
    gitHubUserLogin: String? = null,
    linkedRepoSlug: String? = null,
    isTermuxReady: Boolean = false,
    isStartingCodespace: Boolean = false,
    recentCommands: List<String> = emptyList(),
    presetCommands: List<String> = emptyList(),
    terminalFontSizeSp: Int = CodeveanSettings.DEFAULT_TERMINAL_FONT_SIZE_SP,
    onTerminalFontSizeChange: (Int) -> Unit = {},
    onDismiss: () -> Unit,
    onSelectTab: (WeaveTerminalTab) -> Unit,
    onShellInputChanged: (String) -> Unit,
    onSubmitShellCommand: () -> Unit,
    onRunQuickCommand: (String) -> Unit = {},
    onSaveCurrentAsPreset: () -> Unit = {},
    onFixProblemWithCore: (CodeDiagnostic) -> Unit = {},
    onOpenCloudShell: () -> Unit = {},
    onRunCheckClick: () -> Unit,
    onJumpToFileLine: (String, Int, Int) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var isFullscreen by rememberSaveable { mutableStateOf(false) }

    if (isFullscreen) {
        Dialog(
            onDismissRequest = { isFullscreen = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            BackHandler { isFullscreen = false }
            Surface(
                color = colors.surface,
                contentColor = colors.textPrimary,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("weave_terminal_fullscreen_dialog")
            ) {
                WeaveTerminalContent(
                    activeTab = activeTab,
                    shellInput = shellInput,
                    shellHistory = shellHistory,
                    buildLogs = buildLogs,
                    diagnostics = diagnostics,
                    isGitHubConnected = isGitHubConnected,
                    gitHubUserLogin = gitHubUserLogin,
                    linkedRepoSlug = linkedRepoSlug,
                    isTermuxReady = isTermuxReady,
                    isStartingCodespace = isStartingCodespace,
                    recentCommands = recentCommands,
                    presetCommands = presetCommands,
                    terminalFontSizeSp = terminalFontSizeSp,
                    onTerminalFontSizeChange = onTerminalFontSizeChange,
                    isFullscreen = true,
                    onToggleFullscreen = { isFullscreen = false },
                    onDismiss = {
                        isFullscreen = false
                        onDismiss()
                    },
                    onSelectTab = onSelectTab,
                    onShellInputChanged = onShellInputChanged,
                    onSubmitShellCommand = onSubmitShellCommand,
                    onRunQuickCommand = onRunQuickCommand,
                    onSaveCurrentAsPreset = onSaveCurrentAsPreset,
                    onFixProblemWithCore = onFixProblemWithCore,
                    onOpenCloudShell = onOpenCloudShell,
                    onRunCheckClick = onRunCheckClick,
                    onJumpToFileLine = onJumpToFileLine,
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = colors.surface,
            contentColor = colors.textPrimary,
            scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            dragHandle = { CodeveanSheetDragHandle() },
            modifier = Modifier.testTag("weave_terminal_sheet")
        ) {
            WeaveTerminalContent(
                activeTab = activeTab,
                shellInput = shellInput,
                shellHistory = shellHistory,
                buildLogs = buildLogs,
                diagnostics = diagnostics,
                isGitHubConnected = isGitHubConnected,
                gitHubUserLogin = gitHubUserLogin,
                linkedRepoSlug = linkedRepoSlug,
                isTermuxReady = isTermuxReady,
                isStartingCodespace = isStartingCodespace,
                recentCommands = recentCommands,
                presetCommands = presetCommands,
                terminalFontSizeSp = terminalFontSizeSp,
                onTerminalFontSizeChange = onTerminalFontSizeChange,
                isFullscreen = false,
                onToggleFullscreen = { isFullscreen = true },
                onDismiss = onDismiss,
                onSelectTab = onSelectTab,
                onShellInputChanged = onShellInputChanged,
                onSubmitShellCommand = onSubmitShellCommand,
                onRunQuickCommand = onRunQuickCommand,
                onSaveCurrentAsPreset = onSaveCurrentAsPreset,
                onFixProblemWithCore = onFixProblemWithCore,
                onOpenCloudShell = onOpenCloudShell,
                onRunCheckClick = onRunCheckClick,
                onJumpToFileLine = onJumpToFileLine,
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp)
            )
        }
    }
}

@Composable
private fun WeaveTerminalContent(
    activeTab: WeaveTerminalTab,
    shellInput: String,
    shellHistory: List<TerminalLine>,
    buildLogs: List<TerminalLine>,
    diagnostics: List<CodeDiagnostic>,
    isGitHubConnected: Boolean,
    gitHubUserLogin: String?,
    linkedRepoSlug: String?,
    isTermuxReady: Boolean,
    isStartingCodespace: Boolean,
    recentCommands: List<String>,
    presetCommands: List<String>,
    terminalFontSizeSp: Int,
    onTerminalFontSizeChange: (Int) -> Unit,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onDismiss: () -> Unit,
    onSelectTab: (WeaveTerminalTab) -> Unit,
    onShellInputChanged: (String) -> Unit,
    onSubmitShellCommand: () -> Unit,
    onRunQuickCommand: (String) -> Unit,
    onSaveCurrentAsPreset: () -> Unit,
    onFixProblemWithCore: (CodeDiagnostic) -> Unit,
    onOpenCloudShell: () -> Unit,
    onRunCheckClick: () -> Unit,
    onJumpToFileLine: (String, Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val listState = rememberLazyListState()
    val effectiveFontSize = terminalFontSizeSp.coerceIn(12, 24)

    LaunchedEffect(shellHistory.size, activeTab) {
        if (activeTab == WeaveTerminalTab.LOCAL_SHELL && shellHistory.isNotEmpty()) {
            listState.animateScrollToItem(shellHistory.lastIndex)
        }
    }

    Column(modifier = modifier) {
        // Header with font-size controls, fullscreen toggle, and close
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.weave_terminal_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            TerminalHeaderActions(
                fontSizeSp = effectiveFontSize,
                onFontSizeChange = onTerminalFontSizeChange,
                isFullscreen = isFullscreen,
                onToggleFullscreen = onToggleFullscreen,
                onDismiss = onDismiss,
                decreaseTag = "terminal_font_decrease_button",
                increaseTag = "terminal_font_increase_button",
                fullscreenTag = "terminal_fullscreen_button",
                closeTag = "terminal_close_button"
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // 3-tab selector: Local shell | Build logs | Problems N
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TerminalTabLabel(
                label = stringResource(R.string.weave_terminal_tab_shell),
                selected = activeTab == WeaveTerminalTab.LOCAL_SHELL,
                onClick = { onSelectTab(WeaveTerminalTab.LOCAL_SHELL) },
                testTag = "terminal_tab_shell"
            )
            TerminalTabLabel(
                label = stringResource(R.string.weave_terminal_tab_build),
                selected = activeTab == WeaveTerminalTab.BUILD_LOGS,
                onClick = { onSelectTab(WeaveTerminalTab.BUILD_LOGS) },
                testTag = "terminal_tab_build"
            )
            TerminalTabLabel(
                label = "${stringResource(R.string.weave_terminal_tab_problems)} ${diagnostics.size}",
                selected = activeTab == WeaveTerminalTab.PROBLEMS,
                onClick = { onSelectTab(WeaveTerminalTab.PROBLEMS) },
                testTag = "terminal_tab_problems"
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Console container (#0A0A0A bordered card)
        val consoleBoxModifier = if (isFullscreen) {
            Modifier
                .fillMaxWidth()
                .weight(1f)
        } else {
            Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(min = 180.dp, max = 360.dp)
        }

        Column(
            modifier = consoleBoxModifier
                .clip(RoundedCornerShape(10.dp))
                .background(colors.canvas)
                .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                .padding(14.dp)
        ) {
            when (activeTab) {
                WeaveTerminalTab.LOCAL_SHELL -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("terminal_shell_output_list"),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(
                            count = shellHistory.size,
                            key = { index -> "shell_$index" }
                        ) { index ->
                            TerminalOutputLine(
                                line = shellHistory[index],
                                fontSizeSp = effectiveFontSize,
                                onJump = onJumpToFileLine
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    HairlineDivider()
                    Spacer(modifier = Modifier.height(6.dp))

                    // Quick command presets & recent history chips
                    val combinedChips = (presetCommands + recentCommands).distinct().take(10)
                    if (combinedChips.isNotEmpty() || shellInput.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            combinedChips.forEach { cmd ->
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.surface)
                                        .border(1.dp, colors.hairline, CircleShape)
                                        .clickable(role = Role.Button) { onRunQuickCommand(cmd) }
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                        .testTag("terminal_quick_chip_$cmd")
                                ) {
                                    Text(
                                        text = cmd,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = RobotoMonoFontFamily,
                                            fontSize = 11.5.sp
                                        ),
                                        color = colors.textSecondary,
                                        maxLines = 1
                                    )
                                }
                            }
                            if (shellInput.isNotBlank()) {
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(colors.surfaceElevated)
                                        .border(1.dp, colors.hairline, CircleShape)
                                        .clickable(role = Role.Button, onClick = onSaveCurrentAsPreset)
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                        .testTag("terminal_save_preset_chip")
                                ) {
                                    Text(
                                        text = "+ Preset",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                        color = colors.textPrimary
                                    )
                                }
                            }
                        }
                    }

                    // Interactive local shell prompt
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$ ",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = effectiveFontSize.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = colors.textMuted
                        )
                        BasicTextField(
                            value = shellInput,
                            onValueChange = onShellInputChanged,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = effectiveFontSize.sp,
                                color = colors.textPrimary
                            ),
                            cursorBrush = SolidColor(colors.textPrimary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { onSubmitShellCommand() }),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("terminal_shell_input"),
                            decorationBox = { inner ->
                                Box {
                                    if (shellInput.isEmpty()) {
                                        Text(
                                            text = "ls, check, cloud, help",
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = RobotoMonoFontFamily,
                                                fontSize = effectiveFontSize.sp
                                            ),
                                            color = colors.textDim
                                        )
                                    }
                                    inner()
                                }
                            }
                        )
                        IconButton(
                            onClick = onSubmitShellCommand,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("terminal_shell_send_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = stringResource(R.string.weave_terminal_send_cd),
                                tint = colors.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                WeaveTerminalTab.BUILD_LOGS -> {
                    if (buildLogs.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.weave_build_logs_empty),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = effectiveFontSize.sp
                                ),
                                color = colors.textMuted
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .testTag("terminal_build_logs_list"),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(
                                count = buildLogs.size,
                                key = { index -> "build_log_$index" }
                            ) { index ->
                                TerminalOutputLine(
                                    line = buildLogs[index],
                                    fontSizeSp = effectiveFontSize,
                                    onJump = onJumpToFileLine
                                )
                            }
                        }
                    }
                }

                WeaveTerminalTab.PROBLEMS -> {
                    if (diagnostics.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.weave_problems_empty),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = effectiveFontSize.sp
                                ),
                                color = colors.success
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(
                                count = diagnostics.size,
                                key = { index ->
                                    val d = diagnostics[index]
                                    "diag_${d.filePath}_${d.line}_$index"
                                }
                            ) { index ->
                                val diag = diagnostics[index]
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(role = Role.Button) {
                                            onJumpToFileLine(diag.filePath, diag.line, diag.column)
                                        }
                                        .padding(vertical = 6.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    RedDotIndicator(
                                        size = 6.dp,
                                        modifier = Modifier.padding(top = 6.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = diag.message,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = RobotoMonoFontFamily,
                                                fontSize = effectiveFontSize.sp,
                                                lineHeight = (effectiveFontSize + 5).sp
                                            ),
                                            color = colors.error
                                        )
                                        Spacer(modifier = Modifier.height(3.dp))
                                        Text(
                                            text = "${diag.filePath}:${diag.line}:${diag.column}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textSecondary,
                                            textDecoration = TextDecoration.Underline
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(colors.surface)
                                            .border(1.dp, colors.hairline, CircleShape)
                                            .clickable(role = Role.Button) {
                                                onFixProblemWithCore(diag)
                                            }
                                            .padding(horizontal = 10.dp, vertical = 5.dp)
                                            .testTag("problem_fix_with_core_${diag.line}")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            RedDotIndicator(size = 5.dp)
                                            Text(
                                                text = "Fix",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 11.sp
                                                ),
                                                color = colors.textPrimary
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                        contentDescription = null,
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Live runtime status + quick actions (Cloud Shell + Run check)
        val runtimeStatusLabel = when {
            isGitHubConnected && !linkedRepoSlug.isNullOrBlank() ->
                "Cloud Shell ready · $linkedRepoSlug"
            isGitHubConnected && !gitHubUserLogin.isNullOrBlank() ->
                "GitHub @$gitHubUserLogin · Select repo for Cloud Shell"
            isGitHubConnected ->
                "GitHub connected · Select repo for Cloud Shell"
            isTermuxReady ->
                "Termux bridge ready · Local shell"
            else ->
                stringResource(R.string.weave_offline_local_label)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RedDotIndicator(size = 6.dp)
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = runtimeStatusLabel,
                style = MaterialTheme.typography.bodySmall,
                color = if (isGitHubConnected) colors.textPrimary else colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isGitHubConnected) {
                PrimaryPillButton(
                    text = if (isStartingCodespace) {
                        stringResource(R.string.tools_github_starting_cloud_shell)
                    } else {
                        stringResource(R.string.weave_terminal_cloud_shell_cta)
                    },
                    onClick = {
                        onDismiss()
                        onOpenCloudShell()
                    },
                    enabled = !isStartingCodespace,
                    leadingIcon = Icons.Outlined.CloudQueue,
                    minHeight = 42.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "terminal_cloud_shell_button"
                )
            } else {
                SecondaryPillButton(
                    text = stringResource(R.string.weave_terminal_cloud_shell_cta),
                    onClick = {
                        onDismiss()
                        onOpenCloudShell()
                    },
                    leadingIcon = Icons.Outlined.CloudQueue,
                    minHeight = 42.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "terminal_cloud_shell_button"
                )
            }
            SecondaryPillButton(
                text = stringResource(R.string.weave_terminal_run_check),
                onClick = {
                    onDismiss()
                    onRunCheckClick()
                },
                minHeight = 42.dp,
                modifier = Modifier.weight(1f),
                testTag = "terminal_run_check_button"
            )
        }
    }
}

@Composable
fun TerminalHeaderActions(
    fontSizeSp: Int,
    onFontSizeChange: (Int) -> Unit,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onDismiss: () -> Unit,
    decreaseTag: String,
    increaseTag: String,
    fullscreenTag: String,
    closeTag: String
) {
    val colors = LocalCodeveanColors.current
    val decreaseCd = stringResource(R.string.terminal_font_decrease_cd)
    val increaseCd = stringResource(R.string.terminal_font_increase_cd)
    val canDecrease = fontSizeSp > 12
    val canIncrease = fontSizeSp < 24

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        IconButton(
            onClick = { onFontSizeChange((fontSizeSp - 1).coerceAtLeast(12)) },
            enabled = canDecrease,
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = decreaseCd }
                .testTag(decreaseTag)
        ) {
            Text(
                text = "A−",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = if (canDecrease) colors.textPrimary else colors.textMuted.copy(alpha = 0.4f)
            )
        }

        IconButton(
            onClick = { onFontSizeChange((fontSizeSp + 1).coerceAtMost(24)) },
            enabled = canIncrease,
            modifier = Modifier
                .size(48.dp)
                .semantics { contentDescription = increaseCd }
                .testTag(increaseTag)
        ) {
            Text(
                text = "A+",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = if (canIncrease) colors.textPrimary else colors.textMuted.copy(alpha = 0.4f)
            )
        }

        IconButton(
            onClick = onToggleFullscreen,
            modifier = Modifier
                .size(48.dp)
                .testTag(fullscreenTag)
        ) {
            Icon(
                imageVector = if (isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                contentDescription = stringResource(
                    if (isFullscreen) R.string.terminal_fullscreen_exit_cd else R.string.terminal_fullscreen_enter_cd
                ),
                tint = if (isFullscreen) colors.accent else colors.textPrimary,
                modifier = Modifier.size(22.dp)
            )
        }

        IconButton(
            onClick = onDismiss,
            modifier = Modifier
                .size(48.dp)
                .testTag(closeTag)
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.sheet_close_cd),
                tint = colors.textPrimary,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun TerminalTabLabel(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 40.dp)
            .clickable(role = Role.Tab, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = if (selected) colors.textPrimary else colors.textMuted
        )
    }
}

@Composable
private fun TerminalOutputLine(
    line: TerminalLine,
    fontSizeSp: Int,
    onJump: (String, Int, Int) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val textColor = when {
        line.isError -> colors.error
        line.isSuccess -> colors.success
        line.isCommand -> colors.textPrimary
        else -> colors.textSecondary
    }
    val lineHeightSp = (fontSizeSp + 6).sp
    if (line.jumpFilePath != null) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) {
                    onJump(line.jumpFilePath, line.jumpLine ?: 1, line.jumpColumn)
                }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Description,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = line.text,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = fontSizeSp.sp,
                    lineHeight = lineHeightSp,
                    textDecoration = TextDecoration.Underline
                ),
                color = textColor,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(15.dp)
            )
        }
    } else {
        Text(
            text = line.text,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = RobotoMonoFontFamily,
                fontSize = fontSizeSp.sp,
                lineHeight = lineHeightSp
            ),
            color = textColor
        )
    }
}
