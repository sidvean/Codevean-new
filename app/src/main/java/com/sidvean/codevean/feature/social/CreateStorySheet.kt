package com.sidvean.codevean.feature.social

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.SwapHoriz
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import com.sidvean.codevean.core.data.social.StoryCaptionGuard
import com.sidvean.codevean.core.data.social.StorySecretGuard
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.NewsreaderFontFamily
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val CreateStoryRedDot = Color(0xFFFF2A3C)
private val StoryLanguages = listOf("C", "Python", "Kotlin", "JS/Web", "Git")

private enum class CreateStoryMode {
    CODE_CARD,
    PHOTO
}

/**
 * 24h Code Card & Photo Story creation sheet.
 *
 * - Supports a 2-tab mode toggle: "Code Card" | "Photo".
 * - Uses the zero-permission Android Photo Picker ([ActivityResultContracts.PickVisualMedia])
 *   with [StoryPhotoProcessor] for EXIF-correct, <=1440px, <1MB WebP compression.
 * - Enforces mandatory client-side [StorySecretGuard] and [StoryCaptionGuard] live and before
 *   submission so API keys, tokens, or non-github.com URLs cannot leave the device.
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
    onSubmitPhotoStory: (imageFile: File, caption: String, repoSlug: String?, allowClone: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetShape = remember(colors.isPaperTheme) {
        if (colors.isPaperTheme) RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)
        else RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
    }
    val previewShape = remember(colors.isPaperTheme) {
        if (colors.isPaperTheme) RoundedCornerShape(8.dp) else RoundedCornerShape(18.dp)
    }

    var storyMode by rememberSaveable { mutableStateOf(CreateStoryMode.CODE_CARD) }
    var codeText by rememberSaveable { mutableStateOf("") }
    var selectedLanguage by rememberSaveable { mutableStateOf("Python") }
    var caption by rememberSaveable { mutableStateOf("") }
    var selectedRepoSlug by rememberSaveable { mutableStateOf<String?>(null) }
    var allowClone by rememberSaveable { mutableStateOf(false) }

    // Photo Story state
    var selectedSourceUri by remember { mutableStateOf<Uri?>(null) }
    var preparedPhoto by remember { mutableStateOf<PreparedStoryPhoto?>(null) }
    var previewBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var isProcessingPhoto by remember { mutableStateOf(false) }
    var photoPrepError by remember { mutableStateOf<String?>(null) }
    var pendingUploadFile by remember { mutableStateOf<File?>(null) }

    // Clean up any temp WebP file if the sheet is dismissed without an active upload owning it
    DisposableEffect(Unit) {
        onDispose {
            val tempFile = preparedPhoto?.file
            if (tempFile != null && tempFile != pendingUploadFile) {
                StoryPhotoProcessor.deleteTempUploadFile(tempFile)
            }
        }
    }

    // Decode preview thumbnail off the main thread whenever a new compressed photo is ready
    LaunchedEffect(preparedPhoto?.file?.absolutePath) {
        val file = preparedPhoto?.file
        if (file == null || !file.isFile) {
            if (preparedPhoto == null) previewBitmap = null
            return@LaunchedEffect
        }
        val decoded = withContext(Dispatchers.IO) {
            runCatching {
                BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap()
            }.getOrNull()
        }
        if (decoded != null) {
            previewBitmap = decoded
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        onClearError()
        photoPrepError = null
        selectedSourceUri = uri
        coroutineScope.launch {
            isProcessingPhoto = true
            val previousFile = preparedPhoto?.file
            val result = StoryPhotoProcessor.preparePhotoStoryFile(context, uri)
            isProcessingPhoto = false
            result.onSuccess { prepared ->
                if (previousFile != null && previousFile != prepared.file) {
                    StoryPhotoProcessor.deleteTempUploadFile(previousFile)
                }
                preparedPhoto = prepared
                photoPrepError = null
            }.onFailure { err ->
                photoPrepError = err.message ?: StoryPhotoProcessor.ERROR_IMAGE_UNREADABLE
            }
        }
    }

    val guardWarning = remember(storyMode, codeText, caption) {
        when (storyMode) {
            CreateStoryMode.CODE_CARD -> {
                (StorySecretGuard.inspect(codeText, caption) as? SecretGuardResult.Blocked)?.warningMessage
            }
            CreateStoryMode.PHOTO -> {
                (StoryCaptionGuard.inspect(caption) as? SecretGuardResult.Blocked)?.warningMessage
            }
        }
    }

    val captionMaxLen = if (storyMode == CreateStoryMode.PHOTO) {
        StoryCaptionGuard.MAX_PHOTO_CAPTION_LENGTH
    } else {
        140
    }

    val canPost = when (storyMode) {
        CreateStoryMode.CODE_CARD -> !isSubmitting && codeText.isNotBlank() && guardWarning == null
        CreateStoryMode.PHOTO -> !isSubmitting &&
            !isProcessingPhoto &&
            (preparedPhoto != null || selectedSourceUri != null) &&
            photoPrepError == null &&
            guardWarning == null
    }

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

            // 2-tab mode toggle: "Code Card" | "Photo"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(colors.pillShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, colors.pillShape)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                StoryModeTab(
                    label = stringResource(R.string.social_story_tab_code),
                    icon = Icons.Rounded.Code,
                    selected = storyMode == CreateStoryMode.CODE_CARD,
                    onClick = {
                        haptics.navTick()
                        onClearError()
                        storyMode = CreateStoryMode.CODE_CARD
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("create_story_tab_code")
                )
                StoryModeTab(
                    label = stringResource(R.string.social_story_tab_photo),
                    icon = Icons.Rounded.PhotoLibrary,
                    selected = storyMode == CreateStoryMode.PHOTO,
                    onClick = {
                        haptics.navTick()
                        onClearError()
                        storyMode = CreateStoryMode.PHOTO
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("create_story_tab_photo")
                )
            }

            if (storyMode == CreateStoryMode.CODE_CARD) {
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
                    isError = guardWarning != null,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = if (guardWarning != null) CreateStoryRedDot else colors.hairlineStrong,
                        unfocusedBorderColor = if (guardWarning != null) CreateStoryRedDot else colors.hairline,
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary,
                        cursorColor = CreateStoryRedDot
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_story_code_input")
                )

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
            } else {
                // Photo Story picker & rounded preview
                PhotoStoryPickerCard(
                    previewBitmap = previewBitmap,
                    preparedPhoto = preparedPhoto,
                    isProcessing = isProcessingPhoto,
                    previewShape = previewShape,
                    onPickPhoto = {
                        haptics.navTick()
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                )
            }

            // Inline warnings: Photo prep error, Secret/URL guard warning, or Server error
            val inlineWarning = photoPrepError ?: guardWarning
            if (inlineWarning != null) {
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
                        text = inlineWarning,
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

            // Short caption
            OutlinedTextField(
                value = caption,
                onValueChange = {
                    onClearError()
                    caption = it.replace("\n", " ").take(captionMaxLen)
                },
                singleLine = true,
                isError = guardWarning != null && storyMode == CreateStoryMode.PHOTO,
                label = { Text(stringResource(R.string.social_create_story_caption_label)) },
                placeholder = {
                    Text(
                        text = if (storyMode == CreateStoryMode.PHOTO) {
                            stringResource(R.string.social_photo_caption_placeholder)
                        } else {
                            stringResource(R.string.social_create_story_caption_placeholder)
                        }
                    )
                },
                supportingText = if (storyMode == CreateStoryMode.PHOTO) {
                    {
                        Text(
                            text = "${caption.length}/$captionMaxLen",
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.5.sp
                            ),
                            color = colors.textMuted
                        )
                    }
                } else {
                    null
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = if (guardWarning != null && storyMode == CreateStoryMode.PHOTO) {
                        CreateStoryRedDot
                    } else {
                        colors.hairlineStrong
                    },
                    unfocusedBorderColor = if (guardWarning != null && storyMode == CreateStoryMode.PHOTO) {
                        CreateStoryRedDot
                    } else {
                        colors.hairline
                    },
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
                    when (storyMode) {
                        CreateStoryMode.CODE_CARD -> {
                            onSubmitStory(codeText, selectedLanguage, caption, selectedRepoSlug, allowClone)
                        }
                        CreateStoryMode.PHOTO -> {
                            val existingFile = preparedPhoto?.file?.takeIf { it.isFile && it.length() > 0L }
                            if (existingFile != null) {
                                pendingUploadFile = existingFile
                                onSubmitPhotoStory(existingFile, caption, selectedRepoSlug, allowClone)
                            } else {
                                // Re-prepare from source URI if an earlier upload attempt already deleted the temp file
                                val sourceUri = selectedSourceUri ?: return@Button
                                coroutineScope.launch {
                                    isProcessingPhoto = true
                                    val result = StoryPhotoProcessor.preparePhotoStoryFile(context, sourceUri)
                                    isProcessingPhoto = false
                                    result.onSuccess { fresh ->
                                        preparedPhoto = fresh
                                        pendingUploadFile = fresh.file
                                        onSubmitPhotoStory(fresh.file, caption, selectedRepoSlug, allowClone)
                                    }.onFailure { err ->
                                        photoPrepError = err.message ?: StoryPhotoProcessor.ERROR_IMAGE_UNREADABLE
                                    }
                                }
                            }
                        }
                    }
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        if (storyMode == CreateStoryMode.PHOTO) {
                            Text(
                                text = stringResource(R.string.social_photo_uploading),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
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
private fun StoryModeTab(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 42.dp)
            .clip(colors.pillShape)
            .background(if (selected) colors.surfaceElevated else Color.Transparent)
            .border(
                width = if (selected) 1.dp else 0.dp,
                color = if (selected) colors.hairlineStrong else Color.Transparent,
                shape = colors.pillShape
            )
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) CreateStoryRedDot else colors.textMuted,
            modifier = Modifier.size(15.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = TextStyle(
                fontFamily = InterFontFamily,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (selected) colors.textPrimary else colors.textMuted,
            maxLines = 1
        )
    }
}

@Composable
private fun PhotoStoryPickerCard(
    previewBitmap: ImageBitmap?,
    preparedPhoto: PreparedStoryPhoto?,
    isProcessing: Boolean,
    previewShape: RoundedCornerShape,
    onPickPhoto: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val hasPreview = previewBitmap != null && preparedPhoto != null

    if (!hasPreview) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .clip(previewShape)
                .background(colors.canvas)
                .border(1.dp, colors.hairlineStrong, previewShape)
                .clickable(enabled = !isProcessing, role = Role.Button, onClick = onPickPhoto)
                .testTag("create_story_pick_photo_button"),
            contentAlignment = Alignment.Center
        ) {
            if (isProcessing) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        color = CreateStoryRedDot,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(26.dp)
                    )
                    Text(
                        text = stringResource(R.string.social_photo_compressing),
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp
                        ),
                        color = colors.textSecondary
                    )
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 20.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(CreateStoryRedDot.copy(alpha = 0.14f))
                            .border(1.dp, CreateStoryRedDot.copy(alpha = 0.4f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AddPhotoAlternate,
                            contentDescription = null,
                            tint = CreateStoryRedDot,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Text(
                        text = stringResource(R.string.social_photo_pick_cta),
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = colors.textPrimary
                    )
                    Text(
                        text = stringResource(R.string.social_photo_hint),
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp
                        ),
                        color = colors.textMuted
                    )
                }
            }
        }
    } else {
        val ratio = (preparedPhoto.width.toFloat() / preparedPhoto.height.coerceAtLeast(1).toFloat())
            .coerceIn(0.65f, 1.75f)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 180.dp, max = 300.dp)
                .aspectRatio(ratio)
                .clip(previewShape)
                .background(Color(0xFF050505))
                .border(1.dp, colors.hairlineStrong, previewShape)
                .testTag("create_story_photo_preview")
        ) {
            Image(
                bitmap = previewBitmap,
                contentDescription = stringResource(R.string.social_photo_preview_cd),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )

            // Compressed size & dimension badge
            val sizeKb = ((preparedPhoto.sizeBytes + 512L) / 1024L).coerceAtLeast(1L)
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.72f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "${sizeKb} KB · ${preparedPhoto.width}×${preparedPhoto.height} · WebP",
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = Color(0xFFEAEAEA)
                )
            }

            // Change Photo CTA pill
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .defaultMinSize(minHeight = 40.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.78f))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                    .clickable(enabled = !isProcessing, role = Role.Button, onClick = onPickPhoto)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("create_story_change_photo_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.SwapHoriz,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = stringResource(R.string.social_photo_change_cta),
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = Color.White
                )
            }

            if (isProcessing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = CreateStoryRedDot,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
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
