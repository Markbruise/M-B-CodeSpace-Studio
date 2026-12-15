# Beta Readiness Audit — 2026-12-15

**Repository:** `Markbruise/M-B-CodeSpace-Studio`  
**Audited ref:** `main` at `ab10b4c4667a1824e3a926d436a5f59f2623252e`  
**Audit branch:** `audit/beta-readiness-2026-12-15`  
**Target:** limited public beta  
**Decision:** **NO-GO for public distribution today; proceed with controlled beta preparation.**  
**Publication authority:** owner approval required. This audit does not authorize a release, tag, signing, or publication.

## 1. Executive summary

The repository is a substantial Android-first coding-workstation foundation. The current main branch builds in CI, unit tests pass, and Android API 21 and API 30 emulator smoke/instrumentation jobs pass on the audited merge commit. These are meaningful improvements, but they do not establish a production-ready or public-beta-ready app on physical ARM devices.

The most important distinction is between implemented, intentionally unavailable, and unverified functionality:

- **Implemented in source:** native Kotlin/Compose workspace, Sora editor, app-private project/file management, bounded WebView preview, GitHub device-flow integration, local Git operations, opt-in AI provider adapters, encrypted credential storage, and metadata-only extension management.
- **Intentionally unavailable:** OS shell/terminal commands, Node.js and other language runtimes, debugging, executable third-party extensions, and autonomous AI command execution. The UI/documentation state these limitations rather than simulating functionality.
- **Not yet verified:** physical Android 11 ARMv7/ARM64 installation and performance, low-memory behavior on the 2 GB target, release signing and signed release install, dependency vulnerability review, and complete third-party licensing notices.

A debug APK workflow succeeds. There is no GitHub Release published and the repository README says no production APK has been published.

## 2. Verified repository and CI state

### Repository

- Default branch: `main`
- Audited commit: `ab10b4c4667a1824e3a926d436a5f59f2623252e`
- PR #16 is merged.
- Three older PRs remain open: #1, #2, and #4.
- No GitHub Releases are currently published.
- The repository tree contains six workflows: Android smoke, artifact publication, build validation, debug APK, signed release, and unit tests.

### Fresh CI runs on audited main commit

| Workflow | Result | What it proves |
|---|---|---|
| Android API compatibility and workspace instrumentation | Passed | API 21 x86 and API 30 x86_64 emulator jobs completed |
| Build Validation | Passed | `check lintDebug assembleDebug assembleAndroidTest` completed |
| Unit Tests | Passed | Debug unit-test workflow completed |
| Debug APK Build | Passed | Debug APK assembled and uploaded as an Actions artifact |

These are CI emulator/build results. They are **not** physical ARM device validation, signed-release validation, or performance measurements.

## 3. Release-blocking findings

### P0 — Signed release workflow contains contradictory hard-coded checks

**Files:** `.github/workflows/release.yml`, `app/build.gradle.kts`, `gradle/libs.versions.toml`

The current Gradle configuration declares `minSdk = 21` and ABI filters:
`armeabi-v7a`, `arm64-v8a`, `x86`, and `x86_64`.

The signed release workflow later requires:
- `sdkVersion:'26'` in the APK badging output; and
- an exact source line containing only `armeabi-v7a`, `arm64-v8a`, and `x86_64`.

Those assertions contradict the current app configuration. Therefore, once earlier release gates are satisfied, the workflow is expected to fail at its own manifest/ABI verification step. The checks should be made configuration-driven and should verify the intended beta support policy, rather than hard-coding values that disagree with Gradle.

**Action:** decide and document the beta minimum Android version and ABI support; align Gradle, release verification, README, and installation guidance; add a workflow test or preflight validation that catches drift before a tag is pushed.

### P0 — Release signing and protected release environment are not demonstrated

**Files:** `.github/workflows/release.yml`, `docs/release-readiness/0.1.0/release-checklist.md`

The release workflow requires the protected `production-release` environment, `PRODUCTION_DEVICE_VALIDATION=passed`, a public `GITHUB_CLIENT_ID`, and signing secrets. The checklist says the keystore must be generated and backed up securely outside the repository. The audit cannot inspect secret values and does not assume that they are configured.

**Action:** owner configures and verifies the protected environment and signing secrets through GitHub settings. Never commit a keystore, encode secrets in source, or paste secret values into chat. Keep the production-device sign-off unset until device evidence exists.

### P0 — Physical-device and low-memory validation is outstanding

**Files:** `docs/release-readiness/0.1.0/compatibility-report.md`, `performance-report.md`, `release-checklist.md`

Current CI covers x86 API 21 and x86_64 API 30. It does not prove ARMv7/ARM64 behavior, Android 11 physical device compatibility, 2 GB RAM performance, battery/thermal behavior, or installation/update behavior on actual target phones.

**Action:** install and exercise a candidate beta on at least one physical Android 11 ARMv7 device around 2 GB RAM and one ARM64 device. Record cold start, editor, save/recovery, preview, import/export, Git, background/foreground, low storage, offline behavior, crashes/ANRs, and memory/thermal observations. Do not set the device sign-off variable before this is reviewed.

### P1 — Git clone size limit is enforced after download

**File:** `app/src/main/java/com/markbruise/codespace/GitRepositoryManager.kt`

The clone path checks GitHub's repository-size metadata before cloning, but the 128 MiB local disk-size check occurs only after JGit has completed the transfer. The metadata is approximate and cannot enforce a hard transfer/disk quota. This is explicitly documented in the security report.

**Action:** implement an enforceable transfer/object/disk budget with cancellation and cleanup, or remove/disable remote clone from the beta capability set until that is available. Test interrupted and low-storage clones.

### P1 — Dependency and license clearance is incomplete

