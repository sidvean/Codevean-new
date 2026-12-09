&lt;div align=&quot;center&quot;&gt;

&lt;!-- Save `codevean-hero.svg` into `docs/assets/codevean-hero.svg` --&gt;
&lt;img src=&quot;docs/assets/codevean-hero.svg&quot; alt=&quot;Codevean — Offline-First Android IDE&quot; width=&quot;100%&quot; /&gt;

&lt;br /&gt;

[](https://kotlinlang.org/)
[](https://developer.android.com/compose)
[](https://developer.android.com/)
[](#security--offline-first-design)
[](#)

&lt;p align=&quot;center&quot;&gt;
  &lt;b&gt;Codevean&lt;/b&gt; is a native, offline-first Android IDE featuring a real code editor (&lt;b&gt;Code&lt;/b&gt;), a human-in-the-loop AI coding agent (&lt;b&gt;Core&lt;/b&gt;), and full GitHub sync + Actions build monitoring (&lt;b&gt;GitHub&lt;/b&gt;)—wrapped in a Carbon OLED &amp;amp; Red Dot interface.
&lt;/p&gt;

[Features](#-core-features) • [Screenshots & Demos](#-screenshots--animations) • [Architecture](#-architecture) • [Security](#-security--offline-first-design) • [Build & Run](#-build--run-locally)

&lt;/div&gt;

---

## ✨ Why Codevean?

Most mobile coding apps are either basic text pads or cloud-only wrappers that break the moment you lose signal. **Codevean** treats your Android phone like a real local development workspace:

- **100% Offline-First:** Local filesystem workspaces, Room persistence, instant local IntelliSense, diagnostics, and BYOK AI keys work without forcing an account.
- **Hub → Workspace Flow:** Launch into a clean **Projects Home** hub (Hero "Continue Coding" card, quick-start starter templates, global GitHub repo search), then enter any project into a focused **3-tab Workspace** (`Code · Core · GitHub`) anchored by an elastic spring-physics floating pill island.
- **Human-in-the-Loop AI Safety:** The built-in AI agent never silently overwrites files—every edit and shell command goes through an interactive **Unified Diff / Approval Gate** with workspace checkpoints and rollback.

---

## 📸 Screenshots & Animations

> **Tip for your repo:** Drop your phone screen recordings (converted to `.gif`) and screenshots into `docs/assets/` using the filenames below and GitHub will render this entire showcase automatically.

### 🎞️ Live UI & Interaction Demos

| Elastic 3-Tab Floating Island (`Code · Core · GitHub`) | Core AI Agent → Unified Diff Approval |
| :---: | :---: |
| &lt;img src=&quot;docs/assets/demo-floating-island.gif&quot; alt=&quot;Floating Island Animation&quot; width=&quot;320&quot; /&gt; | &lt;img src=&quot;docs/assets/demo-core-diff.gif&quot; alt=&quot;Core AI Diff Review&quot; width=&quot;320&quot; /&gt; |
| *Spring-physics pill stretch (`travelStretch`, `swipeMidStretch`, `tapPulse`), haptic scrubbing, and immersive hide/reveal.* | *Streaming AI reasoning, inline write gates, side-by-side/unified diff review, and 1-tap rollback.* |

### 🖼️ App Screens

| Projects Home Hub | Code Editor (Weave) | Core AI Agent | GitHub & Actions |
| :---: | :---: | :---: | :---: |
| &lt;img src=&quot;docs/assets/screen-projects.png&quot; alt=&quot;Projects Home&quot; width=&quot;200&quot; /&gt; | &lt;img src=&quot;docs/assets/screen-code.png&quot; alt=&quot;Weave Code Editor&quot; width=&quot;200&quot; /&gt; | &lt;img src=&quot;docs/assets/screen-core.png&quot; alt=&quot;Core AI Chat&quot; width=&quot;200&quot; /&gt; | &lt;img src=&quot;docs/assets/screen-github.png&quot; alt=&quot;GitHub &amp; Builds&quot; width=&quot;200&quot; /&gt; |
| Hero card, starter templates & 2-col tablet grid | Sora editor, IntelliSense, ghost text & symbol bar | Multi-provider BYOK chat, diffs & checkpoints | Commit/push, live CI logs & OTA APK install |

---

## 🚀 Core Features

### 1. Projects Home Hub
- **Hero "Continue Coding" Card:** Jump straight back into your last workspace (`Open in Code` or `Ask Core`).
- **Quick-Start Templates:** Spin up **Kotlin Android**, **Python**, **C / C++**, or **Web** workspaces locally in 1 tap.
- **Global GitHub Repo Search & Clone:** Search all public GitHub repositories (`GET /search/repositories`) with language filters, star/size metadata, 401 unauthenticated fallback, and 1-tap cloning—plus `.zip` import/export.
- **Unified Profile & Settings Control Center:** Top-right avatar with live connection health dot (Valid / Expired / Offline), Firebase Google & GitHub OAuth + Fine-Grained PAT support, BYOK API keys, Git author identity, and App Settings.

### 2. `Code` (Weave Editor)
- **Native Sora `CodeEditor` Host:** Smooth syntax highlighting, pinned line numbers, bracket matching, find & replace, workspace-wide search/replace, and custom `OLED Black`, `Dark`, and `Paper` (Ryoku) themes.
- **Zero-Network Local IntelliSense + AI Ghost Text:** Sub-millisecond language keywords, workspace symbols, buffer identifiers, indentation-aware multi-line snippet expansion, and optional inline AI completions.
- **Mobile-First Ergonomics:** Customizable keyboard accessory bar (paired symbols, operators, cursor arrows, undo/redo), live error/warning diagnostic footer, integrated file tree, local web preview server, and Termux/runtime terminal bridge.

### 3. `Core` (AI Coding Agent)
- **Multi-Provider BYOK:** Works with **Gemini**, **OpenAI**, **Anthropic**, **OpenRouter**, and **Custom OpenAI-compatible** local endpoints (Ollama / LM Studio).
- **Safe Tool-Use Loop:** File reads, workspace search, proposed edits, and command execution are gated behind interactive **Write Approval** and **Execute Approval** cards.
- **Diff Review, Split View & Learn Mode:** Inspect changes in full-screen `ReviewEditScreen`, code side-by-side with `EditorCoreSplitScreen`, step through explanations in `LearnModeScreen`, or roll back via `WorkspaceCheckpointManager`.

### 4. `GitHub` (Sync, Actions & Shipping)
- **Full GitHub REST Workflow:** Create repos, link existing repos, switch/create branches, pull previews, selective file staging, commit & push with custom Git author identity, and open Pull Requests.
- **Live GitHub Actions Monitoring:** Dispatch workflows, poll live status with Android notifications, inspect parsed failure logs, send failed CI logs straight to **Core** for 1-tap diagnosis, and download/install debug APKs directly on device.
- **Issues & Codespaces:** Sync GitHub Issues with file/line jumps back into `Code`, launch GitHub Codespaces, and monitor background runner jobs.

---

## 🏗️ Architecture

Codevean follows **Unidirectional Data Flow (UDF)** with Kotlin Coroutines, `StateFlow`, Jetpack Compose, and clean separation between `core/` infrastructure and `feature/` modules.

```mermaid
flowchart TB
    UI["Jetpack Compose UI<br/>(Projects Home → 3-Tab Workspace: Code · Core · GitHub)"]
    VM["Feature ViewModels<br/>(ProjectsVM · WeaveVM · CoreVM · ToolsVM)"]
    
    subgraph Core["Core Data & Runtime Layer"]
        DB["Room Database &amp; DataStore<br/>(Workspaces, Threads, Issues, Settings)"]
        FS["WorkspaceFileManager<br/>&amp; CheckpointManager"]
        VAULT["SecretVault<br/>(AndroidKeyStore AES-256-GCM)"]
        AUTH["AuthRepository<br/>(Firebase OAuth + Credential Manager)"]
        NET["MultiProviderAiClient<br/>&amp; GitHubApiClient (OkHttp)"]
        RT["ExecutionRuntimeManager<br/>&amp; AppUpdateManager (OTA)"]
    end

    UI -->|Events| VM
    VM -->|StateFlow| UI
    VM --> DB
    VM --> FS
    VM --> AUTH
    VM --> NET
    VM --> RT
    AUTH --> VAULT
    NET --> VAULT
```

### Project Structure

```text
app/src/main/java/com/sidvean/codevean/
├── MainActivity.kt                  # Edge-to-edge host, OAuth recovery & notification deep links
├── core/
│   ├── data/
│   │   ├── auth/                    # AuthRepository (Offline-first, Google/GitHub OAuth, PAT provenance)
│   │   ├── local/                   # Room DB, DAOs & entities
│   │   ├── preferences/             # DataStore SettingsRepository
│   │   ├── remote/                  # MultiProviderAiClient, GeminiApiClient, GitHubApiClient
│   │   ├── runtime/                 # ExecutionRuntimeManager, LocalWebPreviewServer, AppUpdateManager
│   │   ├── security/                # SecretVault (AndroidKeyStore AES-256-GCM)
│   │   └── workspace/               # WorkspaceFileManager, SearchEngine, Checkpoints, ZipArchive
│   ├── designsystem/                # Carbon OLED & Ryoku Paper themes, Red Dot components, Haptics
│   └── navigation/                  # Hub → Workspace NavHost & elastic 3-tab floating pill island
└── feature/
    ├── projects/                    # ProjectsScreen, CreateProjectSheet, CloneRepoSheet, AccountSheet
    ├── weave/                       # WeaveScreen, SoraEditorHost, WeaveCompletionProvider, Diagnostics
    ├── core/                        # CoreScreen, AgentEngine, UnifiedDiffEngine, ReviewEdit, SplitView
    └── tools/                       # GitHubBuildsScreen, Issues, AiBrainKeysScreen, AppSettings
```

---

## 🔐 Security & Offline-First Design

- **Hardware-Backed Secret Storage:** All AI API keys, GitHub OAuth tokens, and Fine-Grained PATs are encrypted via native **`AndroidKeyStore` (`AES/GCM/NoPadding`, 256-bit)** with a fresh 12-byte random IV per write (`SecretVault.kt`).
- **Backup & Transfer Hardening:** `codevean_secret_vault.xml` is explicitly excluded in both `res/xml/backup_rules.xml` and `res/xml/data_extraction_rules.xml`.
- **Safe Local Endpoint Rules:** Plaintext `http://` custom AI URLs are strictly restricted to loopback/emulator hosts (`localhost`, `127.0.0.1`, `10.0.2.2`); all remote endpoints enforce `https://`.

---

## 🛠️ Tech Stack

| Layer | Technologies |
| :--- | :--- |
| **Language & UI** | Kotlin, Jetpack Compose, Material 3, Custom Spring/Canvas Animations |
| **Code Editor** | Rosemoe Sora `CodeEditor`, Custom `WeaveCompletionProvider`, `CodeDiagnosticsEngine` |
| **State & Storage** | ViewModel, Coroutines & Flow, Room, Jetpack DataStore |
| **Networking & AI** | OkHttp, Kotlinx Serialization, Gemini / OpenAI / Anthropic / OpenRouter / Custom OpenAI |
| **Auth & Cloud** | Firebase Auth (GitHub OAuth), Jetpack Credential Manager (Google Sign-In), GitHub REST & Actions API |
| **Testing** | JUnit, Kotlinx Coroutines Test (`AuthRepositoryTest`, `WeaveCompletionProviderTest`, `AppUpdateManagerTest`, `GitHubGlobalRepoSearchTest`) |

---

## ▶️ Build & Run Locally

### Prerequisites
- **Android Studio** (Ladybug or newer) with JDK 17+
- Android device or emulator running **Android 7.0 (API 24)+**

### Steps
```bash
# 1. Clone the repository
git clone https://github.com/<your-username>/codevean.git
cd codevean

# 2. (Optional) Add Firebase google-services.json in app/ for Google/GitHub OAuth
#    Note: Codevean compiles and runs fully in Offline Mode + BYOK even without Firebase!

# 3. Run unit tests
./gradlew testDebugUnitTest

# 4. Build debug APK
./gradlew assembleDebug
```

---

&lt;div align=&quot;center&quot;&gt;
  &lt;sub&gt;Designed and built by &lt;b&gt;Siddharth Mahida&lt;/b&gt; • Carbon OLED &amp;amp; Red Dot Mobile IDE&lt;/sub&gt;
&lt;/div&gt;
