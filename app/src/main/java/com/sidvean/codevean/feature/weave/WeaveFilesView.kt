package com.sidvean.codevean.feature.weave

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.workspace.PracticalStarterTemplate
import com.sidvean.codevean.core.data.workspace.WorkspaceFileManager
import com.sidvean.codevean.core.data.workspace.WorkspaceFileNode
import com.sidvean.codevean.core.data.workspace.openInSystemFiles
import java.io.File
import com.sidvean.codevean.core.designsystem.CodeveanFieldCard
import com.sidvean.codevean.core.designsystem.CodeveanSectionLabel
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.LocalFloatingDockBottomPadding
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.core.designsystem.chipShape

/**
 * Screen 03 — Weave Files Explorer matching Figma Carbon + Red Dot spec.
 * Supports real folder expand/collapse, search filter, New file, New folder, Rename, and Delete.
 */
@Composable
fun WeaveFilesView(
    uiState: WeaveUiState,
    onBackToEditor: () -> Unit,
    onToggleSearch: (Boolean) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onOpenFile: (String) -> Unit,
    onToggleFolder: (String) -> Unit,
    onNewFileClick: () -> Unit,
    onNewFolderClick: () -> Unit,
    onRenameClick: (String) -> Unit,
    onDeleteClick: (String) -> Unit,
    onDialogInputChanged: (String) -> Unit,
    onDismissDialog: () -> Unit,
    onSubmitDialog: () -> Unit,
    onCreateFromTemplate: (PracticalStarterTemplate) -> Unit = {},
    onShowInFilesClick: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    isBackEnabled: Boolean = true
) {
    BackHandler(enabled = isBackEnabled, onBack = onBackToEditor)

    val colors = LocalCodeveanColors.current
    val context = LocalContext.current
    val project = uiState.activeProject ?: return
    val showNodeInFiles: (String) -> Unit = { relativePath ->
        if (onShowInFilesClick != null) {
            onShowInFilesClick(relativePath)
        } else {
            val target = File(project.workspacePath, relativePath)
            openInSystemFiles(
                context = context,
                targetFile = target,
                workspacesRoot = WorkspaceFileManager(context).workspacesRoot
            )
        }
    }

    val visibleNodes = remember(
        uiState.fileTree,
        uiState.collapsedFolders,
        uiState.filesSearchQuery
    ) {
        val query = uiState.filesSearchQuery.trim()
        if (query.isNotEmpty()) {
            uiState.fileTree.filter { it.name.contains(query, ignoreCase = true) || it.relativePath.contains(query, ignoreCase = true) }
        } else {
            uiState.fileTree.filter { node ->
                uiState.collapsedFolders.none { collapsed ->
                    node.relativePath.startsWith("$collapsed/")
                }
            }
        }
    }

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
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(6.dp))

            // Top bar: Back + WEAVE / PROJECT + Files + Search
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBackToEditor,
                    modifier = Modifier.testTag("files_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = stringResource(R.string.weave_back_to_editor_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(24.dp)
                    )
                }

                if (uiState.isFilesSearchActive) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.surface)
                            .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BasicTextField(
                            value = uiState.filesSearchQuery,
                            onValueChange = onSearchQueryChanged,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                            cursorBrush = SolidColor(colors.textPrimary),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("files_search_input"),
                            decorationBox = { inner ->
                                Box {
                                    if (uiState.filesSearchQuery.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.weave_files_search_placeholder),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = colors.textMuted
                                        )
                                    }
                                    inner()
                                }
                            }
                        )
                        IconButton(
                            onClick = { onToggleSearch(false) }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.projects_clear_search_cd),
                                tint = colors.textMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                } else {
                    Column(modifier = Modifier.weight(1f)) {
                        CodeveanSectionLabel(text = stringResource(R.string.weave_files_overline))
                        Text(
                            text = stringResource(R.string.weave_files_title),
                            style = MaterialTheme.typography.displayLarge.copy(fontSize = 30.sp),
                            color = colors.textPrimary
                        )
                    }
                    IconButton(
                        onClick = { onToggleSearch(true) },
                        modifier = Modifier.testTag("files_search_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = stringResource(R.string.weave_files_search_cd),
                            tint = colors.textPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = "${project.name} · ${project.branch}",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted,
                modifier = Modifier.padding(start = 4.dp)
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Action CTA pills: + New file (Primary white) | + New folder (Secondary dark)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                PrimaryPillButton(
                    text = stringResource(R.string.weave_new_file),
                    onClick = onNewFileClick,
                    leadingIcon = Icons.Rounded.Add,
                    minHeight = 46.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "files_new_file_button"
                )
                SecondaryPillButton(
                    text = stringResource(R.string.weave_new_folder),
                    onClick = onNewFolderClick,
                    leadingIcon = Icons.Rounded.Add,
                    minHeight = 46.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "files_new_folder_button"
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CodeveanSectionLabel(text = project.name)
                Text(
                    text = "${uiState.fileTree.count { !it.isDirectory }} files",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("files_tree_list"),
                contentPadding = PaddingValues(bottom = LocalFloatingDockBottomPadding.current + 16.dp)
            ) {
                items(
                    items = visibleNodes,
                    key = { it.relativePath }
                ) { node ->
                    val isActive = node.relativePath == uiState.activeTabPath
                    val isCollapsed = node.relativePath in uiState.collapsedFolders
                    val isDirty = uiState.openTabs.any { it.relativePath == node.relativePath && it.isDirty }

                    FileTreeRow(
                        node = node,
                        isActive = isActive,
                        isCollapsed = isCollapsed,
                        isDirty = isDirty,
                        onClick = {
                            if (node.isDirectory) {
                                onToggleFolder(node.relativePath)
                            } else {
                                onOpenFile(node.relativePath)
                            }
                        },
                        onShowInFiles = { showNodeInFiles(node.relativePath) },
                        onRename = { onRenameClick(node.relativePath) },
                        onDelete = { onDeleteClick(node.relativePath) }
                    )
                }
            }
        }
    }

    // File CRUD dialogs
    when (val dialog = uiState.filesDialog) {
        FilesDialogState.None -> Unit

        is FilesDialogState.NewFile -> {
            FileInputDialog(
                title = stringResource(R.string.weave_dialog_new_file_title),
                fieldLabel = "RELATIVE PATH",
                placeholder = "Notes.kt or main.c",
                value = dialog.input,
                error = dialog.error,
                confirmLabel = stringResource(R.string.weave_dialog_create),
                onValueChange = onDialogInputChanged,
                onDismiss = onDismissDialog,
                onConfirm = onSubmitDialog,
                starterTemplatesContent = {
                    Spacer(modifier = Modifier.height(14.dp))
                    CodeveanSectionLabel(
                        text = stringResource(R.string.weave_new_from_template).uppercase()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PracticalStarterTemplate.entries.forEach { starter ->
                            Box(
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clip(colors.chipShape)
                                    .background(colors.surfaceElevated)
                                    .border(1.dp, colors.hairline, colors.chipShape)
                                    .clickable(role = Role.Button) {
                                        onCreateFromTemplate(starter)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                    .testTag("files_template_chip_${starter.id}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.Start) {
                                    Text(
                                        text = starter.label,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = colors.textPrimary,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = starter.primaryFileName,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = RobotoMonoFontFamily,
                                            fontSize = 10.sp
                                        ),
                                        color = colors.textMuted,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            )
        }

        is FilesDialogState.NewFolder -> {
            FileInputDialog(
                title = stringResource(R.string.weave_dialog_new_folder_title),
                fieldLabel = "FOLDER PATH",
                placeholder = "components",
                value = dialog.input,
                error = dialog.error,
                confirmLabel = stringResource(R.string.weave_dialog_create),
                onValueChange = onDialogInputChanged,
                onDismiss = onDismissDialog,
                onConfirm = onSubmitDialog
            )
        }

        is FilesDialogState.RenameEntry -> {
            FileInputDialog(
                title = stringResource(R.string.weave_dialog_rename_title),
                fieldLabel = "NEW NAME",
                placeholder = dialog.input,
                value = dialog.input,
                error = dialog.error,
                confirmLabel = stringResource(R.string.weave_dialog_rename),
                onValueChange = onDialogInputChanged,
                onDismiss = onDismissDialog,
                onConfirm = onSubmitDialog
            )
        }

        is FilesDialogState.ConfirmDelete -> {
            AlertDialog(
                onDismissRequest = onDismissDialog,
                containerColor = colors.surface,
                titleContentColor = colors.textPrimary,
                textContentColor = colors.textMuted,
                shape = RoundedCornerShape(14.dp),
                title = {
                    Text(
                        text = stringResource(R.string.weave_dialog_delete_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                text = {
                    Text(
                        text = stringResource(R.string.weave_dialog_delete_body, dialog.displayName),
                        style = MaterialTheme.typography.bodyMedium
                    )
                },
                dismissButton = {
                    TextButton(onClick = onDismissDialog) {
                        Text(
                            text = stringResource(R.string.workspace_delete_cancel),
                            color = colors.textSecondary
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = onSubmitDialog) {
                        Text(
                            text = stringResource(R.string.workspace_delete_confirm),
                            color = colors.error,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileTreeRow(
    node: WorkspaceFileNode,
    isActive: Boolean,
    isCollapsed: Boolean,
    isDirty: Boolean,
    onClick: () -> Unit,
    onShowInFiles: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (isActive) colors.surface else colors.canvas)
            .combinedClickable(
                onClick = onClick,
                onLongClick = { menuExpanded = true }
            )
            .padding(
                start = (8 + node.depth * 18).dp,
                end = 4.dp,
                top = 6.dp,
                bottom = 6.dp
            )
            .testTag("file_tree_row_${node.relativePath}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (node.isDirectory) {
            Icon(
                imageVector = Icons.Outlined.Folder,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = if (isCollapsed) {
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight
                } else {
                    Icons.Rounded.KeyboardArrowDown
                },
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
        } else {
            Icon(
                imageVector = Icons.Outlined.Description,
                contentDescription = null,
                tint = if (isActive) colors.textPrimary else colors.textMuted,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
        }

        Text(
            text = node.name,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontFamily = RobotoMonoFontFamily,
                fontSize = 13.5.sp,
                fontWeight = if (isActive) FontWeight.Medium else FontWeight.Normal
            ),
            color = if (isActive) colors.textPrimary else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        if (isDirty) {
            Text(
                text = "M",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = RobotoMonoFontFamily,
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.gitModified,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
        }

        Box {
            IconButton(
                onClick = { menuExpanded = true }
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.workspace_more_actions_cd),
                    tint = colors.textSubtle,
                    modifier = Modifier.size(16.dp)
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                modifier = Modifier.background(colors.surfaceElevated)
            ) {
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.FolderOpen,
                            contentDescription = null,
                            tint = colors.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    text = {
                        Text(
                            text = stringResource(R.string.workspace_action_show_in_files),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onShowInFiles()
                    },
                    modifier = Modifier.testTag("file_tree_show_in_files_${node.relativePath}")
                )
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.DriveFileRenameOutline,
                            contentDescription = null,
                            tint = colors.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    text = {
                        Text(
                            text = stringResource(R.string.weave_dialog_rename),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textPrimary
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onRename()
                    }
                )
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
                            text = stringResource(R.string.workspace_action_delete),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.error
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    }
                )
            }
        }
    }
}

@Composable
private fun FileInputDialog(
    title: String,
    fieldLabel: String,
    placeholder: String,
    value: String,
    error: String?,
    confirmLabel: String,
    onValueChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    starterTemplatesContent: (@Composable () -> Unit)? = null
) {
    val colors = LocalCodeveanColors.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        titleContentColor = colors.textPrimary,
        shape = RoundedCornerShape(16.dp),
        title = {
            Text(text = title, style = MaterialTheme.typography.titleLarge)
        },
        text = {
            Column {
                CodeveanFieldCard(
                    label = fieldLabel,
                    value = value,
                    onValueChange = onValueChange,
                    placeholder = placeholder,
                    monospaceValue = true,
                    testTag = "files_dialog_input"
                )
                if (error != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.error
                    )
                }
                starterTemplatesContent?.invoke()
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.workspace_delete_cancel),
                    color = colors.textSecondary
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.testTag("files_dialog_confirm")
            ) {
                Text(
                    text = confirmLabel,
                    color = colors.textPrimary,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    )
}
