package com.markbruise.codespace

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class EditorPosition(val line: Int, val column: Int)

internal fun ProjectDiagnostic.toEditorPosition(): EditorPosition =
    EditorPosition((line - 1).coerceAtLeast(0), (column - 1).coerceAtLeast(0))

internal class EditorDiagnosticScheduler(
    private val scope: CoroutineScope,
    private val debounceMillis: Long = 350,
    private val analyze: (Map<String, String>) -> List<ProjectDiagnostic> = ProjectDiagnostics::analyzeAll,
    private val onDiagnostics: (List<ProjectDiagnostic>) -> Unit,
) {
    private var pendingAnalysis: Job? = null

    fun schedule(files: Map<String, String>) {
        val snapshot = files.toMap()
        pendingAnalysis?.cancel()
        pendingAnalysis = scope.launch {
            delay(debounceMillis)
            val findings = withContext(Dispatchers.Default) { analyze(snapshot) }
            onDiagnostics(findings)
        }
    }

    fun cancel() {
        pendingAnalysis?.cancel()
        pendingAnalysis = null
    }
}
