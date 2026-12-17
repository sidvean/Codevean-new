package com.sidvean.codevean.feature.tools

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Search
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.auth.AuthMode
import com.sidvean.codevean.core.data.preferences.ThemeFamily
import com.sidvean.codevean.core.data.preferences.ThemeSurfaceMode
import com.sidvean.codevean.core.data.remote.AiEffortLevel
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.data.runtime.UpdateUiState
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalFloatingDockBottomPadding
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.inputShape
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.core.designsystem.sheetTopShape
import com.sidvean.codevean.core.ui.LegalInfoSheet
import com.sidvean.codevean.core.ui.LegalTab
import com.sidvean.codevean.feature.projects.AccountConnectionsState
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle
import com.sidvean.codevean.feature.projects.RemoteAvatarImage
import com.sidvean.codevean.feature.social.PrivacySettingsUiState
import java.net.URI
import java.util.Locale

private enum class SettingsCategoryFilter(val label: String) {
    ALL("All"),
    APPEARANCE("Appearance"),
    EDITOR("Editor"),
    AI_RUNTIME("AI & Runtime"),
    SYSTEM("System")
}

internal data class AdminToolsTapStep(
    val nextTapCount: Int,
    val shouldOpenAdminTools: Boolean
)

internal fun advanceAdminToolsVersionTap(
    currentTapCount: Int,
    accountState: AccountConnectionsState?
): AdminToolsTapStep {
    if (accountState?.isFounderAccount != true) {
        return AdminToolsTapStep(nextTapCount = 0, shouldOpenAdminTools = false)
    }
    val next = currentTapCount + 1
    return if (next >= 7) {
        AdminToolsTapStep(nextTapCount = 0, shouldOpenAdminTools = true)
    } else {
        AdminToolsTapStep(nextTapCount = next, shouldOpenAdminTools = false)
    }
}

internal fun canShowAdminToolsModal(
    showAdminToolsSheet: Boolean,
    accountState: AccountConnectionsState?
): Boolean = showAdminToolsSheet && accountState?.isFounderAccount == true

/**
 * Screen 19 — App settings.
 * Grouped Surface Cards live-wired to [SettingsRepository] with immediate persistence,
 * in-page real-time search & category filter chips, tactile haptic confirmation,
 * a live JetBrains Mono editor preview, visual 2x3 theme swatches, AI Brain & BYOK shortcut,
 * and a dedicated ModalBottomSheet for Custom Runner configuration.
 */
