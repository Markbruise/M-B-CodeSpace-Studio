package com.markbruise.codespace

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.platform.app.InstrumentationRegistry
import io.github.rosemoe.sora.widget.CodeEditor
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test

class StudioNavigationTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun settingsNavigationAndThemeSelectionAreAvailable() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            composeRule.activity.requestedOrientation,
        )
        assertEquals(
            Configuration.ORIENTATION_LANDSCAPE,
            composeRule.activity.resources.configuration.orientation,
        )
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("main.py").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("M-B CodeSpace Studio").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Code editor").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Workspace settings").performClick()

        composeRule.onNodeWithText("Appearance").assertIsDisplayed()
        composeRule.onNodeWithText("Dark").performClick()
        composeRule.onNodeWithText("Dark").assertIsSelected()
    }

    @Test
    fun settingsCanReturnToHome() {
        composeRule.onNodeWithContentDescription("Workspace settings").performClick()
        composeRule.onNodeWithText("Back").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("main.py").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Starter Project").assertIsDisplayed()
    }

    @Test
    fun updateCenterIsAvailableInsideSettings() {
        composeRule.onNodeWithContentDescription("Workspace settings").performClick()
        composeRule.onNodeWithText("Update Center").performClick()

        composeRule.onNodeWithText("Installed version: ${BuildConfig.VERSION_NAME}").assertIsDisplayed()
        composeRule.onNodeWithText("Check for updates").assertIsDisplayed()
        composeRule.onNodeWithText("Check extensions").assertIsDisplayed()
        composeRule.onNodeWithText("Project templates").assertIsDisplayed()
        composeRule.onNodeWithText("AI provider configuration").assertIsDisplayed()
        composeRule.onNodeWithText("Extension updates").assertIsDisplayed()
        composeRule.onNodeWithText("Update history").assertIsDisplayed()

        composeRule.onNodeWithText("Back").performClick()
        composeRule.onNodeWithText("Appearance").assertIsDisplayed()
    }

    @Test
    fun aiStudioNavigationOpensAndRendersWithoutCrashing() {
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithContentDescription("Main navigation")
                .fetchSemanticsNodes().isNotEmpty()
        }

        // Freeze Compose's test clock before navigation so NavHost transitions
        // cannot race the test's measure/semantics synchronization on API 21/30.
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithContentDescription("Main navigation").performClick()
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onNodeWithText("AI Studio").performClick()
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        composeRule.onNodeWithText(
            "Provider configuration, chat, coding tasks, and reviewed file edits",
        ).assertIsDisplayed()
    }

    @Test
    fun extensionManagementIsReachableAndRejectsInsecureMarketplaceUrls() {
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithContentDescription("Open extensions")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithContentDescription("Open extensions").performClick()
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Manage packages and catalogs").assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("No extensions installed.")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("No extensions installed.").assertIsDisplayed()

        composeRule.onNodeWithText("Add marketplace").performClick()
        composeRule.onNodeWithText("Marketplace name").performTextInput("Insecure source")
        composeRule.onNodeWithText("HTTPS catalog URL")
            .performTextInput("http://example.org/catalog.json")
        composeRule.onNodeWithText("Add").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(
                "The marketplace URL must be a valid HTTPS URL without user info or a fragment.",
            ).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(
            "The marketplace URL must be a valid HTTPS URL without user info or a fragment.",
        ).assertIsDisplayed()
    }

    @Test
    fun workspaceCreatesAndOpensAProjectFile() {
        val fileName = "workspace-test-${System.currentTimeMillis()}.txt"
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("main.py").fetchSemanticsNodes().isNotEmpty()
        }
        if (composeRule.activity.resources.configuration.screenWidthDp < 710) {
            composeRule.onNodeWithContentDescription("Open file tools").performClick()
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("+ File").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("+ File").performClick()
        composeRule.onNodeWithText("File name or path").performTextInput(fileName)
        composeRule.onNodeWithText("Create").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(fileName).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(composeRule.onAllNodesWithText(fileName).fetchSemanticsNodes().isNotEmpty())
        composeRule.runOnIdle {
            val editor = findCodeEditor(composeRule.activity.window.decorView)
                ?: error("The native editor was not attached.")
            editor.setText("Editable text")
        }
        composeRule.onNodeWithText("Save").performClick()
        val store = (composeRule.activity.application as StudioApplication).projectStore
        composeRule.waitUntil(timeoutMillis = 5_000) { store.readFile(fileName) == "Editable text" }
        assertEquals("Editable text", store.readFile(fileName))
    }

    @Test
    fun editorRecoverySurvivesActivityRecreationAndCanBeSaved() {
        val fileName = "recovery-e2e-${System.currentTimeMillis()}.txt"
        val editedText = "Unsaved work survives workspace recreation."
        val store = (composeRule.activity.application as StudioApplication).projectStore

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("main.py").fetchSemanticsNodes().isNotEmpty()
        }
        if (composeRule.activity.resources.configuration.screenWidthDp < 710) {
            composeRule.onNodeWithContentDescription("Open file tools").performClick()
        }
        composeRule.onNodeWithText("+ File").performClick()
        composeRule.onNodeWithText("File name or path").performTextInput(fileName)
        composeRule.onNodeWithText("Create").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText(fileName).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.runOnIdle {
            val editor = findCodeEditor(composeRule.activity.window.decorView)
                ?: error("The native editor was not attached.")
            editor.setText(editedText)
        }

        composeRule.waitUntil(timeoutMillis = 8_000) {
            store.readRecovery(fileName) == editedText
        }

        composeRule.activityRule.scenario.recreate()

        composeRule.waitUntil(timeoutMillis = 8_000) {
            val editor = findCodeEditor(composeRule.activity.window.decorView)
            editor?.text?.toString() == editedText
        }

        composeRule.onNodeWithText("Save file").performClick()
        composeRule.waitUntil(timeoutMillis = 8_000) {
            store.readFile(fileName) == editedText && store.readRecovery(fileName) == null
        }
        assertEquals(editedText, store.readFile(fileName))
        assertEquals(null, store.readRecovery(fileName))
    }

    @Test
    fun localProjectCanBeCreated() {
        val store = (composeRule.activity.application as StudioApplication).projectStore
        val originalProject = store.activeProject()
        val projectName = "WorkspaceTest${System.currentTimeMillis()}"
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("main.py").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Projects panel").performClick()
        composeRule.onNodeWithText("+ Project").performClick()
        composeRule.onNodeWithText("Project name").performTextInput(projectName)
        composeRule.onNodeWithText("Create").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithContentDescription("Current project $projectName")
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("Current project $projectName").assertIsDisplayed()
        store.openProject(originalProject)
    }

    @Test
    fun builtInTemplatesCreateRealStructuresAtSelectedLocations() {
        val store = (composeRule.activity.application as StudioApplication).projectStore
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val originalProject = store.activeProject()
        val location = "templates-${System.currentTimeMillis()}"
        try {
            BuiltInProjectTemplates.all.forEach { template ->
                val name = "sample-${template.id}"
                store.createProject(name, location, template.id, template.language)
                assertEquals("$location/$name", store.activeProject())
                assertTrue("$location/$name" in store.projectNames())
                assertEquals(template.files.keys.sorted(), store.listFiles())
                template.files.forEach { (path, expected) ->
                    assertEquals(expected, store.readFile(path))
                }
            }
        } finally {
            store.openProject(originalProject)
            val createdLocation = File(context.filesDir, "projects/$location")
            assertTrue(
                "The isolated test projects must be removable.",
                !createdLocation.exists() || createdLocation.deleteRecursively(),
            )
        }
    }

    @Test
    fun aiGeneratedProjectFilesAreValidatedAndCreatedOnlyInANewFolder() {
        val store = (composeRule.activity.application as StudioApplication).projectStore
        val folder = "generated-${System.currentTimeMillis()}"
        val parsed = AiGeneratedProjectParser.parse(
            """{"files":[{"path":"src/main.py","content":"print('hello')\n"},{"path":"README.md","content":"Generated"}]}""",
        )
        try {
            assertThrows(IOException::class.java) {
                AiGeneratedProjectParser.parse(
                    """{"files":[{"path":"../outside.txt","content":"unsafe"}]}""",
                )
            }
            assertThrows(IOException::class.java) {
                AiGeneratedProjectParser.parse(
                    """{"files":[{"path":"src","content":"file"},{"path":"src/main.py","content":"child"}]}""",
                )
            }
            store.createGeneratedProject(folder, parsed)
            assertEquals("print('hello')\n", store.readFile("$folder/src/main.py"))
            assertEquals("Generated", store.readFile("$folder/README.md"))
            assertThrows(IOException::class.java) {
                store.createGeneratedProject(folder, parsed)
            }
        } finally {
            if (folder in store.listDirectories()) store.deletePath(folder)
        }
    }

    @Test
    fun primaryNavigationOpensTheNewProjectWizard() {
        composeRule.onNodeWithContentDescription("Main navigation").performClick()
        composeRule.onNodeWithText("New Project").performClick()
        composeRule.onNodeWithText("Location inside Projects (optional)").assertIsDisplayed()
        composeRule.onNodeWithText("Android Project").assertIsDisplayed()
        composeRule.onNodeWithText("Kotlin Project").assertIsDisplayed()
        composeRule.onNodeWithText("Import from GitHub").assertIsDisplayed()
        composeRule.onNodeWithText("AI Project Builder").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Main navigation").performClick()
        composeRule.onNodeWithText("AI Studio").assertIsDisplayed()
        composeRule.onNodeWithText("Source Control").assertIsDisplayed()
        composeRule.onNodeWithText("Build & Deploy").assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodesWithText("Extensions").fetchSemanticsNodes().isNotEmpty(),
        )
        composeRule.onNodeWithText("AI Studio").performClick()
        composeRule.onNodeWithText("Provider configuration, chat, coding tasks, and reviewed file edits")
            .assertIsDisplayed()
        assertTrue(
            composeRule.onAllNodesWithText("GitHub Copilot").fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test
    fun compactLandscapeKeepsTheEditorUsable() {
        val store = (composeRule.activity.application as StudioApplication).projectStore
        composeRule.setContent {
            androidx.compose.material3.MaterialTheme {
                Box(Modifier.size(width = 600.dp, height = 360.dp)) {
                    WorkspaceScreen(store = store, onOpenSettings = {})
                }
            }
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithText("main.py").fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithContentDescription("Code editor").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("M-B CodeSpace Studio").assertIsDisplayed()
    }

    @Test
    fun projectStoreSupportsNestedFileOperationsAndRejectsTraversal() {
        val store = (composeRule.activity.application as StudioApplication).projectStore
        val folder = "operations-${System.currentTimeMillis()}"
        val original = "$folder/first.kt"
        val renamed = "$folder/second.kt"
        store.createFolder(folder)
        store.createFile(original)
        store.saveFile(original, "fun main() = Unit")
        store.movePath(original, renamed)

        assertEquals("fun main() = Unit", store.readFile(renamed))
        assertTrue(store.searchFiles("fun main").results.any { it.path == renamed })
        assertThrows(IOException::class.java) { store.createFile("../outside.kt") }
        assertThrows(IOException::class.java) { store.movePath(folder, "$folder/child") }

        store.deletePath(folder)
        assertTrue(folder !in store.listDirectories())
        assertTrue(renamed !in store.listFiles())
    }

    @Test
    fun oversizedFilesAreExcludedFromEditorRestoreAndCannotBeReadOrSaved() {
        val store = (composeRule.activity.application as StudioApplication).projectStore
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "oversized-${System.currentTimeMillis()}.txt"
        val previousActiveFile = store.activeFile()
        val file = File(context.filesDir, "projects/${store.activeProject()}/$name")
        try {
            store.createFile(name)
            file.writeBytes(ByteArray(4 * 1024 * 1024 + 1))
            store.saveActiveFile(name)

            assertThrows(IOException::class.java) { store.readFile(name) }
            assertThrows(IOException::class.java) { store.saveFile(name, "x".repeat(4 * 1024 * 1024 + 1)) }
            assertTrue(store.readWorkspaceSnapshot().activeFile != name)
        } finally {
            store.deletePath(name)
            store.saveActiveFile(previousActiveFile)
        }
    }

    @Test
    fun dirtyDocumentRecoveryCanBeRestoredOrCleared() {
        val store = (composeRule.activity.application as StudioApplication).projectStore
        val name = "recovery-${System.currentTimeMillis()}.ts"
        store.createFile(name)
        store.saveRecovery(name, "const recovered: boolean = true")

        assertEquals("const recovered: boolean = true", store.readRecovery(name))
        assertThrows(IOException::class.java) { store.movePath(name, "$name.moved") }
        assertThrows(IOException::class.java) { store.deletePath(name) }
        store.clearRecovery(name)
        assertEquals(null, store.readRecovery(name))
        store.deletePath(name)
    }

    @Test
    fun projectArchiveRoundTripsAndRejectsZipSlip() {
        val store = (composeRule.activity.application as StudioApplication).projectStore
        val originalProject = store.activeProject()
        val fileName = "archive-${System.currentTimeMillis()}.json"
        store.createFile(fileName)
        store.saveFile(fileName, """{"ready":true}""")

        val archive = ByteArrayOutputStream()
        store.exportProject(archive)
        val importedProject = "Imported${System.currentTimeMillis()}"
        store.importProject(importedProject, ByteArrayInputStream(archive.toByteArray()))
        try {
            store.openProject(importedProject)
            assertEquals("""{"ready":true}""", store.readFile(fileName))
        } finally {
            store.openProject(originalProject)
        }
        store.deletePath(fileName)

        val malicious = ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { zip ->
                zip.putNextEntry(ZipEntry("../escaped.txt"))
                zip.write("unsafe".toByteArray())
                zip.closeEntry()
            }
        }
        assertThrows(IOException::class.java) {
            store.importProject("Unsafe${System.currentTimeMillis()}", ByteArrayInputStream(malicious.toByteArray()))
        }
    }

    @Test
    fun fileNamesSelectTheExpectedEditorLanguage() {
        assertEquals(StudioFileLanguage.HTML, StudioFileLanguage.fromFileName("index.html"))
        assertEquals(StudioFileLanguage.CSS, StudioFileLanguage.fromFileName("style.css"))
        assertEquals(StudioFileLanguage.JAVASCRIPT, StudioFileLanguage.fromFileName("main.js"))
        assertEquals(StudioFileLanguage.TYPESCRIPT, StudioFileLanguage.fromFileName("main.ts"))
        assertEquals(StudioFileLanguage.JSON, StudioFileLanguage.fromFileName("config.json"))
        assertEquals(StudioFileLanguage.MARKDOWN, StudioFileLanguage.fromFileName("README.md"))
        assertEquals(StudioFileLanguage.XML, StudioFileLanguage.fromFileName("layout.xml"))
        assertEquals(StudioFileLanguage.KOTLIN, StudioFileLanguage.fromFileName("MainActivity.kt"))
    }

    @Test
    fun projectPreviewExecutesJavaScriptAndServesOnlyLocalProjectAssets() {
        val store = (composeRule.activity.application as StudioApplication).projectStore
        val projectName = store.activeProject()
        val folder = "preview-${System.currentTimeMillis()}"
        val htmlPath = "$folder/index.html"
        val scriptPath = "$folder/app.js"
        store.createFolder(folder)
        var webView: WebView? = null
        try {
            store.createFile(htmlPath)
            store.createFile(scriptPath)
            store.createFile("$folder/.env.js")
            store.saveFile(
                htmlPath,
                """<!doctype html><html><head></head><body><script src="app.js"></script></body></html>""",
            )
            store.saveFile(scriptPath, """console.log("codespace-preview-ran")""")

            val engine = WebPreviewEngine(store)
            val document = engine.prepare(projectName, htmlPath)
            assertTrue(document.html.contains("Content-Security-Policy"))
            assertEquals(
                "text/javascript",
                engine.readAsset(projectName, document.baseUrl.substringBeforeLast('/') + "/app.js")
                    ?.mimeType,
            )
            assertEquals(null, engine.readAsset(projectName, "https://example.com/app.js"))
            assertThrows(IOException::class.java) {
                engine.readAsset(
                    projectName,
                    document.baseUrl.substringBeforeLast('/') + "/.env.js",
                )
            }

            val outputReceived = CountDownLatch(1)
            var consoleOutput: String? = null
            composeRule.setContent {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.blockNetworkLoads = true
                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView,
                                    request: WebResourceRequest,
                                ): WebResourceResponse {
                                    val asset = engine.readAsset(projectName, request.url.toString())
                                        ?: return WebResourceResponse(
                                            "text/plain",
                                            "UTF-8",
                                            403,
                                            "Blocked",
                                            emptyMap(),
                                            ByteArrayInputStream(ByteArray(0)),
                                        )
                                    return WebResourceResponse(
                                        asset.mimeType,
                                        "UTF-8",
                                        ByteArrayInputStream(asset.bytes),
                                    )
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                    if (message.message().contains("codespace-preview-ran")) {
                                        consoleOutput = message.message()
                                        outputReceived.countDown()
                                    }
                                    return true
                                }
                            }
                            loadDataWithBaseURL(document.baseUrl, document.html, "text/html", "UTF-8", null)
                            webView = this
                        }
                    },
                )
            }
            assertTrue(outputReceived.await(10, TimeUnit.SECONDS))
            assertEquals("codespace-preview-ran", consoleOutput)
        } finally {
            composeRule.runOnIdle {
                webView?.apply {
                    stopLoading()
                    (parent as? ViewGroup)?.removeView(this)
                    destroy()
                }
            }
            store.deletePath(folder)
        }
    }

    @Test
    fun executionLimitsRejectUnsafeDirectoriesAndExcessiveTimeouts() {
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionRequest(
                projectName = "Project",
                command = "future-runtime",
                workingDirectory = "../other",
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionRequest(
                projectName = "Project",
                command = "future-runtime",
                environment = mapOf("LD_PRELOAD" to "/tmp/library.so"),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExecutionLimits(timeoutMillis = ExecutionLimits.MAX_TIMEOUT_MILLIS + 1)
        }
    }

    @Test
    fun nativeEditorSupportsUndoRedoAndFindReplace() {
        var editor: CodeEditor? = null
        composeRule.setContent {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    CodeEditor(context).apply {
                        setEditorLanguage(StudioCodeLanguage(StudioFileLanguage.JAVASCRIPT))
                        setText("")
                        editor = this
                    }
                },
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000) { editor != null }
        composeRule.runOnIdle {
            val current = checkNotNull(editor)
            current.insertText("const value = 1", 0)
            assertEquals("const value = 1", current.text.toString())
            current.undo()
            assertEquals("", current.text.toString())
            current.redo()
            assertEquals("const value = 1", current.text.toString())
            current.searcher.search("value", io.github.rosemoe.sora.widget.EditorSearcher.SearchOptions(false, false))
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            editor?.searcher?.getMatchedPositionCount() == 1
        }
        composeRule.runOnIdle {
            val current = checkNotNull(editor)
            assertTrue(current.searcher.gotoNext())
            current.searcher.replaceCurrentMatch("count")
            assertEquals("const count = 1", current.text.toString())
            current.release()
        }
    }

    @Test
    fun editorPerformanceSmokeRecordsLoadEditAndMemoryBaseline() {
        var editor: CodeEditor? = null
        composeRule.setContent {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    CodeEditor(context).apply {
                        setEditorLanguage(StudioCodeLanguage(StudioFileLanguage.PLAIN_TEXT))
                        editor = this
                    }
                },
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000) { editor != null }

        val measurements = mutableListOf<String>()
        val sizes = listOf(1_024, 64 * 1_024, 256 * 1_024, 512 * 1_024)
        composeRule.runOnIdle {
            val current = checkNotNull(editor)
            for (size in sizes) {
                val source = buildString(size) { repeat(size) { append('x') } }
                val loadStart = SystemClock.elapsedRealtimeNanos()
                current.setText(source)
                val loadMillis = (SystemClock.elapsedRealtimeNanos() - loadStart) / 1_000_000.0

                val editStart = SystemClock.elapsedRealtimeNanos()
                current.insertText("y", size / 2)
                val editMillis = (SystemClock.elapsedRealtimeNanos() - editStart) / 1_000_000.0
                assertEquals(size + 1, current.text.length)

                val memoryInfo = Debug.MemoryInfo()
                Debug.getMemoryInfo(memoryInfo)
                measurements += "chars=$size loadMs=$loadMillis editMs=$editMillis pssKb=${memoryInfo.totalPss}"
            }
            current.release()
        }
        Log.i("MBCS_PERF_BASELINE", measurements.joinToString(separator = " | "))
        assertEquals(sizes.size, measurements.size)
    }

    private fun findCodeEditor(view: View): CodeEditor? {
        if (view is CodeEditor) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findCodeEditor(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }
}
