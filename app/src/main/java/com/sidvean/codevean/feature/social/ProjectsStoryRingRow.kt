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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import com.sidvean.codevean.core.data.social.SocialProfile
import com.sidvean.codevean.core.data.social.StoryAuthorRing
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.NewsreaderFontFamily
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.feature.projects.AccountConnectionsState
import com.sidvean.codevean.feature.projects.RemoteAvatarImage

private val StoryRedDot = Color(0xFFFF2A3C)

/**
 * Quiet, compact 24h Story Ring strip rendered ONLY on Projects Home (never inside Workspace).
 * Hidden cleanly when GitHub is not connected.
 */
@Composable
fun ProjectsStoryRingRow(
    account: AccountConnectionsState,
    storyRings: List<StoryAuthorRing>,
    onCreateStoryClick: () -> Unit,
    onOpenRingClick: (StoryAuthorRing) -> Unit,
    onOpenFindOrScanClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!account.isGitHubConnected) return

    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val ownRing = remember(storyRings) { storyRings.firstOrNull { it.isOwnRing } }
    val followedRings = remember(storyRings) { storyRings.filterNot { it.isOwnRing } }

    LazyRow(
        modifier = modifier
            .fillMaxWidth()
            .testTag("projects_story_ring_row"),
        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 1. Own Story ("+ Story" or active own ring with subtle Red Dot border)
        item(key = "story_ring_self") {
            Column(
                modifier = Modifier
                    .width(66.dp)
                    .clickable(role = Role.Button) {
                        haptics.navTick()
                        if (ownRing != null) {
                            onOpenRingClick(ownRing)
                        } else {
                            onCreateStoryClick()
                        }
                    }
                    .testTag("story_ring_self_item"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier.size(56.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val borderColor = if (ownRing != null) StoryRedDot else colors.hairlineStrong
                    val borderWidth = if (ownRing != null) 2.dp else 1.dp
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(CircleShape)
                            .border(borderWidth, borderColor, CircleShape)
                            .padding(3.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        RemoteAvatarImage(
                            avatarUrl = account.resolvedRemoteAvatarUrl,
                            customAvatarPath = account.resolvedCustomAvatarPath,
                            avatarCacheVersion = account.customAvatarUpdatedAtMs,
                            fallbackLabel = account.resolvedDisplayName,
                            forceCircular = true,
                            contentDescription = stringResource(R.string.social_story_add_cd),
                            modifier = Modifier.size(46.dp)
                        )
                    }
                    // Tiny "+" badge so user can always post a new story even when own ring is active
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 1.dp, y = 1.dp)
                            .minimumInteractiveComponentSize()
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(StoryRedDot)
                            .border(1.5.dp, colors.canvas, CircleShape)
                            .clickable(role = Role.Button) {
                                haptics.navTick()
                                onCreateStoryClick()
                            }
                            .testTag("story_ring_add_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = stringResource(R.string.social_story_add_cd),
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
                Text(
                    text = if (ownRing != null) {
                        stringResource(R.string.social_story_yours)
                    } else {
                        stringResource(R.string.social_story_add_label)
                    },
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }

        // 2. Followed developers with active 24h stories
        items(
            items = followedRings,
            key = { "ring_${it.authorGithubId}_${it.authorHandle}" }
        ) { ring ->
            Column(
                modifier = Modifier
                    .width(66.dp)
                    .clickable(role = Role.Button) {
                        haptics.navTick()
                        onOpenRingClick(ring)
                    }
                    .testTag("story_ring_item_${ring.authorHandle}"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                val ringBorderColor = if (ring.hasUnviewed) StoryRedDot else colors.hairlineStrong
                val ringBorderWidth = if (ring.hasUnviewed) 2.dp else 1.2.dp
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .border(ringBorderWidth, ringBorderColor, CircleShape)
                        .padding(3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    RemoteAvatarImage(
                        avatarUrl = ring.authorAvatarUrl,
                        customAvatarPath = null,
                        avatarCacheVersion = 0L,
                        fallbackLabel = ring.authorDisplayName.ifBlank { ring.authorHandle },
                        forceCircular = true,
                        contentDescription = ring.authorHandle,
                        modifier = Modifier.size(46.dp)
                    )
                }
                Text(
                    text = ring.authorHandle,
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp,
                        fontWeight = if (ring.hasUnviewed) FontWeight.SemiBold else FontWeight.Normal
                    ),
                    color = if (ring.hasUnviewed) colors.textPrimary else colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }

        // 3. Subtle "Find / Scan" button at end of row
        item(key = "story_ring_find_scan") {
            Column(
                modifier = Modifier
                    .width(64.dp)
                    .clickable(role = Role.Button) {
                        haptics.navTick()
                        onOpenFindOrScanClick()
                    }
                    .testTag("story_ring_find_scan_button"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(colors.surface)
                        .border(1.dp, colors.hairlineStrong, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QrCodeScanner,
                        contentDescription = stringResource(R.string.social_find_scan_cd),
                        tint = colors.textSecondary,
                        modifier = Modifier.size(21.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.social_find_scan_label),
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp
                    ),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

/**
 * Quiet Developer Search & QR Scanner launcher sheet ("Find / Scan").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FindDeveloperSheet(
    query: String,
    results: List<SocialProfile>,
    following: List<SocialProfile>,
    isSearching: Boolean,
    errorMessage: String?,
    onQueryChanged: (String) -> Unit,
    onSelectHandle: (String) -> Unit,
    onScanQrClick: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetShape = remember(colors.isPaperTheme) {
        if (colors.isPaperTheme) RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)
        else RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = sheetShape,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        modifier = Modifier.testTag("find_developer_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.social_find_sheet_title),
                    style = TextStyle(
                        fontFamily = NewsreaderFontFamily,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textPrimary
                )
                OutlinedButton(
                    onClick = {
                        haptics.navTick()
                        onScanQrClick()
                    },
                    shape = colors.pillShape,
                    border = BorderStroke(1.dp, StoryRedDot.copy(alpha = 0.45f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 38.dp)
                        .testTag("find_sheet_scan_qr_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QrCodeScanner,
                        contentDescription = null,
                        tint = StoryRedDot,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.social_qr_scan),
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = StoryRedDot
                    )
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = onQueryChanged,
                singleLine = true,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                },
                placeholder = {
                    Text(
                        text = stringResource(R.string.social_find_placeholder),
                        color = colors.textMuted
                    )
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.hairlineStrong,
                    unfocusedBorderColor = colors.hairline,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    cursorColor = StoryRedDot
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("find_developer_query_input")
            )

            val trimmed = query.trim().removePrefix("@")
            val displayedProfiles = if (trimmed.length >= 2) results else following

            if (isSearching) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = StoryRedDot,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(22.dp)
                    )
                }
            } else if (!errorMessage.isNullOrBlank() && trimmed.length >= 2) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                if (trimmed.length < 2 && following.isNotEmpty()) {
                    Text(
                        text = "FOLLOWING",
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.sp
                        ),
                        color = colors.textMuted
                    )
                }
                if (displayedProfiles.isEmpty() && trimmed.length >= 2) {
                    // Allow jumping directly to an exact @handle even if search index is warming up
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, RoundedCornerShape(14.dp))
                            .clickable(role = Role.Button) {
                                onSelectHandle(trimmed)
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .testTag("find_open_direct_handle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Open @$trimmed",
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = colors.textPrimary
                        )
                        Text(
                            text = "View Profile",
                            style = MaterialTheme.typography.labelMedium,
                            color = StoryRedDot
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(240.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            items = displayedProfiles,
                            key = { "${it.githubId}_${it.normalizedHandle}" }
                        ) { dev ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(colors.canvas)
                                    .border(1.dp, colors.hairline, RoundedCornerShape(14.dp))
                                    .clickable(role = Role.Button) {
                                        haptics.navTick()
                                        onSelectHandle(dev.normalizedHandle)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("find_result_${dev.normalizedHandle}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                RemoteAvatarImage(
                                    avatarUrl = dev.avatarUrl,
                                    customAvatarPath = null,
                                    avatarCacheVersion = 0L,
                                    fallbackLabel = dev.displayName.ifBlank { dev.normalizedHandle },
                                    forceCircular = true,
                                    contentDescription = dev.normalizedHandle,
                                    modifier = Modifier.size(38.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = dev.displayName.ifBlank { "@${dev.normalizedHandle}" },
                                            style = MaterialTheme.typography.bodyMedium.copy(
                                                fontWeight = FontWeight.SemiBold
                                            ),
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (dev.isFounder) {
                                            Icon(
                                                imageVector = CodeveanIcons.CoreHex,
                                                contentDescription = null,
                                                tint = StoryRedDot,
                                                modifier = Modifier.size(12.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = "@${dev.normalizedHandle} · github/${dev.githubLogin}",
                                        style = TextStyle(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 11.sp
                                        ),
                                        color = colors.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}
