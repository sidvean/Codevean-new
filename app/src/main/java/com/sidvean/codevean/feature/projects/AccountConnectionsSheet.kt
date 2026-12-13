package com.sidvean.codevean.feature.projects

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
import com.sidvean.codevean.feature.profile.FounderBadgePill
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.codeveanQuickSpring
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.popoverShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.util.Locale

private const val MAX_AVATAR_BYTES = 2 * 1024 * 1024
private const val AVATAR_TARGET_PX = 192
private const val AVATAR_CONNECT_TIMEOUT_MS = 5_000
private const val AVATAR_READ_TIMEOUT_MS = 5_000
private const val MAX_AVATAR_REDIRECTS = 2

internal fun calculateAvatarInSampleSize(
    rawWidth: Int,
    rawHeight: Int,
    targetPx: Int = AVATAR_TARGET_PX
): Int {
    if (rawWidth <= 0 || rawHeight <= 0 || targetPx <= 0) return 1
    var inSampleSize = 1
    while ((rawHeight / (inSampleSize * 2)) >= targetPx && (rawWidth / (inSampleSize * 2)) >= targetPx) {
        inSampleSize *= 2
    }
    return inSampleSize
}

private object RemoteAvatarCache {
    private val cache = LruCache<String, ImageBitmap>(24)

    fun get(key: String): ImageBitmap? = synchronized(cache) { cache.get(key) }

    fun put(key: String, bitmap: ImageBitmap) {
        synchronized(cache) { cache.put(key, bitmap) }
    }

    fun evictLocalPrefix(path: String) {
        synchronized(cache) {
            cache.evictAll()
        }
    }
}

internal fun invalidateProfileAvatarCache(path: String = "") {
    RemoteAvatarCache.evictLocalPrefix(path)
}

private suspend fun loadLocalAvatarBitmap(
    filePath: String,
    cacheKey: String
): ImageBitmap? = withContext(Dispatchers.IO) {
    RemoteAvatarCache.get(cacheKey)?.let { return@withContext it }
    val file = File(filePath)
    if (!file.isFile || file.length() <= 0L) return@withContext null
    runCatching {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = calculateAvatarInSampleSize(
                rawWidth = boundsOpts.outWidth,
                rawHeight = boundsOpts.outHeight,
                targetPx = 384
            )
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)?.asImageBitmap()
            ?: return@runCatching null
        RemoteAvatarCache.put(cacheKey, decoded)
        decoded
    }.getOrNull()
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
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = calculateAvatarInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight)
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)?.asImageBitmap()
                ?: return@withContext null
            RemoteAvatarCache.put(normalized, decoded)
            return@withContext decoded
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            return@withContext null
        } finally {
            connection.disconnect()
        }
    }
    null
}

/**
 * Lightweight cached circular avatar supporting local custom photo override -> GitHub HTTPS avatar -> monogram fallback.
 * Reused by [ProjectsTopBar], [AccountConnectionsSheet], [ProfileScreen], and [AppSettingsScreen].
 */
@Composable
internal fun RemoteAvatarImage(
    avatarUrl: String?,
    fallbackLabel: String,
    modifier: Modifier = Modifier,
    customAvatarPath: String? = null,
    avatarCacheVersion: Long = 0L,
    forceCircular: Boolean = false,
    contentDescription: String? = null
) {
    val cleanLocalPath = customAvatarPath?.trim()?.takeIf { it.isNotEmpty() }
    val cleanUrl = avatarUrl?.trim()?.takeIf { it.isNotEmpty() }
    val localCacheKey = remember(cleanLocalPath, avatarCacheVersion) {
        cleanLocalPath?.let { "local:$it:$avatarCacheVersion" }
    }

    var loadedBitmap by remember(localCacheKey, cleanUrl) {
        val cachedLocal = localCacheKey?.let { RemoteAvatarCache.get(it) }
        val cachedRemote = if (cachedLocal == null) cleanUrl?.let { RemoteAvatarCache.get(it) } else null
        mutableStateOf(cachedLocal ?: cachedRemote)
    }

    LaunchedEffect(localCacheKey, cleanLocalPath, cleanUrl) {
        if (cleanLocalPath != null && localCacheKey != null) {
            val local = loadLocalAvatarBitmap(cleanLocalPath, localCacheKey)
            if (local != null) {
                loadedBitmap = local
                return@LaunchedEffect
            }
        }
        if (cleanUrl != null) {
            loadedBitmap = loadAvatarBitmap(cleanUrl)
        } else {
            loadedBitmap = null
        }
    }

    val bitmap = loadedBitmap
    if (bitmap != null) {
        val colors = LocalCodeveanColors.current
        val avatarShape = if (!forceCircular && colors.isPaperTheme) RoundedCornerShape(4.dp) else CircleShape
        Image(
            bitmap = bitmap,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .clip(avatarShape)
                .border(1.dp, colors.hairline, avatarShape)
        )
    } else {
        ProfileMonogramAvatar(
            label = fallbackLabel,
            forceCircular = forceCircular,
            modifier = modifier
        )
    }
}

