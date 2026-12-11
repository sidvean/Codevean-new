package com.sidvean.codevean.feature.core

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.CodeveanCloudQuota
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.designsystem.CodeveanSectionLabel
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.inputShape

/**
 * Screen 20: Chat history & live BYOK context usage drawer (322dp width inside ModalNavigationDrawer).
 */
@Composable
fun ChatHistoryDrawerContent(
    uiState: CoreUiState,
    onSearchChanged: (String) -> Unit,
    onThreadSelected: (String) -> Unit,
    onCloseDrawer: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val filteredThreads = remember(uiState.threads, uiState.drawerSearchQuery) {
        val q = uiState.drawerSearchQuery.trim().lowercase()
        if (q.isEmpty()) {
            uiState.threads
        } else {
            uiState.threads.filter { thread ->
                thread.title.lowercase().contains(q) || thread.subtitle.lowercase().contains(q)
            }
        }
    }
    val todayThreads = remember(filteredThreads) {
        filteredThreads.filter { it.group == ThreadGroup.TODAY }
    }
    val pastWeekThreads = remember(filteredThreads) {
        filteredThreads.filter { it.group == ThreadGroup.PAST_7_DAYS }
    }
    val olderThreads = remember(filteredThreads) {
        filteredThreads.filter { it.group == ThreadGroup.OLDER }
    }

    ModalDrawerSheet(
        modifier = modifier
            .width(322.dp)
            .fillMaxHeight()
            .testTag("core_history_drawer"),
        drawerShape = RectangleShape,
        drawerContainerColor = colors.surface,
        drawerContentColor = colors.textPrimary,
        drawerTonalElevation = 0.dp
    ) {
        Row(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                // Header: "Chat history" + Close X
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.core_drawer_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onCloseDrawer,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("core_drawer_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.sheet_close_cd),
                            tint = colors.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Text(
                    text = uiState.workspaceName,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Search pill input
                val searchBarShape = if (colors.isPaperTheme) colors.inputShape else CircleShape
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .height(42.dp)
                        .clip(searchBarShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, searchBarShape)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                    BasicTextField(
                        value = uiState.drawerSearchQuery,
                        onValueChange = onSearchChanged,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                        cursorBrush = SolidColor(colors.redDot),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("core_drawer_search_input"),
                        decorationBox = { innerField ->
                            Box {
                                if (uiState.drawerSearchQuery.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.core_drawer_search_placeholder),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.textMuted
                                    )
                                }
                                innerField()
                            }
                        }
                    )
                    if (uiState.drawerSearchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { onSearchChanged("") },
                            modifier = Modifier
                                .size(28.dp)
                                .testTag("core_drawer_search_clear")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.projects_clear_search_cd),
                                tint = colors.textMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Scrollable grouped threads
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    if (todayThreads.isNotEmpty()) {
                        item(key = "section_today") {
                            CodeveanSectionLabel(
                                text = stringResource(R.string.core_drawer_today),
                                modifier = Modifier.padding(top = 4.dp, bottom = 6.dp)
                            )
                        }
                        items(todayThreads, key = { it.id }) { thread ->
                            DrawerThreadRow(
                                thread = thread,
                                isActive = thread.id == uiState.activeThreadId,
                                onClick = { onThreadSelected(thread.id) }
                            )
                            HairlineDivider()
                        }
                    }

                    if (pastWeekThreads.isNotEmpty()) {
                        item(key = "section_past_week") {
                            CodeveanSectionLabel(
                                text = stringResource(R.string.core_drawer_past_7_days),
                                modifier = Modifier.padding(top = 16.dp, bottom = 6.dp)
                            )
                        }
                        items(pastWeekThreads, key = { it.id }) { thread ->
                            DrawerThreadRow(
                                thread = thread,
                                isActive = thread.id == uiState.activeThreadId,
                                onClick = { onThreadSelected(thread.id) }
                            )
                            HairlineDivider()
                        }
                    }

                    if (olderThreads.isNotEmpty()) {
                        item(key = "section_older") {
                            CodeveanSectionLabel(
                                text = stringResource(R.string.core_drawer_older),
                                modifier = Modifier.padding(top = 16.dp, bottom = 6.dp)
                            )
                        }
                        items(olderThreads, key = { it.id }) { thread ->
                            DrawerThreadRow(
                                thread = thread,
                                isActive = thread.id == uiState.activeThreadId,
                                onClick = { onThreadSelected(thread.id) }
                            )
                            HairlineDivider()
                        }
                    }

                    if (todayThreads.isEmpty() && pastWeekThreads.isEmpty() && olderThreads.isEmpty()) {
                        item(key = "drawer_empty") {
                            Text(
                                text = stringResource(R.string.core_drawer_no_matches),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                                modifier = Modifier.padding(vertical = 20.dp)
                            )
                        }
                    }
                }

                // Pinned bottom context / daily Cloud quota meter (Screen 20)
                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))
                LiveContextMeterFooter(
                    selectedProvider = uiState.selectedProvider,
                    cloudQuota = uiState.cloudQuota,
                    usedTokens = uiState.usedTokens,
                    maxTokens = uiState.maxTokens,
                    usageFraction = uiState.contextUsageFraction,
                    usagePercent = uiState.contextUsagePercent,
                    modelDisplayName = uiState.selectedModel.displayName,
                    hasLocalApiKey = uiState.hasLocalApiKey
                )
            }

            // Right edge 1dp hairline divider separating drawer from dimmed canvas
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(1.dp)
                    .background(colors.hairline)
            )
        }
    }
}

