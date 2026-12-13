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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.runtime.ApkInstaller
import com.sidvean.codevean.core.data.runtime.AppUpdateInfo
import com.sidvean.codevean.core.data.runtime.UpdateUiState
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.sheetTopShape

/**
 * Carbon + Red Dot OLED bottom sheet for in-app OTA updates.
 * Displays `vCurrent -> vNew`, commit changelog, "Later" / "Update Now" actions,
 * and transforms cleanly into a live byte-progress download bar and 1-tap installer.
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    val isDownloading = state is UpdateUiState.Downloading
    val latestIsDownloading by rememberUpdatedState(isDownloading)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue ->
            !latestIsDownloading || targetValue != SheetValue.Hidden
        }
    )

    ModalBottomSheet(
        onDismissRequest = {
            if (!isDownloading) onDismiss()
        },
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = !isDownloading
        ),
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = colors.sheetTopShape,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.hairline)
            )
        },
        modifier = modifier.testTag("app_update_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp)
        ) {
            // Badge row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RedDotIndicator(size = 7.dp)
                Text(
                    text = stringResource(R.string.update_sheet_badge),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = RobotoMonoFontFamily,
                        letterSpacing = 1.1.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = colors.textMuted
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Headline + icon
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(colors.innerCardShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.innerCardShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SystemUpdate,
                        contentDescription = null,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.update_sheet_title),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val sizeSuffix = if (info.apkSizeBytes > 0L) {
                        " · ${ApkInstaller.formatSize(info.apkSizeBytes)}"
                    } else {
                        ""
                    }
                    Text(
                        text = "v${info.currentVersionName} → v${info.remoteVersionName}$sizeSuffix",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = RobotoMonoFontFamily
                        ),
                        color = colors.textSecondary,
                        modifier = Modifier.testTag("update_sheet_version_delta")
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            HairlineDivider()
            Spacer(modifier = Modifier.height(14.dp))

            // Changelog box
            Text(
                text = stringResource(R.string.update_sheet_changelog_label),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = RobotoMonoFontFamily,
                    letterSpacing = 0.8.sp
                ),
                color = colors.textMuted
            )
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp, max = 160.dp)
                    .clip(colors.cardShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, colors.cardShape)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp)
            ) {
                Text(
                    text = info.changelog,
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                    color = colors.textSecondary,
                    modifier = Modifier.testTag("update_sheet_changelog")
                )
            }

            val metaParts = buildList {
                if (info.remoteBuildNumber > 0) add("Build #${info.remoteBuildNumber}")
                val shortSha = info.remoteCommitSha.trim().take(7)
                if (shortSha.isNotEmpty()) add(shortSha)
            }
            if (metaParts.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .clip(colors.chipShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.chipShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .testTag("update_sheet_build_meta_pill")
                ) {
                    Text(
                        text = metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp
                        ),
                        color = colors.textMuted,
                        maxLines = 1
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            when (state) {
                is UpdateUiState.Downloading -> {
                    val percent = if (state.progress >= 0f) (state.progress * 100f).toInt().coerceIn(0, 100) else -1
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.update_sheet_downloading_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.textPrimary
                        )
                        val bytesLabel = if (state.totalBytes > 0L) {
                            "${ApkInstaller.formatSize(state.downloadedBytes)} / ${ApkInstaller.formatSize(state.totalBytes)}"
                        } else {
                            ApkInstaller.formatSize(state.downloadedBytes)
                        }
                        Text(
                            text = if (percent >= 0) "$percent% · $bytesLabel" else bytesLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = RobotoMonoFontFamily),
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
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(colors.cardShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, colors.cardShape)
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (state.needsUnknownSourcesPermission) {
                                Icons.Rounded.ErrorOutline
                            } else {
                                Icons.Rounded.CheckCircle
                            },
                            contentDescription = null,
                            tint = if (state.needsUnknownSourcesPermission) colors.warning else colors.success,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = if (state.needsUnknownSourcesPermission) {
                                stringResource(R.string.update_sheet_permission_hint)
                            } else {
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
                            text = stringResource(R.string.update_sheet_install_now_cta),
                            onClick = onInstallDownloaded,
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
                            .clip(colors.cardShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, colors.cardShape)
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
