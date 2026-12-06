# Codevean Bug Fix — Phase 3: WebViews, Navigation, Local Preview, Settings & CI/Build Polish

> **How to use this file:** Run this after Phase 2 is complete. Feed this entire `.md` to your coding agent to eliminate all native WebView memory leaks and XSS/reload bugs, fix Compose navigation and local preview edge cases, and harden CI workflows and build configuration.

## Scope & Files Touched
- `app/src/main/java/com/example/feature/core/CoreBlockRenderer.kt`
- `app/src/main/java/com/example/feature/weave/WeaveRunBuildSheet.kt`
- `app/src/main/java/com/example/feature/tools/RunBuildSheet.kt`
- `app/src/main/java/com/example/feature/tools/CloudShellWebViewSheet.kt`
- `app/src/main/java/com/example/core/data/runtime/LocalWebPreviewServer.kt`
- `app/src/main/java/com/example/core/data/runtime/ApkInstaller.kt`
- `app/src/main/java/com/example/core/navigation/CodeveanNavigation.kt`
- `app/src/main/java/com/example/core/data/preferences/SettingsRepository.kt`
- `.github/workflows/android-build.yml`
- `.github/workflows/release-apk.yml`
- `app/build.gradle.kts`
- `app/proguard-rules.pro`
- Repo cleanup: `feature/core/CheckpointsBottomSheet.kt`, `public/assets/aistudio/`, `.aistudio/`

---

## Tasks

### 1. Fix Native WebView Memory Leaks, XSS & Reload Bugs [P0/P1]
- [ ] **`CoreBlockRenderer.kt` (SVG WebView lines 1168–1214; Mermaid WebView lines 1898–2017):**
  - Add `onRelease = { wv -> wv.stopLoading(); wv.webViewClient = WebViewClient(); wv.removeAllViews(); wv.destroy() }` to **both** `AndroidView` WebViews so scrolling chat history no longer leaks native Chromium WebViews.
  - On the Mermaid `WebView` (lines 1898–1931):
    - Add an `update` block keyed on `webView.tag != html` so recycled `LazyColumn` items and streamed diagram updates re-render properly.
    - Override `shouldOverrideUrlLoading` to return `true` (block arbitrary navigation/redirects).
    - In `buildMermaidDarkHtml` (line 1944), escape `</` as `<\/` in `escapedForJs` so `</script>` inside Mermaid code cannot break out of `<script>`. Pin the Mermaid CDN version (or bundle offline) and explicitly pass `securityLevel: 'strict'`.
- [ ] **`WeaveRunBuildSheet.kt` (`SandboxedWorkspaceWebPreview`, lines 387–423):**
  - Guard `update` with `val key = "$baseUrl#${htmlContent.hashCode()}"; if (webView.tag != key) { webView.tag = key; webView.loadDataWithBaseURL(...) }` (and set `tag = key` in `factory`) so recompositions stop reloading the WebView.
  - Set `allowFileAccess = false` (or canonicalize `request.url` before comparing against `baseUrl`) so `file:///workspace/../../...` cannot bypass `startsWith(baseUrl)`.
  - Add `onRelease` calling `stopLoading()` and `destroy()`.
- [ ] **`RunBuildSheet.kt` (`RealLocalWebPreviewView`, lines 859–948):**
  - Set `webView.tag = loadKey` / `fallbackKey` inside `factory` so `update` doesn't immediately reload the URL a second time.
  - Use `rememberUpdatedState(allowedOrigin)` and `rememberUpdatedState(onOpenExternalUrl)` inside `WebViewClient` so port/origin changes aren't checked against a stale `allowedOrigin`.
  - Add `onRelease` calling `stopLoading()` and `destroy()`.
- [ ] **`CloudShellWebViewSheet.kt` (lines 148–153, 575–670):**
  - Add an `update` block to `AndroidView` so changing `url` loads the new Codespace URL (validated with `GitHubApiClient.isAllowedCodespaceWebViewUrl(url)` before calling `loadUrl` in both `factory` and `update`).
  - Attach a `LifecycleEventObserver` to call `webView.onPause()` / `onResume()` on `ON_PAUSE` / `ON_RESUME`.
  - Add `BackHandler(enabled = webViewRef?.canGoBack() == true) { webViewRef?.goBack() }`.
  - Key local state vars (`pageProgress`, `isPageFinished`, `loadErrorMessage`, etc.) on `sessionWebUrl`.
  - In `DisposableEffect.onDispose`, detach `webViewClient`/`webChromeClient`, remove from parent `ViewGroup`, call `destroy()`, and null out `webViewRef`.
  - Check `request?.isForMainFrame == true` in `shouldOverrideUrlLoading` and handle `target="_blank"` via `onCreateWindow` (or external Custom Tab). Remove deprecated `databaseEnabled = true`.

### 2. Fix Local Web Preview Server & APK Installer Edge Cases
- [ ] **`LocalWebPreviewServer.kt` (lines 105–118, 125, 156, 179–232, 262–325):**
  - In `stopLocked()`, await `workerPool.awaitTermination(...)` and `acceptThread.join(500)` before starting a new socket in `ensureStarted()`.
  - Decode URL paths without converting `+` to spaces (use URI path decoding instead of `URLDecoder.decode`), and return `400 Bad Request` on malformed `%` escapes instead of silently dropping the socket.
  - Redirect `/subdir` (missing trailing `/`) with `301`/`302` to `/subdir/` when serving `subdir/index.html` so relative CSS/JS assets resolve correctly.
  - Fix `mimeTypeFor`: check `fileName.contains('.')` before `substringAfterLast('.')` so extensionless files named `html`/`js`/`css` aren't misclassified.
  - Avoid TOCTOU `Content-Length` mismatch (buffer small files or stream with chunked encoding / exact byte count from the opened stream); increase `SOCKET_TIMEOUT_MS` above 5s for large assets.