@Composable
private fun DrawerThreadRow(
    thread: CoreThread,
    isActive: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 62.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 12.dp)
            .testTag("core_drawer_thread_${thread.id}"),
        verticalArrangement = Arrangement.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = thread.title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (isActive) {
                RedDotIndicator(size = 5.dp)
            }
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = if (isActive) {
                stringResource(R.string.core_drawer_current_thread, thread.subtitle)
            } else {
                thread.subtitle
            },
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun LiveContextMeterFooter(
    selectedProvider: AiProvider,
    cloudQuota: CodeveanCloudQuota,
    usedTokens: Int,
    maxTokens: Int,
    usageFraction: Float,
    usagePercent: Int,
    modelDisplayName: String,
    hasLocalApiKey: Boolean
) {
    val colors = LocalCodeveanColors.current
    val isCodeveanCloud = selectedProvider == AiProvider.CODEVEAN_CLOUD
    val isExhausted = isCodeveanCloud && cloudQuota.isExhausted
    val barColor = if (usagePercent >= 85 || isExhausted) colors.redDot else colors.textPrimary

    val titleText = if (isCodeveanCloud) {
        stringResource(R.string.core_drawer_cloud_quota_title)
    } else {
        stringResource(R.string.core_drawer_live_context)
    }

    val badgeText = when {
        isCodeveanCloud && !hasLocalApiKey -> stringResource(R.string.core_drawer_cloud_sign_in_badge)
        isCodeveanCloud && isExhausted -> stringResource(R.string.core_drawer_cloud_limit_reached_badge)
        isCodeveanCloud -> stringResource(R.string.core_drawer_cloud_beta_badge)
        hasLocalApiKey -> stringResource(R.string.core_drawer_byok_active)
        else -> stringResource(R.string.core_drawer_byok_badge)
    }
    val badgeColor = when {
        isCodeveanCloud && !hasLocalApiKey -> colors.textMuted
        isCodeveanCloud && isExhausted -> colors.redDot
        isCodeveanCloud -> colors.success
        hasLocalApiKey -> colors.success
        else -> colors.textPrimary
    }

    val summaryText = if (isCodeveanCloud) {
        stringResource(
            R.string.core_drawer_cloud_quota_summary,
            formatTokenCount(cloudQuota.usedTokens),
            formatTokenCount(cloudQuota.tokenLimit),
            cloudQuota.usedRequests,
            cloudQuota.requestLimit
        )
    } else {
        "${formatTokenCount(usedTokens)} / ${formatTokenCount(maxTokens)} tokens · $usagePercent% used"
    }

    val footerCaption = if (isCodeveanCloud) {
        stringResource(
            R.string.core_drawer_cloud_quota_footer,
            modelDisplayName,
            SettingsRepository.formatQuotaResetCountdown(cloudQuota.resetAtEpochMs)
        )
    } else {
        stringResource(R.string.core_drawer_model_footer, modelDisplayName)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("core_drawer_quota_footer"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = titleText,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.textPrimary,
                modifier = Modifier.testTag("core_drawer_quota_title")
            )
            Text(
                text = badgeText,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = badgeColor,
                modifier = Modifier.testTag("core_drawer_quota_badge")
            )
        }

        Text(
            text = summaryText,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
            color = if (isExhausted) colors.redDot else colors.textMuted,
            modifier = Modifier.testTag("core_drawer_quota_summary")
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(CircleShape)
                .background(colors.hairline)
        ) {
            if (usageFraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(usageFraction.coerceIn(0.03f, 1f))
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(barColor)
                )
            }
        }

        Text(
            text = footerCaption,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("core_drawer_quota_caption")
        )
    }
}

private fun formatTokenCount(tokens: Int): String = when {
    tokens >= 100_000 -> "${tokens / 1000}k"
    tokens >= 1_000 -> {
        val k = tokens / 1000f
        if (tokens % 1000 == 0) "${tokens / 1000}k" else "%.1fk".format(k)
    }
    else -> tokens.toString()
}
