package com.markbruise.codespace

import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class EditorDiagnosticSchedulerTest {
    @Test
    fun debouncesEditsAndPublishesTheLatestSnapshot() = runBlocking {
        val analyzedSources = mutableListOf<String>()
        val results = mutableListOf<EditorDiagnosticResult>()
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
            assertEquals(listOf("debugger"), results.single().diagnostics.map { it.code })
        } finally {
            scheduler.cancel()
        }
    }

    @Test
    fun refreshesDiagnosticsAfterAnEdit() = runBlocking {
        val results = mutableListOf<EditorDiagnosticResult>()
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
            assertTrue(results[0].diagnostics.isEmpty())

            scheduler.schedule(mapOf("main.js" to "debugger;"))
            withTimeout(2_000) {
                while (results.size < 2) delay(5)
            }
            assertEquals("debugger", results[1].diagnostics.single().code)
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

    @Test
    fun analyzesEachOpenDocumentWithoutMixingFileLocations() = runBlocking {
        val results = mutableListOf<EditorDiagnosticResult>()
        val scheduler = EditorDiagnosticScheduler(
            scope = this,
            debounceMillis = 10,
            onDiagnostics = results::add,
        )
        try {
            scheduler.schedule(mapOf("src/main.js" to "debugger;", "tests/test.py" to "TODO"))
            withTimeout(2_000) {
                while (results.isEmpty()) delay(5)
            }

            assertEquals(
                listOf("src/main.js" to "debugger", "tests/test.py" to "todo"),
                results.single().diagnostics.map { it.file to it.code },
            )
            assertEquals(
                mapOf("src/main.js" to "debugger;", "tests/test.py" to "TODO"),
                results.single().sources,
            )
        } finally {
            scheduler.cancel()
        }
    }

    @Test
    fun ignoresAnAnalysisThatCompletesAfterANewerSnapshotWasScheduled() = runBlocking {
        val staleAnalysisStarted = CountDownLatch(1)
        val finishStaleAnalysis = CountDownLatch(1)
        val results = mutableListOf<EditorDiagnosticResult>()
        val scheduler = EditorDiagnosticScheduler(
            scope = this,
            debounceMillis = 0,
            analyze = { snapshot ->
                if (snapshot.getValue("main.js") == "stale") {
                    staleAnalysisStarted.countDown()
                    finishStaleAnalysis.await(2, TimeUnit.SECONDS)
                }
                ProjectDiagnostics.analyzeAll(snapshot)
            },
            onDiagnostics = results::add,
        )

        try {
            scheduler.schedule(mapOf("main.js" to "stale"))
            assertTrue(withContext(Dispatchers.IO) { staleAnalysisStarted.await(2, TimeUnit.SECONDS) })
            scheduler.schedule(mapOf("main.js" to "debugger;"))
            finishStaleAnalysis.countDown()

            withTimeout(2_000) {
                while (results.isEmpty()) delay(5)
            }
            assertEquals(listOf("debugger"), results.single().diagnostics.map { it.code })
        } finally {
            finishStaleAnalysis.countDown()
            scheduler.cancel()
        }
    }
}
