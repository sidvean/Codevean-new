package com.sidvean.codevean.feature.social

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.social.SocialStory
import com.sidvean.codevean.core.data.social.StoryAuthorRing
import com.sidvean.codevean.core.designsystem.CodeveanIcons
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.feature.projects.RemoteAvatarImage
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit

private val ViewerCanvas = Color(0xFF050505)
private val ViewerSurface = Color(0xFF0C0C0C)
private val ViewerBorder = Color(0xFF232323)
private val ViewerRedDot = Color(0xFFFF2A3C)
private const val STORY_DURATION_MS = 8_000L

/**
 * Full-screen 24h Code & Project Story Viewer.
 *
 * Interactions:
 * - Tap left 30% -> previous story / previous ring
 * - Tap right 70% -> next story / next ring
 * - Press & hold -> pause progress timer cleanly
 * - Tappable author header -> opens [PublicProfileScreen]
 * - 1-tap "Open / Clone Repo" CTA when linked repo + allowClone is enabled
 * - Private viewer count shown ONLY on the author's own stories
 * - Report / Delete (own) / Founder Delete (when [isFounderAccount] is true)
 */
@Composable
fun StoryViewerScreen(
    rings: List<StoryAuthorRing>,
    initialRingIndex: Int,
    ownGithubLogin: String?,
    isFounderAccount: Boolean,
    onMarkStoryViewed: (String) -> Unit,
    onOpenAuthorProfile: (String) -> Unit,
    onCloneLinkedRepo: (String) -> Unit,
    onDeleteStory: (storyId: String, isFounderAdminDelete: Boolean) -> Unit,
    onReportStory: (storyId: String, reason: String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = rememberCodeveanHaptics()
    BackHandler(onBack = onClose)

    if (rings.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }

    var ringIndex by remember(initialRingIndex) {
        mutableIntStateOf(initialRingIndex.coerceIn(0, rings.lastIndex))
    }
    val currentRing = rings.getOrNull(ringIndex) ?: run {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    var storyIndex by remember(ringIndex) {
        mutableIntStateOf(
            currentRing.stories.indexOfFirst { !it.hasViewed }.takeIf { it >= 0 } ?: 0
        )
    }
    val safeStoryIndex = storyIndex.coerceIn(0, (currentRing.stories.size - 1).coerceAtLeast(0))
    val currentStory = currentRing.stories.getOrNull(safeStoryIndex) ?: run {
        LaunchedEffect(Unit) { onClose() }
        return
    }

    var isPaused by remember { mutableStateOf(false) }
    var progress by remember(currentStory.id) { mutableFloatStateOf(0f) }
    var menuExpanded by remember { mutableStateOf(false) }
    var showReportDialog by remember { mutableStateOf(false) }
    var reportReason by remember { mutableStateOf("") }

    val isOwnStory = currentRing.isOwnRing ||
        (!ownGithubLogin.isNullOrBlank() && currentStory.authorLogin.equals(ownGithubLogin, ignoreCase = true))

    fun goNext() {
        if (safeStoryIndex < currentRing.stories.lastIndex) {
            storyIndex = safeStoryIndex + 1
        } else if (ringIndex < rings.lastIndex) {
            ringIndex += 1
        } else {
            onClose()
        }
    }

    fun goPrevious() {
        if (safeStoryIndex > 0) {
            storyIndex = safeStoryIndex - 1
        } else if (ringIndex > 0) {
            ringIndex -= 1
        } else {
            progress = 0f
        }
    }

    LaunchedEffect(currentStory.id) {
        onMarkStoryViewed(currentStory.id)
    }

    LaunchedEffect(currentStory.id, isPaused, menuExpanded, showReportDialog) {
        val tickMs = 50L
        while (progress < 1f) {
            delay(tickMs)
            if (!isPaused && !menuExpanded && !showReportDialog) {
                progress = (progress + tickMs.toFloat() / STORY_DURATION_MS).coerceAtMost(1f)
            }
        }
        if (progress >= 1f) {
            goNext()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ViewerCanvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .pointerInput(currentStory.id, ringIndex, safeStoryIndex) {
                detectTapGestures(
                    onPress = {
                        isPaused = true
                        tryAwaitRelease()
                        isPaused = false
                    },
                    onTap = { offset ->
                        if (offset.x < size.width * 0.30f) {
                            goPrevious()
                        } else {
                            goNext()
                        }
                    }
                )
            }
            .testTag("story_viewer_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Segmented top progress bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                currentRing.stories.forEachIndexed { idx, _ ->
                    val barFill = when {
                        idx < safeStoryIndex -> 1f
                        idx == safeStoryIndex -> progress
                        else -> 0f
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(2.5.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.22f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(barFill)
                                .background(if (idx == safeStoryIndex) ViewerRedDot else Color.White)
                        )
                    }
                }
            }

            // Author header (tappable -> PublicProfileScreen) + overflow + close
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) {
                            haptics.navTick()
                            onOpenAuthorProfile(currentStory.normalizedAuthorHandle)
                        }
                        .padding(vertical = 4.dp, horizontal = 2.dp)
                        .testTag("story_viewer_author_header"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    RemoteAvatarImage(
                        avatarUrl = currentStory.authorAvatarUrl,
                        customAvatarPath = null,
                        avatarCacheVersion = 0L,
                        fallbackLabel = currentStory.authorDisplayName.ifBlank { currentStory.normalizedAuthorHandle },
                        forceCircular = true,
                        contentDescription = currentStory.normalizedAuthorHandle,
                        modifier = Modifier
                            .size(36.dp)
                            .border(1.dp, ViewerBorder, CircleShape)
                    )
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "@${currentStory.normalizedAuthorHandle}",
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = Color(0xFFF4F4F4),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (currentStory.authorIsFounder) {
                                Icon(
                                    imageVector = CodeveanIcons.CoreHex,
                                    contentDescription = null,
                                    tint = ViewerRedDot,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                            Text(
                                text = formatStoryAge(currentStory.createdAtEpochMs),
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp
                                ),
                                color = Color(0xFF8A8A8A)
                            )
                        }
                        if (currentStory.authorLogin.isNotBlank()) {
                            Text(
                                text = "github.com/${currentStory.authorLogin}",
                                style = TextStyle(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 10.5.sp
                                ),
                                color = Color(0xFF767676),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.testTag("story_viewer_more_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = stringResource(R.string.workspace_more_actions_cd),
                            tint = Color(0xFFD0D0D0)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        modifier = Modifier.background(Color(0xFF141414))
                    ) {
                        if (isOwnStory) {
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = null,
                                        tint = ViewerRedDot,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = stringResource(R.string.social_story_delete),
                                        color = ViewerRedDot
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onDeleteStory(currentStory.id, false)
                                },
                                modifier = Modifier.testTag("story_viewer_delete_own")
                            )
                        } else {
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Outlined.Flag,
                                        contentDescription = null,
                                        tint = Color(0xFFF4F4F4),
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                text = {
                                    Text(
                                        text = stringResource(R.string.social_menu_report),
                                        color = Color(0xFFF4F4F4)
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    reportReason = ""
                                    showReportDialog = true
                                },
                                modifier = Modifier.testTag("story_viewer_report")
                            )
                            if (isFounderAccount) {
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = null,
                                            tint = ViewerRedDot,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    text = {
                                        Text(
                                            text = stringResource(R.string.social_story_founder_delete),
                                            color = ViewerRedDot
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onDeleteStory(currentStory.id, true)
                                    },
                                    modifier = Modifier.testTag("story_viewer_founder_delete")
                                )
                            }
                        }
                    }
                }

                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("story_viewer_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = Color(0xFFD0D0D0)
                    )
                }
            }

            // Syntax-highlighted code card
            val highlightedCode = remember(currentStory.id, currentStory.code) {
                highlightStoryCode(currentStory.code)
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(ViewerSurface)
                    .border(1.dp, ViewerBorder, RoundedCornerShape(18.dp))
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(ViewerRedDot.copy(alpha = 0.14f))
                            .border(1.dp, ViewerRedDot.copy(alpha = 0.4f), CircleShape)
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = currentStory.language.ifBlank { "CODE" }.uppercase(),
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.8.sp
                            ),
                            color = ViewerRedDot
                        )
                    }
                    if (!currentStory.repoSlug.isNullOrBlank()) {
                        Text(
                            text = currentStory.repoSlug,
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp
                            ),
                            color = Color(0xFF9A9A9A),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState())
                ) {
                    Text(
                        text = highlightedCode,
                        style = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 20.sp
                        ),
                        modifier = Modifier.testTag("story_viewer_code_block")
                    )
                }
            }

            // Caption + bottom metadata / CTA
            if (currentStory.caption.isNotBlank()) {
                Text(
                    text = currentStory.caption,
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    ),
                    color = Color(0xFFEAEAEA),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .padding(horizontal = 4.dp)
                        .testTag("story_viewer_caption")
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (isOwnStory) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.testTag("story_viewer_own_view_count")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Visibility,
                            contentDescription = null,
                            tint = Color(0xFF9E9E9E),
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "${currentStory.viewCount} views",
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 12.sp
                            ),
                            color = Color(0xFF9E9E9E)
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }

                val linkedSlug = currentStory.repoSlug?.takeIf { it.isNotBlank() && currentStory.allowClone }
                if (linkedSlug != null) {
                    Button(
                        onClick = {
                            haptics.navTick()
                            onCloneLinkedRepo(linkedSlug)
                        },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ViewerRedDot,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .testTag("story_viewer_clone_repo_cta")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.social_story_open_clone_repo),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }

    if (showReportDialog) {
        AlertDialog(
            onDismissRequest = { showReportDialog = false },
            containerColor = Color(0xFF121212),
            titleContentColor = Color(0xFFF4F4F4),
            textContentColor = Color(0xFFBDBDBD),
            shape = RoundedCornerShape(18.dp),
            title = {
                Text(
                    text = stringResource(R.string.social_report_dialog_title),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                OutlinedTextField(
                    value = reportReason,
                    onValueChange = { reportReason = it.take(240) },
                    label = { Text(stringResource(R.string.social_report_reason_label)) },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            dismissButton = {
                TextButton(onClick = { showReportDialog = false }) {
                    Text(stringResource(R.string.account_sign_out_cancel), color = Color(0xFF9E9E9E))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showReportDialog = false
                        onReportStory(currentStory.id, reportReason.ifBlank { "Inappropriate code or spam" })
                    }
                ) {
                    Text(
                        text = stringResource(R.string.social_menu_report),
                        color = ViewerRedDot,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        )
    }
}

private fun formatStoryAge(createdAtMs: Long): String {
    if (createdAtMs <= 0L) return "now"
    val diff = (System.currentTimeMillis() - createdAtMs).coerceAtLeast(0L)
    val mins = TimeUnit.MILLISECONDS.toMinutes(diff)
    val hours = TimeUnit.MILLISECONDS.toHours(diff)
    return when {
        mins < 1L -> "now"
        mins < 60L -> "${mins}m"
        else -> "${hours}h"
    }
}

private val KEYWORD_REGEX = Regex(
    "\\b(fun|val|var|class|object|interface|return|if|else|when|for|while|import|package|suspend|" +
        "def|async|await|from|as|with|try|except|finally|yield|lambda|None|True|False|" +
        "int|void|char|float|double|struct|typedef|const|static|include|define|sizeof|" +
        "function|let|export|default|new|this|null|true|false)\\b"
)
private val STRING_REGEX = Regex("\"([^\"\\\\]|\\\\.)*\"|'([^'\\\\]|\\\\.)*'")
private val COMMENT_REGEX = Regex("(//.*$|#.*$)", RegexOption.MULTILINE)
private val NUMBER_REGEX = Regex("\\b\\d+(?:\\.\\d+)?\\b")

private fun highlightStoryCode(code: String): AnnotatedString = buildAnnotatedString {
    append(code)
    addStyle(SpanStyle(color = Color(0xFFE6E6E6)), 0, code.length)

    NUMBER_REGEX.findAll(code).forEach { m ->
        addStyle(SpanStyle(color = Color(0xFFF6C177)), m.range.first, m.range.last + 1)
    }
    KEYWORD_REGEX.findAll(code).forEach { m ->
        addStyle(SpanStyle(color = Color(0xFFFF5C6C), fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
    }
    STRING_REGEX.findAll(code).forEach { m ->
        addStyle(SpanStyle(color = Color(0xFF9CCFD8)), m.range.first, m.range.last + 1)
    }
    COMMENT_REGEX.findAll(code).forEach { m ->
        addStyle(SpanStyle(color = Color(0xFF6E6E6E)), m.range.first, m.range.last + 1)
    }
}
