# Test Report — 0.1.0

**Disposition: NOT PASSED / RELEASE BLOCKED**

## Execution evidence

On 2026-11-23, validation used JDK 21, Android SDK Platform 36, Build Tools
36.0.0, one Gradle worker, and bounded Gradle heap settings. These passed:

```text
./gradlew --no-daemon testDebugUnitTest
./gradlew --no-daemon :app:compileDebugKotlin
./gradlew --no-daemon :app:assembleDebug
./gradlew --no-daemon :app:processReleaseResources
```

`testDebugUnitTest` passed, as did debug Kotlin compilation and release
resource processing. The current-source debug APK was generated at
`app/build/outputs/apk/debug/app-debug.apk` (37,763,761 bytes). It contains
`armeabi-v7a`, `arm64-v8a`, and `x86_64` native libraries.

`lintDebug` was attempted but the Gradle daemon disappeared during
`lintAnalyzeDebug`; full debug UI/instrumentation suites were not completed.
Attempts to build the release variant reached `:app:compileReleaseKotlin`, but
the Gradle daemon disappeared without a compiler diagnostic. Release APK/AAB
generation and release signing are therefore unverified. Emulator acceleration
is unavailable here; no instrumentation test result is claimed.

## Requested test matrix

| Area | Source coverage / evidence | Result |
|---|---|---|
| Unit tests | `testDebugUnitTest` | Passed |
| Compose UI tests | Workspace navigation, landscape and editor tests exist | Not run |
| Instrumentation tests | Project/file, ZIP, WebView, JGit, Keystore, OAuth/AI tests exist | Not run |
| Project creation | Instrumentation scenario exists | Not run |
| File import/export | ZIP round-trip and traversal tests exist; SAF UI path is not proven here | Not run |
| Editor | Editing, undo/redo and find/replace scenarios exist; oversized-file restore guard added | Not run |
| Terminal execution | No terminal/process adapter exists; execution-limit value validation is not execution | Not implemented |
| Runtime compatibility | No language runtime provider is enabled | Not implemented |
| GitHub integration | HTTP/API integration scenarios use a fake transport; live OAuth/API and device flow were not exercised | Not run |
| Low-memory behavior | No 2 GB device test, heap measurement, or low-memory stress test | Not run |
| Offline behavior | Local project code exists; no executed offline regression suite or device network-toggle test | Not run |
| ARMv7 / ARM64 | Both ABIs are packaged in the debug APK | Packaged only; no installation or instrumentation run |

The x86_64 ABI was added to the app filters so the configured API 30 CI
emulator can load the native dependencies. This does not constitute ARM device
validation.

## Required before release

Run `./gradlew --no-daemon check lintDebug assembleDebug assembleRelease bundleRelease`
and `./gradlew --no-daemon connectedDebugAndroidTest` in configured CI. Then test
on physical Android 11 ARMv7 and ARM64 devices, including the 2 GB ARMv7 target
for startup, editor, import/export, lifecycle, offline operation, GitHub
flows, and storage pressure. Do not treat source test presence or a successful
x86_64 emulator run as a substitute.

## Current validation addendum — 2026-12-01

The current checkout was validated with:

```text
./gradlew lint assembleDebug
./gradlew check lint assembleDebug assembleRelease
```

Both completed successfully; the second run also passed `check` and generated
the release APK. Its output is `app-release-unsigned.apk` because no production
signing credentials are present. APK inspection confirmed version `0.1.0`,
minimum SDK 30, and packaged `armeabi-v7a`, `arm64-v8a`, and `x86_64` native
libraries. This verifies build/package configuration only, not installation
or runtime compatibility.

No signing key was created or supplied in this environment. Android platform
tools and an emulator are not available on the command path, so the APK was
not installed or launched here. The protected tag-release workflow performs
production signing, cryptographic signature checks, API 30 instrumentation,
and release-APK install/launch smoke testing before publication. Physical
Android 11 ARMv7/ARM64 and low-memory testing remain required; the release
checklist remains NO-GO until those gates and dependency/license review pass.
