# Release Checklist — 0.1.0

**Current state: NO-GO. Do not publish or describe this build as production-ready.**

## Build and tests

- [ ] Run unit tests, `check`, lint, debug APK build and release APK/AAB build in CI.
- [ ] Pass API 30 instrumentation and Compose UI tests.
- [ ] Pass project create/open, SAF import/export, ZIP boundary/traversal, editor
  recovery, WebView preview and local Git scenarios.
- [ ] Add and pass real terminal/runtime tests before advertising those features;
  otherwise keep them explicitly unavailable.
- [ ] Pass offline, low-memory, low-storage, process-death and lifecycle testing.

## Security and dependencies

- [ ] Resolve the post-download-only Git clone disk limit.
- [ ] Complete Android/JGit compatibility and dependency vulnerability review.
- [ ] Add all required third-party notices and satisfy Sora LGPL obligations.
- [ ] Verify backup exclusions on Android 11 and Android 12+.
- [ ] Review OAuth scopes, AI provider consent, release logging and secret handling.

## Device and performance

- [ ] Test physical Android 11 ARMv7 at approximately 2 GB RAM.
- [ ] Test physical ARM64; verify ABI contents of release APK and AAB.
- [ ] Record startup, editor, preview, memory, battery, network and low-storage
  results against approved thresholds.
- [ ] Verify landscape behavior, accessibility services, font scaling, keyboard,
  touch targets, IME and compact landscape layout.

## Release controls

- [ ] Configure the protected GitHub environment `production-release` with
  required reviewers and signing secrets:
  `RELEASE_KEYSTORE_BASE64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`,
  and `RELEASE_KEY_PASSWORD`.
- [ ] Generate the upload key on a trusted workstation outside the repository.
  Keep an offline backup. Do not commit the keystore or place passwords in
  shell arguments/history:

  ```shell
  keytool -genkeypair -v -keystore codespace-release.jks \
    -alias codespace-release -keyalg RSA -keysize 2048 -validity 10000
  base64 -w 0 codespace-release.jks > codespace-release.jks.base64
  ```

  Add the base64 file contents and prompted passwords as protected environment
  secrets, then securely remove the temporary encoded copy from the workstation.
- [ ] Configure `GITHUB_CLIENT_ID` as an environment variable (public value,
  not a client secret).
- [ ] Keep environment variable `PRODUCTION_DEVICE_VALIDATION` unset until all
  device/performance gates above pass; set it to `passed` only after review.
- [ ] Verify release key backup/rotation and restrict who can update environment
  secrets, variables and release tags.
- [ ] Increment `versionCode`/`versionName`, add matching
  `docs/release-notes/<version>.md`, and push a matching `v<version>` tag.
- [ ] Confirm the release workflow verifies signatures and installs/launches the
  signed APK on its API 30 emulator before it publishes.
- [ ] Confirm physical ARMv7/ARM64 install/update behavior, release notes,
  native ABI contents and artifact hashes before clearing the device gate.
- [ ] Publish installation and known-limitations material with the artifact.

The tag workflow deliberately fails unless the protected environment contains
the production device-validation sign-off and public GitHub client ID. This is
a release gate, not evidence that any gate has passed.
