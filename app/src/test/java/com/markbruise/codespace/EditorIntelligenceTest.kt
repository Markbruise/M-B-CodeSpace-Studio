package com.markbruise.codespace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditorIntelligenceTest {
    @Test
    fun decoratesOnlyTheMatchingFileAtItsReportedLineAndColumn() {
        val active = ProjectDiagnostics.analyze("src/main.js", "\n  debugger;").single()
        val other = active.copy(file = "src/other.js")

        assertEquals(
            listOf(
                EditorDiagnosticDecoration(
                    lineIndex = 1,
                    columnIndex = 2,
                    severity = ProjectDiagnostic.Severity.WARNING,
                    message = active.message,
                    code = "debugger",
                ),
            ),
            editorDiagnosticDecorations("src/main.js", "\n  debugger;", listOf(active, other)),
        )
    }

    @Test
    fun mapsErrorWarningAndInformationSeverityForEditorDecorations() {
        val diagnostics = listOf(
            ProjectDiagnostic("main.js", 1, 1, ProjectDiagnostic.Severity.ERROR, "error", "e"),
            ProjectDiagnostic("main.js", 2, 1, ProjectDiagnostic.Severity.WARNING, "warning", "w"),
            ProjectDiagnostic("main.js", 3, 1, ProjectDiagnostic.Severity.INFO, "info", "i"),
        )

        assertEquals(
            listOf(
                ProjectDiagnostic.Severity.ERROR,
                ProjectDiagnostic.Severity.WARNING,
                ProjectDiagnostic.Severity.INFO,
            ),
            editorDiagnosticDecorations("main.js", "a\nb\nc", diagnostics).map { it.severity },
        )
    }

    @Test
    fun navigationMovesInBothDirectionsAndWraps() {
        val diagnostics = ProjectDiagnostics.analyze("main.js", "TODO\ndebugger;\nTODO")

        assertEquals(
            diagnostics[1],
            adjacentDiagnostic(diagnostics, diagnostics[0], DiagnosticDirection.NEXT),
        )
        assertEquals(
            diagnostics[0],
            adjacentDiagnostic(diagnostics, diagnostics[1], DiagnosticDirection.PREVIOUS),
        )
        assertEquals(
            diagnostics.last(),
            adjacentDiagnostic(diagnostics, diagnostics.first(), DiagnosticDirection.PREVIOUS),
        )
    }

    @Test
    fun quickFixRequiresTheExactSourceLineAndUsesTheDiagnosticFix() {
        val diagnostic = ProjectDiagnostics.analyze("main.py", "print('hi')  ")
            .single { it.code == "trailing-whitespace" }

        assertEquals("print('hi')", applicableQuickFixReplacement(diagnostic, "print('hi')  "))
        assertNull(applicableQuickFixReplacement(diagnostic, "print('changed')  "))
        assertNull(applicableQuickFixReplacement(diagnostic.copy(quickFix = null), "print('hi')  "))
    }

    @Test
    fun quickFixApplicationChangesOnlyTheValidatedLine() {
        val source = "first  \nsecond\n"
        val diagnostic = ProjectDiagnostics.analyze("main.py", source)
            .single { it.code == "trailing-whitespace" }

        assertEquals("first\nsecond\n", applyQuickFixToSource(source, diagnostic))
        assertNull(applyQuickFixToSource("changed\nsecond\n", diagnostic))
    }

    @Test
    fun problemLocationIncludesTheFileAndOneBasedLineAndColumn() {
        val diagnostic = ProjectDiagnostics.analyze("src/main.js", "\n  debugger;").single()

        assertEquals("src/main.js:2:3", diagnostic.problemLocation())
        assertEquals(
            ProblemDiagnosticItem(
                ProjectDiagnostic.Severity.WARNING,
                diagnostic.message,
                "src/main.js:2:3",
            ),
            diagnostic.toProblemDiagnosticItem(),
        )
    }

    @Test
    fun keepsOnlyDiagnosticsForCurrentOpenDocumentSnapshots() {
        val result = EditorDiagnosticResult(
            sources = mapOf("a.js" to "TODO", "b.js" to "debugger;"),
            diagnostics = ProjectDiagnostics.analyzeAll(
                mapOf("a.js" to "TODO", "b.js" to "debugger;"),
            ),
        )

        assertEquals(
            listOf("b.js"),
            currentDiagnostics(result, mapOf("a.js" to "changed", "b.js" to "debugger;"))
                .map { it.file },
        )
        assertEquals(
            emptyList<ProjectDiagnostic>(),
            currentDiagnostics(result, mapOf("a.js" to "changed")),
        )
    }
}
