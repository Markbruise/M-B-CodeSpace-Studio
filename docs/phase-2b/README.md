# Phase 2B — Development workflow foundation

## Phase 2B.3 — Local diagnostics and quick fixes

The current implementation adds a deterministic, read-only diagnostics pass for
currently open editor buffers. Supported file extensions are Kotlin, Kotlin
scripts, Java, JavaScript, JSX, TypeScript, TSX, Python, and JSON.

Implemented rules:

- JavaScript and TypeScript: report `debugger` statements as warnings.
- All supported file types: report `TODO` markers as informational findings.
- All supported file types: report trailing whitespace as a warning.
- JSON: validate syntax with Android's `org.json.JSONTokener` and report
  malformed JSON as an error.

Trailing-whitespace and debugger findings include conservative line-level
quick fixes. Findings include a stable rule code and 1-based line and column.
The analyzer sorts multi-file results by file, line, and column.

These are deliberately limited static checks, not compiler diagnostics,
type-checking, language-server analysis, or full linting. The analyzer does not
execute project code. It does not currently provide HTML-specific or
CSS-specific rules.

## Editor integration

- Diagnostics are debounced for the currently open editor buffers, including
  unsaved changes.
- The Problems panel displays severity counts and individual findings.
- Selecting a finding opens its file, moves the editor to the reported line,
  and returns focus to the Problems panel.
- A quick-fix action applies the replacement to the relevant editor buffer.
- The Problems panel is scoped to currently open editor buffers; it is not a
  full-project compiler or language-server scan.

## Validation status

The earlier local Gradle validation attempt could not resolve
`services.gradle.org`, so that attempt did not establish a successful test or
APK build. CI must provide the actual validation result. Do not describe this
phase as fully validated until the unit tests, lint, and debug APK build pass.

Run locally when the Gradle distribution is reachable:

```sh
./gradlew --no-daemon :app:testDebugUnitTest
./gradlew --no-daemon check lintDebug assembleDebug
```

## Remaining work

1. Replace heuristic checks with language-aware parsers or language-server
   diagnostics where practical.
2. Expand rule coverage only when each rule has tests and accurate source
   locations.
3. Keep runtime execution separate from static diagnostics. Any future runtime
   requires process isolation, resource limits, lifecycle handling, and
   on-device validation before it can be advertised as supported.
4. Keep Android build/deploy support disabled until the SDK pipeline and
   actual target-device behavior are reproducibly validated.

## Earlier Phase 2B.2 editor integration

The editor integration described above supersedes the original Phase 2B.2
navigation TODO: findings are clickable and navigate to the corresponding
file and line. Diagnostics refresh after a short idle delay and remain
read-only.
