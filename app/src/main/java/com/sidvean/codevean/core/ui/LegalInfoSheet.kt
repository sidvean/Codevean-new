package com.sidvean.codevean.core.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sidvean.codevean.R
import com.sidvean.codevean.core.designsystem.CodeveanMotion
import com.sidvean.codevean.core.designsystem.HairlineDivider
import com.sidvean.codevean.core.designsystem.InterFontFamily
import com.sidvean.codevean.core.designsystem.JetBrainsMonoFontFamily
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.NewsreaderFontFamily
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.cardShape
import com.sidvean.codevean.core.designsystem.chipShape
import com.sidvean.codevean.core.designsystem.innerCardShape
import com.sidvean.codevean.core.designsystem.rememberCodeveanHaptics
import com.sidvean.codevean.core.designsystem.sheetTopShape
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle

enum class LegalTab {
    TERMS,
    PRIVACY
}

private const val LEGAL_CONTACT_EMAIL = "sidvean@gmail.com"
private const val LEGAL_WEBSITE_URL = "https://codevean.sidvean.me"

/**
 * Built-in Terms & Privacy reader modal bottom sheet styled for Carbon OLED & Ryoku Paper.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LegalInfoSheet(
    initialTab: LegalTab = LegalTab.TERMS,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val context = LocalContext.current
    val haptics = rememberCodeveanHaptics()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by rememberSaveable(initialTab) { mutableStateOf(initialTab) }
    val scrollState = rememberScrollState()

    LaunchedEffect(selectedTab) {
        scrollState.scrollTo(0)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = if (colors.isLightSurface) 0.36f else 0.72f),
        shape = colors.sheetTopShape,
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = modifier.testTag("legal_info_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        RedDotIndicator(size = 5.dp)
                        Text(
                            text = stringResource(R.string.legal_sheet_eyebrow),
                            style = TextStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = 1.4.sp
                            ),
                            color = colors.textMuted
                        )
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = stringResource(R.string.legal_sheet_title),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = NewsreaderFontFamily,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = {
                        haptics.navTick()
                        onDismiss()
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("legal_sheet_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Compact two-tab switcher
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(colors.innerCardShape)
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, colors.innerCardShape)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                LegalTabButton(
                    label = stringResource(R.string.legal_tab_terms),
                    selected = selectedTab == LegalTab.TERMS,
                    onClick = {
                        if (selectedTab != LegalTab.TERMS) {
                            haptics.navTick()
                            selectedTab = LegalTab.TERMS
                        }
                    },
                    testTag = "legal_tab_terms",
                    modifier = Modifier.weight(1f)
                )
                LegalTabButton(
                    label = stringResource(R.string.legal_tab_privacy),
                    selected = selectedTab == LegalTab.PRIVACY,
                    onClick = {
                        if (selectedTab != LegalTab.PRIVACY) {
                            haptics.navTick()
                            selectedTab = LegalTab.PRIVACY
                        }
                    },
                    testTag = "legal_tab_privacy",
                    modifier = Modifier.weight(1f)
                )
            }

            // Scrollable Legal Content Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(scrollState)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(colors.cardShape)
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, colors.cardShape)
                        .testTag(
                            if (selectedTab == LegalTab.TERMS) "legal_terms_content" else "legal_privacy_content"
                        )
                ) {
                    if (selectedTab == LegalTab.TERMS) {
                        LegalSectionBlock(
                            index = "01",
                            title = stringResource(R.string.legal_terms_ownership_title),
                            body = stringResource(R.string.legal_terms_ownership_body)
                        )
                        HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        LegalSectionBlock(
                            index = "02",
                            title = stringResource(R.string.legal_terms_acceptable_use_title),
                            body = stringResource(R.string.legal_terms_acceptable_use_body)
                        )
                        HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        LegalSectionBlock(
                            index = "03",
                            title = stringResource(R.string.legal_terms_third_party_title),
                            body = stringResource(R.string.legal_terms_third_party_body)
                        )
                        HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        LegalSectionBlock(
                            index = "04",
                            title = stringResource(R.string.legal_terms_as_is_title),
                            body = stringResource(R.string.legal_terms_as_is_body)
                        )
                        HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        LegalSectionBlock(
                            index = "05",
                            title = stringResource(R.string.legal_terms_contact_title),
                            body = stringResource(R.string.legal_terms_contact_body)
                        ) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                LegalActionChip(
                                    icon = Icons.Outlined.MailOutline,
                                    label = stringResource(R.string.legal_contact_email),
                                    onClick = {
                                        haptics.navTick()
                                        openLegalEmail(context)
                                    },
                                    testTag = "legal_contact_email_chip",
                                    modifier = Modifier.weight(1f)
                                )
                                LegalActionChip(
                                    icon = Icons.Outlined.Language,
                                    label = stringResource(R.string.legal_contact_website_label),
                                    onClick = {
                                        haptics.navTick()
                                        openLegalWebsite(context)
                                    },
                                    testTag = "legal_contact_website_chip",
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    } else {
                        LegalSectionBlock(
                            index = "01",
                            title = stringResource(R.string.legal_privacy_local_title),
                            body = stringResource(R.string.legal_privacy_local_body)
                        )
                        HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        LegalSectionBlock(
                            index = "02",
                            title = stringResource(R.string.legal_privacy_social_title),
                            body = stringResource(R.string.legal_privacy_social_body)
                        )
                        HairlineDivider(modifier = Modifier.padding(horizontal = 16.dp))

                        val emailText = stringResource(R.string.legal_contact_email)
                        val controlsPrefix = stringResource(R.string.legal_privacy_controls_prefix)
                        val controlsSuffix = stringResource(R.string.legal_privacy_controls_suffix)
                        val linkStyle = SpanStyle(
                            color = colors.textPrimary,
                            fontWeight = FontWeight.Medium,
                            textDecoration = TextDecoration.Underline
                        )
                        val controlsBody = buildAnnotatedString {
                            append(controlsPrefix)
                            withLink(
                                LinkAnnotation.Clickable(
                                    tag = "legal_privacy_email",
                                    styles = TextLinkStyles(style = linkStyle),
                                    linkInteractionListener = {
                                        haptics.navTick()
                                        openLegalEmail(context)
                                    }
                                )
                            ) {
                                append(emailText)
                            }
                            append(controlsSuffix)
                        }
                        LegalSectionAnnotatedBlock(
                            index = "03",
                            title = stringResource(R.string.legal_privacy_controls_title),
                            body = controlsBody
                        )
                    }
                }
            }
        }
    }
}

/**
 * Subtle muted agreement caption placed beneath GitHub sign-in buttons.
 * Individually links "Terms" and "Privacy Policy" to the matching tab of [LegalInfoSheet].
 */