- [ ] **`ApkInstaller.kt` (lines 47, 87–144):**
  - Return `null` from `inspectApkMetadata` when `getPackageArchiveInfo` returns `null` (do not fabricate `"Unknown package"`).
  - Attach `clipData` and `Intent.FLAG_GRANT_READ_URI_PERMISSION` to `Intent.createChooser` in `shareAPK`.
  - Validate `.apk` extension and `length() > 0L` consistently across `installDebugApk`, `shareAPK`, and `inspectApkMetadata`; fix `formatByteSize` rounding boundary (`1023.99 KB` → `"1.0 MB"`).

### 3. Fix Compose Navigation & SettingsRepository Bugs
- [ ] **`CodeveanNavigation.kt` (lines 142–289, 305–350, 407–418, 518–692, 804–813):**
  - Lift `CodeveanNavHost` out of the `if (useNavigationRail) ... else ...` branches (render it once inside a shared slot) so toggling `useNavigationRail` (e.g., entering `ROUTE_CORE_REVIEW` on `>= 720.dp`) never destroys and recreates the `NavHost`.
  - Add `.navigationBarsPadding()` in the non-rail `Scaffold` when `bottomBar` is hidden.
  - Consume snackbar/status messages *before* calling suspending `snackbarHostState.showSnackbar(message)` so cancelled effects don't replay stale snackbars.
  - Remove duplicate `collectAsStateWithLifecycle()` calls (pass state from `CodeveanAppShell` into `CodeveanNavHost`).
  - Add `launchSingleTop = true` to `ROUTE_TOOLS_GITHUB`, `ROUTE_TOOLS_APP_SETTINGS`, `ROUTE_CORE_SPLIT`, `ROUTE_CORE_REVIEW`, `ROUTE_CORE_LEARN`; guard `popBackStack()` in `ROUTE_CORE_REVIEW` against double-tap popping the underlying tab; move `ContentResolver.query`/`openInputStream` in `importZipLauncher` off the Main thread with guaranteed stream closure.
- [ ] **`SettingsRepository.kt` (lines 75–115, 135–195):**
  - Clamp/validate `tabWidth` cleanly (e.g., `width.coerceIn(2, 8)` or explicit supported values); validate `customProviderBaseUrl` scheme/host before saving; `.trim()` `activeWorkspaceId`; reset `selectedModelId` to the new provider's default when incompatible; reject or reset blank `modelId` in `setSelectedModelId`.

### 4. Harden CI Workflows, Gradle, ProGuard & Clean Up AI Studio Bloat
- [ ] **`.github/workflows/android-build.yml` & `.github/workflows/release-apk.yml` (lines 200–205):**
  - Run the **entire** unit test suite (`./gradlew :app:testDebugUnitTest --stacktrace`) instead of filtering to only `AuthRepositoryTest` and `ExampleUnitTest`.
  - Fail the build (instead of `::warning::`) when `app/google-services.json` is missing or keystore SHA-1 doesn't match in release builds.
  - Stop importing the production release keystore into `debug.keystore` in `android-build.yml` (generate/use a dedicated debug keystore instead).
  - In `release-apk.yml`, guard `${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}` against `set -u` unbound variable failure (line 239), validate `inputs.release_tag` (`^v[0-9]+\.[0-9]+\.[0-9]+$`), and pass it to Gradle `-Pcodevean.versionName=...`.
- [ ] **`app/build.gradle.kts`:**
  - Make `debug` signingConfig fall back to Android's default `~/.android/debug.keystore` when `${rootDir}/debug.keystore` doesn't exist so fresh local clones build out of the box.
  - Update `namespace` and `applicationId` from placeholder `com.example` / `com.aistudio.codevean.xkmrzt` to your real package ID (e.g., `dev.codevean.app`) once Firebase `google-services.json` is updated to match.
- [ ] **`app/proguard-rules.pro` (lines 61–95):** Narrow overly broad `-keep class ...** { *; }` + blanket `-dontwarn` rules where library consumer ProGuard rules already suffice, and remove bare `Log.isLoggable` from `-assumenosideeffects`.
- [ ] **Repo hygiene:** Delete empty stub `feature/core/CheckpointsBottomSheet.kt` (3 lines) and remove bundled AI Studio media/artifacts (`public/assets/aistudio/`, `.aistudio/`, unused `res/drawable/codevean_app_icon_1796416057863.jpg`, and stale `res/values/firebase_applet_config.xml` if unused).

---

## Verification Checklist
- [ ] Opening/closing SVG, Mermaid, Web Preview, and CloudShell WebViews repeatedly shows stable native memory (no leaked WebViews).
- [ ] Rotating or opening Diff Review on a tablet/foldable (`>= 720.dp`) keeps `NavHost` state intact.
- [ ] `./gradlew :app:testDebugUnitTest` runs **all** 11+ test classes and passes.
- [ ] `./gradlew :app:assembleDebug` succeeds on a fresh clone without manually creating `debug.keystore`.
