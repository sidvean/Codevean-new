package com.sidvean.codevean.feature.core

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColor
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Quiz
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import android.net.Uri
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointItem
import androidx.compose.ui.platform.LocalDensity
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalFloatingDockBottomPadding
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.codeveanQuickSpring
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    onUseGitHubModelsQuickSwitch: () -> Unit = {},
    onSaveCustomBaseUrl: (String) -> Unit,
    onSelectModel: (CoreModelOption) -> Unit,
    onRefreshModels: () -> Unit,
    onSelectPermissionMode: (CorePermissionMode) -> Unit,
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
    onRemoveAttachment: (String) -> Unit = {},
    onAttachmentStatus: (String) -> Unit = {},
    onOpenCheckpointsSheet: () -> Unit = {},
    onDismissCheckpointsSheet: () -> Unit = {},
    onRestoreCheckpoint: (String) -> Unit = {},
    onDeleteCheckpoint: (String) -> Unit = {},
    onNavigateToProjects: () -> Unit = {},
    isDockHidden: Boolean = false,
    onToggleDockVisibility: () -> Unit = {},
    onSetDockHidden: (Boolean) -> Unit = {},
    isTabActive: Boolean = true,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    BackHandler(enabled = isTabActive && drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerState.isOpen || drawerState.isAnimationRunning,
        scrimColor = colors.canvas.copy(alpha = 0.72f),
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
                modelPillLabel = uiState.modelPillLabel,
                checkpointCount = uiState.checkpoints.size,
                isDockHidden = isDockHidden,
                onNavigateToProjects = onNavigateToProjects,
                onOpenDrawer = { scope.launch { drawerState.open() } },
                onOpenModelSheet = onOpenModelSheet,
                onOpenCheckpointsSheet = onOpenCheckpointsSheet,
                onOpenSplitView = onOpenSplitView,
                onToggleDockVisibility = onToggleDockVisibility,
                onNewChatClick = onNewChatClick
            )
            HairlineDivider()

            val density = LocalDensity.current
            val isImeVisible = WindowInsets.ime.getBottom(density) > 0
            val dockBottomPadding = if (isImeVisible) 0.dp else LocalFloatingDockBottomPadding.current
            var composerOverlayHeightPx by remember { mutableIntStateOf(0) }
            val dynamicBottomClearance = if (composerOverlayHeightPx > 0) {
                with(density) { composerOverlayHeightPx.toDp() } + 12.dp
            } else {
                96.dp + dockBottomPadding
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
                        onQuickPromptClick = onQuickPromptClick,
                        bottomClearance = dynamicBottomClearance
                    )
                    is CoreScreenState.Error -> CoreErrorRecoveryState(
                        error = state,
                        onRetry = onRetryAfterError,
                        onCheckKey = onOpenModelSheet
                    )
                    is CoreScreenState.Content -> CoreConversationFeed(
                        messages = uiState.activeMessages,
                        isStreaming = uiState.isStreaming,
                        showThinking = uiState.showThinking,
                        bottomContentPadding = dynamicBottomClearance,
                        onSetDockHidden = onSetDockHidden,
                        onQuickPromptClick = onQuickPromptClick,
                        onToggleWriteInlineExpand = onToggleWriteInlineExpand,
                        onOpenFullReviewEdit = onOpenFullReviewEdit,
                        onAcceptWriteGate = onAcceptWriteGate,
                        onRejectWriteGate = onRejectWriteGate,
                        onExplainInLearnMode = onExplainInLearnMode,
                        onDenyExecuteGate = onDenyExecuteGate,
                        onAllowSessionExecuteGate = onAllowSessionExecuteGate,
                        onRunOnceExecuteGate = onRunOnceExecuteGate
                    )
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .onGloballyPositioned { composerOverlayHeightPx = it.size.height }
                        .padding(bottom = dockBottomPadding)
                ) {
                    if (uiState.showGitHubModelsQuickSwitchBanner) {
                        CoreGitHubModelsQuickSwitchBanner(
                            onClick = onUseGitHubModelsQuickSwitch,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }

                    uiState.inlineError?.let { inlineError ->
                        CoreInlineErrorBar(
                            error = inlineError,
                            onRetry = onRetryAfterError,
                            onCheckKey = onOpenModelSheet,
                            onDismiss = onDismissInlineError,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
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
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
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

    if (uiState.isModelSheetVisible) {
        ModelPermissionsSheet(
            uiState = uiState,
            onDismiss = onDismissModelSheet,
            onSelectProvider = onSelectProvider,
            onSaveCustomBaseUrl = onSaveCustomBaseUrl,
            onSelectModel = onSelectModel,
            onRefreshModels = onRefreshModels,
            onSelectPermissionMode = onSelectPermissionMode,
            onToggleShowThinking = onToggleShowThinking,
            onSaveLocalApiKey = onSaveLocalApiKey,
            onClearLocalApiKey = onClearLocalApiKey
        )
    }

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
private fun CoreGitHubModelsQuickSwitchBanner(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(1.dp, colors.redDot.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("core_github_models_quick_switch_banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        RedDotIndicator(size = 7.dp)
        Text(
            text = stringResource(R.string.core_github_models_quick_switch_banner),
            style = MaterialTheme.typography.labelLarge,
            color = colors.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.redDot,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun CoreInlineErrorBar(
    error: CoreInlineError,
    onRetry: () -> Unit,
    onCheckKey: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.surface)
            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PrimaryPillButton(
                text = stringResource(R.string.core_error_retry),
                onClick = onRetry,
                minHeight = 38.dp,
                modifier = Modifier.weight(1f),
                testTag = "core_inline_error_retry"
            )
            if (error.isKeyIssue) {
                SecondaryPillButton(
                    text = stringResource(R.string.core_error_check_key),
                    onClick = onCheckKey,
                    minHeight = 38.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "core_inline_error_check_key"
                )
            }
        }
    }
}

/**
 * 44dp Core header matching Screens 06 & 24:
 * Drawer icon | Model & permission pill | Split-view toggle | New chat (+)
 */
@Composable
private fun CoreTopBar(
    modelPillLabel: String,
    checkpointCount: Int,
    isDockHidden: Boolean,
    onNavigateToProjects: () -> Unit,
    onOpenDrawer: () -> Unit,
    onOpenModelSheet: () -> Unit,
    onOpenCheckpointsSheet: () -> Unit,
    onOpenSplitView: () -> Unit,
    onToggleDockVisibility: () -> Unit,
    onNewChatClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onNavigateToProjects,
            modifier = Modifier
                .size(40.dp)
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
                .size(40.dp)
                .testTag("core_open_drawer_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Sort,
                contentDescription = stringResource(R.string.core_open_history_cd),
                tint = colors.textPrimary,
                modifier = Modifier.size(21.dp)
            )
        }

        Spacer(modifier = Modifier.width(2.dp))

        Row(
            modifier = Modifier
                .weight(1f, fill = false)
                .height(36.dp)
                .clip(CircleShape)
                .background(colors.surface)
                .border(1.dp, colors.hairline, CircleShape)
                .clickable(role = Role.Button, onClick = onOpenModelSheet)
                .padding(horizontal = 12.dp)
                .testTag("core_model_pill_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = modelPillLabel,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(16.dp)
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        IconButton(
            onClick = onOpenCheckpointsSheet,
            modifier = Modifier
                .size(40.dp)
                .testTag("core_checkpoints_button")
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.History,
                    contentDescription = stringResource(R.string.core_checkpoints_cd),
                    tint = if (checkpointCount > 0) colors.textPrimary else colors.textMuted,
                    modifier = Modifier.size(19.dp)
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
        }

        IconButton(
            onClick = onOpenSplitView,
            modifier = Modifier
                .size(40.dp)
                .testTag("core_split_view_button")
        ) {
            Icon(
                imageVector = Icons.Outlined.Splitscreen,
                contentDescription = stringResource(R.string.core_open_split_cd),
                tint = colors.textPrimary,
                modifier = Modifier.size(19.dp)
            )
        }

        IconButton(
            onClick = onToggleDockVisibility,
            modifier = Modifier
                .size(40.dp)
                .testTag("core_fullscreen_button")
        ) {
            Icon(
                imageVector = if (isDockHidden) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                contentDescription = stringResource(
                    if (isDockHidden) R.string.core_exit_fullscreen_cd else R.string.core_enter_fullscreen_cd
                ),
                tint = if (isDockHidden) colors.redDot else colors.textPrimary,
                modifier = Modifier.size(20.dp)
            )
        }

        IconButton(
            onClick = onNewChatClick,
            modifier = Modifier
                .size(40.dp)
                .testTag("core_new_chat_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = stringResource(R.string.core_new_chat_cd),
                tint = colors.textPrimary,
                modifier = Modifier.size(21.dp)
            )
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
    onQuickPromptClick: (String) -> Unit,
    bottomClearance: androidx.compose.ui.unit.Dp = 0.dp
) {
    val colors = LocalCodeveanColors.current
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
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = CodeveanIcons.CoreSparkle,
                    contentDescription = null,
                    tint = colors.redDot,
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = stringResource(R.string.core_empty_headline),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = stringResource(R.string.core_empty_subtitle, workspaceName),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(20.dp))

            // Primary prompt chip matching Screen 24
            SecondaryPillButton(
                text = stringResource(R.string.core_prompt_fix_diagnostic),
                onClick = { onQuickPromptClick("Fix the unresolved NoteList reference and check the debug build.") },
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
                    onClick = { onQuickPromptClick("Show architecture diagram, build metrics chart, and a quick quiz.") },
                    testTag = "core_empty_prompt_rich"
                )
                QuickHintChip(
                    label = stringResource(R.string.core_prompt_debug_build),
                    onClick = { onQuickPromptClick("Run the local debug Gradle build check.") },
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
            .clip(CircleShape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, CircleShape)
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
    onRetry: () -> Unit,
    onCheckKey: () -> Unit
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
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface)
                .border(1.dp, colors.hairline, RoundedCornerShape(12.dp))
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                PrimaryPillButton(
                    text = stringResource(R.string.core_error_retry),
                    onClick = onRetry,
                    minHeight = 44.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "core_error_retry_button"
                )
                SecondaryPillButton(
                    text = stringResource(R.string.core_error_check_key),
                    onClick = onCheckKey,
                    minHeight = 44.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "core_error_check_key_button"
                )
            }
        }
    }
}

@Composable
private fun CoreConversationFeed(
    messages: List<CoreMessage>,
    isStreaming: Boolean,
    showThinking: Boolean,
    bottomContentPadding: androidx.compose.ui.unit.Dp = 16.dp,
    onSetDockHidden: (Boolean) -> Unit = {},
    onQuickPromptClick: (String) -> Unit,
    onToggleWriteInlineExpand: (String) -> Unit,
    onOpenFullReviewEdit: (String) -> Unit,
    onAcceptWriteGate: (String) -> Unit,
    onRejectWriteGate: (String) -> Unit,
    onExplainInLearnMode: (String) -> Unit,
    onDenyExecuteGate: (String) -> Unit,
    onAllowSessionExecuteGate: (String) -> Unit,
    onRunOnceExecuteGate: (String) -> Unit
) {
    val listState = rememberLazyListState()
    val density = LocalDensity.current
    val hideThresholdPx = remember(density) { with(density) { 56.dp.toPx() } }
    val revealThresholdPx = remember(density) { with(density) { 36.dp.toPx() } }
    val scrollDockConnection = remember(hideThresholdPx, revealThresholdPx, onSetDockHidden) {
        object : NestedScrollConnection {
            private var accumulatedDeltaY = 0f

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                val dy = available.y
                if (dy < 0f) {
                    // User scrolling down through conversation -> hide floating dock after threshold
                    if (accumulatedDeltaY > 0f) accumulatedDeltaY = 0f
                    accumulatedDeltaY += dy
                    if (accumulatedDeltaY <= -hideThresholdPx &&
                        (listState.canScrollForward || listState.canScrollBackward)
                    ) {
                        onSetDockHidden(true)
                        accumulatedDeltaY = 0f
                    }
                } else if (dy > 0f) {
                    // User scrolling back up -> reveal floating dock
                    if (accumulatedDeltaY < 0f) accumulatedDeltaY = 0f
                    accumulatedDeltaY += dy
                    if (accumulatedDeltaY >= revealThresholdPx) {
                        onSetDockHidden(false)
                        accumulatedDeltaY = 0f
                    }
                }
                return Offset.Zero
            }
        }
    }
    val lastMsg = messages.lastOrNull()
    var isPinnedToBottom by remember { mutableStateOf(true) }
    var previousMessageCount by remember { mutableIntStateOf(messages.size) }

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
                    itemBottom <= info.viewportEndOffset + 72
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
        if (isPinnedToBottom) {
            val targetIndex = bottomAnchorIndex.coerceAtLeast(0)
            if (messageAdded) {
                listState.animateScrollToItem(targetIndex)
            } else {
                listState.scrollToItem(targetIndex)
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(scrollDockConnection)
            .testTag("core_chat_list"),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 16.dp,
            bottom = bottomContentPadding
        ),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        itemsIndexed(messages, key = { _, it -> it.id }) { index, message ->
            when (message.role) {
                CoreMessageRole.USER -> UserMessageBubble(message = message)
                CoreMessageRole.ASSISTANT -> {
                    val previousUserPrompt = remember(messages, index) {
                        messages.take(index).lastOrNull { it.role == CoreMessageRole.USER }?.text
                    }
                    AssistantMessageBlock(
                        message = message,
                        showThinking = showThinking,
                        canTriggerFollowUp = !isStreaming,
                        previousUserPrompt = previousUserPrompt,
                        onRegenerate = { prompt -> onQuickPromptClick(prompt) },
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
}

@Composable
private fun UserMessageBubble(message: CoreMessage) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 310.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surface)
                .border(1.dp, colors.hairline, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp)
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
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary
            )
        }
    }
}

@Composable
private fun AssistantMessageBlock(
    message: CoreMessage,
    showThinking: Boolean,
    canTriggerFollowUp: Boolean,
    previousUserPrompt: String?,
    onRegenerate: (String) -> Unit,
    onQuizMe: () -> Unit,
    onToggleWriteInlineExpand: (String) -> Unit,
    onOpenFullReviewEdit: (String) -> Unit,
    onAcceptWriteGate: (String) -> Unit,
    onRejectWriteGate: (String) -> Unit,
    onExplainInLearnMode: (String) -> Unit,
    onDenyExecuteGate: (String) -> Unit,
    onAllowSessionExecuteGate: (String) -> Unit,
    onRunOnceExecuteGate: (String) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val hasVisibleThought = showThinking && message.thoughtText.isNotBlank()
    val hasTraceSteps = message.traceSteps.isNotEmpty()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Core header row with surgical red sparkle
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = CodeveanIcons.CoreSparkle,
                contentDescription = null,
                tint = colors.redDot,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = stringResource(R.string.nav_core),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary
            )
        }

        // Live Thinking & Agent Activity Trace directly above Core's reply (never faked)
        if (hasVisibleThought || hasTraceSteps) {
            AgentTraceCard(
                messageId = message.id,
                thoughtText = if (hasVisibleThought) message.thoughtText else "",
                thinkingDurationMs = message.thinkingDurationMs,
                isThinking = hasVisibleThought && message.isThinking,
                traceSteps = message.traceSteps
            )
        }

        if (message.text.isNotBlank()) {
            CoreBlockList(rawMarkdown = message.text)
        }

        // Read allowed status card (68dp, Screen 06)
        message.readStatus?.let { readData ->
            ReadStatusCard(data = readData)
        }

        // Explicit Write approval gate card (Screens 06 & 07)
        message.writeApproval?.let { writeData ->
            WriteApprovalCard(
                data = writeData,
                onToggleInlineExpand = { onToggleWriteInlineExpand(writeData.id) },
                onOpenFullReview = { onOpenFullReviewEdit(writeData.id) },
                onAccept = { onAcceptWriteGate(writeData.id) },
                onReject = { onRejectWriteGate(writeData.id) },
                onExplainInLearnMode = { onExplainInLearnMode(writeData.id) }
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
                previousUserPrompt = previousUserPrompt,
                canTriggerFollowUp = canTriggerFollowUp,
                onRegenerate = onRegenerate,
                onQuizMe = onQuizMe
            )
        }
    }
}

