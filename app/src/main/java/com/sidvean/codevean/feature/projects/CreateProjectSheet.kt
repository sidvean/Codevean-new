package com.sidvean.codevean.feature.projects

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.CodeveanFieldCard
import com.sidvean.codevean.core.designsystem.CodeveanSectionLabel
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.SheetTwoTabSwitcher
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.sheetTopShape

/**
 * Screen 17 — New local project modal bottom sheet.
 * Writes real starter files to app-scoped external storage and inserts into Room.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateProjectSheet(
    state: ProjectsSheetState.CreateLocalProject,
    onDismiss: () -> Unit,
    onSwitchToCloneGitHub: () -> Unit,
    onTemplateSelected: (LanguageTemplate) -> Unit,
    onProjectNameChanged: (String) -> Unit,
    onSubmitCreate: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val currentIsCreating by rememberUpdatedState(state.isCreating)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { nextValue ->
            !currentIsCreating || nextValue != SheetValue.Hidden
        }
    )

    ModalBottomSheet(
        onDismissRequest = { if (!state.isCreating) onDismiss() },
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !state.isCreating),
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = colors.sheetTopShape,
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("create_project_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.create_sheet_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { if (!state.isCreating) onDismiss() },
                    enabled = !state.isCreating,
                    modifier = Modifier.testTag("create_sheet_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = if (state.isCreating) colors.textDim else colors.textPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            SheetTwoTabSwitcher(
                firstLabel = stringResource(R.string.sheet_tab_new_local),
                secondLabel = stringResource(R.string.sheet_tab_clone_github),
                selectedIndex = 0,
                onSelect = { index ->
                    if (!state.isCreating && index == 1) onSwitchToCloneGitHub()
                }
            )

            Spacer(modifier = Modifier.height(18.dp))

            CodeveanSectionLabel(text = stringResource(R.string.create_label_template))

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LanguageTemplate.entries.forEach { template ->
                    val selected = template == state.selectedTemplate
                    TemplateOptionChip(
                        label = template.label,
                        selected = selected,
                        onClick = { onTemplateSelected(template) },
                        testTag = "template_chip_${template.name.lowercase()}"
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            val namePlaceholder = when (state.selectedTemplate) {
                LanguageTemplate.KOTLIN_ANDROID -> "e.g. my-android-app"
                LanguageTemplate.PYTHON -> "e.g. data-script"
                LanguageTemplate.C -> "e.g. hello-c"
                LanguageTemplate.CPP -> "e.g. hello-cpp"
                LanguageTemplate.JAVA -> "e.g. hello-java"
                LanguageTemplate.SQL -> "e.g. sql-lab"
                LanguageTemplate.WEB -> "e.g. portfolio-site"
            }
            CodeveanFieldCard(
                label = stringResource(R.string.create_label_project_name),
                value = state.projectName,
                onValueChange = onProjectNameChanged,
                placeholder = namePlaceholder,
                testTag = "create_project_name_input"
            )

            Spacer(modifier = Modifier.height(12.dp))

            CodeveanFieldCard(
                label = stringResource(R.string.create_label_workspace_path),
                value = state.workspacePath,
                onValueChange = {},
                readOnly = true,
                monospaceValue = true,
                trailingIcon = Icons.Outlined.Folder,
                trailingContentDescription = null,
                testTag = "create_workspace_path_input"
            )

            if (state.validationError != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = state.validationError,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = state.selectedTemplate.creationHelperText,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted
            )

            Spacer(modifier = Modifier.height(16.dp))

            PrimaryPillButton(
                text = if (state.isCreating) {
                    stringResource(R.string.create_cta_creating)
                } else {
                    stringResource(R.string.create_cta)
                },
                onClick = onSubmitCreate,
                leadingIcon = if (state.isCreating) null else Icons.Rounded.Add,
                enabled = state.projectName.isNotBlank() && !state.isCreating,
                modifier = Modifier.fillMaxWidth(),
                testTag = "create_project_submit_button"
            )
        }
    }
}

@Composable
private fun TemplateOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.chipShape
    Box(
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .then(
                if (selected) {
                    Modifier
                        .background(colors.surfaceMuted)
                        .border(1.dp, colors.surfaceElevated, shape)
                } else {
                    Modifier
                        .background(Color.Transparent)
                        .border(1.dp, colors.hairline, shape)
                }
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                fontSize = MaterialTheme.typography.bodySmall.fontSize
            ),
            color = if (selected) colors.textPrimary else colors.textMuted
        )
    }
}
