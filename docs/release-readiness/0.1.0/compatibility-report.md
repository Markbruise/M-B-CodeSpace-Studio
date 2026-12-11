# Compatibility Report — 0.1.0

**Disposition: API 21 CONFIGURED IN SOURCE; BUILD, DEPENDENCY AND DEVICE COMPATIBILITY UNVERIFIED**

| Target | Configuration | Validation |
|---|---|---|
| Android 5.0 / API 21+ | `minSdk = 21`; API 26 `java.nio.file` usage has been replaced in project, Git and extension file operations | No successful API 21 build or emulator/device run recorded yet |
| Android 11 / API 30 | API 30 emulator smoke test retained as an intermediate compatibility check | Previously configured; this does not prove API 21 support |
| Android 12+ backup behavior | Data extraction rules exclude credentials and project files | Manifest/resource behavior not instrumented |
| ARMv7 | `armeabi-v7a` ABI filter configured | Packaging/runtime compatibility not validated |
| ARM64 | `arm64-v8a` ABI filter configured | Packaging/runtime compatibility not validated |
| x86 emulator | API 21 x86 and API 30 x86_64 emulator jobs configured | Workflow result pending |
| Android WebView | API 21 legacy WebView client callbacks used; optional Safe Browsing guarded on API 26+ | API 21 WebView behavior not instrumented |
| JGit | Pure-Java dependency; API compatibility and runtime behavior not established by source inspection | API 21 build/runtime tests pending |
| Kotlin/Compose/Sora | Compile SDK 36; Compose BOM 2025.07.00; Navigation 2.8.9; Lifecycle 2.9.4; Activity Compose 1.11.0; Sora 0.24.6 | Dependency AAR metadata and API 21 runtime compatibility still require CI verification |

The app's configured `minSdk` is API 21, but this is not a verified compatibility claim. Every transitive AAR's minimum SDK metadata must be checked by the Android build, and the app must install and exercise core flows on API 21. API 21 x86 emulator coverage is a useful first gate; it does not replace physical ARMv7 and ARM64 device tests.

Java source and bytecode compatibility also require review. The configured Java 17 compile target does not by itself guarantee that Java library APIs used by the app exist on Android 5. Any Java API newer than API 21 must be removed, guarded, or covered by supported core-library desugaring.

No API 21 build result, physical device benchmark, or Android 5 runtime test has been recorded. Do not publish an Android 5 compatibility claim until these gates pass.