private val ReasoningMutedText = Color(0xFF9CA3AF)
private val ReasoningRailColor = Color(0xFF27272A)

internal fun formatThinkingSeconds(durationMs: Long): String {
    val secs = ((durationMs.coerceAtLeast(0L) + 500L) / 1000L).coerceAtLeast(1L)
    return "${secs}s"
}

/**
 * Claude Code / Codex-style live Thinking & chronological Tool Trace card.
 * - While thinking: pulsing #FF2A3C/#A8C9FF dot + "Thinking… Xs" + faded 2-line live thought preview.
 * - When finished: auto-collapses smoothly into tappable "Thought for Xs ⌄" header; tapping reveals
 *   the full reasoning text in muted #9CA3AF 13.sp with a 2.dp #27272A left vertical rail.
 * - Tool steps: compact 13.sp Roboto Mono rows (Read, Listed, Edited, Ran) with crisp green/red ticks.
 */
@Composable
private fun AgentTraceCard(
    messageId: String,
    thoughtText: String,
    thinkingDurationMs: Long,
    isThinking: Boolean,
    traceSteps: List<AgentTraceStep>
) {
    val colors = LocalCodeveanColors.current
    val shape = RoundedCornerShape(10.dp)
    val hasThought = thoughtText.isNotBlank()
    var isExpanded by rememberSaveable(messageId) { mutableStateOf(false) }

    // Auto-collapse smoothly once reasoning finishes
    LaunchedEffect(isThinking) {
        if (!isThinking) {
            isExpanded = false
        }
    }

    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "trace_chevron_rotation"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .animateContentSize(animationSpec = codeveanQuickSpring())
            .testTag("agent_trace_card_$messageId")
    ) {
        if (hasThought) {
            val formattedDuration = formatThinkingSeconds(thinkingDurationMs)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable(
                        enabled = !isThinking,
                        role = Role.Button,
                        onClick = { isExpanded = !isExpanded }
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("agent_trace_thought_header_$messageId"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                        modifier = Modifier
                            .size(7.dp)
                            .alpha(pulseAlpha)
                            .clip(CircleShape)
                            .background(pulseColor)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(colors.textMuted)
                    )
                }

                Text(
                    text = if (isThinking) {
                        stringResource(R.string.core_thinking_live_label, formattedDuration)
                    } else {
                        stringResource(R.string.core_thought_for_label, formattedDuration)
                    },
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = if (isThinking) colors.textPrimary else colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (!isThinking) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.core_trace_expand_cd),
                        tint = colors.textMuted,
                        modifier = Modifier
                            .size(18.dp)
                            .rotate(chevronRotation)
                    )
                }
            }

            if (isThinking) {
                // Faded 2-line live preview of current reasoning tail
                val livePreview = remember(thoughtText) {
                    thoughtText
                        .trim()
                        .lines()
                        .filter { it.isNotBlank() }
                        .takeLast(2)
                        .joinToString("\n")
                }
                if (livePreview.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .padding(start = 14.dp, end = 12.dp, bottom = 12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(ReasoningRailColor)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = livePreview,
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 13.sp,
                                lineHeight = 19.sp
                            ),
                            color = ReasoningMutedText.copy(alpha = 0.72f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            } else if (isExpanded) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .padding(start = 14.dp, end = 12.dp, bottom = 12.dp)
                        .testTag("agent_trace_thought_body_$messageId")
                ) {
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(ReasoningRailColor)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = thoughtText.trim(),
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        ),
                        color = ReasoningMutedText,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        if (traceSteps.isNotEmpty()) {
            if (hasThought) {
                HairlineDivider()
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("agent_trace_steps_$messageId"),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                traceSteps.forEach { step ->
                    AgentTraceStepRow(step = step)
                }
            }
        }
    }
}

