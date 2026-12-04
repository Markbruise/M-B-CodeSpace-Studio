package com.markbruise.codespace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectDiagnosticsTest {
    @Test
    fun reportsIndependentFindingsOnSameLine() {
        val findings = ProjectDiagnostics.analyze("src/app.js", "debugger; // TODO  ")
        assertEquals(3, findings.size)
        assertTrue(findings.any { it.code == "debugger" })
        assertTrue(findings.any { it.code == "todo" })
        assertTrue(findings.any { it.code == "trailing-whitespace" })
    }

    @Test
    fun providesSafeWhitespaceQuickFix() {
        val finding = ProjectDiagnostics.analyze("main.py", "print('hi')  ")
            .single { it.code == "trailing-whitespace" }
        assertEquals("print('hi')", finding.quickFix?.replacement)
        assertEquals("print('hi')  ", finding.quickFix?.expectedLine)
    }

    @Test
    fun offersDebuggerFixOnlyForAnIsolatedStatement() {
        val isolated = ProjectDiagnostics.analyze("main.js", "  debugger;  ")
            .single { it.code == "debugger" }
        val embedded = ProjectDiagnostics.analyze("main.js", "if (ready) debugger;")
            .single { it.code == "debugger" }

        assertEquals("  ", isolated.quickFix?.replacement)
        assertEquals(null, embedded.quickFix)
    }

    @Test
    fun ignoresUnsupportedFileTypes() {
        assertTrue(ProjectDiagnostics.analyze("image.png", "TODO").isEmpty())
    }

    @Test
    fun reportsMalformedJson() {
        val findings = ProjectDiagnostics.analyze("config.json", """{"name": }""")
        assertTrue(findings.any { it.severity == ProjectDiagnostic.Severity.ERROR })
    }

    @Test
    fun sortsAcrossFilesAndLines() {
        val findings = ProjectDiagnostics.analyzeAll(
            mapOf("z.js" to "TODO", "a.py" to "TODO\nTODO"),
        )
        assertEquals(listOf("a.py", "a.py", "z.js"), findings.map { it.file })
    }
}
