package com.sidvean.codevean.feature.social

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.NewsreaderFontFamily
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle
import com.sidvean.codevean.feature.projects.RemoteAvatarImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val QrRedDotAccent = Color(0xFFFF2A3C)

/**
 * Telegram-style Developer QR Card ModalBottomSheet.
 * Renders a high-contrast QR matrix (`codevean://u/{handle}`) with centered avatar or Codevean
 * hex mark, `@handle`, verified GitHub `@login`, Founder pill if applicable, plus Share PNG,
 * Copy Profile Link, and Scan QR actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileQrSheet(
    handle: String,
    displayName: String,
    verifiedGitHubLogin: String?,
    isFounder: Boolean,
    avatarUrl: String?,
    localAvatarPath: String? = null,
    isGitHubConnected: Boolean = !verifiedGitHubLogin.isNullOrBlank(),
    onConnectGitHub: (() -> Unit)? = null,
    onOpenScanner: () -> Unit,
    onShowMessage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val cleanHandle = remember(handle) {
        SocialQrCodec.normalizeHandle(handle) ?: "local"
    }
    val isOfflineLocalProfile = !isGitHubConnected ||
        verifiedGitHubLogin.isNullOrBlank() ||
        cleanHandle.equals("local", ignoreCase = true)
    val qrPayload = remember(cleanHandle) { SocialQrCodec.buildProfileQrPayload(cleanHandle) }
    val webLink = remember(cleanHandle) { SocialQrCodec.buildProfileWebLink(cleanHandle) }
    val qrBitmap = remember(qrPayload, isOfflineLocalProfile) {
        if (isOfflineLocalProfile) {
            null
        } else {
            SocialQrCodec.renderQrMatrixBitmap(
                payload = qrPayload,
                sizePx = 560,
                foregroundColor = Color(0xFF0A0A0C).toArgb(),
                backgroundColor = Color.White.toArgb()
            )
        }
    }

    var isSharing by remember { mutableStateOf(false) }
    val cardShape = remember(colors.isPaperTheme) {
        if (colors.isPaperTheme) RoundedCornerShape(8.dp) else RoundedCornerShape(18.dp)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("profile_qr_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.social_qr_card_title),
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontFamily = NewsreaderFontFamily
                    ),
                    color = colors.textPrimary
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("profile_qr_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            if (isOfflineLocalProfile || qrBitmap == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairlineStrong, cardShape)
                        .padding(horizontal = 22.dp, vertical = 26.dp)
                        .testTag("profile_qr_connect_github_prompt"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(QrRedDotAccent.copy(alpha = 0.14f))
                            .border(1.dp, QrRedDotAccent.copy(alpha = 0.4f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = CodeveanIcons.GitBranch,
                            contentDescription = null,
                            tint = QrRedDotAccent,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Text(
                        text = stringResource(R.string.social_qr_connect_github_title),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = NewsreaderFontFamily
                        ),
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = stringResource(R.string.social_qr_connect_github_body),
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        ),
                        color = colors.textMuted,
                        textAlign = TextAlign.Center
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                if (onConnectGitHub != null) {
                    PrimaryPillButton(
                        text = stringResource(R.string.onboarding_continue_github),
                        leadingIcon = CodeveanIcons.GitBranch,
                        onClick = {
                            haptics.navTick()
                            onDismiss()
                            onConnectGitHub()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_qr_connect_github_button")
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                }

                SecondaryPillButton(
                    text = stringResource(R.string.social_qr_scan_button),
                    leadingIcon = Icons.Rounded.QrCodeScanner,
                    onClick = {
                        haptics.navTick()
                        onOpenScanner()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profile_qr_scan_button")
                )
            } else {
                // Developer QR Card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairlineStrong, cardShape)
                        .padding(horizontal = 20.dp, vertical = 22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(R.string.social_qr_card_eyebrow),
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.sp,
                            letterSpacing = 1.4.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.textMuted
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // QR Matrix with centered avatar or Codevean hex mark
                    Box(
                        modifier = Modifier
                            .size(228.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White)
                            .padding(12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = stringResource(R.string.social_qr_matrix_cd, cleanHandle),
                            modifier = Modifier
                                .size(204.dp)
                                .testTag("profile_qr_matrix_image")
                        )

                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(Color.White)
                                .padding(3.dp)
                                .clip(CircleShape)
                                .background(colors.surface)
                                .border(1.5.dp, QrRedDotAccent, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            if (!localAvatarPath.isNullOrBlank() || !avatarUrl.isNullOrBlank()) {
                                RemoteAvatarImage(
                                    avatarUrl = avatarUrl,
                                    customAvatarPath = localAvatarPath,
                                    fallbackLabel = displayName,
                                    forceCircular = true,
                                    contentDescription = displayName,
                                    modifier = Modifier.size(48.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = CodeveanIcons.CoreHex,
                                    contentDescription = null,
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = displayName.trim().ifEmpty { "@$cleanHandle" },
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontFamily = NewsreaderFontFamily
                        ),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "@$cleanHandle",
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = colors.textPrimary
                        )
                        if (isFounder) {
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(QrRedDotAccent)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = CodeveanIcons.CoreHex,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(10.dp)
                                )
                                Text(
                                    text = stringResource(R.string.profile_founder_badge),
                                    style = TextStyle(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = Color.White
                                )
                            }
                        }
                    }

                    if (!verifiedGitHubLogin.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "GitHub · @${verifiedGitHubLogin.trim().removePrefix("@")}",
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

                Spacer(modifier = Modifier.height(16.dp))

                // Primary action: Share QR Card PNG
                PrimaryPillButton(
                    text = if (isSharing) {
                        stringResource(R.string.social_qr_sharing)
                    } else {
                        stringResource(R.string.social_qr_share_card)
                    },
                    leadingIcon = Icons.Outlined.Share,
                    enabled = !isSharing,
                    onClick = {
                        haptics.navTick()
                        isSharing = true
                        scope.launch {
                            val localBmp: Bitmap? = withContext(Dispatchers.IO) {
                                localAvatarPath?.takeIf { File(it).isFile }?.let { path ->
                                    runCatching { BitmapFactory.decodeFile(path) }.getOrNull()
                                }
                            }
                            val fileResult = SocialQrCodec.renderDeveloperQrCardPng(
                                context = context,
                                handle = cleanHandle,
                                displayName = displayName,
                                verifiedGitHubLogin = verifiedGitHubLogin,
                                isFounder = isFounder,
                                isPaperTheme = colors.isPaperTheme,
                                avatarBitmap = localBmp
                            )
                            localBmp?.recycle()
                            isSharing = false
                            fileResult.onSuccess { pngFile ->
                                runCatching {
                                    val contentUri = FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        pngFile
                                    )
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "image/png"
                                        putExtra(Intent.EXTRA_STREAM, contentUri)
                                        putExtra(
                                            Intent.EXTRA_TEXT,
                                            "Follow @$cleanHandle on Codevean: $webLink"
                                        )
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(
                                        Intent.createChooser(
                                            shareIntent,
                                            context.getString(R.string.social_qr_share_card)
                                        )
                                    )
                                }.onFailure {
                                    onShowMessage("Unable to open Share Sheet.")
                                }
                            }.onFailure {
                                onShowMessage("Unable to render QR card.")
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profile_qr_share_button")
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SecondaryPillButton(
                        text = stringResource(R.string.social_qr_copy_link),
                        leadingIcon = Icons.Outlined.ContentCopy,
                        onClick = {
                            haptics.navTick()
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("Codevean Profile", webLink))
                            onShowMessage(context.getString(R.string.social_qr_link_copied))
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("profile_qr_copy_link_button")
                    )

                    SecondaryPillButton(
                        text = stringResource(R.string.social_qr_scan_button),
                        leadingIcon = Icons.Rounded.QrCodeScanner,
                        onClick = {
                            haptics.navTick()
                            onOpenScanner()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("profile_qr_scan_button")
                    )
                }
            }
        }
    }
}
