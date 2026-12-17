package com.sidvean.codevean.feature.social

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.social.BioLinkSanitizer
import com.sidvean.codevean.core.data.social.SocialStory
import com.sidvean.codevean.core.data.social.StoryAuthorRing
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalReducedMotion
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.popoverShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.feature.projects.RemoteAvatarImage
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

private const val STORY_DURATION_MS = 8_000L

internal fun canShowStoryStarAction(
    isOwnStory: Boolean,
    isGitHubConnected: Boolean
): Boolean = !isOwnStory && isGitHubConnected

internal fun canShowStoryReportAction(
    isOwnStory: Boolean,
    isGitHubConnected: Boolean
): Boolean = !isOwnStory && isGitHubConnected

/**
 * Full-screen 24h Code Card & Photo Story Viewer.
 *
 * Interactions:
 * - Tap left 30% -> previous story / previous ring
 * - Tap right 70% -> next story / next ring
 * - Press & hold -> pause progress timer cleanly
 * - Tappable author header -> opens [PublicProfileScreen]
 * - Photo stories render full-bleed on dark Carbon OLED (#050505) with smooth fade-in,
 *   top/bottom legibility scrims, and 24h auto-expiring `cacheDir` media caching
 * - Captions sanitize links so ONLY `https://github.com/...` URLs are clickable
 * - 1-tap "Open / Clone Repo" CTA when linked repo + allowClone is enabled
 * - Private viewer count shown ONLY on the author's own stories
 * - Report / Delete (own) / Founder Delete (when [isFounderAccount] is true)
 */
