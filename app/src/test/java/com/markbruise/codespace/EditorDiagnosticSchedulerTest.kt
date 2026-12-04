package com.markbruise.codespace

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorDiagnosticSchedulerTest {
    @Test
    fun debouncesEditsAndPublishesTheLatestSnapshot() = runBlocking {
        val analyzedSources = mutableListOf<String>()
        val results = mutableListOf<List<ProjectDiagnostic>>()
        val scheduler = EditorDiagnosticScheduler(
            scope = this,
            debounceMillis = 80,
            analyze = { snapshot ->
                val source = snapshot.getValue("main.js")
                analyzedSources += source
                ProjectDiagnostics.analyze("main.js", source)
            },
            onDiagnostics = results::add,
        )

        try {
            scheduler.schedule(mapOf("main.js" to "// TODO"))
            delay(20)
            scheduler.schedule(mapOf("main.js" to "debugger;"))
            withTimeout(2_000) {
                while (results.isEmpty()) delay(5)
            }

            assertEquals(listOf("debugger;"), analyzedSources)
            assertEquals(listOf("debugger"), results.single().map { it.code })
        } finally {
            scheduler.cancel()
        }
    }

    @Test
    fun refreshesDiagnosticsAfterAnEdit() = runBlocking {
        val results = mutableListOf<List<ProjectDiagnostic>>()
        val scheduler = EditorDiagnosticScheduler(
            scope = this,
            debounceMillis = 20,
            onDiagnostics = results::add,
        )

        try {
            scheduler.schedule(mapOf("main.js" to "const value = 1;"))
            withTimeout(2_000) {
                while (results.size < 1) delay(5)
            }
            assertTrue(results[0].isEmpty())

            scheduler.schedule(mapOf("main.js" to "debugger;"))
            withTimeout(2_000) {
                while (results.size < 2) delay(5)
            }
            assertEquals("debugger", results[1].single().code)
        } finally {
            scheduler.cancel()
        }
    }

    @Test
    fun mapsDiagnosticLineAndColumnToEditorCoordinates() {
        val finding = ProjectDiagnostics.analyze("src/main.js", "\n  debugger;").single()

        assertEquals(EditorPosition(line = 1, column = 2), finding.toEditorPosition())
    }

    @Test
    fun keepsMultipleDiagnosticsForOneFile() {
        val findings = ProjectDiagnostics.analyze("main.js", "debugger; // TODO  \ndebugger;")

        assertEquals(4, findings.size)
        assertTrue(findings.all { it.file == "main.js" })
    }
}
