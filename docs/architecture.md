# M-B CodeSpace Studio Architecture

**Status:** Native landscape workstation, project/editor subsystem, bounded WebView preview, GitHub/JGit workflows, an opt-in AI provider adapter, and metadata-only extension package management are implemented in source; executable extensions, Android device validation, and production readiness remain outstanding.
**Scope:** Android 5.0+ (minimum API 21 target), ARMv7 (`armeabi-v7a`) and ARM64 (`arm64-v8a`). API 21 support is an explicit compatibility objective and remains unverified until CI and device tests pass.

The Phase 2 dependency baseline is centralized in `gradle/libs.versions.toml`:
AGP 9.5.0 (built-in Kotlin), Kotlin Compose compiler plugin 2.4.10, Compose
BOM 2026.06.01, Navigation Compose 2.9.8, Lifecycle 2.10.0, Sora Editor
0.24.6, JGit 7.8.1, JUnit 4.13.2, and AndroidX Test JUnit/Runner 1.3.0/1.7.0.
The Gradle wrapper is 9.8.2 with a verified distribution SHA-256. JGit's
transitive JavaEWAH, SLF4J API, and commons-codec dependencies resolve, but
Android/API compatibility and target-device performance have not been tested.
Workspace preferences currently use Android preferences; Room remains a
future project-metadata choice.

The editor and recovery store now bound each text buffer to 4 MiB and skip
oversized saved selections on restore. ZIP imports remain bounded separately;
an archive can therefore contain files that are preserved for export but are
not editable. Project trees are excluded from Android cloud backup and device
transfer to avoid silently backing up developer secrets; users must export
projects explicitly. Signed release configuration uses protected CI
environment values, while device validation remains a required publication
gate.

## 1. Product and architecture decisions

M-B CodeSpace Studio is a native Android application, not a Linux desktop distribution in a phone-shaped shell. Keep project editing, file persistence, navigation, and small supported code executions on-device. Offer cloud services for work that exceeds practical phone limits, especially Android APK builds and optional AI assistance.

| Area | Decision | Rationale / constraint |
|---|---|---|
| Host and UI | Kotlin, Android SDK, Jetpack Compose, AndroidX lifecycle and Room | Native input, accessibility and lifecycle behavior; Compose/ART has no app-specific ARM native ABI requirement. Confirm the selected AndroidX versions and min SDK in the build spike. |
| Workstation orientation | Request landscape for the workstation Activity; adapt/collapse panes if the system or window mode prevents it | Landscape is the primary coding experience, but window size and OS policy still vary. |
| Editor | Rosemoe Sora Editor 0.24.6, embedded with Compose `AndroidView`; the initial app uses a small incremental tokenizer/language adapter | Native Android input, touch selection, undo, search/replace and per-line analysis avoid WebView worker and composition issues. Sora is LGPL-2.1-or-later; ship notices and satisfy applicable relinking/source obligations. Profile memory and file-size limits on actual target devices. |
| Project files | App-private project working copies; SAF for user-selected import/export and backup | A predictable local filesystem is needed by editors and process-based tools. SAF URIs are not filesystem paths and must not be passed directly to runtimes. |
| Metadata | Room/SQLite for project index, recent files, pane state, and runtime metadata; source files remain normal files | Avoid storing large source trees/blobs in Room. |
| Terminal | `SecureExecutionService` in a separate Android process, behind an AIDL broker and an explicit capability allowlist | The separate process is not a kernel/container sandbox and shares the app UID. No runtime or shell capability is enabled. A later adapter must establish a stronger OS isolation boundary before arbitrary commands are accepted. |
| Live preview | Lazy Android WebView for local HTML/CSS/JS preview | The provider serves bounded project-local assets, blocks network/file/content access, applies a restrictive CSP, and exposes no JavaScript bridge. Preview JavaScript is genuine WebView execution, not a Node.js process. |
| GitHub | OAuth App device flow, bounded GitHub REST client, encrypted token storage, and a separate JGit local backend | Keep API authorization independent of Git implementation. Use a public client ID only; do not embed a client secret. JGit is pure Java but is not device/API/performance validated. |
| AI | Separate `AiProvider` interface with a user-configured OpenAI-compatible HTTPS adapter | On-device models are not an MVP target for 2 GB devices. Never ship a provider secret in the APK; show the exact prompt and provider and obtain per-request approval. |
| Extensions | App-private package/catalog manager with a versioned manifest, declared permissions, settings, per-extension storage, and HTTPS/SHA-256 package verification | Third-party archives remain inert. The API contract is defined, but no extension code is loaded or executed until an isolated process/capability broker is designed and validated. A catalog digest is integrity checking, not publisher authentication. |
| APK distribution | CI-built APKs, attached to GitHub Releases/Actions artifacts | A phone is a poor Android SDK/Gradle build host under the target memory/storage budget. CI signing keys must remain in protected CI secrets. |

