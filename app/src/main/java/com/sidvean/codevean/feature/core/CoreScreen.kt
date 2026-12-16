package com.sidvean.codevean.feature.core

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColor
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Quiz
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.CodeveanCloudQuota
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import android.net.Uri
import com.sidvean.codevean.core.data.remote.AiEffortLevel
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.CopilotUsageReport
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointItem
import androidx.compose.ui.platform.LocalDensity
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalFloatingDockBottomPadding
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.codeveanQuickSpring
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.ui.ReportBugButton
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.sheetTopShape
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle
import com.sidvean.codevean.feature.tools.formatCopilotResetDate
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val CHECKPOINT_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d · h:mm a", Locale.getDefault())

/**
 * Main Core AI screen (Screens 06, 07, 08, 24) wrapped in a real Material 3
 * [ModalNavigationDrawer] (Screen 20) and hosting [ModelPermissionsSheet] (Screen 25).
 */
@Composable
fun CoreScreen(
    uiState: CoreUiState,
    onComposerInputChanged: (String) -> Unit,
    onToggleAttachmentChips: () -> Unit,
    onToggleContextChip: (ComposerContextChip) -> Unit,
    onSendMessage: () -> Unit,
    onStopStreaming: () -> Unit,
    onQuickPromptClick: (String) -> Unit,
    onNewChatClick: () -> Unit,
    onOpenSplitView: () -> Unit,
    onSelectThread: (String) -> Unit,
    onDrawerSearchChanged: (String) -> Unit,
    onOpenModelSheet: () -> Unit,
    onDismissModelSheet: () -> Unit,
    onSelectProvider: (AiProvider) -> Unit,
    onSaveCustomBaseUrl: (String) -> Unit,
    onSelectModel: (CoreModelOption) -> Unit,
    onRefreshModels: () -> Unit,
    onSelectPermissionMode: (CorePermissionMode) -> Unit,
    onSelectEffortLevel: (AiEffortLevel) -> Unit = {},
    onToggleShowThinking: (Boolean) -> Unit = {},
    onSaveLocalApiKey: (String) -> Unit,
    onClearLocalApiKey: () -> Unit,
    onToggleWriteInlineExpand: (String) -> Unit,
    onOpenFullReviewEdit: (String) -> Unit,
    onAcceptWriteGate: (String) -> Unit,
    onRejectWriteGate: (String) -> Unit,
    onExplainInLearnMode: (String) -> Unit,
    onDenyExecuteGate: (String) -> Unit,
    onAllowSessionExecuteGate: (String) -> Unit,
    onRunOnceExecuteGate: (String) -> Unit,
    onRetryAfterError: () -> Unit,
    onDismissInlineError: () -> Unit,
    onDismissAttachmentSheet: () -> Unit = {},
    onAttachCameraPhoto: (Uri) -> Unit = {},
    onAttachGalleryPhoto: (Uri) -> Unit = {},
    onAttachDocumentFile: (Uri) -> Unit = {},
    onLoadGitHubRepos: () -> Unit = {},
    onSelectGitHubRepo: (GitHubRepoDto) -> Unit = {},
    onConnectGitHub: () -> Unit = {},
    onReconnectGitHub: () -> Unit = {},
    onSignInWithCopilot: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    onAttachmentStatus: (String) -> Unit = {},
    onOpenCheckpointsSheet: () -> Unit = {},
    onDismissCheckpointsSheet: () -> Unit = {},
    onRestoreCheckpoint: (String) -> Unit = {},
    onDeleteCheckpoint: (String) -> Unit = {},
    onRegenerateMessage: (String) -> Unit = {},
    onContinueTurn: () -> Unit = {},
    onEditUserMessage: (String) -> Unit = {},
    onCancelEditingMessage: () -> Unit = {},
    onNavigateToProjects: () -> Unit = {},
    onOpenAiSettings: () -> Unit = {},
    onOpenFileInWeave: (String) -> Unit = {},
    onRefreshQuota: () -> Unit = {},
    isDockHidden: Boolean = false,
    onToggleDockVisibility: () -> Unit = {},
    onSetDockHidden: (Boolean) -> Unit = {},
    onDrawerOpenChanged: (Boolean) -> Unit = {},
    isTabActive: Boolean = true,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val isDrawerVisible = drawerState.isOpen ||
        drawerState.targetValue == DrawerValue.Open ||
        drawerState.isAnimationRunning

    LaunchedEffect(isDrawerVisible) {
        onDrawerOpenChanged(isDrawerVisible)
    }

    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { onDrawerOpenChanged(false) }
    }

    LaunchedEffect(isTabActive) {
        if (!isTabActive && drawerState.isOpen) {
            drawerState.close()
        }
    }

    BackHandler(enabled = isTabActive && drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = isTabActive && (drawerState.isOpen || drawerState.isAnimationRunning),
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        drawerContent = {
            ChatHistoryDrawerContent(
                uiState = uiState,
                onSearchChanged = onDrawerSearchChanged,
                onThreadSelected = { threadId ->
                    onSelectThread(threadId)
                    scope.launch { drawerState.close() }
                },
                onCloseDrawer = { scope.launch { drawerState.close() } }
            )
        },
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvas)
                .imePadding()
        ) {
            CoreTopBar(
                uiState = uiState,
                checkpointCount = uiState.checkpoints.size,
                isDockHidden = isDockHidden,
                onNavigateToProjects = onNavigateToProjects,
                onOpenDrawer = {
                    onSetDockHidden(false)
                    scope.launch { drawerState.open() }
                },
                onOpenModelMenu = onOpenModelSheet,
                onDismissModelMenu = onDismissModelSheet,
                onSelectProvider = onSelectProvider,
                onSelectModel = onSelectModel,
                onSelectPermissionMode = onSelectPermissionMode,
                onSignInWithCopilot = onSignInWithCopilot,
                onOpenAiSettings = onOpenAiSettings,
                onOpenCheckpointsSheet = onOpenCheckpointsSheet,
                onOpenSplitView = onOpenSplitView,
                onToggleDockVisibility = onToggleDockVisibility,
                onNewChatClick = {
                    onSetDockHidden(false)
                    onNewChatClick()
                }
            )
            HairlineDivider()

            val density = LocalDensity.current
            val isImeVisible = WindowInsets.ime.getBottom(density) > 0
            val dockBottomPadding = if (isImeVisible) 0.dp else LocalFloatingDockBottomPadding.current
            var composerOverlayHeightPx by remember { mutableIntStateOf(0) }
            val dynamicBottomClearance = if (composerOverlayHeightPx > 0) {
                with(density) { composerOverlayHeightPx.toDp() } + 8.dp
            } else {
                120.dp + dockBottomPadding
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when (val state = uiState.screenState) {
                    is CoreScreenState.Loading -> CoreLoadingState()
                    is CoreScreenState.Empty -> CoreEmptyState(
                        workspaceName = uiState.workspaceName,
                        activeFileName = uiState.activeFilePath?.substringAfterLast('/')
                            ?: uiState.activeFileName.takeIf { it.isNotBlank() },
                        onQuickPromptClick = onQuickPromptClick,
                        bottomClearance = dynamicBottomClearance
                    )
                    is CoreScreenState.Error -> CoreErrorRecoveryState(
                        error = state,
                        isReconnectingGitHub = uiState.isReconnectingGitHub,
                        onRetry = onRetryAfterError,
                        onCheckKey = onOpenAiSettings,
                        onReconnectGitHub = onReconnectGitHub
                    )
                    is CoreScreenState.Content -> key(uiState.activeThreadId) {
                        CoreConversationFeed(
                            messages = uiState.activeMessages,
                            isStreaming = uiState.isStreaming,
                            showThinking = uiState.showThinking,
                            bottomContentPadding = dynamicBottomClearance,
                            onSetDockHidden = onSetDockHidden,
                            onQuickPromptClick = onQuickPromptClick,
                            onRegenerateMessage = onRegenerateMessage,
                            onContinueTurn = onContinueTurn,
                            onEditUserMessage = onEditUserMessage,
                            onToggleWriteInlineExpand = onToggleWriteInlineExpand,
                            onOpenFullReviewEdit = onOpenFullReviewEdit,
                            onAcceptWriteGate = onAcceptWriteGate,
                            onRejectWriteGate = onRejectWriteGate,
                            onExplainInLearnMode = onExplainInLearnMode,
                            onOpenFileInWeave = onOpenFileInWeave,
                            onDenyExecuteGate = onDenyExecuteGate,
                            onAllowSessionExecuteGate = onAllowSessionExecuteGate,
                            onRunOnceExecuteGate = onRunOnceExecuteGate
                        )
                    }
                }

                // Soft top fade scrim so scrolling messages feather cleanly under the top bar
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(22.dp)
                        .background(
                            Brush.verticalGradient(
                                0f to colors.canvas,
                                0.55f to colors.canvas.copy(alpha = 0.6f),
                                1f to Color.Transparent
                            )
                        )
                )

                // Soft bottom fade scrim + floating 2-row composer
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.24f to colors.canvas.copy(alpha = 0.84f),
                                0.50f to colors.canvas,
                                1f to colors.canvas
                            )
                        )
                        .onGloballyPositioned { composerOverlayHeightPx = it.size.height }
                        .padding(top = 18.dp, bottom = dockBottomPadding)
                ) {
                    uiState.inlineError?.let { inlineError ->
                        CoreInlineErrorBar(
                            error = inlineError,
                            isReconnectingGitHub = uiState.isReconnectingGitHub,
                            onRetry = onRetryAfterError,
                            onCheckKey = onOpenAiSettings,
                            onReconnectGitHub = onReconnectGitHub,
                            onDismiss = onDismissInlineError,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }

                    if (uiState.editingUserMessageId != null) {
                        EditingMessageBanner(
                            onCancel = onCancelEditingMessage,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp)
                        )
                    }

                    if (uiState.pendingAttachments.isNotEmpty() || uiState.isAttachingItem) {
                        PendingAttachmentsStrip(
                            attachments = uiState.pendingAttachments,
                            isAttaching = uiState.isAttachingItem,
                            onRemoveAttachment = onRemoveAttachment,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp)
                        )
                    }

                    if (uiState.activePlanSteps.isNotEmpty()) {
                        CoreActivePlanCard(
                            steps = uiState.activePlanSteps,
                            isStreaming = uiState.isStreaming,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp)
                        )
                    }

                    CoreComposerBar(
                        input = uiState.composerInput,
                        selectedChips = uiState.selectedContextChips,
                        showExtraChips = uiState.showAttachmentChips,
                        hasAttachments = uiState.pendingAttachments.isNotEmpty(),
                        isStreaming = uiState.isStreaming,
                        onInputChanged = onComposerInputChanged,
                        onToggleExtraChips = onToggleAttachmentChips,
                        onToggleContextChip = onToggleContextChip,
                        onSend = onSendMessage,
                        onStop = onStopStreaming,
                        selectedProvider = uiState.selectedProvider,
                        copilotUsage = uiState.copilotUsage,
                        cloudQuota = uiState.cloudQuota,
                        isRefreshingQuota = uiState.isRefreshingCopilotUsage,
                        onRefreshQuota = onRefreshQuota,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }

    CoreAttachmentSheetHost(
        isVisible = uiState.isAttachmentSheetVisible,
        isGitHubConnected = uiState.isGitHubConnected,
        isLoadingGitHubRepos = uiState.isLoadingGitHubRepos,
        gitHubRepos = uiState.gitHubRepos,
        gitHubReposError = uiState.gitHubReposError,
        selectedContextChips = uiState.selectedContextChips,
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

    if (uiState.isCheckpointsSheetVisible) {
        CheckpointsBottomSheet(
            checkpoints = uiState.checkpoints,
            onRestoreCheckpoint = onRestoreCheckpoint,
            onDeleteCheckpoint = onDeleteCheckpoint,
            onDismiss = onDismissCheckpointsSheet
        )
    }
}