@Composable
private fun AgentTraceStepRow(step: AgentTraceStep) {
    val colors = LocalCodeveanColors.current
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
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = if (succeeded) Icons.Rounded.Check else Icons.Outlined.Close,
            contentDescription = null,
            tint = if (succeeded) colors.success else colors.error,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = verb,
            style = TextStyle(
                fontFamily = RobotoMonoFontFamily,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            ),
            color = colors.textPrimary,
            maxLines = 1
        )
        Text(
            text = detail,
            style = TextStyle(
                fontFamily = RobotoMonoFontFamily,
                fontSize = 13.sp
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
    previousUserPrompt: String?,
    canTriggerFollowUp: Boolean,
    onRegenerate: (String) -> Unit,
    onQuizMe: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val clipboard = LocalClipboardManager.current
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
                clipboard.setText(AnnotatedString(stripColorTokens(rawMarkdown)))
                copied = true
            },
            testTag = "core_msg_copy_$messageId"
        )

        if (!previousUserPrompt.isNullOrBlank()) {
            MessageActionChip(
                icon = Icons.Rounded.Refresh,
                label = "Regenerate",
                tint = if (canTriggerFollowUp) colors.textMuted else colors.textMuted.copy(alpha = 0.45f),
                enabled = canTriggerFollowUp,
                onClick = { onRegenerate(previousUserPrompt) },
                testTag = "core_msg_regenerate_$messageId"
            )
        }

        MessageActionChip(
            icon = Icons.Outlined.Quiz,
            label = "Quiz me",
            tint = if (canTriggerFollowUp) colors.textMuted else colors.textMuted.copy(alpha = 0.45f),
            enabled = canTriggerFollowUp,
            onClick = onQuizMe,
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
 * 68dp Read allowed status card matching Screen 06.
 */
@Composable
private fun ReadStatusCard(data: ReadStatusCardData) {
    val colors = LocalCodeveanColors.current
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 68.dp)
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = null,
                tint = colors.textPrimary,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = stringResource(R.string.core_read_allowed),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary
            )
            Text(
                text = "•  ${data.summary}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = data.inspectedPaths.joinToString("  ·  "),
            style = TextStyle(
                fontFamily = RobotoMonoFontFamily,
                fontSize = 12.sp,
                color = colors.textMuted
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StreamingStatusRow() {
    val colors = LocalCodeveanColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        RedDotIndicator(size = 6.dp)
        Text(
            text = stringResource(R.string.core_streaming_status),
            style = MaterialTheme.typography.labelMedium,
            color = colors.textMuted
        )
    }
}

/**
 * 57dp+ Pill Composer (29dp radius) with @file / @folder / @terminal chips and Stop button while streaming.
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
    hasAttachments: Boolean = false
) {
    val colors = LocalCodeveanColors.current
    val shape = RoundedCornerShape(29.dp)
    val visibleChips = if (showExtraChips) {
        ComposerContextChip.entries
    } else {
        listOf(ComposerContextChip.FILE, ComposerContextChip.TERMINAL)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 57.dp)
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .padding(start = 6.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(contentAlignment = Alignment.Center) {
            IconButton(
                onClick = onToggleExtraChips,
                modifier = Modifier
                    .size(44.dp)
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
                        .padding(top = 8.dp, end = 8.dp)
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp)
        ) {
            BasicTextField(
                value = input,
                onValueChange = onInputChanged,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.redDot),
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("core_composer_input"),
                decorationBox = { innerField ->
                    Box {
                        if (input.isEmpty()) {
                            Text(
                                text = stringResource(R.string.core_composer_placeholder),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.textMuted
                            )
                        }
                        innerField()
                    }
                }
            )
            if (!compact) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    visibleChips.forEach { chip ->
                        val active = chip in selectedChips
                        Text(
                            text = chip.tag,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = if (active) colors.textPrimary else colors.textMuted,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (active) colors.surfaceElevated else colors.surface)
                                .clickable(role = Role.Checkbox) { onToggleContextChip(chip) }
                                .padding(horizontal = if (active) 8.dp else 4.dp, vertical = 2.dp)
                                .testTag("core_chip_${chip.name.lowercase()}")
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.width(6.dp))

        if (isStreaming) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(colors.surfaceElevated)
                    .border(1.dp, colors.redDot, CircleShape)
                    .clickable(role = Role.Button, onClick = onStop)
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
            val canSend = input.isNotBlank() || hasAttachments
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(if (canSend) colors.primaryButtonBg else colors.textPrimary)
                    .clickable(
                        enabled = canSend,
                        role = Role.Button,
                        onClick = onSend
                    )
                    .testTag("core_composer_send_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowUpward,
                    contentDescription = stringResource(R.string.core_send_message_cd),
                    tint = colors.primaryButtonContent,
                    modifier = Modifier.size(20.dp)
                )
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
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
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

            Text(
                text = stringResource(R.string.core_checkpoints_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted
            )

            Spacer(modifier = Modifier.height(14.dp))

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
    val timeLabel = SimpleDateFormat("MMM d · h:mm a", Locale.getDefault()).format(Date(item.createdAt))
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