### Technology review and verified support

“Supported ABI” means a toolchain or artifact can target that ABI; it does **not** prove acceptable performance on every device. The device matrix must include actual Android 11 ARMv7 and ARM64 phones before release claims.

| Technology | Android 11 ARMv7 assessment | Recommendation and caveats |
|---|---|---|
| Kotlin / ART | Android's supported `armeabi-v7a` ABI is 32-bit ARM. Kotlin application bytecode runs on Android ART rather than shipping a Kotlin native executable. | Use for the application. This does not make every native transitive dependency ARMv7-compatible. |
| Jetpack Compose | Compose is an Android UI toolkit, not a native per-ABI runtime. Its minimum platform/version compatibility is determined by the selected AndroidX release. | Use for workstation panels and dialogs. Verify selected dependencies, API 30 emulator/device behavior, and memory use; avoid excessive recomposition and retained off-screen panels. |
| WebView + Monaco | Monaco is a browser-based editor (MIT); its upstream README explicitly says mobile browsers/mobile web frameworks are unsupported. Android WebView adds worker, lifecycle, IME/selection, memory, and bridge concerns; Monaco workers do not work from `file://`. | Rejected for the primary mobile editor. Reconsider only if upstream mobile support changes and a device benchmark justifies it. |
| WebView + CodeMirror 6 | CodeMirror is a web editor with mobile support and an MIT license; it has no required native ABI by itself. It still pays WebView/process/bundle costs. | Viable fallback for language extensions not practical in a native editor. Lazy-load it; avoid untrusted HTML and broad JavaScript bridges. |
| Sora Editor | Android-native code editor; 0.24.6 provides incremental analysis, completions, search/replace, undo/redo and native text input. Its AAR requires compile SDK 36 and does not add an ABI-specific native library. | Integrated through `AndroidView` with lightweight syntax and keyword completion for the eight requested extensions. LGPL-2.1-or-later notice and distribution compliance remain release gates. Benchmark large files, accessibility, IME and memory on ARMv7/ARM64 devices. Version 0.24.7 was not selected because its AAR requires unavailable compile SDK 37. |
| JGit | Pure-Java Git implementation, currently pinned to 7.8.1 with JavaEWAH, SLF4J API, and commons-codec transitive dependencies; upstream JGit is under Eclipse Distribution License 1.0. No ABI-specific native library is declared. | Integrated for local and HTTPS GitHub operations; Android/API behavior and performance are unverified. Shallow single-branch clones, repository-size preflight, local post-download size check, and explicit unsupported LFS/submodule/symlink cases limit scope. Audit transitive licenses/notices before release. |
| Android `ProcessBuilder` / system shell | Process creation is an Android/JVM facility, not an ABI-dependent editor feature. The exact executable/command set and restrictions vary by Android build. | A real process is possible, but `/system/bin/sh` is not a portable development toolchain. Verify launch, PTY, termination, working directory and app UID behavior on API 30 ARM devices before treating it as supported. |
| Termux packages | Termux documents support for Android 7+ and publishes Android/CPU-specific app/package artifacts; its package collection is not one universally compatible runtime. Its documented bootstrap footprint is roughly 120–180 MB depending on APK distribution. | Optional external ecosystem or later runtime-provider study, not a default bundled dependency. App-private Studio files are not automatically accessible to another app. Review each package ABI/API/license. Termux itself and package licenses vary; app integration is not equivalent to redistributing it. |
| PRoot | Termux PRoot is an Android-oriented `ptrace`-based chroot-like tool. | Not a security sandbox and not a lightweight way to make desktop Linux builds work. Do not use it to imply kernel/container isolation or host-Linux compatibility. |
| Chaquopy Python | Current Chaquopy docs specify minSdk 24 and `armeabi-v7a` for Python 3.11 and older; Python 3.12+ is 64-bit only. Android 11/API 30 meets the stated minSdk. Each ABI adds several MB, before packages. | Candidate optional Python executor for ARMv7 only with Python <=3.11, tested package allowlist, and ABI splits. It embeds Python in the app; it is not a shell or arbitrary `pip` environment. Confirm license, package compatibility, startup time and memory before enabling. |
| APK build | Android Gradle/SDK builds can target multiple ABIs, but the SDK/build toolchain and project dependencies consume substantial storage and memory. | Remote GitHub Actions is the default. Do not promise arbitrary local APK builds on a 2 GB phone. |

