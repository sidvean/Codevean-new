package com.sidvean.codevean.feature.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PeopleOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.social.AdminLoginEvent
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.feature.projects.RemoteAvatarImage
import java.util.Locale

/**
 * Founder-only Live Logins feed inside [AdminToolsModalSheet].
 * Displays recent GitHub sign-ins with avatar, @handle / GitHub login, app version pill,
 * device model, relative timestamp, Refresh control, and Loading / Empty / Content / Error + Retry states.
 */
@Composable
internal fun FounderLiveLoginsPanel(
    state: AdminLiveLoginsUiState,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val nowMs = remember(state.lastRefreshedEpochMs, state.events.size) {
        System.currentTimeMillis()
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Panel header with Refresh button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RedDotIndicator(size = 6.dp)
                    Text(
                        text = stringResource(R.string.settings_admin_live_logins_eyebrow),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            letterSpacing = 1.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.textPrimary
                    )
                    if (state.events.isNotEmpty()) {
                        Text(
                            text = "· ${state.events.size}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp
                            ),
                            color = colors.textMuted
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.settings_admin_live_logins_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(colors.pillShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, colors.pillShape)
                    .clickable(
                        enabled = !state.isLoading,
                        role = Role.Button,
                        onClick = onRefresh
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("admin_live_logins_refresh_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (state.isLoading) {
                    CircularProgressIndicator(
                        color = colors.accent,
                        strokeWidth = 1.8.dp,
                        modifier = Modifier.size(14.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.settings_admin_live_logins_refresh_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = stringResource(R.string.settings_admin_live_logins_refresh),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp
                    ),
                    color = colors.textPrimary
                )
            }
        }

        // Inline non-blocking error banner if we already have cached events on screen
        if (!state.errorMessage.isNullOrBlank() && state.events.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(colors.innerCardShape)
                    .background(colors.accentSoft)
                    .border(1.dp, colors.accent.copy(alpha = 0.45f), colors.innerCardShape)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("admin_live_logins_inline_error"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = state.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        when {
            state.isLoading && state.events.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(colors.cardShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.cardShape)
                        .padding(vertical = 32.dp, horizontal = 20.dp)
                        .testTag("admin_live_logins_loading"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        color = colors.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = stringResource(R.string.settings_admin_live_logins_loading),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp
                        ),
                        color = colors.textSecondary
                    )
                }
            }

            !state.errorMessage.isNullOrBlank() && state.events.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(colors.cardShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.cardShape)
                        .padding(vertical = 24.dp, horizontal = 18.dp)
                        .testTag("admin_live_logins_error"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = stringResource(R.string.settings_admin_live_logins_error_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary
                    )
                    Text(
                        text = state.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    SecondaryPillButton(
                        text = stringResource(R.string.settings_admin_live_logins_retry),
                        onClick = onRefresh,
                        modifier = Modifier.testTag("admin_live_logins_retry_button")
                    )
                }
            }

            state.events.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(colors.cardShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.cardShape)
                        .padding(vertical = 28.dp, horizontal = 20.dp)
                        .testTag("admin_live_logins_empty"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PeopleOutline,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(26.dp)
                    )
                    Text(
                        text = stringResource(R.string.settings_admin_live_logins_empty_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary
                    )
                    Text(
                        text = stringResource(R.string.settings_admin_live_logins_empty_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary
                    )
                }
            }

            else -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(colors.cardShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.cardShape)
                        .testTag("admin_live_logins_list")
                ) {
                    state.events.forEachIndexed { index, event ->
                        if (index > 0) {
                            HairlineDivider()
                        }
                        FounderLiveLoginRow(
                            event = event,
                            nowMs = nowMs
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FounderLiveLoginRow(
    event: AdminLoginEvent,
    nowMs: Long
) {
    val colors = LocalCodeveanColors.current
    val versionPillLabel = remember(event.appVersion, event.versionCode) {
        val cleanVer = event.appVersion.trim().removePrefix("v").removePrefix("V")
        when {
            cleanVer.isNotEmpty() -> "v$cleanVer"
            event.versionCode > 0 -> "b${event.versionCode}"
            else -> "unknown"
        }
    }
    val deviceLine = remember(event.deviceModel, event.androidApi) {
        val model = event.deviceModel.trim().ifEmpty { "Android device" }
        if (event.androidApi > 0) "$model · API ${event.androidApi}" else model
    }
    val handleLine = remember(event.handle, event.githubLogin) {
        val handle = event.normalizedHandle
        val gh = event.githubLogin.trim().removePrefix("@")
        when {
            handle.isNotEmpty() && gh.isNotEmpty() && !handle.equals(gh, ignoreCase = true) ->
                "@$handle · gh:$gh"
            handle.isNotEmpty() -> "@$handle"
            gh.isNotEmpty() -> "@$gh"
            else -> "@unknown"
        }
    }
    val relativeTime = remember(event.createdAtEpochMs, nowMs) {
        formatRelativeLoginTimestamp(event.createdAtEpochMs, nowMs)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("admin_live_login_row_${event.id.ifBlank { event.githubId.toString() }}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RemoteAvatarImage(
            avatarUrl = event.avatarUrl.takeIf { it.isNotBlank() },
            fallbackLabel = event.resolvedDisplayName,
            forceCircular = true,
            contentDescription = event.displayHandle,
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .border(1.dp, colors.hairline, CircleShape)
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = event.resolvedDisplayName,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = handleLine,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.5.sp
                ),
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = deviceLine,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.5.sp
                ),
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(colors.pillShape)
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, colors.pillShape)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = versionPillLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textPrimary,
                    maxLines = 1
                )
            }
            Text(
                text = relativeTime,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.5.sp
                ),
                color = colors.textMuted,
                maxLines = 1
            )
        }
    }
}

internal fun formatRelativeLoginTimestamp(
    createdAtEpochMs: Long,
    nowEpochMs: Long = System.currentTimeMillis()
): String {
    if (createdAtEpochMs <= 0L) return "Unknown"
    val diffMs = (nowEpochMs - createdAtEpochMs).coerceAtLeast(0L)
    val seconds = diffMs / 1_000L
    if (seconds < 45L) return "Just now"
    val minutes = seconds / 60L
    if (minutes < 60L) return String.format(Locale.US, "%dm ago", minutes)
    val hours = minutes / 60L
    if (hours < 24L) return String.format(Locale.US, "%dh ago", hours)
    val days = hours / 24L
    if (days < 30L) return String.format(Locale.US, "%dd ago", days)
    val months = days / 30L
    return String.format(Locale.US, "%dmo ago", months)
}
