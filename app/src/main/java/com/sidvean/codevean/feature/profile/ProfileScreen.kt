package com.sidvean.codevean.feature.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.auth.AuthMode
import com.sidvean.codevean.core.data.auth.GitHubConnectionHealth
import com.sidvean.codevean.core.data.auth.GitHubTokenSource
import com.sidvean.codevean.core.data.social.SocialProfile
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.NewsreaderFontFamily
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.inputShape
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.core.ui.LegalAgreementCaption
import com.sidvean.codevean.core.ui.LegalInfoSheet
import com.sidvean.codevean.core.ui.LegalTab
import com.sidvean.codevean.feature.projects.AccountConnectionsState
import com.sidvean.codevean.feature.projects.RemoteAvatarImage
import com.sidvean.codevean.feature.projects.invalidateProfileAvatarCache
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Codevean Account & Profile Screen.
 * Lets users customize their local developer identity (photo via zero-permission Android Photo Picker,
 * display name, @handle, 1-line bio, stack chips) while falling back seamlessly to GitHub avatar
 * and identity. GitHub-only auth controls (OAuth, PAT, switch/reconnect, sign out).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(
    accountState: AccountConnectionsState,
    projectsCount: Int,
    onNavigateBack: () -> Unit,
    onSaveCustomAvatarPath: (String) -> Unit,
    onResetCustomAvatarToGitHub: () -> Unit,
    onSaveProfileIdentity: (displayName: String, handle: String, bio: String) -> Unit,
    onToggleProfileLanguage: (String) -> Unit,
    onReportProfileError: (String) -> Unit,
    onContinueWithGitHub: () -> Unit,
    onOpenGitHubPatFallback: () -> Unit,
    onSignOut: (clearManualPat: Boolean) -> Unit,
    onSaveGitAuthorIdentity: (name: String, email: String) -> Unit,
    onOpenByokKeys: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenQrSheet: () -> Unit = {},
    ownSocialProfile: SocialProfile? = null,
    onFollowersClick: () -> Unit = {},
    onFollowingClick: () -> Unit = {},
    serverHandleError: String? = null,
    onClearServerHandleError: () -> Unit = {},
    showSettingsShortcut: Boolean = true,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val haptics = rememberCodeveanHaptics()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val profileCardShape = colors.cardShape

    var isSavingPhoto by remember { mutableStateOf(false) }
    var legalSheetTab by rememberSaveable { mutableStateOf<LegalTab?>(null) }

    // Editable identity form state synced with persisted DataStore overrides
    var draftDisplayName by rememberSaveable { mutableStateOf(accountState.customDisplayName) }
    var draftHandle by rememberSaveable { mutableStateOf(accountState.customHandle) }
    var draftBio by rememberSaveable { mutableStateOf(accountState.profileBio) }

    LaunchedEffect(accountState.customDisplayName) {
        draftDisplayName = accountState.customDisplayName
    }
    LaunchedEffect(accountState.customHandle) {
        draftHandle = accountState.customHandle
    }
    LaunchedEffect(accountState.profileBio) {
        draftBio = accountState.profileBio
    }

    val normalizedDraftHandle = remember(draftHandle) {
        draftHandle.trim().removePrefix("@").replace(Regex("[^A-Za-z0-9._-]"), "")
    }
    val signedInGitHubUsername = accountState.effectiveGitHubUsername
    val isReservedHandleError = remember(normalizedDraftHandle, signedInGitHubUsername) {
        ProfileIdentityPolicy.isReservedHandleBlocked(
            handle = normalizedDraftHandle,
            signedInGitHubUsername = signedInGitHubUsername
        )
    }
    val hasUnsavedIdentityEdits = draftDisplayName.trim() != accountState.customDisplayName.trim() ||
        normalizedDraftHandle != accountState.customHandle.trim().removePrefix("@") ||
        draftBio.trim() != accountState.profileBio.trim()

    // Zero-permission Android Photo Picker (Play Policy compliant)
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        isSavingPhoto = true
        scope.launch {
            val result = ProfileAvatarStorage.savePickedAvatar(context, uri)
            isSavingPhoto = false
            result.onSuccess { savedPath ->
                invalidateProfileAvatarCache(savedPath)
                onSaveCustomAvatarPath(savedPath)
            }.onFailure { err ->
                onReportProfileError(err.message ?: "Unable to save selected photo.")
            }
        }
    }

    val launchPhotoPicker: () -> Unit = {
        if (!isSavingPhoto) {
            haptics.navTick()
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }
    }

    var showSignOutDialog by remember { mutableStateOf(false) }
    var clearPatOnSignOut by remember { mutableStateOf(false) }

    var showGitIdentityDialog by remember { mutableStateOf(false) }
    val signedInMode = accountState.authMode as? AuthMode.SignedIn
    val defaultAuthorName = accountState.gitAuthorName.ifBlank {
        accountState.customDisplayName.ifBlank {
            accountState.fallbackGitHubDisplayName
                ?: accountState.fallbackGitHubHandle?.removePrefix("@")
                ?: ""
        }
    }
    val defaultAuthorEmail = accountState.gitAuthorEmail.ifBlank {
        signedInMode?.email.orEmpty()
    }
    var draftAuthorName by remember { mutableStateOf(defaultAuthorName) }
    var draftAuthorEmail by remember { mutableStateOf(defaultAuthorEmail) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("profile_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
        ) {
            // Top Bar: Back + Newsreader "Profile" + optional App Settings icon
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onNavigateBack,
                    modifier = Modifier.testTag("profile_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.core_back_cd),
                        tint = colors.textPrimary
                    )
                }
                Text(
                    text = stringResource(R.string.profile_screen_title),
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontFamily = NewsreaderFontFamily
                    ),
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        haptics.navTick()
                        onOpenQrSheet()
                    },
                    modifier = Modifier.testTag("profile_qr_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QrCode2,
                        contentDescription = stringResource(R.string.social_qr_open_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                if (showSettingsShortcut) {
                    IconButton(
                        onClick = onOpenAppSettings,
                        modifier = Modifier.testTag("profile_top_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = stringResource(R.string.account_app_settings),
                            tint = colors.textSecondary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }
            HairlineDivider()

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding()
                    .navigationBarsPadding()
                    .testTag("profile_content_list"),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 16.dp,
                    bottom = 32.dp
                ),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 1. Hero Avatar Header
                item(key = "profile_hero_header") {
                    ProfileHeroCard(
                        accountState = accountState,
                        ownSocialProfile = ownSocialProfile,
                        isSavingPhoto = isSavingPhoto,
                        cardShape = profileCardShape,
                        onFollowersClick = {
                            haptics.navTick()
                            onFollowersClick()
                        },
                        onFollowingClick = {
                            haptics.navTick()
                            onFollowingClick()
                        },
                        onChangePhotoClick = launchPhotoPicker,
                        onUseGitHubPhotoClick = {
                            haptics.navTick()
                            invalidateProfileAvatarCache()
                            onResetCustomAvatarToGitHub()
                        }
                    )
                }

                // 2. Activity Snapshot (Compact 3-pill row)
                item(key = "profile_activity_snapshot") {
                    ProfileActivitySnapshotRow(
                        projectsCount = projectsCount,
                        accountState = accountState,
                        cardShape = profileCardShape
                    )
                }

                // 3. Editable Identity Card
                item(key = "profile_identity_card") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProfileSectionEyebrow(
                            index = "01",
                            title = stringResource(R.string.profile_section_identity),
                            trailing = {
                                AnimatedContent(
                                    targetState = hasUnsavedIdentityEdits,
                                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                                    label = "profile_save_cta_transition"
                                ) { dirty ->
                                    if (dirty) {
                                        val reservedErrorText = stringResource(R.string.profile_handle_reserved_error)
                                        val canSaveIdentity = !isReservedHandleError
                                        Box(
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .clip(colors.pillShape)
                                                .background(
                                                    if (canSaveIdentity) colors.primaryButtonBg else colors.surfaceElevated
                                                )
                                                .clickable(
                                                    enabled = canSaveIdentity,
                                                    role = Role.Button
                                                ) {
                                                    haptics.navTick()
                                                    if (isReservedHandleError) {
                                                        onReportProfileError(reservedErrorText)
                                                    } else {
                                                        onSaveProfileIdentity(
                                                            draftDisplayName,
                                                            draftHandle,
                                                            draftBio
                                                        )
                                                    }
                                                }
                                                .padding(horizontal = 16.dp, vertical = 10.dp)
                                                .testTag("profile_save_identity_button"),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = stringResource(R.string.profile_save_cta),
                                                style = TextStyle(
                                                    fontFamily = InterFontFamily,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                ),
                                                color = if (canSaveIdentity) colors.primaryButtonContent else colors.textMuted
                                            )
                                        }
                                    } else {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = null,
                                                tint = colors.textMuted,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                text = stringResource(R.string.profile_saved_badge),
                                                style = TextStyle(
                                                    fontFamily = JetBrainsMonoFontFamily,
                                                    fontSize = 11.sp
                                                ),
                                                color = colors.textMuted
                                            )
                                        }
                                    }
                                }
                            }
                        )

                        ProfileCard(shape = profileCardShape) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                ProfileFieldInput(
                                    label = stringResource(R.string.profile_field_display_name),
                                    value = draftDisplayName,
                                    placeholder = accountState.fallbackGitHubDisplayName
                                        ?: stringResource(R.string.profile_field_display_name_placeholder),
                                    onValueChange = { draftDisplayName = it.take(48) },
                                    isMono = false,
                                    testTag = "profile_display_name_input"
                                )

                                val effectiveHandleError = when {
                                    isReservedHandleError -> stringResource(R.string.profile_handle_reserved_error)
                                    !serverHandleError.isNullOrBlank() -> serverHandleError
                                    else -> null
                                }
                                ProfileFieldInput(
                                    label = stringResource(R.string.profile_field_handle),
                                    value = draftHandle,
                                    placeholder = accountState.fallbackGitHubHandle?.removePrefix("@")
                                        ?: stringResource(R.string.profile_field_handle_placeholder),
                                    onValueChange = { raw ->
                                        onClearServerHandleError()
                                        draftHandle = raw.removePrefix("@")
                                            .replace(Regex("[^A-Za-z0-9._-]"), "")
                                            .take(32)
                                    },
                                    leadingPrefix = "@",
                                    isMono = true,
                                    isError = effectiveHandleError != null,
                                    errorText = effectiveHandleError,
                                    errorTestTag = "profile_handle_reserved_error",
                                    testTag = "profile_handle_input"
                                )

                                ProfileFieldInput(
                                    label = stringResource(R.string.profile_field_bio),
                                    value = draftBio,
                                    placeholder = stringResource(R.string.profile_field_bio_placeholder),
                                    onValueChange = { draftBio = it.replace("\n", " ").take(120) },
                                    isMono = false,
                                    testTag = "profile_bio_input"
                                )

                                // Stack selectable chips
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = stringResource(R.string.profile_field_stack).uppercase(Locale.US),
                                        style = TextStyle(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            letterSpacing = 0.8.sp
                                        ),
                                        color = colors.textMuted
                                    )
                                    FlowRow(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("profile_stack_chips"),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        AccountConnectionsState.PROFILE_STACK_OPTIONS.forEach { lang ->
                                            val isSelected = lang in accountState.profileLanguages
                                            ProfileStackChip(
                                                label = lang,
                                                selected = isSelected,
                                                onClick = {
                                                    haptics.navTick()
                                                    onToggleProfileLanguage(lang)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. GitHub Account Controls (GitHub-only auth, zero Google Sign-In)
                item(key = "profile_github_controls") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProfileSectionEyebrow(
                            index = "02",
                            title = stringResource(R.string.profile_section_github)
                        )

                        if (!accountState.authErrorMessage.isNullOrBlank()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(profileCardShape)
                                    .background(colors.surface)
                                    .border(1.dp, colors.error.copy(alpha = 0.65f), profileCardShape)
                                    .padding(14.dp)
                                    .testTag("profile_auth_error_banner"),
                                verticalAlignment = Alignment.Top
                            ) {
                                RedDotIndicator(
                                    size = 6.dp,
                                    modifier = Modifier.padding(top = 5.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = accountState.authErrorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textPrimary
                                )
                            }
                        }

                        ProfileGitHubAccountCard(
                            accountState = accountState,
                            cardShape = profileCardShape,
                            defaultAuthorName = defaultAuthorName,
                            defaultAuthorEmail = defaultAuthorEmail,
                            onContinueWithGitHub = onContinueWithGitHub,
                            onOpenGitHubPatFallback = onOpenGitHubPatFallback,
                            onEditGitIdentity = {
                                draftAuthorName = defaultAuthorName
                                draftAuthorEmail = defaultAuthorEmail
                                showGitIdentityDialog = true
                            },
                            onDisconnectClick = {
                                clearPatOnSignOut = accountState.gitHubTokenSource == GitHubTokenSource.PAT
                                showSignOutDialog = true
                            },
                            onOpenTerms = { legalSheetTab = LegalTab.TERMS },
                            onOpenPrivacy = { legalSheetTab = LegalTab.PRIVACY }
                        )
                    }
                }

                // 5. Workspace & Keys Quick Links
                item(key = "profile_workspace_links") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProfileSectionEyebrow(
                            index = "03",
                            title = stringResource(R.string.profile_section_workspace)
                        )
                        ProfileCard(shape = profileCardShape) {
                            ProfileLinkRow(
                                icon = CodeveanIcons.CoreHex,
                                iconTint = colors.accent,
                                title = stringResource(R.string.account_byok_title),
                                subtitle = accountState.byokProviderSummary,
                                onClick = onOpenByokKeys,
                                testTag = "profile_byok_keys_row"
                            )
                            if (showSettingsShortcut) {
                                HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))
                                ProfileLinkRow(
                                    icon = Icons.Rounded.Tune,
                                    iconTint = colors.textMuted,
                                    title = stringResource(R.string.account_app_settings),
                                    subtitle = "Theme, editor, cloud runner & updates",
                                    onClick = onOpenAppSettings,
                                    testTag = "profile_app_settings_row"
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSignOutDialog) {
        AlertDialog(
            onDismissRequest = { showSignOutDialog = false },
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            shape = colors.cardShape,
            modifier = Modifier.testTag("profile_sign_out_dialog"),
            title = {
                Text(
                    text = stringResource(R.string.account_sign_out_dialog_title),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(R.string.account_sign_out_dialog_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted
                    )
                    if (accountState.gitHubTokenSource == GitHubTokenSource.PAT) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(colors.innerCardShape)
                                .toggleable(
                                    value = clearPatOnSignOut,
                                    role = Role.Checkbox,
                                    onValueChange = { clearPatOnSignOut = it }
                                )
                                .padding(vertical = 4.dp)
                                .testTag("profile_sign_out_clear_pat_checkbox"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = clearPatOnSignOut,
                                onCheckedChange = null,
                                colors = CheckboxDefaults.colors(
                                    checkedColor = colors.error,
                                    uncheckedColor = colors.textMuted,
                                    checkmarkColor = colors.canvas
                                )
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.account_sign_out_clear_pat),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary
                            )
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showSignOutDialog = false },
                    modifier = Modifier.testTag("profile_sign_out_cancel_button")
                ) {
                    Text(
                        text = stringResource(R.string.account_sign_out_cancel),
                        color = colors.textMuted
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val removePat = clearPatOnSignOut
                        showSignOutDialog = false
                        onSignOut(removePat)
                    },
                    modifier = Modifier.testTag("profile_sign_out_confirm_button")
                ) {
                    Text(
                        text = stringResource(R.string.account_sign_out),
                        color = colors.error,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
    }

    if (showGitIdentityDialog) {
        AlertDialog(
            onDismissRequest = { showGitIdentityDialog = false },
            containerColor = colors.surface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            shape = colors.cardShape,
            modifier = Modifier.testTag("profile_git_identity_dialog"),
            title = {
                Text(
                    text = stringResource(R.string.account_git_identity_dialog_title),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = draftAuthorName,
                        onValueChange = { draftAuthorName = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.account_git_identity_name_label)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_git_identity_name_input")
                    )
                    OutlinedTextField(
                        value = draftAuthorEmail,
                        onValueChange = { draftAuthorEmail = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.account_git_identity_email_label)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("profile_git_identity_email_input")
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showGitIdentityDialog = false }) {
                    Text(
                        text = stringResource(R.string.account_sign_out_cancel),
                        color = colors.textMuted
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSaveGitAuthorIdentity(draftAuthorName, draftAuthorEmail)
                        showGitIdentityDialog = false
                    },
                    modifier = Modifier.testTag("profile_git_identity_save_button")
                ) {
                    Text(
                        text = stringResource(R.string.account_git_identity_save),
                        color = colors.textPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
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
private fun ProfileHeroCard(
    accountState: AccountConnectionsState,
    ownSocialProfile: SocialProfile?,
    isSavingPhoto: Boolean,
    cardShape: RoundedCornerShape,
    onFollowersClick: () -> Unit,
    onFollowingClick: () -> Unit,
    onChangePhotoClick: () -> Unit,
    onUseGitHubPhotoClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    ProfileCard(shape = cardShape) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 84.dp circular avatar with #FF2A3C edit badge
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clickable(
                        enabled = !isSavingPhoto,
                        role = Role.Button,
                        onClick = onChangePhotoClick
                    )
                    .testTag("profile_hero_avatar"),
                contentAlignment = Alignment.Center
            ) {
                RemoteAvatarImage(
                    avatarUrl = accountState.resolvedRemoteAvatarUrl,
                    customAvatarPath = accountState.resolvedCustomAvatarPath,
                    avatarCacheVersion = accountState.customAvatarUpdatedAtMs,
                    fallbackLabel = accountState.resolvedDisplayName,
                    forceCircular = true,
                    contentDescription = stringResource(R.string.profile_avatar_edit_cd),
                    modifier = Modifier
                        .size(84.dp)
                        .border(1.5.dp, colors.hairlineStrong, CircleShape)
                )

                // Accent edit badge
                val badgeContentTint = if (colors.isLightSurface) Color.White else Color(0xFF0A0A0A)
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = (-1).dp, y = (-1).dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(colors.accent)
                        .border(2.dp, colors.surface, CircleShape)
                        .testTag("profile_avatar_edit_badge"),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSavingPhoto) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 1.8.dp,
                            color = badgeContentTint
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = null,
                            tint = badgeContentTint,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = accountState.resolvedDisplayName,
                style = TextStyle(
                    fontFamily = NewsreaderFontFamily,
                    fontSize = 25.sp,
                    lineHeight = 30.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("profile_hero_display_name")
            )

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = accountState.resolvedHandle,
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("profile_hero_handle")
                )
                if (accountState.isFounderAccount) {
                    FounderBadgePill(modifier = Modifier.testTag("profile_founder_badge"))
                }
            }

            if (accountState.isGitHubConnected) {
                val followersCount = ownSocialProfile?.followersCount ?: 0
                val followingCount = ownSocialProfile?.followingCount ?: 0
                val followersStatCd = stringResource(R.string.social_followers_stat_cd)
                val followingStatCd = stringResource(R.string.social_following_stat_cd)
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onFollowersClick)
                            .semantics { contentDescription = "$followersStatCd: $followersCount" }
                            .padding(horizontal = 10.dp, vertical = 12.dp)
                            .testTag("profile_followers_stat"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "$followersCount",
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = colors.textPrimary
                            )
                            Text(
                                text = "followers",
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = colors.textMuted
                            )
                        }
                    }
                    Text(
                        text = "·",
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp
                        ),
                        color = colors.textDim
                    )
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onFollowingClick)
                            .semantics { contentDescription = "$followingStatCd: $followingCount" }
                            .padding(horizontal = 10.dp, vertical = 12.dp)
                            .testTag("profile_following_stat"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "$followingCount",
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = colors.textPrimary
                            )
                            Text(
                                text = "following",
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = colors.textMuted
                            )
                        }
                    }
                }
            }

            if (accountState.profileBio.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = accountState.profileBio,
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    ),
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .testTag("profile_hero_bio")
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onChangePhotoClick,
                    enabled = !isSavingPhoto,
                    shape = colors.pillShape,
                    border = BorderStroke(1.dp, colors.hairlineStrong),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colors.canvas,
                        contentColor = colors.textPrimary
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_change_photo_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CameraAlt,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            if (isSavingPhoto) R.string.profile_saving_photo else R.string.profile_change_photo
                        ),
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }

                if (accountState.hasCustomAvatar) {
                    OutlinedButton(
                        onClick = onUseGitHubPhotoClick,
                        enabled = !isSavingPhoto,
                        shape = colors.pillShape,
                        border = BorderStroke(1.dp, colors.hairline),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color.Transparent,
                            contentColor = colors.textSecondary
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_use_github_photo_button")
                    ) {
                        Text(
                            text = stringResource(R.string.profile_use_github_photo),
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileActivitySnapshotRow(
    projectsCount: Int,
    accountState: AccountConnectionsState,
    cardShape: RoundedCornerShape
) {
    val colors = LocalCodeveanColors.current
    val isConnected = accountState.isGitHubConnected &&
        accountState.gitHubHealth != GitHubConnectionHealth.EXPIRED
    val githubValue = if (isConnected) {
        val handle = accountState.fallbackGitHubHandle
        if (handle != null) {
            stringResource(R.string.profile_snapshot_connected, handle)
        } else {
            stringResource(R.string.profile_snapshot_connected_short)
        }
    } else {
        stringResource(R.string.profile_snapshot_offline)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("profile_activity_snapshot_row"),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SnapshotPillCard(
            label = stringResource(R.string.profile_snapshot_projects),
            value = projectsCount.toString(),
            dotColor = null,
            shape = cardShape,
            modifier = Modifier
                .weight(0.82f)
                .testTag("profile_snapshot_projects_pill")
        )
        SnapshotPillCard(
            label = stringResource(R.string.profile_snapshot_github),
            value = githubValue,
            dotColor = if (isConnected) colors.success else colors.textDim,
            shape = cardShape,
            modifier = Modifier
                .weight(1.36f)
                .testTag("profile_snapshot_github_pill")
        )
        SnapshotPillCard(
            label = stringResource(R.string.profile_snapshot_stack),
            value = accountState.primaryStackLabel,
            dotColor = if (accountState.profileLanguages.isNotEmpty()) colors.redDot else null,
            shape = cardShape,
            modifier = Modifier
                .weight(0.95f)
                .testTag("profile_snapshot_stack_pill")
        )
    }
}

@Composable
private fun SnapshotPillCard(
    label: String,
    value: String,
    dotColor: Color?,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = modifier
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label.uppercase(Locale.US),
            style = TextStyle(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.6.sp
            ),
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (dotColor != null) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(dotColor)
                )
            }
            Text(
                text = value,
                style = TextStyle(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ProfileFieldInput(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    leadingPrefix: String? = null,
    isMono: Boolean = false,
    isError: Boolean = false,
    errorText: String? = null,
    errorTestTag: String? = null,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    val inputFont = if (isMono) JetBrainsMonoFontFamily else InterFontFamily
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label.uppercase(Locale.US),
            style = TextStyle(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.8.sp
            ),
            color = colors.textMuted
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 46.dp)
                .clip(colors.inputShape)
                .background(colors.canvas)
                .border(
                    width = 1.dp,
                    color = if (isError) colors.error else colors.hairlineStrong,
                    shape = colors.inputShape
                )
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leadingPrefix != null) {
                Text(
                    text = leadingPrefix,
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = colors.textMuted
                )
                Spacer(modifier = Modifier.width(2.dp))
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    fontFamily = inputFont,
                    fontSize = 14.sp,
                    color = colors.textPrimary
                ),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier
                    .weight(1f)
                    .testTag(testTag),
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = TextStyle(
                                    fontFamily = inputFont,
                                    fontSize = 14.sp
                                ),
                                color = colors.textDim,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        inner()
                    }
                }
            )
        }
        if (!errorText.isNullOrBlank()) {
            Text(
                text = errorText,
                style = TextStyle(
                    fontFamily = InterFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                ),
                color = colors.error,
                modifier = Modifier
                    .padding(horizontal = 2.dp)
                    .let { if (errorTestTag != null) it.testTag(errorTestTag) else it }
            )
        }
    }
}

