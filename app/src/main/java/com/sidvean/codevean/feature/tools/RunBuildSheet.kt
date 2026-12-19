package com.sidvean.codevean.feature.tools

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.CodeveanSettings
import com.sidvean.codevean.core.data.runtime.ExecutionRuntime
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.designsystem.CodeveanSectionLabel
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.SheetTwoTabSwitcher
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.codeveanQuickSpring
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.core.designsystem.sheetTopShape
import com.sidvean.codevean.core.ui.ReportBugButton
import com.sidvean.codevean.feature.core.CoreBlockList
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle
import com.sidvean.codevean.feature.projects.WorkspaceProject
import com.sidvean.codevean.feature.weave.RunBuildState
import com.sidvean.codevean.feature.weave.RunBuildStatus
import com.sidvean.codevean.feature.weave.RunBuildTab
import com.sidvean.codevean.feature.weave.RunExecutionScope
import com.sidvean.codevean.feature.weave.TerminalHeaderActions
import java.io.File
import java.util.Locale

/**
 * Screens 21 & 22 — Run output & APK ready / Live Preview modal bottom sheet.
 * Hooked directly to Weave's Run button:
 * - Console Output tab (Screen 21): streaming monospace console logs, red dot status while running,
 *   elapsed timer, crisp white progress bar, and Stop / Rerun action.
 * - Live Preview / APK Ready tab (Screen 22):
 *   * For [LanguageTemplate.WEB] ONLY: real sandboxed WebView live preview (`allowFileAccess = false`).
 *   * For Android Kotlin / C / Python: honest APK Build Summary Card (package name, version,
 *     workspace files / target artifact, build duration, Install Debug APK, Share APK, View Build Logs).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RunBuildSheet(
    project: WorkspaceProject,
    state: RunBuildState,
    onDismiss: () -> Unit,
    onSelectTab: (RunBuildTab) -> Unit,
    onStopBuild: () -> Unit,
    onRerunCheck: () -> Unit,
    onRunWithScope: (RunExecutionScope) -> Unit = { onRerunCheck() },
    onInstallDebugApk: () -> Unit,
    onShareApk: () -> Unit,
    onJumpToFileLine: (String, Int) -> Unit,
    onAskCoreToFixBuild: (String) -> Unit = {},
    onStdinChanged: (String) -> Unit = {},
    onInteractiveInputChanged: (String) -> Unit = {},
    onSubmitInteractiveInput: () -> Unit = {},
    activeFilePath: String? = null,
    terminalFontSizeSp: Int = CodeveanSettings.DEFAULT_TERMINAL_FONT_SIZE_SP,
    onTerminalFontSizeChange: (Int) -> Unit = {},
    onOpenSignIn: (() -> Unit)? = null,
    onExportPdf: (() -> Unit)? = null
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var isFullscreen by rememberSaveable { mutableStateOf(false) }
    var previousStatus by remember { mutableStateOf(state.status) }
    LaunchedEffect(state.status) {
        if (previousStatus == RunBuildStatus.RUNNING &&
            (state.status == RunBuildStatus.PASSED || state.status == RunBuildStatus.FAILED)
        ) {
            haptics.buildCompleted(passed = state.status == RunBuildStatus.PASSED)
        }
        previousStatus = state.status
    }
    val fallbackRuntimeHint = remember(state.executionScope, activeFilePath, project.template) {
        ExecutionRuntimeManager.resolveRuntimeFromExtensionOrTemplate(
            activeFilePath = if (state.executionScope == RunExecutionScope.THIS_FILE) activeFilePath else null,
            projectTemplate = project.template.name
        )
    }
    val asyncFallbackRuntime by produceState(
        initialValue = state.resolvedRuntime ?: fallbackRuntimeHint,
        state.resolvedRuntime,
        state.executionScope,
        activeFilePath,
        project.workspacePath,
        project.template
    ) {
        val current = state.resolvedRuntime
        value = if (current != null) {
            current
        } else {
            withContext(Dispatchers.IO) {
                ExecutionRuntimeManager.resolveRuntime(
                    activeFilePath = if (state.executionScope == RunExecutionScope.THIS_FILE) activeFilePath else null,
                    workspaceDir = File(project.workspacePath),
                    projectTemplate = project.template.name
                )
            }
        }
    }
    val resolvedRuntime = state.resolvedRuntime ?: asyncFallbackRuntime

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
                    .testTag("run_build_fullscreen_dialog")
            ) {
                RunBuildSheetContent(
                    project = project,
                    state = state,
                    resolvedRuntime = resolvedRuntime,
                    activeFilePath = activeFilePath,
                    terminalFontSizeSp = terminalFontSizeSp,
                    onTerminalFontSizeChange = onTerminalFontSizeChange,
                    isFullscreen = true,
                    onToggleFullscreen = { isFullscreen = false },
                    onDismiss = {
                        isFullscreen = false
                        onDismiss()
                    },
                    onSelectTab = onSelectTab,
                    onStopBuild = onStopBuild,
                    onRerunCheck = onRerunCheck,
                    onRunWithScope = onRunWithScope,
                    onInstallDebugApk = onInstallDebugApk,
                    onShareApk = onShareApk,
                    onJumpToFileLine = onJumpToFileLine,
                    onAskCoreToFixBuild = onAskCoreToFixBuild,
                    onStdinChanged = onStdinChanged,
                    onInteractiveInputChanged = onInteractiveInputChanged,
                    onSubmitInteractiveInput = onSubmitInteractiveInput,
                    onOpenSignIn = onOpenSignIn,
                    onExportPdf = onExportPdf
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
            shape = colors.sheetTopShape,
            dragHandle = { CodeveanSheetDragHandle() },
            modifier = Modifier.testTag("run_build_modal_sheet")
        ) {
            RunBuildSheetContent(
                project = project,
                state = state,
                resolvedRuntime = resolvedRuntime,
                activeFilePath = activeFilePath,
                terminalFontSizeSp = terminalFontSizeSp,
                onTerminalFontSizeChange = onTerminalFontSizeChange,
                isFullscreen = false,
                onToggleFullscreen = { isFullscreen = true },
                onDismiss = onDismiss,
                onSelectTab = onSelectTab,
                onStopBuild = onStopBuild,
                onRerunCheck = onRerunCheck,
                onRunWithScope = onRunWithScope,
                onInstallDebugApk = onInstallDebugApk,
                onShareApk = onShareApk,
                onJumpToFileLine = onJumpToFileLine,
                onAskCoreToFixBuild = onAskCoreToFixBuild,
                onStdinChanged = onStdinChanged,
                onInteractiveInputChanged = onInteractiveInputChanged,
                onSubmitInteractiveInput = onSubmitInteractiveInput,
                onOpenSignIn = onOpenSignIn,
                onExportPdf = onExportPdf
            )
        }
    }
}

@Composable
private fun RunBuildSheetContent(
    project: WorkspaceProject,
    state: RunBuildState,
    resolvedRuntime: ExecutionRuntime,
    activeFilePath: String?,
    terminalFontSizeSp: Int,
    onTerminalFontSizeChange: (Int) -> Unit,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onDismiss: () -> Unit,
    onSelectTab: (RunBuildTab) -> Unit,
    onStopBuild: () -> Unit,
    onRerunCheck: () -> Unit,
    onRunWithScope: (RunExecutionScope) -> Unit,
    onInstallDebugApk: () -> Unit,
    onShareApk: () -> Unit,
    onJumpToFileLine: (String, Int) -> Unit,
    onAskCoreToFixBuild: (String) -> Unit,
    onStdinChanged: (String) -> Unit,
    onInteractiveInputChanged: (String) -> Unit,
    onSubmitInteractiveInput: () -> Unit,
    onOpenSignIn: (() -> Unit)? = null,
    onExportPdf: (() -> Unit)? = null
) {
    val colors = LocalCodeveanColors.current
    val effectiveFontSize = terminalFontSizeSp.coerceIn(12, 24)
    val isWebRuntime = resolvedRuntime == ExecutionRuntime.WEB_PREVIEW
    val isDocumentPreviewRuntime = resolvedRuntime == ExecutionRuntime.TEXT_PREVIEW ||
        resolvedRuntime == ExecutionRuntime.MARKDOWN_PREVIEW
    val isNativeScriptRuntime = resolvedRuntime == ExecutionRuntime.C_RUNNER ||
        resolvedRuntime == ExecutionRuntime.CPP_RUNNER ||
        resolvedRuntime == ExecutionRuntime.PYTHON_RUNNER ||
        resolvedRuntime == ExecutionRuntime.JAVA_RUNNER ||
        resolvedRuntime == ExecutionRuntime.JS_RUNNER ||
        resolvedRuntime == ExecutionRuntime.SQL_RUNNER
    val secondTabLabel = when (resolvedRuntime) {
        ExecutionRuntime.WEB_PREVIEW -> stringResource(R.string.weave_run_tab_preview)
        ExecutionRuntime.TEXT_PREVIEW -> stringResource(R.string.run_sheet_tab_text_preview)
        ExecutionRuntime.MARKDOWN_PREVIEW -> stringResource(R.string.run_sheet_tab_markdown_preview)
        ExecutionRuntime.ANDROID_APK -> stringResource(R.string.run_sheet_tab_apk_ready)
        ExecutionRuntime.C_RUNNER,
        ExecutionRuntime.CPP_RUNNER,
        ExecutionRuntime.PYTHON_RUNNER,
        ExecutionRuntime.JAVA_RUNNER,
        ExecutionRuntime.JS_RUNNER,
        ExecutionRuntime.SQL_RUNNER -> resolvedRuntime.secondTabLabel
    }
    val subtitleTask = when (resolvedRuntime) {
        ExecutionRuntime.ANDROID_APK -> ":app:assembleDebug"
        ExecutionRuntime.WEB_PREVIEW -> "Live Web Preview"
        ExecutionRuntime.TEXT_PREVIEW -> "Text Preview"
        ExecutionRuntime.MARKDOWN_PREVIEW -> "Markdown Preview"
        ExecutionRuntime.C_RUNNER -> "C Runner"
        ExecutionRuntime.CPP_RUNNER -> "C++ Runner"
        ExecutionRuntime.PYTHON_RUNNER -> "Python Runner"
        ExecutionRuntime.JAVA_RUNNER -> "Java Runner"
        ExecutionRuntime.JS_RUNNER -> "Node.js Runner"
        ExecutionRuntime.SQL_RUNNER -> "Offline SQLite"
    }
    val targetDisplay = if (state.executionScope == RunExecutionScope.THIS_FILE) {
        state.targetFilePath?.substringAfterLast('/')
            ?: activeFilePath?.substringAfterLast('/')
            ?: project.name
    } else {
        project.name
    }
    val elapsedFormatted = String.format(
        Locale.US,
        "%02d:%02d",
        state.elapsedSeconds / 60,
        state.elapsedSeconds % 60
    )
    val hasLiveWebPreview = isWebRuntime &&
        (state.webPreviewUrl != null || (state.webPreviewHtml != null && state.webPreviewBaseUrl != null))
    val useFillHeightPane = isFullscreen && (
        state.activeTab == RunBuildTab.CONSOLE_OUTPUT ||
            (state.activeTab == RunBuildTab.LIVE_PREVIEW && hasLiveWebPreview)
        )
    val containerModifier = if (isFullscreen) {
        val base = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 12.dp)
        if (useFillHeightPane) base else base.verticalScroll(rememberScrollState())
    } else {
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .animateContentSize(animationSpec = codeveanQuickSpring())
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 22.dp)
    }

    Column(modifier = containerModifier) {
        // Header with font-size controls, fullscreen toggle, and close
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.weave_run_build_title),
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
                decreaseTag = "run_build_font_decrease_button",
                increaseTag = "run_build_font_increase_button",
                fullscreenTag = "run_build_fullscreen_button",
                closeTag = "run_build_close_button"
            )
        }

        Spacer(modifier = Modifier.height(2.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "$targetDisplay · $subtitleTask",
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = 12.5.sp
                ),
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (state.isVeanterLocalPty) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.hairline, RoundedCornerShape(999.dp))
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                        .testTag("run_build_veanter_pty_badge"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(colors.success)
                    )
                    Text(
                        text = stringResource(R.string.run_sheet_veanter_local_pty_badge),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = RobotoMonoFontFamily,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.textPrimary,
                        maxLines = 1
                    )
                }
            } else if (state.isBuiltInOfflineRuntime) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.hairline, RoundedCornerShape(999.dp))
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                        .testTag("run_build_offline_runtime_badge"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(colors.textMuted)
                    )
                    Text(
                        text = stringResource(R.string.run_sheet_offline_runtime_badge),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = RobotoMonoFontFamily,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.textSecondary,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Scope switcher: Run this file vs Run whole project
        RunScopeSegmentedRow(
            selectedScope = state.executionScope,
            activeFileName = activeFilePath?.substringAfterLast('/'),
            onSelectScope = { scope -> onRunWithScope(scope) }
        )

        Spacer(modifier = Modifier.height(12.dp))

        // Two-tab underline switcher: Console Output | Live Preview / APK Ready
        SheetTwoTabSwitcher(
            firstLabel = stringResource(R.string.weave_run_tab_console),
            secondLabel = secondTabLabel,
            selectedIndex = if (state.activeTab == RunBuildTab.CONSOLE_OUTPUT) 0 else 1,
            onSelect = { idx ->
                onSelectTab(if (idx == 0) RunBuildTab.CONSOLE_OUTPUT else RunBuildTab.LIVE_PREVIEW)
            }
        )

        Spacer(modifier = Modifier.height(14.dp))

        // Live status strip (Screen 21 running / Screen 22 ready)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (state.status) {
                    RunBuildStatus.RUNNING -> {
                        RedDotIndicator(size = 7.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = state.runtimeNotice?.takeIf { it.isNotBlank() }
                                ?: if (resolvedRuntime == ExecutionRuntime.ANDROID_APK) {
                                    stringResource(R.string.run_sheet_building_apk)
                                } else {
                                    stringResource(R.string.weave_run_status_running)
                                },
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary
                        )
                    }
                    RunBuildStatus.PASSED -> {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = colors.success,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when (resolvedRuntime) {
                                ExecutionRuntime.WEB_PREVIEW -> stringResource(R.string.run_sheet_web_ready)
                                ExecutionRuntime.TEXT_PREVIEW -> stringResource(R.string.run_sheet_text_preview_ready)
                                ExecutionRuntime.MARKDOWN_PREVIEW -> stringResource(R.string.run_sheet_markdown_preview_ready)
                                ExecutionRuntime.ANDROID_APK -> stringResource(R.string.run_sheet_apk_ready_status)
                                ExecutionRuntime.C_RUNNER -> "C execution succeeded"
                                ExecutionRuntime.CPP_RUNNER -> "C++ execution succeeded"
                                ExecutionRuntime.PYTHON_RUNNER -> "Python execution succeeded"
                                ExecutionRuntime.JAVA_RUNNER -> "Java execution succeeded"
                                ExecutionRuntime.JS_RUNNER -> "Node.js execution succeeded"
                                ExecutionRuntime.SQL_RUNNER -> "SQL execution succeeded"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.success
                        )
                    }
                    RunBuildStatus.FAILED -> {
                        RedDotIndicator(size = 7.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.weave_run_status_failed),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.error
                        )
                    }
                    RunBuildStatus.IDLE -> {
                        Text(
                            text = stringResource(R.string.weave_run_status_idle),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textMuted
                        )
                    }
                }
            }
            Text(
                text = "$elapsedFormatted elapsed",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = RobotoMonoFontFamily
                ),
                color = colors.textMuted
            )
        }

        if (state.status == RunBuildStatus.RUNNING) {
            Spacer(modifier = Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { state.progressFraction },
                color = colors.textPrimary,
                trackColor = colors.surfaceElevated,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        when (state.activeTab) {
            RunBuildTab.CONSOLE_OUTPUT -> {
                val consoleListState = rememberLazyListState()
                val lastLogText = state.logs.lastOrNull()?.text
                LaunchedEffect(state.logs.size, lastLogText) {
                    if (state.logs.isNotEmpty()) {
                        consoleListState.animateScrollToItem(state.logs.lastIndex)
                    }
                }

                val consoleModifier = if (useFillHeightPane) {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 210.dp, max = 300.dp)
                }
                val lineHeightSp = (effectiveFontSize + 6).sp

                LazyColumn(
                    state = consoleListState,
                    modifier = consoleModifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                        .padding(14.dp)
                        .testTag("run_build_console_logs"),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(
                        count = state.logs.size,
                        key = { index -> "run_log_$index" }
                    ) { index ->
                        val line = state.logs[index]
                        val lineColor = when {
                            line.isError -> colors.error
                            line.isSuccess -> colors.success
                            line.isCommand -> colors.textPrimary
                            else -> colors.textSecondary
                        }
                        if (line.jumpFilePath != null) {
                            Text(
                                text = line.text,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = effectiveFontSize.sp,
                                    lineHeight = lineHeightSp,
                                    textDecoration = TextDecoration.Underline
                                ),
                                color = lineColor,
                                modifier = Modifier.clickable(role = Role.Button) {
                                    onJumpToFileLine(line.jumpFilePath, line.jumpLine ?: 1)
                                }
                            )
                        } else {
                            Text(
                                text = line.text,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = effectiveFontSize.sp,
                                    lineHeight = lineHeightSp
                                ),
                                color = lineColor
                            )
                        }
                    }
                }

                val showLiveInputBar = state.isInteractiveSessionActive &&
                    state.status == RunBuildStatus.RUNNING

                if (showLiveInputBar) {
                    Spacer(modifier = Modifier.height(10.dp))
                    RunBuildLiveInputBar(
                        value = state.interactiveInputDraft,
                        fontSizeSp = effectiveFontSize,
                        onValueChange = onInteractiveInputChanged,
                        onSubmit = onSubmitInteractiveInput
                    )
                }

                if (isNativeScriptRuntime && !showLiveInputBar && !state.runtimeNotice.isNullOrBlank()) {
                    val isErrorNotice = !state.requiresCloudRunnerSignIn && (
                        state.status == RunBuildStatus.FAILED ||
                            (state.status != RunBuildStatus.RUNNING && (
                                state.runtimeNotice.contains("unavailable", ignoreCase = true) ||
                                    state.runtimeNotice.contains("failed", ignoreCase = true) ||
                                    state.runtimeNotice.contains("error", ignoreCase = true) ||
                                    state.runtimeNotice.contains("ended unexpectedly", ignoreCase = true)
                                ))
                        )
                    Spacer(modifier = Modifier.height(12.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("run_build_setup_banner"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            RedDotIndicator(
                                size = 6.dp,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                            Text(
                                text = state.runtimeNotice,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                        }
                        if (state.requiresCloudRunnerSignIn && onOpenSignIn != null) {
                            PrimaryPillButton(
                                text = stringResource(R.string.run_sheet_sign_in_cta),
                                onClick = {
                                    onDismiss()
                                    onOpenSignIn()
                                },
                                minHeight = 40.dp,
                                modifier = Modifier.fillMaxWidth(),
                                testTag = "run_build_sign_in_button"
                            )
                        } else if (isErrorNotice) {
                            ReportBugButton(
                                area = when {
                                    state.isVeanterLocalPty -> "Veanter Bridge"
                                    state.isBuiltInOfflineRuntime -> "Offline Runtime"
                                    else -> "Cloud Runner"
                                },
                                errorDetails = state.runtimeNotice,
                                summaryTitle = state.runtimeNotice,
                                minHeight = 40.dp,
                                testTag = "run_build_notice_report_bug_button"
                            )
                        }
                    }
                }

                    var stdinExpanded by rememberSaveable(project.id, resolvedRuntime) {
                        mutableStateOf(state.stdinInput.isNotEmpty())
                    }
                    if (isNativeScriptRuntime && !showLiveInputBar) {
                        Spacer(modifier = Modifier.height(12.dp))
                        RunBuildStdinSection(
                            projectId = project.id,
                            runtime = resolvedRuntime,
                            stdinInput = state.stdinInput,
                            isRunning = state.status == RunBuildStatus.RUNNING,
                            expanded = stdinExpanded,
                            onExpandedChange = { stdinExpanded = it },
                            onStdinChanged = onStdinChanged,
                            onRunWithInput = onRerunCheck
                        )
                    }

                    val showBottomAction = !(isNativeScriptRuntime && !showLiveInputBar && stdinExpanded &&
                        state.status != RunBuildStatus.RUNNING &&
                        state.status != RunBuildStatus.FAILED)

                    if (showBottomAction) {
                        Spacer(modifier = Modifier.height(16.dp))

                        if (state.status == RunBuildStatus.RUNNING) {
                            SecondaryPillButton(
                                text = if (showLiveInputBar) {
                                    stringResource(R.string.run_sheet_stop_program)
                                } else {
                                    stringResource(R.string.run_sheet_stop_build)
                                },
                                onClick = onStopBuild,
                                modifier = Modifier.fillMaxWidth(),
                                testTag = "run_build_stop_button"
                            )
                        } else if (state.status == RunBuildStatus.FAILED) {
                            val errorSummary = remember(state.logs, state.runtimeNotice, state.runnerEngineLabel) {
                                val logBlock = state.logs
                                    .filter { it.isError }
                                    .takeLast(12)
                                    .joinToString("\n") { it.text }
                                    .ifBlank {
                                        state.logs.takeLast(10).joinToString("\n") { it.text }
                                    }
                                listOfNotNull(
                                    state.runnerEngineLabel?.takeIf { it.isNotBlank() }?.let { "Runner: $it" },
                                    state.runtimeNotice?.takeIf { it.isNotBlank() },
                                    logBlock.takeIf { it.isNotBlank() }
                                ).joinToString("\n")
                            }
                            val fixWithCorePrompt = remember(
                                errorSummary,
                                state.logs,
                                state.activeWorkflowPath,
                                state.targetFilePath,
                                activeFilePath,
                                resolvedRuntime,
                                project.workspacePath
                            ) {
                                val allLogsText = state.logs.takeLast(60).joinToString("\n") { it.text }
                                val jumpHints = state.logs
                                    .mapNotNull { line ->
                                        line.jumpFilePath?.takeIf { it.isNotBlank() }?.let { path ->
                                            com.sidvean.codevean.core.data.runtime.ErrorFileHint(
                                                path = path,
                                                line = line.jumpLine
                                            )
                                        }
                                    }
                                ExecutionRuntimeManager.buildSmartFixWithCorePrompt(
                                    errorSummary = errorSummary,
                                    allLogsText = allLogsText,
                                    workspacePath = project.workspacePath,
                                    activeWorkflowPath = state.activeWorkflowPath,
                                    targetFilePath = state.targetFilePath,
                                    activeFilePath = activeFilePath,
                                    resolvedRuntime = resolvedRuntime,
                                    preParsedFileHints = jumpHints
                                )
                            }
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    PrimaryPillButton(
                                        text = stringResource(R.string.weave_fix_with_core),
                                        onClick = {
                                            onAskCoreToFixBuild(fixWithCorePrompt)
                                        },
                                        modifier = Modifier.weight(1f),
                                        testTag = "run_build_fix_with_core_button"
                                    )
                                    SecondaryPillButton(
                                        text = stringResource(R.string.weave_run_rerun),
                                        onClick = onRerunCheck,
                                        leadingIcon = Icons.Rounded.Refresh,
                                        modifier = Modifier.weight(1f),
                                        testTag = "run_build_rerun_button"
                                    )
                                }
                                ReportBugButton(
                                    area = when {
                                        state.isVeanterLocalPty -> "Veanter Bridge"
                                        state.isBuiltInOfflineRuntime -> "Offline Runtime"
                                        else -> "Cloud Runner"
                                    },
                                    errorDetails = errorSummary,
                                    summaryTitle = state.runtimeNotice ?: "Run / build failed",
                                    minHeight = 40.dp,
                                    modifier = Modifier.fillMaxWidth(),
                                    testTag = "run_build_report_bug_button"
                                )
                            }
                        } else {
                            if (onExportPdf != null && state.logs.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    SecondaryPillButton(
                                        text = stringResource(R.string.weave_run_rerun),
                                        onClick = onRerunCheck,
                                        leadingIcon = Icons.Rounded.Refresh,
                                        minHeight = 48.dp,
                                        modifier = Modifier.weight(1f),
                                        testTag = "run_build_rerun_button"
                                    )
                                    PrimaryPillButton(
                                        text = stringResource(R.string.run_sheet_export_pdf_cta),
                                        onClick = onExportPdf,
                                        leadingIcon = Icons.Outlined.PictureAsPdf,
                                        minHeight = 48.dp,
                                        modifier = Modifier.weight(1f),
                                        testTag = "run_build_export_pdf_button"
                                    )
                                }
                            } else {
                                SecondaryPillButton(
                                    text = stringResource(R.string.weave_run_rerun),
                                    onClick = onRerunCheck,
                                    leadingIcon = Icons.Rounded.Refresh,
                                    minHeight = 48.dp,
                                    modifier = Modifier.fillMaxWidth(),
                                    testTag = "run_build_rerun_button"
                                )
                            }
                        }
                    }
                }

                RunBuildTab.LIVE_PREVIEW -> {
                    val previewHtml = state.webPreviewHtml
                    val baseUrl = state.webPreviewBaseUrl
                    val serverUrl = state.webPreviewUrl

                    if (isWebRuntime && (serverUrl != null || (previewHtml != null && baseUrl != null))) {
                        val context = LocalContext.current
                        var webViewRef by remember { mutableStateOf<WebView?>(null) }
                        var currentUrl by rememberSaveable(serverUrl, state.targetFilePath) {
                            mutableStateOf(serverUrl ?: state.targetFilePath ?: "index.html")
                        }
                        var canGoBack by remember { mutableStateOf(false) }
                        var canGoForward by remember { mutableStateOf(false) }
                        var browserLaunchError by remember { mutableStateOf<String?>(null) }

                        // Real loopback HTTP browser preview — supports relative CSS/JS/assets + external browser launch
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .let { if (isFullscreen) it.weight(1f) else it }
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.canvas)
                                .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                                .padding(10.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colors.surface)
                                    .border(1.dp, colors.hairline, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = { webViewRef?.takeIf { it.canGoBack() }?.goBack() },
                                    enabled = canGoBack,
                                    modifier = Modifier.testTag("run_sheet_browser_back")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = "Back",
                                        tint = if (canGoBack) colors.textPrimary else colors.textMuted.copy(alpha = 0.4f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { webViewRef?.takeIf { it.canGoForward() }?.goForward() },
                                    enabled = canGoForward,
                                    modifier = Modifier.testTag("run_sheet_browser_forward")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                        contentDescription = "Forward",
                                        tint = if (canGoForward) colors.textPrimary else colors.textMuted.copy(alpha = 0.4f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Text(
                                    text = currentUrl.removePrefix("http://"),
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = RobotoMonoFontFamily,
                                        fontSize = 11.5.sp
                                    ),
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(horizontal = 4.dp)
                                        .testTag("run_sheet_browser_url")
                                )
                                IconButton(
                                    onClick = { webViewRef?.reload() },
                                    modifier = Modifier.testTag("run_sheet_browser_reload")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = "Reload page",
                                        tint = colors.textPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            RealLocalWebPreviewView(
                                serverUrl = serverUrl,
                                htmlContent = previewHtml,
                                baseUrl = baseUrl,
                                previewRevision = state.previewRevision,
                                onWebViewCreated = { webViewRef = it },
                                onWebViewReleased = { released ->
                                    if (webViewRef === released) {
                                        webViewRef = null
                                    }
                                },
                                onNavigationStateChanged = { url, back, forward ->
                                    if (!url.isNullOrBlank()) currentUrl = url
                                    canGoBack = back
                                    canGoForward = forward
                                },
                                onOpenExternalUrl = { externalUrl ->
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(externalUrl)).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        context.startActivity(intent)
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .let {
                                        val screenHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
                                        val dynamicHeight = (screenHeight * 0.58f).dp.coerceIn(320.dp, 540.dp)
                                        if (isFullscreen) it.weight(1f) else it.height(dynamicHeight)
                                    }
                                    .clip(RoundedCornerShape(8.dp))
                                    .testTag("run_sheet_webview")
                            )
                        }

                        if (!browserLaunchError.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = browserLaunchError.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.error
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            ReportBugButton(
                                area = "Web Preview",
                                errorDetails = browserLaunchError,
                                summaryTitle = "Unable to launch web preview",
                                minHeight = 40.dp,
                                testTag = "run_build_browser_report_bug_button"
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            PrimaryPillButton(
                                text = "Open in Browser",
                                onClick = {
                                    val launchUrl = serverUrl ?: currentUrl.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                                    if (launchUrl != null) {
                                        browserLaunchError = null
                                        runCatching {
                                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(launchUrl)).apply {
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                            context.startActivity(intent)
                                        }.onFailure { err ->
                                            browserLaunchError = err.message ?: "No web browser installed on this device."
                                        }
                                    } else {
                                        browserLaunchError = "Local HTTP server is not running. Tap Rerun to start it."
                                    }
                                },
                                leadingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
                                enabled = serverUrl != null,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1.25f),
                                testTag = "run_build_open_in_browser_button"
                            )
                            SecondaryPillButton(
                                text = stringResource(R.string.weave_run_rerun),
                                onClick = onRerunCheck,
                                leadingIcon = Icons.Rounded.Refresh,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(0.75f),
                                testTag = "run_build_preview_refresh_button"
                            )
                        }
                    } else if (isDocumentPreviewRuntime) {
                        val docPath = state.previewDocumentPath ?: state.targetFilePath ?: activeFilePath ?: "document"
                        val docText = state.previewDocumentContent ?: ""
                        val lineCount = remember(docText) {
                            if (docText.isEmpty()) 0 else docText.replace("\r\n", "\n").split('\n').size
                        }
                        val wordCount = remember(docText) {
                            docText.trim().takeIf { it.isNotEmpty() }?.split(Regex("\\s+"))?.size ?: 0
                        }
                        val charCount = docText.length
                        val isMarkdown = resolvedRuntime == ExecutionRuntime.MARKDOWN_PREVIEW

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.innerCardShape)
                                .background(colors.canvas)
                                .border(1.dp, colors.hairline, colors.innerCardShape)
                                .padding(14.dp)
                                .testTag("run_sheet_document_preview_card")
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Description,
                                        contentDescription = null,
                                        tint = colors.success,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = docPath,
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            fontFamily = RobotoMonoFontFamily
                                        ),
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "$lineCount L · $wordCount W · $charCount C",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = RobotoMonoFontFamily
                                    ),
                                    color = colors.textSecondary,
                                    modifier = Modifier
                                        .clip(colors.chipShape)
                                        .background(colors.surfaceElevated)
                                        .border(1.dp, colors.hairline, colors.chipShape)
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                        .testTag("run_sheet_document_stats_badge")
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            HairlineDivider()
                            Spacer(modifier = Modifier.height(12.dp))

                            if (docText.isBlank()) {
                                Text(
                                    text = if (isMarkdown) "(Empty Markdown document)" else "(Empty text file)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted
                                )
                            } else if (isMarkdown) {
                                SelectionContainer {
                                    CoreBlockList(
                                        rawMarkdown = docText,
                                        isStreaming = false,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("run_sheet_markdown_preview_body")
                                    )
                                }
                            } else {
                                SelectionContainer {
                                    Text(
                                        text = docText,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = RobotoMonoFontFamily,
                                            fontSize = effectiveFontSize.sp,
                                            lineHeight = (effectiveFontSize + 6).sp
                                        ),
                                        color = colors.textPrimary,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("run_sheet_text_preview_body")
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SecondaryPillButton(
                                text = stringResource(R.string.run_sheet_view_logs_cta),
                                onClick = { onSelectTab(RunBuildTab.CONSOLE_OUTPUT) },
                                leadingIcon = Icons.Outlined.Terminal,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "run_sheet_view_logs_button"
                            )
                            if (onExportPdf != null) {
                                PrimaryPillButton(
                                    text = stringResource(R.string.run_sheet_export_pdf_cta),
                                    onClick = onExportPdf,
                                    leadingIcon = Icons.Outlined.PictureAsPdf,
                                    minHeight = 48.dp,
                                    modifier = Modifier.weight(1f),
                                    testTag = "run_build_export_pdf_button"
                                )
                            } else {
                                PrimaryPillButton(
                                    text = stringResource(R.string.weave_run_rerun),
                                    onClick = onRerunCheck,
                                    leadingIcon = Icons.Rounded.Refresh,
                                    minHeight = 48.dp,
                                    modifier = Modifier.weight(1f),
                                    testTag = "run_sheet_preview_rerun_button"
                                )
                            }
                        }
                    } else if (isNativeScriptRuntime) {
                        val defaultTargetLabel = when (resolvedRuntime) {
                            ExecutionRuntime.C_RUNNER -> "main.c"
                            ExecutionRuntime.CPP_RUNNER -> "main.cpp"
                            ExecutionRuntime.PYTHON_RUNNER -> "main.py"
                            ExecutionRuntime.JAVA_RUNNER -> "Main.java"
                            ExecutionRuntime.JS_RUNNER -> "index.js"
                            ExecutionRuntime.SQL_RUNNER -> "lab.sql"
                            else -> "main"
                        }
                        val targetLabel = state.targetFilePath ?: activeFilePath ?: defaultTargetLabel
                        val commandLabel = when (resolvedRuntime) {
                            ExecutionRuntime.C_RUNNER -> if (state.isBuiltInOfflineRuntime) {
                                """tcc -run "$targetLabel""""
                            } else {
                                """clang "$targetLabel" -o /tmp/a.out && /tmp/a.out"""
                            }
                            ExecutionRuntime.CPP_RUNNER -> """g++ "$targetLabel" -o /tmp/a.out && /tmp/a.out"""
                            ExecutionRuntime.PYTHON_RUNNER -> """python3 "$targetLabel""""
                            ExecutionRuntime.JAVA_RUNNER -> {
                                val className = targetLabel.substringAfterLast('/').substringBeforeLast('.')
                                """javac "$targetLabel" && java "$className""""
                            }
                            ExecutionRuntime.JS_RUNNER -> """node "$targetLabel""""
                            ExecutionRuntime.SQL_RUNNER -> """sqlite3 "$targetLabel" (offline)"""
                            else -> targetLabel
                        }
                        val engineLabel = state.runnerEngineLabel ?: when {
                            resolvedRuntime == ExecutionRuntime.SQL_RUNNER || state.isBuiltInOfflineRuntime ->
                                ExecutionRuntimeManager.RUNNER_LABEL_BUILTIN_OFFLINE
                            else -> "Termux Bridge"
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.canvas)
                                .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                                .padding(16.dp)
                                .testTag("run_sheet_native_runtime_card")
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Outlined.Terminal,
                                        contentDescription = null,
                                        tint = if (state.status == RunBuildStatus.PASSED) colors.success else colors.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    CodeveanSectionLabel(text = resolvedRuntime.runnerLabel.uppercase(Locale.US))
                                }
                                Text(
                                    text = engineLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = RobotoMonoFontFamily
                                    ),
                                    color = colors.textMuted
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = targetLabel,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = RobotoMonoFontFamily
                                ),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            HairlineDivider()
                            Spacer(modifier = Modifier.height(10.dp))

                            ApkSummaryMetaRow(label = "Runtime", value = resolvedRuntime.runnerLabel)
                            ApkSummaryMetaRow(label = "Command", value = commandLabel)
                            ApkSummaryMetaRow(label = "Duration", value = elapsedFormatted)

                            if (!state.runtimeNotice.isNullOrBlank()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = state.runtimeNotice,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SecondaryPillButton(
                                text = stringResource(R.string.run_sheet_view_logs_cta),
                                onClick = { onSelectTab(RunBuildTab.CONSOLE_OUTPUT) },
                                leadingIcon = Icons.Outlined.Terminal,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "run_sheet_view_logs_button"
                            )
                            PrimaryPillButton(
                                text = stringResource(R.string.weave_run_rerun),
                                onClick = onRerunCheck,
                                leadingIcon = Icons.Rounded.Refresh,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "run_sheet_native_rerun_button"
                            )
                        }
                        if (onExportPdf != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            SecondaryPillButton(
                                text = stringResource(R.string.run_sheet_export_pdf_cta),
                                onClick = onExportPdf,
                                leadingIcon = Icons.Outlined.PictureAsPdf,
                                minHeight = 48.dp,
                                modifier = Modifier.fillMaxWidth(),
                                testTag = "run_build_export_pdf_button"
                            )
                        }
                    } else {
                        // Honest APK Build Summary Card for Android Kotlin
                        val hasRealApk = !state.downloadedApkPath.isNullOrBlank()
                        val slug = project.name
                            .lowercase(Locale.US)
                            .replace(Regex("[^a-z0-9]+"), "")
                            .ifEmpty { "workspace" }
                        val packageName = state.apkPackageName ?: "com.codevean.$slug"
                        val versionLabel = state.apkVersionLabel ?: "Awaiting CI artifact"
                        val sizeLabel = state.apkFileSizeLabel ?: "${state.filesCheckedCount} local files checked"

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.canvas)
                                .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                                .padding(16.dp)
                                .testTag("run_sheet_apk_summary_card")
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Outlined.Android,
                                        contentDescription = null,
                                        tint = if (hasRealApk) colors.success else colors.textMuted,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    CodeveanSectionLabel(
                                        text = if (state.cloudRunNumber != null) {
                                            "APK READY · RUN #${state.cloudRunNumber}"
                                        } else {
                                            stringResource(R.string.run_sheet_apk_summary_eyebrow)
                                        }
                                    )
                                }
                                Text(
                                    text = project.template.label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = RobotoMonoFontFamily
                                    ),
                                    color = colors.textMuted
                                )
                            }

                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = project.name,
                                style = MaterialTheme.typography.titleLarge,
                                color = colors.textPrimary
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            HairlineDivider()
                            Spacer(modifier = Modifier.height(10.dp))

                            ApkSummaryMetaRow(
                                label = stringResource(R.string.run_sheet_meta_package),
                                value = packageName
                            )
                            ApkSummaryMetaRow(
                                label = stringResource(R.string.run_sheet_meta_version),
                                value = versionLabel
                            )
                            ApkSummaryMetaRow(
                                label = stringResource(R.string.run_sheet_meta_size),
                                value = sizeLabel
                            )
                            ApkSummaryMetaRow(
                                label = stringResource(R.string.run_sheet_meta_duration),
                                value = elapsedFormatted
                            )

                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = when {
                                    hasRealApk -> stringResource(R.string.run_sheet_apk_downloaded_note)
                                    !state.runtimeNotice.isNullOrBlank() -> state.runtimeNotice
                                    else -> stringResource(R.string.run_sheet_apk_honest_note)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        PrimaryPillButton(
                            text = stringResource(R.string.run_sheet_install_apk_cta),
                            onClick = onInstallDebugApk,
                            leadingIcon = Icons.Rounded.DownloadDone,
                            enabled = hasRealApk,
                            minHeight = 48.dp,
                            modifier = Modifier.fillMaxWidth(),
                            testTag = "run_sheet_install_apk_button"
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SecondaryPillButton(
                                text = stringResource(R.string.run_sheet_share_apk_cta),
                                onClick = onShareApk,
                                leadingIcon = Icons.Outlined.Share,
                                enabled = hasRealApk,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "run_sheet_share_apk_button"
                            )
                            SecondaryPillButton(
                                text = stringResource(R.string.run_sheet_view_logs_cta),
                                onClick = { onSelectTab(RunBuildTab.CONSOLE_OUTPUT) },
                                leadingIcon = Icons.Outlined.Terminal,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "run_sheet_view_logs_button"
                            )
                        }
                    }
                }
            }
        }
    }

@Composable
private fun RunScopeSegmentedRow(
    selectedScope: RunExecutionScope,
    activeFileName: String?,
    onSelectScope: (RunExecutionScope) -> Unit
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.canvas)
            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val thisFileSelected = selectedScope == RunExecutionScope.THIS_FILE
        val canRunThisFile = !activeFileName.isNullOrBlank()
        Row(
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 40.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(if (thisFileSelected) colors.surfaceElevated else Color.Transparent)
                .border(
                    width = if (thisFileSelected) 1.dp else 0.dp,
                    color = if (thisFileSelected) colors.hairlineStrong else Color.Transparent,
                    shape = RoundedCornerShape(7.dp)
                )
                .clickable(
                    enabled = canRunThisFile,
                    role = Role.Tab
                ) { onSelectScope(RunExecutionScope.THIS_FILE) }
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("run_build_scope_this_file"),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Description,
                contentDescription = null,
                tint = when {
                    !canRunThisFile -> colors.textDim
                    thisFileSelected -> colors.textPrimary
                    else -> colors.textMuted
                },
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (canRunThisFile) {
                    "${stringResource(R.string.weave_run_scope_this_file)} · $activeFileName"
                } else {
                    stringResource(R.string.weave_run_scope_this_file)
                },
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (thisFileSelected) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = when {
                    !canRunThisFile -> colors.textDim
                    thisFileSelected -> colors.textPrimary
                    else -> colors.textMuted
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        val wholeProjectSelected = selectedScope == RunExecutionScope.WHOLE_PROJECT
        Row(
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 40.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(if (wholeProjectSelected) colors.surfaceElevated else Color.Transparent)
                .border(
                    width = if (wholeProjectSelected) 1.dp else 0.dp,
                    color = if (wholeProjectSelected) colors.hairlineStrong else Color.Transparent,
                    shape = RoundedCornerShape(7.dp)
                )
                .clickable(role = Role.Tab) { onSelectScope(RunExecutionScope.WHOLE_PROJECT) }
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("run_build_scope_whole_project"),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Folder,
                contentDescription = null,
                tint = if (wholeProjectSelected) colors.textPrimary else colors.textMuted,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.weave_run_scope_whole_project),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (wholeProjectSelected) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = if (wholeProjectSelected) colors.textPrimary else colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ApkSummaryMetaRow(
    label: String,
    value: String
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = RobotoMonoFontFamily,
                fontWeight = FontWeight.Medium
            ),
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Real local HTTP WebView preview serving the workspace from `http://127.0.0.1:<port>/...`
 * so relative CSS, JavaScript, ES modules, images, and `localStorage` work identically to a desktop browser,
 * while keeping `allowFileAccess = false` and routing outbound `https://` links to the external browser.
 */
