package com.sidvean.codevean.feature.core.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.preferences.CorePermissionMode
import com.sidvean.codevean.core.data.preferences.CodeveanCloudQuota
import com.sidvean.codevean.core.data.preferences.SettingsRepository
import com.sidvean.codevean.core.data.remote.AiEffortLevel
import com.sidvean.codevean.core.data.remote.AiProvider
import com.sidvean.codevean.core.data.remote.CopilotUsageReport
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.codeveanQuickSpring
import com.sidvean.codevean.core.designsystem.pillShape
import com.sidvean.codevean.feature.core.ComposerContextChip
import com.sidvean.codevean.feature.core.NO_LIGATURES_FEATURE_SETTINGS
import com.sidvean.codevean.feature.core.shouldShowMakePromptPill
import com.sidvean.codevean.feature.tools.formatCopilotResetDate
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

@Composable
internal fun EditingMessageBanner(
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val shape = if (colors.isPaperTheme) RoundedCornerShape(6.dp) else RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairline, shape)
            .padding(horizontal = 12.dp, vertical = 7.dp)
            .testTag("core_editing_message_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RedDotIndicator(size = 6.dp)
            Text(
                text = stringResource(R.string.core_editing_message_banner),
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary
            )
        }
        Text(
            text = stringResource(R.string.core_editing_message_cancel),
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = colors.textPrimary,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Button, onClick = onCancel)
                .padding(horizontal = 6.dp, vertical = 2.dp)
                .testTag("core_editing_message_cancel_button")
        )
    }
}

internal data class ActiveQuotaDisplay(
    val providerTitle: String,
    val planBadge: String?,
    val usedFraction: Float,
    val percentUsed: Int,
    val detailLine: String,
    val resetLabel: String?,
    val isUnlimited: Boolean,
    val canRefresh: Boolean
)

internal fun resolveActiveQuotaDisplay(
    selectedProvider: AiProvider?,
    copilotUsage: CopilotUsageReport?,
    cloudQuota: CodeveanCloudQuota?
): ActiveQuotaDisplay? = when (selectedProvider) {
    AiProvider.GITHUB_COPILOT -> {
        val report = copilotUsage ?: return null
        val snapshot = report.premiumInteractions ?: report.chat ?: return null
        val planBadge = report.plan.trim()
            .takeIf { it.isNotEmpty() }
            ?.replace('_', ' ')
            ?.uppercase(Locale.US)
        val resetLabel = formatCopilotResetDate(report.resetDate)?.let { "Resets $it" }
        if (snapshot.unlimited) {
            ActiveQuotaDisplay(
                providerTitle = "GitHub Copilot",
                planBadge = planBadge,
                usedFraction = 0f,
                percentUsed = 0,
                detailLine = "Unlimited quota",
                resetLabel = resetLabel,
                isUnlimited = true,
                canRefresh = true
            )
        } else {
            val remainingFrac = snapshot.remainingFraction.coerceIn(0f, 1f)
            val usedFrac = (1f - remainingFrac).coerceIn(0f, 1f)
            val pctUsed = (usedFrac * 100f).toInt().coerceIn(0, 100)
            val detail = if (snapshot.entitlement > 0) {
                "${snapshot.remaining} / ${snapshot.entitlement} left"
            } else {
                "${snapshot.remaining} left"
            }
            ActiveQuotaDisplay(
                providerTitle = "GitHub Copilot",
                planBadge = planBadge,
                usedFraction = usedFrac,
                percentUsed = pctUsed,
                detailLine = detail,
                resetLabel = resetLabel,
                isUnlimited = false,
                canRefresh = true
            )
        }
    }
    AiProvider.CODEVEAN_CLOUD -> {
        val quota = cloudQuota ?: return null
        val usedFrac = quota.effectiveUsageFraction.coerceIn(0f, 1f)
        val pctUsed = (usedFrac * 100f).toInt().coerceIn(0, 100)
        val detail = "${quota.remainingRequests}/${quota.requestLimit} req · " +
            "${formatCompactQuotaCount(quota.remainingTokens)} tok left"
        val resetLabel = SettingsRepository.formatQuotaResetCountdown(quota.resetAtEpochMs)
            .replaceFirstChar { it.uppercase() }
        ActiveQuotaDisplay(
            providerTitle = "Codevean Cloud",
            planBadge = null,
            usedFraction = usedFrac,
            percentUsed = pctUsed,
            detailLine = detail,
            resetLabel = resetLabel,
            isUnlimited = false,
            canRefresh = false
        )
    }
    else -> null
}

