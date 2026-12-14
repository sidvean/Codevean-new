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
import androidx.compose.material.icons.outlined.Visibility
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
import com.sidvean.codevean.core.data.social.StoryViewerItem
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.NewsreaderFontFamily
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle
import com.sidvean.codevean.feature.projects.RemoteAvatarImage
import java.util.concurrent.TimeUnit

private val StoryViewersRedDot = Color(0xFFFF2A3C)

/**
 * Private Story Viewers bottom sheet shown ONLY on the author's own story.
 *
 * Viewers are sorted with starred viewers at the top, each marked with a crisp star badge
 * and a "Starred your story" sub-label. Self-views are excluded server-side.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoryViewersSheet(
    state: StoryViewersUiState,
    onSelectViewer: (StoryViewerItem) -> Unit,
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
        scrimColor = Color.Black.copy(alpha = 0.68f),
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("story_viewers_sheet")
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
                        text = stringResource(R.string.social_story_viewers_title),
                        style = TextStyle(
                            fontFamily = NewsreaderFontFamily,
                            fontSize = 23.sp,
                            lineHeight = 28.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.textPrimary
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.social_story_seen_by, state.viewCount),
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.textMuted,
                            modifier = Modifier.testTag("story_viewers_count_subtitle")
                        )
                        if (state.starCount > 0) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(StoryViewersRedDot.copy(alpha = 0.14f))
                                    .border(1.dp, StoryViewersRedDot.copy(alpha = 0.4f), CircleShape)
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                                    .testTag("story_viewers_star_count_pill")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Star,
                                    contentDescription = null,
                                    tint = StoryViewersRedDot,
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = "${state.starCount}",
                                    style = TextStyle(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = StoryViewersRedDot
                                )
                            }
                        }
                    }
                }

                IconButton(
                    onClick = {
                        haptics.navTick()
                        onDismiss()
                    },
                    modifier = Modifier.testTag("story_viewers_close_button")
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
                    .heightIn(min = 200.dp, max = 440.dp)
            ) {
                when {
                    state.isLoading -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 44.dp)
                                .testTag("story_viewers_loading"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.2.dp,
                                color = StoryViewersRedDot
                            )
                            Text(
                                text = stringResource(R.string.social_story_viewers_loading),
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontSize = 13.sp
                                ),
                                color = colors.textMuted
                            )
                        }
                    }

                    state.errorMessage != null && state.viewers.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp, horizontal = 12.dp)
                                .testTag("story_viewers_error"),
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
                                    .testTag("story_viewers_retry_button")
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

                    state.viewers.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 44.dp, horizontal = 16.dp)
                                .testTag("story_viewers_empty"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Visibility,
                                contentDescription = null,
                                tint = colors.textDim,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = stringResource(R.string.social_story_viewers_empty),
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
                                .testTag("story_viewers_list"),
                            contentPadding = PaddingValues(bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                items = state.viewers,
                                key = { viewer -> "${viewer.githubId}_${viewer.normalizedHandle}" }
                            ) { viewer ->
                                StoryViewerRow(
                                    viewer = viewer,
                                    rowShape = rowShape,
                                    onClick = {
                                        haptics.navTick()
                                        onSelectViewer(viewer)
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
private fun StoryViewerRow(
    viewer: StoryViewerItem,
    rowShape: RoundedCornerShape,
    onClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val name = viewer.resolvedDisplayName
    val viewedAge = remember(viewer.viewedAt) { formatRelativeEpoch(viewer.viewedAt) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clip(rowShape)
            .background(colors.canvas)
            .border(
                width = 1.dp,
                color = if (viewer.hasStarred) StoryViewersRedDot.copy(alpha = 0.36f) else colors.hairline,
                shape = rowShape
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("story_viewer_row_${viewer.normalizedHandle}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RemoteAvatarImage(
            avatarUrl = viewer.avatarUrl,
            customAvatarPath = null,
            avatarCacheVersion = 0L,
            fallbackLabel = name,
            forceCircular = true,
            contentDescription = name,
            modifier = Modifier
                .size(40.dp)
                .border(1.dp, colors.hairlineStrong, CircleShape)
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = name,
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (viewedAge.isNotBlank()) {
                    Text(
                        text = "· $viewedAge",
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp
                        ),
                        color = colors.textDim
                    )
                }
            }

            if (viewer.hasStarred) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.testTag("story_viewer_starred_badge_${viewer.normalizedHandle}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Star,
                        contentDescription = null,
                        tint = StoryViewersRedDot,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = stringResource(R.string.social_story_viewers_starred_sublabel),
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = StoryViewersRedDot,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Text(
                    text = "@${viewer.normalizedHandle}",
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.5.sp
                    ),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (viewer.hasStarred) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(StoryViewersRedDot.copy(alpha = 0.14f))
                    .border(1.dp, StoryViewersRedDot.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = stringResource(R.string.social_story_viewers_starred_sublabel),
                    tint = StoryViewersRedDot,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

internal fun formatRelativeEpoch(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val diff = (System.currentTimeMillis() - epochMs).coerceAtLeast(0L)
    val mins = TimeUnit.MILLISECONDS.toMinutes(diff)
    val hours = TimeUnit.MILLISECONDS.toHours(diff)
    val days = TimeUnit.MILLISECONDS.toDays(diff)
    return when {
        mins < 1L -> "now"
        mins < 60L -> "${mins}m"
        hours < 24L -> "${hours}h"
        else -> "${days}d"
    }
}
