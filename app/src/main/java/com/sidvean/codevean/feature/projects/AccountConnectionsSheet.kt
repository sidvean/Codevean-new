package com.sidvean.codevean.feature.projects

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.auth.AuthMode
import com.sidvean.codevean.core.data.auth.AuthProvider
import com.sidvean.codevean.core.data.auth.GitHubConnectionHealth
import com.sidvean.codevean.core.data.auth.GitHubTokenSource
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.CodeveanSectionLabel
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.codeveanQuickSpring
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.Locale

private const val MAX_AVATAR_BYTES = 2 * 1024 * 1024
private const val AVATAR_CONNECT_TIMEOUT_MS = 5_000
private const val AVATAR_READ_TIMEOUT_MS = 5_000
private const val MAX_AVATAR_REDIRECTS = 2

private object RemoteAvatarCache {
    private val cache = LruCache<String, ImageBitmap>(24)

    fun get(url: String): ImageBitmap? = synchronized(cache) { cache.get(url) }

    fun put(url: String, bitmap: ImageBitmap) {
        synchronized(cache) { cache.put(url, bitmap) }
    }
}

private fun isSafeAvatarHttpsUrl(rawUrl: String): Boolean {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return false
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.trim()?.lowercase(Locale.US).orEmpty()
    if (host.isEmpty() || host == "localhost" || host.endsWith(".local")) return false
    val resolved = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return false
    if (resolved.isEmpty()) return false
    return resolved.none { addr ->
        addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
    }
}

private suspend fun loadAvatarBitmap(url: String): ImageBitmap? = withContext(Dispatchers.IO) {
    val normalized = url.trim()
    RemoteAvatarCache.get(normalized)?.let { return@withContext it }

    var currentUrl = normalized
    var redirects = 0
    while (redirects <= MAX_AVATAR_REDIRECTS) {
        if (!isSafeAvatarHttpsUrl(currentUrl)) return@withContext null
        val connection = (runCatching { URL(currentUrl).openConnection() as? HttpURLConnection }.getOrNull())
            ?: return@withContext null
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = AVATAR_CONNECT_TIMEOUT_MS
            connection.readTimeout = AVATAR_READ_TIMEOUT_MS
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "image/*")

            val status = connection.responseCode
            if (status in 300..399) {
                val location = connection.getHeaderField("Location")?.trim().orEmpty()
                if (location.isEmpty()) return@withContext null
                currentUrl = runCatching { URI(currentUrl).resolve(location).toString() }.getOrNull()
                    ?: return@withContext null
                redirects++
                continue
            }
            if (status !in 200..299) return@withContext null

            val declaredLength = connection.contentLengthLong
            if (declaredLength > MAX_AVATAR_BYTES) return@withContext null

            val bytes = connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_AVATAR_BYTES) return@withContext null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                ?: return@withContext null
            RemoteAvatarCache.put(normalized, decoded)
            return@withContext decoded
        } catch (_: Throwable) {
            return@withContext null
        } finally {
            connection.disconnect()
        }
    }
    null
}

/**
 * Lightweight cached HTTPS circular avatar with automatic monogram fallback.
 * Reused by both [AccountConnectionsSheet] and [ProjectsTopBar].
 */
@Composable
internal fun RemoteAvatarImage(
    avatarUrl: String?,
    fallbackLabel: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = null
) {
    val cleanUrl = avatarUrl?.trim()?.takeIf { it.isNotEmpty() }
    var loadedBitmap by remember(cleanUrl) {
        mutableStateOf(cleanUrl?.let { RemoteAvatarCache.get(it) })
    }

    LaunchedEffect(cleanUrl) {
        if (cleanUrl != null && loadedBitmap == null) {
            loadedBitmap = loadAvatarBitmap(cleanUrl)
        }
    }

    val bitmap = loadedBitmap
    if (bitmap != null) {
        val colors = LocalCodeveanColors.current
        Image(
            bitmap = bitmap,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .clip(CircleShape)
                .border(1.dp, colors.hairline, CircleShape)
        )
    } else {
        ProfileMonogramAvatar(
            label = fallbackLabel,
            modifier = modifier
        )
    }
}

