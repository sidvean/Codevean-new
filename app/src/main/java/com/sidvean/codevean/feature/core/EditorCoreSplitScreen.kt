package com.sidvean.codevean.feature.core

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material3.Icon
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.feature.weave.SoraEditorHost
import com.sidvean.codevean.feature.weave.WeaveUiState
import com.sidvean.codevean.feature.weave.rememberSoraEditorController
import kotlinx.coroutines.flow.StateFlow

/**
 * Screen 13: Editor + Core split view.
 * 44dp header, draggable vertical split (default 55/45) with real [SoraEditorHost] on top,
 * 16dp drag handle row, and compact Core Agent Drawer below.
 */
@Composable
fun EditorCoreSplitScreen(
    coreUiState: CoreUiState,
    composerInputFlow: StateFlow<String>,
    weaveUiState: WeaveUiState,
    onSplitRatioDelta: (Float) -> Unit,
    onEditorTextChanged: (String, String) -> Unit,
    onTabDirty: (String) -> Unit = {},
    onCursorPositionChanged: (Int, Int) -> Unit,
    onFlushViewport: (String, Int, Int, Int, Int) -> Unit = { _, _, _, _, _ -> },
    onConsumePendingJump: () -> Unit,
    onComposerInputChanged: (String) -> Unit,
    onToggleAttachmentChips: () -> Unit,
    onToggleContextChip: (ComposerContextChip) -> Unit,
    onSendMessage: () -> Unit,
    onStopStreaming: () -> Unit,
    onExpandCore: () -> Unit,
    onReviewEdit: () -> Unit,
    onToggleWriteInlineExpand: (String) -> Unit = {},
    onOpenFullReviewEdit: (String) -> Unit = { onReviewEdit() },
    onAcceptWriteGate: (String) -> Unit = {},
    onRejectWriteGate: (String) -> Unit = {},
    onExplainInLearnMode: (String) -> Unit = {},
    onDenyExecuteGate: (String) -> Unit = {},
    onAllowSessionExecuteGate: (String) -> Unit = {},
    onRunOnceExecuteGate: (String) -> Unit = {},
    onDismissAttachmentSheet: () -> Unit = {},
    onAttachCameraPhoto: (Uri) -> Unit = {},
    onAttachGalleryPhoto: (Uri) -> Unit = {},
    onAttachDocumentFile: (Uri) -> Unit = {},
    onLoadGitHubRepos: () -> Unit = {},
    onSelectGitHubRepo: (com.sidvean.codevean.core.data.remote.GitHubRepoDto) -> Unit = {},
    onConnectGitHub: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onAttachmentStatus: (String) -> Unit = {},
    onRefreshQuota: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val editorController = rememberSoraEditorController()
    val activeTab = weaveUiState.activeTab
    val diagnosticText = weaveUiState.activeFileDiagnostics.firstOrNull()?.message
        ?: coreUiState.activeDiagnosticMessage

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .navigationBarsPadding()
            .imePadding()
    ) {
        // 44dp Header matching Screen 13
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.core_split_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = coreUiState.workspaceName,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 10.dp)
            )
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, CircleShape)
                    .clickable(role = Role.Button, onClick = onExpandCore)
                    .testTag("split_collapse_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Outlined.Splitscreen,
                    contentDescription = stringResource(R.string.core_expand_core),
                    tint = colors.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Draggable 55 / 45 vertical split container
        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            val totalHeightDp = maxHeight
            val dragHandleHeight = 16.dp
            val availableHeightPx = with(LocalDensity.current) {
                (totalHeightDp - dragHandleHeight).coerceAtLeast(160.dp).toPx()
            }
            val topPaneHeight = (totalHeightDp - dragHandleHeight) * coreUiState.splitRatio

            Column(modifier = Modifier.fillMaxSize()) {
                // TOP PANE: Live SoraEditorHost card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(topPaneHeight)
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                ) {
                    Text(
                        text = if (activeTab != null) {
                            "WEAVE  /  ${activeTab.fileName.uppercase()}"
                        } else {
                            "WEAVE  /  NO OPEN FILE"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                    HairlineDivider()

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        if (activeTab == null) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(20.dp)
                                    .testTag("split_empty_editor_state"),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "No file open in Weave",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Open a file from the Code tab to edit alongside Core.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted
                                )
                            }
                        } else {
                            SoraEditorHost(
                                controller = editorController,
                                tabKey = activeTab.relativePath,
                                content = activeTab.content,
                                externalRevision = activeTab.externalRevision,
                                language = activeTab.language,
                                settings = weaveUiState.settings,
                                diagnostics = weaveUiState.activeFileDiagnostics,
                                pendingJump = weaveUiState.pendingJump,
                                onJumpConsumed = onConsumePendingJump,
                                onContentChanged = { changedTabKey, updated ->
                                    if (changedTabKey == activeTab.relativePath) {
                                        onEditorTextChanged(changedTabKey, updated)
                                    }
                                },
                                onTabDirty = { dirtyKey ->
                                    if (dirtyKey == activeTab.relativePath) {
                                        onTabDirty(dirtyKey)
                                    }
                                },
                                onCursorChanged = onCursorPositionChanged,
                                onFlushViewport = { k, l, c, sx, sy ->
                                    if (k == activeTab.relativePath) {
                                        onFlushViewport(k, l, c, sx, sy)
                                    }
                                },
                                workspaceSymbols = weaveUiState.symbols,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    // Live diagnostic footer inside editor card
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surface)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (diagnosticText != null) {
                            RedDotIndicator(size = 7.dp)
                            Text(
                                text = diagnosticText,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.error,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.weave_problems_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.success,
                                maxLines = 1
                            )
                        }
                    }
                }

                // 16dp Draggable handle row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(dragHandleHeight)
                        .padding(horizontal = 16.dp)
                        .pointerInput(availableHeightPx) {
                            detectVerticalDragGestures { _, dragAmount ->
                                if (availableHeightPx > 0f) {
                                    onSplitRatioDelta(dragAmount / availableHeightPx)
                                }
                            }
                        }
                        .testTag("split_drag_handle"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HairlineDivider(modifier = Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 12.dp)
                            .width(34.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(colors.textMuted)
                    )
                    HairlineDivider(modifier = Modifier.weight(1f))
                }

                // BOTTOM PANE: Compact Core Agent Drawer
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    val latestAssistant = coreUiState.activeMessages
                        .lastOrNull { it.role == CoreMessageRole.ASSISTANT }
                    val pendingWriteGates = coreUiState.activeMessages
                        .flatMap { it.allWriteApprovals }
                        .filter { it.status == WriteGateStatus.PENDING }
                    val pendingExecuteGates = coreUiState.activeMessages
                        .mapNotNull { it.executeApproval }
                        .filter {
                            it.status == ExecuteGateStatus.PENDING ||
                                it.status == ExecuteGateStatus.RUNNING
                        }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.core_agent_drawer_overline),
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textMuted
                            )
                            if (coreUiState.isStreaming) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    RedDotIndicator(size = 6.dp)
                                    Text(
                                        text = "Streaming…",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSecondary
                                    )
                                }
                            }
                        }

                        if (latestAssistant != null && latestAssistant.text.isNotBlank()) {
                            CoreBlockList(
                                rawMarkdown = latestAssistant.text,
                                isStreaming = latestAssistant.isStreaming,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("split_core_latest_blocks")
                            )
                        } else if (!coreUiState.isStreaming) {
                            Text(
                                text = stringResource(
                                    R.string.core_split_default_body,
                                    activeTab?.fileName ?: coreUiState.workspaceName
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textSecondary
                            )
                        }

                        pendingWriteGates.forEach { writeGate ->
                            WriteApprovalCard(
                                data = writeGate,
                                onToggleInlineExpand = { onToggleWriteInlineExpand(writeGate.id) },
                                onOpenFullReview = { onOpenFullReviewEdit(writeGate.id) },
                                onAccept = { onAcceptWriteGate(writeGate.id) },
                                onReject = { onRejectWriteGate(writeGate.id) },
                                onExplainInLearnMode = { onExplainInLearnMode(writeGate.id) }
                            )
                        }

                        pendingExecuteGates.forEach { execGate ->
                            ExecuteApprovalCard(
                                data = execGate,
                                onDeny = { onDenyExecuteGate(execGate.id) },
                                onAllowForSession = { onAllowSessionExecuteGate(execGate.id) },
                                onRunOnce = { onRunOnceExecuteGate(execGate.id) }
                            )
                        }

                        // Context tags row
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (activeTab != null) {
                                SplitContextBadge(
                                    text = "@${activeTab.fileName}",
                                    highlighted = true
                                )
                            }
                            SplitContextBadge(
                                text = "@terminal",
                                highlighted = ComposerContextChip.TERMINAL in coreUiState.selectedContextChips
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SecondaryPillButton(
                                text = stringResource(R.string.core_expand_core),
                                onClick = onExpandCore,
                                minHeight = 46.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "split_expand_core_button"
                            )
                            if (coreUiState.latestWriteApproval != null) {
                                PrimaryPillButton(
                                    text = stringResource(R.string.core_review_edit),
                                    onClick = onReviewEdit,
                                    minHeight = 46.dp,
                                    modifier = Modifier.weight(1f),
                                    testTag = "split_review_edit_button"
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                    }

                    if (coreUiState.pendingAttachments.isNotEmpty() || coreUiState.isAttachingItem) {
                        PendingAttachmentsStrip(
                            attachments = coreUiState.pendingAttachments,
                            isAttaching = coreUiState.isAttachingItem,
                            onRemoveAttachment = onRemoveAttachment,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }

                    CoreComposerBar(
                        inputFlow = composerInputFlow,
                        selectedChips = coreUiState.selectedContextChips,
                        showExtraChips = coreUiState.showAttachmentChips,
                        hasAttachments = coreUiState.pendingAttachments.isNotEmpty(),
                        isStreaming = coreUiState.isStreaming,
                        onInputChanged = onComposerInputChanged,
                        onToggleExtraChips = onToggleAttachmentChips,
                        onToggleContextChip = onToggleContextChip,
                        onSend = onSendMessage,
                        onStop = onStopStreaming,
                        compact = true,
                        selectedProvider = coreUiState.selectedProvider,
                        copilotUsage = coreUiState.copilotUsage,
                        cloudQuota = coreUiState.cloudQuota,
                        isRefreshingQuota = coreUiState.isRefreshingCopilotUsage,
                        onRefreshQuota = onRefreshQuota,
                        permissionMode = coreUiState.permissionMode,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )
                }
            }
        }
    }

    CoreAttachmentSheetHost(
        isVisible = coreUiState.isAttachmentSheetVisible,
        isGitHubConnected = coreUiState.isGitHubConnected,
        isLoadingGitHubRepos = coreUiState.isLoadingGitHubRepos,
        gitHubRepos = coreUiState.gitHubRepos,
        gitHubReposError = coreUiState.gitHubReposError,
        selectedContextChips = coreUiState.selectedContextChips,
        onDismiss = onDismissAttachmentSheet,
        onAttachCameraPhoto = onAttachCameraPhoto,
        onAttachGalleryPhoto = onAttachGalleryPhoto,
        onAttachDocumentFile = onAttachDocumentFile,
        onLoadGitHubRepos = onLoadGitHubRepos,
        onSelectGitHubRepo = onSelectGitHubRepo,
        onConnectGitHub = onConnectGitHub,
        onToggleContextChip = onToggleContextChip,
        onAttachmentStatus = onAttachmentStatus
    )
}

@Composable
private fun SplitContextBadge(
    text: String,
    highlighted: Boolean
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = text,
            style = TextStyle(
                fontFamily = RobotoMonoFontFamily,
                fontSize = 11.5.sp,
                color = if (highlighted) colors.textPrimary else colors.textMuted
            ),
            maxLines = 1
        )
    }
}
