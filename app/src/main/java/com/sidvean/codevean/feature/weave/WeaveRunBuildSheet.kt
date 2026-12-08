package com.sidvean.codevean.feature.weave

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
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.CodeveanSectionLabel
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.SheetTwoTabSwitcher
import com.sidvean.codevean.core.designsystem.codeveanQuickSpring
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle
import com.sidvean.codevean.feature.projects.WorkspaceProject

/**
 * Screen 05 — Run & build modal bottom sheet.
 * Console Output displays real static workspace checks; Live Preview renders a real sandboxed
 * WebView for Web projects and an honest local summary for Kotlin/C/Python projects.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeaveRunBuildSheet(
    project: WorkspaceProject,
    state: RunBuildState,
    onDismiss: () -> Unit,
    onSelectTab: (RunBuildTab) -> Unit,
    onStopBuild: () -> Unit,
    onRerunCheck: () -> Unit,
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

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("weave_run_build_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(animationSpec = codeveanQuickSpring())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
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

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = "${project.name} · ${project.template.label} local check",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted
            )

            Spacer(modifier = Modifier.height(14.dp))

            // 2-tab underline switcher: Console Output | Live Preview
            SheetTwoTabSwitcher(
                firstLabel = stringResource(R.string.weave_run_tab_console),
                secondLabel = stringResource(R.string.weave_run_tab_preview),
                selectedIndex = if (state.activeTab == RunBuildTab.CONSOLE_OUTPUT) 0 else 1,
                onSelect = { idx ->
                    onSelectTab(if (idx == 0) RunBuildTab.CONSOLE_OUTPUT else RunBuildTab.LIVE_PREVIEW)
                }
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Status bar row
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
                                text = stringResource(R.string.weave_run_status_running),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary
                            )
                        }
                        RunBuildStatus.PASSED -> {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = colors.success,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.weave_run_status_passed),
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
                    text = String.format("%02d:%02d elapsed", state.elapsedSeconds / 60, state.elapsedSeconds % 60),
                    style = MaterialTheme.typography.labelSmall,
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
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(
                            count = state.logs.size,
                            key = { index -> "weave_run_log_$index" }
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
                            text = stringResource(R.string.weave_run_stop),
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
                    if (previewHtml != null && baseUrl != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.canvas)
                                .border(1.dp, colors.hairline, RoundedCornerShape(12.dp))
                                .padding(12.dp)
                        ) {
                            CodeveanSectionLabel(text = stringResource(R.string.weave_live_preview_label))
                            Spacer(modifier = Modifier.height(10.dp))
                            SandboxedWorkspaceWebPreview(
                                htmlContent = previewHtml,
                                baseUrl = baseUrl,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(240.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .testTag("weave_live_webview")
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.canvas)
                                .border(1.dp, colors.hairline, RoundedCornerShape(12.dp))
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CodeveanSectionLabel(text = stringResource(R.string.weave_local_summary_label))
                            Text(
                                text = project.name,
                                style = MaterialTheme.typography.titleLarge,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "${state.filesCheckedCount} workspace files scanned · ${project.template.label}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(top = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Description,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.weave_native_build_note),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    PrimaryPillButton(
                        text = stringResource(R.string.weave_run_rerun),
                        onClick = onRerunCheck,
                        leadingIcon = Icons.Rounded.Refresh,
                        modifier = Modifier.fillMaxWidth(),
                        testTag = "run_build_preview_refresh_button"
                    )
                }
            }
        }
    }
}

/**
 * Sandboxed local WebView rendering ONLY the active Web workspace's local assets.
 * Disables universal file access and blocks outbound navigation outside the workspace base URL.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SandboxedWorkspaceWebPreview(
    htmlContent: String,
    baseUrl: String,
    modifier: Modifier = Modifier
) {
    val loadKey = "$baseUrl#${htmlContent.hashCode()}"
    val normalizedBaseUrl = remember(baseUrl) {
        runCatching { java.net.URI(baseUrl).normalize().toString() }.getOrDefault(baseUrl)
    }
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
                        val rawTarget = request?.url?.toString().orEmpty()
                        if (rawTarget.isEmpty()) return true
                        val normalizedTarget = runCatching {
                            java.net.URI(rawTarget).normalize().toString()
                        }.getOrNull() ?: return true
                        return !normalizedTarget.startsWith(normalizedBaseUrl)
                    }
                }
                tag = loadKey
                loadDataWithBaseURL(baseUrl, htmlContent, "text/html", "UTF-8", null)
            }
        },
        update = { webView ->
            if (webView.tag != loadKey) {
                webView.tag = loadKey
                webView.loadDataWithBaseURL(baseUrl, htmlContent, "text/html", "UTF-8", null)
            }
        },
        onRelease = { webView ->
            runCatching {
                webView.stopLoading()
                webView.webViewClient = WebViewClient()
                webView.removeAllViews()
                webView.destroy()
            }
        }
    )
}
