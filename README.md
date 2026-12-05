# M-B CodeSpace Studio

Android-first coding workstation foundation for Android 11 and later.

## Workstation

- Kotlin and Jetpack Compose
- Minimum Android version: Android 11 (API 30)
- Application modules: `app`, `core:model`, `core:settings`, `core:designsystem`, and `feature:settings`
- Landscape-only workstation Activity
- Desktop-style editor workspace with collapsible/resizable explorer, editor, tools, and output panels
- App-private Starter Project with editable, saveable local files and multi-file tabs
- Native Sora editor with incremental highlighting, line numbers, completion, find/replace, undo/redo, and touch/IME editing
- Real static HTML/CSS/JavaScript preview in Android WebView, with project-local assets and JavaScript console output
- File-extension detection and editor syntax highlighting/completion for HTML, CSS, JavaScript, TypeScript, Python, Java, Kotlin, C, C++, and PHP
- Nested file/folder creation, rename/move, confirmed recursive deletion, ZIP import/export through Android's document picker
- Debounced auto-save with recovery copies for interrupted edits
- Local static diagnostics in the Problems panel with severity counts and conservative quick fixes
- HTML, CSS, JavaScript, TypeScript, JSON, Markdown, XML, and Kotlin file recognition
- Persistent appearance, open tabs, active file, panel selection, and panel layout
- Light, dark, and system appearance choices
- ARMv7 (`armeabi-v7a`) and ARM64 (`arm64-v8a`) native dependency filters
- GitHub device authorization, repository listing/creation, shallow clone, and
local Git status/branch/commit/history/diff/pull/push flows
- Modular AI Studio providers for OpenAI, Gemini, Anthropic, and OpenAI-compatible custom endpoints, with Android Keystore-protected user keys and per-request content review/consent
- Extension package and marketplace management with manifest/API compatibility
  checks, SHA-256 verified downloads, permission review, settings, and isolated
  per-extension storage
- Settings Update Center with daily startup checks, verified GitHub release
  manifests, extension update checks, and checksummed remote project-template
  and AI model recommendation catalogs

The workspace provides project/file management, editor tabs, bounded
cross-file content search, syntax highlighting, completion, native
selection/IME handling, find/replace, save/recovery, and
Ctrl+S/Ctrl+N/Ctrl+W/Ctrl+F/Ctrl+Z/Ctrl+Y shortcuts.
Panels adapt to narrow or short landscape windows; secondary tools open in
compact dialogs so the editor keeps its space. Project search scans at most
16 MiB total and 1 MiB per file, and returns at most 100 results. ZIP imports
are limited to 5,000 entries, 32 MiB per file, and 128 MiB total expanded data.
Editor buffers are limited to 4 MiB per file to reduce low-memory failure
risk. Larger files remain in the project archive but cannot be opened or saved
in the editor. App project folders are excluded from Android cloud backup and
device transfer; export a ZIP before uninstalling, resetting, or migrating a
device.

## Local diagnostics (Phase 2B.5)

The Problems panel analyzes currently open editor buffers locally and reports
selected markers for JavaScript/TypeScript debugger statements, TODO markers,
trailing whitespace, and malformed JSON. Findings include severity, file,
1-based line/column, and a stable rule code. Trailing-whitespace and debugger
statement rules provide conservative line-level quick fixes; the debugger fix
is offered only for a standalone statement.

Edits are analyzed after a 350 ms quiet period on a background dispatcher.
Outdated analyses are cancelled or ignored, and findings are displayed only
when their analyzed file snapshot still matches the open buffer. Saving or
reopening a file also schedules a fresh analysis. The active editor shows
severity-colored diagnostic underlines, gutter/line highlighting, and the
selected finding's details. Previous/Next Problem navigation wraps through
diagnostics in open files; selecting a Problems entry opens its file and moves
the cursor to the reported 1-based line and column. Quick fixes validate the
original source line and apply through Sora's editor text model so normal
undo/redo remains available.

