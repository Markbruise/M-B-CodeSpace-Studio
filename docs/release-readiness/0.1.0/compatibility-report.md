# Compatibility Report — 0.1.0

**Disposition: SOURCE CONFIGURED; DEVICE COMPATIBILITY UNVERIFIED**

| Target | Configuration | Validation |
|---|---|---|
| Android 11 / API 30 | `minSdk = 30`; CI instrumentation is configured for API 30 | No emulator/device test run |
| Android 12+ backup behavior | Data extraction rules exclude credentials and project files | Manifest/resource behavior not instrumented |
| ARMv7 | `armeabi-v7a` filter and native transitive libraries are present in current debug APK | Packaged only; no installation/runtime test |
| ARM64 | `arm64-v8a` filter and native transitive libraries are present in current debug APK | Packaged only; no installation/runtime test |
| x86_64 emulator | Added to ABI filters for API 30 CI emulator tests | Not run; local emulator acceleration unavailable |
| 2 GB RAM / constrained storage | Editor and import/preview input bounds exist | No device benchmark or low-storage test |
| Android WebView | System WebView supplies preview runtime | Version differences and renderer pressure untested |
| JGit | Pure-Java dependency; no native ABI implied | Android API compatibility, protocol behavior and performance unverified |
| Kotlin/Compose/Sora | Android-native modules; SDK Platform 36 and Build Tools 36.0.0 installed | Debug Kotlin compilation and release resource processing passed; release compilation unverified |

The current debug APK packages `armeabi-v7a`, `arm64-v8a`, and `x86_64`, but
ABI packaging alone does not establish that all native and transitive
dependencies work at runtime on those devices.

Sora Editor 0.24.7 requires compile SDK 37, which was not available from the
SDK package channels used in this environment. The project is pinned to 0.24.6,
whose AAR requires SDK 36. Verify installation and core flows on physical
Android 11 ARMv7 and ARM64 hardware before approving the release environment
gate.
