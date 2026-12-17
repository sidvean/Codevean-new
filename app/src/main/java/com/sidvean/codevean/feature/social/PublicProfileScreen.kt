package com.sidvean.codevean.feature.social

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.remote.GitHubRepoDto
import com.sidvean.codevean.core.data.social.BioLinkSanitizer
import com.sidvean.codevean.core.data.social.SocialProfile
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.NewsreaderFontFamily
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.feature.projects.RemoteAvatarImage
import com.sidvean.codevean.feature.projects.formatGitHubStars
import java.util.Locale

private val SocialRedDot = Color(0xFFFF2A3C)

internal fun canShowPublicProfileModerationActions(
    isSelf: Boolean,
    isGitHubConnected: Boolean
): Boolean = !isSelf && isGitHubConnected

/**
 * Public developer profile screen (`public_profile/{handle}`).
 *
 * Anti-impersonation & safety rules:
 * - Always renders the OAuth-verified GitHub `@login` directly underneath the display handle.
 * - Renders the `#FF2A3C` Founder badge ONLY when server-verified (`profile.isFounder == true`).
 * - Bio links are sanitized via [BioLinkSanitizer] so ONLY `https://github.com/...` URLs are clickable.
 * - Public GitHub repos are fetched live via GitHub API with 1-tap "Inspect / Clone into Codevean".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PublicProfileScreen(
    uiState: PublicProfileUiState,
    ownGitHubLogin: String?,
    isGitHubConnected: Boolean,
    onNavigateBack: () -> Unit,
    onRetry: () -> Unit,
    onToggleFollow: () -> Unit,
    onShareQr: (SocialProfile) -> Unit,
    onBlockUser: () -> Unit,
    onUnblockUser: () -> Unit,
    onReportUser: (reason: String) -> Unit,
    onCloneRepo: (GitHubRepoDto) -> Unit,
    onFollowersClick: (String) -> Unit = {},
    onFollowingClick: (String) -> Unit = {},
    isStoriesHiddenFromUser: Boolean = false,
    isStoryHideBusy: Boolean = false,
    onToggleHideStories: () -> Unit = {},
    onConnectGitHub: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val context = LocalContext.current
    val cardShape = remember(colors.isPaperTheme) {
        if (colors.isPaperTheme) RoundedCornerShape(6.dp) else RoundedCornerShape(18.dp)
    }

    var menuExpanded by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }
    var reportReason by remember { mutableStateOf("") }

    val profile = uiState.profile
    val isSelf = profile != null &&
        !ownGitHubLogin.isNullOrBlank() &&
        profile.githubLogin.equals(ownGitHubLogin, ignoreCase = true)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .statusBarsPadding()
            .testTag("public_profile_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.testTag("public_profile_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.core_back_cd),
                        tint = colors.textPrimary
                    )
                }
                Text(
                    text = profile?.let { "@${it.normalizedHandle}" }
                        ?: "@${uiState.requestedHandle.removePrefix("@")}",
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (profile != null) {
                    IconButton(
                        onClick = {
                            haptics.navTick()
                            onShareQr(profile)
                        },
                        modifier = Modifier.testTag("public_profile_qr_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QrCode2,
                            contentDescription = stringResource(R.string.social_qr_open_cd),
                            tint = colors.textSecondary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("public_profile_more_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = stringResource(R.string.workspace_more_actions_cd),
                                tint = colors.textSecondary
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            modifier = Modifier.background(colors.surfaceElevated)
                        ) {
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.QrCode2,
                                        contentDescription = null,
                                        tint = colors.textPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = stringResource(R.string.social_menu_share_qr),
                                        color = colors.textPrimary
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onShareQr(profile)
                                },
                                modifier = Modifier.testTag("public_profile_menu_share_qr")
                            )
                            if (canShowPublicProfileModerationActions(isSelf = isSelf, isGitHubConnected = isGitHubConnected)) {
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (isStoriesHiddenFromUser) {
                                                Icons.Outlined.Visibility
                                            } else {
                                                Icons.Outlined.VisibilityOff
                                            },
                                            contentDescription = null,
                                            tint = colors.textPrimary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    text = {
                                        Text(
                                            text = stringResource(
                                                if (isStoriesHiddenFromUser) {
                                                    R.string.social_menu_unhide_stories_from
                                                } else {
                                                    R.string.social_menu_hide_stories_from
                                                },
                                                profile.normalizedHandle
                                            ),
                                            color = colors.textPrimary
                                        )
                                    },
                                    enabled = !isStoryHideBusy,
                                    onClick = {
                                        menuExpanded = false
                                        haptics.navTick()
                                        onToggleHideStories()
                                    },
                                    modifier = Modifier.testTag("public_profile_menu_hide_stories")
                                )
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.Block,
                                            contentDescription = null,
                                            tint = colors.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    text = {
                                        Text(
                                            text = stringResource(
                                                if (uiState.isBlocked) R.string.social_menu_unblock_user
                                                else R.string.social_menu_block_user
                                            ),
                                            color = colors.error
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        if (uiState.isBlocked) onUnblockUser() else onBlockUser()
                                    },
                                    modifier = Modifier.testTag("public_profile_menu_block")
                                )
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.Flag,
                                            contentDescription = null,
                                            tint = colors.textPrimary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    text = {
                                        Text(
                                            text = stringResource(R.string.social_menu_report),
                                            color = colors.textPrimary
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        reportReason = ""
                                        showReportDialog = true
                                    },
                                    modifier = Modifier.testTag("public_profile_menu_report")
                                )
                            }
                        }
                    }
                }
            }
            HairlineDivider()

            when {
                uiState.isLoading && profile == null -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = SocialRedDot,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                profile == null -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = uiState.errorMessage ?: stringResource(R.string.social_profile_not_found),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        OutlinedButton(
                            onClick = onRetry,
                            shape = colors.pillShape,
                            border = BorderStroke(1.dp, colors.hairlineStrong),
                            modifier = Modifier.testTag("public_profile_retry_button")
                        ) {
                            Text(
                                text = stringResource(R.string.social_retry_cta),
                                color = colors.textPrimary
                            )
                        }
                    }
                }

                else -> {
                    val pinnedSet = remember(profile.pinnedRepos) {
                        profile.pinnedRepos.map { it.trim().lowercase(Locale.US) }.toSet()
                    }
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding()
                            .testTag("public_profile_content_list"),
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = 16.dp,
                            bottom = 32.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        item(key = "public_profile_hero") {
                            PublicProfileHeroCard(
                                profile = profile,
                                isSelf = isSelf,
                                isFromCache = uiState.isFromCache,
                                isFollowBusy = uiState.isFollowBusy,
                                isBlocked = uiState.isBlocked,
                                isGitHubConnected = isGitHubConnected,
                                cardShape = cardShape,
                                onToggleFollow = {
                                    haptics.navTick()
                                    onToggleFollow()
                                },
                                onFollowersClick = {
                                    haptics.navTick()
                                    onFollowersClick(profile.normalizedHandle)
                                },
                                onFollowingClick = {
                                    haptics.navTick()
                                    onFollowingClick(profile.normalizedHandle)
                                },
                                onOpenGitHubLink = { url ->
                                    if (BioLinkSanitizer.isAllowedGitHubUrl(url)) {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                        }
                                    }
                                },
                                onConnectGitHub = {
                                    haptics.navTick()
                                    onConnectGitHub()
                                },
                                onUnblockUser = {
                                    haptics.navTick()
                                    onUnblockUser()
                                }
                            )
                        }

                        if (!uiState.isBlocked) {
                            // Repos header
                            item(key = "public_profile_repos_header") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.social_public_repos_header).uppercase(Locale.US),
                                        style = TextStyle(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            letterSpacing = 1.1.sp
                                        ),
                                        color = colors.textMuted
                                    )
                                    if (uiState.isLoadingRepos) {
                                        CircularProgressIndicator(
                                            color = SocialRedDot,
                                            strokeWidth = 1.8.dp,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    } else {
                                        Text(
                                            text = "${uiState.repos.size} PUBLIC",
                                            style = TextStyle(
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontSize = 10.5.sp
                                            ),
                                            color = colors.textMuted
                                        )
                                    }
                                }
                            }

                            if (!uiState.isLoadingRepos && uiState.repos.isEmpty()) {
                                item(key = "public_profile_repos_empty") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(cardShape)
                                            .background(colors.surface)
                                            .border(1.dp, colors.hairline, cardShape)
                                            .padding(18.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = stringResource(R.string.social_public_repos_empty),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = colors.textMuted
                                        )
                                    }
                                }
                            } else {
                                items(
                                    items = uiState.repos,
                                    key = { it.id }
                                ) { repo ->
                                    val isPinned = repo.fullName.lowercase(Locale.US) in pinnedSet ||
                                        repo.name.lowercase(Locale.US) in pinnedSet
                                    PublicRepoCard(
                                        repo = repo,
                                        isPinned = isPinned,
                                        cardShape = cardShape,
                                        onCloneClick = {
                                            haptics.navTick()
                                            onCloneRepo(repo)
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

    if (showReportDialog && profile != null) {
        AlertDialog(
            onDismissRequest = { showReportDialog = false },
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            shape = colors.cardShape,
            title = {
                Text(
                    text = stringResource(R.string.social_report_dialog_title),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                OutlinedTextField(
                    value = reportReason,
                    onValueChange = { reportReason = it.take(240) },
                    label = { Text(stringResource(R.string.social_report_reason_label)) },
                    placeholder = { Text(stringResource(R.string.social_report_reason_placeholder)) },
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("public_profile_report_reason_input")
                )
            },
            dismissButton = {
                TextButton(onClick = { showReportDialog = false }) {
                    Text(stringResource(R.string.account_sign_out_cancel), color = colors.textMuted)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showReportDialog = false
                        onReportUser(reportReason.ifBlank { "Abuse or impersonation" })
                    },
                    modifier = Modifier.testTag("public_profile_report_confirm_button")
                ) {
                    Text(
                        text = stringResource(R.string.social_menu_report),
                        color = SocialRedDot,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PublicProfileHeroCard(
    profile: SocialProfile,
    isSelf: Boolean,
    isFromCache: Boolean,
    isFollowBusy: Boolean,
    isBlocked: Boolean,
    isGitHubConnected: Boolean,
    cardShape: RoundedCornerShape,
    onToggleFollow: () -> Unit,
    onFollowersClick: () -> Unit,
    onFollowingClick: () -> Unit,
    onOpenGitHubLink: (String) -> Unit,
    onConnectGitHub: () -> Unit = {},
    onUnblockUser: () -> Unit = {}
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, cardShape)
            .padding(horizontal = 20.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        RemoteAvatarImage(
            avatarUrl = profile.avatarUrl,
            customAvatarPath = null,
            avatarCacheVersion = 0L,
            fallbackLabel = profile.displayName.ifBlank { profile.normalizedHandle },
            forceCircular = true,
            contentDescription = profile.displayName,
            modifier = Modifier
                .size(84.dp)
                .border(1.5.dp, colors.hairlineStrong, CircleShape)
        )

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = profile.displayName.ifBlank { "@${profile.normalizedHandle}" },
            style = TextStyle(
                fontFamily = NewsreaderFontFamily,
                fontSize = 25.sp,
                lineHeight = 30.sp,
                fontWeight = FontWeight.Medium
            ),
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("public_profile_display_name")
        )

        Spacer(modifier = Modifier.height(4.dp))

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "@${profile.normalizedHandle}",
                style = TextStyle(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.textSecondary,
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .testTag("public_profile_handle")
            )
            // Server-verified Founder badge ONLY
            if (profile.isFounder) {
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .clip(CircleShape)
                        .background(SocialRedDot.copy(alpha = 0.14f))
                        .border(1.dp, SocialRedDot.copy(alpha = 0.45f), CircleShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                        .testTag("public_profile_founder_badge"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = CodeveanIcons.CoreHex,
                        contentDescription = null,
                        tint = SocialRedDot,
                        modifier = Modifier.size(11.dp)
                    )
                    Text(
                        text = stringResource(R.string.profile_founder_badge),
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.4.sp
                        ),
                        color = SocialRedDot
                    )
                }
            }
            if (!isSelf && !isBlocked) {
                if (profile.resolvedIsMutual) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .clip(CircleShape)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.hairlineStrong, CircleShape)
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                            .testTag("public_profile_mutual_badge"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(SocialRedDot)
                        )
                        Text(
                            text = stringResource(R.string.social_badge_mutual),
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.3.sp
                            ),
                            color = colors.textPrimary
                        )
                    }
                } else if (profile.followsYou) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .clip(CircleShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, CircleShape)
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                            .testTag("public_profile_follows_you_badge")
                    ) {
                        Text(
                            text = stringResource(R.string.social_badge_follows_you),
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = 0.2.sp
                            ),
                            color = colors.textMuted
                        )
                    }
                }
            }
        }

        // OAuth-verified GitHub @login directly underneath (anti-impersonation)
        if (profile.githubLogin.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.testTag("public_profile_verified_github")
            ) {
                Icon(
                    imageVector = CodeveanIcons.GitBranch,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    text = "github.com/${profile.githubLogin}",
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.5.sp
                    ),
                    color = colors.textMuted
                )
            }
        }

        // Bio with ONLY https://github.com/... clickable links
        if (profile.bio.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            val bioSegments = remember(profile.bio) { BioLinkSanitizer.parseBioSegments(profile.bio) }
            val annotatedBio = remember(bioSegments, colors.textSecondary) {
                buildAnnotatedString {
                    bioSegments.forEach { seg ->
                        if (seg.clickableUrl != null) {
                            val start = length
                            append(seg.text)
                            addStyle(
                                style = SpanStyle(
                                    color = SocialRedDot,
                                    textDecoration = TextDecoration.Underline
                                ),
                                start = start,
                                end = length
                            )
                            addStringAnnotation(
                                tag = "GITHUB_URL",
                                annotation = seg.clickableUrl,
                                start = start,
                                end = length
                            )
                        } else {
                            append(seg.text)
                        }
                    }
                }
            }
            @Suppress("DEPRECATION")
            ClickableText(
                text = annotatedBio,
                style = TextStyle(
                    fontFamily = InterFontFamily,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center
                ),
                onClick = { offset ->
                    annotatedBio.getStringAnnotations(tag = "GITHUB_URL", start = offset, end = offset)
                        .firstOrNull()
                        ?.item
                        ?.let(onOpenGitHubLink)
                },
                modifier = Modifier
                    .padding(horizontal = 6.dp)
                    .testTag("public_profile_bio")
            )
        }

        // Stack chips
        if (profile.languages.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                profile.languages.forEach { lang ->
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairlineStrong, CircleShape)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = lang,
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.textSecondary
                        )
                    }
                }
            }
        }

        if (!isBlocked) {
            Spacer(modifier = Modifier.height(6.dp))

            // Tappable Followers / Following compact counts + cached indicator
            val followersStatCd = stringResource(R.string.social_followers_stat_cd)
            val followingStatCd = stringResource(R.string.social_following_stat_cd)
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onFollowersClick)
                        .semantics { contentDescription = "$followersStatCd: ${profile.followersCount}" }
                        .padding(horizontal = 10.dp, vertical = 12.dp)
                        .testTag("public_profile_followers_stat"),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${profile.followersCount}",
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = colors.textPrimary
                        )
                        Text(
                            text = "followers",
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.textMuted
                        )
                    }
                }
                Text(
                    text = "·",
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.sp
                    ),
                    color = colors.textDim
                )
                Box(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onFollowingClick)
                        .semantics { contentDescription = "$followingStatCd: ${profile.followingCount}" }
                        .padding(horizontal = 10.dp, vertical = 12.dp)
                        .testTag("public_profile_following_stat"),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${profile.followingCount}",
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = colors.textPrimary
                        )
                        Text(
                            text = "following",
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.textMuted
                        )
                    }
                }
                if (isFromCache) {
                    Text(
                        text = "· Cached",
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp
                        ),
                        color = colors.textDim
                    )
                }
            }
        }

        if (isBlocked) {
            Spacer(modifier = Modifier.height(14.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.canvas)
                    .border(1.dp, colors.error.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                    .padding(14.dp)
                    .testTag("public_profile_blocked_banner"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Block,
                        contentDescription = null,
                        tint = colors.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.social_profile_blocked_title, profile.normalizedHandle),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    text = stringResource(R.string.social_profile_blocked_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    textAlign = TextAlign.Center
                )
                OutlinedButton(
                    onClick = onUnblockUser,
                    shape = colors.pillShape,
                    border = BorderStroke(1.dp, colors.hairlineStrong),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colors.surface,
                        contentColor = colors.textPrimary
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("public_profile_unblock_button")
                ) {
                    Text(
                        text = stringResource(R.string.social_menu_unblock_user),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        } else if (!isSelf && isGitHubConnected) {
            Spacer(modifier = Modifier.height(10.dp))
            if (profile.isFollowing) {
                OutlinedButton(
                    onClick = onToggleFollow,
                    enabled = !isFollowBusy,
                    shape = colors.pillShape,
                    border = BorderStroke(1.dp, colors.hairlineStrong),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colors.canvas,
                        contentColor = colors.textPrimary
                    ),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 148.dp, minHeight = 48.dp)
                        .testTag("public_profile_follow_button")
                ) {
                    if (isFollowBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 1.8.dp,
                            color = colors.textPrimary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.social_following_cta),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            } else {
                Button(
                    onClick = onToggleFollow,
                    enabled = !isFollowBusy,
                    shape = colors.pillShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SocialRedDot,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 148.dp, minHeight = 48.dp)
                        .testTag("public_profile_follow_button")
                ) {
                    if (isFollowBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(15.dp),
                            strokeWidth = 1.8.dp,
                            color = Color.White
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.PersonAdd,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                if (profile.followsYou) R.string.social_follow_back_cta
                                else R.string.social_follow_cta
                            ),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        } else if (!isSelf && !isGitHubConnected) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(colors.pillShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairlineStrong, colors.pillShape)
                    .clickable(role = Role.Button, onClick = onConnectGitHub)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .testTag("public_profile_connect_github_pill"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = CodeveanIcons.GitBranch,
                    contentDescription = null,
                    tint = SocialRedDot,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = stringResource(R.string.social_connect_github_to_follow_or_star),
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textSecondary
                )
            }
        }
    }
}

@Composable
private fun PublicRepoCard(
    repo: GitHubRepoDto,
    isPinned: Boolean,
    cardShape: RoundedCornerShape,
    onCloneClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(colors.surface)
            .border(
                width = 1.dp,
                color = if (isPinned) SocialRedDot.copy(alpha = 0.35f) else colors.hairline,
                shape = cardShape
            )
            .padding(14.dp)
            .testTag("public_repo_card_${repo.name}"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = repo.name,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isPinned) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(SocialRedDot.copy(alpha = 0.14f))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "PINNED",
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = SocialRedDot
                        )
                    }
                }
            }
            if (repo.stargazersCount > 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.StarOutline,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = formatGitHubStars(repo.stargazersCount),
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp
                        ),
                        color = colors.textMuted
                    )
                }
            }
        }

        if (!repo.description.isNullOrBlank()) {
            Text(
                text = repo.description,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!repo.language.isNullOrBlank()) {
                    Text(
                        text = repo.language,
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp
                        ),
                        color = colors.textMuted
                    )
                }
                Text(
                    text = repo.defaultBranch.ifBlank { "main" },
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp
                    ),
                    color = colors.textDim
                )
            }

            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = 36.dp)
                    .clip(colors.pillShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairlineStrong, colors.pillShape)
                    .clickable(role = Role.Button, onClick = onCloneClick)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("public_repo_clone_${repo.name}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    tint = colors.textPrimary,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = stringResource(R.string.social_clone_into_codevean),
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textPrimary
                )
            }
        }
    }
}
