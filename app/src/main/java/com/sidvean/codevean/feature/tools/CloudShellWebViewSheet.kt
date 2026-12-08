package com.sidvean.codevean.feature.tools

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.sidvean.codevean.R
import com.sidvean.codevean.core.data.remote.GitHubApiClient
import com.sidvean.codevean.core.data.runtime.CodespaceSession
import com.sidvean.codevean.core.data.runtime.ExecutionRuntimeManager
import com.sidvean.codevean.core.designsystem.LocalCodeveanColors
import com.sidvean.codevean.core.designsystem.PrimaryPillButton
import com.sidvean.codevean.core.designsystem.RedDotIndicator
import com.sidvean.codevean.core.designsystem.RobotoMonoFontFamily
import com.sidvean.codevean.core.designsystem.SecondaryPillButton
import com.sidvean.codevean.feature.projects.CodeveanSheetDragHandle
import kotlinx.coroutines.delay

private const val WEBVIEW_LOAD_WATCHDOG_MS = 20_000L
private const val CODESPACES_FALLBACK_URL = "https://github.com/codespaces"
private const val CHROME_TOOLBAR_CARBON = 0xFF0A0A0A.toInt()
private val WEBVIEW_UA_TOKEN_REGEX = Regex(";\\s*wv\\b", RegexOption.IGNORE_CASE)

/**
 * Strips the `; wv` Android WebView token so GitHub / VS Code Web does not serve degraded
 * WebView fallback pages or block modern interactive terminal scripts.
 */
internal fun sanitizeCodespaceUserAgent(rawUserAgent: String?): String {
    if (rawUserAgent.isNullOrBlank()) return ""
    return rawUserAgent
        .replace(WEBVIEW_UA_TOKEN_REGEX, "")
        .replace("  ", " ")
        .trim()
}

internal fun launchChromeCustomTabOrFallback(context: Context, url: String) {
    if (!GitHubApiClient.isTrustedCodespaceUrl(url)) return
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return
    val launchedCustomTab = runCatching {
        val colorScheme = CustomTabColorSchemeParams.Builder()
            .setToolbarColor(CHROME_TOOLBAR_CARBON)
            .build()
        val customTabsIntent = CustomTabsIntent.Builder()
            .setDefaultColorSchemeParams(colorScheme)
            .setShowTitle(true)
            .build()
        customTabsIntent.launchUrl(context, uri)
    }.isSuccess

    if (!launchedCustomTab) {
        runCatching {
            val fallbackIntent = Intent(Intent.ACTION_VIEW, uri)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(fallbackIntent)
        }
    }
}

