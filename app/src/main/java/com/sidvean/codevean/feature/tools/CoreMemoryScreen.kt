package com.sidvean.codevean.feature.tools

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.memory.UserMemoryItem
import com.sidvean.codevean.core.data.memory.UserMemoryProfile
import com.sidvean.codevean.core.data.memory.UserMemoryStore
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalFloatingDockBottomPadding
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.inputShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics

/**
 * Local-first Core Memory management screen.
 * Allows toggling memory on/off, editing the saved preferred name, viewing remembered facts
 * with category tags, deleting individual memories, or clearing all stored memory.
 */
@Composable
fun CoreMemoryScreen(
    memoryProfile: UserMemoryProfile,
    onNavigateBack: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onSavePreferredName: (String) -> Unit,
    onDeleteMemory: (String) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    var nameDraft by rememberSaveable { mutableStateOf(memoryProfile.preferredName.orEmpty()) }
    var showClearAllDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(memoryProfile.preferredName) {
        val currentSaved = memoryProfile.preferredName.orEmpty()
        if (nameDraft != currentSaved) {
            nameDraft = currentSaved
        }
    }

    val isNameDirty = nameDraft.trim() != memoryProfile.preferredName.orEmpty().trim()
    val hasAnythingToClear = memoryProfile.memories.isNotEmpty() ||
        !memoryProfile.preferredName.isNullOrBlank() ||
        !memoryProfile.gitHubUsername.isNullOrBlank()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .imePadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
        ) {
            // Top bar: < Core Memory
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.testTag("core_memory_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.core_back_cd),
                        tint = colors.textPrimary
                    )
                }
                Text(
                    text = stringResource(R.string.core_memory_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
            }
            HairlineDivider()

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("core_memory_list"),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 16.dp,
                    bottom = LocalFloatingDockBottomPadding.current + 28.dp
                ),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // 01 / MEMORY ENGINE
                item(key = "memory_toggle_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MemorySectionHeader(
                            index = "01",
                            title = stringResource(R.string.core_memory_section_engine)
                        )
                        MemoryCard {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 64.dp)
                                    .clickable(role = Role.Switch) {
                                        haptics.navTick()
                                        onToggleEnabled(!memoryProfile.enabled)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp)
                                    .testTag("core_memory_toggle_row"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.core_memory_toggle_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary
                                    )
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = stringResource(R.string.core_memory_toggle_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textMuted
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Switch(
                                    checked = memoryProfile.enabled,
                                    onCheckedChange = { checked ->
                                        haptics.navTick()
                                        onToggleEnabled(checked)
                                    },
                                    modifier = Modifier.testTag("core_memory_toggle"),
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = colors.canvas,
                                        checkedTrackColor = colors.accent,
                                        uncheckedThumbColor = colors.textMuted,
                                        uncheckedTrackColor = colors.surfaceElevated,
                                        uncheckedBorderColor = colors.hairlineStrong
                                    )
                                )
                            }
                            HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (memoryProfile.enabled) colors.success else colors.textDim)
                                )
                                Text(
                                    text = stringResource(R.string.core_memory_local_only_hint),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 11.sp
                                    ),
                                    color = colors.textMuted
                                )
                            }
                        }
                    }
                }

                // 02 / PROFILE NAME
                item(key = "memory_profile_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        MemorySectionHeader(
                            index = "02",
                            title = stringResource(R.string.core_memory_section_profile)
                        )
                        MemoryCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.core_memory_preferred_name_label),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary
                                    )
                                    val ghHandle = memoryProfile.gitHubUsername?.takeIf { it.isNotBlank() }
                                    if (ghHandle != null) {
                                        Text(
                                            text = "@$ghHandle",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontSize = 11.sp
                                            ),
                                            color = colors.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                val inputShape = colors.inputShape
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 46.dp)
                                        .clip(inputShape)
                                        .background(colors.canvas)
                                        .border(1.dp, colors.hairlineStrong, inputShape)
                                        .padding(horizontal = 12.dp, vertical = 12.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (nameDraft.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.core_memory_preferred_name_placeholder),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = colors.textSubtle
                                        )
                                    }
                                    BasicTextField(
                                        value = nameDraft,
                                        onValueChange = { if (it.length <= 64) nameDraft = it },
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            color = colors.textPrimary
                                        ),
                                        cursorBrush = SolidColor(colors.accent),
                                        keyboardOptions = KeyboardOptions(
                                            capitalization = KeyboardCapitalization.Words,
                                            imeAction = ImeAction.Done
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onDone = {
                                                if (isNameDirty) {
                                                    haptics.navTick()
                                                    onSavePreferredName(nameDraft)
                                                }
                                            }
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("core_memory_name_input")
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.core_memory_preferred_name_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textMuted,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (isNameDirty) {
                                        Spacer(modifier = Modifier.width(12.dp))
                                        PrimaryPillButton(
                                            text = stringResource(R.string.core_memory_save_name_cta),
                                            onClick = {
                                                haptics.navTick()
                                                onSavePreferredName(nameDraft)
                                            },
                                            minHeight = 38.dp,
                                            testTag = "core_memory_name_save_button"
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 03 / SAVED MEMORIES
                item(key = "memory_items_section") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            MemorySectionHeader(
                                index = "03",
                                title = stringResource(
                                    R.string.core_memory_section_items_count,
                                    memoryProfile.memories.size,
                                    UserMemoryStore.MAX_MEMORIES
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            if (hasAnythingToClear) {
                                TextButton(
                                    onClick = { showClearAllDialog = true },
                                    modifier = Modifier.testTag("core_memory_clear_all_button")
                                ) {
                                    Text(
                                        text = stringResource(R.string.core_memory_clear_all_cta),
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.Medium
                                        ),
                                        color = colors.error
                                    )
                                }
                            }
                        }

                        if (memoryProfile.memories.isEmpty()) {
                            MemoryCard {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 20.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.core_memory_empty_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = stringResource(R.string.core_memory_empty_subtitle),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textMuted
                                    )
                                }
                            }
                        } else {
                            MemoryCard {
                                memoryProfile.memories.forEachIndexed { idx, item ->
                                    MemoryFactRow(
                                        item = item,
                                        onDelete = {
                                            haptics.navTick()
                                            onDeleteMemory(item.id)
                                        }
                                    )
                                    if (idx < memoryProfile.memories.lastIndex) {
                                        HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = {
                Text(
                    text = stringResource(R.string.core_memory_clear_dialog_title),
                    style = MaterialTheme.typography.titleMedium
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.core_memory_clear_dialog_body),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearAllDialog = false
                        haptics.navTick()
                        onClearAll()
                    },
                    modifier = Modifier.testTag("core_memory_clear_confirm_button")
                ) {
                    Text(
                        text = stringResource(R.string.core_memory_clear_all_cta),
                        color = colors.error
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearAllDialog = false },
                    modifier = Modifier.testTag("core_memory_clear_cancel_button")
                ) {
                    Text(
                        text = stringResource(R.string.core_editing_message_cancel),
                        color = colors.textSecondary
                    )
                }
            }
        )
    }
}

@Composable
private fun MemorySectionHeader(
    index: String,
    title: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = index,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp
            ),
            color = colors.redDot
        )
        Text(
            text = "/",
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp
            ),
            color = colors.textDim
        )
        Text(
            text = title.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                letterSpacing = 0.8.sp
            ),
            color = colors.textMuted
        )
    }
}

@Composable
private fun MemoryCard(
    content: @Composable () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.cardShape
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
    ) {
        content()
    }
}

@Composable
private fun MemoryFactRow(
    item: UserMemoryItem,
    onDelete: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val chipShape = colors.chipShape
    val categoryLabel = remember(item.category) {
        UserMemoryStore.categoryDisplayLabel(item.category)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)
            .testTag("core_memory_item_${item.id}"),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(chipShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, chipShape)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = categoryLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp
                    ),
                    color = colors.textMuted
                )
            }
            Text(
                text = item.fact,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 14.5.sp,
                    lineHeight = 21.sp
                ),
                color = colors.textPrimary
            )
        }
        IconButton(
            onClick = onDelete,
            modifier = Modifier
                .size(48.dp)
                .testTag("core_memory_delete_${item.id}")
        ) {
            Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = stringResource(R.string.core_memory_delete_item_cd),
                tint = colors.textMuted,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}