@Composable
internal fun FounderBadgePill(
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val badgeFg = if (colors.isLightSurface) Color.White else Color(0xFF0A0A0A)
    Row(
        modifier = modifier
            .clip(colors.pillShape)
            .background(colors.accent)
            .padding(horizontal = 8.dp, vertical = 2.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = CodeveanIcons.CoreHex,
            contentDescription = null,
            tint = badgeFg,
            modifier = Modifier.size(11.dp)
        )
        Text(
            text = stringResource(R.string.profile_founder_badge),
            style = TextStyle(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.4.sp
            ),
            color = badgeFg,
            maxLines = 1
        )
    }
}

@Composable
private fun ProfileStackChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val chipShape = colors.chipShape
    val bgColor = if (selected) colors.accent.copy(alpha = 0.14f) else colors.canvas
    val borderColor = if (selected) colors.accent else colors.hairlineStrong
    val textColor = if (selected) {
        if (colors.isLightSurface) colors.accent else colors.textPrimary
    } else {
        colors.textSecondary
    }

    Row(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(chipShape)
            .background(bgColor)
            .border(1.dp, borderColor, chipShape)
            .clickable(role = Role.Checkbox, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 10.dp)
            .testTag("profile_stack_chip_${label.lowercase(Locale.US).replace("/", "_")}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(colors.redDot)
            )
        }
        Text(
            text = label,
            style = TextStyle(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = textColor
        )
    }
}

