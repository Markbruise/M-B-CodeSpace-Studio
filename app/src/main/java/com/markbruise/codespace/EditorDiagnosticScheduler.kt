package com.markbruise.codespace

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class EditorDiagnosticResult(
    val sources: Map<String, String>,
    val diagnostics: List<ProjectDiagnostic>,
)

internal data class EditorPosition(val line: Int, val column: Int)

internal fun ProjectDiagnostic.toEditorPosition(): EditorPosition =
    EditorPosition((line - 1).coerceAtLeast(0), (column - 1).coerceAtLeast(0))

internal class EditorDiagnosticScheduler(
    private val scope: CoroutineScope,
    private val debounceMillis: Long = 350,
    private val analyze: (Map<String, String>) -> List<ProjectDiagnostic> =
        LocalLanguageIntelligenceProvider::diagnostics,
    private val onDiagnostics: (EditorDiagnosticResult) -> Unit,
) {
    private var pendingAnalysis: Job? = null
    private var requestVersion = 0L

    fun schedule(files: Map<String, String>) {
        val snapshot = files.toMap()
        val version = ++requestVersion
        pendingAnalysis?.cancel()
        pendingAnalysis = scope.launch {
            delay(debounceMillis)
            val findings = withContext(Dispatchers.Default) { analyze(snapshot) }
            if (version == requestVersion) {
                onDiagnostics(EditorDiagnosticResult(snapshot, findings))
            }
        }
    }

    fun cancel() {
        requestVersion++
        pendingAnalysis?.cancel()
        pendingAnalysis = null
    }
}