/**
 * Screen 16 — Account & connections modal bottom sheet.
 * Full-width Carbon surface without bottom navigation.
 * Supports Offline-first default, Sign in with GitHub, Sign in with Google,
 * independent GitHub PAT/OAuth connection health & scopes, Git commit identity,
 * actionable BYOK API keys, and safe sign-out confirmation.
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
    onSignOut: (clearManualPat: Boolean) -> Unit,
    onOpenByokKeys: () -> Unit,
    onSaveGitAuthorIdentity: (name: String, email: String) -> Unit,
    onOpenAppSettings: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val signedInMode = accountState.authMode as? AuthMode.SignedIn

    var showSignOutDialog by remember { mutableStateOf(false) }
    var clearPatOnSignOut by remember { mutableStateOf(false) }

    var showGitIdentityDialog by remember { mutableStateOf(false) }
    val defaultAuthorName = accountState.gitAuthorName.ifBlank {
        signedInMode?.displayName
            ?: accountState.gitHubHandle.takeIf { it.startsWith("@") }?.removePrefix("@")
            ?: ""
    }
    val defaultAuthorEmail = accountState.gitAuthorEmail.ifBlank {
        signedInMode?.email.orEmpty()
    }
    var draftAuthorName by remember(defaultAuthorName, showGitIdentityDialog) {
        mutableStateOf(defaultAuthorName)
    }
    var draftAuthorEmail by remember(defaultAuthorEmail, showGitIdentityDialog) {
        mutableStateOf(defaultAuthorEmail)
    }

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
                    onSignOutClick = {
                        clearPatOnSignOut = false
                        showSignOutDialog = true
                    }
                )
            }

            // Inline error callout with smart one-tap Google collision recovery CTA
            if (!accountState.authErrorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.canvas)
                        .border(1.dp, colors.error.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                        .padding(12.dp)
                        .testTag("account_auth_error_banner")
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        RedDotIndicator(
                            size = 6.dp,
                            modifier = Modifier.padding(top = 5.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = accountState.authErrorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary
                        )
                    }
                    if (accountState.pendingCollisionEmail != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        PrimaryPillButton(
                            text = stringResource(R.string.account_continue_google_to_link),
                            onClick = onContinueWithGoogle,
                            leadingIcon = Icons.Outlined.AccountCircle,
                            enabled = !accountState.isAuthBusy,
                            minHeight = 44.dp,
                            modifier = Modifier.fillMaxWidth(),
                            testTag = "account_collision_google_link_button"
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

            // GitHub connection panel (status badge, scopes check, expired reconnect, PAT fallback)
            GitHubConnectionPanel(
                accountState = accountState,
                signedInMode = signedInMode,
                onContinueWithGitHub = onContinueWithGitHub,
                onLinkGitHubAccount = onLinkGitHubAccount,
                onOpenGitHubPatFallback = onOpenGitHubPatFallback
            )

            Spacer(modifier = Modifier.height(10.dp))
            HairlineDivider()

            // Git commit identity row (read-only summary + editable dialog for local/remote commits)
            val resolvedIdentitySummary = remember(defaultAuthorName, defaultAuthorEmail) {
                when {
                    defaultAuthorName.isNotBlank() && defaultAuthorEmail.isNotBlank() ->
                        "$defaultAuthorName <$defaultAuthorEmail>"
                    defaultAuthorName.isNotBlank() -> defaultAuthorName
                    defaultAuthorEmail.isNotBlank() -> defaultAuthorEmail
                    else -> ""
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .clickable(
                        role = Role.Button,
                        onClick = { showGitIdentityDialog = true }
                    )
                    .padding(vertical = 12.dp)
                    .testTag("account_git_identity_row"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Badge,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.account_git_identity_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = resolvedIdentitySummary.ifBlank {
                            stringResource(R.string.account_git_identity_placeholder)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }

            HairlineDivider()
            Spacer(modifier = Modifier.height(16.dp))

            // LOCAL SECURITY section
            CodeveanSectionLabel(text = stringResource(R.string.account_section_local_security))
            Spacer(modifier = Modifier.height(8.dp))

            // Actionable BYOK API keys row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .clickable(
                        role = Role.Button,
                        onClick = onOpenByokKeys
                    )
                    .padding(vertical = 12.dp)
                    .testTag("account_byok_keys_row"),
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
                        text = accountState.byokProviderSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (accountState.hasStoredApiKey) colors.textPrimary else colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(1.dp))
                    Text(
                        text = stringResource(R.string.account_byok_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.height(4.dp))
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
                    .padding(vertical = 12.dp)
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.account_app_settings),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.account_app_settings_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }

    if (showSignOutDialog) {
        AlertDialog(
            onDismissRequest = { showSignOutDialog = false },
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            modifier = Modifier.testTag("account_sign_out_dialog"),
            title = {
                Text(
                    text = stringResource(R.string.account_sign_out_dialog_title),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(R.string.account_sign_out_dialog_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted
                    )
                    if (accountState.gitHubTokenSource == GitHubTokenSource.PAT) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(role = Role.Checkbox) {
                                    clearPatOnSignOut = !clearPatOnSignOut
                                }
                                .padding(vertical = 4.dp)
                                .testTag("account_sign_out_clear_pat_checkbox"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = clearPatOnSignOut,
                                onCheckedChange = { clearPatOnSignOut = it },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = colors.error,
                                    uncheckedColor = colors.textMuted,
                                    checkmarkColor = colors.canvas
                                )
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.account_sign_out_clear_pat),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary
                            )
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showSignOutDialog = false },
                    modifier = Modifier.testTag("account_sign_out_cancel_button")
                ) {
                    Text(
                        text = stringResource(R.string.account_sign_out_cancel),
                        color = colors.textMuted
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val removePat = clearPatOnSignOut
                        showSignOutDialog = false
                        onSignOut(removePat)
                    },
                    modifier = Modifier.testTag("account_sign_out_confirm_button")
                ) {
                    Text(
                        text = stringResource(R.string.account_sign_out),
                        color = colors.error,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
    }

    if (showGitIdentityDialog) {
        AlertDialog(
            onDismissRequest = { showGitIdentityDialog = false },
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            modifier = Modifier.testTag("account_git_identity_dialog"),
            title = {
                Text(
                    text = stringResource(R.string.account_git_identity_dialog_title),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = draftAuthorName,
                        onValueChange = { draftAuthorName = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.account_git_identity_name_label)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("account_git_identity_name_input")
                    )
                    OutlinedTextField(
                        value = draftAuthorEmail,
                        onValueChange = { draftAuthorEmail = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.account_git_identity_email_label)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("account_git_identity_email_input")
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showGitIdentityDialog = false }) {
                    Text(
                        text = stringResource(R.string.account_sign_out_cancel),
                        color = colors.textMuted
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSaveGitAuthorIdentity(draftAuthorName, draftAuthorEmail)
                        showGitIdentityDialog = false
                    },
                    modifier = Modifier.testTag("account_git_identity_save_button")
                ) {
                    Text(
                        text = stringResource(R.string.account_git_identity_save),
                        color = colors.textPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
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
    onSignOutClick: () -> Unit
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
    val orderedProviders = remember(signedIn.linkedProviders, signedIn.primaryProvider) {
        val base = signedIn.linkedProviders.ifEmpty { setOf(signedIn.primaryProvider) }
        listOf(AuthProvider.GOOGLE, AuthProvider.GITHUB).filter { it in base }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RemoteAvatarImage(
                avatarUrl = signedIn.avatarUrl,
                fallbackLabel = primaryTitle,
                modifier = Modifier.size(40.dp)
            )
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
                onClick = onSignOutClick,
                enabled = !isBusy,
                testTag = "account_sign_out_button"
            )
        }

        if (orderedProviders.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.testTag("account_linked_provider_pills")
            ) {
                orderedProviders.forEach { provider ->
                    val label = when (provider) {
                        AuthProvider.GOOGLE -> stringResource(R.string.account_provider_google)
                        AuthProvider.GITHUB -> stringResource(R.string.account_provider_github)
                    }
                    ProviderPill(label = label)
                }
            }
        }
    }
}

@Composable
private fun ProviderPill(label: String) {
    val colors = LocalCodeveanColors.current
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, CircleShape)
            .padding(horizontal = 10.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = RobotoMonoFontFamily,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium
            ),
            color = colors.textSecondary
        )
    }
}

@Composable
private fun GitHubConnectionPanel(
    accountState: AccountConnectionsState,
    signedInMode: AuthMode.SignedIn?,
    onContinueWithGitHub: () -> Unit,
    onLinkGitHubAccount: () -> Unit,
    onOpenGitHubPatFallback: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val isExpired = accountState.gitHubHealth == GitHubConnectionHealth.EXPIRED
    val isOffline = accountState.gitHubHealth == GitHubConnectionHealth.OFFLINE

    val missingScopes = remember(accountState.isGitHubConnected, accountState.gitHubScopes) {
        if (!accountState.isGitHubConnected || accountState.gitHubScopes.isEmpty()) {
            emptyList()
        } else {
            val lower = accountState.gitHubScopes.map { it.lowercase(Locale.US) }.toSet()
            buildList {
                if ("repo" !in lower) add("repo")
                if ("workflow" !in lower) add("workflow")
            }
        }
    }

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
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (accountState.isGitHubConnected || isExpired) {
                        GitHubHealthBadge(
                            health = accountState.gitHubHealth,
                            tokenSource = accountState.gitHubTokenSource
                        )
                    }
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = when {
                        isExpired -> stringResource(R.string.account_github_expired_subtitle)
                        isOffline -> stringResource(R.string.account_github_offline_subtitle)
                        accountState.isGitHubConnected -> stringResource(R.string.account_github_ready_subtitle)
                        else -> stringResource(R.string.account_github_not_linked_subtitle)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted
                )
            }
            if (accountState.isGitHubConnected && !isExpired) {
                Spacer(modifier = Modifier.width(10.dp))
                SheetCompactOutlinedButton(
                    text = stringResource(R.string.account_manage_github),
                    onClick = onOpenGitHubPatFallback,
                    enabled = !accountState.isAuthBusy,
                    testTag = "account_github_manage_button"
                )
            }
        }

        if (missingScopes.isNotEmpty() && !isExpired) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(
                    R.string.account_github_missing_scopes,
                    missingScopes.joinToString(", ")
                ),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
                modifier = Modifier
                    .padding(start = 48.dp, bottom = 4.dp)
                    .testTag("account_github_missing_scopes_hint")
            )
        }

        if (isExpired) {
            Spacer(modifier = Modifier.height(10.dp))
            PrimaryPillButton(
                text = if (accountState.isAuthBusy) {
                    stringResource(R.string.account_connecting)
                } else {
                    stringResource(R.string.account_github_reconnect)
                },
                onClick = {
                    when {
                        accountState.gitHubTokenSource == GitHubTokenSource.PAT -> onOpenGitHubPatFallback()
                        signedInMode != null -> onLinkGitHubAccount()
                        else -> onContinueWithGitHub()
                    }
                },
                leadingIcon = CodeveanIcons.GitBranch,
                enabled = !accountState.isAuthBusy,
                minHeight = 44.dp,
                modifier = Modifier.fillMaxWidth(),
                testTag = "account_github_reconnect_button"
            )
        } else if (signedInMode?.primaryProvider == AuthProvider.GOOGLE && !accountState.isGitHubConnected) {
            // Signed in with Google (not yet linked to GitHub): prominent Link GitHub CTA + subtle PAT fallback
            Spacer(modifier = Modifier.height(10.dp))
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
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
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
            FineGrainedPatChecklist(
                modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
            )
        } else if (signedInMode == null && !accountState.isGitHubConnected) {
            // Offline mode subtle PAT fallback link
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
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
            FineGrainedPatChecklist(
                modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
            )
        }
    }
}

@Composable
private fun FineGrainedPatChecklist(
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.canvas.copy(alpha = 0.65f))
            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("account_pat_permissions_checklist"),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = stringResource(R.string.account_pat_permissions_checklist_title),
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary
        )
        Text(
            text = stringResource(R.string.account_pat_permissions_checklist_items),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted
        )
    }
}

@Composable
private fun GitHubHealthBadge(
    health: GitHubConnectionHealth,
    tokenSource: GitHubTokenSource
) {
    val colors = LocalCodeveanColors.current
    val (label, accentColor, tag) = when (health) {
        GitHubConnectionHealth.EXPIRED -> Triple(
            stringResource(R.string.account_github_expired_badge),
            colors.error,
            "account_github_expired_badge"
        )
        GitHubConnectionHealth.OFFLINE -> Triple(
            stringResource(R.string.account_github_offline_badge),
            colors.textMuted,
            "account_github_offline_badge"
        )
        GitHubConnectionHealth.VALID,
        GitHubConnectionHealth.UNKNOWN -> {
            val sourceLabel = when (tokenSource) {
                GitHubTokenSource.OAUTH -> stringResource(R.string.account_github_connected_oauth_badge)
                GitHubTokenSource.PAT -> stringResource(R.string.account_github_connected_pat_badge)
                GitHubTokenSource.NONE -> stringResource(R.string.account_github_connected_badge)
            }
            Triple(
                sourceLabel,
                if (health == GitHubConnectionHealth.VALID) colors.success else colors.textSecondary,
                "account_github_connected_badge"
            )
        }
        GitHubConnectionHealth.DISCONNECTED -> return
    }

    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(accentColor.copy(alpha = 0.14f))
            .border(1.dp, accentColor.copy(alpha = 0.45f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(accentColor)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = RobotoMonoFontFamily,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = accentColor,
            maxLines = 1
        )
    }
}

@Composable
internal fun ProfileMonogramAvatar(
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
