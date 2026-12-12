package com.sidvean.codevean.feature.tools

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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.BuildConfig
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.ThemeFamily
import com.sidvean.codevean.core.data.preferences.ThemeSurfaceMode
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
import java.net.URI
import java.util.Locale

private enum class SettingsCategoryFilter(val label: String) {
    ALL("All"),
    APPEARANCE("Appearance"),
    EDITOR("Editor"),
    AI_RUNTIME("AI & Runtime"),
    SYSTEM("System")
}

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
    onOpenCoreMemory: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val settings = uiState.settings
    var showCustomRunnerSheet by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf(SettingsCategoryFilter.ALL) }

    val normalizedQuery = remember(searchQuery) { searchQuery.trim().lowercase(Locale.US) }

    fun matchesAny(vararg keywords: String): Boolean {
        if (normalizedQuery.isEmpty()) return true
        return keywords.any { it.lowercase(Locale.US).contains(normalizedQuery) }
    }

    val showAppearanceSection = (selectedCategory == SettingsCategoryFilter.ALL ||
        selectedCategory == SettingsCategoryFilter.APPEARANCE) &&
        matchesAny(
            "appearance", "theme", "mode", "default", "paper", "ryoku",
            "true dark", "dark", "white", "light", "oled", "color", "rounded", "squared"
        )

    val showEditorSection = (selectedCategory == SettingsCategoryFilter.ALL ||
        selectedCategory == SettingsCategoryFilter.EDITOR) &&
        matchesAny(
            "editor", "code", "font", "size", "tab", "width", "indent",
            "word wrap", "wrap", "auto-save", "autosave", "save", "keyboard", "accessory", "bar"
        )

    val showAiRunnerSection = (selectedCategory == SettingsCategoryFilter.ALL ||
        selectedCategory == SettingsCategoryFilter.AI_RUNTIME) &&
        matchesAny(
            "ai", "brain", "byok", "api", "key", "gemini", "openai", "anthropic", "claude", "model",
            "memory", "profile", "name", "remember", "core",
            "execution", "runner", "custom runner", "cloud", "termux", "python", "c", "endpoint"
        )

    val showSystemSection = (selectedCategory == SettingsCategoryFilter.ALL ||
        selectedCategory == SettingsCategoryFilter.SYSTEM) &&
        matchesAny(
            "storage", "cache", "offline", "clear", "update", "updates", "ota", "version", "check", "install"
        )

    val activeThemeSummary = remember(settings.themeFamily, settings.themeSurfaceMode) {
        val familyName = if (settings.themeFamily == ThemeFamily.PAPER) "Paper" else "Default"
        val modeName = when (settings.themeSurfaceMode) {
            ThemeSurfaceMode.TRUE_DARK -> "True Dark"
            ThemeSurfaceMode.DARK -> "Dark"
            ThemeSurfaceMode.WHITE -> "White"
        }
        "$familyName · $modeName"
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
                                    modifier = Modifier
                                        .size(28.dp)
                                        .testTag("settings_search_clear_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.projects_clear_search_cd),
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(16.dp)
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
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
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
                                        Text(
                                            text = "${settings.editorFontSizeSp} sp",
                                            style = MaterialTheme.typography.titleSmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily
                                            ),
                                            color = colors.textPrimary,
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

                                // Tab width segmented pill (2 / 4)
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
                                            label = "2",
                                            selected = settings.tabWidth == 2,
                                            onClick = {
                                                haptics.navTick()
                                                onTabWidthChanged(2)
                                            },
                                            testTag = "settings_tab_width_2"
                                        )
                                        SettingsSegmentChip(
                                            label = "4",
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
                                        .padding(horizontal = 16.dp, vertical = 10.dp)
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
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "$activeAccessoryCount/6 active",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontSize = 10.5.sp
                                            ),
                                            color = colors.textMuted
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

                // 03 / AI & EXECUTION
                if (showAiRunnerSection) {
                    item(key = "section_runner") {
                        val runnerStatus = resolveCustomRunnerStatus(uiState)
                        val runnerHost = settings.customRunnerUrl.trim().takeIf { it.isNotEmpty() }?.let { raw ->
                            runCatching { URI(raw).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: raw
                        }
                        val activeProvider = settings.selectedAiProvider
                        val hasActiveKey = activeProvider in uiState.configuredAiProviders || uiState.hasGeminiApiKey
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CarbonSettingsSectionHeader(
                                index = "03",
                                title = stringResource(R.string.settings_section_execution_runner)
                            )
                            CarbonSettingsCard {
                                // AI Brain & BYOK Keys shortcut row
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 60.dp)
                                        .clickable(role = Role.Button, onClick = onOpenAiBrainKeys)
                                        .padding(horizontal = 16.dp, vertical = 12.dp)
                                        .testTag("settings_ai_brain_keys_row"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = CodeveanIcons.CoreSparkle,
                                            contentDescription = null,
                                            tint = colors.redDot,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = stringResource(R.string.account_byok_title),
                                                style = MaterialTheme.typography.titleSmall,
                                                color = colors.textPrimary
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = "${activeProvider.shortLabel} · ${uiState.selectedModelDisplayName}",
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    fontFamily = JetBrainsMonoFontFamily
                                                ),
                                                color = colors.textMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        val pillShape = colors.chipShape
                                        Row(
                                            modifier = Modifier
                                                .clip(pillShape)
                                                .background(colors.canvas)
                                                .border(1.dp, colors.hairline, pillShape)
                                                .padding(horizontal = 9.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(5.dp)
                                                    .clip(CircleShape)
                                                    .background(if (hasActiveKey) colors.success else colors.textDim)
                                            )
                                            Text(
                                                text = if (hasActiveKey) "Ready" else "Set key",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontFamily = JetBrainsMonoFontFamily,
                                                    fontSize = 10.5.sp
                                                ),
                                                color = if (hasActiveKey) colors.success else colors.textMuted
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

                                // Core Memory row (Local user profile & chat memory)
                                val memoryProfile = uiState.userMemory
                                val memoryCount = memoryProfile.memories.size
                                val memorySubtitle = when {
                                    !memoryProfile.enabled -> "Paused"
                                    memoryProfile.effectiveDisplayName != null && memoryCount > 0 ->
                                        "${memoryProfile.effectiveDisplayName} · $memoryCount saved"
                                    memoryProfile.effectiveDisplayName != null ->
                                        memoryProfile.effectiveDisplayName!!
                                    memoryCount > 0 ->
                                        "$memoryCount saved"
                                    else -> stringResource(R.string.core_memory_row_subtitle)
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 60.dp)
                                        .clickable(role = Role.Button, onClick = onOpenCoreMemory)
                                        .padding(horizontal = 16.dp, vertical = 12.dp)
                                        .testTag("settings_core_memory_row"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.core_memory_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = memorySubtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        val pillShape = colors.chipShape
                                        Row(
                                            modifier = Modifier
                                                .clip(pillShape)
                                                .background(colors.canvas)
                                                .border(1.dp, colors.hairline, pillShape)
                                                .padding(horizontal = 9.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(5.dp)
                                                    .clip(CircleShape)
                                                    .background(if (memoryProfile.enabled) colors.success else colors.textDim)
                                            )
                                            Text(
                                                text = if (memoryProfile.enabled) {
                                                    if (memoryCount > 0) "On · $memoryCount" else "On"
                                                } else {
                                                    "Off"
                                                },
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontFamily = JetBrainsMonoFontFamily,
                                                    fontSize = 10.5.sp
                                                ),
                                                color = if (memoryProfile.enabled) colors.success else colors.textMuted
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

                                // Custom Cloud Code Runner row
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 60.dp)
                                        .clickable(role = Role.Button) { showCustomRunnerSheet = true }
                                        .padding(horizontal = 16.dp, vertical = 12.dp)
                                        .testTag("settings_cloud_runner_card"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.settings_custom_runner_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = runnerHost ?: "Local Termux fallback when empty",
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = if (runnerHost != null) {
                                                    JetBrainsMonoFontFamily
                                                } else {
                                                    MaterialTheme.typography.bodySmall.fontFamily
                                                }
                                            ),
                                            color = colors.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        RunnerStatusPill(
                                            status = runnerStatus,
                                            modifier = Modifier.testTag("settings_cloud_runner_status_pill")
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

                // 04 / STORAGE & UPDATES
                if (showSystemSection) {
                    item(key = "section_storage_updates") {
                        val isBusy = updateUiState is UpdateUiState.Checking ||
                            updateUiState is UpdateUiState.Downloading
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CarbonSettingsSectionHeader(
                                index = "04",
                                title = stringResource(R.string.settings_section_storage_updates),
                                trailingSummary = "v${BuildConfig.VERSION_NAME}"
                            )
                            CarbonSettingsCard {
                                // Clear offline cache row with live cache size badge
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 60.dp)
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.settings_clear_offline_cache_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = colors.textPrimary
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = uiState.cacheSizeLabel,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily
                                            ),
                                            color = colors.textMuted,
                                            modifier = Modifier.testTag("settings_cache_size_value")
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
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
                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                                // App updates row with live version + status + Check/Update/Install pill
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 64.dp)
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
                                        .padding(horizontal = 16.dp, vertical = 10.dp)
                                        .testTag("settings_check_updates_row"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.settings_app_updates_title),
                                                style = MaterialTheme.typography.titleSmall,
                                                color = colors.textPrimary
                                            )
                                            Text(
                                                text = "v${BuildConfig.VERSION_NAME}",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    fontFamily = JetBrainsMonoFontFamily,
                                                    fontSize = 10.5.sp,
                                                    letterSpacing = 0.2.sp
                                                ),
                                                color = colors.textMuted,
                                                modifier = Modifier.testTag("settings_installed_version_value")
                                            )
                                        }
                                        val statusText = when (updateUiState) {
                                            UpdateUiState.Idle -> null
                                            UpdateUiState.Checking -> stringResource(R.string.settings_updates_checking)
                                            is UpdateUiState.UpToDate -> stringResource(R.string.settings_updates_up_to_date)
                                            is UpdateUiState.UpdateAvailable -> stringResource(
                                                R.string.settings_updates_available,
                                                updateUiState.info.remoteVersionName
                                            )
                                            is UpdateUiState.Downloading -> {
                                                if (updateUiState.progress >= 0f) {
                                                    val pct = (updateUiState.progress * 100f).toInt().coerceIn(0, 100)
                                                    stringResource(R.string.settings_updates_downloading, pct)
                                                } else {
                                                    stringResource(R.string.settings_updates_downloading_indeterminate)
                                                }
                                            }
                                            is UpdateUiState.ReadyToInstall -> stringResource(R.string.settings_updates_ready)
                                            is UpdateUiState.Error -> updateUiState.message
                                        }
                                        if (statusText != null) {
                                            Spacer(modifier = Modifier.height(2.dp))
                                            val statusColor = when (updateUiState) {
                                                is UpdateUiState.UpToDate -> colors.success
                                                is UpdateUiState.UpdateAvailable,
                                                is UpdateUiState.ReadyToInstall -> colors.accent
                                                is UpdateUiState.Error -> colors.error
                                                else -> colors.textMuted
                                            }
                                            Text(
                                                text = statusText,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = statusColor,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.testTag("settings_check_updates_status")
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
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
                        }
                    }
                }

                if (!showAppearanceSection && !showEditorSection && !showAiRunnerSection && !showSystemSection) {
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
                                Text(
                                    text = "Try searching for theme, font, runner, keys, or updates.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textMuted
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCustomRunnerSheet) {
        CustomRunnerModalSheet(
            uiState = uiState,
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
            .clickable(role = Role.Switch) { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 8.dp),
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
            onCheckedChange = onCheckedChange,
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
    val buttonShape = if (colors.isPaperTheme) RoundedCornerShape(4.dp) else CircleShape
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
                .padding(horizontal = 14.dp, vertical = 6.dp),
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
