# Installation Guide — 0.1.0

## Current availability

A current-source debug APK was generated locally at
`app/build/outputs/apk/debug/app-debug.apk`. It is a test build, not a signed
production release, and has not been installed or validated on a device.
Local validation passed `./gradlew lint assembleDebug` and
`./gradlew check lint assembleDebug assembleRelease`. The release APK produced
locally is unsigned and is not suitable for distribution. Production signing,
release APK installation, AAB generation and physical-device validation remain
release gates. Do not distribute the debug or unsigned release APK.

## Debug APK (testing only)

From the repository root, install the generated debug APK with Android
platform tools and a connected device:

```shell
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

For on-device installation, the user must allow the browser/file manager that
opened the APK to install unknown apps. Revoke that permission afterward if it
is not needed. Launch **M-B CodeSpace Studio**; the workstation requests
landscape orientation. Projects are stored locally and are not included in
Android backup or device transfer.

## Signed release APK

No production release is published yet. After all release gates pass, download
the APK from the [permanent latest-release link](https://github.com/Markbruise/M-B-CodeSpace-Studio/releases/latest/download/app-release.apk)
or choose a version from
[GitHub Releases](https://github.com/Markbruise/M-B-CodeSpace-Studio/releases).
Verify the release page, tag, publisher and `SHA256SUMS` before installing.
Install with `adb install -r app-release.apk`; Android requires an update to
use the same signing key as the previously installed release.

On-device installation: open the downloaded APK and allow the browser or file
manager to install unknown apps when prompted. Launch **M-B CodeSpace Studio**;
the workstation opens in landscape. Revoke that install permission afterward
if it is no longer needed.

## Android App Bundle

`app-release.aab` is a publishing artifact, not directly installable by the
Android package installer. Publish it through an approved app distribution
channel or create device-targeted APKs with a trusted, current `bundletool`
installation and signing process.

## Data and limitations

Export projects to ZIP before uninstalling, clearing app data, factory reset,
or migration to another device. Android backup excludes projects and saved
credentials. This build has no OS-shell terminal, Node.js, package manager,
debugger, or general-purpose language runtime. The Run action is for static
HTML/CSS/JavaScript preview in Android WebView. GitHub operations and AI
requests require network access; AI requires a user-provided provider endpoint
and key and explicit per-request consent.

## Release maintainer signing setup

The tag workflow uses the protected `production-release` GitHub environment.
Follow the keystore instructions in the
[release checklist](release-checklist.md) to generate and protect an upload
key. Configure the four `RELEASE_*` secrets and public `GITHUB_CLIENT_ID`
variable there. Configure required environment reviewers and set
`PRODUCTION_DEVICE_VALIDATION=passed` only after all hardware gates have
passed. The workflow verifies APK/AAB signatures, publishes version-matched
release notes, and attaches SHA-256 hashes. Never upload the keystore or its
passwords to the repository or release assets.