internal fun isSameLocalPreviewOrigin(
    targetUrl: String,
    allowedServerUrl: String?
): Boolean {
    val allowed = allowedServerUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val targetUri = runCatching { java.net.URI(targetUrl.trim()) }.getOrNull() ?: return false
    val allowedUri = runCatching { java.net.URI(allowed) }.getOrNull() ?: return false
    val targetScheme = targetUri.scheme?.lowercase(java.util.Locale.US) ?: return false
    val allowedScheme = allowedUri.scheme?.lowercase(java.util.Locale.US) ?: return false
    val targetHost = targetUri.host?.lowercase(java.util.Locale.US) ?: return false
    val allowedHost = allowedUri.host?.lowercase(java.util.Locale.US) ?: return false
    val targetPort = effectivePreviewPort(targetScheme, targetUri.port)
    val allowedPort = effectivePreviewPort(allowedScheme, allowedUri.port)
    return targetScheme == allowedScheme && targetHost == allowedHost && targetPort == allowedPort
}

private fun effectivePreviewPort(scheme: String, port: Int): Int {
    if (port > 0) return port
    return when (scheme) {
        "http" -> 80
        "https" -> 443
        else -> -1
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun RealLocalWebPreviewView(
    serverUrl: String?,
    htmlContent: String?,
    baseUrl: String?,
    previewRevision: Long,
    onWebViewCreated: (WebView) -> Unit,
    onWebViewReleased: (WebView) -> Unit = {},
    onNavigationStateChanged: (url: String?, canGoBack: Boolean, canGoForward: Boolean) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val currentServerUrl by androidx.compose.runtime.rememberUpdatedState(serverUrl)
    val currentOnOpenExternalUrl by androidx.compose.runtime.rememberUpdatedState(onOpenExternalUrl)
    val currentOnNavigationStateChanged by androidx.compose.runtime.rememberUpdatedState(onNavigationStateChanged)

    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(android.graphics.Color.parseColor("#0A0A0A"))
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    setSupportZoom(true)
                    builtInZoomControls = true
                    displayZoomControls = false
                    allowFileAccess = false
                    allowContentAccess = false
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = false
                }
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val target = request?.url?.toString().orEmpty()
                        if (target.isEmpty()) return false
                        if (isSameLocalPreviewOrigin(target, currentServerUrl)) return false
                        if (target.startsWith("http://") || target.startsWith("https://")) {
                            currentOnOpenExternalUrl(target)
                            return true
                        }
                        return true
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        currentOnNavigationStateChanged(
                            url,
                            view?.canGoBack() == true,
                            view?.canGoForward() == true
                        )
                    }
                }
                onWebViewCreated(this)
                if (!serverUrl.isNullOrBlank()) {
                    tag = Pair(serverUrl, previewRevision)
                    loadUrl(serverUrl)
                } else if (htmlContent != null && baseUrl != null) {
                    val fallbackKey = "$baseUrl#${htmlContent.hashCode()}#$previewRevision"
                    tag = fallbackKey
                    loadDataWithBaseURL(baseUrl, htmlContent, "text/html", "UTF-8", null)
                }
            }
        },
        update = { webView ->
            onWebViewCreated(webView)
            if (!serverUrl.isNullOrBlank()) {
                val previous = webView.tag as? Pair<*, *>
                val previousUrl = previous?.first as? String
                val previousRevision = previous?.second as? Long
                if (previousUrl != serverUrl) {
                    webView.tag = Pair(serverUrl, previewRevision)
                    webView.loadUrl(serverUrl)
                } else if (previousRevision != previewRevision) {
                    webView.tag = Pair(serverUrl, previewRevision)
                    webView.reload()
                }
            } else if (htmlContent != null && baseUrl != null) {
                val fallbackKey = "$baseUrl#${htmlContent.hashCode()}#$previewRevision"
                if (webView.tag != fallbackKey) {
                    webView.tag = fallbackKey
                    webView.loadDataWithBaseURL(baseUrl, htmlContent, "text/html", "UTF-8", null)
                }
            }
        },
        onRelease = { webView ->
            onWebViewReleased(webView)
            runCatching {
                webView.stopLoading()
                webView.webChromeClient = null
                webView.webViewClient = WebViewClient()
                webView.removeAllViews()
                webView.destroy()
            }
        }
    )
}

