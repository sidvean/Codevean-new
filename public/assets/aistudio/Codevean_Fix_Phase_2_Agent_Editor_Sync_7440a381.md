# Codevean Bug Fix — Phase 2: Core Agent Engine, Multi-Provider AI, Sora Editor & GitHub Sync

> **How to use this file:** Run this after Phase 1 is complete. Feed this entire `.md` to your coding agent to fix all core AI agent, multi-provider client, Sora editor, diagnostics/formatter, and real GitHub sync bugs.

## Scope & Files Touched
- `app/src/main/java/com/example/core/data/remote/AiProvider.kt`
- `app/src/main/java/com/example/core/data/remote/GeminiApiClient.kt`
- `app/src/main/java/com/example/core/data/remote/MultiProviderAiClient.kt`
- `app/src/main/java/com/example/core/data/remote/GitHubApiClient.kt`
- `app/src/main/java/com/example/feature/core/AgentEngine.kt`
- `app/src/main/java/com/example/feature/core/CoreViewModel.kt`
- `app/src/main/java/com/example/feature/core/CoreUiState.kt`
- `app/src/main/java/com/example/feature/core/CoreTraceSerializer.kt`
- `app/src/main/java/com/example/feature/core/ReviewEditScreen.kt`
- `app/src/main/java/com/example/feature/core/CoreAttachmentSheet.kt`
- `app/src/main/java/com/example/feature/core/UnifiedDiffEngine.kt`
- `app/src/main/java/com/example/feature/weave/SoraEditorHost.kt`
- `app/src/main/java/com/example/feature/weave/WeaveViewModel.kt`
- `app/src/main/java/com/example/feature/weave/WeaveUiState.kt`
- `app/src/main/java/com/example/feature/weave/CodeDiagnosticsEngine.kt`
- `app/src/main/java/com/example/feature/weave/WeaveCodeTools.kt`
- `app/src/main/java/com/example/feature/tools/ToolsViewModel.kt`
- `app/src/main/java/com/example/feature/tools/ToolsUiState.kt`
- `app/src/main/java/com/example/feature/projects/ProjectsRepository.kt`
- `app/src/main/java/com/example/feature/projects/ProjectsViewModel.kt`
- `app/src/main/java/com/example/feature/projects/ProjectsUiState.kt`

---

## Tasks

### 1. Fix Multi-Provider AI, Gemini & GitHub API Clients
- [ ] **`MultiProviderAiClient.kt`:**
  - **`resolveBaseUrl` (lines 1044–1057):** Parse with `HttpUrl.toHttpUrlOrNull()` and validate exact host (`localhost`, `127.0.0.1`, `10.0.2.2`, or valid RFC1918 IPv4) instead of `startsWith("http://localhost")` (closes cleartext API-key leak to `http://localhost.attacker.com`).
  - **`streamOpenAiCompatible` (lines 99–105):** Allow empty `apiKey` for `AiProvider.CUSTOM_OPENAI` (keyless Ollama); wire `enableThinking` where supported.
  - **`streamAnthropicMessages` (lines 398–413, 488):** Pass `enableThinking` into `buildAnthropicPayload(...)` and emit the Anthropic `thinking` config block when enabled.
  - **Tool-call & history payloads (lines 239–240, 698–745, 885–999):** Track last active tool-call index when `index` is omitted on delta chunks; emit `textBody` even when `functionResponses` is non-empty; remove matched `callId` from `callIdQueue`/`toolUseIdQueue`; filter `thought` parts out of OpenAI user/assistant text; surface an explicit warning or convert/support `inlineData` (images/PDFs) instead of silently dropping attachments.
  - **`fetchOpenAiCompatibleModels` & `fetchAnthropicModels` (lines 341–386, 660–662):** Use safe `as? JsonPrimitive` accessors and rethrow `CancellationException`.
- [ ] **`GeminiApiClient.kt`:**
  - Use a separate non-infinite `readTimeout` (e.g., 30s) for non-streaming calls like `fetchAvailableModels` instead of sharing `.readTimeout(0, SECONDS)` (line 557).
  - URL-encode/validate `normalizedModel` path segment (line 249); cancel failed `eventSource` before retrying on 400 (lines 309–317); avoid duplicate `Completed` events (lines 284–293); do not treat `response == null && t == null` in `onFailure` as success (lines 332–335); distinguish HTTP `403` permission/quota errors from `InvalidApiKey` (line 444); paginate `nextPageToken` in `fetchAvailableModels` and rethrow `CancellationException` (line 429).