**Files:** `README.md`, `docs/architecture.md`, `docs/release-readiness/0.1.0/security-report.md`

Sora Editor is identified as LGPL-2.1-or-later; JGit and transitive dependencies require notices and Android/API review. The release checklist explicitly requires a dependency vulnerability review and complete third-party notices. No completed scan or final notices inventory was verified in this audit.

**Action:** generate a dependency inventory/SBOM, run vulnerability and license checks, include required notices and comply with Sora's applicable LGPL source/relinking obligations. Review the results rather than treating a clean build as license/security clearance.

### P1 — Security review is static, not dynamic

**File:** `docs/release-readiness/0.1.0/security-report.md`

The report explicitly says no dynamic penetration test, dependency vulnerability scan, or hardware assessment was run. Existing controls include Keystore-backed credentials, opt-in AI consent, bounded HTTP responses, ZIP traversal protections, HTTPS restrictions, and a WebView with no JavaScript bridge. Those controls are positive evidence, not a security certification.

**Action:** perform focused tests for OAuth token lifecycle, credential backup/exclusion, archive traversal and decompression limits, Git remote validation and clone cancellation, WebView navigation/network restrictions, update-manifest integrity, and AI prompt/context disclosure.

## 4. Product scope and user-facing truthfulness

| Capability | Current audited status | Beta treatment |
|---|---|---|
| Native editor, tabs, undo/redo, highlighting | Implemented in source; emulator coverage exists | Include after physical device smoke tests |
| Local projects and file management | Implemented with bounded storage/import paths | Include; verify recovery and export |
| HTML/CSS/JS preview | Real WebView preview with bounded local assets | Include with clear limits; profile untrusted JS |
| GitHub OAuth/device flow and repository browsing | Implemented in source; tests include fake transport | Live device authorization and real repo operations still need manual beta validation |
| Local Git status/branch/commit/history/diff/pull/push | Implemented through JGit | Verify on physical devices; disclose unsupported LFS/submodules/SSH/symlinks |
| AI assistance | User-configured OpenAI, Gemini, Anthropic, and compatible providers; user supplies credentials | Optional; disclose provider billing, retention and privacy. Do not promise free AI |
| GitHub Copilot | Awaiting approved sign-in/API integration | Do not market as connected |
| Terminal / OS shell / Node.js / runtimes | Not implemented; requests are explicitly rejected | Keep clearly labelled unavailable |
| Debugger | Not implemented | Do not advertise as working |
| Extensions | Package/catalog management, manifests, settings and storage; package code remains inert | Call this extension package management, not executable plugin support |
| AI agent autonomy | One approved response; no command execution or autonomous file changes | Disclose approval boundary |

The complete feature list and limitations are in the README and architecture document. Do not remove truthful limitation messaging to make the beta appear more complete.

## 5. Open pull requests and branch hygiene

PR #1 and PR #2 contain earlier editor diagnostics/intelligence work. PR #4 contains broad Android compatibility, workflow, storage, and platform changes. All three branches are substantially behind and diverged from current `main`; their diffs overlap files already changed on main, including `WorkspaceScreen.kt`, Gradle/workflow files, and project-store code.

**Action:** do not merge these PRs as-is. Review their unique commits and features against current main, selectively port only still-useful changes onto fresh branches from current main, then run CI. Close superseded PRs only after confirming their unique work has been preserved or intentionally discarded. PR #4's large 51-commit divergence makes a blind merge especially risky.

## 6. Accelerated beta plan

### Stage A — Release contract and workflow repair
1. Decide the actual beta support floor and ABI matrix.
2. Fix release workflow checks so they derive expected SDK/ABI from the build configuration.
3. Validate version/tag/release-note consistency and signed APK/AAB verification.
4. Add a non-publishing release preflight path so configuration can be tested without creating a public release.

### Stage B — Beta-critical reliability and security
1. Enforce clone transfer/disk limits or disable clone in beta.
2. Complete dependency vulnerability and license review.
3. Exercise import/export, recovery, offline transitions, Git and AI consent/error paths.
4. Check backup exclusions and credential lifecycle on supported Android versions.
5. Preserve explicit unavailable states for terminal, debugger, and executable extensions.

### Stage C — Physical-device beta verification
1. Test Android 11 ARMv7 around 2 GB RAM.
2. Test ARM64.
3. Record crashes/ANRs, memory, editor responsiveness, preview stability, battery/thermal, low-storage cleanup, and install/update behavior.
4. Resolve all release-blocking failures and publish a known-limitations list.

### Stage D — Candidate and owner approval
1. Build a signed candidate using protected GitHub environment secrets.
2. Verify signature, package ID, version, ABI contents, hashes and clean installation/update.
3. Publish a draft candidate or private test artifact first where practical.
4. Present evidence and release notes to the owner.
5. **Do not create a public GitHub Release, push a release tag that triggers publication, or distribute a production-signed build until the owner explicitly approves.**

## 7. What this audit did not do

- No source code was changed on `main`.
- No pull request was merged or closed.
- No release tag was created.
- No signing secrets or keystore were accessed.
- No public release or publication was performed.
- No physical phone was available to this audit.
- No claim is made that every app screen or feature has been manually exercised.

## 8. Immediate next engineering tasks

1. Repair and test the release workflow's contradictory SDK/ABI assertions.
2. Add a release preflight that builds and inspects an unsigned candidate without publishing.
3. Decide the beta feature matrix and remove/disable unsupported risky operations (especially remote clone if no hard quota is implemented).
4. Produce dependency/license evidence and third-party notices.
5. Create a repeatable physical-device test checklist and collect owner-provided device results.

**Current recommendation:** proceed with a controlled beta candidate only after Stages A and B. Keep public release blocked until physical-device sign-off and owner approval.
