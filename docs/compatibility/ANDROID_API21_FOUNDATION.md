# Android 5.0 (API 21) Compatibility Foundation

## Decision

Android 5.0 / API 21 is the minimum supported Android version. Android 11 is not the baseline. Newer Android versions remain supported through the current compile SDK and target SDK, subject to platform behavior and device testing.

This work extends the existing application. It does not replace the project or restart development.

## Verified repository findings (2026-12-11)

- The current `main` branch version catalog declares `minSdk = 21`, `compileSdk = 36`, and `targetSdk = 36`.
- The open repository-stability pull request branch currently declares `minSdk = 26`. Merging that branch without correcting and validating the regression would exclude Android 5.0 through Android 7.1 devices.
- The API 21 diagnostics pull request (#6) was merged into the repair branch, and its head commit has successful Build Validation, Unit Tests, Debug APK Build, and Android Compatibility Smoke Tests runs. Those results apply to that exact commit, not automatically to later branch heads or to `main`.
- The current open PRs #1, #2, and #4 are not approved for blind merging. Their branch ancestry, conflicts, dependency changes, and latest CI status must be checked individually.

## Compatibility gates before any new feature phase

1. Preserve `minSdk 21` unless a documented product decision explicitly changes the supported device range.
2. Audit every direct and transitive Android dependency for its declared minimum SDK and runtime API use.
3. Audit Java/Kotlin APIs, Android framework calls, desugaring requirements, manifest attributes, permissions, storage, networking/TLS, notifications, background work, WebView, file pickers, and package installation.
4. Guard newer platform APIs with SDK checks and provide API-21-compatible behavior or a clearly disabled capability.
5. Keep modern compile/target SDK settings independent from the minimum installable Android version.
6. Build and run unit tests, lint, and instrumentation/smoke tests on API 21 plus representative intermediate and current Android API levels.
7. Test real-device behavior where emulator coverage cannot reproduce vendor firmware, memory pressure, WebView, storage, or ABI differences.
8. Merge only changes whose exact head commit has required checks passing and whose diff has been reviewed against the compatibility baseline.

## Required test matrix

- API 21: installation, first launch, navigation, editor, local projects, file import/export, settings, network failure/offline behavior, and crash-free startup.
- API 23/24/26: runtime permissions and platform behavior transitions.
- API 28/29/30: storage, background execution, and Android 11 scoped-storage behavior.
- Current supported Android release: modern target-SDK behavior and regression coverage.
- ABIs: retain supported 32-bit ARM where native dependencies permit; verify each packaged native library rather than assuming ABI support.

## Product differentiator proposal: Adaptive Capability Mesh

Explore a local-first execution layer that builds a capability map at runtime (CPU/RAM/storage, Android API, available tools, network state, and installed providers), then routes each coding task to the safest available local or remote executor. It should degrade gracefully offline, queue work safely, explain capability limitations, and never silently upload project files or secrets. This is a research proposal, not a claim of a secret invention or a feature that has already been implemented.

## Exit criteria

Do not advance to another feature phase until the compatibility audit is complete, regressions are fixed, the API matrix is green, and the verified branch changes are integrated without losing existing functionality.