@Composable
private fun CoreInlineErrorBar(
    error: CoreInlineError,
    isReconnectingGitHub: Boolean,
    onRetry: () -> Unit,
    onCheckKey: () -> Unit,
    onReconnectGitHub: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(colors.innerCardShape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, colors.innerCardShape)
            .padding(12.dp)
            .testTag("core_inline_error_bar"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RedDotIndicator(size = 7.dp)
            Text(
                text = error.title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "✕",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textMuted,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onDismiss)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .testTag("core_inline_error_dismiss")
            )
        }
        Text(
            text = error.message,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (error.requiresGitHubReconnect) {
                    PrimaryPillButton(
                        text = stringResource(
                            if (isReconnectingGitHub) {
                                R.string.core_error_reconnecting_github
                            } else {
                                R.string.core_error_reconnect_github
                            }
                        ),
                        onClick = onReconnectGitHub,
                        enabled = !isReconnectingGitHub,
                        minHeight = 40.dp,
                        modifier = Modifier.weight(1.35f),
                        testTag = "core_inline_error_reconnect_github"
                    )
                    SecondaryPillButton(
                        text = stringResource(R.string.core_error_retry),
                        onClick = onRetry,
                        enabled = !isReconnectingGitHub,
                        minHeight = 40.dp,
                        modifier = Modifier.weight(0.85f),
                        testTag = "core_inline_error_retry"
                    )
                } else {
                    PrimaryPillButton(
                        text = stringResource(R.string.core_error_retry),
                        onClick = onRetry,
                        minHeight = 40.dp,
                        modifier = Modifier.weight(1f),
                        testTag = "core_inline_error_retry"
                    )
                    if (error.isKeyIssue) {
                        SecondaryPillButton(
                            text = stringResource(R.string.core_error_check_key),
                            onClick = onCheckKey,
                            minHeight = 40.dp,
                            modifier = Modifier.weight(1f),
                            testTag = "core_inline_error_check_key"
                        )
                    } else {
                        ReportBugButton(
                            area = "AI Chat",
                            errorDetails = "${error.title}\n${error.message}",
                            summaryTitle = error.title,
                            minHeight = 40.dp,
                            modifier = Modifier.weight(1f),
                            testTag = "core_inline_error_report_bug"
                        )
                    }
                }
            }
            if (error.requiresGitHubReconnect || error.isKeyIssue) {
                ReportBugButton(
                    area = "AI Chat",
                    errorDetails = "${error.title}\n${error.message}",
                    summaryTitle = error.title,
                    minHeight = 40.dp,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "core_inline_error_report_bug"
                )
            }
        }
    }
}

/**
 * Decluttered flagship Core header:
 * Left: Back (<) + History Drawer | Center/Fill: Model Pill | Right: New Chat (+) + Overflow (⋯)
 */
@Composable
private fun CoreTopBar(
    uiState: CoreUiState,
    checkpointCount: Int,
    isDockHidden: Boolean,
    onNavigateToProjects: () -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenModelMenu: () -> Unit,
    onDismissModelMenu: () -> Unit,
    onSelectProvider: (AiProvider) -> Unit,
    onSelectModel: (CoreModelOption) -> Unit,
    onSelectPermissionMode: (CorePermissionMode) -> Unit,
    onSignInWithCopilot: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenCheckpointsSheet: () -> Unit,
    onOpenSplitView: () -> Unit,
    onToggleDockVisibility: () -> Unit,
    onNewChatClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    var isOverflowExpanded by remember { mutableStateOf(false) }
    val isModelMenuExpanded = uiState.isModelSheetVisible
    val chevronRotation by animateFloatAsState(
        targetValue = if (isModelMenuExpanded) 180f else 0f,
        animationSpec = tween(180),
        label = "core_model_pill_chevron_rotation"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onNavigateToProjects,
            modifier = Modifier
                .size(42.dp)
                .testTag("core_back_to_projects_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.workspace_back_to_projects_cd),
                tint = colors.textSecondary,
                modifier = Modifier.size(22.dp)
            )
        }

        IconButton(
            onClick = onOpenDrawer,
            modifier = Modifier
                .size(42.dp)
                .testTag("core_open_drawer_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Sort,
                contentDescription = stringResource(R.string.core_open_history_cd),
                tint = colors.textPrimary,
                modifier = Modifier.size(21.dp)
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(contentAlignment = Alignment.Center) {
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .widthIn(max = 260.dp)
                        .clip(colors.pillShape)
                        .background(colors.surface)
                        .border(1.dp, colors.hairline, colors.pillShape)
                        .clickable(role = Role.Button) {
                            if (isModelMenuExpanded) {
                                onDismissModelMenu()
                            } else {
                                onOpenModelMenu()
                            }
                        }
                        .padding(horizontal = 14.dp)
                        .testTag("core_model_pill_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = uiState.modelPillLabel,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier
                            .size(16.dp)
                            .rotate(chevronRotation)
                    )
                }

                CoreModelDropdownMenu(
                    expanded = isModelMenuExpanded,
                    uiState = uiState,
                    onDismiss = onDismissModelMenu,
                    onSelectProvider = onSelectProvider,
                    onSelectModel = onSelectModel,
                    onSelectPermissionMode = onSelectPermissionMode,
                    onSignInWithCopilot = onSignInWithCopilot,
                    onOpenAiSettings = onOpenAiSettings
                )
            }
        }

        IconButton(
            onClick = onNewChatClick,
            modifier = Modifier
                .size(42.dp)
                .testTag("core_new_chat_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = stringResource(R.string.core_new_chat_cd),
                tint = colors.textPrimary,
                modifier = Modifier.size(21.dp)
            )
        }

        Box {
            IconButton(
                onClick = { isOverflowExpanded = true },
                modifier = Modifier
                    .size(42.dp)
                    .testTag("core_overflow_menu_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.MoreHoriz,
                        contentDescription = stringResource(R.string.core_overflow_menu_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(21.dp)
                    )
                    if (checkpointCount > 0 || isDockHidden) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.redDot)
                        )
                    }
                }
            }

            DropdownMenu(
                expanded = isOverflowExpanded,
                onDismissRequest = { isOverflowExpanded = false },
                containerColor = colors.surface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, colors.hairline),
                modifier = Modifier.testTag("core_overflow_dropdown_menu")
            ) {
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.History,
                                    contentDescription = null,
                                    tint = if (checkpointCount > 0) colors.textPrimary else colors.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                if (checkpointCount > 0) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(colors.redDot)
                                    )
                                }
                            }
                            Text(
                                text = stringResource(R.string.core_menu_checkpoints),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (checkpointCount > 0) {
                                Text(
                                    text = checkpointCount.toString(),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = RobotoMonoFontFamily
                                    ),
                                    color = colors.redDot
                                )
                            }
                        }
                    },
                    onClick = {
                        isOverflowExpanded = false
                        onOpenCheckpointsSheet()
                    },
                    modifier = Modifier.testTag("core_checkpoints_button")
                )

                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Splitscreen,
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.core_menu_split_view),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary
                            )
                        }
                    },
                    onClick = {
                        isOverflowExpanded = false
                        onOpenSplitView()
                    },
                    modifier = Modifier.testTag("core_split_view_button")
                )

                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (isDockHidden) {
                                    Icons.Rounded.FullscreenExit
                                } else {
                                    Icons.Rounded.Fullscreen
                                },
                                contentDescription = null,
                                tint = if (isDockHidden) colors.redDot else colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(
                                    if (isDockHidden) {
                                        R.string.core_menu_show_dock
                                    } else {
                                        R.string.core_menu_hide_dock
                                    }
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary
                            )
                        }
                    },
                    onClick = {
                        isOverflowExpanded = false
                        onToggleDockVisibility()
                    },
                    modifier = Modifier.testTag("core_fullscreen_button")
                )
            }
        }
    }
}

@Composable
private fun CoreLoadingState() {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                strokeWidth = 2.dp,
                color = colors.textPrimary,
                trackColor = colors.hairline
            )
            Text(
                text = stringResource(R.string.core_loading_label),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted
            )
        }
    }
}

/**
 * Screen 24: "What are you working on?" empty chat state.
 */
@Composable
private fun CoreEmptyState(
    workspaceName: String,
    activeFileName: String? = null,
    onQuickPromptClick: (String) -> Unit,
    bottomClearance: androidx.compose.ui.unit.Dp = 0.dp
) {
    val colors = LocalCodeveanColors.current
    val cleanWorkspace = workspaceName.ifBlank { "this workspace" }
    val primaryChipLabel = if (!activeFileName.isNullOrBlank()) {
        "Inspect $activeFileName"
    } else {
        "Inspect $cleanWorkspace"
    }
    val primaryPrompt = if (!activeFileName.isNullOrBlank()) {
        "Review $activeFileName in $cleanWorkspace for bugs, edge cases, or missing imports."
    } else {
        "Inspect the $cleanWorkspace workspace structure and highlight any issues."
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp)
            .padding(bottom = bottomClearance),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val iconBoxShape = if (colors.isPaperTheme) RoundedCornerShape(4.dp) else RoundedCornerShape(12.dp)
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(iconBoxShape)
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, iconBoxShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = CodeveanIcons.CoreHex,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.core_empty_headline),
                style = MaterialTheme.typography.displayMedium.copy(
                    fontStyle = FontStyle.Italic
                ),
                color = colors.textPrimary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(18.dp))

            SecondaryPillButton(
                text = primaryChipLabel,
                onClick = { onQuickPromptClick(primaryPrompt) },
                minHeight = 44.dp,
                testTag = "core_empty_prompt_diagnostic"
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                QuickHintChip(
                    label = stringResource(R.string.core_prompt_architecture),
                    onClick = { onQuickPromptClick("Explain the architecture and key files in $cleanWorkspace.") },
                    testTag = "core_empty_prompt_rich"
                )
                QuickHintChip(
                    label = stringResource(R.string.core_prompt_next_step),
                    onClick = { onQuickPromptClick("Suggest the highest-impact next improvement for $cleanWorkspace.") },
                    testTag = "core_empty_prompt_build"
                )
            }
        }
    }
}

@Composable
private fun QuickHintChip(
    label: String,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .clip(colors.chipShape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, colors.chipShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag(testTag)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            maxLines = 1
        )
    }
}

/**
 * Error recovery card with Retry and Check Key actions.
 */
