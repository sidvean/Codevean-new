package com.example.feature.tools

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.core.data.remote.GitHubApiClient
import com.example.core.data.runtime.CodespaceSession
import com.example.core.designsystem.LocalCodeveanColors
import com.example.core.designsystem.RedDotIndicator
import com.example.core.designsystem.RobotoMonoFontFamily
import com.example.core.designsystem.SecondaryPillButton
import com.example.feature.projects.CodeveanSheetDragHandle

/**
 * Dark-themed Cloud Shell modal bottom sheet hosting a GitHub Codespaces web terminal.
 * Strictly validates that every navigated URL is HTTPS on trusted GitHub / Codespaces domains
 * and disables local file/content URI access inside WebView.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloudShellWebViewSheet(
    session: CodespaceSession,
    onDismiss: () -> Unit,
    onStopCodespace: (String) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var isLoading by remember { mutableStateOf(true) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val isTrusted = remember(session.webUrl) {
        GitHubApiClient.isTrustedCodespaceUrl(session.webUrl)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.textPrimary,
        scrimColor = Color.Black.copy(alpha = 0.78f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = { CodeveanSheetDragHandle() },
        modifier = Modifier.testTag("cloud_shell_webview_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    RedDotIndicator(size = 7.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.cloud_shell_sheet_title),
                            style = MaterialTheme.typography.titleLarge,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${session.repoSlug} · ${session.state}",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = 11.5.sp
                            ),
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = { webViewRef?.reload() },
                    modifier = Modifier.testTag("cloud_shell_reload_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cloud_shell_reload_cd),
                        tint = colors.textMuted
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("cloud_shell_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.sheet_close_cd),
                        tint = colors.textPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            if (isLoading && isTrusted) {
                LinearProgressIndicator(
                    color = colors.textPrimary,
                    trackColor = colors.surfaceElevated,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
            ) {
                if (!isTrusted) {
                    Text(
                        text = stringResource(R.string.cloud_shell_untrusted_url),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.error,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(20.dp)
                    )
                } else {
                    CodespaceSecureWebView(
                        url = session.webUrl,
                        onWebViewCreated = { webViewRef = it },
                        onLoadingChanged = { isLoading = it },
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("cloud_shell_webview")
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SecondaryPillButton(
                    text = stringResource(R.string.cloud_shell_stop_codespace),
                    onClick = { onStopCodespace(session.name) },
                    leadingIcon = Icons.Rounded.PowerSettingsNew,
                    minHeight = 44.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "cloud_shell_stop_button"
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CodespaceSecureWebView(
    url: String,
    onWebViewCreated: (WebView) -> Unit,
    onLoadingChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(android.graphics.Color.parseColor("#0A0A0A"))
                CookieManager.getInstance().setAcceptCookie(true)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = false
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val target = request?.url?.toString().orEmpty()
                        return !isAllowedCodespaceNavigation(target)
                    }

                    override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                        onLoadingChanged(false)
                    }
                }
                onWebViewCreated(this)
                loadUrl(url)
            }
        }
    )
}

private fun isAllowedCodespaceNavigation(rawUrl: String): Boolean {
    if (GitHubApiClient.isTrustedCodespaceUrl(rawUrl)) return true
    val uri = runCatching { java.net.URI(rawUrl.trim()) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase().orEmpty()
    // Allow GitHub OAuth / Visual Studio Codespaces auth redirects strictly over HTTPS
    return host.endsWith(".github.com") ||
        host.endsWith(".github.dev") ||
        host.endsWith(".visualstudio.com") ||
        host == "login.microsoftonline.com"
}
