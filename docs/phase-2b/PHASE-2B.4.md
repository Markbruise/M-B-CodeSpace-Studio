# Phase 2B.4 — Real-time editor diagnostics

## Implementation

The workspace debounces diagnostics for open editor buffers by 350 ms. Each
scheduled analysis receives an immutable buffer snapshot and runs on
`Dispatchers.Default`; a newer edit cancels the previous pending analysis.
Successful file saves and file opens explicitly schedule a refresh as well.

The Problems panel continues to show diagnostics across open files with
severity, file, line, and column, along with existing quick fixes. Clicking a
finding opens its file and moves the editor cursor to the reported line and
column. The active Sora editor displays severity-specific diagnostic
underlines, gutter markers, and subtle line backgrounds without replacing its
language, syntax highlighting, text editing, or accessibility behavior.

The local rules remain conservative static heuristics. They do not provide
compiler or language-server diagnostics and do not execute project code.

## Validation

Run the app unit tests and whitespace validation:

```sh
./gradlew --no-daemon :app:testDebugUnitTest
git diff --check
```

Unit coverage verifies debounce/coalescing, diagnostics refresh after edits,
exact line/column coordinate conversion, and multiple findings in one file.
