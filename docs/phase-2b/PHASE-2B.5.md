# Phase 2B.5 — Editor intelligence and diagnostics integration

## Architecture

Phase 2B.5 extends the Phase 2B.4 scheduler and existing Sora editor instead
of introducing a second diagnostics pipeline. The scheduler analyzes immutable
snapshots of open editor buffers on `Dispatchers.Default` after the existing
350 ms debounce. Each request has a monotonically increasing version; a newer
request cancels the prior job, and a completion is published only if its
version is still current.

Published results carry both the source snapshot and its findings. The
workspace displays findings only while the matching file remains open and its
current buffer exactly matches the analyzed source. The Problems panel keeps
cross-file findings; each editor receives only findings for its own path.
Existing Sora diagnostic regions, severity indicators, syntax highlighting,
and incremental language analysis are retained.

## Implemented behavior

- **Live diagnostics:** edits, saves, file opens, and workspace buffer changes
  schedule analysis through the existing debounce.
- **Stale-result and document isolation:** obsolete completions are ignored.
  Findings for closed files or changed buffer snapshots are hidden immediately,
  and editor decorations are file-scoped.
- **Decorations:** error, warning, and information findings use Sora diagnostic
  regions at the reported line and column, with severity-specific underlines
  and line/gutter backgrounds.
- **Navigation:** Problems entries open the corresponding open document and
  place the caret at the reported location. Previous/Next Problem controls
  traverse and wrap across the currently open documents. The selected
  diagnostic's severity, location, message, and available fix are shown above
  the editor.
- **Quick fixes:** the existing trailing-whitespace fix and standalone
  JavaScript/TypeScript `debugger` statement fix require the source line to
  exactly match the line analyzed. Embedded debugger tokens do not receive a
  fix. The workspace edits through Sora's `Content.replace` document API,
  allowing the normal editor change/undo pathway rather than replacing the
  entire buffer.
- **Problems panel:** rows expose severity, message, file, 1-based line, and
  column. Selecting a row navigates to the matching editor; available fixes
  are actionable from either the panel or selected editor detail.

## Limitations

Rules remain lightweight static heuristics and are not compiler, type-checker,
language-server, or runtime diagnostics. JSON parser findings without a
specific mapped token continue to use the existing fallback location. Quick
fixes are limited to the supported line-level edits above; no automatic fix
generation or multi-line edit is performed. Undo behavior follows Sora's
document edit pathway and has not been exercised on an Android device in this
environment.

## Validation

Validated on 2026-12-04:

- `./gradlew --no-daemon :app:testDebugUnitTest` — passed; 32 tests, 0 failures.
- `./gradlew --no-daemon :app:assembleDebug` — passed.
- `git diff --check` — passed.

Coverage includes debounce/live refresh, stale completion handling, multiple
open documents, current-snapshot filtering, severity and position mapping,
previous/next navigation, safe quick-fix application, and Problems row
presentation. Android device interaction and on-device undo/redo behavior were
not tested in this environment.
