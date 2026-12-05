# Phase 2B.7 — Advanced code intelligence

## Architecture

This phase extends Phase 2B.6's `LanguageIntelligenceProvider`, bounded
`ProjectSymbolIndex`, and existing Sora editor integration. It adds no parser,
language-server process, network service, or dependency. Documentation,
definition, reference, rename, and completion behavior are computed locally
from the current bounded project snapshot.

The editor uses touch-accessible toolbar actions rather than requiring pointer
hover, which is not a dependable interaction on Android phones. The existing
native Sora completion popup, selection, IME handling, and editor text model
remain in place.

## Implemented behavior

- **Symbol documentation:** the Docs action at the caret shows the best
  indexed declaration, its signature and file/line, and adjacent leading
  line-comment documentation when present. Missing documentation is stated
  explicitly.
- **Rename Symbol:** the Rename action accepts a new identifier and applies
  whole-identifier textual matches across indexed project sources. It rejects
  invalid identifiers, an already-declared target name, missing declarations,
  and incomplete project indexes. Updated sources enter the existing
  save/recovery flow.
- **Go to Definition:** matching declarations in the current file are
  preferred, then the existing deterministic project ordering is used.
- **Find All References:** retains the Phase 2B.6 bounded references view and
  file/line navigation.
- **Code Actions and Quick Fixes:** the existing Problems/editor diagnostic
  actions remain the code-action surface. Quick fixes continue to verify the
  original source line before applying through Sora's undoable text model.
- **Advanced autocomplete:** project matches are ordered by case-sensitive
  prefix, shorter names, and symbol kind, then common language built-ins are
  offered along with existing keywords. Candidate count remains capped.
- **Language indexing:** adds common Java methods, JavaScript/TypeScript arrow
  functions and function expressions, and Python async functions. Existing
  Kotlin declarations, syntax highlighting, and language keyword catalogs
  remain integrated.
- **Mobile navigation:** Definition, References, Rename, Docs, diagnostic
  navigation, suggestions dismissal, find/replace, and commands remain
  available in the horizontally scrollable editor toolbar.

## Limits and safety

Rename is lexical rather than semantic. It can change matching identifiers
inside comments and string literals, cannot distinguish shadowed symbols, and
does not infer language scopes. Users are warned before applying. Rename is
disabled when the source snapshot or symbol index was truncated, preventing a
silent partial project rename. Project bounds are inherited from Phase 2B.6.

Documentation extraction is limited to adjacent line comments; it does not
parse KDoc/Javadoc blocks, Python docstrings, or documentation links. Symbol
extraction remains line-oriented and may miss multiline or complex syntax.
Completion is not type-aware. Existing reference search remains lexical and
bounded. No compiler, language server, semantic diagnostics, or hardware
performance claims are introduced.

## Validation results

```sh
./gradlew --no-daemon :app:testDebugUnitTest
./gradlew --no-daemon :app:assembleDebug
git diff --check
```

All three commands completed successfully. The unit test task passed, and the
debug APK assembled. No Android device/emulator interaction or hardware
performance validation was performed.
