package com.sidvean.codevean.feature.core

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sidvean.codevean.core.data.preferences.CodeveanCloudQuota
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.remote.AiEffortLevel
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.CopilotUsageReport
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.workspace.WorkspaceCheckpointItem
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalFloatingDockBottomPadding
import com.sidvean.codevean.feature.core.components.CoreActivePlanCard
import com.sidvean.codevean.feature.core.components.CoreConversationFeed
import com.sidvean.codevean.feature.core.components.CoreEmptyState
import com.sidvean.codevean.feature.core.components.CoreErrorRecoveryState
import com.sidvean.codevean.feature.core.components.CoreInlineErrorBar
import com.sidvean.codevean.feature.core.components.CoreLoadingState
import com.sidvean.codevean.feature.core.components.CoreTopBar
import com.sidvean.codevean.feature.core.components.EditingMessageBanner
import com.sidvean.codevean.feature.core.components.MilestoneSpecEditorSheet
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Main Core AI screen (Screens 06, 07, 08, 24) wrapped in a real Material 3
 * [ModalNavigationDrawer] (Screen 20) and hosting [CoreModelDropdownMenu].
 */
@Composable
fun CoreScreen(
    uiState: CoreUiState,
    composerInputFlow: StateFlow<String>,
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
    onSelectModel: (CoreModelOption) -> Unit,
    onSelectPermissionMode: (CorePermissionMode) -> Unit,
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
    onToggleAutoContinue: () -> Unit = {},
    onSwitchModelAndResume: () -> Unit = {},
    onMakePrompt: () -> Unit = {},
    onEditMilestonePlan: (String) -> Unit = {},
    onDismissMilestoneEditor: () -> Unit = {},
    onSaveMilestoneEdits: (String, List<MilestoneItem>) -> Unit = { _, _ -> },
    onDismissMilestoneSpec: (String) -> Unit = {},
    onStartMilestoneBuild: (String) -> Unit = {},
    onRunNextMilestone: (String) -> Unit = {},
    onRetryMilestone: (String) -> Unit = {},
    onSwitchModelForMilestone: (String) -> Unit = {},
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

    DisposableEffect(Unit) {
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
            val quickSwitcherProviders = remember(
                uiState.enabledExtraProviders,
                uiState.selectedProvider
            ) { uiState.quickSwitcherProviders }
            CoreTopBar(
                modelPillLabel = uiState.modelPillLabel,
                isModelMenuExpanded = uiState.isModelSheetVisible,
                quickSwitcherProviders = quickSwitcherProviders,
                selectedProvider = uiState.selectedProvider,
                hasLocalApiKey = uiState.hasLocalApiKey,
                isFetchingModels = uiState.isFetchingModels,
                availableModels = uiState.availableModels,
                selectedModelId = uiState.selectedModel.id,
                permissionMode = uiState.permissionMode,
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
                            permissionMode = uiState.permissionMode,
                            activePlanSteps = uiState.activePlanSteps,
                            showAutoContinueToggle = !uiState.isCodeveanCloudActive,
                            autoContinueEnabled = uiState.autoContinueEnabled,
                            autoContinueSegmentsUsed = uiState.autoContinueSegmentsUsed,
                            onToggleAutoContinue = onToggleAutoContinue,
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
                            onRunOnceExecuteGate = onRunOnceExecuteGate,
                            onEditMilestonePlan = onEditMilestonePlan,
                            onStartMilestoneBuild = onStartMilestoneBuild,
                            onRunNextMilestone = onRunNextMilestone,
                            onRetryMilestone = onRetryMilestone,
                            onSwitchModelForMilestone = onSwitchModelForMilestone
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
                            onRetry = if (inlineError.isQuotaOrCapacityPause) onContinueTurn else onRetryAfterError,
                            onCheckKey = onOpenAiSettings,
                            onReconnectGitHub = onReconnectGitHub,
                            onSwitchModelAndResume = onSwitchModelAndResume,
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
                        inputFlow = composerInputFlow,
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
                        permissionMode = uiState.permissionMode,
                        isGeneratingMilestoneSpec = uiState.isGeneratingMilestoneSpec,
                        onMakePrompt = onMakePrompt,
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

    val editingSpec = remember(uiState.editingMilestoneSpecId, uiState.activeMessages) {
        val targetId = uiState.editingMilestoneSpecId ?: return@remember null
        uiState.activeMessages.firstNotNullOfOrNull { it.milestoneSpec?.takeIf { s -> s.id == targetId } }
    }
    if (editingSpec != null) {
        MilestoneSpecEditorSheet(
            spec = editingSpec,
            onSave = { updated -> onSaveMilestoneEdits(editingSpec.id, updated) },
            onDismissPlan = { onDismissMilestoneSpec(editingSpec.id) },
            onClose = onDismissMilestoneEditor
        )
    }
}

internal typealias ActiveQuotaDisplay =
    com.sidvean.codevean.feature.core.components.ActiveQuotaDisplay

internal fun formatThinkingSeconds(durationMs: Long): String =
    com.sidvean.codevean.feature.core.components.formatThinkingSeconds(durationMs)

internal fun formatWorkedDuration(durationMs: Long): String =
    com.sidvean.codevean.feature.core.components.formatWorkedDuration(durationMs)

internal fun resolveActiveQuotaDisplay(
    selectedProvider: AiProvider?,
    copilotUsage: CopilotUsageReport?,
    cloudQuota: CodeveanCloudQuota?
): ActiveQuotaDisplay? =
    com.sidvean.codevean.feature.core.components.resolveActiveQuotaDisplay(
        selectedProvider = selectedProvider,
        copilotUsage = copilotUsage,
        cloudQuota = cloudQuota
    )

@Composable
fun AnimatedCoreHexIndicator(
    size: Dp = 18.dp,
    color: Color = LocalCodeveanColors.current.redDot,
    modifier: Modifier = Modifier
) {
    com.sidvean.codevean.feature.core.components.AnimatedCoreHexIndicator(
        size = size,
        color = color,
        modifier = modifier
    )
}

@Composable
fun CoreComposerBar(
    inputFlow: StateFlow<String>,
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
    onRefreshQuota: () -> Unit = {},
    permissionMode: CorePermissionMode = CorePermissionMode.DEFAULT,
    isGeneratingMilestoneSpec: Boolean = false,
    onMakePrompt: () -> Unit = {}
) {
    com.sidvean.codevean.feature.core.components.CoreComposerBar(
        inputFlow = inputFlow,
        selectedChips = selectedChips,
        showExtraChips = showExtraChips,
        isStreaming = isStreaming,
        onInputChanged = onInputChanged,
        onToggleExtraChips = onToggleExtraChips,
        onToggleContextChip = onToggleContextChip,
        onSend = onSend,
        onStop = onStop,
        modifier = modifier,
        compact = compact,
        hasAttachments = hasAttachments,
        effortLevel = effortLevel,
        onSelectEffortLevel = onSelectEffortLevel,
        selectedProvider = selectedProvider,
        copilotUsage = copilotUsage,
        cloudQuota = cloudQuota,
        isRefreshingQuota = isRefreshingQuota,
        onRefreshQuota = onRefreshQuota,
        permissionMode = permissionMode,
        isGeneratingMilestoneSpec = isGeneratingMilestoneSpec,
        onMakePrompt = onMakePrompt
    )
}

@Composable
fun CheckpointsBottomSheet(
    checkpoints: List<WorkspaceCheckpointItem>,
    onRestoreCheckpoint: (String) -> Unit,
    onDeleteCheckpoint: (String) -> Unit,
    onDismiss: () -> Unit
) {
    com.sidvean.codevean.feature.core.components.CheckpointsBottomSheet(
        checkpoints = checkpoints,
        onRestoreCheckpoint = onRestoreCheckpoint,
        onDeleteCheckpoint = onDeleteCheckpoint,
        onDismiss = onDismiss
    )
}
