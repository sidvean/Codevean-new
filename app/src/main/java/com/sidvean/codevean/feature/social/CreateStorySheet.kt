package com.sidvean.codevean.feature.social

import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.social.STORY_AUDIENCE_FOLLOWERS
import com.sidvean.codevean.core.data.social.STORY_AUDIENCE_MUTUALS
import com.sidvean.codevean.core.data.social.SecretGuardResult
import com.sidvean.codevean.core.data.social.StoryCaptionGuard
import com.sidvean.codevean.core.data.social.StorySecretGuard
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.NewsreaderFontFamily
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.core.designsystem.sheetTopShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// Exportable Ray.so code card preview surface pairs (user toggles Carbon vs Paper card artifact)
private val CarbonCardSurface = Color(0xFF0E0E10)
private val CarbonCardBorder = Color(0xFF25252A)
private val CarbonCardText = Color(0xFFEAEAEF)
private val PaperCardSurface = Color(0xFFFAF8F4)
private val PaperCardBorder = Color(0xFFD9D3C7)
private val PaperCardText = Color(0xFF1A1918)

enum class CreateStoryMode {
    PHOTO,
    CODE_CARD
}

/**
 * Full-screen edge-to-edge Canvas Story Composer (Instagram/Telegram minimalism meets Ray.so).
 *
 * - Minimal 3-item top bar: Close (`X`), compact Link Repo pill (with popover + Allow Clone), Red Dot Post pill.
 * - Photo Mode: zero-permission Android Photo Picker (up to 20 MB -> crisp 1920px <2 MB WebP) rendered edge-to-edge.
 * - Code Mode: live syntax-highlighted Ray.so-style Code Card with Carbon/Paper toggle, language picker,
 *   "From Workspace" snippet picker sheet, and "Save / Share PNG" exporter via FileProvider.
 * - Floating translucent bottom caption pill above the keyboard (`imePadding()`) and compact 2-item switcher.
 * - Enforces mandatory client-side [StorySecretGuard] and [StoryCaptionGuard] before submission.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateStorySheet(
    localSnippets: List<LocalSnippetCandidate>,
    availableRepoSlugs: List<String>,
    isSubmitting: Boolean,
    serverError: String?,
    onClearError: () -> Unit,
    onSubmitStory: (code: String, language: String, caption: String, repoSlug: String?, allowClone: Boolean, audience: String) -> Unit,
    onSubmitPhotoStory: (imageFile: File, caption: String, repoSlug: String?, allowClone: Boolean, audience: String) -> Unit,
    onDismiss: () -> Unit,
    initialCode: String? = null,
    initialLanguage: String? = null,
    initialRepoSlug: String? = null,
    initialMode: CreateStoryMode? = null
) {
    val appColors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val resolvedInitialMode = remember(initialMode, initialCode) {
        initialMode ?: if (!initialCode.isNullOrBlank()) CreateStoryMode.CODE_CARD else CreateStoryMode.PHOTO
    }
    var storyMode by rememberSaveable(resolvedInitialMode) { mutableStateOf(resolvedInitialMode) }
    var codeText by rememberSaveable(initialCode) { mutableStateOf(initialCode.orEmpty().take(4_000)) }
    var selectedLanguage by rememberSaveable(initialLanguage) {
        mutableStateOf(
            initialLanguage?.takeIf { it in StoryCodeCardExporter.SUPPORTED_LANGUAGES } ?: "Python"
        )
    }
    var caption by rememberSaveable { mutableStateOf("") }
    var isCaptionFocused by remember { mutableStateOf(false) }
    var selectedRepoSlug by rememberSaveable(initialRepoSlug) {
        mutableStateOf(initialRepoSlug?.takeIf { it.isNotBlank() })
    }
    var allowClone by rememberSaveable(initialRepoSlug) {
        mutableStateOf(!initialRepoSlug.isNullOrBlank())
    }
    var selectedAudience by rememberSaveable { mutableStateOf(STORY_AUDIENCE_FOLLOWERS) }
    var isPaperCodeCard by rememberSaveable { mutableStateOf(appColors.isPaperTheme) }

    // Sub-sheets / menus
    var showRepoSheet by remember { mutableStateOf(false) }
    var showWorkspaceSheet by remember { mutableStateOf(false) }
    var showLanguageMenu by remember { mutableStateOf(false) }
    var isExportingCardPng by remember { mutableStateOf(false) }

    // Photo Story state
    var selectedSourceUri by remember { mutableStateOf<Uri?>(null) }
    var preparedPhoto by remember { mutableStateOf<PreparedStoryPhoto?>(null) }
    var previewBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var isProcessingPhoto by remember { mutableStateOf(false) }
    var photoPrepError by remember { mutableStateOf<String?>(null) }
    var pendingUploadFile by remember { mutableStateOf<File?>(null) }

    // Clean up any temp WebP file if dismissed without an active upload owning it
    DisposableEffect(Unit) {
        onDispose {
            val tempFile = preparedPhoto?.file
            if (tempFile != null && tempFile != pendingUploadFile) {
                StoryPhotoProcessor.deleteTempUploadFile(tempFile)
            }
        }
    }

    // Decode preview off the main thread whenever a new compressed photo is ready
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

    // Strictly gate Photo mode Post on preparedPhoto != null (never allow posting an unprocessed/errored URI)
    val canPost = when (storyMode) {
        CreateStoryMode.CODE_CARD -> !isSubmitting && codeText.isNotBlank() && guardWarning == null
        CreateStoryMode.PHOTO -> !isSubmitting &&
            !isProcessingPhoto &&
            preparedPhoto != null &&
            photoPrepError == null &&
            guardWarning == null
    }

    val mergedRepoSlugs = remember(availableRepoSlugs, initialRepoSlug) {
        buildList {
            if (!initialRepoSlug.isNullOrBlank()) add(initialRepoSlug)
            addAll(availableRepoSlugs)
        }.distinct()
    }

    val isPhotoPreviewActive = storyMode == CreateStoryMode.PHOTO && previewBitmap != null && preparedPhoto != null
    val chromeSurface = if (isPhotoPreviewActive) Color.Black.copy(alpha = 0.68f) else appColors.surface
    val chromeBorder = if (isPhotoPreviewActive) Color.White.copy(alpha = 0.22f) else appColors.hairlineStrong
    val chromePrimaryInk = if (isPhotoPreviewActive) Color.White else appColors.textPrimary
    val chromeSecondaryInk = if (isPhotoPreviewActive) Color.White.copy(alpha = 0.78f) else appColors.textMuted
    val chromeAccent = if (isPhotoPreviewActive) Color(0xFFFF6B76) else appColors.accent

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            color = if (isPhotoPreviewActive) Color.Black else appColors.canvas,
            contentColor = chromePrimaryInk,
            modifier = Modifier
                .fillMaxSize()
                .testTag("create_story_sheet")
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(if (isPhotoPreviewActive) Color.Black else appColors.canvas)
            ) {
                // Full-bleed Photo layer behind translucent chrome when Photo mode has a preview
                if (isPhotoPreviewActive) {
                    Image(
                        bitmap = previewBitmap!!,
                        contentDescription = stringResource(R.string.social_photo_preview_cd),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("create_story_photo_preview")
                    )

                    // Subtle top & bottom gradient scrims for crisp chrome contrast over photo media
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .align(Alignment.TopCenter)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Black.copy(alpha = 0.78f),
                                        Color.Black.copy(alpha = 0.28f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp)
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
                        .imePadding()
                ) {
                    // 1. Minimal 3-item Top Bar: Close | Link Repo pill | Post pill
                    ComposerTopBar(
                        selectedRepoSlug = selectedRepoSlug,
                        allowClone = allowClone,
                        canPost = canPost,
                        isSubmitting = isSubmitting,
                        isPhotoOverlay = isPhotoPreviewActive,
                        onClose = onDismiss,
                        onOpenRepoPicker = {
                            haptics.navTick()
                            showRepoSheet = true
                        },
                        onPost = {
                            haptics.navTick()
                            when (storyMode) {
                                CreateStoryMode.CODE_CARD -> {
                                    onSubmitStory(
                                        codeText,
                                        selectedLanguage,
                                        caption,
                                        selectedRepoSlug,
                                        if (selectedRepoSlug != null) allowClone else false,
                                        selectedAudience
                                    )
                                }
                                CreateStoryMode.PHOTO -> {
                                    val existingFile = preparedPhoto?.file?.takeIf { it.isFile && it.length() > 0L }
                                    if (existingFile != null) {
                                        pendingUploadFile = existingFile
                                        onSubmitPhotoStory(
                                            existingFile,
                                            caption,
                                            selectedRepoSlug,
                                            if (selectedRepoSlug != null) allowClone else false,
                                            selectedAudience
                                        )
                                    } else {
                                        val sourceUri = selectedSourceUri ?: return@ComposerTopBar
                                        coroutineScope.launch {
                                            isProcessingPhoto = true
                                            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                StoryPhotoProcessor.preparePhotoStoryFile(context, sourceUri)
                                            }
                                            isProcessingPhoto = false
                                            result.onSuccess { fresh ->
                                                preparedPhoto = fresh
                                                pendingUploadFile = fresh.file
                                                onSubmitPhotoStory(
                                                    fresh.file,
                                                    caption,
                                                    selectedRepoSlug,
                                                    if (selectedRepoSlug != null) allowClone else false,
                                                    selectedAudience
                                                )
                                            }.onFailure { err ->
                                                photoPrepError = err.message ?: StoryPhotoProcessor.ERROR_IMAGE_UNREADABLE
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    )

                    // 2. Center Live Canvas (Photo Mode OR Ray.so-style Code Card Mode)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        if (storyMode == CreateStoryMode.PHOTO) {
                            PhotoCanvasOverlay(
                                hasPreview = previewBitmap != null && preparedPhoto != null,
                                preparedPhoto = preparedPhoto,
                                isProcessing = isProcessingPhoto,
                                onPickPhoto = {
                                    haptics.navTick()
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                }
                            )
                        } else {
                            CodeCardCanvas(
                                codeText = codeText,
                                onCodeChange = {
                                    onClearError()
                                    codeText = it.take(4_000)
                                },
                                selectedLanguage = selectedLanguage,
                                onSelectLanguage = { lang ->
                                    haptics.navTick()
                                    selectedLanguage = lang
                                    showLanguageMenu = false
                                },
                                showLanguageMenu = showLanguageMenu,
                                onToggleLanguageMenu = { showLanguageMenu = it },
                                isPaperCard = isPaperCodeCard,
                                onTogglePaperCard = {
                                    haptics.navTick()
                                    isPaperCodeCard = !isPaperCodeCard
                                },
                                hasWorkspaceSnippets = localSnippets.isNotEmpty(),
                                onOpenWorkspacePicker = {
                                    haptics.navTick()
                                    showWorkspaceSheet = true
                                },
                                isExportingPng = isExportingCardPng,
                                onExportSharePng = {
                                    if (codeText.isBlank() || isExportingCardPng) return@CodeCardCanvas
                                    haptics.navTick()
                                    coroutineScope.launch {
                                        isExportingCardPng = true
                                        val exportResult = StoryCodeCardExporter.exportCodeCardPng(
                                            context = context,
                                            code = codeText,
                                            language = selectedLanguage,
                                            repoSlug = selectedRepoSlug,
                                            isPaperCard = isPaperCodeCard
                                        )
                                        isExportingCardPng = false
                                        exportResult.onSuccess { pngFile ->
                                            StoryCodeCardExporter.shareCodeCardPng(context, pngFile)
                                                .onFailure {
                                                    Toast.makeText(
                                                        context,
                                                        "Unable to share code card.",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                        }.onFailure {
                                            Toast.makeText(
                                                context,
                                                "Unable to render code card PNG.",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                },
                                hasGuardWarning = guardWarning != null
                            )
                        }
                    }

                    // 3. Bottom Floating Overlay: optional warning + Caption Pill + 2-item Photo/Code Switcher
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        val inlineWarning = photoPrepError ?: guardWarning ?: serverError?.takeIf { it.isNotBlank() }
                        if (inlineWarning != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(appColors.innerCardShape)
                                    .background(appColors.accentSoft)
                                    .border(1.dp, appColors.error.copy(alpha = 0.65f), appColors.innerCardShape)
                                    .padding(horizontal = 12.dp, vertical = 9.dp)
                                    .testTag(
                                        if (photoPrepError != null || guardWarning != null) {
                                            "create_story_secret_warning"
                                        } else {
                                            "create_story_server_error"
                                        }
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = appColors.error,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = inlineWarning,
                                    style = TextStyle(
                                        fontFamily = InterFontFamily,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium
                                    ),
                                    color = appColors.textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // Floating caption pill
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(appColors.pillShape)
                                .background(chromeSurface)
                                .border(
                                    width = 1.dp,
                                    color = when {
                                        guardWarning != null && storyMode == CreateStoryMode.PHOTO -> appColors.error
                                        isCaptionFocused -> chromePrimaryInk.copy(alpha = 0.45f)
                                        else -> chromeBorder
                                    },
                                    shape = appColors.pillShape
                                )
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                if (caption.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.social_photo_caption_placeholder),
                                        style = TextStyle(
                                            fontFamily = InterFontFamily,
                                            fontSize = 14.sp
                                        ),
                                        color = chromeSecondaryInk
                                    )
                                }
                                BasicTextField(
                                    value = caption,
                                    onValueChange = {
                                        onClearError()
                                        caption = it.replace("\n", " ").take(captionMaxLen)
                                    },
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        fontFamily = InterFontFamily,
                                        fontSize = 14.sp,
                                        color = chromePrimaryInk
                                    ),
                                    cursorBrush = SolidColor(chromeAccent),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .onFocusChanged { isCaptionFocused = it.isFocused }
                                        .testTag("create_story_caption_input")
                                )
                            }
                            if (isCaptionFocused) {
                                Text(
                                    text = "${caption.length}/$captionMaxLen",
                                    style = TextStyle(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 10.5.sp
                                    ),
                                    color = chromeSecondaryInk
                                )
                            }
                        }

                        // 2-option segmented audience selector: "Followers" (default) | "Mutuals Only"
                        Row(
                            modifier = Modifier
                                .clip(appColors.pillShape)
                                .background(chromeSurface)
                                .border(1.dp, chromeBorder, appColors.pillShape)
                                .padding(3.dp)
                                .testTag("create_story_audience_selector"),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ComposerAudiencePill(
                                label = stringResource(R.string.social_story_audience_followers),
                                selected = selectedAudience == STORY_AUDIENCE_FOLLOWERS,
                                showAccentDot = false,
                                isPhotoOverlay = isPhotoPreviewActive,
                                onClick = {
                                    if (selectedAudience != STORY_AUDIENCE_FOLLOWERS) {
                                        haptics.navTick()
                                        selectedAudience = STORY_AUDIENCE_FOLLOWERS
                                    }
                                },
                                modifier = Modifier.testTag("create_story_audience_followers")
                            )
                            ComposerAudiencePill(
                                label = stringResource(R.string.social_story_audience_mutuals),
                                selected = selectedAudience == STORY_AUDIENCE_MUTUALS,
                                showAccentDot = selectedAudience == STORY_AUDIENCE_MUTUALS,
                                isPhotoOverlay = isPhotoPreviewActive,
                                onClick = {
                                    if (selectedAudience != STORY_AUDIENCE_MUTUALS) {
                                        haptics.navTick()
                                        selectedAudience = STORY_AUDIENCE_MUTUALS
                                    }
                                },
                                modifier = Modifier.testTag("create_story_audience_mutuals")
                            )
                        }

                        // Compact 2-item bottom mode switcher: "Photo" | "Code"
                        Row(
                            modifier = Modifier
                                .clip(appColors.pillShape)
                                .background(chromeSurface)
                                .border(1.dp, chromeBorder, appColors.pillShape)
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ComposerModePill(
                                label = stringResource(R.string.social_story_tab_photo),
                                selected = storyMode == CreateStoryMode.PHOTO,
                                isPhotoOverlay = isPhotoPreviewActive,
                                onClick = {
                                    haptics.navTick()
                                    onClearError()
                                    storyMode = CreateStoryMode.PHOTO
                                },
                                modifier = Modifier.testTag("create_story_tab_photo")
                            )
                            ComposerModePill(
                                label = stringResource(R.string.social_story_tab_code),
                                selected = storyMode == CreateStoryMode.CODE_CARD,
                                isPhotoOverlay = isPhotoPreviewActive,
                                onClick = {
                                    haptics.navTick()
                                    onClearError()
                                    storyMode = CreateStoryMode.CODE_CARD
                                },
                                modifier = Modifier.testTag("create_story_tab_code")
                            )
                        }
                    }
                }
            }
        }
    }

    // Link Public Repo bottom sheet (with Allow Clone switch shown only when a repo is selected)
    if (showRepoSheet) {
        LinkRepoPickerSheet(
            availableRepoSlugs = mergedRepoSlugs,
            selectedRepoSlug = selectedRepoSlug,
            allowClone = allowClone,
            onSelectRepo = { slug ->
                haptics.navTick()
                selectedRepoSlug = slug
                if (slug == null) {
                    allowClone = false
                }
            },
            onToggleAllowClone = { enabled ->
                haptics.navTick()
                allowClone = enabled
            },
            onDismiss = { showRepoSheet = false }
        )
    }

    // "From Workspace" snippet picker bottom sheet
    if (showWorkspaceSheet) {
        WorkspaceSnippetPickerSheet(
            localSnippets = localSnippets,
            onPickSnippet = { snippet ->
                haptics.navTick()
                onClearError()
                codeText = snippet.content.take(4_000)
                val ext = snippet.relativePath.substringAfterLast('.', "")
                selectedLanguage = if (snippet.language in StoryCodeCardExporter.SUPPORTED_LANGUAGES) {
                    snippet.language
                } else {
                    StoryCodeCardExporter.detectStoryLanguageFromExtension(ext)
                }
                showWorkspaceSheet = false
            },
            onDismiss = { showWorkspaceSheet = false }
        )
    }
}

@Composable
private fun ComposerTopBar(
    selectedRepoSlug: String?,
    allowClone: Boolean,
    canPost: Boolean,
    isSubmitting: Boolean,
    isPhotoOverlay: Boolean,
    onClose: () -> Unit,
    onOpenRepoPicker: () -> Unit,
    onPost: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val chromeSurface = if (isPhotoOverlay) Color.Black.copy(alpha = 0.68f) else colors.surface
    val chromeBorder = if (isPhotoOverlay) Color.White.copy(alpha = 0.22f) else colors.hairlineStrong
    val chromePrimaryInk = if (isPhotoOverlay) Color.White else colors.textPrimary
    val chromeMutedInk = if (isPhotoOverlay) Color.White.copy(alpha = 0.80f) else colors.textMuted
    val chromeAccent = if (isPhotoOverlay) Color(0xFFFF6B76) else colors.accent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // 1. Left: Close (X)
        IconButton(
            onClick = onClose,
            modifier = Modifier
                .size(48.dp)
                .clip(colors.pillShape)
                .background(chromeSurface)
                .border(1.dp, chromeBorder, colors.pillShape)
                .testTag("create_story_close_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.sheet_close_cd),
                tint = chromePrimaryInk,
                modifier = Modifier.size(20.dp)
            )
        }

        // 2. Center: Compact "Link Repo" pill with 48dp touch wrapper
        val repoLabel = selectedRepoSlug?.substringAfter('/')?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.social_composer_no_repo)
        Box(
            modifier = Modifier
                .padding(horizontal = 8.dp)
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .clip(colors.pillShape)
                .clickable(role = Role.Button, onClick = onOpenRepoPicker)
                .testTag("create_story_repo_pill"),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = 40.dp)
                    .clip(colors.pillShape)
                    .background(chromeSurface)
                    .border(
                        width = 1.dp,
                        color = if (selectedRepoSlug != null) chromeAccent.copy(alpha = 0.65f) else chromeBorder,
                        shape = colors.pillShape
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Link,
                    contentDescription = null,
                    tint = if (selectedRepoSlug != null) chromeAccent else chromeMutedInk,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = repoLabel,
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = if (selectedRepoSlug != null) chromePrimaryInk else chromeMutedInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (selectedRepoSlug != null && allowClone) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(chromeAccent)
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = chromeMutedInk,
                    modifier = Modifier.size(15.dp)
                )
            }
        }

        // 3. Right: Primary Bone / Ink-on-Bone "Post" pill (zero red primary CTAs)
        val postContainer = if (canPost) colors.primaryButtonBg else colors.surfaceElevated
        val postContent = if (canPost) colors.primaryButtonContent else colors.textMuted
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 76.dp, minHeight = 48.dp)
                .clip(colors.pillShape)
                .background(postContainer)
                .border(
                    width = if (canPost) 0.dp else 1.dp,
                    color = if (canPost) Color.Transparent else colors.hairline,
                    shape = colors.pillShape
                )
                .clickable(enabled = canPost, role = Role.Button, onClick = onPost)
                .padding(horizontal = 18.dp, vertical = 10.dp)
                .testTag("create_story_submit_button"),
            contentAlignment = Alignment.Center
        ) {
            if (isSubmitting) {
                CircularProgressIndicator(
                    color = postContent,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp)
                )
            } else {
                Text(
                    text = stringResource(R.string.social_composer_post),
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = postContent
                )
            }
        }
    }
}

@Composable
private fun PhotoCanvasOverlay(
    hasPreview: Boolean,
    preparedPhoto: PreparedStoryPhoto?,
    isProcessing: Boolean,
    onPickPhoto: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    Box(modifier = Modifier.fillMaxSize()) {
        if (!hasPreview) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 28.dp)
                    .fillMaxWidth()
                    .heightIn(min = 240.dp)
                    .clip(colors.cardShape)
                    .background(colors.surface)
                    .border(1.dp, colors.hairlineStrong, colors.cardShape)
                    .clickable(enabled = !isProcessing, role = Role.Button, onClick = onPickPhoto)
                    .padding(28.dp)
                    .testTag("create_story_pick_photo_button"),
                contentAlignment = Alignment.Center
            ) {
                if (isProcessing) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            color = colors.accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = stringResource(R.string.social_photo_compressing),
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 12.sp
                            ),
                            color = colors.textSecondary
                        )
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .background(colors.accent.copy(alpha = 0.14f))
                                .border(1.dp, colors.accent.copy(alpha = 0.45f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AddPhotoAlternate,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Text(
                            text = stringResource(R.string.social_photo_pick_cta),
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = colors.textPrimary
                        )
                        Text(
                            text = stringResource(R.string.social_photo_hint),
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp
                            ),
                            color = colors.textMuted
                        )
                    }
                }
            }
        } else {
            // Subtle size pill top-left + translucent "Change" pill top-right over photo media
            val photoOverlayBg = Color.Black.copy(alpha = 0.72f)
            val photo = preparedPhoto
            if (photo != null) {
                val sizeKb = ((photo.sizeBytes + 512L) / 1024L).coerceAtLeast(1L)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .clip(colors.chipShape)
                        .background(photoOverlayBg)
                        .border(1.dp, Color.White.copy(alpha = 0.18f), colors.chipShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "${sizeKb} KB · WebP",
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 10.5.sp
                        ),
                        color = Color.White
                    )
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(horizontal = 16.dp, vertical = 2.dp)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(colors.pillShape)
                    .clickable(enabled = !isProcessing, role = Role.Button, onClick = onPickPhoto)
                    .testTag("create_story_change_photo_button"),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 40.dp)
                        .clip(colors.pillShape)
                        .background(photoOverlayBg)
                        .border(1.dp, Color.White.copy(alpha = 0.24f), colors.pillShape)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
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
            }

            if (isProcessing) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = colors.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CodeCardCanvas(
    codeText: String,
    onCodeChange: (String) -> Unit,
    selectedLanguage: String,
    onSelectLanguage: (String) -> Unit,
    showLanguageMenu: Boolean,
    onToggleLanguageMenu: (Boolean) -> Unit,
    isPaperCard: Boolean,
    onTogglePaperCard: () -> Unit,
    hasWorkspaceSnippets: Boolean,
    onOpenWorkspacePicker: () -> Unit,
    isExportingPng: Boolean,
    onExportSharePng: () -> Unit,
    hasGuardWarning: Boolean
) {
    val colors = LocalCodeveanColors.current
    val cardBg = if (isPaperCard) PaperCardSurface else CarbonCardSurface
    val cardBorder = when {
        hasGuardWarning -> colors.error.copy(alpha = 0.8f)
        isPaperCard -> PaperCardBorder
        else -> CarbonCardBorder
    }
    val cardAccent = if (isPaperCard) Color(0xFFB02921) else Color(0xFFFF4E42)
    val dotMuted = if (isPaperCard) Color(0xFFC7C1B5) else Color(0xFF4A4A52)
    val placeholderColor = if (isPaperCard) Color(0xFF635B51) else Color(0xFF8C8C96)
    val textColor = if (isPaperCard) PaperCardText else CarbonCardText
    val visualTransformation = remember(isPaperCard) {
        StoryCodeVisualTransformation(isPaperTheme = isPaperCard)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Subtle utility row above the Ray.so Code Card: "From Workspace" + "Save / Share PNG"
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (hasWorkspaceSnippets) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(colors.pillShape)
                        .clickable(role = Role.Button, onClick = onOpenWorkspacePicker)
                        .testTag("create_story_from_workspace_button"),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 38.dp)
                            .clip(colors.pillShape)
                            .background(colors.surface)
                            .border(1.dp, colors.hairlineStrong, colors.pillShape)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FolderOpen,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = stringResource(R.string.social_composer_from_workspace),
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = colors.textPrimary
                        )
                    }
                }
            } else {
                Spacer(modifier = Modifier.width(1.dp))
            }

            // Save / Share PNG button (Ray.so-style)
            val pngEnabled = codeText.isNotBlank() && !isExportingPng
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(colors.pillShape)
                    .clickable(
                        enabled = pngEnabled,
                        role = Role.Button,
                        onClick = onExportSharePng
                    )
                    .testTag("create_story_share_png_button"),
                contentAlignment = Alignment.CenterEnd
            ) {
                Row(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 38.dp)
                        .clip(colors.pillShape)
                        .background(colors.surface)
                        .border(1.dp, colors.hairlineStrong, colors.pillShape)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (isExportingPng) {
                        CircularProgressIndicator(
                            color = colors.accent,
                            strokeWidth = 1.8.dp,
                            modifier = Modifier.size(14.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.IosShare,
                            contentDescription = stringResource(R.string.social_composer_share_png_cd),
                            tint = if (codeText.isNotBlank()) colors.textPrimary else colors.textDim,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Text(
                        text = "PNG",
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = if (codeText.isNotBlank()) colors.textPrimary else colors.textDim
                    )
                }
            }
        }

        // Styled Ray.so-like Code Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(min = 240.dp, max = 460.dp)
                .clip(colors.cardShape)
                .background(cardBg)
                .border(1.dp, cardBorder, colors.cardShape)
        ) {
            // Card chrome header: window dots + theme toggle + language dropdown pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(cardAccent)
                    )
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(dotMuted)
                    )
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(dotMuted)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Carbon / Paper Code Card theme toggle with 48dp touch target
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onTogglePaperCard)
                            .testTag("create_story_card_theme_toggle"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isPaperCard) Color.Black.copy(alpha = 0.06f)
                                    else Color.White.copy(alpha = 0.08f)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isPaperCard) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                                contentDescription = stringResource(R.string.social_composer_card_theme_cd),
                                tint = if (isPaperCard) PaperCardText else Color(0xFFD6D6DC),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    // Compact language selector pill ("Python ▾") with 48dp touch target
                    Box {
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(colors.chipShape)
                                .clickable(role = Role.DropdownList) { onToggleLanguageMenu(true) }
                                .testTag("create_story_language_pill"),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                modifier = Modifier
                                    .clip(colors.chipShape)
                                    .background(cardAccent.copy(alpha = 0.14f))
                                    .border(1.dp, cardAccent.copy(alpha = 0.42f), colors.chipShape)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = selectedLanguage,
                                    style = TextStyle(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = cardAccent
                                )
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = cardAccent,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = showLanguageMenu,
                            onDismissRequest = { onToggleLanguageMenu(false) },
                            modifier = Modifier.background(colors.surfaceElevated)
                        ) {
                            StoryCodeCardExporter.SUPPORTED_LANGUAGES.forEach { lang ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = lang,
                                            style = TextStyle(
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontSize = 12.5.sp,
                                                fontWeight = if (lang == selectedLanguage) {
                                                    FontWeight.SemiBold
                                                } else {
                                                    FontWeight.Normal
                                                }
                                            ),
                                            color = if (lang == selectedLanguage) colors.accent else colors.textPrimary
                                        )
                                    },
                                    trailingIcon = if (lang == selectedLanguage) {
                                        {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = colors.accent,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                    onClick = { onSelectLanguage(lang) },
                                    modifier = Modifier.testTag("create_story_lang_${lang.lowercase()}")
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider(
                thickness = 1.dp,
                color = if (isPaperCard) PaperCardBorder else Color(0xFF1D1D22)
            )

            // Live syntax-highlighted code editor directly inside the card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                if (codeText.isEmpty()) {
                    Text(
                        text = stringResource(R.string.social_create_story_code_placeholder),
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 20.sp
                        ),
                        color = placeholderColor
                    )
                }
                BasicTextField(
                    value = codeText,
                    onValueChange = onCodeChange,
                    textStyle = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        color = textColor
                    ),
                    cursorBrush = SolidColor(cardAccent),
                    visualTransformation = visualTransformation,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minWidth = 280.dp, minHeight = 160.dp)
                        .testTag("create_story_code_input")
                )
            }
        }
    }
}

@Composable
private fun ComposerModePill(
    label: String,
    selected: Boolean,
    isPhotoOverlay: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val selectedBg = if (isPhotoOverlay) Color.White.copy(alpha = 0.22f) else colors.surfaceElevated
    val selectedBorder = if (isPhotoOverlay) Color.White.copy(alpha = 0.28f) else colors.hairlineStrong
    val selectedText = if (isPhotoOverlay) Color.White else colors.textPrimary
    val unselectedText = if (isPhotoOverlay) Color.White.copy(alpha = 0.72f) else colors.textMuted

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 82.dp, minHeight = 48.dp)
            .clip(colors.pillShape)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .defaultMinSize(minWidth = 78.dp, minHeight = 36.dp)
                .clip(colors.pillShape)
                .background(if (selected) selectedBg else Color.Transparent)
                .border(
                    width = if (selected) 1.dp else 0.dp,
                    color = if (selected) selectedBorder else Color.Transparent,
                    shape = colors.pillShape
                )
                .padding(horizontal = 16.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = TextStyle(
                    fontFamily = InterFontFamily,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) selectedText else unselectedText
            )
        }
    }
}

@Composable
private fun ComposerAudiencePill(
    label: String,
    selected: Boolean,
    showAccentDot: Boolean,
    isPhotoOverlay: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val selectedBg = if (isPhotoOverlay) Color.White.copy(alpha = 0.22f) else colors.surfaceElevated
    val selectedBorder = when {
        !selected -> Color.Transparent
        showAccentDot -> if (isPhotoOverlay) Color(0xFFFF6B76).copy(alpha = 0.7f) else colors.accent.copy(alpha = 0.55f)
        isPhotoOverlay -> Color.White.copy(alpha = 0.28f)
        else -> colors.hairlineStrong
    }
    val dotColor = if (isPhotoOverlay) Color(0xFFFF6B76) else colors.accent
    val selectedText = if (isPhotoOverlay) Color.White else colors.textPrimary
    val unselectedText = if (isPhotoOverlay) Color.White.copy(alpha = 0.72f) else colors.textMuted

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(colors.pillShape)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = 36.dp)
                .clip(colors.pillShape)
                .background(if (selected) selectedBg else Color.Transparent)
                .border(
                    width = if (selected) 1.dp else 0.dp,
                    color = selectedBorder,
                    shape = colors.pillShape
                )
                .padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (showAccentDot) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
            Text(
                text = label,
                style = TextStyle(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = if (selected) selectedText else unselectedText,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LinkRepoPickerSheet(
    availableRepoSlugs: List<String>,
    selectedRepoSlug: String?,
    allowClone: Boolean,
    onSelectRepo: (String?) -> Unit,
    onToggleAllowClone: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        shape = colors.sheetTopShape,
        modifier = Modifier.testTag("create_story_repo_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.social_composer_link_repo_title),
                style = TextStyle(
                    fontFamily = NewsreaderFontFamily,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = colors.textPrimary
            )

            // Allow Clone toggle — visible ONLY when a repo is selected
            if (selectedRepoSlug != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .clip(colors.innerCardShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairlineStrong, colors.innerCardShape)
                        .toggleable(
                            value = allowClone,
                            role = Role.Switch,
                            onValueChange = onToggleAllowClone
                        )
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.social_story_allow_clone),
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = colors.textPrimary
                        )
                        Text(
                            text = selectedRepoSlug,
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp
                            ),
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Switch(
                        checked = allowClone,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = colors.canvas,
                            checkedTrackColor = colors.accent,
                            uncheckedThumbColor = colors.textMuted,
                            uncheckedTrackColor = colors.surfaceElevated,
                            uncheckedBorderColor = colors.hairlineStrong
                        ),
                        modifier = Modifier.testTag("create_story_allow_clone_switch")
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item {
                    val isNone = selectedRepoSlug == null
                    RepoPickerRow(
                        title = stringResource(R.string.social_composer_no_repo),
                        subtitle = null,
                        selected = isNone,
                        onClick = {
                            onSelectRepo(null)
                            onDismiss()
                        },
                        modifier = Modifier.testTag("create_story_repo_none")
                    )
                }
                itemsIndexed(availableRepoSlugs.take(24)) { idx, slug ->
                    val isSelected = selectedRepoSlug == slug
                    RepoPickerRow(
                        title = slug.substringAfter('/'),
                        subtitle = slug,
                        selected = isSelected,
                        onClick = { onSelectRepo(slug) },
                        modifier = Modifier.testTag("create_story_repo_item_$idx")
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun RepoPickerRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(colors.innerCardShape)
            .background(if (selected) colors.accent.copy(alpha = 0.14f) else colors.canvas)
            .border(
                BorderStroke(1.dp, if (selected) colors.accent else colors.hairline),
                colors.innerCardShape
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = TextStyle(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp
                    ),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkspaceSnippetPickerSheet(
    localSnippets: List<LocalSnippetCandidate>,
    onPickSnippet: (LocalSnippetCandidate) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        shape = colors.sheetTopShape,
        modifier = Modifier.testTag("create_story_workspace_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.social_composer_workspace_picker_title),
                style = TextStyle(
                    fontFamily = NewsreaderFontFamily,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = colors.textPrimary
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(localSnippets) { idx, snippet ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 52.dp)
                            .clip(colors.innerCardShape)
                            .background(colors.canvas)
                            .border(1.dp, colors.hairline, colors.innerCardShape)
                            .clickable(role = Role.Button) { onPickSnippet(snippet) }
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                            .testTag("create_story_snippet_pick_$idx"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = snippet.relativePath.substringAfterLast('/'),
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${snippet.workspaceName} · ${snippet.relativePath}",
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 10.5.sp
                                ),
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(colors.chipShape)
                                .background(colors.accent.copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = snippet.language,
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = colors.accent
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