private fun formatCompactQuotaCount(count: Int): String = when {
    count >= 100_000 -> "${count / 1000}k"
    count >= 1_000 -> {
        if (count % 1000 == 0) "${count / 1000}k" else String.format(Locale.US, "%.1fk", count / 1000f)
    }
    else -> count.toString()
}

private val QUOTA_AMBER_CUE = Color(0xFFE5A00D)

/**
 * Two-row floating rounded composer card (24dp radius in Carbon OLED, 8dp in Paper):
 * - Top row: auto-growing 16.sp input field (up to 6 lines).
 * - Bottom row: + attach button, scrollable @context chips, live quota micro-pill,
 *   and Send/Stop morph button pinned on the right.
 */
@Composable
fun CoreComposerBar(
    inputFlow: StateFlow<String>,
    selectedChips: Set<ComposerContextChip>,
    showExtraChips: Boolean,
    isStreaming: Boolean,
    onInputChanged: (String) -> Unit,
    onToggleExtraChips: () -> Unit,
    onToggleContextChip: (ComposerContextChip) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    hasAttachments: Boolean = false,
    effortLevel: AiEffortLevel = AiEffortLevel.STANDARD,
    onSelectEffortLevel: ((AiEffortLevel) -> Unit)? = null,
    selectedProvider: AiProvider? = null,
    copilotUsage: CopilotUsageReport? = null,
    cloudQuota: CodeveanCloudQuota? = null,
    isRefreshingQuota: Boolean = false,
    onRefreshQuota: () -> Unit = {},
    permissionMode: CorePermissionMode = CorePermissionMode.DEFAULT,
    isGeneratingMilestoneSpec: Boolean = false,
    onMakePrompt: () -> Unit = {}
) {
    val input by inputFlow.collectAsStateWithLifecycle()
    val colors = LocalCodeveanColors.current
    val haptics = LocalHapticFeedback.current
    val shape = if (colors.isPaperTheme) RoundedCornerShape(8.dp) else RoundedCornerShape(24.dp)
    val actionBtnShape = if (colors.isPaperTheme) RoundedCornerShape(6.dp) else CircleShape
    val activeChips = if (showExtraChips) {
        ComposerContextChip.entries
    } else {
        ComposerContextChip.entries.filter { it in selectedChips }
    }
    val quotaDisplay = remember(selectedProvider, copilotUsage, cloudQuota) {
        resolveActiveQuotaDisplay(
            selectedProvider = selectedProvider,
            copilotUsage = copilotUsage,
            cloudQuota = cloudQuota
        )
    }

    val composerBorderColor by animateColorAsState(
        targetValue = if (permissionMode == CorePermissionMode.LEARN) {
            colors.codeBlue.copy(alpha = 0.45f)
        } else {
            colors.hairline
        },
        animationSpec = tween(180),
        label = "core_composer_border_color"
    )
    val placeholderRes = when (permissionMode) {
        CorePermissionMode.LEARN -> R.string.core_composer_placeholder_learn
        CorePermissionMode.PLAN_READ_ONLY -> R.string.core_composer_placeholder_plan
        CorePermissionMode.DEFAULT, CorePermissionMode.AUTO_EDIT -> R.string.core_composer_placeholder
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, composerBorderColor, shape)
            .animateContentSize(animationSpec = codeveanQuickSpring())
    ) {
        // Row 1: Auto-growing 16.sp input field
        BasicTextField(
            value = input,
            onValueChange = onInputChanged,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                fontSize = 16.sp,
                lineHeight = 23.sp,
                color = colors.textPrimary
            ),
            cursorBrush = SolidColor(colors.redDot),
            maxLines = if (compact) 4 else 6,
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    top = if (compact) 11.dp else 14.dp,
                    bottom = if (compact) 6.dp else 8.dp
                )
                .testTag("core_composer_input"),
            decorationBox = { innerField ->
                Box {
                    if (input.isEmpty()) {
                        Text(
                            text = stringResource(placeholderRes),
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 16.sp,
                                lineHeight = 23.sp
                            ),
                            color = colors.textMuted
                        )
                    }
                    innerField()
                }
            }
        )

        // Row 2: Attach (+), scrollable @context chips, and Send/Stop morph button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                IconButton(
                    onClick = onToggleExtraChips,
                    modifier = Modifier.testTag("core_composer_attach_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.core_attach_context_cd),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(21.dp)
                    )
                }
                if (hasAttachments) {
                    RedDotIndicator(
                        size = 6.dp,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 6.dp, end = 6.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!compact) {
                    activeChips.forEach { chip ->
                        val active = chip in selectedChips
                        Text(
                            text = chip.tag,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = if (active) colors.accent else colors.textMuted,
                            modifier = Modifier
                                .clip(colors.chipShape)
                                .background(if (active) colors.accentSoft else colors.canvas)
                                .border(1.dp, if (active) colors.accent.copy(alpha = 0.35f) else colors.hairline, colors.chipShape)
                                .clickable(role = Role.Checkbox) { onToggleContextChip(chip) }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                                .testTag("core_chip_${chip.name.lowercase()}")
                        )
                    }
                }
            }

            val showMakePromptPill = isGeneratingMilestoneSpec || shouldShowMakePromptPill(
                input = input,
                isStreaming = isStreaming,
                isGeneratingSpec = isGeneratingMilestoneSpec,
                permissionMode = permissionMode
            )
            AnimatedVisibility(
                visible = showMakePromptPill,
                enter = fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.9f),
                exit = fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.9f)
            ) {
                Row(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(colors.pillShape)
                        .background(colors.accent.copy(alpha = 0.14f))
                        .border(1.dp, colors.accent.copy(alpha = 0.40f), colors.pillShape)
                        .clickable(
                            enabled = !isGeneratingMilestoneSpec && !isStreaming,
                            role = Role.Button,
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onMakePrompt()
                            }
                        )
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("core_make_prompt_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (isGeneratingMilestoneSpec) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.6.dp,
                            color = colors.accent,
                            trackColor = colors.accent.copy(alpha = 0.22f)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    Text(
                        text = stringResource(
                            if (isGeneratingMilestoneSpec) {
                                R.string.core_make_prompt_generating
                            } else {
                                R.string.core_make_prompt_cta
                            }
                        ),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (quotaDisplay != null) {
                ComposerQuotaMicroPill(
                    quota = quotaDisplay,
                    isRefreshing = isRefreshingQuota,
                    onRefresh = onRefreshQuota
                )
            }

            val canSend = input.isNotBlank() || hasAttachments
            AnimatedContent(
                targetState = isStreaming,
                transitionSpec = {
                    (fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.85f))
                        .togetherWith(fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.85f))
                },
                label = "core_composer_send_stop_morph"
            ) { streamingNow ->
                if (streamingNow) {
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(40.dp)
                            .clip(actionBtnShape)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.redDot, actionBtnShape)
                            .clickable(role = Role.Button) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onStop()
                            }
                            .testTag("core_composer_stop_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = stringResource(R.string.core_stop_streaming_cd),
                            tint = colors.textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(40.dp)
                            .clip(actionBtnShape)
                            .background(if (canSend) colors.primaryButtonBg else colors.surfaceElevated)
                            .clickable(
                                enabled = canSend,
                                role = Role.Button,
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSend()
                                }
                            )
                            .testTag("core_composer_send_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowUpward,
                            contentDescription = stringResource(R.string.core_send_message_cd),
                            tint = if (canSend) colors.primaryButtonContent else colors.textDim,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposerQuotaMicroPill(
    quota: ActiveQuotaDisplay,
    isRefreshing: Boolean,
    onRefresh: () -> Unit
) {
    val colors = LocalCodeveanColors.current
    val haptics = LocalHapticFeedback.current
    var isPopoverExpanded by remember { mutableStateOf(false) }

    val targetCueColor = when {
        quota.usedFraction >= 0.95f -> colors.redDot
        quota.usedFraction >= 0.80f -> QUOTA_AMBER_CUE
        else -> colors.textMuted
    }
    val cueColor by animateColorAsState(
        targetValue = targetCueColor,
        animationSpec = tween(durationMillis = 220),
        label = "core_quota_cue_color"
    )
    val animatedUsed by animateFloatAsState(
        targetValue = quota.usedFraction.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
        label = "core_quota_ring_fraction"
    )
    val pillLabel = if (quota.isUnlimited) "∞" else "${quota.percentUsed}%"
    val trackColor = colors.hairline

    Box(contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .defaultMinSize(minHeight = 40.dp)
                .clip(colors.pillShape)
                .clickable(role = Role.Button) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    isPopoverExpanded = !isPopoverExpanded
                }
                .testTag("core_quota_micro_pill"),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .height(28.dp)
                    .clip(colors.pillShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, colors.pillShape)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Canvas(
                    modifier = Modifier
                        .size(12.dp)
                        .semantics {
                            contentDescription = "${quota.providerTitle} quota $pillLabel"
                        }
                ) {
                    val strokePx = 1.8.dp.toPx()
                    drawCircle(
                        color = trackColor,
                        style = Stroke(width = strokePx)
                    )
                    if (animatedUsed > 0f) {
                        drawArc(
                            color = cueColor,
                            startAngle = -90f,
                            sweepAngle = 360f * animatedUsed,
                            useCenter = false,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                    }
                }
                Text(
                    text = pillLabel,
                    style = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = NO_LIGATURES_FEATURE_SETTINGS
                    ),
                    color = cueColor,
                    maxLines = 1
                )
            }
        }

        DropdownMenu(
            expanded = isPopoverExpanded,
            onDismissRequest = { isPopoverExpanded = false },
            offset = DpOffset(x = 0.dp, y = (-6).dp),
            containerColor = colors.surface,
            shape = if (colors.isPaperTheme) RoundedCornerShape(10.dp) else RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, colors.hairline),
            modifier = Modifier
                .widthIn(min = 252.dp, max = 304.dp)
                .testTag("core_quota_popover")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = quota.providerTitle,
                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 13.sp),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (!quota.planBadge.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .clip(colors.chipShape)
                                    .background(colors.canvas)
                                    .border(1.dp, colors.hairline, colors.chipShape)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = quota.planBadge,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        letterSpacing = 0.4.sp
                                    ),
                                    color = colors.textSecondary,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (quota.isUnlimited) "Unlimited" else "${quota.percentUsed}% used",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = if (quota.usedFraction >= 0.80f) cueColor else colors.textPrimary,
                        maxLines = 1
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(colors.hairline)
                        .testTag("core_quota_popover_bar")
                ) {
                    if (animatedUsed > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(animatedUsed.coerceIn(0.03f, 1f))
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(cueColor)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = quota.detailLine,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp,
                                lineHeight = 14.sp
                            ),
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!quota.resetLabel.isNullOrBlank()) {
                            Text(
                                text = quota.resetLabel,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp
                                ),
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (quota.canRefresh) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Row(
                            modifier = Modifier
                                .defaultMinSize(minHeight = 32.dp)
                                .clip(colors.chipShape)
                                .background(colors.canvas)
                                .border(1.dp, colors.hairline, colors.chipShape)
                                .clickable(
                                    enabled = !isRefreshing,
                                    role = Role.Button,
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onRefresh()
                                    }
                                )
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                                .testTag("core_quota_refresh_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            if (isRefreshing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    strokeWidth = 1.5.dp,
                                    color = colors.textSecondary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            Text(
                                text = "Refresh",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = InterFontFamily,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    letterSpacing = 0.sp
                                ),
                                color = colors.textSecondary,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}
