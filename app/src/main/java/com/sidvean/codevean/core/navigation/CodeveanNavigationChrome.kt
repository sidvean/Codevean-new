package com.sidvean.codevean.core.navigation

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material3.Icon
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.dockPillShape
import com.sidvean.codevean.core.designsystem.dockShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.feature.projects.ProjectsLoadState
import com.sidvean.codevean.feature.social.CreateStoryMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val ROUTE_ONBOARDING = "onboarding"
internal const val ROUTE_PROFILE = "profile"
internal const val ROUTE_PUBLIC_PROFILE_PATTERN = "public_profile/{handle}"
internal const val ROUTE_PROJECTS_HOME = "projects_home"
internal const val ROUTE_WORKSPACE = "workspace"
internal const val ROUTE_CORE_REVIEW = "core_review"
internal const val ROUTE_CORE_SPLIT = "core_split"
internal const val ROUTE_CORE_LEARN = "core_learn"
internal const val ROUTE_TOOLS_AI_BRAIN = "tools_ai_brain"
internal const val ROUTE_TOOLS_GITHUB = "tools_github"
internal const val ROUTE_TOOLS_ISSUES = "tools_issues"
internal const val ROUTE_TOOLS_APP_SETTINGS = "tools_app_settings"
internal const val ROUTE_TOOLS_CORE_MEMORY = "tools_core_memory"
internal const val ROUTE_TOOLS_KEYBOARD_ACCESSORY = "tools_keyboard_accessory"

internal data class StoryComposerPrefill(
    val code: String? = null,
    val language: String? = null,
    val repoSlug: String? = null,
    val mode: CreateStoryMode? = null
)

/**
 * 3-tab destinations inside an active Codevean Workspace (`ROUTE_WORKSPACE`).
 */
enum class WorkspaceTab(
    val route: String,
    @StringRes val labelRes: Int,
    val testTag: String
) {
    CODE(route = "code", labelRes = R.string.nav_code, testTag = "nav_tab_code"),
    CORE(route = "core", labelRes = R.string.nav_core, testTag = "nav_tab_core"),
    GITHUB(route = "github", labelRes = R.string.nav_github, testTag = "nav_tab_github");

    fun icon(): ImageVector = when (this) {
        CODE -> CodeveanIcons.CodeSlash
        CORE -> CodeveanIcons.CoreHex
        GITHUB -> CodeveanIcons.GitBranch
    }
}

internal fun canShowSocialFeatureSpotlight(
    hasCompletedOnboarding: Boolean?,
    hasSeenSocialSpotlight: Boolean?,
    hasEvaluatedOnboardingGate: Boolean,
    isGitHubConnected: Boolean,
    isProjectsRoute: Boolean,
    isProjectsContentLoaded: Boolean,
    isSearchActive: Boolean,
    hasActiveSheet: Boolean,
    hasPendingDialog: Boolean,
    hasVisibleAnnouncement: Boolean,
    showUpdateSheet: Boolean,
    isAnySocialOverlayOpen: Boolean
): Boolean = hasCompletedOnboarding == true &&
    hasSeenSocialSpotlight == false &&
    hasEvaluatedOnboardingGate &&
    isGitHubConnected &&
    isProjectsRoute &&
    isProjectsContentLoaded &&
    !isSearchActive &&
    !hasActiveSheet &&
    !hasPendingDialog &&
    !hasVisibleAnnouncement &&
    !showUpdateSheet &&
    !isAnySocialOverlayOpen

internal enum class OnboardingGateDecision {
    WAIT,
    SHOW_ONBOARDING,
    SKIP_TO_HOME
}

internal fun isProjectsLoadReady(loadState: ProjectsLoadState): Boolean =
    loadState is ProjectsLoadState.Empty || loadState is ProjectsLoadState.Content

internal fun evaluateOnboardingGate(
    hasEvaluated: Boolean,
    hasCompletedOnboarding: Boolean?,
    loadState: ProjectsLoadState,
    currentRoute: String?
): OnboardingGateDecision {
    if (hasEvaluated || hasCompletedOnboarding == null || currentRoute == null) {
        return OnboardingGateDecision.WAIT
    }
    val hasZeroProjects = when (loadState) {
        is ProjectsLoadState.Empty -> true
        is ProjectsLoadState.Content -> loadState.workspaces.isEmpty()
        is ProjectsLoadState.Loading,
        is ProjectsLoadState.Error -> return OnboardingGateDecision.WAIT
    }
    return if (!hasCompletedOnboarding && hasZeroProjects && currentRoute == ROUTE_PROJECTS_HOME) {
        OnboardingGateDecision.SHOW_ONBOARDING
    } else {
        OnboardingGateDecision.SKIP_TO_HOME
    }
}

