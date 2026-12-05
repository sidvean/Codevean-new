package com.example.feature.core

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Splitscreen
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.data.preferences.CorePermissionMode
import com.example.core.data.remote.AiProvider
import com.example.core.designsystem.CodeveanIcons
import com.example.core.designsystem.HairlineDivider
import com.example.core.designsystem.LocalCodeveanColors
import com.example.core.designsystem.PrimaryPillButton
import com.example.core.designsystem.RedDotIndicator
import com.example.core.designsystem.RobotoMonoFontFamily
import com.example.core.designsystem.SecondaryPillButton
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
    onSaveCustomBaseUrl: (String) -> Unit,
    onSelectModel: (CoreModelOption) -> Unit,
    onRefreshModels: () -> Unit,
    onSelectPermissionMode: (CorePermissionMode) -> Unit,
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
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    ModalNavigationDrawer(
        drawerState = drawerState,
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
        modifier = modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvas)
                .imePadding()
        ) {
            CoreTopBar(
                modelPillLabel = uiState.modelPillLabel,
                onOpenDrawer = { scope.launch { drawerState.open() } },
                onOpenModelSheet = onOpenModelSheet,
                onOpenSplitView = onOpenSplitView,
                onNewChatClick = onNewChatClick
            )
            HairlineDivider()

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when (val state = uiState.screenState) {
                    is CoreScreenState.Loading -> CoreLoadingState()
                    is CoreScreenState.Empty -> CoreEmptyState(
                        workspaceName = uiState.workspaceName,
                        onQuickPromptClick = onQuickPromptClick
                    )
                    is CoreScreenState.Error -> CoreErrorRecoveryState(
                        error = state,
                        onRetry = onRetryAfterError,
                        onCheckKey = onOpenModelSheet
                    )
                    is CoreScreenState.Content -> CoreConversationFeed(
                        messages = uiState.activeMessages,
                        isStreaming = uiState.isStreaming,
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

            uiState.inlineError?.let { inlineError ->
                CoreInlineErrorBar(
                    error = inlineError,
                    onRetry = onRetryAfterError,
                    onCheckKey = onOpenModelSheet,
                    onDismiss = onDismissInlineError,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }

            CoreComposerBar(
                input = uiState.composerInput,
                selectedChips = uiState.selectedContextChips,
                showExtraChips = uiState.showAttachmentChips,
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

    if (uiState.isModelSheetVisible) {
        ModelPermissionsSheet(
            uiState = uiState,
            onDismiss = onDismissModelSheet,
            onSelectProvider = onSelectProvider,
            onSaveCustomBaseUrl = onSaveCustomBaseUrl,
            onSelectModel = onSelectModel,
            onRefreshModels = onRefreshModels,
            onSelectPermissionMode = onSelectPermissionMode,
            onSaveLocalApiKey = onSaveLocalApiKey,
            onClearLocalApiKey = onClearLocalApiKey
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
    onOpenDrawer: () -> Unit,
    onOpenModelSheet: () -> Unit,
    onOpenSplitView: () -> Unit,
    onNewChatClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onOpenDrawer,
            modifier = Modifier
                .size(48.dp)
                .testTag("core_open_drawer_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Sort,
                contentDescription = stringResource(R.string.core_open_history_cd),
                tint = colors.textPrimary,
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(modifier = Modifier.width(4.dp))

        Row(
            modifier = Modifier
                .weight(1f, fill = false)
                .height(36.dp)
                .clip(CircleShape)
                .background(colors.surface)
                .border(1.dp, colors.hairline, CircleShape)
                .clickable(role = Role.Button, onClick = onOpenModelSheet)
                .padding(horizontal = 14.dp)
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
            onClick = onOpenSplitView,
            modifier = Modifier
                .size(48.dp)
                .testTag("core_split_view_button")
        ) {
            Icon(
                imageVector = Icons.Outlined.Splitscreen,
                contentDescription = stringResource(R.string.core_open_split_cd),
                tint = colors.textPrimary,
                modifier = Modifier.size(20.dp)
            )
        }

        IconButton(
            onClick = onNewChatClick,
            modifier = Modifier
                .size(48.dp)
                .testTag("core_new_chat_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = stringResource(R.string.core_new_chat_cd),
                tint = colors.textPrimary,
                modifier = Modifier.size(22.dp)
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
    onQuickPromptClick: (String) -> Unit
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
    LaunchedEffect(messages.size, messages.lastOrNull()?.text?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .testTag("core_chat_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        items(messages, key = { it.id }) { message ->
            when (message.role) {
                CoreMessageRole.USER -> UserMessageBubble(message = message)
                CoreMessageRole.ASSISTANT -> AssistantMessageBlock(
                    message = message,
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
        if (isStreaming) {
            item(key = "streaming_footer") {
                StreamingStatusRow()
            }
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
                    modifier = Modifier.padding(bottom = 6.dp)
                ) {
                    message.attachedContexts.forEach { tag ->
                        Text(
                            text = tag,
                            style = TextStyle(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = 11.sp,
                                color = colors.codeBlue
                            )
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
    compact: Boolean = false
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
        IconButton(
            onClick = onToggleExtraChips,
            modifier = Modifier
                .size(44.dp)
                .testTag("core_composer_attach_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = stringResource(R.string.core_attach_context_cd),
                tint = if (showExtraChips) colors.codeBlue else colors.textPrimary,
                modifier = Modifier.size(21.dp)
            )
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
            val canSend = input.isNotBlank()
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