@Composable
private fun RunBuildStdinSection(
    projectId: String,
    runtime: ExecutionRuntime,
    stdinInput: String,
    isRunning: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onStdinChanged: (String) -> Unit,
    onRunWithInput: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val hasInput = stdinInput.isNotBlank()
    val lineCount = if (stdinInput.isEmpty()) 0 else stdinInput.lines().size

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.canvas)
            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
            .testTag("run_build_stdin_section")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clickable(role = Role.Button) { onExpandedChange(!expanded) }
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .testTag("run_build_stdin_toggle"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Terminal,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = stringResource(R.string.run_sheet_stdin_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary
                )
                if (hasInput) {
                    Text(
                        text = "${lineCount}L",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = RobotoMonoFontFamily,
                            fontSize = 11.sp
                        ),
                        color = colors.textSecondary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.hairline, RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Icon(
                imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(R.string.run_sheet_stdin_toggle_cd),
                tint = colors.textMuted,
                modifier = Modifier.size(20.dp)
            )
        }

        AnimatedVisibility(visible = expanded) {
            Column(
                modifier = Modifier.fillMaxWidth()
            ) {
                HairlineDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 68.dp, max = 128.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        BasicTextField(
                            value = stdinInput,
                            onValueChange = onStdinChanged,
                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = 12.5.sp,
                                color = colors.textPrimary
                            ),
                            cursorBrush = SolidColor(colors.textPrimary),
                            minLines = 2,
                            maxLines = 5,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("run_build_stdin_input"),
                            decorationBox = { innerTextField ->
                                if (stdinInput.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.run_sheet_stdin_placeholder),
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = RobotoMonoFontFamily,
                                            fontSize = 12.sp
                                        ),
                                        color = colors.textMuted
                                    )
                                }
                                innerTextField()
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (stdinInput.isNotEmpty()) {
                            SecondaryPillButton(
                                text = stringResource(R.string.run_sheet_stdin_clear_cta),
                                onClick = { onStdinChanged("") },
                                enabled = !isRunning,
                                testTag = "run_build_stdin_clear_button"
                            )
                        }
                        PrimaryPillButton(
                            text = if (hasInput) {
                                stringResource(R.string.run_sheet_stdin_run_cta)
                            } else {
                                stringResource(R.string.run_sheet_stdin_rerun_cta)
                            },
                            onClick = onRunWithInput,
                            leadingIcon = Icons.Rounded.PlayArrow,
                            enabled = !isRunning,
                            modifier = Modifier.weight(1f),
                            testTag = "run_build_run_with_input_button"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RunBuildLiveInputBar(
    value: String,
    fontSizeSp: Int,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colors.canvas)
            .border(1.dp, colors.textPrimary.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
            .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
            .testTag("run_sheet_live_stdin_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "›",
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = RobotoMonoFontFamily,
                fontSize = fontSizeSp.sp,
                fontWeight = FontWeight.Bold
            ),
            color = colors.textPrimary
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = fontSizeSp.sp,
                    color = colors.textPrimary
                ),
                cursorBrush = SolidColor(colors.textPrimary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSubmit() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("run_sheet_live_stdin_input"),
                decorationBox = { innerTextField ->
                    if (value.isEmpty()) {
                        Text(
                            text = stringResource(R.string.run_sheet_live_input_placeholder),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = 12.5.sp
                            ),
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    innerTextField()
                }
            )
        }
        IconButton(
            onClick = onSubmit,
            modifier = Modifier
                .size(48.dp)
                .testTag("run_sheet_live_stdin_send")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Send,
                contentDescription = stringResource(R.string.run_sheet_live_input_send_cd),
                tint = colors.textPrimary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