- [ ] **`GitHubApiClient.kt`:**
  - Encode branch names segment-by-segment (preserving `/`) so branches like `feature/login` work in `downloadRepoZipball` (lines 463, 468) and `commitAndPushFiles` (lines 591, 596).
  - Preserve executable file mode `"100755"` for `gradlew`/`*.sh` in `commitAndPushFiles` (lines 605–641), validate paths against `..`/`.git/`, and stage `downloadRepoZipball` (lines 498–555) into a temp dir before swapping into `destDir`.
  - Distinguish HTTP `403` rate-limit/scope errors from `401` and non-commit `422` errors from branch conflicts (`mapHttpError`, lines 991–1010); use `suspendRunCatching`.
- [ ] **`AiProvider.kt`:** Trim `raw` in `fromNameOrDefault`.

### 2. Fix Core Agent Engine, ViewModel, Review Screen & Attachments
- [ ] **`CoreUiState.kt` (lines 296–306) & `CoreViewModel.kt` (lines 237, 636–644, 1169):**
  - Fix `activeReviewWriteApproval` to match `it.writeApproval?.id == targetId` (instead of `it.id == targetId`), respect explicit `activeReviewWriteId` over `customReviewWriteApproval`, and return `null` when a targeted ID is missing.
- [ ] **`ReviewEditScreen.kt` (lines 80–87, 399–406):**
  - Change `editableProposedText` from `rememberSaveable` to `remember(writeApproval?.id)` to prevent `TransactionTooLargeException` on large files.
  - Track `hasEditedProposed` (or compare `editableProposedText != initialProposedText`) so toggling Edit mode off before tapping Accept does not silently discard the user's edits.
- [ ] **`AgentEngine.kt`:**
  - Allow creating brand-new empty files when `!originalFileExisted && proposedContent == ""` (lines 621–629).
  - Always invoke `callbacks.onWriteResolved(...)` on failure in `handleDeleteFile` (lines 950–988) and `handleRenameFile` (lines 991–1077) so UI approval cards don't stay stuck in `PENDING`.
  - In `handleRenameFile`, check `oldRelativePath` exists before showing the approval gate and reject overwrite if `destFile.exists()`.
  - Call `onBeforeWorkspaceWrite` only after validating the target/conflict, and fix `PatchApplyResult.Failure` in `Accept` branch (line 816) so it isn't misreported as `REJECTED`.
  - Truncate `exec.stdout`/`exec.stderr` with `CoreContextBudget.truncate(...)` in `handleRunCommand` (lines 1157–1183); only add to `sessionAllowedCommands` after confirming Termux is available/permitted (line 1148); skip empty leading lines for preview.
  - Emit a visible notice when `MAX_TOOL_TURNS` is exhausted (lines 227–347); ignore empty `TextChunk` (lines 270–274); return an error/empty slice when `start_line > totalFileLines` in `handleReadFile` (lines 498–525) and echo actual clamped bounds.
- [ ] **`CoreViewModel.kt`:**
  - On project switch (`nextProjectId != observedProjectId`, lines 144–156, 205–211): clear `activeThreadId`, cancel `streamingJob`/`thinkingTimerJob`, resolve/cancel pending deferreds, and load the new project's latest session.
  - Cancel prior `loadThreadFromRoom` job before starting a new one (lines 218–241); check `state.selectedProvider == provider` in `refreshAvailableModels.onFailure` (line 305).
  - Replace plain `mutableSetOf`/`mutableMapOf` (`sessionAllowedCommands`, `pendingWriteDeferreds`, `pendingExecuteDeferreds`, lines 88–90) with thread-safe structures (`ConcurrentHashMap` / `Mutex`).
  - Fix `acceptWriteApproval` fallback (lines 665–715) and `approveExecuteCommand` fallback (lines 760–770): run on `Dispatchers.IO`, handle `delete`/`rename` properly (or expire stale gates cleanly), and persist resolved status to Room.
  - Support multiple write/execute gates in a single assistant turn (or attach each gate to its own message/list) so later tool calls don't overwrite earlier gates (lines 1166–1230).
  - Fix `persistAssistantMessage` (line 1433) to persist turns that have `thoughtText`, `traceSteps`, `writeApproval`, or `executeApproval` even when `content.isBlank()`.
  - Fix `stopStreaming()` (lines 1381–1389) to avoid mutating external `var` inside `_uiState.update` and mark cancelled `PENDING` cards as `REJECTED`/`CANCELLED`.
  - Fix `syncActiveEditorContext` (line 247) to clear `activeFileName` when `relativePath == null`; clear review/checkpoint modal state in `startNewChat` (lines 574–589); accumulate `activeThreadTokenCount` properly (line 1146).
