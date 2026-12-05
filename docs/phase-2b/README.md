# Phase 2B — Development workflow foundation

## Delivered in this increment

- Added a read-only project diagnostics pass for HTML, CSS, JavaScript, and TypeScript files.
- Added checks for missing HTML `<title>` and mobile viewport metadata, JavaScript `debugger` statements, TODO/FIXME markers, and CSS `!important`.
- Added a Development screen action that scans up to 500 supported source files and reports file/line locations.
- Added unit tests for the diagnostic rules.
- Kept the runtime boundary explicit: diagnostics do not execute project code, and do not claim to be a compiler, debugger, terminal, or Android build system.

## Initial Phase 2B validation status (historical)

The initial Gradle unit-test attempt could not resolve `services.gradle.org`
to download the configured Gradle distribution. Phase 2B.4's later unit-test
validation is recorded below. An APK build was not performed for the initial
increment. The broader validation commands remain:

```sh
./gradlew --no-daemon :app:testDebugUnitTest
./gradlew --no-daemon check lintDebug assembleDebug
```

## Phase 2B.2 — Editor diagnostics integration

- Added debounced diagnostics for the current open editor buffers, including unsaved edits.
- Connected the workspace Problems panel to diagnostics findings.
- Each actionable finding is clickable: Studio opens its file, selects the reported line, and switches to the Problems panel.
- Diagnostics refresh after a short idle delay to avoid scanning on every keystroke.
- The Problems panel describes its scope as currently open editor buffers; it does not claim compiler or language-server coverage.
- Diagnostics remain read-only and never execute project code.

## Phase 2B.4 — Real-time editor diagnostics

- Added cancellable 350 ms debounced diagnostics over immutable open-buffer snapshots; analysis runs on `Dispatchers.Default`.
- Refreshes diagnostics after edits, successful saves, and file opens.
- Added Sora severity underlines, gutter markers, and line highlighting while retaining the existing editor language and syntax styling.
- Problems navigation now selects the exact reported line and column.
- Added unit tests for debounce/coalescing, edit refresh, coordinate conversion, and multiple findings in one file.
- See [the Phase 2B.4 implementation notes](PHASE-2B.4.md).

## Phase 2B.5 — Editor intelligence and diagnostics integration

- Connects analyzed results to their immutable source snapshots and suppresses findings as soon as the corresponding open buffer diverges or closes.
- Ignores stale analysis completions and keeps diagnostics scoped to the matching file in Sora.
- Adds wrapping Previous/Next navigation across diagnostics in open documents, selected diagnostic details, and Problems entries that open the correct file and cursor position.
- Applies only source-line-validated quick fixes through Sora's document edit API; debugger fixes are restricted to standalone statements.
- Adds tests for stale analysis, multi-document isolation, severity decorations, navigation, quick-fix safety/application, snapshot synchronization, and Problems row data.
- See [the Phase 2B.5 implementation notes](PHASE-2B.5.md).

## Phase 2B.6 — Language intelligence

- Extends Sora's existing native completion popup with debounced language-keyword and project-symbol candidates; retains the editor's popup keyboard selection and accept behavior.
- Builds an asynchronous, debounced, bounded project symbol index and updates it with live open-buffer contents.
- Adds cursor-based definition navigation and a References panel with file/line results and navigation.
- Adds a `LanguageIntelligenceProvider` interface and an LSP client contract only; no language server or JSON-RPC transport is enabled.
- See [the Phase 2B.6 implementation notes](PHASE-2B.6.md).

## Phase 2B.7 — Advanced code intelligence

- Adds touch-accessible symbol documentation, with declaration signature, location, and adjacent comments.
- Improves definition choice by preferring a same-file declaration.
- Adds bounded whole-identifier rename with invalid-name, declaration-conflict, and incomplete-index checks.
- Ranks project completion candidates and adds common built-ins; improves declaration indexing for Java methods, JavaScript arrow functions, and Python async functions.
- Keeps existing lexical references and diagnostic quick fixes integrated into the mobile-scrollable editor and Problems actions.
- See [the Phase 2B.7 implementation notes](PHASE-2B.7.md).

## Next Phase 2B work

1. Add a proper diagnostics abstraction and language-specific parsers rather than regex-only checks.
2. Expand diagnostics only when reliable parsers and language tooling can be supported on target devices.
3. Design a constrained, user-consented runtime only after process isolation, resource limits, lifecycle handling, and device testing are established.
4. Add a reproducible Android SDK build pipeline before advertising Android build/deploy support.