@Composable
fun AppSettingsScreen(
    uiState: ToolsUiState,
    onNavigateBack: () -> Unit,
    onFontSizeChanged: (Int) -> Unit,
    onTabWidthChanged: (Int) -> Unit,
    onWordWrapChanged: (Boolean) -> Unit,
    onAutoSaveChanged: (Boolean) -> Unit,
    onThemeFamilyChanged: (ThemeFamily) -> Unit,
    onThemeSurfaceModeChanged: (ThemeSurfaceMode) -> Unit,
    onOpenKeyboardAccessory: () -> Unit,
    onClearOfflineCache: () -> Unit,
    onCustomRunnerUrlChanged: (String) -> Unit,
    onCustomRunnerTokenChanged: (String) -> Unit,
    onSaveCustomRunner: () -> Unit,
    onClearCustomRunnerToken: () -> Unit,
    onTestCustomRunnerHealth: () -> Unit,
    onClearCustomRunner: () -> Unit = {
        onCustomRunnerUrlChanged("")
        onClearCustomRunnerToken()
        onSaveCustomRunner()
    },
    onResetCustomRunnerDraft: () -> Unit = {},
    updateUiState: UpdateUiState = UpdateUiState.Idle,
    onCheckForUpdates: () -> Unit = {},
    onOpenUpdatePrompt: () -> Unit = {},
    onOpenAiBrainKeys: () -> Unit = {},
    onShowThinkingChanged: (Boolean) -> Unit = {},
    onAiEffortLevelChanged: (AiEffortLevel) -> Unit = {},
    onOpenCoreMemory: () -> Unit = {},
    onReplayIntro: () -> Unit = {},
    onReplayFeatureTour: () -> Unit = {},
    projectsCount: Int = 0,
    onPingAzureServices: () -> Unit = {},
    onAdminReplayOnboarding: () -> Unit = onReplayIntro,
    onReceiveNightlyCiBuildsChanged: (Boolean) -> Unit = {},
    onFounderOtaVersionTagChanged: (String) -> Unit = {},
    onFounderOtaWhatsNewChanged: (String) -> Unit = {},
    onFounderOtaWhatsFixedChanged: (String) -> Unit = {},
    onDraftFounderOtaWithCopilot: () -> Unit = {},
    onRequestPublishFounderOta: () -> Unit = {},
    onConfirmPublishFounderOta: () -> Unit = {},
    onDismissConfirmPublishFounderOta: () -> Unit = {},
    onRefreshAdminLiveLogins: () -> Unit = {},
    onRefreshAdminReports: () -> Unit = {},
    onDismissAdminReport: (String) -> Unit = {},
    onDeleteStoryAndResolveReport: (reportId: String, storyId: String) -> Unit = { _, _ -> },
    onAdminAnnouncementTitleChanged: (String) -> Unit = {},
    onAdminAnnouncementMessageChanged: (String) -> Unit = {},
    onAdminAnnouncementCtaLabelChanged: (String) -> Unit = {},
    onAdminAnnouncementCtaUrlChanged: (String) -> Unit = {},
    onSendAdminAnnouncement: () -> Unit = {},
    onClearAdminAnnouncement: () -> Unit = {},
    onRefreshFounderServerHealth: () -> Unit = {},
    onFounderServerAlertsEnabledChanged: (Boolean) -> Unit = {},
    onPreferOfflineRunnerChanged: (Boolean) -> Unit = {},
    onDeveloperModeChanged: (Boolean) -> Unit = {},
    privacySettings: PrivacySettingsUiState = PrivacySettingsUiState(),
    onLoadPrivacySettings: () -> Unit = {},
    onToggleHideFollowLists: (Boolean) -> Unit = {},
    onUnhideStoryUser: (githubId: Long, handle: String) -> Unit = { _, _ -> },
    accountState: AccountConnectionsState? = null,
    onOpenAccountProfile: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val context = LocalContext.current
    val haptics = rememberCodeveanHaptics()
    val settings = uiState.settings
    val isDeveloperMode = settings.developerModeEnabled
    var showCustomRunnerSheet by rememberSaveable { mutableStateOf(false) }
    var showTermuxSheet by rememberSaveable { mutableStateOf(false) }
    var showAdminToolsSheet by rememberSaveable { mutableStateOf(false) }
    var showHiddenStoryUsersSheet by rememberSaveable { mutableStateOf(false) }
    var legalSheetInitialTab by rememberSaveable { mutableStateOf<LegalTab?>(null) }
    var versionTapCount by remember { mutableIntStateOf(0) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf(SettingsCategoryFilter.ALL) }

    val isGitHubConnected = accountState?.isGitHubConnected == true
    val isFounderAccount = accountState?.isFounderAccount == true
    LaunchedEffect(isGitHubConnected) {
        if (isGitHubConnected) {
            onLoadPrivacySettings()
        }
    }
    LaunchedEffect(isDeveloperMode) {
        if (!isDeveloperMode) {
            showCustomRunnerSheet = false
            showTermuxSheet = false
        }
    }
    LaunchedEffect(accountState?.isFounderAccount) {
        if (accountState?.isFounderAccount != true) {
            showAdminToolsSheet = false
            versionTapCount = 0
        }
    }

    val onVersionTap: () -> Unit = {
        if (isFounderAccount) {
            val step = advanceAdminToolsVersionTap(
                currentTapCount = versionTapCount,
                accountState = accountState
            )
            versionTapCount = step.nextTapCount
            if (step.shouldOpenAdminTools) {
                haptics.navTick()
                showAdminToolsSheet = true
            }
        }
    }

    val normalizedQuery = remember(searchQuery) { searchQuery.trim().lowercase(Locale.US) }

    fun matchesAny(vararg keywords: String): Boolean {
        if (normalizedQuery.isEmpty()) return true
        return keywords.any { it.lowercase(Locale.US).contains(normalizedQuery) }
    }

    val showAccountSection = selectedCategory == SettingsCategoryFilter.ALL &&
        matchesAny(
            "account", "profile", "avatar", "photo", "github", "handle", "bio", "stack", "name", "sign in", "sign out"
        )

    val showAppearanceSection = (selectedCategory == SettingsCategoryFilter.ALL ||
        selectedCategory == SettingsCategoryFilter.APPEARANCE) &&
        matchesAny(
            "appearance", "theme", "mode", "default", "paper", "ryoku", "carbon",
            "true dark", "dark", "white", "light", "oled", "color", "rounded", "squared"
        )

    val showEditorSection = (selectedCategory == SettingsCategoryFilter.ALL ||
        selectedCategory == SettingsCategoryFilter.EDITOR) &&
        matchesAny(
            "editor", "code", "font", "size", "tab", "width", "indent",
            "word wrap", "wrap", "auto-save", "autosave", "save", "keyboard", "accessory", "bar"
        )

    val showCoreMemorySection = (selectedCategory == SettingsCategoryFilter.ALL ||
        selectedCategory == SettingsCategoryFilter.AI_RUNTIME) &&
        matchesAny(
            "ai", "brain", "byok", "api", "key", "copilot", "provider", "providers", "gemini",
            "openai", "openrouter", "anthropic", "claude", "custom", "base url", "model",
            "thinking", "reasoning", "effort", "memory", "profile", "name", "remember", "core"
        )

    val showRunnerSection = (selectedCategory == SettingsCategoryFilter.ALL ||
        selectedCategory == SettingsCategoryFilter.AI_RUNTIME) &&
        if (isDeveloperMode) {
            matchesAny(
                "execution", "runner", "custom runner", "cloud", "termux", "python", "c", "endpoint", "local", "offline", "tinycc", "tcc"
            )
        } else {
            matchesAny(
                "execution", "runner", "python", "c", "local", "offline", "tinycc", "tcc"
            )
        }

    val showPrivacySection = isGitHubConnected &&
        (selectedCategory == SettingsCategoryFilter.ALL ||
            selectedCategory == SettingsCategoryFilter.SYSTEM) &&
        matchesAny(
            "privacy", "safety", "followers", "following", "lists", "hide", "hidden", "stories", "social", "unhide"
        )

    val showSystemSection = (selectedCategory == SettingsCategoryFilter.ALL ||
        selectedCategory == SettingsCategoryFilter.SYSTEM) &&
        matchesAny(
            "support", "about", "email", "contact", "instagram", "bug", "issue", "feature", "website", "privacy", "terms", "legal", "policy", "keystore",
            "storage", "cache", "offline", "clear", "update", "updates", "ota", "version", "check", "install",
            "intro", "replay", "onboarding", "welcome", "tour", "spotlight", "spotlights", "coach"
        )

    val showAdvancedSection = (selectedCategory == SettingsCategoryFilter.ALL ||
        selectedCategory == SettingsCategoryFilter.SYSTEM) &&
        matchesAny(
            "advanced", "developer", "developer mode", "dev", "git", "branch", "actions",
            "codespaces", "termux", "veanter", "custom runner", "experimental"
        )

    val activeThemeSummary = remember(settings.themeFamily, settings.themeSurfaceMode) {
        val familyName = if (settings.themeFamily == ThemeFamily.PAPER) "Paper" else "Carbon"
        val modeName = when (settings.themeSurfaceMode) {
            ThemeSurfaceMode.TRUE_DARK -> "OLED"
            ThemeSurfaceMode.DARK -> "Dark"
            ThemeSurfaceMode.WHITE -> "White"
        }
        "$familyName $modeName"
    }

    val activeAccessoryCount = remember(
        settings.accessoryPairedSymbols,
        settings.accessoryQuickOperators,
        settings.accessoryTabKey,
        settings.accessoryUndoRedo,
        settings.accessoryCursorControls,
        settings.accessoryExtraSymbols
    ) {
        listOf(
            settings.accessoryPairedSymbols,
            settings.accessoryQuickOperators,
            settings.accessoryTabKey,
            settings.accessoryUndoRedo,
            settings.accessoryCursorControls,
            settings.accessoryExtraSymbols
        ).count { it }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
        ) {
            // Top bar: < App settings (Newsreader display title)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.testTag("app_settings_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.core_back_cd),
                        tint = colors.textPrimary
                    )
                }
                Text(
                    text = stringResource(R.string.account_app_settings),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary
                )
            }
            HairlineDivider()

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("app_settings_list"),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 14.dp,
                    bottom = LocalFloatingDockBottomPadding.current + 28.dp
                ),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // In-page Search & Category Filter Header
                item(key = "settings_search_and_filters") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val searchShape = colors.inputShape
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .clip(searchShape)
                                .background(colors.surface)
                                .border(1.dp, colors.hairline, searchShape)
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = colors.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            BasicTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = colors.textPrimary
                                ),
                                cursorBrush = SolidColor(colors.redDot),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("settings_search_input"),
                                decorationBox = { inner ->
                                    Box {
                                        if (searchQuery.isEmpty()) {
                                            Text(
                                                text = "Search settings (theme, font, runner, keys…)",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = colors.textMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        inner()
                                    }
                                }
                            )
                            if (searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier.testTag("settings_search_clear_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.projects_clear_search_cd),
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SettingsCategoryFilter.entries.forEach { category ->
                                val selected = selectedCategory == category
                                val chipShape = colors.chipShape
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .clip(chipShape)
                                        .background(if (selected) colors.accentSoft else colors.surface)
                                        .border(
                                            width = 1.dp,
                                            color = if (selected) colors.accent.copy(alpha = 0.45f) else colors.hairline,
                                            shape = chipShape
                                        )
                                        .clickable(role = Role.Tab) {
                                            if (selectedCategory != category) {
                                                haptics.navTick()
                                                selectedCategory = category
                                            }
                                        }
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                        .testTag("settings_category_${category.name.lowercase(Locale.US)}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = category.label,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                        ),
                                        color = if (selected) colors.accent else colors.textMuted,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                // 00 / ACCOUNT & PROFILE
                if (showAccountSection) {
                    item(key = "section_account_profile") {
                        val acct = accountState
                        val isGitHubActive = acct?.isGitHubConnected == true
                        val accountPillText = when {
                            acct == null -> stringResource(R.string.settings_account_row_offline)
                            isGitHubActive -> "Connected · ${acct.resolvedHandle}"
                            acct.customDisplayName.isNotBlank() || acct.customHandle.isNotBlank() ->
                                acct.resolvedHandle
                            else -> stringResource(R.string.settings_account_row_offline)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CarbonSettingsSectionHeader(
                                index = "00",
                                title = stringResource(R.string.settings_section_account)
                            )
                            CarbonSettingsCard {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 62.dp)
                                        .clickable(role = Role.Button, onClick = onOpenAccountProfile)
                                        .padding(horizontal = 16.dp, vertical = 14.dp)
                                        .testTag("settings_account_profile_row"),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RemoteAvatarImage(
                                        avatarUrl = acct?.resolvedRemoteAvatarUrl,
                                        customAvatarPath = acct?.resolvedCustomAvatarPath,
                                        avatarCacheVersion = acct?.customAvatarUpdatedAtMs ?: 0L,
                                        fallbackLabel = acct?.resolvedDisplayName
                                            ?: stringResource(R.string.settings_account_row_title),
                                        forceCircular = true,
                                        modifier = Modifier.size(38.dp)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = acct?.resolvedDisplayName
                                            ?: stringResource(R.string.settings_account_row_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        SettingsStatePill(
                                            label = accountPillText,
                                            dotColor = if (isGitHubActive) colors.success else null,
                                            textColor = if (isGitHubActive) colors.success else colors.textMuted
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = colors.textSubtle,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 01 / APPEARANCE
                if (showAppearanceSection) {
                    item(key = "section_appearance") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CarbonSettingsSectionHeader(
                                index = "01",
                                title = stringResource(R.string.settings_section_appearance),
                                trailingSummary = activeThemeSummary
                            )
                            CarbonSettingsCard {
                                ThemeMatrixPicker(
                                    selectedFamily = settings.themeFamily,
                                    selectedSurfaceMode = settings.themeSurfaceMode,
                                    onSelectFamily = { family ->
                                        if (family != settings.themeFamily) {
                                            haptics.navTick()
                                            onThemeFamilyChanged(family)
                                        }
                                    },
                                    onSelectSurfaceMode = { surfaceMode ->
                                        if (surfaceMode != settings.themeSurfaceMode) {
                                            haptics.navTick()
                                            onThemeSurfaceModeChanged(surfaceMode)
                                        }
                                    },
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }
                    }
                }

                // 02 / EDITOR
                if (showEditorSection) {
                    item(key = "section_editor") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CarbonSettingsSectionHeader(
                                index = "02",
                                title = stringResource(R.string.settings_section_editor),
                                trailingSummary = "${settings.editorFontSizeSp}sp · ${settings.tabWidth} spaces"
                            )
                            CarbonSettingsCard {
                                // Live 3-line JetBrains Mono Kotlin preview
                                LiveEditorPreviewCard(
                                    fontSizeSp = settings.editorFontSizeSp,
                                    tabWidth = settings.tabWidth,
                                    themeFamily = settings.themeFamily,
                                    themeSurfaceMode = settings.themeSurfaceMode,
                                    modifier = Modifier.padding(14.dp)
                                )
                                HairlineDivider()

                                // Font size stepper (10–24sp)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 56.dp)
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_font_size_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        StepperIconButton(
                                            icon = Icons.Rounded.Remove,
                                            contentDescription = stringResource(R.string.settings_font_decrease_cd),
                                            enabled = settings.editorFontSizeSp > 10,
                                            onClick = {
                                                haptics.navTick()
                                                onFontSizeChanged(settings.editorFontSizeSp - 1)
                                            },
                                            testTag = "settings_font_minus"
                                        )
                                        SettingsStatePill(
                                            label = "${settings.editorFontSizeSp} sp",
                                            dotColor = null,
                                            textColor = colors.textPrimary,
                                            modifier = Modifier.testTag("settings_font_value")
                                        )
                                        StepperIconButton(
                                            icon = Icons.Rounded.Add,
                                            contentDescription = stringResource(R.string.settings_font_increase_cd),
                                            enabled = settings.editorFontSizeSp < 24,
                                            onClick = {
                                                haptics.navTick()
                                                onFontSizeChanged(settings.editorFontSizeSp + 1)
                                            },
                                            testTag = "settings_font_plus"
                                        )
                                    }
                                }
                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Tab width segmented pill (2 spaces / 4 spaces)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 56.dp)
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_tab_width_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SettingsSegmentChip(
                                            label = "2 spaces",
                                            selected = settings.tabWidth == 2,
                                            onClick = {
                                                haptics.navTick()
                                                onTabWidthChanged(2)
                                            },
                                            testTag = "settings_tab_width_2"
                                        )
                                        SettingsSegmentChip(
                                            label = "4 spaces",
                                            selected = settings.tabWidth == 4,
                                            onClick = {
                                                haptics.navTick()
                                                onTabWidthChanged(4)
                                            },
                                            testTag = "settings_tab_width_4"
                                        )
                                    }
                                }
                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Word wrap toggle
                                SettingsToggleRow(
                                    title = stringResource(R.string.settings_word_wrap_title),
                                    checked = settings.wordWrap,
                                    onCheckedChange = { enabled ->
                                        haptics.navTick()
                                        onWordWrapChanged(enabled)
                                    },
                                    testTag = "settings_word_wrap_toggle"
                                )
                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Auto-save toggle
                                SettingsToggleRow(
                                    title = stringResource(R.string.settings_auto_save_title),
                                    checked = settings.autoSave,
                                    onCheckedChange = { enabled ->
                                        haptics.navTick()
                                        onAutoSaveChanged(enabled)
                                    },
                                    testTag = "settings_auto_save_toggle"
                                )
                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Keyboard accessory bar >
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 56.dp)
                                        .clickable(role = Role.Button, onClick = onOpenKeyboardAccessory)
                                        .padding(horizontal = 16.dp, vertical = 14.dp)
                                        .testTag("settings_keyboard_accessory_row"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.tools_row_keyboard_bar_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        SettingsStatePill(
                                            label = "$activeAccessoryCount/6 active",
                                            dotColor = null,
                                            textColor = colors.textMuted
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = colors.textSubtle,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 03 / CORE & MEMORY
                if (showCoreMemorySection) {
                    item(key = "section_core_memory") {
                        val activeProvider = settings.selectedAiProvider
                        val hasActiveKey = activeProvider in uiState.configuredAiProviders || uiState.hasGeminiApiKey
                        val memoryProfile = uiState.userMemory
                        val memoryCount = memoryProfile.memories.size
                        val aiPillLabel = if (hasActiveKey) {
                            "${activeProvider.shortLabel} · ${uiState.selectedModelDisplayName}"
                        } else {
                            stringResource(R.string.tools_ai_brain_set_key)
                        }
                        val memoryPillLabel = if (memoryProfile.enabled) {
                            if (memoryCount > 0) "On · $memoryCount" else "On"
                        } else {
                            "Off"
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CarbonSettingsSectionHeader(
                                index = "03",
                                title = stringResource(R.string.settings_section_core_memory)
                            )
                            CarbonSettingsCard {
                                // AI Providers & BYOK Keys shortcut row
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 56.dp)
                                        .clickable(role = Role.Button, onClick = onOpenAiBrainKeys)
                                        .padding(horizontal = 16.dp, vertical = 14.dp)
                                        .testTag("settings_ai_brain_keys_row"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = CodeveanIcons.CoreHex,
                                            contentDescription = null,
                                            tint = colors.redDot,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Text(
                                            text = stringResource(R.string.settings_ai_providers_row_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        SettingsStatePill(
                                            label = aiPillLabel,
                                            dotColor = if (hasActiveKey) colors.success else null,
                                            textColor = if (hasActiveKey) colors.textSecondary else colors.textMuted
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = colors.textSubtle,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Show Thinking toggle
                                SettingsToggleRow(
                                    title = stringResource(R.string.settings_show_thinking_title),
                                    checked = settings.showThinking,
                                    onCheckedChange = { enabled ->
                                        haptics.navTick()
                                        onShowThinkingChanged(enabled)
                                    },
                                    testTag = "settings_show_thinking_toggle"
                                )

                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // AI Effort Level selector (Standard / High / Max)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_ai_effort_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(colors.pillShape)
                                            .background(colors.canvas)
                                            .border(1.dp, colors.hairline, colors.pillShape)
                                            .padding(3.dp)
                                            .testTag("settings_ai_effort_selector"),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        AiEffortLevel.entries.forEach { level ->
                                            val isSelected = level == settings.aiEffortLevel
                                            val showCrimsonAccent = isSelected && level != AiEffortLevel.STANDARD
                                            Row(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .defaultMinSize(minHeight = 36.dp)
                                                    .clip(colors.pillShape)
                                                    .background(if (isSelected) colors.surface else Color.Transparent)
                                                    .border(
                                                        width = 1.dp,
                                                        color = when {
                                                            showCrimsonAccent -> colors.redDot
                                                            isSelected -> colors.textPrimary
                                                            else -> Color.Transparent
                                                        },
                                                        shape = colors.pillShape
                                                    )
                                                    .clickable(role = Role.RadioButton) {
                                                        if (!isSelected) {
                                                            haptics.navTick()
                                                            onAiEffortLevelChanged(level)
                                                        }
                                                    }
                                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                                                    .testTag("settings_ai_effort_${level.name.lowercase(Locale.US)}"),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.Center
                                            ) {
                                                if (isSelected) {
                                                    RedDotIndicator(size = 5.dp)
                                                    Spacer(modifier = Modifier.width(5.dp))
                                                }
                                                Text(
                                                    text = level.label,
                                                    style = MaterialTheme.typography.labelMedium.copy(
                                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                                                    ),
                                                    color = if (isSelected) colors.textPrimary else colors.textMuted,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }

                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Core Memory row
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 56.dp)
                                        .clickable(role = Role.Button, onClick = onOpenCoreMemory)
                                        .padding(horizontal = 16.dp, vertical = 14.dp)
                                        .testTag("settings_core_memory_row"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.core_memory_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        SettingsStatePill(
                                            label = memoryPillLabel,
                                            dotColor = if (memoryProfile.enabled) colors.success else null,
                                            textColor = if (memoryProfile.enabled) colors.textSecondary else colors.textMuted
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = colors.textSubtle,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 04 / RUNNER & TERMUX
                if (showRunnerSection) {
                    item(key = "section_runner_termux") {
                        val isSignedInForCloudRunner = accountState?.authMode is AuthMode.SignedIn
                        val runnerStatus = resolveCustomRunnerStatus(uiState)
                        val isDefaultPersisted = ExecutionRuntimeManager.isDefaultCloudRunnerUrl(settings.customRunnerUrl)
                        val isBuiltInRunner = isSignedInForCloudRunner && isDefaultPersisted
                        val effectiveRunnerStatus = if (!isSignedInForCloudRunner && isDefaultPersisted) {
                            CustomRunnerStatus.OFF
                        } else {
                            runnerStatus
                        }
                        val runnerHost = if (isDefaultPersisted) {
                            null
                        } else {
                            settings.customRunnerUrl.trim().takeIf { it.isNotEmpty() }?.let { raw ->
                                runCatching { URI(raw).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: raw
                            }
                        }
                        val termuxLabel = when {
                            uiState.isTermuxInstalled && uiState.hasTermuxPermission -> "Termux · Ready"
                            uiState.isTermuxInstalled -> "Termux · Setup"
                            else -> "Local"
                        }
                        val termuxDotColor = when {
                            uiState.isTermuxInstalled && uiState.hasTermuxPermission -> colors.success
                            uiState.isTermuxInstalled -> colors.redDot
                            else -> colors.textDim
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CarbonSettingsSectionHeader(
                                index = "04",
                                title = if (isDeveloperMode) {
                                    stringResource(R.string.settings_section_runner_termux)
                                } else {
                                    stringResource(R.string.settings_section_execution_basic)
                                }
                            )
                            CarbonSettingsCard {
                                if (isDeveloperMode) {
                                    // Cloud Code Runner row -> opens CustomRunnerModalSheet
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 56.dp)
                                            .clickable(role = Role.Button) { showCustomRunnerSheet = true }
                                            .padding(horizontal = 16.dp, vertical = 14.dp)
                                            .testTag("settings_cloud_runner_card"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = stringResource(R.string.settings_custom_runner_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            if (isBuiltInRunner) {
                                                SettingsStatePill(
                                                    label = "Codevean Cloud",
                                                    dotColor = if (effectiveRunnerStatus == CustomRunnerStatus.HEALTHY) colors.success else colors.redDot,
                                                    textColor = if (effectiveRunnerStatus == CustomRunnerStatus.HEALTHY) colors.success else colors.textSecondary,
                                                    modifier = Modifier.testTag("settings_cloud_runner_status_pill")
                                                )
                                            } else if (runnerHost != null) {
                                                SettingsStatePill(
                                                    label = runnerHost,
                                                    dotColor = if (effectiveRunnerStatus == CustomRunnerStatus.HEALTHY) colors.success else colors.redDot,
                                                    textColor = if (effectiveRunnerStatus == CustomRunnerStatus.HEALTHY) colors.success else colors.textSecondary,
                                                    modifier = Modifier.testTag("settings_cloud_runner_status_pill")
                                                )
                                            } else {
                                                RunnerStatusPill(
                                                    status = effectiveRunnerStatus,
                                                    modifier = Modifier.testTag("settings_cloud_runner_status_pill")
                                                )
                                            }
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                                contentDescription = null,
                                                tint = colors.textSubtle,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }

                                    HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                    // Termux & Local Runner row -> opens TermuxRunnerModalSheet
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 56.dp)
                                            .clickable(role = Role.Button) { showTermuxSheet = true }
                                            .padding(horizontal = 16.dp, vertical = 14.dp)
                                            .testTag("settings_termux_runner_row"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = stringResource(R.string.settings_termux_runner_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            SettingsStatePill(
                                                label = termuxLabel,
                                                dotColor = if (uiState.isTermuxInstalled) termuxDotColor else null,
                                                textColor = if (uiState.isTermuxInstalled && uiState.hasTermuxPermission) colors.success else colors.textMuted
                                            )
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                                contentDescription = null,
                                                tint = colors.textSubtle,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }

                                    HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))
                                }

                                // Prefer Offline Runner toggle (single-file C & Python)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 56.dp)
                                        .toggleable(
                                            value = settings.preferOfflineRunner,
                                            role = Role.Switch,
                                            onValueChange = onPreferOfflineRunnerChanged
                                        )
                                        .padding(horizontal = 16.dp, vertical = 12.dp)
                                        .testTag("settings_prefer_offline_runner_row"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_prefer_offline_runner_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    CarbonWhiteSwitch(
                                        checked = settings.preferOfflineRunner,
                                        onCheckedChange = null,
                                        modifier = Modifier.testTag("settings_prefer_offline_runner_toggle")
                                    )
                                }
                            }
                        }
                    }
                }

                // 05 / PRIVACY & SAFETY
                if (showPrivacySection) {
                    item(key = "section_privacy_safety") {
                        val hiddenCount = privacySettings.hiddenStoryUsers.size
                        val hiddenPillLabel = if (hiddenCount == 0) {
                            stringResource(R.string.settings_privacy_hidden_stories_empty)
                        } else {
                            stringResource(R.string.settings_privacy_hidden_stories_count, hiddenCount)
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CarbonSettingsSectionHeader(
                                index = "05",
                                title = stringResource(R.string.settings_section_privacy_safety)
                            )
                            CarbonSettingsCard {
                                // Hide Followers & Following lists toggle
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 56.dp)
                                        .toggleable(
                                            value = privacySettings.hideFollowLists,
                                            enabled = !privacySettings.isUpdatingToggle,
                                            role = Role.Switch,
                                            onValueChange = { enabled ->
                                                haptics.navTick()
                                                onToggleHideFollowLists(enabled)
                                            }
                                        )
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_privacy_hide_follow_lists_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                    CarbonWhiteSwitch(
                                        checked = privacySettings.hideFollowLists,
                                        onCheckedChange = null,
                                        modifier = Modifier.testTag("settings_privacy_hide_follow_lists_switch")
                                    )
                                }

                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Hidden from my stories row -> opens HiddenStoryUsersModalSheet
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 56.dp)
                                        .clickable(role = Role.Button) {
                                            haptics.navTick()
                                            onLoadPrivacySettings()
                                            showHiddenStoryUsersSheet = true
                                        }
                                        .padding(horizontal = 16.dp, vertical = 14.dp)
                                        .testTag("settings_privacy_hidden_stories_row"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_privacy_hidden_stories_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        SettingsStatePill(
                                            label = hiddenPillLabel,
                                            dotColor = if (hiddenCount > 0) colors.redDot else null,
                                            textColor = if (hiddenCount > 0) colors.textPrimary else colors.textMuted,
                                            modifier = Modifier.testTag("settings_privacy_hidden_stories_count_pill")
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = colors.textSubtle,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 06 / SUPPORT & ABOUT
                if (showSystemSection) {
                    item(key = "section_support_about") {
                        val isBusy = updateUiState is UpdateUiState.Checking ||
                            updateUiState is UpdateUiState.Downloading
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CarbonSettingsSectionHeader(
                                index = if (isGitHubConnected) "06" else "05",
                                title = stringResource(R.string.settings_section_support_about)
                            )
                            CarbonSettingsCard {
                                // Check for Updates
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 56.dp)
                                        .clickable(
                                            enabled = !isBusy,
                                            role = Role.Button,
                                            onClick = {
                                                when (updateUiState) {
                                                    is UpdateUiState.UpdateAvailable,
                                                    is UpdateUiState.ReadyToInstall -> onOpenUpdatePrompt()
                                                    else -> onCheckForUpdates()
                                                }
                                            }
                                        )
                                        .padding(horizontal = 16.dp, vertical = 14.dp)
                                        .testTag("settings_check_updates_row"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_app_updates_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        val updateStatusPill: Pair<String, Color>? = when (updateUiState) {
                                            UpdateUiState.Idle -> null
                                            UpdateUiState.Checking -> "Checking…" to colors.textMuted
                                            is UpdateUiState.UpToDate -> stringResource(R.string.settings_updates_up_to_date) to colors.success
                                            is UpdateUiState.UpdateAvailable -> "v${updateUiState.info.remoteVersionName}" to colors.accent
                                            is UpdateUiState.Downloading -> {
                                                val pct = if (updateUiState.progress >= 0f) {
                                                    "${(updateUiState.progress * 100f).toInt().coerceIn(0, 100)}%"
                                                } else {
                                                    "Downloading"
                                                }
                                                pct to colors.textMuted
                                            }
                                            is UpdateUiState.ReadyToInstall -> "Ready" to colors.accent
                                            is UpdateUiState.Error -> "Error" to colors.error
                                        }
                                        if (updateStatusPill != null) {
                                            SettingsStatePill(
                                                label = updateStatusPill.first,
                                                dotColor = updateStatusPill.second,
                                                textColor = updateStatusPill.second,
                                                modifier = Modifier.testTag("settings_check_updates_status")
                                            )
                                        }
                                        when (updateUiState) {
                                            UpdateUiState.Checking -> {
                                                CircularProgressIndicator(
                                                    color = colors.textPrimary,
                                                    strokeWidth = 2.dp,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            is UpdateUiState.Downloading -> {
                                                if (updateUiState.progress >= 0f) {
                                                    CircularProgressIndicator(
                                                        progress = { updateUiState.progress.coerceIn(0f, 1f) },
                                                        color = colors.textPrimary,
                                                        strokeWidth = 2.dp,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                } else {
                                                    CircularProgressIndicator(
                                                        color = colors.textPrimary,
                                                        strokeWidth = 2.dp,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                            is UpdateUiState.UpToDate -> {
                                                Icon(
                                                    imageVector = Icons.Rounded.CheckCircle,
                                                    contentDescription = null,
                                                    tint = colors.success,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                            is UpdateUiState.UpdateAvailable -> {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    RedDotIndicator(size = 6.dp)
                                                    SettingsCompactActionPill(
                                                        label = stringResource(R.string.settings_updates_update_cta),
                                                        enabled = true,
                                                        onClick = onOpenUpdatePrompt,
                                                        emphasize = true
                                                    )
                                                }
                                            }
                                            is UpdateUiState.ReadyToInstall -> {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    RedDotIndicator(size = 6.dp)
                                                    SettingsCompactActionPill(
                                                        label = stringResource(R.string.settings_updates_install_cta),
                                                        enabled = true,
                                                        onClick = onOpenUpdatePrompt,
                                                        emphasize = true
                                                    )
                                                }
                                            }
                                            else -> {
                                                SettingsCompactActionPill(
                                                    label = stringResource(R.string.settings_updates_check_cta),
                                                    enabled = true,
                                                    onClick = onCheckForUpdates
                                                )
                                            }
                                        }
                                    }
                                }

                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Report Bug / Feature Request (GitHub Issues)
                                SettingsSupportLinkRow(
                                    title = stringResource(R.string.settings_support_github_issues_title),
                                    pillLabel = stringResource(R.string.settings_support_github_issues_pill),
                                    onClick = {
                                        haptics.navTick()
                                        openExternalUrl(
                                            context = context,
                                            url = buildGitHubIssueUrl()
                                        )
                                    },
                                    testTag = "settings_support_github_issues_row"
                                )

                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Contact Us (Email)
                                SettingsSupportLinkRow(
                                    title = stringResource(R.string.settings_support_email_title),
                                    pillLabel = stringResource(R.string.settings_support_email_pill),
                                    onClick = {
                                        haptics.navTick()
                                        openFeedbackEmail(context)
                                    },
                                    testTag = "settings_support_email_row"
                                )

                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Instagram
                                SettingsSupportLinkRow(
                                    title = stringResource(R.string.settings_support_instagram_title),
                                    pillLabel = stringResource(R.string.settings_support_instagram_pill),
                                    onClick = {
                                        haptics.navTick()
                                        openExternalUrl(
                                            context = context,
                                            url = "https://instagram.com/being_ash__"
                                        )
                                    },
                                    testTag = "settings_support_instagram_row"
                                )

                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Website
                                SettingsSupportLinkRow(
                                    title = stringResource(R.string.settings_support_website_title),
                                    pillLabel = stringResource(R.string.settings_support_website_pill),
                                    onClick = {
                                        haptics.navTick()
                                        openExternalUrl(
                                            context = context,
                                            url = "https://codevean.sidvean.me"
                                        )
                                    },
                                    testTag = "settings_support_website_row"
                                )

                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Clear offline cache row with live cache size
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 56.dp)
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_clear_offline_cache_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        SettingsStatePill(
                                            label = uiState.cacheSizeLabel,
                                            dotColor = null,
                                            textColor = colors.textMuted,
                                            modifier = Modifier.testTag("settings_cache_size_value")
                                        )
                                        SettingsCompactActionPill(
                                            label = if (uiState.isClearingCache) {
                                                stringResource(R.string.settings_clearing_cache)
                                            } else {
                                                stringResource(R.string.settings_clear_cta_short)
                                            },
                                            enabled = !uiState.isClearingCache,
                                            onClick = onClearOfflineCache,
                                            testTag = "settings_clear_cache_button"
                                        )
                                    }
                                }

                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Terms & Privacy row
                                SettingsSupportLinkRow(
                                    title = stringResource(R.string.settings_support_terms_privacy_title),
                                    pillLabel = null,
                                    onClick = {
                                        haptics.navTick()
                                        legalSheetInitialTab = LegalTab.TERMS
                                    },
                                    testTag = "settings_support_terms_privacy_row"
                                )

                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Replay Intro row
                                SettingsSupportLinkRow(
                                    title = stringResource(R.string.settings_replay_intro_title),
                                    pillLabel = null,
                                    onClick = {
                                        haptics.navTick()
                                        onReplayIntro()
                                    },
                                    testTag = "settings_replay_intro_row"
                                )

                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Replay Feature Tour row
                                SettingsSupportLinkRow(
                                    title = stringResource(R.string.settings_replay_feature_tour_title),
                                    pillLabel = null,
                                    onClick = {
                                        haptics.navTick()
                                        onReplayFeatureTour()
                                    },
                                    testTag = "settings_replay_feature_tour_row"
                                )

                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // Version row (7-tap unlocks Admin Tools sheet)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 56.dp)
                                        .clickable(role = Role.Button, onClick = onVersionTap)
                                        .padding(horizontal = 16.dp, vertical = 14.dp)
                                        .testTag("settings_version_row"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_version_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 11.5.sp
                                        ),
                                        color = colors.textMuted,
                                        modifier = Modifier.testTag("settings_installed_version_value")
                                    )
                                }
                            }

                            Text(
                                text = stringResource(R.string.settings_support_privacy_note),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 10.5.sp,
                                    letterSpacing = 0.2.sp
                                ),
                                color = colors.textSubtle,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                                    .testTag("settings_privacy_mono_note")
                            )
                        }
                    }
                }

                // 07 / ADVANCED (Developer Mode)
                if (showAdvancedSection) {
                    item(key = "section_advanced") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CarbonSettingsSectionHeader(
                                index = if (isGitHubConnected) "07" else "06",
                                title = stringResource(R.string.settings_section_advanced)
                            )
                            CarbonSettingsCard {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 56.dp)
                                        .toggleable(
                                            value = isDeveloperMode,
                                            role = Role.Switch,
                                            onValueChange = { enabled ->
                                                haptics.navTick()
                                                onDeveloperModeChanged(enabled)
                                            }
                                        )
                                        .padding(horizontal = 16.dp, vertical = 12.dp)
                                        .testTag("settings_developer_mode_row"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.settings_developer_mode_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = stringResource(R.string.settings_developer_mode_subtitle),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    CarbonWhiteSwitch(
                                        checked = isDeveloperMode,
                                        onCheckedChange = null,
                                        modifier = Modifier.testTag("settings_developer_mode_toggle")
                                    )
                                }
                            }
                        }
                    }
                }

                if (!showAccountSection &&
                    !showAppearanceSection &&
                    !showEditorSection &&
                    !showCoreMemorySection &&
                    !showRunnerSection &&
                    !showPrivacySection &&
                    !showSystemSection &&
                    !showAdvancedSection
                ) {
                    item(key = "settings_search_empty") {
                        CarbonSettingsCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "No matching settings",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (isDeveloperMode && showCustomRunnerSheet) {
        CustomRunnerModalSheet(
            uiState = uiState,
            isSignedIn = accountState?.authMode is AuthMode.SignedIn,
            onOpenSignIn = {
                showCustomRunnerSheet = false
                onResetCustomRunnerDraft()
                onOpenAccountProfile()
            },
            onDismiss = {
                showCustomRunnerSheet = false
                onResetCustomRunnerDraft()
            },
            onCustomRunnerUrlChanged = onCustomRunnerUrlChanged,
            onCustomRunnerTokenChanged = onCustomRunnerTokenChanged,
            onSaveCustomRunner = {
                haptics.navTick()
                onSaveCustomRunner()
            },
            onClearCustomRunner = {
                haptics.navTick()
                onClearCustomRunner()
            },
            onClearCustomRunnerToken = {
                haptics.navTick()
                onClearCustomRunnerToken()
            },
            onTestCustomRunnerHealth = onTestCustomRunnerHealth
        )
    }

    if (isDeveloperMode && showTermuxSheet) {
        TermuxRunnerModalSheet(
            isTermuxInstalled = uiState.isTermuxInstalled,
            hasTermuxPermission = uiState.hasTermuxPermission,
            onDismiss = { showTermuxSheet = false }
        )
    }

    if (showHiddenStoryUsersSheet) {
        HiddenStoryUsersModalSheet(
            state = privacySettings,
            onUnhide = { user ->
                haptics.navTick()
                onUnhideStoryUser(user.githubId, user.normalizedHandle)
            },
            onDismiss = { showHiddenStoryUsersSheet = false }
        )
    }

    legalSheetInitialTab?.let { tab ->
        LegalInfoSheet(
            initialTab = tab,
            onDismiss = { legalSheetInitialTab = null }
        )
    }

    if (canShowAdminToolsModal(showAdminToolsSheet = showAdminToolsSheet, accountState = accountState)) {
        AdminToolsModalSheet(
            uiState = uiState,
            updateUiState = updateUiState,
            projectsCount = projectsCount,
            activeThemeSummary = activeThemeSummary,
            isFounderAccount = true,
            onDismiss = { showAdminToolsSheet = false },
            onReplayOnboarding = {
                showAdminToolsSheet = false
                onAdminReplayOnboarding()
            },
            onPingAzureServices = onPingAzureServices,
            onForceOtaCheck = onCheckForUpdates,
            onOpenUpdatePrompt = {
                showAdminToolsSheet = false
                onOpenUpdatePrompt()
            },
            onReceiveNightlyCiBuildsChanged = onReceiveNightlyCiBuildsChanged,
            onFounderOtaVersionTagChanged = onFounderOtaVersionTagChanged,
            onFounderOtaWhatsNewChanged = onFounderOtaWhatsNewChanged,
            onFounderOtaWhatsFixedChanged = onFounderOtaWhatsFixedChanged,
            onDraftFounderOtaWithCopilot = onDraftFounderOtaWithCopilot,
            onRequestPublishFounderOta = onRequestPublishFounderOta,
            onConfirmPublishFounderOta = onConfirmPublishFounderOta,
            onDismissConfirmPublishFounderOta = onDismissConfirmPublishFounderOta,
            onRefreshAdminLiveLogins = onRefreshAdminLiveLogins,
            onRefreshAdminReports = onRefreshAdminReports,
            onDismissAdminReport = onDismissAdminReport,
            onDeleteStoryAndResolveReport = onDeleteStoryAndResolveReport,
            onAdminAnnouncementTitleChanged = onAdminAnnouncementTitleChanged,
            onAdminAnnouncementMessageChanged = onAdminAnnouncementMessageChanged,
            onAdminAnnouncementCtaLabelChanged = onAdminAnnouncementCtaLabelChanged,
            onAdminAnnouncementCtaUrlChanged = onAdminAnnouncementCtaUrlChanged,
            onSendAdminAnnouncement = onSendAdminAnnouncement,
            onClearAdminAnnouncement = onClearAdminAnnouncement,
            onRefreshFounderServerHealth = onRefreshFounderServerHealth,
            onFounderServerAlertsEnabledChanged = onFounderServerAlertsEnabledChanged
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HiddenStoryUsersModalSheet(
    state: PrivacySettingsUiState,
    onUnhide: (com.sidvean.codevean.core.data.social.SocialUserSummary) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = colors.sheetTopShape,
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("settings_hidden_story_users_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.settings_privacy_hidden_stories_sheet_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("settings_hidden_story_users_close")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textPrimary
                    )
                }
            }
            HairlineDivider()

            when {
                state.isLoading && state.hiddenStoryUsers.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = colors.redDot,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                state.hiddenStoryUsers.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp, horizontal = 12.dp)
                            .testTag("settings_hidden_story_users_empty"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.VisibilityOff,
                            contentDescription = null,
                            tint = colors.textDim,
                            modifier = Modifier.size(26.dp)
                        )
                        Text(
                            text = stringResource(R.string.settings_privacy_hidden_stories_sheet_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textMuted,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .testTag("settings_hidden_story_users_list")
                    ) {
                        items(
                            items = state.hiddenStoryUsers,
                            key = { "${it.githubId}_${it.normalizedHandle}" }
                        ) { user ->
                            val isBusy = user.githubId in state.busyHiddenUserIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 60.dp)
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                RemoteAvatarImage(
                                    avatarUrl = user.avatarUrl,
                                    customAvatarPath = null,
                                    avatarCacheVersion = 0L,
                                    fallbackLabel = user.resolvedDisplayName,
                                    forceCircular = true,
                                    contentDescription = user.resolvedDisplayName,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .border(0.5.dp, colors.hairlineStrong, CircleShape)
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = user.resolvedDisplayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "@${user.normalizedHandle}",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily
                                        ),
                                        color = colors.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                SettingsCompactActionPill(
                                    label = stringResource(R.string.settings_privacy_unhide_cta),
                                    enabled = !isBusy,
                                    onClick = { onUnhide(user) },
                                    testTag = "settings_privacy_unhide_${user.githubId}"
                                )
                            }
                            HairlineDivider()
                        }
                    }
                }
            }
        }
    }
}

private fun buildDiagnosticsBody(): String = buildString {
    appendLine("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    appendLine("Android: ${Build.VERSION.RELEASE}")
    append("Device: ${Build.MODEL}")
}

private fun buildGitHubIssueUrl(): String {
    val body = "\n\n---\n${buildDiagnosticsBody()}"
    return "https://github.com/sidvean/Codevean-new/issues/new" +
        "?title=${Uri.encode("")}&body=${Uri.encode(body)}"
}

private fun openFeedbackEmail(context: Context) {
    val mailUri = Uri.parse(
        "mailto:sidvean@gmail.com" +
            "?subject=${Uri.encode("Codevean Feedback")}" +
            "&body=${Uri.encode(buildDiagnosticsBody())}"
    )
    val intent = Intent(Intent.ACTION_SENDTO, mailUri)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(
            context,
            context.getString(R.string.settings_support_email_no_app),
            Toast.LENGTH_SHORT
        ).show()
    }
}

private fun openExternalUrl(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(
            context,
            context.getString(R.string.settings_support_open_link_failed),
            Toast.LENGTH_SHORT
        ).show()
    }
}

@Composable
private fun SettingsStatePill(
    label: String,
    dotColor: Color?,
    textColor: Color,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.chipShape
    Row(
        modifier = modifier
            .widthIn(max = 188.dp)
            .clip(shape)
            .background(colors.canvas)
            .border(0.5.dp, colors.hairline, shape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (dotColor != null) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                letterSpacing = 0.2.sp
            ),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SettingsSupportLinkRow(
    title: String,
    pillLabel: String?,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (!pillLabel.isNullOrBlank()) {
                Text(
                    text = pillLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp
                    ),
                    color = colors.textMuted,
                    maxLines = 1
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.textSubtle,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(12.dp))
        CarbonWhiteSwitch(
            checked = checked,
            onCheckedChange = null,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun StepperIconButton(
    icon: ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    val buttonShape = if (colors.isPaperTheme) colors.chipShape else colors.pillShape
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(buttonShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(buttonShape)
                .background(colors.canvas)
                .border(1.dp, colors.hairline, buttonShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (enabled) colors.textPrimary else colors.textDim,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun SettingsSegmentChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.chipShape
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = 34.dp, minWidth = 44.dp)
                .clip(shape)
                .background(if (selected) colors.textPrimary else colors.canvas)
                .border(
                    width = 1.dp,
                    color = if (selected) colors.textPrimary else colors.hairline,
                    shape = shape
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) colors.canvas else colors.textSecondary
            )
        }
    }
}

@Composable
private fun SettingsCompactActionPill(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    emphasize: Boolean = false,
    testTag: String? = null
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.pillShape
    val bgColor = when {
        !enabled -> colors.canvas
        emphasize -> colors.primaryButtonBg
        else -> colors.canvas
    }
    val borderColor = when {
        !enabled -> colors.hairline
        emphasize -> colors.primaryButtonBg
        else -> colors.hairlineStrong
    }
    val textColor = when {
        !enabled -> colors.textDim
        emphasize -> colors.primaryButtonContent
        else -> colors.textPrimary
    }

    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp, minWidth = 64.dp)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .let { if (testTag != null) it.testTag(testTag) else it },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = 36.dp, minWidth = 64.dp)
                .clip(shape)
                .background(bgColor)
                .border(1.dp, borderColor, shape)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold
                ),
                color = textColor,
                maxLines = 1
            )
        }
    }
}
