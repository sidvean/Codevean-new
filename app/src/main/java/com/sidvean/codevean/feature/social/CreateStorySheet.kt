package com.sidvean.codevean.feature.social

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.social.SecretGuardResult
import com.sidvean.codevean.core.data.social.StorySecretGuard
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.NewsreaderFontFamily
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics

private val CreateStoryRedDot = Color(0xFFFF2A3C)
private val StoryLanguages = listOf("C", "Python", "Kotlin", "JS/Web", "Git")

/**
 * 24h Code & Project Story creation sheet.
 *
 * Enforces mandatory client-side [StorySecretGuard.inspect] live and before submission so API
 * keys, GitHub tokens, or private keys cannot accidentally leave the device.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateStorySheet(
    localSnippets: List<LocalSnippetCandidate>,
    availableRepoSlugs: List<String>,
    isSubmitting: Boolean,
    serverError: String?,
    onClearError: () -> Unit,
    onSubmitStory: (code: String, language: String, caption: String, repoSlug: String?, allowClone: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetShape = remember(colors.isPaperTheme) {
        if (colors.isPaperTheme) RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)
        else RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
    }

    var codeText by rememberSaveable { mutableStateOf("") }
    var selectedLanguage by rememberSaveable { mutableStateOf("Python") }
    var caption by rememberSaveable { mutableStateOf("") }
    var selectedRepoSlug by rememberSaveable { mutableStateOf<String?>(null) }
    var allowClone by rememberSaveable { mutableStateOf(false) }

    val secretGuardResult = remember(codeText, caption) {
        StorySecretGuard.inspect(codeText, caption)
    }
    val secretWarning = (secretGuardResult as? SecretGuardResult.Blocked)?.warningMessage
    val canPost = !isSubmitting && codeText.isNotBlank() && secretWarning == null

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = sheetShape,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        modifier = Modifier.testTag("create_story_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.social_create_story_title),
                    style = TextStyle(
                        fontFamily = NewsreaderFontFamily,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textPrimary
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, CircleShape)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "24H",
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = colors.textMuted
                    )
                }
            }

            // Pick from local workspace files
            if (localSnippets.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "PICK FROM WORKSPACE",
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.8.sp
                        ),
                        color = colors.textMuted
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        localSnippets.forEachIndexed { idx, snippet ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(colors.canvas)
                                    .border(1.dp, colors.hairlineStrong, RoundedCornerShape(12.dp))
                                    .clickable(role = Role.Button) {
                                        haptics.navTick()
                                        onClearError()
                                        codeText = snippet.content
                                        selectedLanguage = snippet.language
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                                    .testTag("create_story_snippet_pick_$idx"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Code,
                                    contentDescription = null,
                                    tint = CreateStoryRedDot,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "${snippet.workspaceName}/${snippet.relativePath.substringAfterLast('/')}",
                                    style = TextStyle(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 11.sp
                                    ),
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Code snippet editor
            OutlinedTextField(
                value = codeText,
                onValueChange = {
                    onClearError()
                    codeText = it.take(4_000)
                },
                label = { Text(stringResource(R.string.social_create_story_code_label)) },
                placeholder = {
                    Text(
                        text = stringResource(R.string.social_create_story_code_placeholder),
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.sp
                    )
                },
                textStyle = TextStyle(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    color = colors.textPrimary
                ),
                minLines = 5,
                maxLines = 10,
                isError = secretWarning != null,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = if (secretWarning != null) CreateStoryRedDot else colors.hairlineStrong,
                    unfocusedBorderColor = if (secretWarning != null) CreateStoryRedDot else colors.hairline,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    cursorColor = CreateStoryRedDot
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("create_story_code_input")
            )

            // Mandatory secret guard warning banner
            if (secretWarning != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(CreateStoryRedDot.copy(alpha = 0.12f))
                        .border(1.dp, CreateStoryRedDot.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("create_story_secret_warning"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = CreateStoryRedDot,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = secretWarning,
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = CreateStoryRedDot
                    )
                }
            } else if (!serverError.isNullOrBlank()) {
                Text(
                    text = serverError,
                    style = MaterialTheme.typography.bodySmall,
                    color = CreateStoryRedDot,
                    modifier = Modifier.testTag("create_story_server_error")
                )
            }

            // Language selector chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StoryLanguages.forEach { lang ->
                    val selected = selectedLanguage == lang
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (selected) CreateStoryRedDot.copy(alpha = 0.16f) else colors.canvas)
                            .border(
                                width = 1.dp,
                                color = if (selected) CreateStoryRedDot else colors.hairlineStrong,
                                shape = CircleShape
                            )
                            .clickable(role = Role.RadioButton) {
                                haptics.navTick()
                                selectedLanguage = lang
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("create_story_lang_${lang.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = lang,
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = if (selected) CreateStoryRedDot else colors.textSecondary
                        )
                    }
                }
            }

            // Short caption
            OutlinedTextField(
                value = caption,
                onValueChange = {
                    onClearError()
                    caption = it.replace("\n", " ").take(140)
                },
                singleLine = true,
                label = { Text(stringResource(R.string.social_create_story_caption_label)) },
                placeholder = { Text(stringResource(R.string.social_create_story_caption_placeholder)) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.hairlineStrong,
                    unfocusedBorderColor = colors.hairline,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary,
                    cursorColor = CreateStoryRedDot
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("create_story_caption_input")
            )

            // Optional linked public GitHub repo selector
            if (availableRepoSlugs.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "LINK PUBLIC REPO (OPTIONAL)",
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.8.sp
                        ),
                        color = colors.textMuted
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val noneSelected = selectedRepoSlug == null
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (noneSelected) colors.surfaceElevated else colors.canvas)
                                .border(
                                    1.dp,
                                    if (noneSelected) colors.textPrimary else colors.hairline,
                                    CircleShape
                                )
                                .clickable(role = Role.RadioButton) {
                                    selectedRepoSlug = null
                                    allowClone = false
                                }
                                .padding(horizontal = 11.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "None",
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp
                                ),
                                color = colors.textPrimary
                            )
                        }
                        availableRepoSlugs.distinct().take(12).forEach { slug ->
                            val selected = selectedRepoSlug == slug
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (selected) CreateStoryRedDot.copy(alpha = 0.14f) else colors.canvas)
                                    .border(
                                        1.dp,
                                        if (selected) CreateStoryRedDot else colors.hairline,
                                        CircleShape
                                    )
                                    .clickable(role = Role.RadioButton) {
                                        selectedRepoSlug = slug
                                    }
                                    .padding(horizontal = 11.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = slug.substringAfter('/'),
                                    style = TextStyle(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 11.sp
                                    ),
                                    color = if (selected) CreateStoryRedDot else colors.textSecondary
                                )
                            }
                        }
                    }
                }
            }

            // "View Only" vs "Allow Clone" pill toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StoryPermissionPill(
                    label = stringResource(R.string.social_story_view_only),
                    selected = !allowClone,
                    onClick = { allowClone = false },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("create_story_view_only_pill")
                )
                StoryPermissionPill(
                    label = stringResource(R.string.social_story_allow_clone),
                    selected = allowClone,
                    enabled = selectedRepoSlug != null,
                    onClick = { allowClone = true },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("create_story_allow_clone_pill")
                )
            }

            Button(
                onClick = {
                    haptics.navTick()
                    onSubmitStory(codeText, selectedLanguage, caption, selectedRepoSlug, allowClone)
                },
                enabled = canPost,
                shape = colors.pillShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CreateStoryRedDot,
                    contentColor = Color.White,
                    disabledContainerColor = colors.hairlineStrong,
                    disabledContentColor = colors.textMuted
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("create_story_submit_button")
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Text(
                        text = stringResource(R.string.social_create_story_post_cta),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun StoryPermissionPill(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val bg = when {
        !enabled -> colors.canvas.copy(alpha = 0.5f)
        selected -> CreateStoryRedDot.copy(alpha = 0.14f)
        else -> colors.canvas
    }
    val border = when {
        !enabled -> colors.hairline
        selected -> CreateStoryRedDot
        else -> colors.hairlineStrong
    }
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 40.dp)
            .clip(colors.pillShape)
            .background(bg)
            .border(BorderStroke(1.dp, border), colors.pillShape)
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = TextStyle(
                fontFamily = InterFontFamily,
                fontSize = 12.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = when {
                !enabled -> colors.textDim
                selected -> CreateStoryRedDot
                else -> colors.textSecondary
            }
        )
    }
}