- [ ] **`CoreAttachmentSheet.kt` (lines 107–255):**
  - Read EXIF orientation via `ExifInterface` and rotate decoded Bitmaps before JPEG compression so Samsung camera photos aren't sent sideways.
  - Clean up temp `cacheDir/camera/core_capture_*.jpg` files after encoding (or on cancel).
  - Use `suspendRunCatching` in `processImageUri` and `processDocumentUri`.
- [ ] **`UnifiedDiffEngine.kt` (lines 43, 198–213, 372–373):** Fix `hunkCountLabel` (don't hardcode `"Hunk 1"`), emit `-0,0`/`+0,0` for empty-file creation/deletion, and handle `file.parentFile == null`.

### 3. Fix Sora Editor, Weave ViewModel, Diagnostics & Formatter
- [ ] **`SoraEditorHost.kt`:**
  - **`bindTabBuffer` (lines 108–145):** Track last emitted text/revision counter so fast typing doesn't trigger `ed.setText(staleContent)` and wipe newly typed characters or reset cursor/undo stack.
  - **Syntax highlighter (lines 509–619):** Ignore `/*` inside string literals; pass `pos` (not `0`) to `findUnquotedCommentStart`; don't treat `//` as comments in CSS; update `inBlockComment` even on lines > `MAX_HIGHLIGHT_LINE_LENGTH`.
  - Map `diag.severity` properly in `applyDiagnostics()` (lines 150–176); prune `savedScrollByTab`/`savedCursorByTab` on tab close; consume `pendingJump` cleanly; only call `setTextSize` when font size changes.
- [ ] **`WeaveViewModel.kt` & `WeaveUiState.kt`:**
  - Compute tab updates *inside* `_uiState.update` in `observeExternalWorkspaceChanges` (lines 83–123), `onEditorTextChanged` (lines 583–597), and `replaceAllInWorkspace` (lines 830–849) so concurrent edits aren't lost; verify `activeProject?.id` / `workspacePath` before applying async results.
  - Prevent duplicate tabs in `openFile()` (lines 363–432); refresh/clear `activeFileGitDiff` when focusing an existing tab or closing a tab (`removeTabImmediate`); debounce and cancel prior jobs in `refreshActiveFileGitDiff()` and `refreshWorkspaceAnalysis()`.
  - Do not close tab in `closeTab(autoSave = true)` (lines 456–470) if `writeFileText` fails.
  - Cancel `autoSaveJobs` on `RenameEntry`/`ConfirmDelete` (lines 1174–1252) and update open tabs inside renamed folders; fix `autoSaveJobs.remove(relativePath)` race in `scheduleAutoSave` (lines 905–929).
  - Replace `delay(120L)` in `submitShellCommand("check")` (lines 1444–1461) with awaiting the analysis job directly.
  - Fix `executeRunAndBuild` (lines 1552–1712): don't report `PASSED` for `WEB_PREVIEW` when `webHandle == null`; check `persistDirtyTabs` result; use open-tab buffers when `saveDirtyTabsFirst == false`.
  - Dismiss commands palette in `executeQuickAccessItem` for `FileItem`/`SymbolItem` (lines 1939–1943); store `savedContent` on `OpenEditorTab` so undoing edits clears `isDirty`; cancel `persistenceScope` or use `NonCancellable` cleanly.
- [ ] **`CodeDiagnosticsEngine.kt`:** Disable `//` comments for `EditorLanguage.CSS` (line 133); don't treat HTML text quotes outside tags as strings (line 164); handle JS `${...}` templates and regex literals; pop mismatched brackets to avoid cascading errors; add missing Python block keywords (`try`, `except`, `finally`, `with`, `async`, `match`, `case`); run only the matching language's symbol regex in `extractSymbols()` after stripping comments/strings.
- [ ] **`WeaveCodeTools.kt`:** Exclude `<!-- ... -->` comments from `HTML_OPEN_TAG_REGEX` (line 237); preserve indentation inside multi-line raw strings/template literals; detect mid-line `/*` block comments.

### 4. Fix Real Git Status/Diffs & Sync Bugs (`ToolsViewModel.kt`, `ProjectsRepository.kt`, `ProjectsViewModel.kt`)
- [ ] **`ToolsViewModel.kt` & `ToolsUiState.kt`:**
  - Replace fake `files.take(5)` in `loadWorkspaceFilesForTools` (lines 213–228) and fake `lines.dropLast(1)` in `buildDiffReviewForFile` (lines 1966–1994) with real comparisons against `GitSyncBaselineStore` so `onCommitAndPush` actually commits all modified/added files and Review shows real diffs.
  - Replace `secretVault.hasSecret(KEY_GITHUB_OAUTH_TOKEN)` with `secretVault.hasGitHubToken()` in `openRepoPicker` (line 797), `createAndPushGitHubRepo` (line 1312), and `openCloudShell` (line 1636).
  - Add `try/catch` to `onDownloadBuildApk` (line 1054) and `linkProjectToGitHub` (line 1349); add double-submit guards (`isPushing`, `isTriggeringBuild`, `isDownloadingApk`, `isCreatingRepo`, `isApplyingPull`); check `commitAndPushFiles` success before reporting `"Created & pushed"`; clear `commitMessage`/`modifiedFiles` after push; run `listWorkspaceTree` and `recordWorkspaceBaseline` on `Dispatchers.IO`.
  - Cancel prior jobs in `observeWorkspaceAndSettings`, `loadWorkspaceFilesForTools`, `refreshApiKeyState`, `fetchAvailableModels`, `refreshGitHubData`; verify provider/project match in async callbacks; mask short API keys (`length <= 4`) safely (line 309); fix `selectedModelDisplayName` provider mismatch and remove arbitrary `.take(40)` truncation on `filteredAvailableModels`.
- [ ] **`ProjectsRepository.kt`, `ProjectsViewModel.kt` & `ProjectsUiState.kt`:**
  - Move file I/O in `ProjectsRepository` to `Dispatchers.IO`; delete DB row *before* deleting files (or handle rollback); clean up orphaned directories on DB insert/copy failure; don't walk `.git/`/`node_modules/` in `detectTemplateFromDirectory`; make `.removeSuffix(".zip")` case-insensitive.
  - Fix `validateGitHubRepoInput` (`ProjectsUiState.kt`, lines 218, 232–250): `.trim('/').removeSuffix(".git")` case-insensitively, accept `github.com/owner/repo`, reject `.`/`..` repo names.
  - Persist `setFirebaseSyncEnabled` in DataStore (or remove fake confirmation); wire or remove no-op `toggleGitHubConnection`; add `.onFailure` to sign-in/link actions; fix double-tap TOCTOU and stale `sheet` snapshots in `submitCreateLocalProject`/`submitCloneRepository`; clean up `destDir` & reset `isCloning = false` if `registerClonedGitHubProject` throws; close `outputStream` on `Dispatchers.IO` in `exportWorkspaceToStream`.

---

## Verification Checklist
- [ ] Editing a proposed diff in `ReviewEditScreen`, toggling Edit off, and tapping Accept applies the user's edited code.
- [ ] Fast typing in Sora Editor never loses characters or jumps the cursor.
- [ ] Switching projects in Core switches/clears the active chat thread and cancels in-flight streams.
- [ ] Modifying 6+ files in a workspace shows all modified files in Tools → GitHub Sync with real diffs against `GitSyncBaselineStore`.
- [ ] All unit tests pass via `./gradlew :app:testDebugUnitTest`.