@Composable
private fun CoreErrorRecoveryState(
    error: CoreScreenState.Error,
    isReconnectingGitHub: Boolean,
    onRetry: () -> Unit,
    onCheckKey: () -> Unit,
    onReconnectGitHub: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .clip(colors.cardShape)
                .background(colors.surface)
                .border(1.dp, colors.hairline, colors.cardShape)
                .padding(18.dp)
                .testTag("core_error_recovery_card"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RedDotIndicator(size = 8.dp)
                Text(
                    text = error.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary
                )
            }
            Text(
                text = error.message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted
            )
            Spacer(modifier = Modifier.height(4.dp))
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (error.requiresGitHubReconnect) {
                        PrimaryPillButton(
                            text = stringResource(
                                if (isReconnectingGitHub) {
                                    R.string.core_error_reconnecting_github
                                } else {
                                    R.string.core_error_reconnect_github
                                }
                            ),
                            onClick = onReconnectGitHub,
                            enabled = !isReconnectingGitHub,
                            minHeight = 48.dp,
                            modifier = Modifier.weight(1.35f),
                            testTag = "core_error_reconnect_github_button"
                        )
                        SecondaryPillButton(
                            text = stringResource(R.string.core_error_retry),
                            onClick = onRetry,
                            enabled = !isReconnectingGitHub,
                            minHeight = 48.dp,
                            modifier = Modifier.weight(0.85f),
                            testTag = "core_error_retry_button"
                        )
                    } else {
                        PrimaryPillButton(
                            text = stringResource(R.string.core_error_retry),
                            onClick = onRetry,
                            minHeight = 48.dp,
                            modifier = Modifier.weight(1f),
                            testTag = "core_error_retry_button"
                        )
                        if (error.isKeyIssue) {
                            SecondaryPillButton(
                                text = stringResource(R.string.core_error_check_key),
                                onClick = onCheckKey,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "core_error_check_key_button"
                            )
                        } else {
                            ReportBugButton(
                                area = "AI Chat",
                                errorDetails = "${error.title}\n${error.message}",
                                summaryTitle = error.title,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "core_error_report_bug_button"
                            )
                        }
                    }
                }
                if (error.requiresGitHubReconnect || error.isKeyIssue) {
                    ReportBugButton(
                        area = "AI Chat",
                        errorDetails = "${error.title}\n${error.message}",
                        summaryTitle = error.title,
                        minHeight = 44.dp,
                        modifier = Modifier.fillMaxWidth(),
                        testTag = "core_error_report_bug_button"
                    )
                }
            }
        }
    }
}

@Composable
private fun CoreConversationFeed(
    messages: List<CoreMessage>,
    isStreaming: Boolean,
    showThinking: Boolean,
    bottomContentPadding: Dp = 16.dp,
    onSetDockHidden: (Boolean) -> Unit = {},
    onQuickPromptClick: (String) -> Unit,
    onRegenerateMessage: (String) -> Unit,
    onContinueTurn: () -> Unit = {},
    onEditUserMessage: (String) -> Unit,
    onToggleWriteInlineExpand: (String) -> Unit,
    onOpenFullReviewEdit: (String) -> Unit,
    onAcceptWriteGate: (String) -> Unit,
    onRejectWriteGate: (String) -> Unit,
    onExplainInLearnMode: (String) -> Unit,
    onOpenFileInWeave: (String) -> Unit = {},
    onDenyExecuteGate: (String) -> Unit,
    onAllowSessionExecuteGate: (String) -> Unit,
    onRunOnceExecuteGate: (String) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val lastMsg = messages.lastOrNull()
    var isPinnedToBottom by remember { mutableStateOf(true) }
    var previousMessageCount by remember { mutableIntStateOf(messages.size) }
    var lastAutoScrollAtMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val totalItems = info.totalItemsCount
            val lastVisible = info.visibleItemsInfo.lastOrNull()
            val isAtBottom = when {
                totalItems == 0 -> true
                lastVisible == null -> true
                lastVisible.index >= totalItems - 1 -> {
                    val itemBottom = lastVisible.offset + lastVisible.size
                    val effectiveViewportEnd = info.viewportEndOffset - info.afterContentPadding
                    itemBottom <= effectiveViewportEnd + 72
                }
                else -> false
            }
            listState.isScrollInProgress to isAtBottom
        }.collect { (scrolling, atBottom) ->
            if (atBottom) {
                isPinnedToBottom = true
            } else if (scrolling) {
                isPinnedToBottom = false
            }
        }
    }

    val bottomAnchorIndex = messages.size + if (isStreaming) 1 else 0
    LaunchedEffect(
        messages.size,
        lastMsg?.text?.length,
        lastMsg?.thoughtText?.length,
        lastMsg?.traceSteps?.size,
        isStreaming
    ) {
        if (messages.isEmpty()) {
            previousMessageCount = 0
            return@LaunchedEffect
        }
        val messageAdded = messages.size > previousMessageCount
        val lastIsUser = messages.lastOrNull()?.role == CoreMessageRole.USER
        previousMessageCount = messages.size
        if (messageAdded && lastIsUser) {
            isPinnedToBottom = true
        }
        if (isPinnedToBottom && !listState.isScrollInProgress) {
            val targetIndex = bottomAnchorIndex.coerceAtLeast(0)
            if (messageAdded) {
                lastAutoScrollAtMs = System.currentTimeMillis()
                listState.animateScrollToItem(targetIndex)
            } else {
                val now = System.currentTimeMillis()
                val elapsed = now - lastAutoScrollAtMs
                if (elapsed < 90L) {
                    delay(90L - elapsed)
                }
                if (isPinnedToBottom && !listState.isScrollInProgress) {
                    lastAutoScrollAtMs = System.currentTimeMillis()
                    listState.scrollToItem(targetIndex)
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag("core_chat_list"),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 20.dp,
                bottom = bottomContentPadding
            ),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            itemsIndexed(messages, key = { _, it -> it.id }) { index, message ->
                when (message.role) {
                    CoreMessageRole.USER -> UserMessageBubble(
                        message = message,
                        canEditAndResend = !isStreaming,
                        onEditAndResend = { onEditUserMessage(message.id) }
                    )
                    CoreMessageRole.ASSISTANT -> {
                        val hasPreviousUserPrompt = remember(messages, index) {
                            messages.take(index).any { it.role == CoreMessageRole.USER && it.text.isNotBlank() }
                        }
                        val isLastMessage = index == messages.lastIndex
                        AssistantMessageBlock(
                            message = message,
                            showThinking = showThinking,
                            canTriggerFollowUp = !isStreaming,
                            canRegenerate = hasPreviousUserPrompt,
                            showContinueAction = isLastMessage && !isStreaming && message.hasReachedMaxToolTurns,
                            onRegenerate = { onRegenerateMessage(message.id) },
                            onContinueTurn = onContinueTurn,
                            onQuizMe = {
                                onQuickPromptClick(
                                    "Give me a 1-question interactive ```quiz``` check on the topic above."
                                )
                            },
                            onToggleWriteInlineExpand = onToggleWriteInlineExpand,
                            onOpenFullReviewEdit = onOpenFullReviewEdit,
                            onAcceptWriteGate = onAcceptWriteGate,
                            onRejectWriteGate = onRejectWriteGate,
                            onExplainInLearnMode = onExplainInLearnMode,
                            onOpenFileInWeave = onOpenFileInWeave,
                            onExplainPath = { path ->
                                onQuickPromptClick("Explain the recent changes made to `$path`.")
                            },
                            onDenyExecuteGate = onDenyExecuteGate,
                            onAllowSessionExecuteGate = onAllowSessionExecuteGate,
                            onRunOnceExecuteGate = onRunOnceExecuteGate
                        )
                    }
                }
            }
            if (isStreaming) {
                item(key = "streaming_footer") {
                    StreamingStatusRow()
                }
            }
            item(key = "core_chat_bottom_anchor") {
                Spacer(modifier = Modifier.height(1.dp))
            }
        }

        // Subtle floating Jump-to-Bottom button centered right above the composer when scrolled up
        AnimatedVisibility(
            visible = !isPinnedToBottom && messages.isNotEmpty(),
            enter = fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.85f),
            exit = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.85f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = bottomContentPadding + 4.dp)
        ) {
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clickable(
                        role = Role.Button,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            isPinnedToBottom = true
                            scope.launch {
                                listState.animateScrollToItem(bottomAnchorIndex.coerceAtLeast(0))
                            }
                        }
                    )
                    .testTag("core_jump_to_bottom_button"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .shadow(elevation = 4.dp, shape = CircleShape, clip = false)
                        .clip(CircleShape)
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.hairline, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowDownward,
                        contentDescription = stringResource(R.string.core_jump_to_bottom_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserMessageBubble(
    message: CoreMessage,
    canEditAndResend: Boolean,
    onEditAndResend: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    var isMenuExpanded by remember(message.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End
    ) {
        Box {
            Column(
                modifier = Modifier
                    .widthIn(max = 316.dp)
                    .clip(colors.cardShape)
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, colors.cardShape)
                    .combinedClickable(
                        onClick = {},
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            isMenuExpanded = true
                        }
                    )
                    .padding(horizontal = 15.dp, vertical = 12.dp)
                    .testTag("core_user_bubble_${message.id}")
            ) {
                if (message.attachedContexts.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = 8.dp)
                    ) {
                        message.attachedContexts.forEach { tag ->
                            Text(
                                text = tag,
                                style = TextStyle(
                                    fontFamily = RobotoMonoFontFamily,
                                    fontSize = 11.sp,
                                    color = colors.codeBlue
                                ),
                                maxLines = 1,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.canvas)
                                    .border(1.dp, colors.hairline, RoundedCornerShape(6.dp))
                                    .padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 16.sp,
                        lineHeight = 25.sp
                    ),
                    color = colors.textPrimary
                )
            }

            DropdownMenu(
                expanded = isMenuExpanded,
                onDismissRequest = { isMenuExpanded = false },
                containerColor = colors.surface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, colors.hairline),
                modifier = Modifier.testTag("core_user_bubble_menu_${message.id}")
            ) {
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(17.dp)
                            )
                            Text(
                                text = stringResource(R.string.core_user_msg_copy),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary
                            )
                        }
                    },
                    onClick = {
                        isMenuExpanded = false
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        clipboard.setText(AnnotatedString(message.text))
                    },
                    modifier = Modifier.testTag("core_user_msg_copy_${message.id}")
                )

                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = null,
                                tint = if (canEditAndResend) colors.textSecondary else colors.textDim,
                                modifier = Modifier.size(17.dp)
                            )
                            Text(
                                text = stringResource(R.string.core_user_msg_edit_resend),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (canEditAndResend) colors.textPrimary else colors.textDim
                            )
                        }
                    },
                    enabled = canEditAndResend,
                    onClick = {
                        isMenuExpanded = false
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onEditAndResend()
                    },
                    modifier = Modifier.testTag("core_user_msg_edit_${message.id}")
                )
            }
        }
    }
}