/**
 * Screen 16 — Top-Right Profile & Connections Menu Popover.
 * Anchored directly below the top-right profile avatar button in [ProjectsTopBar].
 * Organizes identity, GitHub & Git commit identity, AI Brain & App Settings shortcuts,
 * and destructive sign-out into clean grouped sections.
 */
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
    var draftAuthorName by remember { mutableStateOf(defaultAuthorName) }
    var draftAuthorEmail by remember { mutableStateOf(defaultAuthorEmail) }

    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        entered = true
    }
    val popoverScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.92f,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "profile_popover_scale"
    )
    val popoverAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(durationMillis = 130, easing = FastOutSlowInEasing),
        label = "profile_popover_alpha"
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = (if (colors.isLightSurface) 0.28f else 0.62f) * popoverAlpha))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        ) {
            val popoverShape = colors.popoverShape

            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(top = 56.dp, end = 12.dp, start = 16.dp, bottom = 16.dp)
                    .widthIn(max = 376.dp)
                    .fillMaxWidth()
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0.92f, 0f)
                        scaleX = popoverScale
                        scaleY = popoverScale
                        alpha = popoverAlpha
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
                    .testTag("account_connections_sheet"),
                horizontalAlignment = Alignment.End
            ) {
                // Top-right pointer caret aligned with the ProjectsTopBar profile avatar
                Canvas(
                    modifier = Modifier
                        .padding(end = 16.dp)
                        .size(width = 16.dp, height = 8.dp)
                ) {
                    val path = Path().apply {
                        moveTo(size.width / 2f, 0f)
                        lineTo(size.width, size.height)
                        lineTo(0f, size.height)
                        close()
                    }
                    drawPath(path = path, color = colors.surface)
                    drawPath(path = path, color = colors.hairlineStrong, style = Stroke(width = 1.dp.toPx()))
                }

                // Popover surface card
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 580.dp)
                        .shadow(
                            elevation = if (colors.isLightSurface) 14.dp else 24.dp,
                            shape = popoverShape,
                            ambientColor = colors.ink.copy(alpha = if (colors.isLightSurface) 0.12f else 0.16f),
                            spotColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.22f else 0.85f)
                        )
                        .clip(popoverShape)
                        .background(colors.surface)
                        .border(1.dp, colors.hairlineStrong, popoverShape)
                        .animateContentSize(animationSpec = codeveanQuickSpring())
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Popover top bar: Eyebrow + Title + Close button
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            RedDotIndicator(size = 6.dp)
                            Text(
                                text = stringResource(R.string.account_sheet_title),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(34.dp)
                                .testTag("account_sheet_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.sheet_close_cd),
                                tint = colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // Group 1: Identity Card (Resolved profile or Offline local-first mode)
                    ProfilePopoverGroupCard {
                        if (signedInMode == null) {
                            OfflineAuthBlock(
                                accountState = accountState,
                                isBusy = accountState.isAuthBusy,
                                onContinueWithGitHub = onContinueWithGitHub,
                                modifier = Modifier.padding(12.dp)
                            )
                        } else {
                            SignedInProfileRow(
                                accountState = accountState,
                                isBusy = accountState.isAuthBusy,
                                onSignOutClick = {
                                    clearPatOnSignOut = false
                                    showSignOutDialog = true
                                },
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }

                    // Inline auth error callout (GitHub-only auth)
                    if (!accountState.authErrorMessage.isNullOrBlank()) {
                        val errorShape = colors.innerCardShape
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(errorShape)
                                .background(colors.canvas)
                                .border(1.dp, colors.error.copy(alpha = 0.65f), errorShape)
                                .padding(12.dp)
                                .testTag("account_auth_error_banner"),
                            verticalAlignment = Alignment.Top
                        ) {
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
                    }

                    // Group 2: Connected Accounts & Git Identity
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CodeveanSectionLabel(
                            text = stringResource(R.string.account_section_connections),
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        ProfilePopoverGroupCard {
                            Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                GitHubConnectionPanel(
                                    accountState = accountState,
                                    signedInMode = signedInMode,
                                    onContinueWithGitHub = onContinueWithGitHub,
                                    onLinkGitHubAccount = onLinkGitHubAccount,
                                    onOpenGitHubPatFallback = onOpenGitHubPatFallback
                                )
                            }

                            HairlineDivider()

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
                                    .defaultMinSize(minHeight = 52.dp)
                                    .clickable(
                                        role = Role.Button,
                                        onClick = {
                                            draftAuthorName = defaultAuthorName
                                            draftAuthorEmail = defaultAuthorEmail
                                            showGitIdentityDialog = true
                                        }
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("account_git_identity_row"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Badge,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.account_git_identity_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary
                                    )
                                    Spacer(modifier = Modifier.height(1.dp))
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
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // Group 3: AI & Workspace Preferences Shortcuts
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CodeveanSectionLabel(
                            text = stringResource(R.string.account_section_local_security),
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        ProfilePopoverGroupCard {
                            // Actionable BYOK API keys row
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 52.dp)
                                    .clickable(
                                        role = Role.Button,
                                        onClick = onOpenByokKeys
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("account_byok_keys_row"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = CodeveanIcons.CoreHex,
                                    contentDescription = null,
                                    tint = colors.redDot,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.account_byok_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary
                                    )
                                    Spacer(modifier = Modifier.height(1.dp))
                                    Text(
                                        text = accountState.byokProviderSummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (accountState.hasStoredApiKey) colors.textPrimary else colors.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            HairlineDivider()

                            // App settings row
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 52.dp)
                                    .clickable(
                                        role = Role.Button,
                                        onClick = onOpenAppSettings
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("account_app_settings_row"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = stringResource(R.string.account_app_settings),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = colors.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // Group 4: Separated Destructive Sign-out Row when signed in
                    if (signedInMode != null) {
                        ProfilePopoverGroupCard {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clickable(
                                        enabled = !accountState.isAuthBusy,
                                        role = Role.Button,
                                        onClick = {
                                            clearPatOnSignOut = false
                                            showSignOutDialog = true
                                        }
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Logout,
                                    contentDescription = null,
                                    tint = colors.error,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = stringResource(R.string.account_sign_out),
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = colors.error,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSignOutDialog) {
        AlertDialog(
            onDismissRequest = { showSignOutDialog = false },
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            shape = colors.cardShape,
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
                                .clip(colors.innerCardShape)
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
            shape = colors.cardShape,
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
private fun ProfilePopoverGroupCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.innerCardShape
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.canvas)
            .border(1.dp, colors.hairline, shape),
        content = content
    )
}

@Composable
private fun OfflineAuthBlock(
    accountState: AccountConnectionsState,
    isBusy: Boolean,
    onContinueWithGitHub: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            RemoteAvatarImage(
                avatarUrl = accountState.resolvedRemoteAvatarUrl,
                customAvatarPath = accountState.resolvedCustomAvatarPath,
                avatarCacheVersion = accountState.customAvatarUpdatedAtMs,
                fallbackLabel = accountState.resolvedDisplayName,
                modifier = Modifier.size(36.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = accountState.resolvedDisplayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = accountState.resolvedHandle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        PrimaryPillButton(
            text = if (isBusy) {
                stringResource(R.string.account_connecting)
            } else {
                stringResource(R.string.account_continue_with_github)
            },
            onClick = onContinueWithGitHub,
            leadingIcon = CodeveanIcons.GitHubMark,
            enabled = !isBusy,
            minHeight = 44.dp,
            modifier = Modifier.fillMaxWidth(),
            testTag = "account_continue_github_button"
        )
    }
}

@Composable
private fun SignedInProfileRow(
    accountState: AccountConnectionsState,
    isBusy: Boolean,
    onSignOutClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val primaryTitle = accountState.resolvedDisplayName
    val secondarySubtitle = accountState.resolvedHandle

    Column(
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RemoteAvatarImage(
                avatarUrl = accountState.resolvedRemoteAvatarUrl,
                customAvatarPath = accountState.resolvedCustomAvatarPath,
                avatarCacheVersion = accountState.customAvatarUpdatedAtMs,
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = secondarySubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (accountState.isFounderAccount) {
                        FounderBadgePill(modifier = Modifier.testTag("account_founder_badge"))
                    }
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            SheetCompactOutlinedButton(
                text = stringResource(R.string.account_sign_out),
                onClick = onSignOutClick,
                enabled = !isBusy,
                testTag = "account_sign_out_button"
            )
        }

        if (accountState.isGitHubConnected) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.testTag("account_linked_provider_pills")
            ) {
                ProviderPill(label = stringResource(R.string.account_provider_github))
            }
        }
    }
}

@Composable
private fun ProviderPill(label: String) {
    val colors = LocalCodeveanColors.current
    val shape = colors.chipShape
    Box(
        modifier = Modifier
            .clip(shape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, shape)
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
        val isPrimaryGitHubSession = signedInMode?.primaryProvider == AuthProvider.GITHUB &&
            accountState.isGitHubConnected && !isExpired
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!isPrimaryGitHubSession) {
                GitHubIdenticonAvatar(modifier = Modifier.size(34.dp))
                Spacer(modifier = Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = when {
                            isPrimaryGitHubSession -> stringResource(R.string.account_github_access_title)
                            accountState.isGitHubConnected -> accountState.gitHubHandle
                            else -> "GitHub"
                        },
                        style = MaterialTheme.typography.titleSmall,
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
                val statusSubtitle = when {
                    isExpired -> stringResource(R.string.account_github_expired_subtitle)
                    isOffline -> stringResource(R.string.account_github_offline_subtitle)
                    !accountState.isGitHubConnected -> stringResource(R.string.account_github_not_linked_subtitle)
                    else -> null
                }
                if (statusSubtitle != null) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = statusSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted
                    )
                }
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
                    .padding(start = if (isPrimaryGitHubSession) 0.dp else 46.dp, bottom = 2.dp)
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
                leadingIcon = CodeveanIcons.GitHubMark,
                enabled = !accountState.isAuthBusy,
                minHeight = 42.dp,
                modifier = Modifier.fillMaxWidth(),
                testTag = "account_github_reconnect_button"
            )
        } else if (signedInMode?.primaryProvider == AuthProvider.GOOGLE && !accountState.isGitHubConnected) {
            Spacer(modifier = Modifier.height(10.dp))
            PrimaryPillButton(
                text = if (accountState.isAuthBusy) {
                    stringResource(R.string.account_connecting)
                } else {
                    stringResource(R.string.account_connect_github_account)
                },
                onClick = onLinkGitHubAccount,
                leadingIcon = CodeveanIcons.GitHubMark,
                enabled = !accountState.isAuthBusy,
                minHeight = 42.dp,
                modifier = Modifier.fillMaxWidth(),
                testTag = "account_link_github_button"
            )
            Spacer(modifier = Modifier.height(6.dp))
            GitHubPatAdvancedDisclosure(
                onOpenGitHubPatFallback = onOpenGitHubPatFallback,
                enabled = !accountState.isAuthBusy
            )
        } else if (signedInMode == null && !accountState.isGitHubConnected) {
            Spacer(modifier = Modifier.height(4.dp))
            GitHubPatAdvancedDisclosure(
                onOpenGitHubPatFallback = onOpenGitHubPatFallback,
                enabled = !accountState.isAuthBusy
            )
        }
    }
}

@Composable
private fun GitHubPatAdvancedDisclosure(
    onOpenGitHubPatFallback: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    var expanded by remember { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "pat_disclosure_chevron"
    )

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clip(colors.innerCardShape)
                .clickable(
                    role = Role.Button,
                    onClick = { expanded = !expanded }
                )
                .padding(horizontal = 4.dp, vertical = 6.dp)
                .testTag("account_pat_advanced_toggle"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.account_pat_advanced_toggle),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer { rotationZ = chevronRotation }
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(animationSpec = tween(180)) + fadeIn(animationSpec = tween(160)),
            exit = shrinkVertically(animationSpec = tween(160)) + fadeOut(animationSpec = tween(140))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 2.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FineGrainedPatChecklist()
                OutlinedButton(
                    onClick = onOpenGitHubPatFallback,
                    enabled = enabled,
                    shape = colors.pillShape,
                    border = BorderStroke(1.dp, colors.hairlineStrong),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colors.surfaceSubtle,
                        contentColor = colors.textPrimary
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                        .testTag("account_paste_pat_fallback")
                ) {
                    Text(
                        text = stringResource(R.string.account_pat_open_input),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun FineGrainedPatChecklist(
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.innerCardShape
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface.copy(alpha = 0.65f))
            .border(1.dp, colors.hairline, shape)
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

    val shape = colors.chipShape
    Row(
        modifier = Modifier
            .clip(shape)
            .background(accentColor.copy(alpha = 0.14f))
            .border(1.dp, accentColor.copy(alpha = 0.45f), shape)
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
    forceCircular: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val initial = label.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "C"
    val avatarShape = if (!forceCircular && colors.isPaperTheme) RoundedCornerShape(4.dp) else CircleShape
    Box(
        modifier = modifier
            .clip(avatarShape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.hairline, avatarShape),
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
    val shape = colors.pillShape
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        border = BorderStroke(1.dp, colors.hairlineStrong),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = colors.surfaceSubtle,
            contentColor = colors.textPrimary
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        modifier = Modifier
            .defaultMinSize(minHeight = 40.dp)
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
    val shape = if (colors.isPaperTheme) RoundedCornerShape(4.dp) else RoundedCornerShape(8.dp)
    val grid = listOf(
        listOf(1, 0, 1, 0, 1),
        listOf(0, 1, 1, 1, 0),
        listOf(1, 1, 0, 1, 1),
        listOf(0, 1, 0, 1, 0),
        listOf(1, 0, 1, 0, 1)
    )
    Box(
        modifier = modifier
            .clip(shape)
            .background(colors.surfaceMuted),
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier.size(26.dp)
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
