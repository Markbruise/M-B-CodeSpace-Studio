package com.markbruise.codespace

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageIntelligenceTest {
    @Test
    fun indexesClassesFunctionsVariablesAndImportsAcrossLanguages() {
        val index = ProjectSymbolIndex.build(
            mapOf(
                "src/main.js" to """
                    import { Widget as View } from "widgets";
                    class Screen {}
                    function render() {}
                    const count = 1;
                """.trimIndent(),
                "src/main.py" to """
                    from helpers import make_view
                    class Page:
                        pass
                    def build():
                        value = 1
                """.trimIndent(),
            ),
        )

        assertTrue(index.symbols.any { it.name == "Screen" && it.kind == ProjectSymbolKind.CLASS })
        assertTrue(index.symbols.any { it.name == "render" && it.kind == ProjectSymbolKind.FUNCTION })
        assertTrue(index.symbols.any { it.name == "count" && it.kind == ProjectSymbolKind.VARIABLE })
        assertEquals(7, index.symbols.single { it.name == "count" }.column)
        assertTrue(index.symbols.any { it.name == "Page" && it.kind == ProjectSymbolKind.CLASS })
        assertTrue(index.symbols.any { it.name == "build" && it.kind == ProjectSymbolKind.FUNCTION })
        assertTrue(index.symbols.any { it.name == "make_view" && it.kind == ProjectSymbolKind.IMPORT })
        assertTrue(index.symbols.any { it.name == "View" && it.kind == ProjectSymbolKind.IMPORT })
    }

    @Test
    fun boundsIndexSourcesAndPrefersOpenBufferContents() {
        val bounded = boundProjectSources(
            diskSources = mapOf("main.js" to "class Disk {}", "large.js" to "x".repeat(600_000)),
            openBuffers = mapOf("main.js" to "class Buffer {}"),
        )

        assertEquals("class Buffer {}", bounded.sources["main.js"])
        assertFalse("large.js" in bounded.sources)
        assertTrue(bounded.truncated)
    }

    @Test
    fun completesFromKeywordsAndIndexedSymbolsWithContextFiltering() {
        val index = ProjectSymbolIndex.build(
            mapOf(
                "models.js" to "class Widget {}\nfunction calculate() {}\nconst value = 1;",
            ),
        )
        val provider = LocalLanguageIntelligenceProvider

        val general = provider.completions(
            CompletionRequest(
                file = "main.js",
                language = StudioFileLanguage.JAVASCRIPT,
                currentLine = "cal",
                line = 0,
                column = 3,
                symbolIndex = index,
            ),
        )
        val member = provider.completions(
            CompletionRequest(
                file = "main.js",
                language = StudioFileLanguage.JAVASCRIPT,
                currentLine = "object.cal",
                line = 0,
                column = 10,
                symbolIndex = index,
            ),
        )

        assertTrue(general.any { it.label == "calculate" })
        assertTrue(member.any { it.label == "calculate" })
        assertFalse(member.any { it.detail == "keyword" })
        assertEquals(3, completionPrefixLength("object.cal", 10))
    }

    @Test
    fun resolvesDefinitionsAndFindsFileLineReferences() {
        val index = ProjectSymbolIndex.build(
            mapOf(
                "src/model.js" to "class Widget {}\nconst item = new Widget();",
                "src/view.js" to "function show(item) { return item; }",
            ),
        )

        assertEquals(
            listOf("src/model.js" to 1),
            LocalLanguageIntelligenceProvider.definitions("Widget", index)
                .map { it.file to it.line },
        )
        assertEquals(
            listOf("src/model.js" to 1, "src/model.js" to 2),
            LocalLanguageIntelligenceProvider.references("Widget", index).results
                .map { it.file to it.line },
        )
        assertEquals(
            SymbolReference("Widget", "src/model.js", 1, 7, "class Widget {}"),
            definitionTarget("Widget", index),
        )
        assertNull(definitionTarget("Missing", index))
    }

    @Test
    fun prefersCurrentFileDefinitionsAndReturnsNearbyDocumentation() {
        val index = ProjectSymbolIndex.build(
            mapOf(
                "a.kt" to "/** Shared declaration docs. */\nfun render() = Unit",
                "b.kt" to "// Local render docs\nfun render() = Unit",
            ),
        )

        assertEquals("b.kt", definitionTarget("render", index, currentFile = "b.kt")?.file)
        assertEquals(
            SymbolDocumentation(
                name = "render",
                signature = "fun render() = Unit",
                file = "b.kt",
                line = 2,
                description = "Local render docs",
            ),
            symbolDocumentation("render", index, currentFile = "b.kt"),
        )
    }

    @Test
    fun renamesWholeIdentifierMatchesAndRejectsInvalidOrConflictingNames() {
        val index = ProjectSymbolIndex.build(
            mapOf(
                "main.kt" to "fun render() = Unit\nrender()\nrenderer()",
                "view.kt" to "// render is referenced here\nrender()",
            ),
        )

        val renamed = renameSymbolSources("render", "draw", index)
        assertEquals(4, renamed.occurrences)
        assertEquals(
            "fun draw() = Unit\ndraw()\nrenderer()",
            renamed.sources["main.kt"],
        )
        assertEquals(
            "// draw is referenced here\ndraw()",
            renamed.sources["view.kt"],
        )
        assertTrue(renameSymbolSources("render", "bad name", index).error != null)
        assertTrue(renameSymbolSources("render", "draw", index.copy(truncated = true)).error != null)

        val conflictIndex = ProjectSymbolIndex.build(
            mapOf("main.kt" to "fun render() = Unit\nfun draw() = Unit"),
        )
        assertTrue(renameSymbolSources("render", "draw", conflictIndex).error != null)
    }

    @Test
    fun indexesArrowFunctionsAndCompletesLanguageBuiltins() {
        val index = ProjectSymbolIndex.build(
            mapOf(
                "app.js" to "const calculate = (value) => value + 1;",
                "Main.java" to "public class Main {\n    public static void launch() {}\n}",
                "main.py" to "async def load_data():\n    return []",
            ),
        )
        assertTrue(index.symbols.any { it.name == "calculate" && it.kind == ProjectSymbolKind.FUNCTION })
        assertTrue(index.symbols.any { it.name == "launch" && it.kind == ProjectSymbolKind.FUNCTION })
        assertTrue(index.symbols.any { it.name == "load_data" && it.kind == ProjectSymbolKind.FUNCTION })
        val suggestions = LocalLanguageIntelligenceProvider.completions(
            CompletionRequest(
                file = "main.py",
                language = StudioFileLanguage.PYTHON,
                currentLine = "pri",
                line = 0,
                column = 3,
                symbolIndex = index,
            ),
        )
        assertTrue(suggestions.any { it.label == "print" && it.detail == "built-in" })
    }

    @Test
    fun capsLargeSymbolIndexesAndReferenceSearches() {
        val declarations = (1..20_001).joinToString("\n") { "class Type$it {}" }
        val index = ProjectSymbolIndex.build(mapOf("main.kt" to declarations))
        val references = LocalLanguageIntelligenceProvider.references(
            "Widget",
            ProjectSymbolIndex.build(mapOf("main.js" to List(600) { "Widget" }.joinToString(" "))),
        )

        assertEquals(20_000, index.symbols.size)
        assertTrue(index.truncated)
        assertEquals(500, references.results.size)
        assertTrue(references.truncated)
    }

    @Test
    fun routesDiagnosticsThroughTheLanguageProvider() {
        val findings = LocalLanguageIntelligenceProvider.diagnostics(
            mapOf("src/main.js" to "debugger;"),
        )

        assertEquals(listOf("debugger"), findings.map { it.code })
    }

    @Test
    fun locatesIdentifiersAtCursorAndHandlesWhitespace() {
        assertEquals("Widget", identifierAt("class Widget {}", 0, 9))
        assertEquals("Widget", identifierAt("class Widget {}", 0, 12))
        assertNull(identifierAt("class Widget {}", 0, 13))
        assertNull(identifierAt("x".repeat(257), 0, 128))
    }

    @Test
    fun symbolIndexSchedulerDebouncesAndIgnoresStaleSnapshots() = runBlocking {
        val results = mutableListOf<ProjectSymbolIndex>()
        val scheduler = SymbolIndexScheduler(this, debounceMillis = 40, onIndex = results::add)
        try {
            scheduler.schedule(mapOf("main.js" to "class Old {}"))
            delay(10)
            scheduler.schedule(mapOf("main.js" to "class Current {}"))
            withTimeout(2_000) {
                while (results.isEmpty()) delay(5)
            }

            assertEquals(listOf("Current"), results.single().symbols.map { it.name })
            assertEquals(mapOf("main.js" to "class Current {}"), results.single().sources)
        } finally {
            scheduler.cancel()
        }
    }

    @Test
    fun completionRequestGateMarksEarlierRequestsStale() {
        val gate = CompletionRequestGate()
        val first = gate.begin()
        val second = gate.begin()

        assertFalse(gate.isCurrent(first))
        assertTrue(gate.isCurrent(second))
    }
}