@Composable
private fun AssistantMessageBlock(
    message: CoreMessage,
    showThinking: Boolean,
    canTriggerFollowUp: Boolean,
    canRegenerate: Boolean,
    showContinueAction: Boolean = false,
    onRegenerate: () -> Unit,
    onContinueTurn: () -> Unit = {},
    onQuizMe: () -> Unit,
    onToggleWriteInlineExpand: (String) -> Unit,
    onOpenFullReviewEdit: (String) -> Unit,
    onAcceptWriteGate: (String) -> Unit,
    onRejectWriteGate: (String) -> Unit,
    onExplainInLearnMode: (String) -> Unit,
    onOpenFileInWeave: (String) -> Unit = {},
    onExplainPath: (String) -> Unit = {},
    onDenyExecuteGate: (String) -> Unit,
    onAllowSessionExecuteGate: (String) -> Unit,
    onRunOnceExecuteGate: (String) -> Unit
) {
    val hasVisibleThought = showThinking && message.thoughtText.isNotBlank()
    val hasTraceSteps = message.traceSteps.isNotEmpty()
    val showWorkedTimer = (message.isStreaming && message.turnStartedAtMs > 0L) ||
        message.workedDurationMs >= 1_000L

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Live Thinking & Agent Activity Trace directly at the top when present (never faked)
        if (hasVisibleThought || hasTraceSteps || showWorkedTimer) {
            AgentTraceCard(
                messageId = message.id,
                thoughtText = if (hasVisibleThought) message.thoughtText else "",
                thinkingDurationMs = message.thinkingDurationMs,
                isThinking = hasVisibleThought && message.isThinking,
                isStreaming = message.isStreaming,
                workedDurationMs = message.workedDurationMs,
                turnStartedAtMs = message.turnStartedAtMs,
                traceSteps = message.traceSteps,
                attachedWriteApproval = message.writeApproval,
                onOpenFileInWeave = onOpenFileInWeave,
                onExplainInLearnMode = onExplainInLearnMode,
                onExplainPath = onExplainPath
            )
        }

        if (message.text.isNotBlank()) {
            val renderMarkdown = remember(message.text, message.isStreaming) {
                if (!message.isStreaming) {
                    CoreViewModel.finalizePartialMarkdown(
                        rawText = message.text,
                        appendMarker = null
                    )
                } else {
                    message.text
                }
            }
            SelectionContainer {
                CoreBlockList(rawMarkdown = renderMarkdown)
            }
        }

        if (showContinueAction) {
            val haptics = LocalHapticFeedback.current
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start
            ) {
                PrimaryPillButton(
                    text = stringResource(R.string.core_continue_turn_cta),
                    leadingIcon = Icons.Rounded.PlayArrow,
                    enabled = canTriggerFollowUp,
                    minHeight = 48.dp,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onContinueTurn()
                    },
                    testTag = "core_continue_turn_button"
                )
            }
        }

        // Compact single-line read pill (~32dp) — suppressed whenever traceSteps already shows activity
        if (message.traceSteps.isEmpty()) {
            message.readStatus?.let { readData ->
                ReadStatusCard(data = readData)
            }
        }

        // Explicit Write approval / applied diff card (stays attached, compact collapsed once applied)
        message.writeApproval?.let { writeData ->
            WriteApprovalCard(
                data = writeData,
                onToggleInlineExpand = { onToggleWriteInlineExpand(writeData.id) },
                onOpenFullReview = { onOpenFullReviewEdit(writeData.id) },
                onAccept = { onAcceptWriteGate(writeData.id) },
                onReject = { onRejectWriteGate(writeData.id) },
                onExplainInLearnMode = { onExplainInLearnMode(writeData.id) },
                onOpenInWeave = { onOpenFileInWeave(writeData.filePath) }
            )
        }

        // Explicit Execute approval gate card (Screen 08)
        message.executeApproval?.let { execData ->
            ExecuteApprovalCard(
                data = execData,
                onDeny = { onDenyExecuteGate(execData.id) },
                onAllowForSession = { onAllowSessionExecuteGate(execData.id) },
                onRunOnce = { onRunOnceExecuteGate(execData.id) }
            )
        }

        // Low-profile Message Action Row below every completed Core reply
        if (!message.isStreaming && message.text.isNotBlank()) {
            CoreMessageActionRow(
                messageId = message.id,
                rawMarkdown = message.text,
                canRegenerate = canRegenerate,
                canTriggerFollowUp = canTriggerFollowUp,
                onRegenerate = onRegenerate,
                onQuizMe = onQuizMe
            )
        }
    }
}

internal fun formatThinkingSeconds(durationMs: Long): String {
    val secs = ((durationMs.coerceAtLeast(0L) + 500L) / 1000L).coerceAtLeast(1L)
    return "${secs}s"
}

internal fun formatWorkedDuration(durationMs: Long): String {
    val totalSecs = ((durationMs.coerceAtLeast(0L) + 500L) / 1000L).coerceAtLeast(1L)
    if (totalSecs < 60L) {
        return "${totalSecs}s"
    }
    val mins = totalSecs / 60L
    val remSecs = totalSecs % 60L
    return "${mins}m ${remSecs}s"
}

private fun extractLiveThoughtHeadline(thoughtText: String): String {
    val lastLine = thoughtText
        .lineSequence()
        .map { it.trim() }
        .lastOrNull { it.isNotEmpty() }
        ?: return ""
    return lastLine
        .replace(Regex("^[-*#>]+\\s*"), "")
        .replace("**", "")
        .replace("__", "")
        .replace("`", "")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(72)
}

/**
 * AI-Studio-inspired live Thinking & grouped Agent Activity Trace card.
 * - Soft rounded shape (`18.dp` in OLED, `8.dp` in Paper).
 * - Smooth collapsible Thinking accordion with live animated headline while streaming
 *   and auto-collapse when reasoning finishes.
 * - Cleanly separates Memory pills, Read/Run activity timeline (collapsible summary pill),
 *   Edited/Created files (smoothly animated inline diff preview + Open in Weave / Explain),
 *   and Deleted files (crimson trash icon + red-tinted filename badge).
 */
