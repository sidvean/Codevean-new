package com.sidvean.codevean.feature.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.ThemeFamily
import com.sidvean.codevean.core.data.preferences.ThemeSurfaceMode
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.NewsreaderFontFamily
import com.sidvean.codevean.core.designsystem.resolveCodeveanColors
import com.sidvean.codevean.core.ui.LegalAgreementCaption
import com.sidvean.codevean.core.ui.LegalInfoSheet
import com.sidvean.codevean.core.ui.LegalTab
import com.sidvean.codevean.core.ui.SecureWindowEffect
import com.sidvean.codevean.feature.projects.AccountConnectionsState
import com.sidvean.codevean.feature.projects.CloneRepoSheet
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle
import com.sidvean.codevean.feature.projects.GitHubSearchMode
import com.sidvean.codevean.feature.projects.GitHubSearchSort
import com.sidvean.codevean.feature.projects.ProjectsSheetState
import com.sidvean.codevean.feature.projects.ProjectsUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

enum class OnboardingStarter {
    C,
    PYTHON,
    BLANK,
    CLONE_REPO
}

private const val ONBOARDING_PAGE_COUNT = 3

/**
 * Cinema-grade 3-step First-Time Onboarding experience for Codevean.
 * - Live hardware-grade color morphing across Carbon OLED & Ryoku Paper themes.
 * - Parallax [HorizontalPager] with subtle translation, scale, and alpha choreography.
 * - GitHub-only auth (OAuth + inline PAT fallback) and 2x2 starter workspace launcher.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(
    selectedThemeFamily: ThemeFamily,
    selectedThemeSurfaceMode: ThemeSurfaceMode,
    projectsUiState: ProjectsUiState,
    gitHubTokenDraft: String,
    gitHubTokenError: String?,
    isSavingGitHubToken: Boolean,
    onSelectTheme: (ThemeFamily, ThemeSurfaceMode) -> Unit,
    onContinueWithGitHub: () -> Unit,
    onGitHubTokenDraftChanged: (String) -> Unit,
    onSaveGitHubPat: () -> Unit,
    onStarterSelected: (OnboardingStarter) -> Unit,
    onCompleteToProjects: () -> Unit,
    onSkip: () -> Unit,
    onDismissSheet: () -> Unit,
    onCloneRepoInputChanged: (String) -> Unit,
    onCloneBranchSelected: (String) -> Unit,
    onSubmitCloneRepo: () -> Unit,
    onCloneSearchModeChanged: (GitHubSearchMode) -> Unit,
    onGlobalSearchQueryChanged: (String) -> Unit,
    onGlobalLanguageFilterChanged: (String?) -> Unit,
    onGlobalSortChanged: (GitHubSearchSort) -> Unit,
    onRetryGlobalSearch: () -> Unit,
    onSelectGlobalSearchRepo: (com.sidvean.codevean.core.data.remote.GitHubRepoDto) -> Unit,
    onQuickCloneGlobalSearchRepo: (com.sidvean.codevean.core.data.remote.GitHubRepoDto) -> Unit,
    modifier: Modifier = Modifier
) {
    val targetColors = LocalCodeveanColors.current
    val palette = rememberAnimatedOnboardingPalette(targetColors)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { ONBOARDING_PAGE_COUNT })
    var showPatSheet by rememberSaveable { mutableStateOf(false) }
    var legalSheetTab by rememberSaveable { mutableStateOf<LegalTab?>(null) }

    // Tactile tick on page settle (skipping initial mount)
    var lastHapticPage by rememberSaveable { mutableStateOf(0) }
    LaunchedEffect(pagerState.settledPage) {
        if (pagerState.settledPage != lastHapticPage) {
            lastHapticPage = pagerState.settledPage
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    // Auto-close inline PAT sheet once GitHub connects
    LaunchedEffect(projectsUiState.account.isGitHubConnected) {
        if (projectsUiState.account.isGitHubConnected && showPatSheet) {
            showPatSheet = false
        }
    }

    // Step backward cleanly on system Back from Steps 2 and 3
    BackHandler(enabled = pagerState.currentPage > 0) {
        scope.launch {
            pagerState.animateScrollToPage(
                page = (pagerState.currentPage - 1).coerceAtLeast(0),
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.canvas)
            .testTag("onboarding_screen"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 560.dp)
        ) {
            // Top bar: quiet Skip pill on the right
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(CircleShape)
                        .clickable(
                            role = Role.Button,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSkip()
                            }
                        )
                        .testTag("onboarding_skip_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.onboarding_skip),
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = palette.textMuted,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(palette.surface)
                            .border(1.dp, palette.hairline, CircleShape)
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }

            // Center 3-page parallax HorizontalPager
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("onboarding_pager")
            ) { page ->
                val pageOffset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                val absOffset = abs(pageOffset).coerceIn(0f, 1f)
                val heroParallaxModifier = Modifier.graphicsLayer {
                    translationX = -pageOffset * size.width * 0.22f
                    val scale = 1f - (0.05f * absOffset)
                    scaleX = scale
                    scaleY = scale
                    alpha = (1f - 0.55f * absOffset).coerceIn(0.25f, 1f)
                }

                when (page) {
                    0 -> OnboardingStep1ThemePage(
                        palette = palette,
                        selectedThemeFamily = selectedThemeFamily,
                        selectedThemeSurfaceMode = selectedThemeSurfaceMode,
                        heroParallaxModifier = heroParallaxModifier,
                        onSelectTheme = { family, mode ->
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelectTheme(family, mode)
                        }
                    )
                    1 -> OnboardingStep2GitHubPage(
                        palette = palette,
                        accountState = projectsUiState.account,
                        isPageActive = pagerState.settledPage == 1 || pagerState.currentPage == 1,
                        heroParallaxModifier = heroParallaxModifier,
                        onContinueWithGitHub = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onContinueWithGitHub()
                        },
                        onUsePat = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            showPatSheet = true
                        },
                        onContinueOffline = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scope.launch {
                                pagerState.animateScrollToPage(
                                    page = 2,
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioNoBouncy,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                )
                            }
                        },
                        onOpenTerms = { legalSheetTab = LegalTab.TERMS },
                        onOpenPrivacy = { legalSheetTab = LegalTab.PRIVACY }
                    )
                    else -> OnboardingStep3StarterPage(
                        palette = palette,
                        isPageActive = pagerState.settledPage == 2 || pagerState.currentPage == 2,
                        isCreatingStarter = projectsUiState.isCreatingOnboardingStarter,
                        heroParallaxModifier = heroParallaxModifier,
                        onSelectStarter = { starter ->
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onStarterSelected(starter)
                        }
                    )
                }
            }

            // Bottom chrome: animated Red Dot page indicator + morphing Next / Go to Projects CTA
            OnboardingBottomChrome(
                pagerState = pagerState,
                palette = palette,
                onSelectPage = { target ->
                    scope.launch {
                        pagerState.animateScrollToPage(
                            page = target,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        )
                    }
                },
                onPrimaryAction = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (pagerState.currentPage < ONBOARDING_PAGE_COUNT - 1) {
                        scope.launch {
                            pagerState.animateScrollToPage(
                                page = pagerState.currentPage + 1,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            )
                        }
                    } else {
                        onCompleteToProjects()
                    }
                }
            )
        }
    }

    // Inline PAT Modal Sheet so users can connect a GitHub PAT without leaving onboarding
    if (showPatSheet) {
        SecureWindowEffect(enabled = true)
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showPatSheet = false },
            sheetState = sheetState,
            properties = ModalBottomSheetProperties(securePolicy = SecureFlagPolicy.SecureOn),
            containerColor = palette.surface,
            contentColor = palette.textPrimary,
            scrimColor = Color.Black.copy(alpha = 0.72f),
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
            dragHandle = { CodeveanSheetDragHandle() },
            modifier = Modifier.testTag("onboarding_pat_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 22.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = stringResource(R.string.onboarding_pat_sheet_title),
                    style = TextStyle(
                        fontFamily = NewsreaderFontFamily,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = palette.textPrimary
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .clip(OnboardingCardShape)
                        .background(palette.canvas)
                        .border(
                            width = 1.dp,
                            color = if (gitHubTokenError != null) OnboardingRedDot else palette.hairlineStrong,
                            shape = OnboardingCardShape
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = gitHubTokenDraft,
                        onValueChange = onGitHubTokenDraftChanged,
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        textStyle = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 14.sp,
                            color = palette.textPrimary
                        ),
                        cursorBrush = SolidColor(OnboardingRedDot),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("onboarding_pat_input"),
                        decorationBox = { inner ->
                            if (gitHubTokenDraft.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.onboarding_pat_placeholder),
                                    style = TextStyle(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 13.5.sp
                                    ),
                                    color = palette.textMuted
                                )
                            }
                            inner()
                        }
                    )
                }

                if (!gitHubTokenError.isNullOrBlank()) {
                    Text(
                        text = gitHubTokenError,
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 12.5.sp
                        ),
                        color = OnboardingRedDot
                    )
                }

                val canSubmit = gitHubTokenDraft.trim().isNotEmpty() && !isSavingGitHubToken
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .clip(OnboardingCardShape)
                        .background(
                            if (canSubmit) palette.primaryButtonBg else palette.surfaceElevated
                        )
                        .clickable(
                            enabled = canSubmit,
                            role = Role.Button,
                            onClick = onSaveGitHubPat
                        )
                        .testTag("onboarding_pat_save_button"),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSavingGitHubToken) {
                        CircularProgressIndicator(
                            color = palette.primaryButtonContent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.onboarding_pat_save),
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = if (canSubmit) palette.primaryButtonContent else palette.textMuted
                        )
                    }
                }
            }
        }
    }

    // Inline CloneRepoSheet triggered directly from Step 3's "Clone Repo" starter card
    val cloneSheet = projectsUiState.activeSheet as? ProjectsSheetState.CloneGitHubRepo
    if (cloneSheet != null) {
        CloneRepoSheet(
            state = cloneSheet,
            accountState = projectsUiState.account,
            onDismiss = onDismissSheet,
            onSwitchToCreateLocal = {
                onDismissSheet()
                onStarterSelected(OnboardingStarter.BLANK)
            },
            onRepositoryInputChanged = onCloneRepoInputChanged,
            onBranchSelected = onCloneBranchSelected,
            onSubmitClone = onSubmitCloneRepo,
            onSearchModeChanged = onCloneSearchModeChanged,
            onGlobalSearchQueryChanged = onGlobalSearchQueryChanged,
            onGlobalLanguageFilterChanged = onGlobalLanguageFilterChanged,
            onGlobalSortChanged = onGlobalSortChanged,
            onRetryGlobalSearch = onRetryGlobalSearch,
            onSelectGlobalSearchRepo = onSelectGlobalSearchRepo,
            onQuickCloneGlobalSearchRepo = onQuickCloneGlobalSearchRepo
        )
    }

    legalSheetTab?.let { tab ->
        LegalInfoSheet(
            initialTab = tab,
            onDismiss = { legalSheetTab = null }
        )
    }
}

@Composable
private fun OnboardingStep1ThemePage(
    palette: AnimatedOnboardingPalette,
    selectedThemeFamily: ThemeFamily,
    selectedThemeSurfaceMode: ThemeSurfaceMode,
    heroParallaxModifier: Modifier,
    onSelectTheme: (ThemeFamily, ThemeSurfaceMode) -> Unit
) {
    val isCarbonSelected = selectedThemeFamily == ThemeFamily.DEFAULT &&
        selectedThemeSurfaceMode == ThemeSurfaceMode.TRUE_DARK
    val isPaperSelected = selectedThemeFamily == ThemeFamily.PAPER &&
        selectedThemeSurfaceMode == ThemeSurfaceMode.TRUE_DARK

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CoreHexBreathingHalo(
            palette = palette,
            modifier = heroParallaxModifier
        )

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = stringResource(R.string.onboarding_step1_eyebrow),
            style = TextStyle(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                letterSpacing = 1.8.sp,
                fontWeight = FontWeight.Medium
            ),
            color = palette.textMuted,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = stringResource(R.string.onboarding_step1_title),
            style = TextStyle(
                fontFamily = NewsreaderFontFamily,
                fontSize = 38.sp,
                lineHeight = 44.sp,
                letterSpacing = (-0.02).em,
                fontWeight = FontWeight.Medium
            ),
            color = palette.textPrimary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(26.dp))

        OnboardingLiveCodePreviewCard(
            palette = palette,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OnboardingThemeCard(
                label = stringResource(R.string.onboarding_theme_carbon),
                previewFamily = ThemeFamily.DEFAULT,
                selected = isCarbonSelected,
                palette = palette,
                onClick = { onSelectTheme(ThemeFamily.DEFAULT, ThemeSurfaceMode.TRUE_DARK) },
                testTag = "onboarding_theme_carbon",
                modifier = Modifier.weight(1f)
            )
            OnboardingThemeCard(
                label = stringResource(R.string.onboarding_theme_paper),
                previewFamily = ThemeFamily.PAPER,
                selected = isPaperSelected,
                palette = palette,
                onClick = { onSelectTheme(ThemeFamily.PAPER, ThemeSurfaceMode.TRUE_DARK) },
                testTag = "onboarding_theme_paper",
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun OnboardingThemeCard(
    label: String,
    previewFamily: ThemeFamily,
    selected: Boolean,
    palette: AnimatedOnboardingPalette,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val swatch = remember(previewFamily) {
        resolveCodeveanColors(previewFamily, ThemeSurfaceMode.TRUE_DARK)
    }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.96f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "onboarding_theme_scale"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) OnboardingRedDot else palette.hairlineStrong,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "onboarding_theme_border_color"
    )
    val borderWidth by animateDpAsState(
        targetValue = if (selected) 1.75.dp else 1.dp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "onboarding_theme_border_width"
    )

    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(OnboardingCardShape)
            .background(palette.surface)
            .border(borderWidth, borderColor, OnboardingCardShape)
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(color = OnboardingRedDot.copy(alpha = 0.16f)),
                role = Role.RadioButton,
                onClick = onClick
            )
            .padding(14.dp)
            .testTag(testTag),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Minimal theme swatch bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(swatch.canvas)
                .border(1.dp, swatch.hairlineStrong, RoundedCornerShape(10.dp))
                .padding(horizontal = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(OnboardingRedDot)
                )
                Box(
                    modifier = Modifier
                        .width(28.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(swatch.textPrimary.copy(alpha = 0.85f))
                )
            }
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(swatch.surfaceElevated)
                    .border(1.dp, swatch.hairlineStrong, CircleShape)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = TextStyle(
                    fontFamily = InterFontFamily,
                    fontSize = 13.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) palette.textPrimary else palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(OnboardingRedDot)
                )
            }
        }
    }
}

@Composable
private fun OnboardingStep2GitHubPage(
    palette: AnimatedOnboardingPalette,
    accountState: AccountConnectionsState,
    isPageActive: Boolean,
    heroParallaxModifier: Modifier,
    onContinueWithGitHub: () -> Unit,
    onUsePat: () -> Unit,
    onContinueOffline: () -> Unit,
    onOpenTerms: () -> Unit,
    onOpenPrivacy: () -> Unit
) {
    var ctaRevealed by remember { mutableStateOf(false) }
    LaunchedEffect(isPageActive) {
        if (isPageActive && !ctaRevealed) {
            delay(90L)
            ctaRevealed = true
        }
    }

    val isConnected = accountState.isGitHubConnected
    val cleanHandle = accountState.gitHubHandle
        .removePrefix("@")
        .trim()
        .takeIf { it.isNotEmpty() && !it.equals("Not connected", ignoreCase = true) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        GitHubSignalBridgeHero(
            palette = palette,
            isConnected = isConnected,
            modifier = heroParallaxModifier
        )

        Spacer(modifier = Modifier.height(26.dp))

        Text(
            text = stringResource(R.string.onboarding_step2_eyebrow),
            style = TextStyle(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                letterSpacing = 1.6.sp,
                fontWeight = FontWeight.Medium
            ),
            color = palette.textMuted,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = stringResource(R.string.onboarding_step2_title),
            style = TextStyle(
                fontFamily = NewsreaderFontFamily,
                fontSize = 36.sp,
                lineHeight = 42.sp,
                letterSpacing = (-0.02).em,
                fontWeight = FontWeight.Medium
            ),
            color = palette.textPrimary,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(34.dp))

        AnimatedVisibility(
            visible = ctaRevealed,
            enter = fadeIn(tween(320, easing = FastOutSlowInEasing)) +
                slideInVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    initialOffsetY = { it / 3 }
                )
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                AnimatedContent(
                    targetState = isConnected,
                    transitionSpec = {
                        fadeIn(tween(260, easing = FastOutSlowInEasing)) togetherWith
                            fadeOut(tween(180, easing = FastOutSlowInEasing))
                    },
                    label = "onboarding_github_cta_morph"
                ) { connected ->
                    if (connected) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp)
                                .clip(OnboardingCardShape)
                                .background(palette.success.copy(alpha = 0.14f))
                                .border(1.dp, palette.success.copy(alpha = 0.55f), OnboardingCardShape)
                                .padding(horizontal = 20.dp, vertical = 14.dp)
                                .testTag("onboarding_github_connected_pill"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = palette.success,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = if (cleanHandle != null) {
                                    stringResource(R.string.onboarding_connected_handle, cleanHandle)
                                } else {
                                    stringResource(R.string.onboarding_connected_generic)
                                },
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = palette.success,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        val interactionSource = remember { MutableInteractionSource() }
                        val isPressed by interactionSource.collectIsPressedAsState()
                        val scale by animateFloatAsState(
                            targetValue = if (isPressed) 0.97f else 1f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium
                            ),
                            label = "onboarding_github_btn_scale"
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 56.dp)
                                .graphicsLayer {
                                    scaleX = scale
                                    scaleY = scale
                                }
                                .clip(OnboardingCardShape)
                                .background(palette.primaryButtonBg)
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = ripple(color = palette.primaryButtonContent.copy(alpha = 0.16f)),
                                    enabled = !accountState.isAuthBusy,
                                    role = Role.Button,
                                    onClick = onContinueWithGitHub
                                )
                                .padding(horizontal = 20.dp, vertical = 14.dp)
                                .testTag("onboarding_continue_github_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            if (accountState.isAuthBusy) {
                                CircularProgressIndicator(
                                    color = palette.primaryButtonContent,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.onboarding_connecting_github),
                                    style = TextStyle(
                                        fontFamily = InterFontFamily,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = palette.primaryButtonContent
                                )
                            } else {
                                Icon(
                                    imageVector = CodeveanIcons.GitHubMark,
                                    contentDescription = null,
                                    tint = palette.primaryButtonContent,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.onboarding_continue_github),
                                    style = TextStyle(
                                        fontFamily = InterFontFamily,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = palette.primaryButtonContent
                                )
                            }
                        }
                    }
                }

                if (!isConnected) {
                    LegalAgreementCaption(
                        onOpenTerms = onOpenTerms,
                        onOpenPrivacy = onOpenPrivacy,
                        textColor = palette.textMuted,
                        linkColor = palette.textSecondary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp),
                        testTag = "onboarding_legal_agreement_caption"
                    )
                }

                if (!accountState.authErrorMessage.isNullOrBlank() && !isConnected) {
                    Text(
                        text = accountState.authErrorMessage,
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 12.5.sp
                        ),
                        color = OnboardingRedDot,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Quiet inline secondary links: Use PAT · Continue offline
                if (!isConnected) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClick = onUsePat)
                                .padding(horizontal = 12.dp)
                                .testTag("onboarding_use_pat_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.onboarding_use_pat),
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = palette.textSecondary
                            )
                        }

                        Text(
                            text = "·",
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 14.sp
                            ),
                            color = palette.textMuted
                        )

                        Box(
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button, onClick = onContinueOffline)
                                .padding(horizontal = 12.dp)
                                .testTag("onboarding_continue_offline_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.onboarding_continue_offline),
                                style = TextStyle(
                                    fontFamily = InterFontFamily,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = palette.textMuted
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingStep3StarterPage(
    palette: AnimatedOnboardingPalette,
    isPageActive: Boolean,
    isCreatingStarter: Boolean,
    heroParallaxModifier: Modifier,
    onSelectStarter: (OnboardingStarter) -> Unit
) {
    var revealedCount by remember { mutableStateOf(0) }
    LaunchedEffect(isPageActive) {
        if (isPageActive && revealedCount < 4) {
            for (i in 1..4) {
                delay(if (i == 1) 50L else 65L)
                revealedCount = i
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Column(
            modifier = heroParallaxModifier,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = stringResource(R.string.onboarding_step3_eyebrow),
                style = TextStyle(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    letterSpacing = 1.8.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = palette.textMuted,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = stringResource(R.string.onboarding_step3_title),
                style = TextStyle(
                    fontFamily = NewsreaderFontFamily,
                    fontSize = 36.sp,
                    lineHeight = 42.sp,
                    letterSpacing = (-0.02).em,
                    fontWeight = FontWeight.Medium
                ),
                color = palette.textPrimary,
                textAlign = TextAlign.Center
            )
        }

        Spacer(modifier = Modifier.height(30.dp))

        // 2x2 Starter Grid
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OnboardingStarterCard(
                    visible = revealedCount >= 1,
                    enabled = !isCreatingStarter,
                    title = stringResource(R.string.onboarding_starter_c_title),
                    monoHint = stringResource(R.string.onboarding_starter_c_file),
                    icon = Icons.Rounded.Code,
                    accentTint = OnboardingRedDot,
                    palette = palette,
                    onClick = { onSelectStarter(OnboardingStarter.C) },
                    testTag = "onboarding_starter_c",
                    modifier = Modifier.weight(1f)
                )
                OnboardingStarterCard(
                    visible = revealedCount >= 2,
                    enabled = !isCreatingStarter,
                    title = stringResource(R.string.onboarding_starter_python_title),
                    monoHint = stringResource(R.string.onboarding_starter_python_file),
                    icon = Icons.Rounded.Terminal,
                    accentTint = palette.codeBlue,
                    palette = palette,
                    onClick = { onSelectStarter(OnboardingStarter.PYTHON) },
                    testTag = "onboarding_starter_python",
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OnboardingStarterCard(
                    visible = revealedCount >= 3,
                    enabled = !isCreatingStarter,
                    title = stringResource(R.string.onboarding_starter_blank_title),
                    monoHint = stringResource(R.string.onboarding_starter_blank_file),
                    icon = Icons.Outlined.Description,
                    accentTint = palette.textSecondary,
                    palette = palette,
                    onClick = { onSelectStarter(OnboardingStarter.BLANK) },
                    testTag = "onboarding_starter_blank",
                    modifier = Modifier.weight(1f)
                )
                OnboardingStarterCard(
                    visible = revealedCount >= 4,
                    enabled = !isCreatingStarter,
                    title = stringResource(R.string.onboarding_starter_clone_title),
                    monoHint = stringResource(R.string.onboarding_starter_clone_file),
                    icon = CodeveanIcons.GitBranch,
                    accentTint = palette.success,
                    palette = palette,
                    onClick = { onSelectStarter(OnboardingStarter.CLONE_REPO) },
                    testTag = "onboarding_starter_clone",
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun OnboardingStarterCard(
    visible: Boolean,
    enabled: Boolean,
    title: String,
    monoHint: String,
    icon: ImageVector,
    accentTint: Color,
    palette: AnimatedOnboardingPalette,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.96f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "onboarding_starter_scale"
    )
    val contentAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.55f,
        animationSpec = tween(180, easing = FastOutSlowInEasing),
        label = "onboarding_starter_alpha"
    )

    Box(modifier = modifier) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(260, easing = FastOutSlowInEasing)) +
                slideInVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    ),
                    initialOffsetY = { it / 4 }
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 122.dp)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        alpha = contentAlpha
                    }
                    .clip(OnboardingCardShape)
                    .background(palette.surface)
                    .border(1.dp, palette.hairlineStrong, OnboardingCardShape)
                    .clickable(
                        enabled = enabled,
                        interactionSource = interactionSource,
                        indication = ripple(color = accentTint.copy(alpha = 0.18f)),
                        role = Role.Button,
                        onClick = onClick
                    )
                    .padding(16.dp)
                    .testTag(testTag),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(palette.surfaceElevated)
                        .border(1.dp, palette.hairline, RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentTint,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = title,
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = monoHint,
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp
                        ),
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun OnboardingBottomChrome(
    pagerState: PagerState,
    palette: AnimatedOnboardingPalette,
    onSelectPage: (Int) -> Unit,
    onPrimaryAction: () -> Unit
) {
    val isLastPage = pagerState.currentPage == ONBOARDING_PAGE_COUNT - 1
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.96f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "onboarding_cta_scale"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        OnboardingRedDotPageIndicator(
            pageCount = ONBOARDING_PAGE_COUNT,
            currentPage = pagerState.currentPage,
            inactiveColor = palette.hairlineStrong,
            onSelectPage = onSelectPage
        )

        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 112.dp, minHeight = 50.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(CircleShape)
                .background(palette.primaryButtonBg)
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(color = palette.primaryButtonContent.copy(alpha = 0.16f)),
                    role = Role.Button,
                    onClick = onPrimaryAction
                )
                .padding(horizontal = 22.dp, vertical = 13.dp)
                .testTag("onboarding_primary_cta"),
            contentAlignment = Alignment.Center
        ) {
            AnimatedContent(
                targetState = isLastPage,
                transitionSpec = {
                    fadeIn(tween(220, easing = FastOutSlowInEasing)) togetherWith
                        fadeOut(tween(150, easing = FastOutSlowInEasing))
                },
                label = "onboarding_cta_label_morph"
            ) { last ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text(
                        text = if (last) {
                            stringResource(R.string.onboarding_go_to_projects)
                        } else {
                            stringResource(R.string.onboarding_next)
                        },
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = palette.primaryButtonContent
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        tint = palette.primaryButtonContent,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