@Composable
fun StoryViewerScreen(
    rings: List<StoryAuthorRing>,
    initialRingIndex: Int,
    ownGithubLogin: String?,
    isFounderAccount: Boolean,
    okHttpClient: OkHttpClient,
    onMarkStoryViewed: (String) -> Unit,
    onOpenAuthorProfile: (String) -> Unit,
    onCloneLinkedRepo: (String) -> Unit,
    onTryCodeSnippet: (code: String, language: String) -> Unit = { _, _ -> },
    onDeleteStory: (storyId: String, isFounderAdminDelete: Boolean) -> Unit,
    onReportStory: (storyId: String, reason: String) -> Unit,
    onClose: () -> Unit,
    isGitHubConnected: Boolean = true,
    busyStarStoryIds: Set<String> = emptySet(),
    storyViewersState: StoryViewersUiState = StoryViewersUiState(),
    hasSeenStarHint: Boolean = true,
    onOpenStoryViewers: (String) -> Unit = {},
    onRetryStoryViewers: () -> Unit = {},
    onDismissStoryViewers: () -> Unit = {},
    onToggleStarStory: (story: SocialStory, onStarredSuccess: () -> Unit) -> Unit = { _, _ -> },
    onStarHintShown: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val reducedMotion = LocalReducedMotion.current
    val haptics = rememberCodeveanHaptics()
    val context = LocalContext.current
    BackHandler(onBack = onClose)

    // Auto-prune cached photo story images older than 24 hours whenever the viewer opens
    LaunchedEffect(Unit) {
        StoryImageCache.pruneExpired(context)
    }

    if (rings.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }

    var ringIndex by remember(initialRingIndex) {
        mutableIntStateOf(initialRingIndex.coerceIn(0, rings.lastIndex))
    }
    val currentRing = rings.getOrNull(ringIndex) ?: run {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    var storyIndex by remember(ringIndex) {
        mutableIntStateOf(
            currentRing.stories.indexOfFirst { !it.hasViewed }.takeIf { it >= 0 } ?: 0
        )
    }
    val safeStoryIndex = storyIndex.coerceIn(0, (currentRing.stories.size - 1).coerceAtLeast(0))
    val currentStory = currentRing.stories.getOrNull(safeStoryIndex) ?: run {
        LaunchedEffect(Unit) { onClose() }
        return
    }

    var isPaused by remember { mutableStateOf(false) }
    var progress by remember(currentStory.id) { mutableFloatStateOf(0f) }
    var menuExpanded by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }
    var reportReason by remember { mutableStateOf("") }
    var firstStarHintMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(firstStarHintMessage) {
        if (firstStarHintMessage != null) {
            delay(3_200L)
            firstStarHintMessage = null
        }
    }

    // Photo Story loading state (cached in cacheDir with 24h auto-eviction)
    var photoBitmap by remember(currentStory.id) { mutableStateOf<Bitmap?>(null) }
    var isPhotoLoading by remember(currentStory.id) { mutableStateOf(currentStory.isPhotoStory) }
    var photoLoadError by remember(currentStory.id) { mutableStateOf<String?>(null) }
    var photoRetryNonce by remember(currentStory.id) { mutableIntStateOf(0) }

    LaunchedEffect(currentStory.id, currentStory.imageUrl, photoRetryNonce) {
        if (!currentStory.isPhotoStory) {
            photoBitmap = null
            isPhotoLoading = false
            photoLoadError = null
            return@LaunchedEffect
        }
        val imageUrl = currentStory.imageUrl.orEmpty()
        isPhotoLoading = true
        photoLoadError = null
        val loaded = StoryImageCache.loadStoryBitmap(
            context = context,
            okHttpClient = okHttpClient,
            imageUrl = imageUrl
        )
        isPhotoLoading = false
        loaded.onSuccess { bmp ->
            photoBitmap = bmp
            photoLoadError = null
        }.onFailure { err ->
            photoBitmap = null
            photoLoadError = err.message ?: "Unable to load photo story."
        }
    }

    val isOwnStory = currentRing.isOwnRing ||
        (!ownGithubLogin.isNullOrBlank() && currentStory.authorLogin.equals(ownGithubLogin, ignoreCase = true))

    fun goNext() {
        if (safeStoryIndex < currentRing.stories.lastIndex) {
            storyIndex = safeStoryIndex + 1
        } else if (ringIndex < rings.lastIndex) {
            ringIndex += 1
        } else {
            onClose()
        }
    }

    fun goPrevious() {
        if (safeStoryIndex > 0) {
            storyIndex = safeStoryIndex - 1
        } else if (ringIndex > 0) {
            ringIndex -= 1
        } else {
            progress = 0f
        }
    }

    LaunchedEffect(currentStory.id) {
        onMarkStoryViewed(currentStory.id)
    }

    LaunchedEffect(
        currentStory.id,
        isPaused,
        menuExpanded,
        showReportDialog,
        storyViewersState.isVisible,
        isPhotoLoading,
        photoLoadError,
        reducedMotion
    ) {
        if (reducedMotion) return@LaunchedEffect
        val tickMs = 50L
        while (progress < 1f) {
            delay(tickMs)
            if (!isPaused &&
                !menuExpanded &&
                !showReportDialog &&
                !storyViewersState.isVisible &&
                !isPhotoLoading &&
                photoLoadError == null
            ) {
                progress = (progress + tickMs.toFloat() / STORY_DURATION_MS).coerceAtMost(1f)
            }
        }
        if (progress >= 1f) {
            goNext()
        }
    }

    val photoFadeAlpha by animateFloatAsState(
        targetValue = if (photoBitmap != null) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = 220),
        label = "photo_story_fade"
    )

    val isPhoto = currentStory.isPhotoStory
    val canvasColor = if (isPhoto) Color.Black else colors.canvas
    val chromePrimary = if (isPhoto) Color(0xFFF5F5F5) else colors.textPrimary
    val chromeSecondary = if (isPhoto) Color(0xFFE0E0E0) else colors.textSecondary
    val chromeMuted = if (isPhoto) Color(0xFFBDBDBD) else colors.textMuted
    val chromeAccent = if (isPhoto) Color(0xFFFF6670) else colors.accent
    val pillBg = if (isPhoto) Color(0xCC141418) else colors.surfaceElevated
    val pillBorder = if (isPhoto) Color.White.copy(alpha = 0.22f) else colors.hairlineStrong
    val primaryCtaBg = if (isPhoto) Color(0xFFF5F2EC) else colors.primaryButtonBg
    val primaryCtaFg = if (isPhoto) Color(0xFF111111) else colors.primaryButtonContent
    val progressTrack = if (isPhoto) Color.White.copy(alpha = 0.26f) else colors.hairlineStrong
    val progressFilled = if (isPhoto) Color.White else colors.textPrimary

    val actionPreviousLabel = stringResource(R.string.social_story_action_previous)
    val actionNextLabel = stringResource(R.string.social_story_action_next)
    val actionPauseLabel = stringResource(R.string.social_story_action_pause)
    val actionResumeLabel = stringResource(R.string.social_story_action_resume)
    val pausedStateDesc = stringResource(R.string.social_story_state_paused)
    val playingStateDesc = stringResource(R.string.social_story_state_playing)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(canvasColor)
            .pointerInput(currentStory.id, ringIndex, safeStoryIndex) {
                detectTapGestures(
                    onPress = {
                        isPaused = true
                        tryAwaitRelease()
                        isPaused = false
                    },
                    onTap = { offset ->
                        if (offset.x < size.width * 0.30f) {
                            goPrevious()
                        } else {
                            goNext()
                        }
                    }
                )
            }
            .semantics {
                stateDescription = if (isPaused || reducedMotion) pausedStateDesc else playingStateDesc
                customActions = listOf(
                    CustomAccessibilityAction(actionPreviousLabel) {
                        goPrevious()
                        true
                    },
                    CustomAccessibilityAction(actionNextLabel) {
                        goNext()
                        true
                    },
                    CustomAccessibilityAction(if (isPaused) actionResumeLabel else actionPauseLabel) {
                        isPaused = !isPaused
                        true
                    }
                )
            }
            .testTag("story_viewer_screen")
    ) {
        // Full-bleed Photo Story layer behind chrome overlays
        if (isPhoto) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .testTag("story_viewer_photo_layer"),
                contentAlignment = Alignment.Center
            ) {
                val bmp = photoBitmap
                if (bmp != null) {
                    val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = stringResource(
                            R.string.social_story_photo_cd,
                            currentStory.normalizedAuthorHandle
                        ),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(photoFadeAlpha)
                            .testTag("story_viewer_photo_image")
                    )
                } else if (isPhotoLoading) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            color = chromeAccent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = stringResource(R.string.social_story_photo_loading),
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.5.sp
                            ),
                            color = chromeMuted
                        )
                    }
                } else if (photoLoadError != null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .padding(horizontal = 32.dp)
                            .clip(colors.cardShape)
                            .background(Color(0xFF141418))
                            .border(1.dp, Color.White.copy(alpha = 0.2f), colors.cardShape)
                            .padding(horizontal = 20.dp, vertical = 18.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.BrokenImage,
                            contentDescription = null,
                            tint = chromeMuted,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = stringResource(R.string.social_story_photo_error),
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = chromePrimary
                        )
                        TextButton(
                            onClick = { photoRetryNonce++ },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("story_viewer_photo_retry")
                        ) {
                            Text(
                                text = stringResource(R.string.social_retry_cta),
                                color = chromeAccent,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // Subtle top & bottom gradient scrims for crisp legibility over full-bleed photos
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.78f),
                                Color.Black.copy(alpha = 0.32f),
                                Color.Transparent
                            )
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.56f),
                                Color.Black.copy(alpha = 0.88f)
                            )
                        )
                    )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Segmented top progress bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                currentRing.stories.forEachIndexed { idx, _ ->
                    val barFill = when {
                        idx < safeStoryIndex -> 1f
                        idx == safeStoryIndex -> progress
                        else -> 0f
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(2.5.dp)
                            .clip(CircleShape)
                            .background(progressTrack)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(barFill)
                                .background(if (idx == safeStoryIndex) chromeAccent else progressFilled)
                        )
                    }
                }
            }

            // Author header (tappable -> PublicProfileScreen) + overflow + close
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(colors.innerCardShape)
                        .clickable(role = Role.Button) {
                            haptics.navTick()
                            onOpenAuthorProfile(currentStory.normalizedAuthorHandle)
                        }
                        .padding(vertical = 6.dp, horizontal = 4.dp)
                        .testTag("story_viewer_author_header"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    RemoteAvatarImage(
                        avatarUrl = currentStory.authorAvatarUrl,
                        customAvatarPath = null,
                        avatarCacheVersion = 0L,
                        fallbackLabel = currentStory.authorDisplayName.ifBlank { currentStory.normalizedAuthorHandle },
                        forceCircular = true,
                        contentDescription = currentStory.normalizedAuthorHandle,
                        modifier = Modifier
                            .size(36.dp)
                            .border(1.dp, pillBorder, CircleShape)
                    )
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "@${currentStory.normalizedAuthorHandle}",
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = chromePrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (currentStory.authorIsFounder) {
                                Icon(
                                    imageVector = CodeveanIcons.CoreHex,
                                    contentDescription = null,
                                    tint = chromeAccent,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                            Text(
                                text = formatStoryAge(currentStory.createdAtEpochMs),
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp
                                ),
                                color = chromeMuted
                            )
                        }
                        if (currentStory.authorLogin.isNotBlank()) {
                            Text(
                                text = "github.com/${currentStory.authorLogin}",
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 10.5.sp
                                ),
                                color = chromeMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                val canShowReport = canShowStoryReportAction(
                    isOwnStory = isOwnStory,
                    isGitHubConnected = isGitHubConnected
                )
                val canShowFounderDelete = !isOwnStory && isGitHubConnected && isFounderAccount
                val hasOverflowMenuActions = isOwnStory || canShowReport || canShowFounderDelete

                if (hasOverflowMenuActions) {
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("story_viewer_more_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = stringResource(R.string.workspace_more_actions_cd),
                                tint = chromeSecondary
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            modifier = Modifier
                                .clip(colors.popoverShape)
                                .background(colors.surfaceElevated)
                        ) {
                            if (isOwnStory) {
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = null,
                                            tint = colors.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    text = {
                                        Text(
                                            text = stringResource(R.string.social_story_delete),
                                            color = colors.error
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onDeleteStory(currentStory.id, false)
                                    },
                                    modifier = Modifier.testTag("story_viewer_delete_own")
                                )
                            } else {
                                if (canShowReport) {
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
                                        modifier = Modifier.testTag("story_viewer_report")
                                    )
                                }
                                if (canShowFounderDelete) {
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Outlined.DeleteOutline,
                                                contentDescription = null,
                                                tint = colors.error,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        text = {
                                            Text(
                                                text = stringResource(R.string.social_story_founder_delete),
                                                color = colors.error
                                            )
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            onDeleteStory(currentStory.id, true)
                                        },
                                        modifier = Modifier.testTag("story_viewer_founder_delete")
                                    )
                                }
                            }
                        }
                    }
                }

                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("story_viewer_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = chromeSecondary
                    )
                }
            }

            // Center content: Photo spacer (photo renders full-bleed behind) OR syntax-highlighted code card
            if (isPhoto) {
                Spacer(modifier = Modifier.weight(1f))
            } else {
                val highlightedCode = remember(currentStory.id, currentStory.code, colors.isLightSurface) {
                    highlightStoryCode(currentStory.code, isPaperTheme = colors.isLightSurface)
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(colors.cardShape)
                        .background(colors.surface)
                        .border(1.dp, colors.hairlineStrong, colors.cardShape)
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(colors.chipShape)
                                .background(colors.accent.copy(alpha = 0.14f))
                                .border(1.dp, colors.accent.copy(alpha = 0.4f), colors.chipShape)
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = currentStory.language.ifBlank { "CODE" }.uppercase(),
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.8.sp
                                ),
                                color = colors.accent
                            )
                        }
                        if (!currentStory.repoSlug.isNullOrBlank()) {
                            Text(
                                text = currentStory.repoSlug,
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

                    Spacer(modifier = Modifier.height(12.dp))

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = highlightedCode,
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 13.sp,
                                lineHeight = 20.sp
                            ),
                            modifier = Modifier.testTag("story_viewer_code_block")
                        )
                    }
                }
            }

            // Caption overlay (with sanitized https://github.com-only clickable links)
            if (currentStory.caption.isNotBlank()) {
                val annotatedCaption = remember(currentStory.id, currentStory.caption, chromeAccent) {
                    buildSanitizedStoryCaption(currentStory.caption, linkColor = chromeAccent)
                }
                Text(
                    text = annotatedCaption,
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = chromePrimary
                    ),
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .testTag("story_viewer_caption")
                )
            }

            // One-time subtle first-Star caption hint ("Starred · Only @handle can see this.")
            val activeStarHint = firstStarHintMessage
            if (activeStarHint != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .clip(colors.pillShape)
                        .background(pillBg)
                        .border(1.dp, chromeAccent.copy(alpha = 0.45f), colors.pillShape)
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                        .testTag("story_viewer_first_star_hint")
                ) {
                    Text(
                        text = activeStarHint,
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = chromePrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Bottom metadata row: private Seen by N pill (own only) OR optional CTAs + Private Star pill (others)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (isOwnStory) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(colors.pillShape)
                            .background(pillBg)
                            .border(1.dp, pillBorder, colors.pillShape)
                            .clickable(role = Role.Button) {
                                haptics.navTick()
                                onOpenStoryViewers(currentStory.id)
                            }
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .testTag("story_viewer_seen_by_pill")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Visibility,
                            contentDescription = null,
                            tint = chromeSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.social_story_seen_by, currentStory.viewCount),
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = chromePrimary
                        )
                    }
                } else if (isPhoto && !currentStory.repoSlug.isNullOrBlank() && !currentStory.allowClone) {
                    Text(
                        text = currentStory.repoSlug,
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp
                        ),
                        color = chromeMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }

                val linkedSlug = currentStory.repoSlug?.takeIf { it.isNotBlank() && currentStory.allowClone }
                val canTryCode = !isPhoto &&
                    currentStory.code.isNotBlank() &&
                    (currentStory.allowClone || currentStory.repoSlug.isNullOrBlank())

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (canTryCode) {
                        val tryIsPrimary = linkedSlug == null
                        Row(
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(colors.pillShape)
                                .background(if (tryIsPrimary) primaryCtaBg else pillBg)
                                .border(
                                    width = 1.dp,
                                    color = if (tryIsPrimary) primaryCtaBg else pillBorder,
                                    shape = colors.pillShape
                                )
                                .clickable(role = Role.Button) {
                                    haptics.navTick()
                                    onTryCodeSnippet(currentStory.code, currentStory.language)
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                .testTag("story_viewer_try_in_codevean_cta"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Code,
                                contentDescription = null,
                                tint = if (tryIsPrimary) primaryCtaFg else chromePrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.social_story_try_in_codevean),
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = if (tryIsPrimary) primaryCtaFg else chromePrimary,
                                maxLines = 1
                            )
                        }
                    }

                    if (linkedSlug != null) {
                        Button(
                            onClick = {
                                haptics.navTick()
                                onCloneLinkedRepo(linkedSlug)
                            },
                            shape = colors.pillShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = primaryCtaBg,
                                contentColor = primaryCtaFg
                            ),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("story_viewer_clone_repo_cta")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.social_story_open_clone_repo),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }

                    // Private Star button — ONLY on other users' stories when signed in, NEVER showing public star counts
                    if (canShowStoryStarAction(isOwnStory = isOwnStory, isGitHubConnected = isGitHubConnected)) {
                        val isStarred = currentStory.isStarred
                        val isStarBusy = currentStory.id in busyStarStoryIds
                        Row(
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .alpha(if (isStarBusy) 0.6f else 1f)
                                .clip(colors.pillShape)
                                .background(
                                    if (isStarred) chromeAccent.copy(alpha = 0.16f)
                                    else pillBg
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (isStarred) chromeAccent.copy(alpha = 0.65f)
                                    else pillBorder,
                                    shape = colors.pillShape
                                )
                                .clickable(enabled = !isStarBusy, role = Role.Button) {
                                    haptics.navTick()
                                    val shouldShowFirstStarHint = !isStarred && !hasSeenStarHint
                                    val authorHandle = currentStory.normalizedAuthorHandle
                                    onToggleStarStory(currentStory) {
                                        if (shouldShowFirstStarHint) {
                                            firstStarHintMessage = context.getString(
                                                R.string.social_story_star_first_hint,
                                                authorHandle
                                            )
                                            onStarHintShown()
                                        }
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                .testTag("story_viewer_star_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (isStarred) Icons.Rounded.Star else Icons.Outlined.StarBorder,
                                contentDescription = null,
                                tint = if (isStarred) chromeAccent else chromePrimary,
                                modifier = Modifier.size(17.dp)
                            )
                            Text(
                                text = stringResource(
                                    if (isStarred) R.string.social_story_starred_cta
                                    else R.string.social_story_star_cta
                                ),
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = if (isStarred) chromeAccent else chromePrimary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }

    if (storyViewersState.isVisible) {
        StoryViewersSheet(
            state = storyViewersState,
            onSelectViewer = { viewer ->
                onDismissStoryViewers()
                onOpenAuthorProfile(viewer.normalizedHandle)
            },
            onRetry = onRetryStoryViewers,
            onDismiss = onDismissStoryViewers
        )
    }

    if (showReportDialog) {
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
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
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
                        onReportStory(currentStory.id, reportReason.ifBlank { "Inappropriate content or spam" })
                    }
                ) {
                    Text(
                        text = stringResource(R.string.social_menu_report),
                        color = colors.error,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
    }
}

private fun buildSanitizedStoryCaption(
    caption: String,
    linkColor: Color
): AnnotatedString = buildAnnotatedString {
    val segments = BioLinkSanitizer.parseBioSegments(caption)
    segments.forEach { segment ->
        val url = segment.clickableUrl
        if (url != null) {
            withLink(
                LinkAnnotation.Url(
                    url = url,
                    styles = TextLinkStyles(
                        style = SpanStyle(
                            color = linkColor,
                            fontWeight = FontWeight.Medium,
                            textDecoration = TextDecoration.Underline
                        )
                    )
                )
            ) {
                append(segment.text)
            }
        } else {
            append(segment.text)
        }
    }
}

private fun formatStoryAge(createdAtMs: Long): String {
    if (createdAtMs <= 0L) return "now"
    val diff = (System.currentTimeMillis() - createdAtMs).coerceAtLeast(0L)
    val mins = TimeUnit.MILLISECONDS.toMinutes(diff)
    val hours = TimeUnit.MILLISECONDS.toHours(diff)
    return when {
        mins < 1L -> "now"
        mins < 60L -> "${mins}m"
        else -> "${hours}h"
    }
}

