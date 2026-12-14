package com.sidvean.codevean.feature.social

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.social.ActivityEventItem
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.NewsreaderFontFamily
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle
import com.sidvean.codevean.feature.projects.RemoteAvatarImage

private val ActivityRedDot = Color(0xFFFF2A3C)

/**
 * Pull-only in-app Activity Feed bottom sheet mounted ONLY from the Social hub (ProjectsScreen).
 * Never triggers Android system notifications or NotificationChannels, and never appears inside ROUTE_WORKSPACE.
 *
 * Supports two clean event types from GET /me/activity (last 7 days):
 * - `follow`: "@handle started following you" + 1-tap "Follow back" pill (if !isMutual) or "Mutual" badge.
 * - `story_star`: "@handle starred your story" + relative timestamp.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActivityFeedSheet(
    state: ActivityFeedUiState,
    onSelectActor: (String) -> Unit,
    onFollowBack: (ActivityEventItem) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetShape = remember(colors.isPaperTheme) {
        val radius = if (colors.isPaperTheme) 12.dp else 24.dp
        RoundedCornerShape(topStart = radius, topEnd = radius)
    }
    val rowShape = remember(colors.isPaperTheme) {
        RoundedCornerShape(if (colors.isPaperTheme) 6.dp else 14.dp)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = sheetShape,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = 0.65f),
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("activity_feed_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.social_activity_sheet_title),
                        style = TextStyle(
                            fontFamily = NewsreaderFontFamily,
                            fontSize = 23.sp,
                            lineHeight = 28.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.textPrimary
                    )
                    Text(
                        text = stringResource(R.string.social_activity_sheet_subtitle),
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.textMuted
                    )
                }

                IconButton(
                    onClick = {
                        haptics.navTick()
                        onDismiss()
                    },
                    modifier = Modifier.testTag("activity_feed_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            HairlineDivider()
            Spacer(modifier = Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 220.dp, max = 460.dp)
            ) {
                when {
                    state.isLoading && state.items.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp)
                                .testTag("activity_feed_loading"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.2.dp,
                                color = ActivityRedDot
                            )
                            Text(
                                text = stringResource(R.string.social_activity_loading),
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontSize = 13.sp
                                ),
                                color = colors.textMuted
                            )
                        }
                    }

                    state.errorMessage != null && state.items.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp, horizontal = 12.dp)
                                .testTag("activity_feed_error"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = state.errorMessage,
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontSize = 13.5.sp,
                                    lineHeight = 19.sp
                                ),
                                color = colors.textSecondary,
                                textAlign = TextAlign.Center
                            )
                            OutlinedButton(
                                onClick = {
                                    haptics.navTick()
                                    onRetry()
                                },
                                shape = colors.pillShape,
                                border = BorderStroke(1.dp, colors.hairlineStrong),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = colors.canvas,
                                    contentColor = colors.textPrimary
                                ),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("activity_feed_retry_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(R.string.social_retry_cta),
                                    style = TextStyle(
                                        fontFamily = InterFontFamily,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                            }
                        }
                    }

                    state.items.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp, horizontal = 16.dp)
                                .testTag("activity_feed_empty"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.NotificationsNone,
                                contentDescription = null,
                                tint = colors.textDim,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = stringResource(R.string.social_activity_empty),
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = colors.textMuted,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("activity_feed_list"),
                            contentPadding = PaddingValues(bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                items = state.items,
                                key = { event ->
                                    event.id.ifBlank { "${event.type}_${event.actorGithubId}_${event.createdAtEpochMs}" }
                                }
                            ) { event ->
                                val isFollowBusy = event.actorGithubId in state.busyFollowBackUserIds
                                ActivityEventRow(
                                    event = event,
                                    isFollowBusy = isFollowBusy,
                                    rowShape = rowShape,
                                    onOpenActor = {
                                        if (event.normalizedActorHandle.isNotBlank()) {
                                            haptics.navTick()
                                            onSelectActor(event.normalizedActorHandle)
                                        }
                                    },
                                    onFollowBack = {
                                        haptics.navTick()
                                        onFollowBack(event)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivityEventRow(
    event: ActivityEventItem,
    isFollowBusy: Boolean,
    rowShape: RoundedCornerShape,
    onOpenActor: () -> Unit,
    onFollowBack: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val handle = event.normalizedActorHandle.ifBlank { "developer" }
    val displayName = event.actorDisplayName.ifBlank { "@$handle" }
    val relativeTime = remember(event.createdAtEpochMs) { formatRelativeEpoch(event.createdAtEpochMs) }
    val isFollowEvent = event.type.equals("follow", ignoreCase = true)
    val isStoryStarEvent = event.type.equals("story_star", ignoreCase = true)
    val headlineText = when {
        isFollowEvent -> stringResource(R.string.social_activity_started_following, handle)
        isStoryStarEvent -> stringResource(R.string.social_activity_starred_story, handle)
        else -> "@$handle"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clip(rowShape)
            .background(colors.canvas)
            .border(1.dp, colors.hairline, rowShape)
            .clickable(role = Role.Button, onClick = onOpenActor)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("activity_event_row_${event.id.ifBlank { handle }}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RemoteAvatarImage(
            avatarUrl = event.actorAvatarUrl,
            customAvatarPath = null,
            avatarCacheVersion = 0L,
            fallbackLabel = displayName,
            forceCircular = true,
            contentDescription = displayName,
            modifier = Modifier
                .size(40.dp)
                .border(1.dp, colors.hairlineStrong, CircleShape)
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = headlineText,
                style = TextStyle(
                    fontFamily = InterFontFamily,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = colors.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (relativeTime.isNotBlank()) {
                Text(
                    text = relativeTime,
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp
                    ),
                    color = colors.textMuted
                )
            }
        }

        when {
            isFollowEvent && !event.isMutual -> {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(CircleShape)
                        .clickable(
                            enabled = !isFollowBusy,
                            role = Role.Button,
                            onClick = onFollowBack
                        )
                        .testTag("activity_follow_back_${event.actorGithubId}"),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(ActivityRedDot)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isFollowBusy) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 1.8.dp,
                                modifier = Modifier.size(14.dp)
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.social_follow_back_cta),
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = Color.White,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            isFollowEvent && event.isMutual -> {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.surfaceElevated)
                        .border(1.dp, colors.hairlineStrong, CircleShape)
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                        .testTag("activity_mutual_badge_${event.actorGithubId}")
                ) {
                    Text(
                        text = stringResource(R.string.social_badge_mutual),
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.textSecondary
                    )
                }
            }

            isStoryStarEvent -> {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(ActivityRedDot.copy(alpha = 0.14f))
                        .border(1.dp, ActivityRedDot.copy(alpha = 0.42f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Star,
                        contentDescription = null,
                        tint = ActivityRedDot,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