These checks are lightweight heuristics, not compiler output, type checking,
a language server, or full language linting. See the
[Phase 2B.5 implementation notes](docs/phase-2b/PHASE-2B.5.md).

## Language intelligence (Phase 2B.6)

The Sora completion popup now combines language keywords with matching symbols
from the project index. Suggestions are context-filtered for imports and
member access, limited to 64 candidates, and delayed briefly so superseded
requests are ignored. Sora supplies popup selection, keyboard navigation,
acceptance, and dismissal. The editor toolbar provides Go to Definition and
Find References actions for the identifier at the caret. References appear in
the dedicated bottom-panel tab and navigate to their file and line.

The project symbol index updates asynchronously for open-buffer edits and is
bounded to 200 files, 512 KiB per indexed file, and 8 MiB total source. The
index is capped at 20,000 declarations; reference search returns at most 500
matches. It recognizes common class, function, variable, and import declarations in
Kotlin, Java, JavaScript/TypeScript, Python, C/C++, and PHP. Definition and
reference matching is syntactic/textual, not a full parser or semantic resolver;
reference results may include comments and string literals. Existing diagnostic
rules run behind the new language-provider interface; no new compiler or
language-server diagnostics are claimed.

An LSP client interface is defined as an integration seam only. There is no
JSON-RPC transport, language-server process, server download, or LSP-backed
completion, navigation, or diagnostics in this release. See the
[Phase 2B.6 implementation notes](docs/phase-2b/PHASE-2B.6.md).

## Advanced code intelligence (Phase 2B.7)

The editor adds a touch-accessible symbol Docs action that shows an indexed
declaration, its nearby line-comment documentation when available, and its
file/line location. Definition navigation prefers a matching declaration in
the current file before choosing a deterministic project result. Rename Symbol
updates bounded, complete indexed project snapshots and refuses incomplete
indexes, invalid identifiers, or a name already declared in the project.
Rename uses whole-identifier textual matching, so comments and strings may
also be changed; review the reported changes and save them before continuing.

Completion now ranks exact-case and shorter symbol matches ahead of other
candidates and includes common Kotlin, Java, JavaScript/TypeScript, and Python
built-ins. Indexing additionally recognizes common Java methods, JavaScript
arrow functions, and Python async functions. The existing References view and
diagnostic quick-fix actions remain available through the horizontally
scrollable editor toolbar and Problems panel, respectively. All intelligence
remains local, heuristic, bounded, and dependency-free; it is not a compiler,
type resolver, or language server. See the
[Phase 2B.7 implementation notes](docs/phase-2b/PHASE-2B.7.md).

## Project creation and navigation

The New Project wizard creates real app-private project trees for Empty,
Android, Kotlin, Java, Python, and Web templates. Projects may be organized
under a user-selected relative folder inside the app's `projects` directory;
this is not a shared-device filesystem path. Existing ZIP archives can be
imported through Android's document picker or an HTTPS URL, and GitHub clones
use the existing OAuth device flow. Archive sizes, paths, and expanded content
are bounded. AI Project Builder creates an empty named workspace and opens AI
Studio; generated files are only written after the provider response and paths
have been reviewed and the user explicitly confirms creation.

The main navigation includes Home, Projects, New Project, AI Studio, Source
Control, Extensions, Development, Build & Deploy, and Settings. The Update
Center is available within Settings. Current
runtime limitations are shown in Development and Build & Deploy; those routes
do not simulate shell execution or deployment.

