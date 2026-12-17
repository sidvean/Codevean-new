package com.sidvean.codevean.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.runtime.ApkInstaller
import com.sidvean.codevean.core.data.runtime.AppUpdateInfo
import com.sidvean.codevean.core.data.runtime.AppUpdateManager
import com.sidvean.codevean.core.data.runtime.UpdateUiState
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.NewsreaderFontFamily
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.pillShape

/**
 * Editorial Carbon OLED / Ryoku Paper Main Page Update Popup.
 * Displays `Codevean vX.Y.Z` (Newsreader) + Red Dot `UPDATE READY` badge, structured
 * `WHAT'S NEW` and `WHAT'S FIXED` bullets, live inline download progress + percentage,
 * and `Later` / `Update Now` actions. Never renders raw commit hashes or workflow names.
 */
@Composable
fun AppUpdateSheet(
    state: UpdateUiState,
    onDismiss: () -> Unit,
    onStartUpdate: () -> Unit,
    onInstallDownloaded: () -> Unit,
    modifier: Modifier = Modifier
) {
    val info: AppUpdateInfo = when (state) {
        is UpdateUiState.UpdateAvailable -> state.info
        is UpdateUiState.Downloading -> state.info
        is UpdateUiState.ReadyToInstall -> state.info
        is UpdateUiState.Error -> state.info ?: return
        else -> return
    }
    val colors = LocalCodeveanColors.current
    val context = LocalContext.current
    val directInstallSupported = remember(context) { ApkInstaller.isDirectApkInstallSupported(context) }
    val isDownloading = state is UpdateUiState.Downloading

    val cleanWhatsNew = info.whatsNew.mapNotNull { AppUpdateManager.sanitizeOtaNoteLine(it) }
    val cleanWhatsFixed = info.whatsFixed.mapNotNull { AppUpdateManager.sanitizeOtaNoteLine(it) }
    val fallbackChangelog = info.changelog
        .lineSequence()
        .mapNotNull { AppUpdateManager.sanitizeOtaNoteLine(it) }
        .joinToString("\n") { "• $it" }
        .ifBlank { stringResource(R.string.update_sheet_notes_fallback) }

    Dialog(
        onDismissRequest = {
            if (!isDownloading) onDismiss()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !isDownloading,
            dismissOnClickOutside = !isDownloading
        )
    ) {
        Surface(
            color = colors.surface,
            contentColor = colors.textPrimary,
            shape = colors.cardShape,
            tonalElevation = 0.dp,
            shadowElevation = 24.dp,
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .widthIn(max = 500.dp)
                .border(1.dp, colors.hairlineStrong, colors.cardShape)
                .testTag("app_update_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp)
            ) {
                // Top pill badge + APK size row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        modifier = Modifier
                            .clip(colors.pillShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, colors.pillShape)
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        RedDotIndicator(size = 6.dp)
                        Text(
                            text = stringResource(R.string.update_sheet_badge),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                letterSpacing = 0.9.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 10.5.sp
                            ),
                            color = colors.textPrimary
                        )
                    }

                    if (info.apkSizeBytes > 0L) {
                        Text(
                            text = ApkInstaller.formatSize(info.apkSizeBytes),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp
                            ),
                            color = colors.textMuted
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Editorial Headline + icon
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(colors.innerCardShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, colors.innerCardShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.SystemUpdate,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Codevean v${info.remoteVersionName}",
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontFamily = NewsreaderFontFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 24.sp
                            ),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "v${info.currentVersionName} → v${info.remoteVersionName}",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = JetBrainsMonoFontFamily
                            ),
                            color = colors.textSecondary,
                            modifier = Modifier.testTag("update_sheet_version_delta")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                HairlineDivider()
                Spacer(modifier = Modifier.height(14.dp))

                // Release notes body (WHAT'S NEW + WHAT'S FIXED)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp, max = 250.dp)
                        .clip(colors.innerCardShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.innerCardShape)
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (cleanWhatsNew.isNotEmpty() || cleanWhatsFixed.isNotEmpty()) {
                        if (cleanWhatsNew.isNotEmpty()) {
                            UpdateNotesSection(
                                header = stringResource(R.string.update_sheet_changelog_label),
                                items = cleanWhatsNew,
                                accentBullets = true,
                                modifier = Modifier.testTag("update_sheet_whats_new_section")
                            )
                        }
                        if (cleanWhatsFixed.isNotEmpty()) {
                            UpdateNotesSection(
                                header = stringResource(R.string.update_sheet_whats_fixed_label),
                                items = cleanWhatsFixed,
                                accentBullets = false,
                                modifier = Modifier.testTag("update_sheet_whats_fixed_section")
                            )
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.update_sheet_changelog_label),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                letterSpacing = 0.8.sp,
                                fontSize = 10.5.sp
                            ),
                            color = colors.textMuted
                        )
                        Text(
                            text = fallbackChangelog,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = InterFontFamily,
                                lineHeight = 20.sp
                            ),
                            color = colors.textSecondary,
                            modifier = Modifier.testTag("update_sheet_changelog")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                when (state) {
                    is UpdateUiState.Downloading -> {
                        val percent = if (state.progress >= 0f) {
                            (state.progress * 100f).toInt().coerceIn(0, 100)
                        } else {
                            -1
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.update_sheet_downloading_label),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = InterFontFamily
                                ),
                                color = colors.textPrimary
                            )
                            val bytesLabel = if (state.totalBytes > 0L) {
                                "${ApkInstaller.formatSize(state.downloadedBytes)} / ${ApkInstaller.formatSize(state.totalBytes)}"
                            } else {
                                ApkInstaller.formatSize(state.downloadedBytes)
                            }
                            Text(
                                text = if (percent >= 0) "$percent% · $bytesLabel" else bytesLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily
                                ),
                                color = colors.textMuted,
                                modifier = Modifier.testTag("update_sheet_progress_text")
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        if (state.progress >= 0f) {
                            LinearProgressIndicator(
                                progress = { state.progress.coerceIn(0f, 1f) },
                                color = colors.accent,
                                trackColor = colors.surfaceMuted,
                                strokeCap = StrokeCap.Round,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .testTag("update_sheet_progress_bar")
                            )
                        } else {
                            LinearProgressIndicator(
                                color = colors.accent,
                                trackColor = colors.surfaceMuted,
                                strokeCap = StrokeCap.Round,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .testTag("update_sheet_progress_bar")
                            )
                        }
                    }

                    is UpdateUiState.ReadyToInstall -> {
                        val showPermissionWarning = !directInstallSupported || state.needsUnknownSourcesPermission
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.innerCardShape)
                                .background(colors.canvas)
                                .border(1.dp, colors.hairline, colors.innerCardShape)
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (showPermissionWarning) {
                                    Icons.Rounded.ErrorOutline
                                } else {
                                    Icons.Rounded.CheckCircle
                                },
                                contentDescription = null,
                                tint = if (showPermissionWarning) colors.warning else colors.success,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = when {
                                    !directInstallSupported ->
                                        stringResource(R.string.update_sheet_store_managed_hint)
                                    state.needsUnknownSourcesPermission ->
                                        stringResource(R.string.update_sheet_permission_hint)
                                    else ->
                                        stringResource(R.string.update_sheet_ready_hint)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SecondaryPillButton(
                                text = stringResource(R.string.update_sheet_later_cta),
                                onClick = onDismiss,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "update_sheet_later_button"
                            )
                            PrimaryPillButton(
                                text = if (directInstallSupported) {
                                    stringResource(R.string.update_sheet_install_now_cta)
                                } else {
                                    stringResource(R.string.update_sheet_share_apk_cta)
                                },
                                onClick = {
                                    if (directInstallSupported) {
                                        onInstallDownloaded()
                                    } else {
                                        ApkInstaller.shareApk(context, state.apkFile)
                                    }
                                },
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1.3f),
                                testTag = "update_sheet_install_button"
                            )
                        }
                    }

                    is UpdateUiState.Error -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(colors.innerCardShape)
                                .background(colors.canvas)
                                .border(1.dp, colors.hairline, colors.innerCardShape)
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = colors.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = state.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.error
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SecondaryPillButton(
                                text = stringResource(R.string.update_sheet_later_cta),
                                onClick = onDismiss,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "update_sheet_later_button"
                            )
                            PrimaryPillButton(
                                text = stringResource(R.string.update_sheet_retry_cta),
                                onClick = onStartUpdate,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1.3f),
                                testTag = "update_sheet_update_button"
                            )
                        }
                    }

                    else -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            SecondaryPillButton(
                                text = stringResource(R.string.update_sheet_later_cta),
                                onClick = onDismiss,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1f),
                                testTag = "update_sheet_later_button"
                            )
                            PrimaryPillButton(
                                text = stringResource(R.string.update_sheet_update_now_cta),
                                onClick = onStartUpdate,
                                minHeight = 48.dp,
                                modifier = Modifier.weight(1.3f),
                                testTag = "update_sheet_update_button"
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateNotesSection(
    header: String,
    items: List<String>,
    accentBullets: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = header,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                letterSpacing = 0.9.sp,
                fontWeight = FontWeight.SemiBold,
                fontSize = 10.5.sp
            ),
            color = if (accentBullets) colors.accent else colors.textMuted
        )
        items.forEach { bullet ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 7.dp)
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(if (accentBullets) colors.redDot else colors.textMuted)
                )
                Text(
                    text = bullet,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = InterFontFamily,
                        lineHeight = 19.sp
                    ),
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