@Composable
private fun AgentTraceCard(
    messageId: String,
    thoughtText: String,
    thinkingDurationMs: Long,
    isThinking: Boolean,
    isStreaming: Boolean = false,
    workedDurationMs: Long = 0L,
    turnStartedAtMs: Long = 0L,
    traceSteps: List<AgentTraceStep>,
    attachedWriteApproval: WriteApprovalData? = null,
    onOpenFileInWeave: (String) -> Unit = {},
    onExplainInLearnMode: (String) -> Unit = {},
    onExplainPath: (String) -> Unit = {}
) {
    val colors = LocalCodeveanColors.current
    val shape = corePlushCardShape(colors)
    val hasThought = thoughtText.isNotBlank()
    var isExpanded by rememberSaveable(messageId) { mutableStateOf(false) }
    var wasThinking by rememberSaveable(messageId) { mutableStateOf(isThinking) }
    var isActivityExpanded by rememberSaveable("${messageId}_activity") { mutableStateOf(false) }

    var liveWorkedMs by remember(messageId, workedDurationMs, turnStartedAtMs) {
        mutableLongStateOf(
            if (isStreaming && turnStartedAtMs > 0L) {
                (System.currentTimeMillis() - turnStartedAtMs).coerceAtLeast(0L)
            } else {
                workedDurationMs
            }
        )
    }
    LaunchedEffect(isStreaming, turnStartedAtMs, workedDurationMs) {
        if (isStreaming) {
            val baseStart = if (turnStartedAtMs > 0L) turnStartedAtMs else System.currentTimeMillis()
            while (true) {
                liveWorkedMs = (System.currentTimeMillis() - baseStart).coerceAtLeast(0L)
                delay(500L)
            }
        } else {
            liveWorkedMs = workedDurationMs
        }
    }
    val workedLabel = when {
        isStreaming && liveWorkedMs >= 1_000L ->
            stringResource(R.string.core_working_live_label, formatWorkedDuration(liveWorkedMs))
        isStreaming && turnStartedAtMs > 0L ->
            stringResource(R.string.core_working_initial_label)
        workedDurationMs >= 1_000L ->
            stringResource(R.string.core_worked_for_label, formatWorkedDuration(workedDurationMs))
        else -> null
    }

    // Auto-collapse smoothly only when reasoning transitions from active -> finished
    LaunchedEffect(isThinking) {
        if (wasThinking && !isThinking) {
            isExpanded = false
        }
        wasThinking = isThinking
    }

    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "trace_chevron_rotation"
    )
    val activityChevronRotation by animateFloatAsState(
        targetValue = if (isActivityExpanded) 180f else 0f,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "trace_activity_chevron_rotation"
    )

    val memorySteps = remember(traceSteps) {
        traceSteps.filterIsInstance<AgentTraceStep.MemoryUpdated>()
    }
    val deletedSteps = remember(traceSteps) {
        traceSteps.filterIsInstance<AgentTraceStep.FileOperation>().filter { isDeletedFileOperation(it) }
    }
    val editedFileSteps = remember(traceSteps) {
        traceSteps.filterIsInstance<AgentTraceStep.ProposedEdit>()
    }
    val createdOrRenamedOps = remember(traceSteps) {
        traceSteps.filterIsInstance<AgentTraceStep.FileOperation>().filter { isCreatedOrRenamedFileOperation(it) }
    }
    val activitySteps = remember(traceSteps) {
        traceSteps.filter { step ->
            when (step) {
                is AgentTraceStep.ReadFile,
                is AgentTraceStep.ListFiles,
                is AgentTraceStep.SearchedFiles,
                is AgentTraceStep.ExecutedCommand -> true
                is AgentTraceStep.FileOperation ->
                    !isDeletedFileOperation(step) && !isCreatedOrRenamedFileOperation(step)
                is AgentTraceStep.ProposedEdit,
                is AgentTraceStep.MemoryUpdated -> false
            }
        }
    }

    val hasAnyChangesSection = editedFileSteps.isNotEmpty() || createdOrRenamedOps.isNotEmpty()
    val hasDeletedSection = deletedSteps.isNotEmpty()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .animateContentSize(animationSpec = codeveanQuickSpring())
            .testTag("agent_trace_card_$messageId")
    ) {
        var needsTopDivider = false

        if (!hasThought && workedLabel != null) {
            needsTopDivider = true
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp)
                    .testTag("agent_trace_worked_header_$messageId"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(if (isStreaming) colors.redDot else colors.textMuted)
                )
                Text(
                    text = workedLabel,
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (hasThought) {
            needsTopDivider = true
            val formattedDuration = formatThinkingSeconds(thinkingDurationMs)
            val liveHeadline = remember(thoughtText, isThinking) {
                if (isThinking) extractLiveThoughtHeadline(thoughtText) else ""
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable(role = Role.Button) { isExpanded = !isExpanded }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("agent_trace_thought_header_$messageId"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isThinking) {
                    val pulseTransition = rememberInfiniteTransition(label = "thinking_dot_pulse")
                    val pulseAlpha by pulseTransition.animateFloat(
                        initialValue = 0.35f,
                        targetValue = 1f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 700, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "thinking_dot_alpha"
                    )
                    val pulseScale by pulseTransition.animateFloat(
                        initialValue = 0.85f,
                        targetValue = 1.45f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "thinking_halo_scale"
                    )
                    val pulseColor by pulseTransition.animateColor(
                        initialValue = colors.redDot,
                        targetValue = colors.codeBlue,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "thinking_dot_color"
                    )
                    Box(
                        modifier = Modifier.size(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size((10f * pulseScale).dp)
                                .alpha(pulseAlpha * 0.25f)
                                .clip(CircleShape)
                                .background(pulseColor)
                        )
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .alpha(pulseAlpha)
                                .clip(CircleShape)
                                .background(pulseColor)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier.size(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(colors.textMuted)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    AnimatedContent(
                        targetState = isThinking,
                        transitionSpec = {
                            fadeIn(tween(180)).togetherWith(fadeOut(tween(140)))
                        },
                        label = "thinking_header_state"
                    ) { thinkingNow ->
                        Text(
                            text = if (thinkingNow) {
                                stringResource(R.string.core_thinking_live_label, formattedDuration)
                            } else {
                                stringResource(R.string.core_thought_for_label, formattedDuration)
                            },
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = if (thinkingNow) colors.textPrimary else colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    AnimatedVisibility(
                        visible = isThinking && liveHeadline.isNotBlank(),
                        enter = expandVertically(tween(180)) + fadeIn(tween(160)),
                        exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
                    ) {
                        AnimatedContent(
                            targetState = liveHeadline,
                            transitionSpec = {
                                (slideInVertically(tween(180)) { it / 2 } + fadeIn(tween(180)))
                                    .togetherWith(slideOutVertically(tween(140)) { -it / 2 } + fadeOut(tween(120)))
                            },
                            label = "thinking_live_headline"
                        ) { headline ->
                            Text(
                                text = headline,
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Normal
                                ),
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (workedLabel != null) {
                    Text(
                        text = workedLabel,
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Normal
                        ),
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("agent_trace_worked_header_$messageId")
                    )
                }

                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.core_trace_expand_cd),
                    tint = colors.textMuted,
                    modifier = Modifier
                        .size(18.dp)
                        .rotate(chevronRotation)
                )
            }

            val livePreview = remember(thoughtText, isThinking) {
                if (!isThinking) {
                    ""
                } else {
                    thoughtText
                        .trim()
                        .lines()
                        .filter { it.isNotBlank() }
                        .takeLast(2)
                        .joinToString("\n")
                }
            }

            AnimatedVisibility(
                visible = isThinking && !isExpanded && livePreview.isNotBlank(),
                enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .padding(start = 18.dp, end = 14.dp, bottom = 12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(colors.redDot.copy(alpha = 0.45f))
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = livePreview,
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp
                        ),
                        color = colors.textMuted.copy(alpha = 0.82f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(tween(220)) + fadeIn(tween(200)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(150))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .padding(start = 18.dp, end = 14.dp, bottom = 12.dp)
                        .testTag("agent_trace_thought_body_$messageId")
                ) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(colors.hairlineStrong)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = thoughtText.trim(),
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        ),
                        color = colors.textMuted,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Group 1: Memory update pills (subtle, low-profile)
        if (memorySteps.isNotEmpty()) {
            if (needsTopDivider) HairlineDivider()
            needsTopDivider = true
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                memorySteps.forEach { step ->
                    AgentTraceStepRow(step = step)
                }
            }
        }

        // Group 2: Read / Run activity collapsible summary pill + animated timeline
        if (activitySteps.isNotEmpty()) {
            if (needsTopDivider) HairlineDivider()
            needsTopDivider = true
            val summaryText = remember(activitySteps) { buildActivitySummaryLabel(activitySteps) }
            val allActivitySucceeded = remember(activitySteps) {
                activitySteps.all { step ->
                    when (step) {
                        is AgentTraceStep.ExecutedCommand -> step.success
                        is AgentTraceStep.FileOperation -> step.success
                        else -> true
                    }
                }
            }
            val summaryStatusTint by animateColorAsState(
                targetValue = if (allActivitySucceeded) colors.success else colors.error,
                animationSpec = tween(durationMillis = 200),
                label = "trace_activity_status_tint"
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("agent_trace_steps_$messageId")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                        .clickable(role = Role.Button) {
                            isActivityExpanded = !isActivityExpanded
                        }
                        .padding(horizontal = 14.dp, vertical = 9.dp)
                        .testTag("agent_trace_activity_summary_$messageId"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(summaryStatusTint.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (allActivitySucceeded) Icons.Rounded.Check else Icons.Outlined.Close,
                            contentDescription = null,
                            tint = summaryStatusTint,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                    AnimatedContent(
                        targetState = summaryText,
                        transitionSpec = {
                            fadeIn(tween(160)).togetherWith(fadeOut(tween(120)))
                        },
                        modifier = Modifier.weight(1f),
                        label = "trace_activity_summary_text"
                    ) { label ->
                        Text(
                            text = label,
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(colors.chipShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, colors.chipShape)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "${activitySteps.size}",
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.textMuted,
                            maxLines = 1
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.core_trace_expand_cd),
                        tint = colors.textMuted,
                        modifier = Modifier
                            .size(17.dp)
                            .rotate(activityChevronRotation)
                    )
                }

                AnimatedVisibility(
                    visible = isActivityExpanded,
                    enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                    exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 18.dp, end = 14.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        activitySteps.forEach { step ->
                            AgentTraceStepRow(step = step)
                        }
                    }
                }
            }
        }

        // Group 3: Edited / Created files (tappable inline diff preview + Open in Weave / Explain)
        if (hasAnyChangesSection) {
            if (needsTopDivider) HairlineDivider()
            needsTopDivider = true
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("agent_trace_edits_$messageId")
            ) {
                editedFileSteps.forEachIndexed { idx, editStep ->
                    if (idx > 0) {
                        HairlineDivider(modifier = Modifier.padding(horizontal = 14.dp))
                    }
                    val matchingApproval = attachedWriteApproval?.takeIf { gate ->
                        (editStep.writeGateId != null && gate.id == editStep.writeGateId) ||
                            gate.filePath.equals(editStep.path, ignoreCase = true) ||
                            gate.fileName.equals(editStep.path.substringAfterLast('/'), ignoreCase = true)
                    }
                    TraceEditedFileRow(
                        messageId = messageId,
                        index = idx,
                        step = editStep,
                        fallbackWriteApproval = matchingApproval,
                        onOpenFileInWeave = onOpenFileInWeave,
                        onExplainInLearnMode = onExplainInLearnMode,
                        onExplainPath = onExplainPath
                    )
                }
                createdOrRenamedOps.forEachIndexed { idx, op ->
                    if (editedFileSteps.isNotEmpty() || idx > 0) {
                        HairlineDivider(modifier = Modifier.padding(horizontal = 14.dp))
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 42.dp)
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Description,
                            contentDescription = null,
                            tint = if (op.success) colors.success else colors.error,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = op.actionLabel,
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.textSecondary,
                            maxLines = 1
                        )
                        Text(
                            text = op.path,
                            style = TextStyle(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = 12.5.sp,
                                fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
                            ),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Group 4: Deleted files (distinct crimson trash icon + red-tinted filename badge)
        if (hasDeletedSection) {
            if (needsTopDivider) HairlineDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("agent_trace_deletions_$messageId")
            ) {
                deletedSteps.forEachIndexed { idx, deletedOp ->
                    if (idx > 0) {
                        HairlineDivider(modifier = Modifier.padding(horizontal = 14.dp))
                    }
                    TraceDeletedFileRow(step = deletedOp)
                }
            }
        }
    }
}

private fun isDeletedFileOperation(op: AgentTraceStep.FileOperation): Boolean {
    val label = op.actionLabel.trim()
    return label.equals("Deleted", ignoreCase = true) ||
        (label.startsWith("Deleted ", ignoreCase = true) && !label.contains("issue", ignoreCase = true))
}

private fun isCreatedOrRenamedFileOperation(op: AgentTraceStep.FileOperation): Boolean {
    val label = op.actionLabel.trim()
    return label.equals("Created folder", ignoreCase = true) ||
        label.equals("Renamed", ignoreCase = true) ||
        label.equals("Workspace replace", ignoreCase = true)
}

private fun buildActivitySummaryLabel(steps: List<AgentTraceStep>): String {
    var readCount = 0
    var listCount = 0
    var searchCount = 0
    var cmdCount = 0
    var otherCount = 0

    steps.forEach { step ->
        when (step) {
            is AgentTraceStep.ReadFile -> readCount++
            is AgentTraceStep.ListFiles -> listCount++
            is AgentTraceStep.SearchedFiles -> searchCount++
            is AgentTraceStep.ExecutedCommand -> cmdCount++
            is AgentTraceStep.FileOperation -> otherCount++
            else -> Unit
        }
    }

    val parts = mutableListOf<String>()
    val inspectTotal = readCount + listCount + searchCount
    if (inspectTotal > 0) {
        if (readCount > 0 || listCount > 0) {
            val fileUnit = if (inspectTotal == 1) "file" else "files"
            parts += "Inspected $inspectTotal $fileUnit"
        } else {
            val searchUnit = if (searchCount == 1) "search" else "searches"
            parts += "Ran $searchCount $searchUnit"
        }
    }
    if (cmdCount > 0) {
        val cmdUnit = if (cmdCount == 1) "command" else "commands"
        parts += "Ran $cmdCount $cmdUnit"
    }
    if (otherCount > 0 && parts.isEmpty()) {
        val stepUnit = if (otherCount == 1) "check" else "checks"
        parts += "Ran $otherCount $stepUnit"
    } else if (otherCount > 0) {
        val checkUnit = if (otherCount == 1) "check" else "checks"
        parts += "$otherCount $checkUnit"
    }
    return parts.joinToString(" · ").ifBlank { "Activity (${steps.size})" }
}

@Composable
private fun TraceEditedFileRow(
    messageId: String,
    index: Int,
    step: AgentTraceStep.ProposedEdit,
    fallbackWriteApproval: WriteApprovalData?,
    onOpenFileInWeave: (String) -> Unit,
    onExplainInLearnMode: (String) -> Unit,
    onExplainPath: (String) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val fileName = remember(step.path) { step.path.substringAfterLast('/') }
    val resolvedDiffLines = remember(step.unifiedLines, fallbackWriteApproval) {
        step.unifiedLines.ifEmpty { fallbackWriteApproval?.unifiedLines.orEmpty() }
    }
    val resolvedGateId = step.writeGateId ?: fallbackWriteApproval?.id
    var isExpanded by rememberSaveable("${messageId}_edit_${index}_${step.path}") {
        mutableStateOf(false)
    }
    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "trace_edit_chevron_rotation"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = codeveanQuickSpring())
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 44.dp)
                .clickable(role = Role.Button) { isExpanded = !isExpanded }
                .padding(horizontal = 14.dp, vertical = 9.dp)
                .testTag("agent_trace_edit_row_${messageId}_$index"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Description,
                    contentDescription = null,
                    tint = if (step.applied) colors.textSecondary else colors.error,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = fileName,
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (step.isCreated) {
                    val badgeShape = RoundedCornerShape(999.dp)
                    Text(
                        text = "Created",
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.success,
                        modifier = Modifier
                            .clip(badgeShape)
                            .background(colors.success.copy(alpha = 0.13f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (step.added > 0) {
                        Text(
                            text = "+${step.added}",
                            style = TextStyle(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
                            ),
                            color = colors.success,
                            maxLines = 1
                        )
                    }
                    if (step.removed > 0) {
                        Text(
                            text = "-${step.removed}",
                            style = TextStyle(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
                            ),
                            color = colors.error,
                            maxLines = 1
                        )
                    }
                }
            }
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(
                    if (isExpanded) R.string.core_diff_collapse_cd else R.string.core_diff_expand_cd
                ),
                tint = colors.textMuted,
                modifier = Modifier
                    .size(17.dp)
                    .rotate(chevronRotation)
            )
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HairlineDivider()
                if (resolvedDiffLines.isNotEmpty()) {
                    WriteDiffLinesView(
                        unifiedLines = resolvedDiffLines,
                        fileName = fileName,
                        maxHeight = 220.dp
                    )
                } else {
                    Text(
                        text = "Open in Weave to inspect ${step.path}",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.canvas.copy(alpha = 0.5f))
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
                HairlineDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    WriteFooterActionChip(
                        label = stringResource(R.string.core_action_explain_short),
                        leadingIcon = {
                            Icon(
                                imageVector = CodeveanIcons.CoreHex,
                                contentDescription = null,
                                tint = colors.redDot,
                                modifier = Modifier.size(13.dp)
                            )
                        },
                        onClick = {
                            if (resolvedGateId != null) {
                                onExplainInLearnMode(resolvedGateId)
                            } else {
                                onExplainPath(step.path)
                            }
                        },
                        testTag = "agent_trace_edit_explain_${messageId}_$index"
                    )
                    WriteFooterActionChip(
                        label = stringResource(R.string.core_action_open_in_weave),
                        onClick = { onOpenFileInWeave(step.path) },
                        testTag = "agent_trace_edit_open_${messageId}_$index"
                    )
                }
            }
        }
    }
}

@Composable
private fun TraceDeletedFileRow(step: AgentTraceStep.FileOperation) {
    val colors = LocalCodeveanColors.current
    val badgeShape = RoundedCornerShape(8.dp)
    val fileName = remember(step.path) { step.path.substringAfterLast('/') }
    val mutedCrimson = colors.error.copy(alpha = 0.88f)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 42.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("agent_trace_deleted_${fileName}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.DeleteOutline,
            contentDescription = null,
            tint = mutedCrimson,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = "Deleted",
            style = TextStyle(
                fontFamily = InterFontFamily,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium
            ),
            color = mutedCrimson,
            maxLines = 1
        )
        Box(
            modifier = Modifier
                .clip(badgeShape)
                .background(DIFF_REMOVED_ROW_BG)
                .border(1.dp, colors.error.copy(alpha = 0.28f), badgeShape)
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(
                text = fileName,
                style = TextStyle(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
                ),
                color = mutedCrimson,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AgentTraceStepRow(step: AgentTraceStep) {
    val colors = LocalCodeveanColors.current
    if (step is AgentTraceStep.MemoryUpdated) {
        val pillShape = RoundedCornerShape(999.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("agent_trace_memory_pill"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(pillShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, pillShape)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(if (step.success) colors.redDot else colors.textDim)
                )
                Text(
                    text = step.actionLabel,
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textSecondary,
                    maxLines = 1
                )
            }
            if (step.summary.isNotBlank()) {
                Text(
                    text = step.summary,
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp
                    ),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        return
    }

    val verb: String
    val detail: String
    val succeeded: Boolean

    when (step) {
        is AgentTraceStep.ReadFile -> {
            verb = "Read"
            detail = "${step.path} (${step.lineCount}L)"
            succeeded = true
        }
        is AgentTraceStep.ListFiles -> {
            verb = "Listed"
            detail = "${step.path} (${step.count})"
            succeeded = true
        }
        is AgentTraceStep.ProposedEdit -> {
            verb = "Edited"
            detail = "${step.path} (+${step.added} / -${step.removed})"
            succeeded = step.applied
        }
        is AgentTraceStep.ExecutedCommand -> {
            verb = "Ran"
            detail = step.cmd
            succeeded = step.success
        }
        is AgentTraceStep.SearchedFiles -> {
            verb = "Searched"
            detail = "\"${step.query}\" (${step.matchCount} matches)"
            succeeded = true
        }
        is AgentTraceStep.FileOperation -> {
            verb = step.actionLabel
            detail = step.path
            succeeded = step.success
        }
        is AgentTraceStep.MemoryUpdated -> {
            verb = step.actionLabel
            detail = step.summary
            succeeded = step.success
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background((if (succeeded) colors.success else colors.error).copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (succeeded) Icons.Rounded.Check else Icons.Outlined.Close,
                contentDescription = null,
                tint = if (succeeded) colors.success else colors.error,
                modifier = Modifier.size(11.dp)
            )
        }
        Text(
            text = verb,
            style = TextStyle(
                fontFamily = RobotoMonoFontFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
            ),
            color = colors.textPrimary,
            maxLines = 1
        )
        Text(
            text = detail,
            style = TextStyle(
                fontFamily = RobotoMonoFontFamily,
                fontSize = 12.sp,
                fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
            ),
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun CoreMessageActionRow(
    messageId: String,
    rawMarkdown: String,
    canRegenerate: Boolean,
    canTriggerFollowUp: Boolean,
    onRegenerate: () -> Unit,
    onQuizMe: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    var copied by remember(messageId) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("core_msg_action_row_$messageId"),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MessageActionChip(
            icon = if (copied) Icons.Rounded.Check else Icons.Outlined.ContentCopy,
            label = if (copied) "Copied" else "Copy",
            tint = if (copied) colors.success else colors.textMuted,
            enabled = true,
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                clipboard.setText(AnnotatedString(stripColorTokens(rawMarkdown)))
                copied = true
            },
            testTag = "core_msg_copy_$messageId"
        )

        if (canRegenerate) {
            MessageActionChip(
                icon = Icons.Rounded.Refresh,
                label = "Regenerate",
                tint = if (canTriggerFollowUp) colors.textMuted else colors.textMuted.copy(alpha = 0.45f),
                enabled = canTriggerFollowUp,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onRegenerate()
                },
                testTag = "core_msg_regenerate_$messageId"
            )
        }

        MessageActionChip(
            icon = Icons.Outlined.Quiz,
            label = "Quiz me",
            tint = if (canTriggerFollowUp) colors.textMuted else colors.textMuted.copy(alpha = 0.45f),
            enabled = canTriggerFollowUp,
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onQuizMe()
            },
            testTag = "core_msg_quiz_$messageId"
        )
    }
}

@Composable
private fun MessageActionChip(
    icon: ImageVector,
    label: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = label,
            style = TextStyle(
                fontFamily = InterFontFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            ),
            color = tint,
            maxLines = 1
        )
    }
}

/**
 * Compact single-line read pill (~32dp) inspired by Cursor / Claude Code.
 */
@Composable
private fun ReadStatusCard(data: ReadStatusCardData) {
    val colors = LocalCodeveanColors.current
    val pillShape = RoundedCornerShape(10.dp)
    val paths = remember(data.inspectedPaths) {
        data.inspectedPaths
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }
    val (verb, targetLabel) = remember(paths) {
        when {
            paths.isEmpty() -> "Read" to "workspace"
            paths.size == 1 -> {
                val single = paths.first()
                if (single == "./" || single == "." || single.endsWith("/")) {
                    "Read" to single
                } else {
                    "Inspected" to single.substringAfterLast('/')
                }
            }
            else -> {
                val first = paths.first().let { raw ->
                    if (raw == "./" || raw == "." || raw.endsWith("/")) raw else raw.substringAfterLast('/')
                }
                "Inspected" to "$first +${paths.size - 1}"
            }
        }
    }

    Row(
        modifier = Modifier
            .defaultMinSize(minHeight = 32.dp)
            .clip(pillShape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, pillShape)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("core_read_status_pill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.Check,
            contentDescription = null,
            tint = colors.success,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = verb,
            style = TextStyle(
                fontFamily = InterFontFamily,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium
            ),
            color = colors.textMuted,
            maxLines = 1
        )
        Text(
            text = targetLabel,
            style = TextStyle(
                fontFamily = RobotoMonoFontFamily,
                fontSize = 12.sp,
                fontFeatureSettings = "liga 0, calt 0"
            ),
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private val CORE_STREAMING_STATUS_VERBS: List<String> = listOf(
    "Thinking…",
    "Pondering…",
    "Philosophizing…",
    "Working…",
    "Untangling logic…",
    "Weaving thoughts…",
    "Synthesizing…",
    "Architecting…",
    "Connecting dots…",
    "Distilling…",
    "Calibrating…",
    "Tracing paths…",
    "Ruminating…",
    "Drafting…",
    "Deconstructing…",
    "Reasoning…",
    "Composing…",
    "Inspecting…",
    "Mapping edges…",
    "Formulating…",
    "Refining…",
    "Polishing…",
    "Crunching…",
    "Deliberating…",
    "Brainstorming…",
    "Assembling…",
    "Sketching…",
    "Checking edge cases…"
)

/**
 * Reusable animated split-hexagon Core thinking indicator drawn directly on [Canvas]
 * using the exact 3 vector paths from [CodeveanIcons.CoreHex] (24x24 viewport).
 */
@Composable
fun AnimatedCoreHexIndicator(
    size: Dp = 18.dp,
    color: Color = LocalCodeveanColors.current.redDot,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "core_hex_thinking")
    val outerRotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2_400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "core_hex_outer_rotation"
    )
    val outerScale by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "core_hex_outer_scale"
    )
    val coreScale by infiniteTransition.animateFloat(
        initialValue = 0.82f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "core_hex_center_scale"
    )
    val coreAlpha by infiniteTransition.animateFloat(
        initialValue = 0.65f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "core_hex_center_alpha"
    )

    val upperLeftPath = remember { Path() }
    val lowerRightPath = remember { Path() }

    Canvas(
        modifier = modifier
            .size(size)
            .testTag("core_animated_hex_indicator")
    ) {
        val sx = this.size.width / 24f
        val sy = this.size.height / 24f
        val pivot = Offset(12f * sx, 12f * sy)

        upperLeftPath.reset()
        upperLeftPath.moveTo(12f * sx, 1.8f * sy)
        upperLeftPath.lineTo(3.2f * sx, 6.9f * sy)
        upperLeftPath.lineTo(3.2f * sx, 15.6f * sy)
        upperLeftPath.lineTo(5.2f * sx, 13.6f * sy)
        upperLeftPath.lineTo(5.2f * sx, 8.1f * sy)
        upperLeftPath.lineTo(12f * sx, 4.1f * sy)
        upperLeftPath.lineTo(16.9f * sx, 7.0f * sy)
        upperLeftPath.lineTo(18.9f * sx, 5.0f * sy)
        upperLeftPath.close()

        lowerRightPath.reset()
        lowerRightPath.moveTo(20.8f * sx, 8.4f * sy)
        lowerRightPath.lineTo(18.8f * sx, 10.4f * sy)
        lowerRightPath.lineTo(18.8f * sx, 15.9f * sy)
        lowerRightPath.lineTo(12f * sx, 19.9f * sy)
        lowerRightPath.lineTo(7.1f * sx, 17.0f * sy)
        lowerRightPath.lineTo(5.1f * sx, 19.0f * sy)
        lowerRightPath.lineTo(12f * sx, 22.2f * sy)
        lowerRightPath.lineTo(20.8f * sx, 17.1f * sy)
        lowerRightPath.close()

        withTransform({
            rotate(degrees = outerRotation, pivot = pivot)
            scale(scaleX = outerScale, scaleY = outerScale, pivot = pivot)
        }) {
            drawPath(path = upperLeftPath, color = color)
            drawPath(path = lowerRightPath, color = color)
        }

        val unitScale = minOf(sx, sy)
        drawCircle(
            color = color.copy(alpha = coreAlpha),
            radius = 3.2f * unitScale * coreScale,
            center = pivot
        )
    }
}

@Composable
private fun StreamingStatusRow() {
    val colors = LocalCodeveanColors.current
    val shuffledVerbs = remember { CORE_STREAMING_STATUS_VERBS.shuffled() }
    var verbIndex by remember(shuffledVerbs) { mutableIntStateOf(0) }

    LaunchedEffect(shuffledVerbs) {
        while (true) {
            delay(2_200L)
            verbIndex = (verbIndex + 1) % shuffledVerbs.size
        }
    }

    Row(
        modifier = Modifier
            .padding(vertical = 2.dp)
            .testTag("core_streaming_status_row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        AnimatedCoreHexIndicator(
            size = 18.dp,
            color = colors.redDot
        )
        AnimatedContent(
            targetState = shuffledVerbs[verbIndex],
            transitionSpec = {
                (fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                    slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it / 4 })
                    .togetherWith(
                        fadeOut(tween(200, easing = FastOutSlowInEasing)) +
                            slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { -it / 4 }
                    )
            },
            label = "core_streaming_status_verb"
        ) { statusVerb ->
            Text(
                text = statusVerb,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = colors.textMuted,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun EditingMessageBanner(
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val shape = if (colors.isPaperTheme) RoundedCornerShape(6.dp) else RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .padding(horizontal = 12.dp, vertical = 7.dp)
            .testTag("core_editing_message_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RedDotIndicator(size = 6.dp)
            Text(
                text = stringResource(R.string.core_editing_message_banner),
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary
            )
        }
        Text(
            text = stringResource(R.string.core_editing_message_cancel),
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClick = onCancel)
                .padding(horizontal = 6.dp, vertical = 2.dp)
                .testTag("core_editing_message_cancel_button")
        )
    }
}

@Composable
private fun CoreActivePlanCard(
    steps: List<CorePlanStep>,
    isStreaming: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val shape = if (colors.isPaperTheme) RoundedCornerShape(6.dp) else RoundedCornerShape(14.dp)
    val completedCount = steps.count { it.status == PlanStepStatus.COMPLETED }
    val allCompleted = steps.isNotEmpty() && completedCount == steps.size
    val hasInProgress = steps.any { it.status == PlanStepStatus.IN_PROGRESS }
    val activeStep = steps.firstOrNull { it.status == PlanStepStatus.IN_PROGRESS }
        ?: steps.firstOrNull { it.status == PlanStepStatus.PENDING }
        ?: steps.last()

    var isExpanded by rememberSaveable { mutableStateOf(false) }
    var previousAllCompleted by remember { mutableStateOf(allCompleted) }
    LaunchedEffect(allCompleted) {
        if (allCompleted && !previousAllCompleted) {
            isExpanded = false
        }
        previousAllCompleted = allCompleted
    }

    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "core_plan_chevron"
    )
    val targetProgress = (completedCount.toFloat() / steps.size.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 360f),
        label = "core_plan_progress_bar"
    )
    val progressAccentColor by animateColorAsState(
        targetValue = when {
            allCompleted -> colors.success
            hasInProgress -> colors.redDot
            else -> colors.textMuted
        },
        animationSpec = tween(durationMillis = 220),
        label = "core_plan_progress_color"
    )
    val completedCd = stringResource(R.string.core_plan_step_completed_cd)
    val inProgressCd = stringResource(R.string.core_plan_step_in_progress_cd)
    val pendingCd = stringResource(R.string.core_plan_step_pending_cd)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .animateContentSize(animationSpec = codeveanQuickSpring())
            .testTag("core_active_plan_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clickable(role = Role.Button) { isExpanded = !isExpanded }
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("core_plan_header"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AnimatedContent(
                targetState = when {
                    allCompleted -> 2
                    hasInProgress && isStreaming -> 1
                    hasInProgress -> 3
                    else -> 0
                },
                transitionSpec = {
                    (fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.85f))
                        .togetherWith(fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.85f))
                },
                label = "core_plan_header_status"
            ) { stateCode ->
                Box(
                    modifier = Modifier.size(18.dp),
                    contentAlignment = Alignment.Center
                ) {
                    when (stateCode) {
                        2 -> {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = completedCd,
                                tint = colors.success,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        1 -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 1.8.dp,
                                color = colors.redDot,
                                trackColor = colors.redDot.copy(alpha = 0.22f)
                            )
                        }
                        3 -> {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(colors.redDot)
                                    .semantics { contentDescription = inProgressCd }
                            )
                        }
                        else -> {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .border(1.5.dp, colors.textMuted, CircleShape)
                                    .semantics { contentDescription = pendingCd }
                            )
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .clip(colors.chipShape)
                    .background(
                        if (allCompleted) colors.success.copy(alpha = 0.12f) else colors.surfaceElevated
                    )
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = stringResource(
                        R.string.core_plan_progress_format,
                        completedCount,
                        steps.size
                    ),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = if (allCompleted) colors.success else colors.textSecondary,
                    maxLines = 1
                )
            }

            AnimatedContent(
                targetState = activeStep.label,
                transitionSpec = {
                    (slideInVertically(tween(180)) { it / 2 } + fadeIn(tween(180)))
                        .togetherWith(slideOutVertically(tween(140)) { -it / 2 } + fadeOut(tween(120)))
                },
                modifier = Modifier.weight(1f),
                label = "core_plan_active_step_label"
            ) { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = if (allCompleted) FontWeight.Normal else FontWeight.Medium
                    ),
                    color = if (allCompleted) colors.textSecondary else colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(R.string.core_plan_toggle_cd),
                tint = colors.textSecondary,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(chevronRotation)
            )
        }

        // Slim animated checkpoint progress bar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(bottom = 8.dp)
                .height(3.dp)
                .clip(CircleShape)
                .background(colors.hairline)
        ) {
            if (animatedProgress > 0f || (hasInProgress && isStreaming)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(
                            if (animatedProgress > 0f) animatedProgress.coerceIn(0.04f, 1f) else 0.08f
                        )
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(progressAccentColor)
                )
            }
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter = expandVertically(tween(220)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HairlineDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 196.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    steps.forEach { step ->
                        val rowBg by animateColorAsState(
                            targetValue = if (step.status == PlanStepStatus.IN_PROGRESS) {
                                colors.surfaceElevated.copy(alpha = 0.72f)
                            } else {
                                Color.Transparent
                            },
                            animationSpec = tween(durationMillis = 200),
                            label = "core_plan_step_bg_${step.id}"
                        )
                        val rowTextColor by animateColorAsState(
                            targetValue = when (step.status) {
                                PlanStepStatus.IN_PROGRESS -> colors.textPrimary
                                PlanStepStatus.COMPLETED -> colors.textSecondary
                                PlanStepStatus.PENDING -> colors.textMuted
                            },
                            animationSpec = tween(durationMillis = 200),
                            label = "core_plan_step_text_${step.id}"
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(rowBg)
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                .testTag("core_plan_step_${step.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            AnimatedContent(
                                targetState = step.status,
                                transitionSpec = {
                                    (fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.8f))
                                        .togetherWith(fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.8f))
                                },
                                label = "core_plan_step_icon_${step.id}"
                            ) { status ->
                                Box(
                                    modifier = Modifier.size(16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    when (status) {
                                        PlanStepStatus.COMPLETED -> {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = completedCd,
                                                tint = colors.success,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                        PlanStepStatus.IN_PROGRESS -> {
                                            if (isStreaming) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(12.dp),
                                                    strokeWidth = 1.6.dp,
                                                    color = colors.redDot,
                                                    trackColor = colors.redDot.copy(alpha = 0.22f)
                                                )
                                            } else {
                                                Box(
                                                    modifier = Modifier
                                                        .size(8.dp)
                                                        .clip(CircleShape)
                                                        .background(colors.redDot)
                                                        .semantics { contentDescription = inProgressCd }
                                                )
                                            }
                                        }
                                        PlanStepStatus.PENDING -> {
                                            Box(
                                                modifier = Modifier
                                                    .size(10.dp)
                                                    .border(1.5.dp, colors.textMuted, CircleShape)
                                                    .semantics { contentDescription = pendingCd }
                                            )
                                        }
                                    }
                                }
                            }

                            Text(
                                text = step.label,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontWeight = if (step.status == PlanStepStatus.IN_PROGRESS) {
                                        FontWeight.Medium
                                    } else {
                                        FontWeight.Normal
                                    }
                                ),
                                color = rowTextColor,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class ActiveQuotaDisplay(
    val providerTitle: String,
    val planBadge: String?,
    val remainingFraction: Float,
    val percentRemaining: Int,
    val detailLine: String,
    val resetLabel: String?,
    val isUnlimited: Boolean
)

private fun resolveActiveQuotaDisplay(
    selectedProvider: AiProvider?,
    copilotUsage: CopilotUsageReport?,
    cloudQuota: CodeveanCloudQuota?
): ActiveQuotaDisplay? = when (selectedProvider) {
    AiProvider.GITHUB_COPILOT -> {
        val report = copilotUsage ?: return null
        val snapshot = report.premiumInteractions ?: report.chat ?: return null
        val planBadge = report.plan.trim()
            .takeIf { it.isNotEmpty() }
            ?.replace('_', ' ')
            ?.uppercase(Locale.US)
        val resetLabel = formatCopilotResetDate(report.resetDate)?.let { "Resets $it" }
        if (snapshot.unlimited) {
            ActiveQuotaDisplay(
                providerTitle = "GitHub Copilot",
                planBadge = planBadge,
                remainingFraction = 1f,
                percentRemaining = 100,
                detailLine = "Unlimited quota",
                resetLabel = resetLabel,
                isUnlimited = true
            )
        } else {
            val remainingFrac = snapshot.remainingFraction.coerceIn(0f, 1f)
            val pctRemaining = (remainingFrac * 100f).toInt().coerceIn(0, 100)
            val detail = if (snapshot.entitlement > 0) {
                "${snapshot.remaining} / ${snapshot.entitlement} left"
            } else {
                "${snapshot.remaining} left"
            }
            ActiveQuotaDisplay(
                providerTitle = "GitHub Copilot",
                planBadge = planBadge,
                remainingFraction = remainingFrac,
                percentRemaining = pctRemaining,
                detailLine = detail,
                resetLabel = resetLabel,
                isUnlimited = false
            )
        }
    }
    AiProvider.CODEVEAN_CLOUD -> {
        val quota = cloudQuota ?: return null
        val remainingFrac = (1f - quota.effectiveUsageFraction).coerceIn(0f, 1f)
        val pctRemaining = (remainingFrac * 100f).toInt().coerceIn(0, 100)
        val detail = "${quota.remainingRequests}/${quota.requestLimit} req · " +
            "${formatCompactQuotaCount(quota.remainingTokens)} tok left"
        val resetLabel = SettingsRepository.formatQuotaResetCountdown(quota.resetAtEpochMs)
            .replaceFirstChar { it.uppercase() }
        ActiveQuotaDisplay(
            providerTitle = "Codevean Cloud",
            planBadge = null,
            remainingFraction = remainingFrac,
            percentRemaining = pctRemaining,
            detailLine = detail,
            resetLabel = resetLabel,
            isUnlimited = false
        )
    }
    else -> null
}

private fun formatCompactQuotaCount(count: Int): String = when {
    count >= 100_000 -> "${count / 1000}k"
    count >= 1_000 -> {
        if (count % 1000 == 0) "${count / 1000}k" else String.format(Locale.US, "%.1fk", count / 1000f)
    }
    else -> count.toString()
}

private val QUOTA_AMBER_CUE = Color(0xFFE5A00D)

/**
 * Two-row floating rounded composer card (24dp radius in Carbon OLED, 8dp in Paper):
 * - Top row: auto-growing 16.sp input field (up to 6 lines).
 * - Bottom row: + attach button, scrollable @context chips, live quota micro-pill,
 *   and Send/Stop morph button pinned on the right.
 */
@Composable
fun CoreComposerBar(
    input: String,
    selectedChips: Set<ComposerContextChip>,
    showExtraChips: Boolean,
    isStreaming: Boolean,
    onInputChanged: (String) -> Unit,
    onToggleExtraChips: () -> Unit,
    onToggleContextChip: (ComposerContextChip) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    hasAttachments: Boolean = false,
    effortLevel: AiEffortLevel = AiEffortLevel.STANDARD,
    onSelectEffortLevel: ((AiEffortLevel) -> Unit)? = null,
    selectedProvider: AiProvider? = null,
    copilotUsage: CopilotUsageReport? = null,
    cloudQuota: CodeveanCloudQuota? = null,
    isRefreshingQuota: Boolean = false,
    onRefreshQuota: () -> Unit = {}
) {
    val colors = LocalCodeveanColors.current
    val haptics = LocalHapticFeedback.current
    val shape = if (colors.isPaperTheme) RoundedCornerShape(8.dp) else RoundedCornerShape(24.dp)
    val actionBtnShape = if (colors.isPaperTheme) RoundedCornerShape(6.dp) else CircleShape
    val activeChips = if (showExtraChips) {
        ComposerContextChip.entries
    } else {
        ComposerContextChip.entries.filter { it in selectedChips }
    }
    val quotaDisplay = remember(selectedProvider, copilotUsage, cloudQuota) {
        resolveActiveQuotaDisplay(
            selectedProvider = selectedProvider,
            copilotUsage = copilotUsage,
            cloudQuota = cloudQuota
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .animateContentSize(animationSpec = codeveanQuickSpring())
    ) {
        // Row 1: Auto-growing 16.sp input field
        BasicTextField(
            value = input,
            onValueChange = onInputChanged,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                fontSize = 16.sp,
                lineHeight = 23.sp,
                color = colors.textPrimary
            ),
            cursorBrush = SolidColor(colors.redDot),
            maxLines = if (compact) 4 else 6,
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = if (compact) 11.dp else 14.dp,
                    bottom = if (compact) 6.dp else 8.dp
                )
                .testTag("core_composer_input"),
            decorationBox = { innerField ->
                Box {
                    if (input.isEmpty()) {
                        Text(
                            text = stringResource(R.string.core_composer_placeholder),
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 16.sp,
                                lineHeight = 23.sp
                            ),
                            color = colors.textMuted
                        )
                    }
                    innerField()
                }
            }
        )

        // Row 2: Attach (+), scrollable @context chips, and Send/Stop morph button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                IconButton(
                    onClick = onToggleExtraChips,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("core_composer_attach_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.core_attach_context_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(21.dp)
                    )
                }
                if (hasAttachments) {
                    RedDotIndicator(
                        size = 6.dp,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 6.dp, end = 6.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!compact) {
                    activeChips.forEach { chip ->
                        val active = chip in selectedChips
                        Text(
                            text = chip.tag,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = if (active) colors.accent else colors.textMuted,
                            modifier = Modifier
                                .clip(colors.chipShape)
                                .background(if (active) colors.accentSoft else colors.canvas)
                                .border(1.dp, if (active) colors.accent.copy(alpha = 0.35f) else colors.hairline, colors.chipShape)
                                .clickable(role = Role.Checkbox) { onToggleContextChip(chip) }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                                .testTag("core_chip_${chip.name.lowercase()}")
                        )
                    }
                }
            }

            if (quotaDisplay != null) {
                ComposerQuotaMicroPill(
                    quota = quotaDisplay,
                    isRefreshing = isRefreshingQuota,
                    onRefresh = onRefreshQuota
                )
            }

            val canSend = input.isNotBlank() || hasAttachments
            AnimatedContent(
                targetState = isStreaming,
                transitionSpec = {
                    (fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.85f))
                        .togetherWith(fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.85f))
                },
                label = "core_composer_send_stop_morph"
            ) { streamingNow ->
                if (streamingNow) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(actionBtnShape)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.redDot, actionBtnShape)
                            .clickable(role = Role.Button) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onStop()
                            }
                            .testTag("core_composer_stop_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = stringResource(R.string.core_stop_streaming_cd),
                            tint = colors.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(actionBtnShape)
                            .background(if (canSend) colors.primaryButtonBg else colors.surfaceElevated)
                            .clickable(
                                enabled = canSend,
                                role = Role.Button,
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSend()
                                }
                            )
                            .testTag("core_composer_send_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowUpward,
                            contentDescription = stringResource(R.string.core_send_message_cd),
                            tint = if (canSend) colors.primaryButtonContent else colors.textDim,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposerQuotaMicroPill(
    quota: ActiveQuotaDisplay,
    isRefreshing: Boolean,
    onRefresh: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val haptics = LocalHapticFeedback.current
    var isPopoverExpanded by remember { mutableStateOf(false) }

    val targetCueColor = when {
        quota.remainingFraction < 0.10f -> colors.redDot
        quota.remainingFraction <= 0.25f -> QUOTA_AMBER_CUE
        else -> colors.textMuted
    }
    val cueColor by animateColorAsState(
        targetValue = targetCueColor,
        animationSpec = tween(durationMillis = 220),
        label = "core_quota_cue_color"
    )
    val animatedRemaining by animateFloatAsState(
        targetValue = quota.remainingFraction.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
        label = "core_quota_ring_fraction"
    )
    val pillLabel = if (quota.isUnlimited) "∞" else "${quota.percentRemaining}%"
    val trackColor = colors.hairline

    Box(contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = 40.dp)
                .clip(colors.pillShape)
                .clickable(role = Role.Button) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    isPopoverExpanded = !isPopoverExpanded
                }
                .testTag("core_quota_micro_pill"),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .height(28.dp)
                    .clip(colors.pillShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, colors.pillShape)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Canvas(
                    modifier = Modifier
                        .size(12.dp)
                        .semantics {
                            contentDescription = "${quota.providerTitle} quota $pillLabel"
                        }
                ) {
                    val strokePx = 1.8.dp.toPx()
                    drawCircle(
                        color = trackColor,
                        style = Stroke(width = strokePx)
                    )
                    if (animatedRemaining > 0f) {
                        drawArc(
                            color = cueColor,
                            startAngle = -90f,
                            sweepAngle = 360f * animatedRemaining,
                            useCenter = false,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                    }
                }
                Text(
                    text = pillLabel,
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
                    ),
                    color = cueColor,
                    maxLines = 1
                )
            }
        }

        DropdownMenu(
            expanded = isPopoverExpanded,
            onDismissRequest = { isPopoverExpanded = false },
            offset = DpOffset(x = 0.dp, y = (-6).dp),
            containerColor = colors.surface,
            shape = if (colors.isPaperTheme) RoundedCornerShape(10.dp) else RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, colors.hairline),
            modifier = Modifier
                .widthIn(min = 252.dp, max = 304.dp)
                .testTag("core_quota_popover")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = quota.providerTitle,
                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (!quota.planBadge.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(colors.chipShape)
                                    .background(colors.canvas)
                                    .border(1.dp, colors.hairline, colors.chipShape)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = quota.planBadge,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = 0.4.sp
                                    ),
                                    color = colors.textSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (quota.isUnlimited) "Unlimited" else "${quota.percentRemaining}% left",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = if (quota.remainingFraction <= 0.25f) cueColor else colors.textPrimary,
                        maxLines = 1
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(colors.hairline)
                        .testTag("core_quota_popover_bar")
                ) {
                    if (animatedRemaining > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(animatedRemaining.coerceIn(0.03f, 1f))
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(cueColor)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = quota.detailLine,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                lineHeight = 14.sp
                            ),
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!quota.resetLabel.isNullOrBlank()) {
                            Text(
                                text = quota.resetLabel,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp
                                ),
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 32.dp)
                            .clip(colors.chipShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, colors.chipShape)
                            .clickable(
                                enabled = !isRefreshing,
                                role = Role.Button,
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onRefresh()
                                }
                            )
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                            .testTag("core_quota_refresh_button"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.5.dp,
                                color = colors.textSecondary
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                tint = colors.textSecondary,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Text(
                            text = "Refresh",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = InterFontFamily,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = 0.sp
                            ),
                            color = colors.textSecondary,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CheckpointsBottomSheet(
    checkpoints: List<WorkspaceCheckpointItem>,
    onRestoreCheckpoint: (String) -> Unit,
    onDeleteCheckpoint: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = colors.sheetTopShape,
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("checkpoints_bottom_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    RedDotIndicator(size = 7.dp)
                    Text(
                        text = stringResource(R.string.core_checkpoints_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = colors.textPrimary
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("checkpoints_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (checkpoints.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, RoundedCornerShape(12.dp))
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.History,
                            contentDescription = null,
                            tint = colors.textMuted,
                            modifier = Modifier.size(26.dp)
                        )
                        Text(
                            text = stringResource(R.string.core_checkpoints_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textMuted
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(checkpoints, key = { it.id }) { item ->
                        CheckpointRow(
                            item = item,
                            onRestore = { onRestoreCheckpoint(item.id) },
                            onDelete = { onDeleteCheckpoint(item.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CheckpointRow(
    item: WorkspaceCheckpointItem,
    onRestore: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val timeLabel = remember(item.createdAt) {
        CHECKPOINT_TIME_FORMATTER.format(
            Instant.ofEpochMilli(item.createdAt).atZone(ZoneId.systemDefault())
        )
    }
    val filesSummary = item.touchedFiles.joinToString(", ") { it.substringAfterLast('/') }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.canvas)
            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("checkpoint_row_${item.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.label,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "$filesSummary · $timeLabel",
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = RobotoMonoFontFamily,
                    fontSize = 11.5.sp
                ),
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = 36.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(colors.textPrimary)
                .clickable(role = Role.Button, onClick = onRestore)
                .padding(horizontal = 10.dp, vertical = 7.dp)
                .testTag("checkpoint_restore_${item.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Restore,
                contentDescription = stringResource(R.string.core_checkpoints_restore),
                tint = colors.canvas,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = stringResource(R.string.core_checkpoints_restore),
                style = MaterialTheme.typography.labelSmall,
                color = colors.canvas
            )
        }

        IconButton(
            onClick = onDelete,
            modifier = Modifier
                .size(40.dp)
                .testTag("checkpoint_delete_${item.id}")
        ) {
            Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = stringResource(R.string.core_checkpoints_delete_cd),
                tint = colors.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