The editor uses [Sora Editor](https://github.com/Rosemoe/sora-editor) 0.24.6,
an Android-native editor distributed under LGPL-2.1-or-later. Release
distribution must include its license and comply with the applicable LGPL
source/relinking requirements. Monaco was not selected: its upstream README
states that mobile browsers/mobile web frameworks are unsupported.

The UI does not pretend that unimplemented services work: terminal execution,
Android shell commands, Node.js, executable extensions, debugging, and
compiler and language-server diagnostics remain unavailable. Extension
packages can be imported and managed, but their contents are inert and are
never loaded or executed. Marketplace downloads require HTTPS and a catalog
SHA-256; this is integrity checking, not a publisher signature. Permission
choices are recorded but do not grant capabilities until an isolated runtime
exists. See the
[extension SDK](docs/extensions.md) for the package and catalog formats.

The first execution stage is a genuine WebView preview: project
HTML/CSS/JavaScript runs in Android's WebView renderer, only bounded local
project assets are served, external network requests and file/content access
are blocked, and no JavaScript bridge is exposed. Preview console messages are
available in the Terminal panel; it is not an operating-system shell and has
no command prompt. The `ExecutionEngine` contract defines bounded requests,
streamed output, input, stop, exit reporting, and wall-time/CPU/memory/output
limits for future process adapters, but no process adapter is enabled. An
Android-UID subprocess would have access to app-private data, while an
isolated process cannot access project files without a separately verified
broker/sandbox. Shell, Node.js, package managers, and other language runtimes
remain unsupported until isolation, resource limits, and lifecycle behavior
pass on-device validation.

The preview enforces 1 MiB per HTML entry, 2 MiB per asset, 256 resource
requests, and 16 MiB of assets per load. These are input bounds, not a memory
or CPU quota for WebView JavaScript. No Android 11 ARMv7/ARM64 device benchmark
or runtime installation/compatibility test has been performed; do not infer
production runtime support from the instrumentation test source alone. GitHub,
JGit, and AI integrations are implemented but have not been built or validated
on Android hardware in this environment. JGit's pure-Java distribution does
not itself establish Android/API or device-performance compatibility.

## GitHub and AI setup

GitHub uses the OAuth App device flow; no OAuth client secret is used or
embedded. Enable **Device Flow** in the GitHub OAuth App settings, then build
with its public client ID:

```shell
GITHUB_CLIENT_ID=Iv1.example ./gradlew assembleDebug
# or: ./gradlew assembleDebug -PgithubClientId=Iv1.example
```

The client ID is public and appears in the APK. Never provide a client secret.
The app requests `public_repo` by default; selecting private-repository access
requests the broader `repo` scope. The access token is AES-GCM encrypted with
an Android Keystore key, excluded from backup, and never stored in repository
configuration. Disconnect removes the local token; it does not remotely revoke
the OAuth grant. Revoke a grant separately in GitHub's account settings.

GitHub clones use HTTPS, one branch and shallow history. Repository browsing
uses 20-item pages. Clone is limited by GitHub's approximate size metadata
(100 MiB) and checked after download (128 MiB on disk); the metadata is not a
strict network-byte quota. LFS, submodules, SSH remotes, and repositories with
symbolic links are unsupported. Pull refuses a dirty working tree. Conflicts
are surfaced for manual editing and staging; the app does not perform an
automatic conflict resolution. Commit identity is entered by the user. Local
recovery files and `.git` metadata are excluded from the workspace and
application staging. Newly created remote repositories are empty; choose
**Set current project's origin** to connect an initialized local repository
before pushing. Existing different origins are never silently replaced.

AI Studio supports direct HTTPS API requests for OpenAI, Google Gemini, and
Anthropic Claude, plus OpenAI-compatible custom providers. Users configure
their own endpoints where applicable, models, and API keys; credentials are
encrypted with Android Keystore and are not embedded in the APK. GitHub Copilot
is listed as awaiting an approved sign-in/API integration and is not presented
as connected. Requests are non-streaming, bounded, and require a network
connection. Users can chat, generate/explain/fix/refactor code, request project
files, and edit an explicitly selected file. Context is shown for per-request
approval; AI output is untrusted, file replacements require review, and
generated files are created only after confirmation. Agent mode is a single
approved response and cannot execute commands or change files autonomously.
The user must review provider retention, billing, and privacy terms; the app
cannot verify provider policies.

## Cloud Update Center

The Update Center checks the public latest GitHub Release when the app starts
and no more than once per 24 hours; users can also check on demand. Checks use
the fixed M-B CodeSpace Studio GitHub repository. The release manifest itself
must match GitHub's published SHA-256 asset digest. APK, template catalog, and
AI provider model-catalog downloads are HTTPS-only, restricted to the same
versioned GitHub Release, size-bounded, and checked against the manifest's
SHA-256 before use.

Extension updates continue through the user's configured extension
marketplaces and the existing verified package installer. The remote project
template catalog is validated declarative data; downloading it does not create
a project or execute its contents. AI catalog updates contain supported model
recommendations only and do not replace user endpoints, provider selection, or
credentials. Neither remote catalog can install application code.

An APK is checked for its digest, package ID, and newer version before it is
handed to Android through a scoped `FileProvider` URI. Android's package
installer validates the APK signature and asks the user to approve the
installation. If the device requires permission to install from this app,
Android opens its own permission settings; Studio never silently installs an
update. The system notification is posted only if notification permission is
already granted. When it is not, the checked version and activity remain
visible in Settings. Release automation attaches `update-manifest.json`,
`project-templates.json`, and `ai-provider-catalog.json` alongside the signed
APK.

## Build

Install JDK 17 and Android SDK Platform 36 with Build Tools 36.0.0, optionally
configure the GitHub public client ID above, then run:

```shell
./gradlew assembleDebug
./gradlew lintDebug
./gradlew testDebugUnitTest
./gradlew compileDebugAndroidTestSources
./gradlew connectedDebugAndroidTest
```

The Android instrumentation tests require a connected device or emulator and
exercise enforced landscape navigation, native editor changes, nested file
operations, recovery, ZIP import/export and traversal rejection, language
recognition, WebView JavaScript execution, project creation, local Git commit/
history/recovery exclusion, OAuth/API error handling, AI consent/provider
failure handling, provider-specific Gemini/Anthropic requests, extension management navigation, Keystore credential
storage, and a compact 600 × 360 dp landscape viewport. Extension
instrumentation tests cover safe package import, permission/settings/storage
management, updates, uninstall, compatibility, unsafe paths, and marketplace
digest rejection. Unit tests cover extension version ordering plus OAuth
scope, expiry, token persistence, disconnect, and failure paths. The CI emulator
additionally runs the Activity at its available landscape display dimensions.
GitHub Actions is configured to run unit and API 30 emulator instrumentation
tests and produce debug APK artifacts. Debug artifacts are for testing, not
production distribution. Release signing is configured to use protected
environment secrets; no signing key is checked in. The signed release workflow
is gated on Android 11 ARM device sign-off and is not cleared for publication.

## Download and install

No production APK has been published yet. Once a versioned release passes the
release gates, download the signed APK from the permanent
[latest-release APK link](https://github.com/Markbruise/M-B-CodeSpace-Studio/releases/latest/download/app-release.apk)
or choose a specific version from
[GitHub Releases](https://github.com/Markbruise/M-B-CodeSpace-Studio/releases).
The complete source code remains in this repository.

On Android 11 or later, download `app-release.apk`, allow the browser or file
manager to install unknown apps when prompted, and open **M-B CodeSpace
Studio**. The workstation opens in landscape. Revoke the install permission
afterward if it is no longer needed. APK updates must be signed with the same
release key; export projects to ZIP before uninstalling or moving devices.

Versions are centrally managed in `gradle/libs.versions.toml`. JGit is pure
Java and adds JavaEWAH, SLF4J API, and commons-codec; Android compatibility,
APK impact, API 30 behavior, and performance remain unverified. Room-backed
project metadata and isolated process runtimes remain future work. JGit is
distributed under Eclipse Distribution License 1.0; audit and ship all
applicable transitive dependency notices before release.

See [the architecture specification](docs/architecture.md) for technology
decisions, validation gates, risks, and the roadmap. Current readiness
evidence, reports, installation guidance, and the release checklist are in
[docs/release-readiness/0.1.0](docs/release-readiness/0.1.0/).
