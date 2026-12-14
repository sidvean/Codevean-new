package com.sidvean.codevean.feature.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.inputShape
import com.sidvean.codevean.core.designsystem.pillShape

/**
 * Founder-only "Broadcast Announcement" card rendered inside [AdminToolsModalSheet]
 * strictly when `isFounderAccount` is `true`.
 */
@Composable
internal fun FounderBroadcastAnnouncementCard(
    state: AdminAnnouncementUiState,
    onTitleChanged: (String) -> Unit,
    onMessageChanged: (String) -> Unit,
    onCtaLabelChanged: (String) -> Unit,
    onCtaUrlChanged: (String) -> Unit,
    onSendAnnouncement: () -> Unit,
    onClearAnnouncement: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val canSend = !state.isBusy && state.title.isNotBlank() && state.message.isNotBlank()

    Column(
        modifier = modifier
            .clip(colors.cardShape)
            .background(colors.canvas)
            .border(1.dp, colors.hairline, colors.cardShape)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_admin_announcement_title),
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier
                    .clip(colors.chipShape)
                    .background(colors.surface)
                    .border(1.dp, colors.hairline, colors.chipShape)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(colors.redDot)
                )
                Text(
                    text = stringResource(R.string.settings_admin_runner_telemetry_founder_pill),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textPrimary,
                    maxLines = 1
                )
            }
        }

        // Title input
        AnnouncementFieldInput(
            label = stringResource(R.string.settings_admin_announcement_field_title),
            placeholder = stringResource(R.string.settings_admin_announcement_field_title_placeholder),
            value = state.title,
            onValueChange = onTitleChanged,
            enabled = !state.isBusy,
            singleLine = true,
            testTag = "admin_announcement_title_input"
        )

        // Message input
        AnnouncementFieldInput(
            label = stringResource(R.string.settings_admin_announcement_field_message),
            placeholder = stringResource(R.string.settings_admin_announcement_field_message_placeholder),
            value = state.message,
            onValueChange = onMessageChanged,
            enabled = !state.isBusy,
            singleLine = false,
            minLines = 2,
            maxLines = 4,
            testTag = "admin_announcement_message_input"
        )

        // Optional CTA Label + HTTPS URL
        AnnouncementFieldInput(
            label = stringResource(R.string.settings_admin_announcement_field_cta_label),
            placeholder = stringResource(R.string.settings_admin_announcement_field_cta_label_placeholder),
            value = state.ctaLabel,
            onValueChange = onCtaLabelChanged,
            enabled = !state.isBusy,
            singleLine = true,
            testTag = "admin_announcement_cta_label_input"
        )

        AnnouncementFieldInput(
            label = stringResource(R.string.settings_admin_announcement_field_cta_url),
            placeholder = stringResource(R.string.settings_admin_announcement_field_cta_url_placeholder),
            value = state.ctaUrl,
            onValueChange = onCtaUrlChanged,
            enabled = !state.isBusy,
            singleLine = true,
            monospace = true,
            keyboardType = KeyboardType.Uri,
            testTag = "admin_announcement_cta_url_input"
        )

        if (!state.statusMessage.isNullOrBlank()) {
            val statusColor = if (state.isError) colors.error else colors.success
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(colors.innerCardShape)
                    .background(colors.surface)
                    .border(1.dp, statusColor.copy(alpha = 0.45f), colors.innerCardShape)
                    .padding(horizontal = 12.dp, vertical = 9.dp)
                    .testTag("admin_announcement_status_message")
            ) {
                Text(
                    text = state.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColor
                )
            }
        }

        // Red Dot Send Announcement primary CTA + Clear Active secondary button
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val sendShape = colors.pillShape
            Row(
                modifier = Modifier
                    .weight(1.35f)
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(sendShape)
                    .background(if (canSend) colors.redDot else colors.redDot.copy(alpha = 0.35f))
                    .clickable(
                        enabled = canSend,
                        role = Role.Button,
                        onClick = onSendAnnouncement
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("admin_announcement_send_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
            ) {
                if (state.isPublishing) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Text(
                    text = stringResource(
                        if (state.isPublishing) {
                            R.string.settings_admin_announcement_sending_cta
                        } else {
                            R.string.settings_admin_announcement_send_cta
                        }
                    ),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            SecondaryPillButton(
                text = stringResource(
                    if (state.isClearing) {
                        R.string.settings_admin_announcement_clearing_cta
                    } else {
                        R.string.settings_admin_announcement_clear_cta
                    }
                ),
                onClick = onClearAnnouncement,
                enabled = !state.isBusy,
                minHeight = 48.dp,
                modifier = Modifier.weight(1f),
                testTag = "admin_announcement_clear_button"
            )
        }
    }
}

@Composable
private fun AnnouncementFieldInput(
    label: String,
    placeholder: String,
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    singleLine: Boolean,
    minLines: Int = 1,
    maxLines: Int = 1,
    monospace: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.5.sp
            ),
            color = colors.textMuted
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = if (singleLine) 44.dp else 68.dp)
                .clip(colors.inputShape)
                .background(colors.surface)
                .border(1.dp, colors.hairline, colors.inputShape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = if (monospace) JetBrainsMonoFontFamily else MaterialTheme.typography.bodySmall.fontFamily
                    ),
                    color = colors.textDim
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = singleLine,
                minLines = if (singleLine) 1 else minLines,
                maxLines = if (singleLine) 1 else maxLines,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                textStyle = MaterialTheme.typography.bodySmall.copy(
                    color = colors.textPrimary,
                    fontFamily = if (monospace) JetBrainsMonoFontFamily else MaterialTheme.typography.bodySmall.fontFamily,
                    lineHeight = 19.sp
                ),
                cursorBrush = SolidColor(colors.redDot),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(testTag)
            )
        }
    }
}
