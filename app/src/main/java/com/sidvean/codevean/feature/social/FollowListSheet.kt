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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.social.SocialProfile
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.NewsreaderFontFamily
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle
import com.sidvean.codevean.feature.projects.RemoteAvatarImage

private val FollowListRedDot = Color(0xFFFF2A3C)

enum class FollowListFilter {
    ALL,
    MUTUALS
}

internal fun filterFollowListUsers(
    users: List<SocialProfile>,
    filter: FollowListFilter
): List<SocialProfile> = when (filter) {
    FollowListFilter.ALL -> users
    FollowListFilter.MUTUALS -> users.filter { it.resolvedIsMutual }
}

/**
 * Reusable Followers / Following modal sheet shared by [com.sidvean.codevean.feature.profile.ProfileScreen]
 * and [PublicProfileScreen].
 *
 * Includes a compact "All | Mutuals" filter pill row, subtle "Mutual" chip per row when
 * `user.resolvedIsMutual` is true, and Loading / Empty / Error + Retry states.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FollowListSheet(
    state: FollowListUiState,
    onSelectUser: (SocialProfile) -> Unit,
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

    var activeFilter by remember(state.handle, state.isFollowers) {
        mutableStateOf(FollowListFilter.ALL)
    }

    val mutualCount = remember(state.users) {
        state.users.count { it.resolvedIsMutual }
    }
    val filteredUsers = remember(state.users, activeFilter) {
        filterFollowListUsers(state.users, activeFilter)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = sheetShape,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = 0.65f),
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("follow_list_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (state.isFollowers) {
                            stringResource(R.string.social_follow_list_followers_title)
                        } else {
                            stringResource(R.string.social_follow_list_following_title)
                        },
                        style = TextStyle(
                            fontFamily = NewsreaderFontFamily,
                            fontSize = 23.sp,
                            lineHeight = 28.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.textPrimary,
                        modifier = Modifier.testTag("follow_list_title")
                    )
                    if (state.handle.isNotBlank()) {
                        Text(
                            text = "@${state.handle.removePrefix("@")}",
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = {
                        haptics.navTick()
                        onDismiss()
                    },
                    modifier = Modifier.testTag("follow_list_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.social_follow_list_close_cd),
                        tint = colors.textSecondary
                    )
                }
            }

            if (!state.isHidden) {
                Spacer(modifier = Modifier.height(12.dp))

                // Compact "All | Mutuals" filter pill row
                FollowListFilterRow(
                    activeFilter = activeFilter,
                    totalCount = state.users.size,
                    mutualCount = mutualCount,
                    showCounts = !state.isLoading && state.errorMessage == null,
                    onSelectFilter = { filter ->
                        if (activeFilter != filter) {
                            haptics.navTick()
                            activeFilter = filter
                        }
                    }
                )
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
                    state.isLoading -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp)
                                .testTag("follow_list_loading"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.2.dp,
                                color = FollowListRedDot
                            )
                            Text(
                                text = stringResource(R.string.social_follow_list_loading),
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontSize = 13.sp
                                ),
                                color = colors.textMuted
                            )
                        }
                    }

                    state.errorMessage != null && state.users.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp, horizontal = 12.dp)
                                .testTag("follow_list_error"),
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
                                    .testTag("follow_list_retry_button")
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

                    state.isHidden -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp, horizontal = 20.dp)
                                .testTag("follow_list_private_empty"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = colors.textDim,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = stringResource(R.string.social_follow_list_private_empty),
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    lineHeight = 20.sp
                                ),
                                color = colors.textMuted,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    filteredUsers.isEmpty() -> {
                        val emptyText = when {
                            activeFilter == FollowListFilter.MUTUALS && state.users.isNotEmpty() ->
                                stringResource(R.string.social_follow_list_empty_mutuals)
                            state.isFollowers ->
                                stringResource(R.string.social_follow_list_empty_followers)
                            else ->
                                stringResource(R.string.social_follow_list_empty_following)
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp, horizontal = 16.dp)
                                .testTag("follow_list_empty"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Group,
                                contentDescription = null,
                                tint = colors.textDim,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = emptyText,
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
                                .testTag("follow_list_items"),
                            contentPadding = PaddingValues(bottom = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(
                                items = filteredUsers,
                                key = { user -> "${user.githubId}_${user.normalizedHandle}" }
                            ) { user ->
                                FollowListUserRow(
                                    user = user,
                                    rowShape = rowShape,
                                    onClick = {
                                        haptics.navTick()
                                        onSelectUser(user)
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
private fun FollowListFilterRow(
    activeFilter: FollowListFilter,
    totalCount: Int,
    mutualCount: Int,
    showCounts: Boolean,
    onSelectFilter: (FollowListFilter) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val allLabel = if (showCounts && totalCount > 0) {
        "${stringResource(R.string.social_follow_list_filter_all)} · $totalCount"
    } else {
        stringResource(R.string.social_follow_list_filter_all)
    }
    val mutualsLabel = if (showCounts && mutualCount > 0) {
        "${stringResource(R.string.social_follow_list_filter_mutuals)} · $mutualCount"
    } else {
        stringResource(R.string.social_follow_list_filter_mutuals)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("follow_list_filter_row"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FollowListFilterPill(
            label = allLabel,
            selected = activeFilter == FollowListFilter.ALL,
            showAccentDot = false,
            onClick = { onSelectFilter(FollowListFilter.ALL) },
            modifier = Modifier.testTag("follow_list_filter_all")
        )
        FollowListFilterPill(
            label = mutualsLabel,
            selected = activeFilter == FollowListFilter.MUTUALS,
            showAccentDot = activeFilter == FollowListFilter.MUTUALS,
            onClick = { onSelectFilter(FollowListFilter.MUTUALS) },
            modifier = Modifier.testTag("follow_list_filter_mutuals")
        )
    }
}

@Composable
private fun FollowListFilterPill(
    label: String,
    selected: Boolean,
    showAccentDot: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val bgColor = if (selected) colors.textPrimary else colors.canvas
    val fgColor = if (selected) colors.canvas else colors.textSecondary
    val borderColor = if (selected) colors.textPrimary else colors.hairlineStrong

    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 40.dp)
            .clip(CircleShape)
            .background(bgColor)
            .border(1.dp, borderColor, CircleShape)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (showAccentDot) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(FollowListRedDot)
            )
        }
        Text(
            text = label,
            style = TextStyle(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = fgColor,
            maxLines = 1
        )
    }
}

@Composable
private fun FollowListUserRow(
    user: SocialProfile,
    rowShape: RoundedCornerShape,
    onClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val resolvedName = user.displayName.ifBlank { "@${user.normalizedHandle}" }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clip(rowShape)
            .background(colors.canvas)
            .border(1.dp, colors.hairline, rowShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("follow_list_row_${user.normalizedHandle}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RemoteAvatarImage(
            avatarUrl = user.avatarUrl,
            customAvatarPath = null,
            avatarCacheVersion = 0L,
            fallbackLabel = resolvedName,
            forceCircular = true,
            contentDescription = resolvedName,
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
                    text = resolvedName,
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
                if (user.isFounder) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(FollowListRedDot.copy(alpha = 0.14f))
                            .border(1.dp, FollowListRedDot.copy(alpha = 0.45f), CircleShape)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = CodeveanIcons.CoreHex,
                            contentDescription = null,
                            tint = FollowListRedDot,
                            modifier = Modifier.size(9.dp)
                        )
                        Text(
                            text = stringResource(R.string.profile_founder_badge),
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.3.sp
                            ),
                            color = FollowListRedDot
                        )
                    }
                }
                if (user.resolvedIsMutual) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.hairlineStrong, CircleShape)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                            .testTag("follow_list_mutual_chip_${user.normalizedHandle}")
                    ) {
                        Text(
                            text = stringResource(R.string.social_badge_mutual),
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = 0.2.sp
                            ),
                            color = colors.textSecondary
                        )
                    }
                }
            }

            Text(
                text = "@${user.normalizedHandle}",
                style = TextStyle(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.5.sp
                ),
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textDim,
            modifier = Modifier.size(20.dp)
        )
    }
}