@Composable
fun LegalAgreementCaption(
    onOpenTerms: () -> Unit,
    onOpenPrivacy: () -> Unit,
    modifier: Modifier = Modifier,
    textColor: Color = LocalCodeveanColors.current.textMuted,
    linkColor: Color = LocalCodeveanColors.current.textSecondary,
    textAlign: TextAlign = TextAlign.Center,
    testTag: String = "legal_agreement_caption"
) {
    val prefix = stringResource(R.string.legal_agreement_prefix)
    val termsLabel = stringResource(R.string.legal_agreement_terms)
    val conjunction = stringResource(R.string.legal_agreement_and)
    val privacyLabel = stringResource(R.string.legal_agreement_privacy)

    val linkStyles = TextLinkStyles(
        style = SpanStyle(
            color = linkColor,
            fontWeight = FontWeight.Medium,
            textDecoration = TextDecoration.Underline
        )
    )

    val annotated = buildAnnotatedString {
        append(prefix)
        withLink(
            LinkAnnotation.Clickable(
                tag = "legal_terms",
                styles = linkStyles,
                linkInteractionListener = { onOpenTerms() }
            )
        ) {
            append(termsLabel)
        }
        append(conjunction)
        withLink(
            LinkAnnotation.Clickable(
                tag = "legal_privacy",
                styles = linkStyles,
                linkInteractionListener = { onOpenPrivacy() }
            )
        ) {
            append(privacyLabel)
        }
    }

    Text(
        text = annotated,
        style = TextStyle(
            fontFamily = InterFontFamily,
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
            color = textColor,
            textAlign = textAlign
        ),
        modifier = modifier
            .padding(vertical = 4.dp)
            .testTag(testTag)
    )
}

@Composable
private fun LegalTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.innerCardShape
    val containerColor by animateColorAsState(
        targetValue = if (selected) colors.primaryButtonBg else Color.Transparent,
        animationSpec = tween(CodeveanMotion.SNAP_MS),
        label = "legal_tab_bg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) colors.primaryButtonContent else colors.textMuted,
        animationSpec = tween(CodeveanMotion.SNAP_MS),
        label = "legal_tab_fg"
    )

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = 40.dp)
            .clip(shape)
            .background(containerColor)
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 12.dp, vertical = 9.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(
                fontFamily = InterFontFamily,
                fontSize = 13.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun LegalSectionBlock(
    index: String,
    title: String,
    body: String,
    footer: (@Composable () -> Unit)? = null
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = index,
                style = TextStyle(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.6.sp
                ),
                color = colors.textMuted
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.textPrimary
            )
        }
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = InterFontFamily,
                fontSize = 13.sp,
                lineHeight = 19.sp
            ),
            color = colors.textSecondary
        )
        if (footer != null) {
            footer()
        }
    }
}

@Composable
private fun LegalSectionAnnotatedBlock(
    index: String,
    title: String,
    body: AnnotatedString
) {
    val colors = LocalCodeveanColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = index,
                style = TextStyle(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.6.sp
                ),
                color = colors.textMuted
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.SemiBold
                ),
                color = colors.textPrimary
            )
        }
        Text(
            text = body,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = InterFontFamily,
                fontSize = 13.sp,
                lineHeight = 19.sp
            ),
            color = colors.textSecondary
        )
    }
}

@Composable
private fun LegalActionChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalCodeveanColors.current
    val shape = colors.chipShape
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.hairlineStrong, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(15.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            ),
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun openLegalEmail(context: Context) {
    val mailUri = Uri.parse("mailto:$LEGAL_CONTACT_EMAIL?subject=${Uri.encode("Codevean Legal / Privacy")}")
    val intent = Intent(Intent.ACTION_SENDTO, mailUri)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(
            context,
            context.getString(R.string.settings_support_email_no_app),
            Toast.LENGTH_SHORT
        ).show()
    }
}

private fun openLegalWebsite(context: Context) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(LEGAL_WEBSITE_URL))
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(
            context,
            context.getString(R.string.settings_support_open_link_failed),
            Toast.LENGTH_SHORT
        ).show()
    }
}
