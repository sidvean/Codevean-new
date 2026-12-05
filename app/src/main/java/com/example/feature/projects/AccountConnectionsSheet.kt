package com.example.feature.projects

import android.util.Log
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.data.auth.AuthMode
import com.example.core.data.auth.AuthProvider
import com.example.core.data.security.PackageCertificateDiagnosticException
import com.example.core.data.security.PackageCertificateDiagnostics
import com.example.core.designsystem.CodeveanIcons
import com.example.core.designsystem.CodeveanSectionLabel
import com.example.core.designsystem.HairlineDivider
import com.example.core.designsystem.LocalCodeveanColors
import com.example.core.designsystem.PrimaryPillButton
import com.example.core.designsystem.RedDotIndicator
import com.example.core.designsystem.RobotoMonoFontFamily
import com.example.core.designsystem.SecondaryPillButton
import com.example.core.designsystem.codeveanQuickSpring

/**
 * Screen 16 — Account & connections modal bottom sheet.
 * Full-width Carbon surface without bottom navigation.
 * Supports Offline-first default, Sign in with GitHub (auto-connecting GitHub API),
 * Sign in with Google (with optional Link GitHub or PAT fallback), and clean Sign out.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountConnectionsSheet(
    accountState: AccountConnectionsState,
    onDismiss: () -> Unit,
    onContinueWithGitHub: () -> Unit,
    onContinueWithGoogle: () -> Unit,
    onLinkGitHubAccount: () -> Unit,
    onOpenGitHubPatFallback: () -> Unit,
    onSignOut: () -> Unit,
    onToggleFirebaseSync: (Boolean) -> Unit,
    onOpenAppSettings: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val context = LocalContext.current
    val certificateDiagnostic = remember(context.packageName) {
        try {
            Result.success(
                PackageCertificateDiagnostics.read(
                    packageManager = context.packageManager,
                    packageName = context.packageName
                )
            )
        } catch (error: PackageCertificateDiagnosticException) {
            Log.e(
                "CodeveanSigning",
                "Package certificate diagnostics failed: ${error::class.java.simpleName}"
            )
            Result.failure(error)
        }
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val signedInMode = accountState.authMode as? AuthMode.SignedIn

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = 0.72f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("account_connections_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(animationSpec = codeveanQuickSpring())
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.account_sheet_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("account_sheet_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = stringResource(R.string.account_sheet_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted
            )

            Spacer(modifier = Modifier.height(18.dp))

            // Primary Auth State Section (Offline vs Signed In)
            if (signedInMode == null) {
                OfflineAuthBlock(
                    isBusy = accountState.isAuthBusy,
                    onContinueWithGitHub = onContinueWithGitHub,
                    onContinueWithGoogle = onContinueWithGoogle
                )
            } else {
                SignedInProfileRow(
                    signedIn = signedInMode,
                    gitHubHandle = accountState.gitHubHandle,
                    isBusy = accountState.isAuthBusy,
                    onSignOut = onSignOut
                )
            }

            // Inline error callout (collision, missing Firebase config, offline error)
            if (!accountState.authErrorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                        .padding(12.dp)
                        .testTag("account_auth_error_banner")
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RedDotIndicator(size = 6.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = accountState.authErrorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            HairlineDivider()
            Spacer(modifier = Modifier.height(16.dp))

            // CONNECTIONS section
            CodeveanSectionLabel(text = stringResource(R.string.account_section_connections))
            Spacer(modifier = Modifier.height(12.dp))

            // GitHub connection panel (adapts cleanly for Offline, GitHub Signed-In, Google Signed-In)
            GitHubConnectionPanel(
                accountState = accountState,
                signedInMode = signedInMode,
                onLinkGitHubAccount = onLinkGitHubAccount,
                onOpenGitHubPatFallback = onOpenGitHubPatFallback
            )

            Spacer(modifier = Modifier.height(16.dp))
            HairlineDivider()
            Spacer(modifier = Modifier.height(16.dp))
            CodeveanSectionLabel(text = "APP SIGNING CERTIFICATES")
            Spacer(modifier = Modifier.height(8.dp))
            certificateDiagnostic.fold(
                onSuccess = { fingerprints ->
                    fingerprints.forEachIndexed { index, fingerprint ->
                        Text(
                            text = "Certificate ${index + 1} · SHA-1\n${fingerprint.sha1}\nSHA-256\n${fingerprint.sha256}",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = RobotoMonoFontFamily
                            ),
                            color = colors.textMuted
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                },
                onFailure = { error ->
                    Text(
                        text = error.message
                            ?: "Android could not read this app's signing certificates.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted
                    )
                }
            )

            Spacer(modifier = Modifier.height(12.dp))
            HairlineDivider()

            // Google / Firebase sync row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Cloud,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.account_firebase_sync),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.account_firebase_sync_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = accountState.firebaseSyncEnabled,
                    onCheckedChange = onToggleFirebaseSync,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = colors.textPrimary,
                        checkedTrackColor = colors.surfaceElevated,
                        checkedBorderColor = Color.Transparent,
                        uncheckedThumbColor = colors.textMuted,
                        uncheckedTrackColor = colors.surfaceElevated,
                        uncheckedBorderColor = Color.Transparent
                    ),
                    modifier = Modifier.testTag("account_firebase_sync_switch")
                )
            }

            HairlineDivider()
            Spacer(modifier = Modifier.height(16.dp))

            // LOCAL SECURITY section
            CodeveanSectionLabel(text = stringResource(R.string.account_section_local_security))
            Spacer(modifier = Modifier.height(10.dp))

            // BYOK API keys row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Shield,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.account_byok_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.account_byok_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            HairlineDivider()

            // App settings row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .clickable(
                        role = Role.Button,
                        onClick = onOpenAppSettings
                    )
                    .padding(vertical = 14.dp)
                    .testTag("account_app_settings_row"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Text(
                    text = stringResource(R.string.account_app_settings),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun OfflineAuthBlock(
    isBusy: Boolean,
    onContinueWithGitHub: () -> Unit,
    onContinueWithGoogle: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.account_continue_offline),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = stringResource(R.string.account_not_signed_in),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted
                )
            }
            if (isBusy) {
                CircularProgressIndicator(
                    color = colors.textPrimary,
                    trackColor = colors.surfaceElevated,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Crisp white primary pill CTA: Continue with GitHub
        PrimaryPillButton(
            text = if (isBusy) {
                stringResource(R.string.account_connecting)
            } else {
                stringResource(R.string.account_continue_with_github)
            },
            onClick = onContinueWithGitHub,
            leadingIcon = CodeveanIcons.GitBranch,
            enabled = !isBusy,
            minHeight = 46.dp,
            modifier = Modifier.fillMaxWidth(),
            testTag = "account_continue_github_button"
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Charcoal hairline secondary pill: Continue with Google
        SecondaryPillButton(
            text = stringResource(R.string.account_continue_with_google),
            onClick = onContinueWithGoogle,
            leadingIcon = Icons.Outlined.AccountCircle,
            enabled = !isBusy,
            minHeight = 46.dp,
            modifier = Modifier.fillMaxWidth(),
            testTag = "account_continue_google_button"
        )
    }
}

@Composable
private fun SignedInProfileRow(
    signedIn: AuthMode.SignedIn,
    gitHubHandle: String,
    isBusy: Boolean,
    onSignOut: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val primaryTitle = when (signedIn.primaryProvider) {
        AuthProvider.GITHUB -> signedIn.displayName
            ?: gitHubHandle.takeIf { it.startsWith("@") }
            ?: stringResource(R.string.account_signed_in_github)
        AuthProvider.GOOGLE -> signedIn.displayName
            ?: signedIn.email
            ?: stringResource(R.string.account_signed_in_google)
    }
    val secondarySubtitle = when (signedIn.primaryProvider) {
        AuthProvider.GITHUB -> signedIn.email ?: stringResource(R.string.account_signed_in_github)
        AuthProvider.GOOGLE -> signedIn.email ?: stringResource(R.string.account_signed_in_google)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (signedIn.primaryProvider == AuthProvider.GITHUB) {
            GitHubIdenticonAvatar(modifier = Modifier.size(40.dp))
        } else {
            ProfileMonogramAvatar(
                label = primaryTitle,
                modifier = Modifier.size(40.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = primaryTitle,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = secondarySubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        SheetCompactOutlinedButton(
            text = stringResource(R.string.account_sign_out),
            onClick = onSignOut,
            enabled = !isBusy,
            testTag = "account_sign_out_button"
        )
    }
}

@Composable
private fun GitHubConnectionPanel(
    accountState: AccountConnectionsState,
    signedInMode: AuthMode.SignedIn?,
    onLinkGitHubAccount: () -> Unit,
    onOpenGitHubPatFallback: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GitHubIdenticonAvatar(modifier = Modifier.size(36.dp))
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (accountState.isGitHubConnected) {
                            accountState.gitHubHandle
                        } else {
                            "GitHub"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (accountState.isGitHubConnected) {
                        GitHubConnectedBadge()
                    }
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = if (accountState.isGitHubConnected) {
                        stringResource(R.string.account_github_ready_subtitle)
                    } else {
                        stringResource(R.string.account_github_not_linked_subtitle)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted
                )
            }
            if (accountState.isGitHubConnected) {
                Spacer(modifier = Modifier.width(10.dp))
                SheetCompactOutlinedButton(
                    text = stringResource(R.string.account_manage_github),
                    onClick = onOpenGitHubPatFallback,
                    enabled = !accountState.isAuthBusy,
                    testTag = "account_github_manage_button"
                )
            }
        }

        // Signed in without a GitHub API token: allow linking where supported or adding a PAT.
        if (signedInMode != null && !accountState.isGitHubConnected) {
            Spacer(modifier = Modifier.height(10.dp))
            if (signedInMode.primaryProvider == AuthProvider.GOOGLE) {
                PrimaryPillButton(
                    text = if (accountState.isAuthBusy) {
                        stringResource(R.string.account_connecting)
                    } else {
                        stringResource(R.string.account_connect_github_account)
                    },
                    onClick = onLinkGitHubAccount,
                    leadingIcon = CodeveanIcons.GitBranch,
                    enabled = !accountState.isAuthBusy,
                    minHeight = 44.dp,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "account_link_github_button"
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp)
                    .clickable(role = Role.Button, onClick = onOpenGitHubPatFallback)
                    .testTag("account_paste_pat_fallback"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.account_paste_pat_fallback),
                    style = MaterialTheme.typography.bodySmall.copy(
                        textDecoration = TextDecoration.Underline
                    ),
                    color = colors.textMuted
                )
            }
        } else if (signedInMode == null && !accountState.isGitHubConnected) {
            // Offline mode subtle PAT fallback link
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 44.dp)
                    .clickable(role = Role.Button, onClick = onOpenGitHubPatFallback)
                    .testTag("account_paste_pat_fallback"),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = stringResource(R.string.account_paste_pat_fallback),
                    style = MaterialTheme.typography.bodySmall.copy(
                        textDecoration = TextDecoration.Underline
                    ),
                    color = colors.textMuted
                )
            }
        }
    }
}

@Composable
private fun GitHubConnectedBadge() {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.success.copy(alpha = 0.14f))
            .border(1.dp, colors.success.copy(alpha = 0.45f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .testTag("account_github_connected_badge"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(colors.success)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = stringResource(R.string.account_github_connected_badge),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = RobotoMonoFontFamily,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = colors.success
        )
    }
}

@Composable
private fun ProfileMonogramAvatar(
    label: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val initial = label.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "C"
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary
        )
    }
}

@Composable
internal fun CodeveanSheetDragHandle() {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .padding(top = 12.dp, bottom = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(36.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(colors.textDim)
        )
    }
}

@Composable
private fun SheetCompactOutlinedButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        border = BorderStroke(1.dp, colors.surfaceElevated),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = colors.surfaceSubtle,
            contentColor = colors.textPrimary
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag(testTag)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge.copy(
                fontSize = MaterialTheme.typography.labelMedium.fontSize
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Monochrome 5x5 symmetric pixel identicon avatar matching Screen 16's badge.
 */
@Composable
private fun GitHubIdenticonAvatar(
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val grid = listOf(
        listOf(1, 0, 1, 0, 1),
        listOf(0, 1, 1, 1, 0),
        listOf(1, 1, 0, 1, 1),
        listOf(0, 1, 0, 1, 0),
        listOf(1, 0, 1, 0, 1)
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceMuted),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier.size(28.dp)
        ) {
            val cells = 5
            val gap = size.width * 0.06f
            val cellSize = (size.width - gap * (cells - 1)) / cells
            for (r in 0 until cells) {
                for (c in 0 until cells) {
                    if (grid[r][c] == 1) {
                        drawRect(
                            color = colors.textSecondary,
                            topLeft = Offset(
                                x = c * (cellSize + gap),
                                y = r * (cellSize + gap)
                            ),
                            size = Size(cellSize, cellSize)
                        )
                    }
                }
            }
        }
    }
}