/**
 * Dark-themed Cloud Shell modal bottom sheet hosting a GitHub Codespaces web terminal.
 * - Shows live Codespace startup phases (`Checking containers...`, `Waking container (state)...`,
 *   `Container ready`, `Timed out`) and ONLY mounts/loads the WebView once `state == "Available"`.
 * - Configures full cookies + DOM storage + stripped `; wv` User-Agent + `#FF2A3C` progress bar.
 * - Watches WebView page load for 20s and offers a non-blocking Chrome Custom Tab fast-path banner.
 * - Always exposes a header `"Open in Chrome"` pill styled with `#0A0A0A` toolbar color.
 * - Explicitly stops and destroys the WebView on dispose to prevent mobile RAM leaks.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloudShellWebViewSheet(
    session: CodespaceSession?,
    repoSlug: String,
    phaseLabel: String?,
    isStarting: Boolean,
    isTimedOut: Boolean,
    isStopping: Boolean,
    errorMessage: String?,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    onStopCodespace: (String) -> Unit
) {
    val colors = LocalCodeveanColors.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val sessionWebUrl = session?.webUrl.orEmpty()
    var pageProgress by remember(sessionWebUrl) { mutableIntStateOf(0) }
    var isPageFinished by remember(sessionWebUrl) { mutableStateOf(false) }
    var isPageLoadStalled by remember(sessionWebUrl) { mutableStateOf(false) }
    var loadErrorMessage by remember(sessionWebUrl) { mutableStateOf<String?>(null) }
    var reloadCounter by remember(sessionWebUrl) { mutableIntStateOf(0) }
    var canGoBack by remember(sessionWebUrl) { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    androidx.activity.compose.BackHandler(enabled = canGoBack && webViewRef?.canGoBack() == true) {
        webViewRef?.goBack()
    }

    val isTrusted = remember(sessionWebUrl) {
        GitHubApiClient.isTrustedCodespaceUrl(sessionWebUrl)
    }
    val isContainerReady = session != null && session.isAvailable && isTrusted && !isStarting && !isTimedOut

    val chromeTabTargetUrl = remember(sessionWebUrl, session?.name, isTrusted) {
        when {
            isTrusted -> sessionWebUrl
            !session?.name.isNullOrBlank() -> "https://github.com/codespaces/${session?.name}"
            else -> CODESPACES_FALLBACK_URL
        }
    }

    val openInChromeTab: () -> Unit = {
        launchChromeCustomTabOrFallback(context, chromeTabTargetUrl)
    }

    // 20-second page-load watchdog once the container is Available and the WebView starts loading
    LaunchedEffect(isContainerReady, sessionWebUrl, reloadCounter, isPageFinished) {
        if (isContainerReady && !isPageFinished) {
            isPageLoadStalled = false
            delay(WEBVIEW_LOAD_WATCHDOG_MS)
            if (!isPageFinished) {
                isPageLoadStalled = true
            }
        } else {
            isPageLoadStalled = false
        }
    }

    val statusSubtitle = remember(repoSlug, phaseLabel, session?.state, isStarting, isTimedOut) {
        val label = phaseLabel
            ?: when {
                isTimedOut -> ExecutionRuntimeManager.PHASE_TIMED_OUT
                isStarting -> ExecutionRuntimeManager.PHASE_CHECKING_CONTAINERS
                session != null -> session.state
                else -> ExecutionRuntimeManager.PHASE_CHECKING_CONTAINERS
            }
        val slugPrefix = repoSlug.ifBlank { session?.repoSlug.orEmpty() }
        if (slugPrefix.isNotBlank()) "$slugPrefix · $label" else label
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
                            text = statusSubtitle,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = RobotoMonoFontFamily,
                                fontSize = 11.5.sp
                            ),
                            color = if (isTimedOut) colors.redDot else colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("cloud_shell_phase_label")
                        )
                    }
                }

                Spacer(modifier = Modifier.width(6.dp))

                // Always-visible "Open in Chrome" pill in the Cloud Shell header
                Row(
                    modifier = Modifier
                        .defaultMinSize(minHeight = 40.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, RoundedCornerShape(999.dp))
                        .clickable(role = Role.Button, onClick = openInChromeTab)
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                        .testTag("cloud_shell_header_open_chrome"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = stringResource(R.string.cloud_shell_open_in_chrome),
                        tint = colors.textPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = stringResource(R.string.cloud_shell_open_in_chrome),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textPrimary,
                        maxLines = 1
                    )
                }

                IconButton(
                    onClick = {
                        if (isContainerReady) {
                            loadErrorMessage = null
                            isPageFinished = false
                            isPageLoadStalled = false
                            pageProgress = 5
                            reloadCounter += 1
                            webViewRef?.reload()
                        } else if (!isStarting) {
                            onRetry()
                        }
                    },
                    enabled = isContainerReady || !isStarting,
                    modifier = Modifier.testTag("cloud_shell_reload_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.cloud_shell_reload_cd),
                        tint = if (isContainerReady || !isStarting) colors.textMuted else colors.hairline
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

            // Thin #FF2A3C top progress bar driven by real startup state or WebChromeClient.onProgressChanged
            when {
                isStarting -> {
                    LinearProgressIndicator(
                        color = colors.redDot,
                        trackColor = colors.surfaceElevated,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .testTag("cloud_shell_progress_bar")
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
                isContainerReady && !isPageFinished -> {
                    val progressFraction = (pageProgress.coerceIn(5, 99)) / 100f
                    LinearProgressIndicator(
                        progress = { progressFraction },
                        color = colors.redDot,
                        trackColor = colors.surfaceElevated,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .testTag("cloud_shell_progress_bar")
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }

            // 20-second page-load watchdog non-blocking Carbon banner
            if (isContainerReady && isPageLoadStalled) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.canvas)
                        .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("cloud_shell_slow_load_banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    RedDotIndicator(size = 6.dp)
                    Text(
                        text = stringResource(R.string.cloud_shell_slow_load_banner),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 36.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.textPrimary)
                            .clickable(role = Role.Button, onClick = openInChromeTab)
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .testTag("cloud_shell_banner_open_chrome"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.cloud_shell_open_in_chrome),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.canvas,
                            maxLines = 1
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            val visibleWebError = loadErrorMessage
            if (isContainerReady && !visibleWebError.isNullOrBlank()) {
                Text(
                    text = visibleWebError,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.canvas)
                    .border(1.dp, colors.hairline, RoundedCornerShape(10.dp))
            ) {
                when {
                    isContainerReady -> {
                        CodespaceSecureWebView(
                            url = session.webUrl,
                            onWebViewCreated = { webViewRef = it },
                            onProgressChanged = { progress ->
                                pageProgress = progress
                                if (progress >= 100) {
                                    isPageFinished = true
                                    isPageLoadStalled = false
                                }
                            },
                            onPageStarted = {
                                isPageFinished = false
                                loadErrorMessage = null
                                canGoBack = webViewRef?.canGoBack() == true
                            },
                            onPageFinished = {
                                pageProgress = 100
                                isPageFinished = true
                                isPageLoadStalled = false
                                canGoBack = webViewRef?.canGoBack() == true
                            },
                            onLoadError = { err ->
                                loadErrorMessage = err
                                isPageFinished = true
                            },
                            onOpenExternalTrustedUrl = { externalUrl ->
                                launchChromeCustomTabOrFallback(context, externalUrl)
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("cloud_shell_webview")
                        )
                    }
                    isStarting -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                color = colors.textPrimary,
                                trackColor = colors.surfaceElevated,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = phaseLabel ?: ExecutionRuntimeManager.PHASE_CHECKING_CONTAINERS,
                                style = MaterialTheme.typography.titleMedium,
                                color = colors.textPrimary,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = stringResource(R.string.cloud_shell_waiting_for_available),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    isTimedOut || !errorMessage.isNullOrBlank() -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                RedDotIndicator(size = 7.dp)
                                Text(
                                    text = if (isTimedOut) {
                                        ExecutionRuntimeManager.PHASE_TIMED_OUT
                                    } else {
                                        stringResource(R.string.cloud_shell_error_title)
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = colors.textPrimary
                                )
                            }
                            Text(
                                text = errorMessage ?: stringResource(R.string.cloud_shell_timeout_detail),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                                textAlign = TextAlign.Center
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                PrimaryPillButton(
                                    text = stringResource(R.string.cloud_shell_retry),
                                    onClick = onRetry,
                                    leadingIcon = Icons.Rounded.Refresh,
                                    minHeight = 44.dp,
                                    modifier = Modifier.weight(1f),
                                    testTag = "cloud_shell_retry_button"
                                )
                                if (!session?.name.isNullOrBlank()) {
                                    SecondaryPillButton(
                                        text = if (isStopping) {
                                            stringResource(R.string.cloud_shell_stopping_container)
                                        } else {
                                            stringResource(R.string.cloud_shell_stop_container)
                                        },
                                        onClick = { onStopCodespace(session!!.name) },
                                        enabled = !isStopping,
                                        leadingIcon = Icons.Rounded.PowerSettingsNew,
                                        minHeight = 44.dp,
                                        modifier = Modifier.weight(1f),
                                        testTag = "cloud_shell_timeout_stop_button"
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        Text(
                            text = stringResource(R.string.cloud_shell_untrusted_url),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.error,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(20.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SecondaryPillButton(
                    text = if (isStopping) {
                        stringResource(R.string.cloud_shell_stopping_container)
                    } else {
                        stringResource(R.string.cloud_shell_stop_container)
                    },
                    onClick = { session?.name?.takeIf { it.isNotBlank() }?.let(onStopCodespace) },
                    enabled = !session?.name.isNullOrBlank() && !isStopping,
                    leadingIcon = Icons.Rounded.PowerSettingsNew,
                    minHeight = 44.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "cloud_shell_stop_button"
                )
                PrimaryPillButton(
                    text = stringResource(R.string.cloud_shell_open_in_chrome),
                    onClick = openInChromeTab,
                    leadingIcon = Icons.AutoMirrored.Rounded.OpenInNew,
                    minHeight = 44.dp,
                    modifier = Modifier.weight(1f),
                    testTag = "cloud_shell_open_browser_button"
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun CodespaceSecureWebView(
    url: String,
    onWebViewCreated: (WebView?) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onPageStarted: () -> Unit,
    onPageFinished: () -> Unit,
    onLoadError: (String?) -> Unit,
    onOpenExternalTrustedUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var createdWebView by remember { mutableStateOf<WebView?>(null) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> createdWebView?.onPause()
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> createdWebView?.onResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            createdWebView?.let { wv ->
                runCatching {
                    (wv.parent as? android.view.ViewGroup)?.removeView(wv)
                    wv.stopLoading()
                    wv.webChromeClient = null
                    wv.webViewClient = WebViewClient()
                    wv.clearHistory()
                    wv.removeAllViews()
                    wv.destroy()
                }
            }
            createdWebView = null
            onWebViewCreated(null)
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                setBackgroundColor(CHROME_TOOLBAR_CARBON)
                val cookieManager = CookieManager.getInstance()
                cookieManager.setAcceptCookie(true)
                cookieManager.setAcceptThirdPartyCookies(this, true)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    setSupportMultipleWindows(true)
                    val cleanedUa = sanitizeCodespaceUserAgent(userAgentString)
                    if (cleanedUa.isNotBlank()) {
                        userAgentString = cleanedUa
                    }
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    builtInZoomControls = false
                    displayZoomControls = false
                    allowFileAccess = false
                    allowContentAccess = false
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = false
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        onProgressChanged(newProgress.coerceIn(0, 100))
                    }

                    override fun onCreateWindow(
                        view: WebView?,
                        isDialog: Boolean,
                        isUserGesture: Boolean,
                        resultMsg: android.os.Message?
                    ): Boolean {
                        val hitUrl = view?.hitTestResult?.extra
                        if (!hitUrl.isNullOrBlank() && GitHubApiClient.isTrustedCodespaceUrl(hitUrl)) {
                            onOpenExternalTrustedUrl(hitUrl)
                        }
                        return false
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        if (request?.isForMainFrame != true) return false
                        val target = request.url?.toString().orEmpty()
                        return !GitHubApiClient.isAllowedCodespaceWebViewUrl(target)
                    }

                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        onPageStarted()
                    }

                    override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                        onPageFinished()
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?
                    ) {
                        if (request?.isForMainFrame == true) {
                            val desc = error?.description?.toString()?.takeIf { it.isNotBlank() }
                            onLoadError(
                                desc?.let { "WebView load issue ($it). Tap Open in Chrome for faster session cookies." }
                                    ?: "Could not render Codespace inside WebView. Tap Open in Chrome."
                            )
                        }
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: WebResourceResponse?
                    ) {
                        val statusCode = errorResponse?.statusCode ?: return
                        if (request?.isForMainFrame == true && statusCode >= 400) {
                            onLoadError(
                                "HTTP $statusCode while loading Codespace. Tap Open in Chrome for full session auth."
                            )
                        }
                    }
                }
                createdWebView = this
                onWebViewCreated(this)
                if (GitHubApiClient.isAllowedCodespaceWebViewUrl(url)) {
                    tag = url
                    loadUrl(url)
                }
            }
        },
        update = { webView ->
            if (webView.tag != url && GitHubApiClient.isAllowedCodespaceWebViewUrl(url)) {
                webView.tag = url
                webView.loadUrl(url)
            }
        },
        onRelease = { webView ->
            runCatching {
                (webView.parent as? android.view.ViewGroup)?.removeView(webView)
                webView.stopLoading()
                webView.webChromeClient = null
                webView.webViewClient = WebViewClient()
                webView.removeAllViews()
                webView.destroy()
            }
            if (createdWebView === webView) {
                createdWebView = null
                onWebViewCreated(null)
            }
        }
    )
}