/**
 * Icon-only slidable floating bottom pill dock ("island") shown inside `ROUTE_WORKSPACE`.
 */
@Composable
internal fun CodeveanBottomNavigationBar(
    activeTab: WorkspaceTab,
    pageProgress: Float,
    isVisible: Boolean,
    isImmersiveHidden: Boolean = false,
    isImeVisible: Boolean = false,
    onTabSelected: (WorkspaceTab) -> Unit,
    onRevealDock: () -> Unit = {},
    onCoreTabBoundsChanged: (Rect) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val tabs = WorkspaceTab.entries
    val activeIndex = tabs.indexOf(activeTab).coerceAtLeast(0)

    val hiddenOffsetPx = with(density) { 96.dp.toPx() }
    val translationY by animateFloatAsState(
        targetValue = if (isVisible) 0f else hiddenOffsetPx,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "floating_dock_translation_y"
    )
    val dockAlpha by animateFloatAsState(
        targetValue = if (isVisible) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "floating_dock_alpha"
    )

    var trackWidthPx by remember { mutableFloatStateOf(0f) }
    var isDragging by remember { mutableStateOf(false) }
    var dragCenterX by remember { mutableFloatStateOf(0f) }
    var dragHoveredIndex by remember { mutableIntStateOf(activeIndex) }
    var totalDragX by remember { mutableFloatStateOf(0f) }
    val flickThresholdPx = with(density) { 24.dp.toPx() }
    var tapPulseCounter by remember { mutableIntStateOf(0) }
    val tapPulseAnim = remember { Animatable(0f) }

    LaunchedEffect(tapPulseCounter) {
        if (tapPulseCounter > 0) {
            tapPulseAnim.snapTo(1f)
            tapPulseAnim.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = 0.50f,
                    stiffness = Spring.StiffnessMedium
                )
            )
        }
    }

    val latestIsVisible = rememberUpdatedState(isVisible)
    val latestActiveTab = rememberUpdatedState(activeTab)
    val latestOnTabSelected = rememberUpdatedState(onTabSelected)

    val slotWidthPx = if (trackWidthPx > 0f) trackWidthPx / tabs.size else 0f
    val targetIndicatorCenterX = when {
        trackWidthPx <= 0f -> 0f
        isDragging -> dragCenterX.coerceIn(slotWidthPx * 0.5f, trackWidthPx - slotWidthPx * 0.5f)
        else -> slotWidthPx * (pageProgress.coerceIn(0f, tabs.lastIndex.toFloat()) + 0.5f)
    }

    val animatedIndicatorCenterX by animateFloatAsState(
        targetValue = targetIndicatorCenterX,
        animationSpec = spring(
            dampingRatio = if (isDragging) Spring.DampingRatioNoBouncy else 0.80f,
            stiffness = if (isDragging) Spring.StiffnessHigh else Spring.StiffnessMedium
        ),
        label = "floating_dock_indicator_x"
    )
    val dragFactor by animateFloatAsState(
        targetValue = if (isDragging) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "floating_dock_drag_factor"
    )

    val pageFrac = pageProgress - floor(pageProgress)
    val swipeMidStretch = if (isDragging) 0f else sin(pageFrac * PI.toFloat()).coerceIn(0f, 1f)
    val travelStretch = if (slotWidthPx > 0f) {
        (abs(targetIndicatorCenterX - animatedIndicatorCenterX) / slotWidthPx).coerceIn(0f, 1.4f)
    } else {
        0f
    }
    val tapPulse = tapPulseAnim.value

    val basePillWidthPx = if (slotWidthPx > 0f) {
        (slotWidthPx * 0.72f).coerceIn(
            with(density) { 58.dp.toPx() },
            with(density) { 82.dp.toPx() }
        )
    } else {
        with(density) { 68.dp.toPx() }
    }
    val basePillHeightPx = with(density) { 40.dp.toPx() }

    val pillWidthPx = basePillWidthPx * (
        1f + travelStretch * 0.28f + swipeMidStretch * 0.22f + tapPulse * 0.16f + dragFactor * 0.10f
    )
    val pillHeightPx = basePillHeightPx * (
        1f - travelStretch * 0.08f - swipeMidStretch * 0.07f - tapPulse * 0.08f - dragFactor * 0.03f
    )
    val pillWidthDp = with(density) { pillWidthPx.toDp() }
    val pillHeightDp = with(density) { pillHeightPx.toDp() }
    val dockContainerShape = colors.dockShape
    val pillShape = colors.dockPillShape

    val highlightedIndex = if (isDragging) {
        dragHoveredIndex
    } else {
        pageProgress.roundToInt().coerceIn(0, tabs.lastIndex)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        if (isImmersiveHidden && !isImeVisible) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.55f)
                    .minimumInteractiveComponentSize()
                    .height(28.dp)
                    .align(Alignment.BottomCenter)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onRevealDock
                    )
                    .testTag("floating_dock_reveal_grabber"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 32.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(colors.textMuted.copy(alpha = 0.45f))
                )
            }
        }

        if (isVisible || dockAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .padding(horizontal = 24.dp)
                    .widthIn(max = 360.dp)
                    .fillMaxWidth()
                    .graphicsLayer {
                        this.translationY = translationY
                        this.alpha = dockAlpha
                    }
                    .shadow(
                        elevation = if (colors.isLightSurface) 10.dp else 20.dp,
                        shape = dockContainerShape,
                        clip = false,
                        ambientColor = colors.ink.copy(alpha = if (colors.isLightSurface) 0.10f else 0.14f),
                        spotColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.18f else 0.78f)
                    )
                    .clip(dockContainerShape)
                    .background(colors.surfaceElevated.copy(alpha = if (colors.isLightSurface) 0.96f else 0.88f))
                    .border(1.dp, colors.hairlineStrong, dockContainerShape)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .onSizeChanged { trackWidthPx = it.width.toFloat() }
                        .pointerInput(isVisible) {
                            if (!isVisible) return@pointerInput
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    if (!latestIsVisible.value || trackWidthPx <= 0f) return@detectHorizontalDragGestures
                                    val n = tabs.size
                                    val slotW = trackWidthPx / n
                                    val clampedX = offset.x.coerceIn(slotW * 0.5f, trackWidthPx - slotW * 0.5f)
                                    val idx = (offset.x / slotW).toInt().coerceIn(0, n - 1)
                                    totalDragX = 0f
                                    isDragging = true
                                    dragCenterX = clampedX
                                    dragHoveredIndex = idx
                                    haptics.navTick()
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    if (!isDragging || trackWidthPx <= 0f) return@detectHorizontalDragGestures
                                    change.consume()
                                    totalDragX += dragAmount
                                    val n = tabs.size
                                    val slotW = trackWidthPx / n
                                    val nextX = (dragCenterX + dragAmount).coerceIn(slotW * 0.5f, trackWidthPx - slotW * 0.5f)
                                    dragCenterX = nextX
                                    val idx = (nextX / slotW).toInt().coerceIn(0, n - 1)
                                    if (idx != dragHoveredIndex) {
                                        dragHoveredIndex = idx
                                        haptics.navTick()
                                    }
                                },
                                onDragEnd = {
                                    if (!isDragging) return@detectHorizontalDragGestures
                                    val currentActiveIndex = tabs.indexOf(latestActiveTab.value).coerceAtLeast(0)
                                    val hoveredIdx = dragHoveredIndex.coerceIn(0, tabs.lastIndex)
                                    val draggedDelta = totalDragX
                                    isDragging = false
                                    totalDragX = 0f
                                    tapPulseCounter++
                                    if (hoveredIdx != currentActiveIndex) {
                                        val targetTab = tabs[hoveredIdx]
                                        latestOnTabSelected.value(targetTab)
                                    } else if (abs(draggedDelta) >= flickThresholdPx) {
                                        val step = if (draggedDelta > 0f) 1 else -1
                                        val targetIdx = (currentActiveIndex + step).coerceIn(0, tabs.lastIndex)
                                        if (targetIdx != currentActiveIndex) {
                                            val targetTab = tabs[targetIdx]
                                            haptics.navTick()
                                            latestOnTabSelected.value(targetTab)
                                        }
                                    }
                                },
                                onDragCancel = {
                                    isDragging = false
                                    totalDragX = 0f
                                }
                            )
                        },
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (trackWidthPx > 0f) {
                        Box(
                            modifier = Modifier
                                .offset {
                                    IntOffset(
                                        x = (animatedIndicatorCenterX - pillWidthPx / 2f).roundToInt(),
                                        y = 0
                                    )
                                }
                                .size(width = pillWidthDp, height = pillHeightDp)
                                .clip(pillShape)
                                .background(colors.accentSoft)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        tabs.forEachIndexed { index, tab ->
                            val selected = index == highlightedIndex
                            val iconTint = if (selected) colors.accent else colors.textMuted
                            val iconScale = if (selected) 1.04f + tapPulse * 0.12f else 1f
                            val interactionSource = remember { MutableInteractionSource() }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .then(
                                        if (tab == WorkspaceTab.CORE) {
                                            Modifier.onGloballyPositioned { coords ->
                                                onCoreTabBoundsChanged(coords.boundsInRoot())
                                            }
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .clip(pillShape)
                                    .clickable(
                                        enabled = isVisible && !isDragging,
                                        interactionSource = interactionSource,
                                        indication = ripple(bounded = true, color = colors.textPrimary),
                                        role = Role.Tab,
                                        onClick = {
                                            if (tab != activeTab) haptics.navTick()
                                            tapPulseCounter++
                                            onTabSelected(tab)
                                        }
                                    )
                                    .testTag(tab.testTag),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = if (trackWidthPx <= 0f && selected) {
                                        Modifier
                                            .size(width = pillWidthDp, height = pillHeightDp)
                                            .clip(pillShape)
                                            .background(colors.accentSoft)
                                    } else {
                                        Modifier.size(width = pillWidthDp, height = pillHeightDp)
                                    },
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (tab == WorkspaceTab.CORE) {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_core_hex),
                                            contentDescription = stringResource(tab.labelRes),
                                            tint = iconTint,
                                            modifier = Modifier
                                                .size(22.dp)
                                                .graphicsLayer {
                                                    scaleX = iconScale
                                                    scaleY = iconScale
                                                }
                                        )
                                    } else {
                                        Icon(
                                            imageVector = tab.icon(),
                                            contentDescription = stringResource(tab.labelRes),
                                            tint = iconTint,
                                            modifier = Modifier
                                                .size(22.dp)
                                                .graphicsLayer {
                                                    scaleX = iconScale
                                                    scaleY = iconScale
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
    }
}

/**
 * Adaptive vertical navigation rail for expanded tablet/foldable screens inside `ROUTE_WORKSPACE`.
 */
@Composable
internal fun CodeveanNavigationRail(
    activeTab: WorkspaceTab,
    onBackToProjects: () -> Unit,
    onTabSelected: (WorkspaceTab) -> Unit,
    onCoreTabBoundsChanged: (Rect) -> Unit = {}
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(72.dp)
            .background(colors.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(colors.dockPillShape)
                .background(colors.surface)
                .border(1.dp, colors.hairline, colors.dockPillShape)
                .clickable(
                    role = Role.Button,
                    onClick = {
                        haptics.navTick()
                        onBackToProjects()
                    }
                )
                .testTag("rail_back_to_projects_button"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                contentDescription = stringResource(R.string.workspace_back_to_projects_cd),
                tint = colors.textPrimary,
                modifier = Modifier.size(22.dp)
            )
        }

        Box(
            modifier = Modifier
                .width(28.dp)
                .height(1.dp)
                .background(colors.hairline)
        )

        WorkspaceTab.entries.forEach { tab ->
            val selected = tab == activeTab
            val iconTint = if (selected) colors.accent else colors.textMuted
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .then(
                        if (tab == WorkspaceTab.CORE) {
                            Modifier.onGloballyPositioned { coords ->
                                onCoreTabBoundsChanged(coords.boundsInRoot())
                            }
                        } else {
                            Modifier
                        }
                    )
                    .clip(colors.dockPillShape)
                    .clickable(
                        role = Role.Tab,
                        onClick = {
                            if (!selected) haptics.navTick()
                            onTabSelected(tab)
                        }
                    )
                    .testTag(tab.testTag),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = if (selected) {
                        Modifier
                            .size(44.dp)
                            .clip(colors.dockPillShape)
                            .background(colors.accentSoft)
                    } else {
                        Modifier.size(44.dp)
                    },
                    contentAlignment = Alignment.Center
                ) {
                    if (tab == WorkspaceTab.CORE) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_core_hex),
                            contentDescription = stringResource(tab.labelRes),
                            tint = iconTint,
                            modifier = Modifier.size(22.dp)
                        )
                    } else {
                        Icon(
                            imageVector = tab.icon(),
                            contentDescription = stringResource(tab.labelRes),
                            tint = iconTint,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun CodeveanSnackbarHost(
    hostState: SnackbarHostState,
    bottomPadding: Dp = 0.dp
) {
    val colors = LocalCodeveanColors.current
    SnackbarHost(
        hostState = hostState,
        modifier = Modifier
            .imePadding()
            .padding(bottom = bottomPadding)
    ) { data ->
        Snackbar(
            snackbarData = data,
            containerColor = colors.surfaceElevated,
            contentColor = colors.textPrimary,
            shape = colors.innerCardShape
        )
    }
}

internal fun launchChromeCustomTabOrFallback(context: Context, url: String) {
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
    if (!uri.scheme.equals("https", ignoreCase = true)) return
    val launchedCustomTab = runCatching {
        val customTabsIntent = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .build()
        if (context !is android.app.Activity) {
            customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        customTabsIntent.launchUrl(context, uri)
        true
    }.getOrDefault(false)
    if (!launchedCustomTab) {
        runCatching {
            val fallbackIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                if (context !is android.app.Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(fallbackIntent)
        }
    }
}
