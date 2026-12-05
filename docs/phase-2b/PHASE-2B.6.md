# Phase 2B.6 — Language intelligence

## Architecture

The existing Android-native Sora editor and `StudioCodeLanguage` remain the
editing and syntax-highlighting layer. Completion is provided through Sora's
native completion hook/popup. `LanguageIntelligenceProvider` isolates local
completion, definition, reference, and diagnostic queries from that editor
adapter. `LocalLanguageIntelligenceProvider` combines file-language keywords,
simple cursor context, and project symbols.

`SymbolIndexScheduler` snapshots open buffers, debounces edits, cancels prior
work, builds the index on `Dispatchers.Default`, and publishes only the newest
request. `StudioProjectStore.readProjectTextSnapshot` reads non-open files
off the UI thread with explicit file-count and byte caps. Open in-memory
buffers override disk text in the index. A volatile index reference lets the
existing Sora language instance read the latest completed index without
replacing syntax highlighting on each index refresh.

An LSP client interface defines initialize/request/cancel/shutdown operations
as an extension boundary. No LSP protocol transport, subprocess, server,
network service, or server-backed feature is currently implemented.

## Implemented behavior

- **Completion:** language keyword and indexed project-symbol suggestions are
  offered by the Sora completion popup. Candidates are filtered by typed
  prefix and basic import/member context, capped at 64 results, and debounced
  by 90 ms on Sora's completion worker. Superseded completion requests are
  ignored. Sora's popup provides keyboard movement, selection/acceptance,
  dismissal, and touch interaction; the editor toolbar also has an explicit
  dismiss control.
- **Project symbol index:** common class, function, variable, and import
  declarations are indexed for Kotlin, Java, JavaScript/TypeScript, Python,
  C/C++, and PHP. The index is refreshed after open-buffer edits, file-list
  changes, and project changes. It is built off the UI thread.
- **Go to Definition:** the editor toolbar resolves the identifier at the
  caret to the first deterministic indexed definition. The editor opens the
  target file if needed, moves the caret to the declaration's line and
  column, and scrolls it into view. Missing definitions are reported in the
  existing inline error area.
- **Find References:** the editor toolbar requests occurrences for the
  identifier at the caret. The References bottom-panel tab shows file, line,
  column, and a bounded preview. Selecting a result opens its file and moves
  the caret to the match.
- **Diagnostics provider:** diagnostics now route through the provider
  contract while retaining the existing conservative rules and behavior.

## Limits and safety

Indexing is capped at 200 files, 512 KiB per source file, and 8 MiB total
source, and 20,000 indexed declarations. Projects beyond these caps have a
partial index with a visible notice. Completion and reference search ignore
identifiers longer than 256 characters; reference results are capped at 500
matches, with a visible notice when more exist.
Declaration extraction uses lightweight language-specific regular
expressions; it is not a full parser. It may miss multiline/generic/complex
declarations, and reference search is lexical, so comments and string literals
can appear as references. HTML/CSS/JSON/Markdown/plain-text declarations are
not indexed. Completion does not infer types or object members and is limited
to available project symbols and language keywords.

The LSP interface is a foundation only. It does not launch a server, speak
JSON-RPC, download tools, or provide LSP diagnostics. Existing diagnostics
remain heuristics rather than compiler or language-server results. Android
device interaction, popup accessibility, and low-memory performance have not
been measured on hardware.

## Validation results

```sh
./gradlew --no-daemon :app:testDebugUnitTest
./gradlew --no-daemon :app:assembleDebug
git diff --check
```

The unit-test task passed with 41 tests and zero failures. The debug APK
assembled successfully. `git diff --check` passed.

Unit coverage verifies language symbol indexing, context-filtered completion,
definition resolution and missing-symbol handling, lexical reference
locations and result bounds, identifier-at-caret behavior, provider
diagnostics routing, and debounced/stale symbol-index publication. UI behavior
and device performance are not covered by automated instrumentation tests.
