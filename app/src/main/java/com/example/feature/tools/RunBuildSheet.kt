package com.example.feature.tools

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.core.designsystem.CodeveanSectionLabel
import com.example.core.designsystem.HairlineDivider
import com.example.core.designsystem.LocalCodeveanColors
import com.example.core.designsystem.PrimaryPillButton
import com.example.core.designsystem.RedDotIndicator
import com.example.core.designsystem.RobotoMonoFontFamily
import com.example.core.designsystem.SecondaryPillButton
import com.example.core.designsystem.SheetTwoTabSwitcher
import com.example.core.designsystem.codeveanQuickSpring
import com.example.core.designsystem.rememberCodeveanHaptics
import com.example.feature.projects.CodeveanSheetDragHandle
import com.example.feature.projects.LanguageTemplate
import com.example.feature.projects.WorkspaceProject
import com.example.feature.weave.RunBuildState
import com.example.feature.weave.RunBuildStatus
import com.example.feature.weave.RunBuildTab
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
    onInstallDebugApk: () -> Unit,
    onShareApk: () -> Unit,
    onJumpToFileLine: (String, Int) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var previousStatus by remember { mutableStateOf(state.status) }
    LaunchedEffect(state.status) {
        if (previousStatus == RunBuildStatus.RUNNING &&
            (state.status == RunBuildStatus.PASSED || state.status == RunBuildStatus.FAILED)
        ) {
            haptics.buildCompleted(passed = state.status == RunBuildStatus.PASSED)
        }
        previousStatus = state.status
    }
    val isWebProject = project.template == LanguageTemplate.WEB
    val secondTabLabel = if (isWebProject) {
        stringResource(R.string.weave_run_tab_preview)
    } else {
        stringResource(R.string.run_sheet_tab_apk_ready)
    }
    val subtitleTask = when (project.template) {
        LanguageTemplate.KOTLIN_ANDROID -> ":app:assembleDebug"
        LanguageTemplate.WEB -> "Live Web Preview"
        LanguageTemplate.C -> "clang / local syntax check"
        LanguageTemplate.PYTHON -> "python3 / local syntax check"
    }
    val elapsedFormatted = String.format(
        Locale.US,
        "%02d:%02d",
        state.elapsedSeconds / 60,
        state.elapsedSeconds % 60
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("run_build_modal_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(animationSpec = codeveanQuickSpring())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.weave_run_build_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("run_build_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = "${project.name} · $subtitleTask",
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = 12.5.sp
                ),
                color = colors.textMuted
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Two-tab underline switcher: Console Output | Live Preview / APK Ready
            SheetTwoTabSwitcher(
                firstLabel = stringResource(R.string.weave_run_tab_console),
                secondLabel = secondTabLabel,
                selectedIndex = if (state.activeTab == RunBuildTab.CONSOLE_OUTPUT) 0 else 1,
                onSelect = { idx ->
                    onSelectTab(if (idx == 0) RunBuildTab.CONSOLE_OUTPUT else RunBuildTab.LIVE_PREVIEW)
                }
            )

            Spacer(modifier = Modifier.height(16.dp))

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
                                text = if (project.template == LanguageTemplate.KOTLIN_ANDROID) {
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
                                text = if (isWebProject) {
                                    stringResource(R.string.run_sheet_web_ready)
                                } else {
                                    stringResource(R.string.run_sheet_apk_ready_status)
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

            Spacer(modifier = Modifier.height(14.dp))

            when (state.activeTab) {
                RunBuildTab.CONSOLE_OUTPUT -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 210.dp, max = 280.dp)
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
                                        fontSize = 12.sp,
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
                                        fontSize = 12.sp
                                    ),
                                    color = lineColor
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    if (state.status == RunBuildStatus.RUNNING) {
                        SecondaryPillButton(
                            text = stringResource(R.string.run_sheet_stop_build),
                            onClick = onStopBuild,
                            modifier = Modifier.fillMaxWidth(),
                            testTag = "run_build_stop_button"
                        )
                    } else {
                        SecondaryPillButton(
                            text = stringResource(R.string.weave_run_rerun),
                            onClick = onRerunCheck,
                            leadingIcon = Icons.Rounded.Refresh,
                            modifier = Modifier.fillMaxWidth(),
                            testTag = "run_build_rerun_button"
                        )
                    }
                }

                RunBuildTab.LIVE_PREVIEW -> {
                    val previewHtml = state.webPreviewHtml
                    val baseUrl = state.webPreviewBaseUrl

                    if (isWebProject && previewHtml != null && baseUrl != null) {
                        // Real sandboxed WebView preview — strictly for Web workspaces only
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.canvas)
                                .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                                .padding(12.dp)
                        ) {
                            CodeveanSectionLabel(text = stringResource(R.string.weave_live_preview_label))
                            Spacer(modifier = Modifier.height(10.dp))
                            SandboxedWebPreviewView(
                                htmlContent = previewHtml,
                                baseUrl = baseUrl,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(250.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .testTag("run_sheet_webview")
                            )
                        }
                        Spacer(modifier = Modifier.height(16.dp))
                        PrimaryPillButton(
                            text = stringResource(R.string.weave_run_rerun),
                            onClick = onRerunCheck,
                            leadingIcon = Icons.Rounded.Refresh,
                            modifier = Modifier.fillMaxWidth(),
                            testTag = "run_build_preview_refresh_button"
                        )
                    } else {
                        // Honest APK Build Summary Card for Android Kotlin (and native C/Python)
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
 * Sandboxed WebView rendering ONLY the active Web project's local HTML string.
 * Disables file/content access and blocks outbound URL navigation.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SandboxedWebPreviewView(
    htmlContent: String,
    baseUrl: String,
    modifier: Modifier = Modifier
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(android.graphics.Color.parseColor("#0A0A0A"))
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = false
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val target = request?.url?.toString().orEmpty()
                        return !target.startsWith(baseUrl)
                    }
                }
                loadDataWithBaseURL(baseUrl, htmlContent, "text/html", "UTF-8", null)
            }
        },
        update = { webView ->
            webView.loadDataWithBaseURL(baseUrl, htmlContent, "text/html", "UTF-8", null)
        }
    )
}
