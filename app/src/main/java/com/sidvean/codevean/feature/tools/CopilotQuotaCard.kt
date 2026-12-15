package com.sidvean.codevean.feature.tools

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.remote.CopilotQuotaSnapshot
import com.sidvean.codevean.core.data.remote.CopilotUsageReport
import com.sidvean.codevean.core.designsystem.CodeveanSectionLabel
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.ui.ReportBugButton
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Compact Live Quota & Limits card displayed beneath the connected GitHub Copilot card in AI Brain.
 */
@Composable
fun CopilotLiveQuotaSection(
    usage: CopilotUsageReport?,
    isLoading: Boolean,
    errorMessage: String?,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            CodeveanSectionLabel(
                text = stringResource(R.string.tools_copilot_usage_section_label)
            )
            IconButton(
                onClick = onRefresh,
                enabled = !isLoading,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("ai_brain_copilot_usage_refresh_button")
            ) {
                if (isLoading) {
                    CircularProgressIndicator(
                        color = colors.textPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.tools_copilot_usage_refresh_cd),
                        tint = colors.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(colors.cardShape)
                .background(colors.surface)
                .border(1.dp, colors.hairline, colors.cardShape)
                .padding(16.dp)
                .testTag("ai_brain_copilot_usage_card")
        ) {
            when {
                usage != null -> {
                    // Plan badge + Reset date header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val planLabel = usage.plan.trim()
                            .replace('_', ' ')
                            .uppercase(Locale.US)
                            .ifEmpty { stringResource(R.string.tools_copilot_usage_plan_fallback) }
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(colors.canvas)
                                .border(1.dp, colors.hairline, CircleShape)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                                .testTag("ai_brain_copilot_plan_badge")
                        ) {
                            Text(
                                text = planLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 10.5.sp
                                ),
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        val formattedReset = formatCopilotResetDate(usage.resetDate)
                        if (formattedReset != null) {
                            Text(
                                text = stringResource(R.string.tools_copilot_usage_resets_format, formattedReset),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.sp
                                ),
                                color = colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("ai_brain_copilot_reset_date")
                            )
                        }
                    }

                    // Premium Requests progress bar
                    val premium = usage.premiumInteractions
                    if (premium != null) {
                        Spacer(modifier = Modifier.height(14.dp))
                        CopilotPremiumQuotaRow(snapshot = premium)
                    }

                    // Chat & Completions compact status tiles
                    val chat = usage.chat
                    val completions = usage.completions
                    if (chat != null || completions != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (chat != null) {
                                CopilotBucketTile(
                                    label = stringResource(R.string.tools_copilot_usage_chat_label),
                                    snapshot = chat,
                                    testTag = "ai_brain_copilot_chat_quota",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (completions != null) {
                                CopilotBucketTile(
                                    label = stringResource(R.string.tools_copilot_usage_completions_label),
                                    snapshot = completions,
                                    testTag = "ai_brain_copilot_completions_quota",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    if (!errorMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = colors.error,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.error
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        ReportBugButton(
                            area = "AI Chat",
                            errorDetails = errorMessage,
                            summaryTitle = "Copilot quota error",
                            minHeight = 40.dp,
                            testTag = "copilot_usage_report_bug"
                        )
                    }
                }

                isLoading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            color = colors.textPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = stringResource(R.string.tools_copilot_usage_loading),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted
                        )
                    }
                }

                !errorMessage.isNullOrBlank() -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = colors.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.error
                            )
                        }
                        ReportBugButton(
                            area = "AI Chat",
                            errorDetails = errorMessage,
                            summaryTitle = "Copilot quota error",
                            minHeight = 40.dp,
                            testTag = "copilot_usage_report_bug"
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CopilotPremiumQuotaRow(snapshot: CopilotQuotaSnapshot) {
    val colors = LocalCodeveanColors.current
    val used = snapshot.used
    val usedPct = snapshot.usedPercent.toInt().coerceIn(0, 100)
    val targetFraction = if (snapshot.unlimited) 1f else snapshot.usedFraction
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f),
        label = "copilot_premium_used_fraction"
    )
    val barColor = when {
        snapshot.unlimited -> colors.success
        usedPct >= 85 -> colors.redDot
        usedPct >= 65 -> colors.warning
        else -> colors.textPrimary
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.tools_copilot_usage_premium_label),
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary
            )
            if (snapshot.unlimited) {
                Text(
                    text = stringResource(R.string.tools_copilot_usage_unlimited),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = colors.success,
                    modifier = Modifier.testTag("ai_brain_copilot_premium_summary")
                )
            } else {
                val summary = if (snapshot.entitlement > 0) {
                    stringResource(
                        R.string.tools_copilot_usage_used_summary,
                        used,
                        snapshot.entitlement,
                        usedPct
                    )
                } else {
                    "$used used ($usedPct%)"
                }
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = JetBrainsMonoFontFamily
                    ),
                    color = if (usedPct >= 85) colors.redDot else colors.textSecondary,
                    modifier = Modifier.testTag("ai_brain_copilot_premium_summary")
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(CircleShape)
                .background(colors.hairline)
                .testTag("ai_brain_copilot_premium_bar")
        ) {
            if (animatedFraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedFraction.coerceIn(0.03f, 1f))
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(barColor)
                )
            }
        }

        if (!snapshot.unlimited) {
            Spacer(modifier = Modifier.height(5.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Text(
                    text = stringResource(R.string.tools_copilot_usage_left_secondary, snapshot.remaining),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 10.5.sp
                    ),
                    color = colors.textMuted,
                    modifier = Modifier.testTag("ai_brain_copilot_premium_left")
                )
            }
        }
    }
}

@Composable
private fun CopilotBucketTile(
    label: String,
    snapshot: CopilotQuotaSnapshot,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = modifier
            .clip(colors.innerCardShape)
            .background(colors.canvas)
            .border(1.dp, colors.hairline, colors.innerCardShape)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag(testTag)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(4.dp))
        if (snapshot.unlimited) {
            Text(
                text = stringResource(R.string.tools_copilot_usage_unlimited),
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.success,
                maxLines = 1
            )
        } else {
            val statusText = if (snapshot.entitlement > 0) {
                "${snapshot.remaining} / ${snapshot.entitlement}"
            } else {
                "${snapshot.remaining} left"
            }
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontWeight = FontWeight.Medium
                ),
                color = colors.textPrimary,
                maxLines = 1
            )
        }
    }
}

internal fun formatCopilotResetDate(rawIsoDate: String?): String? {
    val cleaned = rawIsoDate?.trim().orEmpty()
    if (cleaned.isEmpty()) return null
    val formatter = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)
    val parsedDate = runCatching { LocalDate.parse(cleaned) }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(cleaned).toLocalDate() }.getOrNull()
        ?: runCatching { Instant.parse(cleaned).atZone(ZoneOffset.UTC).toLocalDate() }.getOrNull()
        ?: runCatching {
            if (cleaned.length >= 10) LocalDate.parse(cleaned.substring(0, 10)) else null
        }.getOrNull()
    return parsedDate?.format(formatter) ?: cleaned
}
