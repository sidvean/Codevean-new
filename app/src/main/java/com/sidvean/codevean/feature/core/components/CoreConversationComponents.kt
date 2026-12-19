package com.sidvean.codevean.feature.core.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Quiz
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Timeline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.ui.ReportBugButton
import com.sidvean.codevean.feature.core.CoreBlockList
import com.sidvean.codevean.feature.core.CoreInlineError
import com.sidvean.codevean.feature.core.CoreMessage
import com.sidvean.codevean.feature.core.CoreMessageRole
import com.sidvean.codevean.feature.core.CorePlanStep
import com.sidvean.codevean.feature.core.CoreScreenState
import com.sidvean.codevean.feature.core.CoreViewModel
import com.sidvean.codevean.feature.core.ExecuteApprovalCard
import com.sidvean.codevean.feature.core.PlanStepStatus
import com.sidvean.codevean.feature.core.ReadStatusCardData
import com.sidvean.codevean.feature.core.WriteApprovalCard
import com.sidvean.codevean.feature.core.stripColorTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun CoreInlineErrorBar(
    error: CoreInlineError,
    isReconnectingGitHub: Boolean,
    onRetry: () -> Unit,
    onCheckKey: () -> Unit,
    onReconnectGitHub: () -> Unit,
    onSwitchModelAndResume: () -> Unit = onCheckKey,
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
                if (error.isQuotaOrCapacityPause) {
                    PrimaryPillButton(
                        text = stringResource(R.string.core_retry_and_resume_cta),
                        onClick = onRetry,
                        minHeight = 48.dp,
                        modifier = Modifier.weight(1f),
                        testTag = "core_inline_error_retry_resume"
                    )
                    SecondaryPillButton(
                        text = stringResource(R.string.core_switch_model_and_resume_cta),
                        onClick = onSwitchModelAndResume,
                        minHeight = 48.dp,
                        modifier = Modifier.weight(1.1f),
                        testTag = "core_inline_error_switch_model_resume"
                    )
                } else if (error.requiresGitHubReconnect) {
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

@Composable
internal fun CoreLoadingState() {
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
internal fun CoreEmptyState(
    workspaceName: String,
    activeFileName: String? = null,
    onQuickPromptClick: (String) -> Unit,
    bottomClearance: Dp = 0.dp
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
internal fun CoreErrorRecoveryState(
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
internal fun CoreConversationFeed(
    messages: List<CoreMessage>,
    isStreaming: Boolean,
    showThinking: Boolean,
    permissionMode: CorePermissionMode = CorePermissionMode.DEFAULT,
    activePlanSteps: List<CorePlanStep> = emptyList(),
    showAutoContinueToggle: Boolean = false,
    autoContinueEnabled: Boolean = false,
    autoContinueSegmentsUsed: Int = 0,
    onToggleAutoContinue: () -> Unit = {},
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
    onRunOnceExecuteGate: (String) -> Unit,
    onEditMilestonePlan: (String) -> Unit = {},
    onStartMilestoneBuild: (String) -> Unit = {},
    onRunNextMilestone: (String) -> Unit = {},
    onRetryMilestone: (String) -> Unit = {},
    onSwitchModelForMilestone: (String) -> Unit = {}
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
                        val showTutorChips = isLastMessage && !isStreaming &&
                            (permissionMode == CorePermissionMode.LEARN || message.isTutorResponse)
                        AssistantMessageBlock(
                            message = message,
                            showThinking = showThinking,
                            canTriggerFollowUp = !isStreaming,
                            canRegenerate = hasPreviousUserPrompt,
                            showContinueAction = isLastMessage && !isStreaming &&
                                (message.hasReachedMaxToolTurns || message.pauseReason != null),
                            activePlanSteps = activePlanSteps,
                            showAutoContinueToggle = showAutoContinueToggle,
                            autoContinueEnabled = autoContinueEnabled,
                            autoContinueSegmentsUsed = autoContinueSegmentsUsed,
                            onToggleAutoContinue = onToggleAutoContinue,
                            showTutorChips = showTutorChips,
                            onRegenerate = { onRegenerateMessage(message.id) },
                            onContinueTurn = onContinueTurn,
                            onQuizMe = {
                                onQuickPromptClick(
                                    "Give me a 1-question interactive ```quiz``` check on the topic above."
                                )
                            },
                            onTutorPrompt = onQuickPromptClick,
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
                            onRunOnceExecuteGate = onRunOnceExecuteGate,
                            isAnyStreaming = isStreaming,
                            onEditMilestonePlan = onEditMilestonePlan,
                            onStartMilestoneBuild = onStartMilestoneBuild,
                            onRunNextMilestone = onRunNextMilestone,
                            onRetryMilestone = onRetryMilestone,
                            onSwitchModelForMilestone = onSwitchModelForMilestone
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
    activePlanSteps: List<CorePlanStep> = emptyList(),
    showAutoContinueToggle: Boolean = false,
    autoContinueEnabled: Boolean = false,
    autoContinueSegmentsUsed: Int = 0,
    onToggleAutoContinue: () -> Unit = {},
    showTutorChips: Boolean = false,
    onRegenerate: () -> Unit,
    onContinueTurn: () -> Unit = {},
    onQuizMe: () -> Unit,
    onTutorPrompt: (String) -> Unit = {},
    onToggleWriteInlineExpand: (String) -> Unit,
    onOpenFullReviewEdit: (String) -> Unit,
    onAcceptWriteGate: (String) -> Unit,
    onRejectWriteGate: (String) -> Unit,
    onExplainInLearnMode: (String) -> Unit,
    onOpenFileInWeave: (String) -> Unit = {},
    onExplainPath: (String) -> Unit = {},
    onDenyExecuteGate: (String) -> Unit,
    onAllowSessionExecuteGate: (String) -> Unit,
    onRunOnceExecuteGate: (String) -> Unit,
    isAnyStreaming: Boolean = false,
    onEditMilestonePlan: (String) -> Unit = {},
    onStartMilestoneBuild: (String) -> Unit = {},
    onRunNextMilestone: (String) -> Unit = {},
    onRetryMilestone: (String) -> Unit = {},
    onSwitchModelForMilestone: (String) -> Unit = {}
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
                CoreBlockList(
                    rawMarkdown = renderMarkdown,
                    isStreaming = message.isStreaming
                )
            }
        }

        if (showContinueAction) {
            val haptics = LocalHapticFeedback.current
            val colors = LocalCodeveanColors.current
            val completedSteps = activePlanSteps.count { it.status == PlanStepStatus.COMPLETED }
            val totalSteps = activePlanSteps.size
            val pausePillText = when (message.pauseReason) {
                com.sidvean.codevean.feature.core.TurnPauseReason.OUTER_TIMEOUT_REACHED -> {
                    if (totalSteps > 0) {
                        stringResource(R.string.core_pause_timeout_progress, completedSteps, totalSteps)
                    } else {
                        stringResource(R.string.core_pause_timeout_generic)
                    }
                }
                com.sidvean.codevean.feature.core.TurnPauseReason.CONTEXT_COMPACTED ->
                    stringResource(R.string.core_pause_context_compacted)
                com.sidvean.codevean.feature.core.TurnPauseReason.RATE_LIMITED ->
                    stringResource(R.string.core_pause_rate_limited)
                com.sidvean.codevean.feature.core.TurnPauseReason.BRIDGE_BUSY ->
                    stringResource(R.string.core_pause_bridge_busy)
                else -> {
                    if (totalSteps > 0) {
                        stringResource(R.string.core_milestone_paused_progress, completedSteps, totalSteps)
                    } else {
                        stringResource(R.string.core_milestone_paused_generic)
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(colors.innerCardShape)
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, colors.innerCardShape)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("core_milestone_pause_pill"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = pausePillText,
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.testTag("core_milestone_pause_label")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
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
                    if (showAutoContinueToggle) {
                        SecondaryPillButton(
                            text = if (autoContinueEnabled) {
                                stringResource(R.string.core_auto_continue_active, autoContinueSegmentsUsed)
                            } else {
                                stringResource(R.string.core_auto_continue_toggle)
                            },
                            enabled = canTriggerFollowUp,
                            minHeight = 48.dp,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggleAutoContinue()
                            },
                            testTag = "core_auto_continue_toggle"
                        )
                    }
                }
            }
        }

        // Compact single-line read pill (~32dp) — suppressed whenever traceSteps already shows activity
        if (message.traceSteps.isEmpty()) {
            message.readStatus?.let { readData ->
                ReadStatusCard(data = readData)
            }
        }

        // Explicit Write approval / applied diff cards (durable multi-write diffs on the real message)
        message.allWriteApprovals.forEach { writeData ->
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

        // Phase 15 "Make Prompt" sequential milestone spec card
        message.milestoneSpec?.let { spec ->
            MilestoneSpecCard(
                spec = spec,
                isStreaming = isAnyStreaming,
                onEditPlan = { onEditMilestonePlan(spec.id) },
                onStartBuild = { onStartMilestoneBuild(spec.id) },
                onRunNextMilestone = { onRunNextMilestone(spec.id) },
                onRetryMilestone = { onRetryMilestone(spec.id) },
                onSwitchModelAndResume = { onSwitchModelForMilestone(spec.id) }
            )
        }

        // Low-profile Message Action Row below every completed Core reply
        if (!message.isStreaming && message.text.isNotBlank()) {
            CoreMessageActionRow(
                messageId = message.id,
                rawMarkdown = message.text,
                canRegenerate = canRegenerate,
                canTriggerFollowUp = canTriggerFollowUp,
                showTutorChips = showTutorChips,
                onRegenerate = onRegenerate,
                onQuizMe = onQuizMe,
                onTutorPrompt = onTutorPrompt
            )
        }
    }
}

@Composable
private fun CoreMessageActionRow(
    messageId: String,
    rawMarkdown: String,
    canRegenerate: Boolean,
    canTriggerFollowUp: Boolean,
    showTutorChips: Boolean,
    onRegenerate: () -> Unit,
    onQuizMe: () -> Unit,
    onTutorPrompt: (String) -> Unit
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

        if (showTutorChips) {
            val tutorTint = if (canTriggerFollowUp) colors.codeBlue else colors.codeBlue.copy(alpha = 0.45f)
            MessageActionChip(
                icon = Icons.Outlined.Lightbulb,
                label = stringResource(R.string.core_tutor_chip_next_hint),
                tint = tutorTint,
                enabled = canTriggerFollowUp,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onTutorPrompt("Give me the next small hint in a ```hint``` block without revealing the full solution.")
                },
                testTag = "core_msg_tutor_hint_$messageId"
            )
            MessageActionChip(
                icon = Icons.Rounded.Timeline,
                label = stringResource(R.string.core_tutor_chip_trace),
                tint = tutorTint,
                enabled = canTriggerFollowUp,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onTutorPrompt("Walk through a step-by-step ```trace``` dry-run of the variables and execution path.")
                },
                testTag = "core_msg_tutor_trace_$messageId"
            )
            MessageActionChip(
                icon = Icons.Outlined.Quiz,
                label = stringResource(R.string.core_tutor_chip_viva),
                tint = tutorTint,
                enabled = canTriggerFollowUp,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onTutorPrompt("Ask me 1 sharp viva / oral-exam question on this concept and wait for my answer.")
                },
                testTag = "core_msg_tutor_viva_$messageId"
            )
            MessageActionChip(
                icon = Icons.Outlined.FactCheck,
                label = stringResource(R.string.core_tutor_chip_check_fix),
                tint = tutorTint,
                enabled = canTriggerFollowUp,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onTutorPrompt("Inspect my current file in the workspace and review my fix without editing it.")
                },
                testTag = "core_msg_tutor_check_$messageId"
            )
            MessageActionChip(
                icon = Icons.Outlined.Visibility,
                label = stringResource(R.string.core_tutor_chip_reveal_fix),
                tint = if (canTriggerFollowUp) colors.textSecondary else colors.textMuted.copy(alpha = 0.45f),
                enabled = canTriggerFollowUp,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onTutorPrompt("Reveal the complete fix and explain why each changed line works.")
                },
                testTag = "core_msg_tutor_reveal_$messageId"
            )
        }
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
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(colors.chipShape)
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
    val reducedMotion = com.sidvean.codevean.core.designsystem.LocalReducedMotion.current
    val outerRotation: Float
    val outerScale: Float
    val coreScale: Float
    val coreAlpha: Float
    if (reducedMotion) {
        outerRotation = 0f
        outerScale = 1f
        coreScale = 1f
        coreAlpha = 0.9f
    } else {
        val infiniteTransition = rememberInfiniteTransition(label = "core_hex_thinking")
        val rot by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2_400, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "core_hex_outer_rotation"
        )
        val oScale by infiniteTransition.animateFloat(
            initialValue = 0.95f,
            targetValue = 1.04f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "core_hex_outer_scale"
        )
        val cScale by infiniteTransition.animateFloat(
            initialValue = 0.82f,
            targetValue = 1.18f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_100, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "core_hex_center_scale"
        )
        val cAlpha by infiniteTransition.animateFloat(
            initialValue = 0.65f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1_100, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "core_hex_center_alpha"
        )
        outerRotation = rot
        outerScale = oScale
        coreScale = cScale
        coreAlpha = cAlpha
    }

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
internal fun StreamingStatusRow() {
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