@Composable
private fun ProfileGitHubAccountCard(
    accountState: AccountConnectionsState,
    cardShape: RoundedCornerShape,
    defaultAuthorName: String,
    defaultAuthorEmail: String,
    onContinueWithGitHub: () -> Unit,
    onOpenGitHubPatFallback: () -> Unit,
    onEditGitIdentity: () -> Unit,
    onDisconnectClick: () -> Unit,
    onOpenTerms: () -> Unit,
    onOpenPrivacy: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val isExpired = accountState.gitHubHealth == GitHubConnectionHealth.EXPIRED
    val isOffline = accountState.gitHubHealth == GitHubConnectionHealth.OFFLINE
    val isConnected = accountState.isGitHubConnected || accountState.isSignedIn

    val missingScopes = remember(accountState.isGitHubConnected, accountState.gitHubScopes) {
        if (!accountState.isGitHubConnected || accountState.gitHubScopes.isEmpty()) {
            emptyList()
        } else {
            val lower = accountState.gitHubScopes.map { it.lowercase(Locale.US) }.toSet()
            buildList {
                if ("repo" !in lower) add("repo")
                if ("workflow" !in lower) add("workflow")
            }
        }
    }

    val resolvedIdentitySummary = remember(defaultAuthorName, defaultAuthorEmail) {
        when {
            defaultAuthorName.isNotBlank() && defaultAuthorEmail.isNotBlank() ->
                "$defaultAuthorName <$defaultAuthorEmail>"
            defaultAuthorName.isNotBlank() -> defaultAuthorName
            defaultAuthorEmail.isNotBlank() -> defaultAuthorEmail
            else -> ""
        }
    }

    ProfileCard(shape = cardShape) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairlineStrong, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = CodeveanIcons.GitHubMark,
                        contentDescription = null,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (isConnected) {
                                accountState.fallbackGitHubHandle ?: "GitHub"
                            } else {
                                "GitHub"
                            },
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontFamily = if (isConnected && accountState.fallbackGitHubHandle != null) {
                                    JetBrainsMonoFontFamily
                                } else {
                                    InterFontFamily
                                }
                            ),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (isConnected || isExpired) {
                            val badgeLabel = when {
                                isExpired -> stringResource(R.string.account_github_expired_badge)
                                isOffline -> stringResource(R.string.account_github_offline_badge)
                                accountState.gitHubTokenSource == GitHubTokenSource.OAUTH ->
                                    stringResource(R.string.account_github_connected_oauth_badge)
                                accountState.gitHubTokenSource == GitHubTokenSource.PAT ->
                                    stringResource(R.string.account_github_connected_pat_badge)
                                else -> stringResource(R.string.account_github_connected_badge)
                            }
                            val badgeColor = when {
                                isExpired -> colors.error
                                isOffline -> colors.textMuted
                                else -> colors.success
                            }
                            Row(
                                modifier = Modifier
                                    .clip(colors.chipShape)
                                    .background(badgeColor.copy(alpha = 0.14f))
                                    .border(1.dp, badgeColor.copy(alpha = 0.45f), colors.chipShape)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(5.dp)
                                        .clip(CircleShape)
                                        .background(badgeColor)
                                )
                                Text(
                                    text = badgeLabel,
                                    style = TextStyle(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = badgeColor
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = when {
                            isExpired -> stringResource(R.string.account_github_expired_subtitle)
                            isOffline -> stringResource(R.string.account_github_offline_subtitle)
                            isConnected -> stringResource(R.string.account_github_access_title)
                            else -> stringResource(R.string.profile_github_disconnected_hint)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (missingScopes.isNotEmpty() && !isExpired) {
                Text(
                    text = stringResource(
                        R.string.account_github_missing_scopes,
                        missingScopes.joinToString(", ")
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted
                )
            }

            if (!isConnected || isExpired) {
                PrimaryPillButton(
                    text = when {
                        accountState.isAuthBusy -> stringResource(R.string.account_connecting)
                        isExpired -> stringResource(R.string.account_github_reconnect)
                        else -> stringResource(R.string.account_continue_with_github)
                    },
                    onClick = onContinueWithGitHub,
                    leadingIcon = CodeveanIcons.GitHubMark,
                    enabled = !accountState.isAuthBusy,
                    minHeight = 46.dp,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "profile_continue_github_button"
                )
                LegalAgreementCaption(
                    onOpenTerms = onOpenTerms,
                    onOpenPrivacy = onOpenPrivacy,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "profile_legal_agreement_caption"
                )
                OutlinedButton(
                    onClick = onOpenGitHubPatFallback,
                    enabled = !accountState.isAuthBusy,
                    shape = colors.pillShape,
                    border = BorderStroke(1.dp, colors.hairlineStrong),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = colors.canvas,
                        contentColor = colors.textPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("profile_use_pat_button")
                ) {
                    Text(
                        text = stringResource(R.string.profile_github_use_pat),
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenGitHubPatFallback,
                        enabled = !accountState.isAuthBusy,
                        shape = colors.pillShape,
                        border = BorderStroke(1.dp, colors.hairlineStrong),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = colors.canvas,
                            contentColor = colors.textPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_manage_pat_button")
                    ) {
                        Text(
                            text = stringResource(R.string.profile_github_manage_pat),
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = onContinueWithGitHub,
                        enabled = !accountState.isAuthBusy,
                        shape = colors.pillShape,
                        border = BorderStroke(1.dp, colors.hairlineStrong),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = colors.canvas,
                            contentColor = colors.textPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("profile_switch_github_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.profile_github_switch_account),
                            style = TextStyle(
                                fontFamily = InterFontFamily,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

        // Git Commit Identity row
        ProfileLinkRow(
            icon = Icons.Outlined.Badge,
            iconTint = colors.textMuted,
            title = stringResource(R.string.account_git_identity_title),
            subtitle = resolvedIdentitySummary.ifBlank {
                stringResource(R.string.account_git_identity_placeholder)
            },
            onClick = onEditGitIdentity,
            testTag = "profile_git_identity_row"
        )

        if (isConnected) {
            HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .clickable(
                        enabled = !accountState.isAuthBusy,
                        role = Role.Button,
                        onClick = onDisconnectClick
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("profile_disconnect_github_row"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Logout,
                    contentDescription = null,
                    tint = colors.error,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.profile_github_disconnect),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = colors.error
                )
            }
        }
    }
}

@Composable
private fun ProfileLinkRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(19.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textSubtle,
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
private fun ProfileSectionEyebrow(
    index: String,
    title: String,
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = LocalCodeveanColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "$index /",
                style = TextStyle(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.8.sp
                ),
                color = colors.accent
            )
            Text(
                text = title,
                style = TextStyle(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 1.sp
                ),
                color = colors.textMuted
            )
        }
        trailing?.invoke()
    }
}

@Composable
private fun ProfileCard(
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape),
        content = content
    )
}
