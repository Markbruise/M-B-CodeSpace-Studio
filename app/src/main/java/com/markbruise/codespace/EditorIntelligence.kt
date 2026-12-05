package com.markbruise.codespace

internal enum class DiagnosticDirection { PREVIOUS, NEXT }

internal data class EditorDiagnosticDecoration(
    val lineIndex: Int,
    val columnIndex: Int,
    val severity: ProjectDiagnostic.Severity,
    val message: String,
    val code: String,
)

internal data class ProblemDiagnosticItem(
    val severity: ProjectDiagnostic.Severity,
    val message: String,
    val location: String,
)

internal fun currentDiagnostics(
    result: EditorDiagnosticResult,
    currentFiles: Map<String, String>,
): List<ProjectDiagnostic> = result.diagnostics.filter { finding ->
    currentFiles.containsKey(finding.file) &&
        result.sources[finding.file] == currentFiles[finding.file]
}

internal fun ProjectDiagnostic.toProblemDiagnosticItem() =
    ProblemDiagnosticItem(severity, message, problemLocation())

internal fun editorDiagnosticDecorations(
    activeFile: String,
    source: String,
    diagnostics: List<ProjectDiagnostic>,
): List<EditorDiagnosticDecoration> {
    val lines = source.split('\n')
    return diagnostics.mapNotNull { diagnostic ->
        if (diagnostic.file != activeFile) return@mapNotNull null
        val lineIndex = diagnostic.line - 1
        if (lineIndex !in lines.indices) return@mapNotNull null
        val line = lines[lineIndex]
        EditorDiagnosticDecoration(
            lineIndex = lineIndex,
            columnIndex = (diagnostic.column - 1).coerceIn(0, line.length),
            severity = diagnostic.severity,
            message = diagnostic.message,
            code = diagnostic.code,
        )
    }
}

internal fun adjacentDiagnostic(
    diagnostics: List<ProjectDiagnostic>,
    current: ProjectDiagnostic?,
    direction: DiagnosticDirection,
): ProjectDiagnostic? {
    if (diagnostics.isEmpty()) return null
    val ordered = diagnostics.sortedWith(
        compareBy<ProjectDiagnostic> { it.file }
            .thenBy { it.line }
            .thenBy { it.column }
            .thenBy { it.code },
    )
    val currentIndex = ordered.indexOf(current)
    val nextIndex = when (direction) {
        DiagnosticDirection.NEXT -> if (currentIndex < 0) 0 else (currentIndex + 1) % ordered.size
        DiagnosticDirection.PREVIOUS ->
            if (currentIndex < 0) ordered.lastIndex else (currentIndex - 1 + ordered.size) % ordered.size
    }
    return ordered[nextIndex]
}

internal fun applicableQuickFixReplacement(
    diagnostic: ProjectDiagnostic,
    currentLine: String,
): String? = diagnostic.quickFix
    ?.takeIf { it.expectedLine == currentLine }
    ?.replacement

internal fun applyQuickFixToSource(source: String, diagnostic: ProjectDiagnostic): String? {
    val lines = source.split('\n').toMutableList()
    val lineIndex = diagnostic.line - 1
    if (lineIndex !in lines.indices) return null
    val replacement = applicableQuickFixReplacement(diagnostic, lines[lineIndex]) ?: return null
    lines[lineIndex] = replacement
    return lines.joinToString("\n")
}

internal fun ProjectDiagnostic.problemLocation(): String = "$file:$line:$column"