The Android NDK officially lists both `armeabi-v7a` and `arm64-v8a`; the ABI decision does not certify third-party binaries. Build ABI-specific CI artifacts and inspect every shipped `.so` for the expected ABI. Prefer ABI APK splits/App Bundles where the distribution channel permits them.

### Sources checked

- [Android NDK ABI guide](https://developer.android.com/ndk/guides/abis)
- [Jetpack Compose setup](https://developer.android.com/develop/ui/compose/setup-compose-dependencies-and-compiler)
- [Android Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files)
- [Android 11 storage restrictions](https://developer.android.com/about/versions/11/privacy/storage)
- [Android WebView guide](https://developer.android.com/develop/ui/views/layout/webapps/webview)
- [Monaco Editor](https://github.com/microsoft/monaco-editor) and [license](https://github.com/microsoft/monaco-editor/blob/main/LICENSE.txt)
- [CodeMirror](https://codemirror.net/6/)
- [Sora Editor README and license](https://github.com/Rosemoe/sora-editor)
- [Termux app README](https://github.com/termux/termux-app) and [Termux packages](https://github.com/termux/termux-packages)
- [Termux PRoot](https://github.com/termux/proot)
- [Chaquopy Android documentation](https://chaquo.com/chaquopy/doc/current/android.html)
- [Android process lifecycle](https://developer.android.com/guide/components/activities/process-lifecycle) and [foreground services](https://developer.android.com/develop/background-work/services/foreground-services)
- [GitHub OAuth app guidance](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/creating-an-oauth-app)
- [GitHub OAuth device flow](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps/authorizing-oauth-apps#device-flow)

## 2. Runtime and trust boundaries

### Local by default

- Workspace UI, project metadata, editor buffers, save/recovery, file tree, and SAF import/export.
- Local static preview of project HTML/CSS/JS.
- Small supported executions only after a runtime provider passes ABI/device validation.
- Git working tree operations once a local Git backend is selected and verified.

### Optional remote work

- Android Gradle builds and APK signing/distribution through GitHub Actions.
- AI requests to a user-selected provider after explicit consent and context review.
- Future remote development containers, only as a separate opt-in product with clear network, billing, data-retention and credential boundaries.

Remote execution is never silently substituted when local execution fails. Show where code runs, what files are uploaded, and whether a network/provider is required. Never claim offline support for remote builds or AI.

### Security boundaries

- Treat project source, imported repositories, preview content, terminal commands and AI output as untrusted.
- Keep projects under app-private storage. SAF access is a user grant, persisted only as platform-granted URI access where supported.
- The remote `:execution` process is a separate Android process but is **not** a security sandbox and shares the app UID with the normal app process. Arbitrary commands are not launched there. The private AIDL service rejects every unsupported capability and verifies same-UID callers. Project-file operations require an in-memory, expiring, session-bound grant and canonical project-relative paths; denied, expired, revoked, and traversal requests fail closed. Execution sessions are bounded to request limits and lifecycle states, with cancellation, timeout, output truncation and process-death recovery modeled explicitly. No shell/PTY or language runtime is enabled until a stronger isolation boundary and enforceable OS resource controls pass API 21/API 30 and ARMv7/ARM64 validation.
- Preview WebView: only explicitly selected project HTML and allowlisted local assets are served, with 1 MiB HTML, 2 MiB per asset, 256 requests and 16 MiB aggregate asset limits. Hidden files and other extensions are not available. External requests/navigation are blocked; file/content access and DOM storage are disabled; a CSP is injected; no JavaScript bridge is exposed. JavaScript runs in Android WebView's renderer, remains untrusted, and can still consume resources; the renderer-unresponsive callback is a recovery mechanism, not a hard CPU/memory quota.
- OAuth: the implementation uses the OAuth App device flow and a public client ID; there is no client secret in the APK. `public_repo` is the default scope; access to private repositories is an explicit choice that requests broader `repo` access. Tokens are AES-GCM encrypted using Android Keystore and excluded from backup. Disconnect removes the local token only; users must separately revoke the OAuth grant in GitHub settings. Never write tokens to logs, repository URLs, or project files.
- AI: the implementation sends only manually pasted context to a user-configured HTTPS endpoint. A confirmation dialog shows the provider and exact system/user messages before each send. No automatic whole-repository upload, secret redaction, source modification, or command execution is implemented; users must review and curate context and review provider privacy, retention, and billing terms.
- Extensions: package archives are bounded and path-checked, stored privately without extraction, and never dynamically loaded. Marketplace downloads require HTTPS, no redirects, an 8 MiB package limit, a catalog SHA-256 match, and an embedded manifest identical to catalog metadata. The user manages enablement and permission choices, but those choices confer no runtime capabilities. No publisher signature or marketplace moderation is provided; only add catalogs whose operators you trust.
- Release workflow: secrets only in protected release environments; fork/PR builds never receive signing credentials.

### Integration configuration

- GitHub: create an OAuth App, enable its **Device Flow** setting, and provide only its public client ID using `GITHUB_CLIENT_ID` or `-PgithubClientId=...` at build time. The value is validated before it is added to generated `BuildConfig` and is not a secret. Do not set or distribute an OAuth client secret. The default authorization scope is `public_repo`; private access is a user-selected `repo` scope. OAuth grant revocation is not exposed by the app; disconnect clears local encrypted credentials.
- AI: the user enters an HTTPS OpenAI-compatible chat-completions endpoint, model, and API key in the AI panel. The endpoint and model are ordinary app preferences; the key is encrypted with Android Keystore and excluded from backup. The app does not configure a vendor account, provide a key, or promise offline operation. Each request requires explicit approval of the provider and exact messages.
- HTTP behavior: GitHub REST pages contain 20 repositories, response bodies are capped at 1 MiB, and requests have connect/read timeouts. AI input is capped at 16,000 characters, output at 64,000 characters, and requests are non-streaming. These are app-side payload bounds, not provider rate, billing, privacy, or retention guarantees.

## Phase 3: Cloud Update Center

The Update Center lives inside Settings and is owned by an app-level
`UpdateCenterRepository`; it does not replace GitHub OAuth/API integration,
extension package management, project creation, or AI Studio. On app startup,
it checks the fixed public GitHub Releases `latest` endpoint at most once per
24 hours. Users can force a check from Settings. Check status and the bounded
30-entry event history are stored in app-private files. An update-available
notification is posted only when Android notification permission is already
granted; Settings remains the in-app status surface if it is not.

Trust and validation sequence:

1. Fetch release metadata from the fixed GitHub API URL over HTTPS. Accept only
   a stable, non-draft release with a `vMAJOR.MINOR.PATCH` tag.
2. Locate the one `update-manifest.json` asset at the exact expected GitHub
   repository/release path and verify it against GitHub's published SHA-256
   asset digest before parsing it.
3. Accept only the fixed asset names (`app-release.apk`,
   `project-templates.json`, and `ai-provider-catalog.json`), numeric
   MAJOR.MINOR.PATCH versions, bounded response sizes, and 64-character
   SHA-256 digests. Release downloads are restricted to the same repository
   and version; redirects are limited to HTTPS GitHub release-content hosts.
4. Verify each downloaded asset against the manifest digest before use. The
   template catalog accepts bounded text files with safe relative paths and
   `remote-` IDs; data is inert until the user creates a project from a
   selected template. The AI catalog only updates model recommendations for
   existing first-party providers. It cannot change endpoints, credentials,
   or the selected provider.
5. Extension updates use the existing configured HTTPS catalogs and
   SHA-256/package-manifest validation. They remain inert; no extension code
   is executed.
6. APK installation first checks the digest, package ID, and newer version.
   The scoped `FileProvider` URI is then handed to Android's package
   installer after a direct user action. Android performs the package
   signature check and requires user approval. Studio never unpacks, loads,
   or executes arbitrary update code itself.

The signed-release workflow generates `update-manifest.json` from the exact
release APK and catalog digests, and uploads the manifest/catalogs as GitHub
Release assets. The release API's manifest digest is the trust anchor for
manifest integrity; TLS and the fixed repository establish the remote source,
not independent publisher-key signing. A same-key signing check is ultimately
enforced by Android's package installer. The update mechanism has not been
validated on physical Android hardware; a release should verify install
permission UX, signature-mismatch rejection, notifications, and low-storage
failure behavior before production use.

## 3. Modular architecture and interfaces

Use a single Android app initially with Gradle modules split by stable ownership boundaries. Add modules only when implementation warrants them; the package layout below is a target, not a requirement to create empty modules.

```text
app/
  src/main/                 Application, Activity, manifest, app wiring
core/
  model/                    Project, document, runtime and error types
  common/                   Dispatchers, result/error conventions, logging redaction
  storage/                  Project filesystem, SAF gateway, Room metadata
  editor-api/               EditorEngine and document-session contracts
  runtime-api/              RuntimeProvider, process and capability contracts
  github-api/               GitHubService and auth contracts
  preview-api/              PreviewProvider contract
data/
  projects/                 Project and document repositories
  github/                   GitHub API/auth implementation
  git/                      Local Git backend (selection gated by prototype)
  runtime-android/           Android process/PTY adapter
  runtime-python/            Optional Python adapter (Chaquopy candidate)
  preview-webview/           Sandboxed local WebView implementation
feature/
  workspace/                Landscape workspace shell and panel state
  explorer/                  Tree, create/rename/delete/import/export
  editor/                    Tabs, buffers, save/recovery UI
  terminal/                  Terminal UI and session controls
  preview/                   Preview pane and reload/error states
  github/                    Sign-in, repository and Git operations
  settings/                  Workspace/runtime/accessibility settings
  ai/                        Provider-independent assistant UI
```

```text
Compose screen/ViewModel
   | use cases (project, editor, run, preview, GitHub, AI)
   +-- ProjectRepository ---- ProjectFileStore + SAF gateway + Room metadata
   +-- EditorEngine --------- native editor adapter; document session/buffer API
   +-- TerminalService ------ TerminalSession; process/PTy backend; RuntimeProvider
   +-- PreviewProvider ------ bounded WebView implementation (lazy lifecycle); static project preview is available
   +-- GitHubService -------- OAuth/GitHub API client
   +-- GitRepository -------- local clone/status/commit/pull/push backend
   +-- AiProvider ---------- remote provider adapter (opt-in)
```

Contracts should return typed results/errors, expose cancellable work, and stream progress/output using `Flow`/suspend functions. The UI must not depend on Sora, WebView, JGit/libgit2, a model vendor, or a terminal implementation directly.

Important interface responsibilities:

- `ProjectRepository`: create/open/list project; resolve document IDs to app-owned files; rename/move/delete with explicit conflict handling.
- `DocumentStore`: read/write bytes or text, atomic save, file size/type metadata, and recovery checkpoints. Keep editor buffer dirty state separate from persisted state.
- `EditorEngine`: attach/detach document session, apply edits, selections, diagnostics and language configuration. Save remains owned by `DocumentStore`.
- `TerminalService`: start a real process in an approved project directory; stream stdout/stderr; send input; resize PTY; stop/kill; report exit code and capabilities. A shell provider advertises exactly which commands/runtimes it supports.
- `RuntimeProvider`: capability discovery and execution with explicit entry point, arguments, working directory, environment allowlist, cancellation and output. Never expose a pretend successful result.
- `PreviewProvider`: accept a project entry point, provide loading/ready/error state, reload and release resources when hidden.
- `GitHubService`: OAuth device lifecycle, list/create repositories, and remote metadata. `GitRepository` handles local JGit operations separately, including branches, status, commits, history, diff, pull/push, and conflict staging.
- `AiProvider`: send explicit user-provided context to a configured provider and return display-only text; do not apply or execute output implicitly.
- `ExtensionApi`: versioned contract for an enabled extension, permission checks, and bounded extension-private key/value storage. The current host only exposes its management contract; a future runtime must broker every project, network, terminal, GitHub, and AI operation and reject requests without user-approved capability grants.

### Workspace and persistence behavior

The workstation Activity requests landscape and provides a top action bar; collapsible explorer on the left; editor as the largest region; optional preview/tools on the right; and a resizable/collapsible terminal/output panel below. On narrow or short windows, secondary panels move to dialogs rather than compressing the editor below its usable minimum. The editor uses Sora's Android view lifecycle and native IME/touch selection, and recognizes HTML, CSS, JavaScript, TypeScript, JSON, Markdown, XML and Kotlin. Project files are nested app-private paths with create/rename/move/delete operations. SAF import/export uses ZIP streams; import rejects traversal/reserved paths and caps expanded archives at 128 MiB total, 32 MiB per file, and 5,000 entries. Dirty buffers are recovery-journaled and debounced to file auto-save. File metadata and workspace preferences still need a Room migration as the project manager expands.

The WebView provider loads HTML and local CSS/JavaScript/image/font assets, captures browser-console output, and blocks non-local navigation and network access. The Terminal panel shows those genuine JavaScript console messages but is not a shell and accepts no OS commands. Node.js, shell/PTY, package managers, and all other language process runtimes remain unavailable. Execution request/session interfaces are defined for bounded future process adapters; UI presence or an interface is not a claim that a native runtime is installed or supported.

The GitHub panel implements device authorization, repository listing/creation, and shallow HTTPS clone. Newly created remotes are empty; a user can set an initialized local repository's origin to a listed GitHub repository, but a different existing origin is never silently replaced. Local Git initializes repositories and exposes status, branches, checkout, commit, history, combined staged/unstaged diff, pull, push, and manual conflict staging. It restricts remotes to credential-free HTTPS `github.com` URLs, keeps OAuth credentials in memory for Git transport, adds `.recovery` exclusions, disables repository hooks, and hides `.git` metadata from project file operations. Clone uses GitHub's approximate size field for a 100 MiB preflight and checks the downloaded tree against 128 MiB; the preflight is not a strict transfer quota. LFS, submodules, SSH, symlink-bearing repositories, multiple remote hosts, and large repositories are unsupported. The device/API and memory/CPU behavior of JGit is not yet validated.

The AI panel provides explain, generate, fix, refactor, documentation, terminal-error, and project-planning tasks using manually entered text only. It requires a configured HTTPS OpenAI-compatible endpoint, stores the user key with Android Keystore-backed encryption, and requires fresh confirmation of the exact request for each call. Requests are bounded and non-streaming; provider failures are shown. It does not automatically access project files or apply generated output. Provider privacy/billing policies are not validated by the app.

The preview source includes an instrumentation test that loads project HTML in a real Android WebView and checks for its JavaScript console output and local asset routing. This test has not been run in the current environment. No Android 11 ARMv7/ARM64 handset has been benchmarked; WebView byte/request limits do not enforce a CPU or renderer-memory quota. Runtime support must not be claimed until installation, execution, stop/timeout behavior, security boundaries, and CPU/memory use have been verified on actual target devices.

Use app-private project storage as the canonical working tree. SAF provides user-directed import/export/backup and selection of external locations. Import/export is explicit and reports failures; do not imply that a SAF cloud provider is always mounted or offline. Use atomic save/rename where the filesystem permits, recovery journals for dirty buffers, and bounded cache cleanup. Ask before deleting project data. Recursive item deletion is explicitly confirmed in the current UI.

## 4. Recommended MVP and progressive roadmap

### Stage 0 — validation spikes (release blocker)

1. Establish Gradle/Compose builds at API 21 and current API levels, plus `armeabi-v7a` and `arm64-v8a` APKs.
2. Benchmark Compose + Sora on an actual 2 GB ARMv7/API 30 device: cold start, 1 MiB file open/edit, IME/selection, process death recovery, memory and APK size. Review Sora LGPL-2.1 obligations and transitive licenses.
3. Prove an actual PTY child process starts, accepts input, streams output and exits on API 30 for both ABIs. Record exact shell commands available. If this fails, evaluate a small bundled shell/runtime or make the unsupported terminal capability explicit; do not fake a terminal.
4. Test WebView preview lifecycle and memory on the same hardware.
5. Validate the integrated JGit implementation for clone, status, commit, push/pull, credential handling, API 30, and both ABIs. Review dependency licenses, APK size, and performance before release.
6. Confirm the release channel, signing ownership, and whether ARMv7 remains a supported product tier.

### MVP — useful offline workspace

- Landscape workspace with collapsed/resizable panels and accessible touch/keyboard controls.
- Project creation, reopen, file tree, create/rename/delete, editor tabs, syntax highlighting, autosave/recovery, SAF import/export.
- Working terminal only for the verified command set; clear runtime capability label and process stop control.
- Static local HTML/CSS/JS preview in a lazily created WebView with an empty state and load errors.
- GitHub authorization/repository browse and local Git operations are present in source but remain a release gate until Stage 0 validates the backend on the Android/API/ABI matrix. Clearly label unvalidated features and retain explicit error states.
- No local Android APK compiler, Android emulator, bundled Linux distribution, or on-device LLM.

### Progressive roadmap

1. **MVP hardening:** device matrix, crash/recovery, large-project limits, screen readers/keyboard, robust conflict/error states, licensing/SBOM.
2. **Runtime packs:** opt-in downloads for specifically tested lightweight interpreters/tools, signed manifest, per-ABI/version checks, storage quotas, offline status. Python is a candidate via Chaquopy <=3.11 on ARMv7; do not promise arbitrary native Python packages.
3. **GitHub collaboration hardening:** device matrix, short-lived or revocable credentials where supported, repository permission review, LFS/submodule strategy, PR creation/review links, and richer conflict resolution.
4. **Remote APK builds:** reusable GitHub Actions workflow, build status/artifact UI, ABI splits, signing setup guide and reproducible release metadata.
5. **AI assistance hardening:** more provider adapters, optional file/selection context after explicit review, secret-redaction assistance, diff review and safe patch application; no implicit command execution.
6. **Remote dev workspace (optional):** separate service and threat model; only after local-first MVP has reliability data and remote costs/privacy are designed.

## 5. Project folder structure

```text
.
├── app/
├── core/
│   ├── common/
│   ├── model/
│   ├── storage/
│   ├── editor-api/
│   ├── runtime-api/
│   ├── preview-api/
│   └── github-api/
├── data/
│   ├── projects/
│   ├── runtime-android/
│   ├── runtime-python/       # optional
│   ├── preview-webview/
│   ├── github/
│   └── git/
├── feature/
│   ├── workspace/
│   ├── explorer/
│   ├── editor/
│   ├── terminal/
│   ├── preview/
│   ├── github/
│   ├── ai/
│   └── settings/
├── build-logic/              # only if convention plugins become useful
├── gradle/
├── .github/
│   └── workflows/
└── docs/
    ├── architecture.md
    ├── runtime-support.md
    └── release-signing.md
```

## 6. Implementation order and build/test plan

### Implementation order

1. Stage 0 spikes and written decisions; do not begin full feature implementation before the editor, PTY, storage and Git risks are resolved.
2. App shell, landscape/adaptive layout, design tokens, lifecycle/state restoration.
3. Private project storage + Room metadata + SAF import/export; test interruption and permission revocation.
4. Editor integration, document sessions, atomic save and recovery.
5. Terminal/runtime foundation with real process/PTY, explicit capabilities, cancellation and failure reporting.
6. Static preview as a separate lazy feature.
7. GitHub auth/API and JGit implementation, followed by API 30/ABI validation.
8. Remote APK build workflow and artifact UI.
9. Optional AI provider, privacy/consent UX and patch review.
10. Cloud Update Center: fixed GitHub Releases discovery, checked manifest and
    assets, verified extension/template/provider metadata updates, Android
    user-approved APK handoff, startup check throttling, notifications, and
    persisted update history.

### GitHub Actions gates

- **Pull request:** pinned JDK/Gradle/Android SDK; formatting/lint/static analysis; unit tests; Android lint; dependency/license and secret scans; debug builds for `armeabi-v7a` and `arm64-v8a`. No signing keys or production credentials in pull-request jobs.
- **Emulator integration:** API 21, API 30 and a current supported API image for startup, navigation, storage, editor, process execution, WebView and accessibility smoke tests. Emulator CPU ABI does not validate ARM native artifacts.
- **ABI packaging:** inspect APK/AAB contents and assert every `.so` is present for the intended ABI; run `apkanalyzer`/bundle checks; record artifact and dependency sizes.
- **Device verification:** release candidate runs on physical Android 5/API 21 ARMv7 and ARM64 devices, plus newer Android devices, including a ~2 GB RAM profile; test process death, low storage, network loss and background/foreground transitions. Do not mark the ARMv7 matrix green using only x86_64 emulator tests.
- **Release:** protected environment, least-privilege signing secrets, signed APK splits/AAB as appropriate, checksum/SBOM/license notices, and GitHub Release/Actions artifact. Never publish a debug/test-key APK as a production release.

Tests should include unit tests for OAuth scope/expiry/credential lifecycle and capability/error mapping; instrumentation tests for GitHub HTTP formatting/errors, AI consent/provider failures, Keystore storage, local Git commit/history/recovery exclusion, SAF grant/revoke, editor save/recovery, preview teardown, and orientation/layout; and on-device performance/memory tests. Tests for terminal/runtime must launch a real process, not a mocked “successful run.”

## 7. Risk register

| Risk | Severity | Mitigation / release gate |
|---|---|---|
| 2 GB RAM causes process death, editor stalls or WebView OOM | Critical | Lazy-load preview/runtime, cap open tabs and document size, dispose hidden views, profile PSS and frame timing on target hardware; save/recover state continuously. |
| ARMv7 native dependency missing or unsupported | Critical | ABI inventory in CI, split builds, test on physical ARMv7/API 30; don't infer support from ARM64 or emulator. |
| Terminal is mistaken for a full Linux development environment | Critical | Capability manifest and tested command list; make no compiler/package-manager promise without verified binaries, license review and runtime lifecycle support. |
| Android kills long-running child processes / battery restrictions | High | Tie foreground execution to visible user-initiated work and an ongoing notification where required; cancellation/recovery; never rely on a background process surviving. |
| SAF URI is inaccessible to runtime or provider goes offline | High | App-private canonical working copies, explicit staged import/export, persist/revalidate URI grants, handle cloud provider/network failures. |
| Arbitrary project code executes with app UID and network permission | Critical | Explain trust boundary, explicit run action/stop control, least exposed environment, no false sandbox claim; do not auto-run AI output. |
| WebView content can access native bridge or local files | Critical | No bridge for project JS; restrict file/content access and navigation; use local content only; test hostile navigation and teardown. |
| Git credentials leak or permissions are too broad | Critical | No embedded client secret, public-repository scope by default, explicit private-repository scope, Keystore protection, no token in remote URLs, and documented local-only disconnect semantics. |
| AI leaks proprietary source or secrets | High | Provider is disabled until configured; send manually pasted context only after request-specific approval, disclose provider, and require users to curate sensitive context and review responses. |
| Malicious or compromised extension marketplace supplies a package | Critical | Packages remain inert, downloads are HTTPS and digest-checked, package sizes and paths are bounded, permissions default to denied, and catalog owners are user-selected. Do not execute packages until publisher authentication, process isolation, capability brokering, and device tests are complete. |
| Python/runtime adds excessive APK/storage footprint | High | Optional ABI-specific download/feature, pinned signed manifest, disk budget, API and package allowlist; quantify base and incremental size. |
| LGPL/GPL or package licensing obligations are missed | High | Sora LGPL-2.1 review; per-Termux-package and native runtime license inventory; legal review before redistribution; ship notices/source obligations. |
| Android SDK builds on-device exceed available memory/storage | High | Remote CI build as supported path; local build is explicitly experimental and outside MVP acceptance. |
| Orientation / window mode conflicts reduce editor space | Medium | Landscape request plus adaptive panels; test external displays, split-screen and OEM behavior; retain accessible route to all tools. |

## 8. Acceptance criteria

These are release gates to measure, not claims that the current repository meets them:

1. A clean checkout builds debug and release candidates for `armeabi-v7a` and `arm64-v8a`; CI verifies each native library's ABI and release signing is separate from PR builds.
2. App installs and runs on physical Android 5/API 21 and newer ARMv7 and ARM64 devices. ARMv7 support is not declared until the full required feature path passes there.
3. Workstation launches in landscape when allowed; at narrow widths the explorer/preview/terminal collapse or resize while the editor remains usable and every action is reachable by touch, keyboard and accessibility services.
4. Project create/open/edit/save/reopen and SAF import/export persist real file contents; interrupted writes recover without silently replacing newer files.
5. Editor offers syntax highlighting, normal selection/IME/undo, dirty-state indication, save errors and recoverable state after process death.
6. Terminal output is from a real process; input, non-zero exit status, cancellation and unsupported commands are represented truthfully. No “run succeeded” state without an exit result.
7. Preview renders a local sample project, exposes loading/empty/error states, cannot call native code through project-controlled JavaScript, and releases its WebView when closed.
8. GitHub operations use user-authorized access; local Git workflows report network/auth/conflict errors and do not lose uncommitted changes.
9. Low-memory/background/foreground transitions do not lose saved files; long-running work explains whether it continues, is cancelled, or needs a foreground notification.
10. Release evidence records measured cold start, editor typing/frame behavior, PSS with editor-only and preview-open, base APK size and optional runtime download size on the lowest supported device. Product targets are set from those measurements before beta; they are not guessed here.
11. CI runs unit, lint, dependency/license, emulator and ABI packaging checks; physical ARM testing remains a release gate rather than an emulator assumption.
12. No API key, GitHub token, signing secret or user code is logged or embedded; source uploads to AI/remote execution are opt-in and described at the point of use.
13. Extension package imports and marketplace downloads reject malformed/incompatible manifests, unsafe archive paths, oversized data, unverified digests, and unrequested permission grants; installed package data is excluded from backup. No external package code is executed.
14. Update checks use the fixed GitHub Releases repository, validate manifest and asset checksums, reject unsupported catalog schemas and unsafe template paths, and hand native APK installation to Android with explicit user approval.
