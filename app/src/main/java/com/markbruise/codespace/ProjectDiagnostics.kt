package com.markbruise.codespace

/** A deterministic, read-only static diagnostic. Line and column are 1-based. */
data class ProjectDiagnostic(
    val file: String,
    val line: Int,
    val column: Int,
    val severity: Severity,
    val message: String,
    val code: String,
    val quickFix: QuickFix? = null,
) {
    enum class Severity { ERROR, WARNING, INFO }
}

data class QuickFix(
    val title: String,
    val replacement: String,
    val expectedLine: String,
)

object ProjectDiagnostics {
    private val supported = setOf("kt", "kts", "java", "js", "jsx", "ts", "tsx", "py", "json")

    fun analyze(file: String, source: String): List<ProjectDiagnostic> {
        val extension = file.substringAfterLast('.', "").lowercase()
        if (extension !in supported) return emptyList()

        val result = mutableListOf<ProjectDiagnostic>()
        val lines = source.split("\n")
        lines.forEachIndexed { index, raw ->
            val lineNo = index + 1
            val trimmed = raw.trim()

            if (
                Regex("\\bdebugger\\s*;?").containsMatchIn(raw) &&
                extension in setOf("js", "jsx", "ts", "tsx")
            ) {
                val isolatedDebugger = Regex("^(\\s*)debugger\\s*;?(\\s*)$").matchEntire(raw)
                result += ProjectDiagnostic(
                    file,
                    lineNo,
                    raw.indexOf("debugger") + 1,
                    ProjectDiagnostic.Severity.WARNING,
                    "Debugger statement left in source.",
                    "debugger",
                    isolatedDebugger?.let { match ->
                        QuickFix(
                            "Remove debugger statement",
                            match.groupValues[1],
                            raw,
                        )
                    },
                )
            }
            if (Regex("\\bTODO\\b").containsMatchIn(raw)) {
                result += ProjectDiagnostic(
                    file,
                    lineNo,
                    raw.indexOf("TODO") + 1,
                    ProjectDiagnostic.Severity.INFO,
                    "TODO comment or marker remains.",
                    "todo",
                )
            }
            if (raw.isNotEmpty() && raw.last().isWhitespace()) {
                result += ProjectDiagnostic(
                    file,
                    lineNo,
                    raw.trimEnd().length + 1,
                    ProjectDiagnostic.Severity.WARNING,
                    "Trailing whitespace.",
                    "trailing-whitespace",
                    QuickFix("Remove trailing whitespace", raw.trimEnd(), raw),
                )
            }
            if (
                extension == "json" &&
                trimmed.isNotEmpty() &&
                trimmed.startsWith("\"") &&
                trimmed.endsWith(",") &&
                index == lines.lastIndex
            ) {
                result += ProjectDiagnostic(
                    file,
                    lineNo,
                    raw.length,
                    ProjectDiagnostic.Severity.ERROR,
                    "JSON cannot end with a trailing comma.",
                    "json-trailing-comma",
                )
            }
        }

        if (extension == "json") {
            try {
                val parser = org.json.JSONTokener(source)
                parser.nextValue()
                if (parser.nextClean() != '\u0000') {
                    throw IllegalArgumentException("Unexpected content after JSON value")
                }
            } catch (_: Exception) {
                if (result.none { it.code.startsWith("json-") && it.severity == ProjectDiagnostic.Severity.ERROR }) {
                    result += ProjectDiagnostic(
                        file,
                        1,
                        1,
                        ProjectDiagnostic.Severity.ERROR,
                        "Invalid JSON syntax. Check quotes, commas, brackets, and values.",
                        "json-syntax",
                    )
                }
            }
        }
        return result
    }

    fun analyzeAll(files: Map<String, String>): List<ProjectDiagnostic> =
        files.flatMap { (name, source) -> analyze(name, source) }
            .sortedWith(compareBy<ProjectDiagnostic> { it.file }.thenBy { it.line }.thenBy { it.column })
}
