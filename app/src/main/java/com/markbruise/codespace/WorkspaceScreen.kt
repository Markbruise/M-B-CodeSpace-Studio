package com.markbruise.codespace

import android.net.Uri
import android.view.KeyEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticDetail
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticsContainer
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticRegion
import io.github.rosemoe.sora.lang.styling.Styles
import io.github.rosemoe.sora.lang.styling.color.ConstColor
import io.github.rosemoe.sora.lang.styling.line.LineBackground
import io.github.rosemoe.sora.lang.styling.line.LineGutterBackground
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.EditorSearcher
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import io.github.rosemoe.sora.widget.style.DiagnosticIndicatorStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Composable
fun WorkspaceScreen(
    store: StudioProjectStore,
    onOpenSettings: () -> Unit,
    gitHubIntegration: GitHubIntegration? = null,
    aiAssistantService: AiAssistantService? = null,
    onOpenExtensions: () -> Unit = {},
    onNavigateRoute: (String) -> Unit = {},
    projectRefreshKey: Int = 0,
    onUnsavedStateChanged: (Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var projectName by rememberSaveable { mutableStateOf(store.activeProject()) }
    val storageMutex = remember { Mutex() }
    val files = remember { mutableStateListOf<String>() }
    val directories = remember { mutableStateListOf<String>() }
    val projects = remember { mutableStateListOf<String>() }
    val searchResults = remember { mutableStateListOf<ProjectSearchResult>() }
    val executionOutput = remember { mutableStateListOf<ExecutionOutput>() }
    val tabs = remember { mutableStateListOf<String>() }
    val contents = remember { mutableStateMapOf<String, String>() }
    val dirtyFiles = remember { mutableStateListOf<String>() }
    var projectTextSnapshot by remember {
        mutableStateOf(ProjectTextSnapshot(emptyMap(), truncated = false))
    }
    var projectSymbols by remember { mutableStateOf(ProjectSymbolIndex.build(emptyMap())) }
    val projectSymbolsRef = remember { ProjectSymbolIndexRef() }
    var projectFilesLoading by remember { mutableStateOf(true) }
    var symbolIndexLoading by remember { mutableStateOf(true) }
    var symbolIndexTruncated by remember { mutableStateOf(false) }
    var symbolIndexError by remember { mutableStateOf<String?>(null) }
    var referenceResults by remember { mutableStateOf<List<SymbolReference>>(emptyList()) }
    var referencesTruncated by remember { mutableStateOf(false) }
    var referenceSymbol by remember { mutableStateOf<String?>(null) }
    var referencesLoading by remember { mutableStateOf(false) }
    var symbolRenameTarget by remember { mutableStateOf<String?>(null) }
    var symbolRenameValue by remember { mutableStateOf("") }
    var diagnosticResult by remember {
        mutableStateOf(EditorDiagnosticResult(emptyMap(), emptyList()))
    }
    var pendingDiagnosticNavigation by remember { mutableStateOf<ProjectDiagnostic?>(null) }
    var pendingDiagnosticQuickFix by remember { mutableStateOf<ProjectDiagnostic?>(null) }
    var pendingSymbolNavigation by remember { mutableStateOf<SymbolReference?>(null) }
    var diagnosticsRefreshVersion by remember { mutableIntStateOf(0) }

    val diagnosticScheduler = remember(scope) {
        EditorDiagnosticScheduler(scope) { diagnosticResult = it }
    }
    DisposableEffect(diagnosticScheduler) {
        onDispose { diagnosticScheduler.cancel() }
    }
    val symbolIndexScheduler = remember(scope) {
        SymbolIndexScheduler(scope) { index ->
            projectSymbols = index
            projectSymbolsRef.value = index
            symbolIndexTruncated = symbolIndexTruncated || index.truncated
            symbolIndexLoading = false
        }
    }
    DisposableEffect(symbolIndexScheduler) {
        onDispose { symbolIndexScheduler.cancel() }
    }
    LaunchedEffect(projectName, files.toList()) {
        projectFilesLoading = true
        symbolIndexLoading = true
        symbolIndexError = null
        symbolIndexTruncated = false
        projectTextSnapshot = ProjectTextSnapshot(emptyMap(), truncated = false)
        projectSymbols = ProjectSymbolIndex.build(emptyMap())
        projectSymbolsRef.value = projectSymbols
        try {
            projectTextSnapshot = withContext(Dispatchers.IO) { store.readProjectTextSnapshot() }
            projectFilesLoading = false
        } catch (error: IOException) {
            symbolIndexError = error.message ?: "Could not read project files for symbol indexing."
            projectFilesLoading = false
            symbolIndexLoading = false
        }
    }
    val openBuffersSnapshot = contents.toMap()
    LaunchedEffect(projectName, projectTextSnapshot, openBuffersSnapshot, projectFilesLoading) {
        if (projectFilesLoading) return@LaunchedEffect
        symbolIndexLoading = true
        val boundedSources = withContext(Dispatchers.Default) {
            boundProjectSources(projectTextSnapshot.sources, openBuffersSnapshot)
        }
        symbolIndexTruncated = projectTextSnapshot.truncated || boundedSources.truncated
        symbolIndexScheduler.schedule(boundedSources.sources)
    }
    LaunchedEffect(referenceSymbol, projectSymbols) {
        val symbol = referenceSymbol ?: return@LaunchedEffect
        referencesLoading = true
        val found = withContext(Dispatchers.Default) {
            LocalLanguageIntelligenceProvider.references(symbol, projectSymbols)
        }
        referenceResults = found.results
        referencesTruncated = found.truncated
        referencesLoading = false
    }
    val diagnosticsSnapshot = contents.toMap()
    LaunchedEffect(diagnosticsSnapshot, diagnosticsRefreshVersion) {
        diagnosticScheduler.schedule(diagnosticsSnapshot)
    }
    val editorDiagnostics = currentDiagnostics(diagnosticResult, contents.toMap())
    var activeFile by rememberSaveable { mutableStateOf(store.activeFile()) }
    var isDirty by rememberSaveable { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var leftExpanded by remember { mutableStateOf(store.savedPanel("left_expanded", true)) }
    var rightExpanded by remember { mutableStateOf(store.savedPanel("right_expanded", true)) }
    var bottomExpanded by remember { mutableStateOf(store.savedPanel("bottom_expanded", true)) }
    var leftWidth by rememberSaveable {
        mutableFloatStateOf(store.savedPanelWidth("left_width", 208f))
    }
    var rightWidth by rememberSaveable {
        mutableFloatStateOf(store.savedPanelWidth("right_width", 232f))
    }
    var bottomHeight by rememberSaveable {
        mutableFloatStateOf(store.savedPanelWidth("bottom_height", 142f))
    }
    var leftView by rememberSaveable {
        mutableStateOf(store.savedSelection("left_view", "Explorer"))
    }
    var rightView by rememberSaveable {
        mutableStateOf(store.savedSelection("right_view", "Preview"))
    }
    var bottomView by rememberSaveable {
        mutableStateOf(store.savedSelection("bottom_view", "Terminal"))
    }
    var searchText by rememberSaveable { mutableStateOf("") }
    var searchTruncated by remember { mutableStateOf(false) }
    var previewRevision by rememberSaveable { mutableIntStateOf(0) }
    var compactExplorerOpen by remember { mutableStateOf(false) }
    var compactToolsOpen by remember { mutableStateOf(false) }
    var compactBottomOpen by remember { mutableStateOf(false) }
    var newFileDialog by remember { mutableStateOf(false) }
    var newFileName by remember { mutableStateOf("") }
    var newFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var renameDialog by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var moveDialog by remember { mutableStateOf(false) }
    var deleteConfirmation by remember { mutableStateOf<String?>(null) }
    var importDialog by remember { mutableStateOf(false) }
    var importProjectName by remember { mutableStateOf("") }
    var pendingImportName by remember { mutableStateOf("") }
    var importedProjectToOpen by remember { mutableStateOf<String?>(null) }
    var newProjectDialog by remember { mutableStateOf(false) }
    var newProjectName by remember { mutableStateOf("") }
    var closeConfirmation by remember { mutableStateOf<String?>(null) }
    var capabilityMessage by remember { mutableStateOf<String?>(null) }
    var gitHubDialog by remember { mutableStateOf(false) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null && pendingImportName.isNotBlank()) {
            val name = pendingImportName
            scope.launch {
                try {
                    if (dirtyFiles.isNotEmpty()) {
                        throw IOException("Save or close unsaved files before importing and opening a project.")
                    }
                    withContext(Dispatchers.IO) {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: throw IOException("Could not open the selected project archive.")
                        input.use { store.importProject(name, it) }
                    }
                    pendingImportName = ""
                    projects.clear()
                    projects.addAll(withContext(Dispatchers.IO) { store.projectNames() })
                    importedProjectToOpen = name
                } catch (error: IOException) {
                    errorMessage = error.message ?: "Could not import the project."
                }
            }
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val output = context.contentResolver.openOutputStream(uri)
                            ?: throw IOException("Could not open the selected export destination.")
                        output.use { store.exportProject(it) }
                    }
                    errorMessage = null
                } catch (error: IOException) {
                    errorMessage = error.message ?: "Could not export the project."
                }
            }
        }
    }

    fun openFile(name: String) {
        if (contents.containsKey(name)) {
            if (name !in tabs) tabs.add(name)
            activeFile = name
            isDirty = name in dirtyFiles
            diagnosticsRefreshVersion++
            store.saveActiveFile(name)
            store.saveTabs(tabs.toList())
            return
        }
        scope.launch {
            try {
                val value = withContext(Dispatchers.IO) {
                    store.readRecovery(name) ?: store.readFile(name)
                }
                if (name !in tabs) tabs.add(name)
                contents[name] = value
                diagnosticsRefreshVersion++
                activeFile = name
                if (withContext(Dispatchers.IO) { store.readRecovery(name) } != null &&
                    name !in dirtyFiles
                ) dirtyFiles.add(name)
                isDirty = name in dirtyFiles
                store.saveActiveFile(name)
                store.saveTabs(tabs.toList())
                errorMessage = null
            } catch (error: IOException) {
                errorMessage = error.message ?: "Could not open the selected file."
            }
        }
    }

    fun updateIndexedDiskSource(name: String, source: String) {
        if (name !in projectTextSnapshot.sources) return
        if (source.length > MAX_PROJECT_INTELLIGENCE_FILE_BYTES) {
            projectTextSnapshot = projectTextSnapshot.copy(
                sources = projectTextSnapshot.sources - name,
                truncated = true,
            )
        } else {
            projectTextSnapshot = projectTextSnapshot.copy(
                sources = projectTextSnapshot.sources + (name to source),
            )
        }
    }

    fun navigateToSymbol(path: String, line: Int, column: Int, symbol: String) {
        pendingSymbolNavigation = SymbolReference(symbol, path, line, column, "")
        openFile(path)
    }

    fun requestSymbolRename(symbol: String) {
        errorMessage = null
        symbolRenameTarget = symbol
        symbolRenameValue = symbol
    }

    fun applySymbolRename(oldName: String): Boolean {
        if (projectTextSnapshot.truncated || projectSymbols.truncated || symbolIndexTruncated) {
            errorMessage = "Rename is unavailable because the project symbol index is incomplete."
            return false
        }
        val latestIndex = ProjectSymbolIndex.build(projectSymbols.sources + contents.toMap())
        val renamed = renameSymbolSources(oldName, symbolRenameValue.trim(), latestIndex)
        if (renamed.error != null) {
            errorMessage = renamed.error
            return false
        }
        if (renamed.occurrences == 0) {
            errorMessage = "No occurrences of \"$oldName\" were found to rename."
            return false
        }
        renamed.sources.forEach { (path, source) ->
            if (source != latestIndex.sources[path]) {
                contents[path] = source
                if (path !in dirtyFiles) dirtyFiles.add(path)
                updateIndexedDiskSource(path, source)
            }
        }
        isDirty = activeFile?.let { it in dirtyFiles } == true
        diagnosticsRefreshVersion++
        symbolRenameTarget = null
        errorMessage = "Renamed ${renamed.occurrences} occurrences. Changes are being saved automatically."
        return true
    }

    fun goToDefinition(symbol: String) {
        if (symbolIndexError != null) {
            errorMessage = symbolIndexError
            return
        }
        val definition = definitionTarget(symbol, projectSymbols, currentFile = activeFile)
        if (definition == null) {
            errorMessage = "No definition found for \"$symbol\" in indexed project files."
        } else {
            errorMessage = null
            navigateToSymbol(definition.file, definition.line, definition.column, symbol)
        }
    }

    fun findReferences(symbol: String) {
        referenceSymbol = symbol
        referenceResults = emptyList()
        referencesTruncated = false
        referencesLoading = true
        bottomView = "References"
        bottomExpanded = true
        store.saveSelection("bottom_view", bottomView)
        store.savePanel("bottom_expanded", true)
    }

    fun applyAiResponse(contentsForFile: String) {
        val name = activeFile ?: return
        contents[name] = contentsForFile
        if (name !in dirtyFiles) dirtyFiles.add(name)
        isDirty = true
        errorMessage = null
    }

    fun requestNewFile() {
        if (isLoading) {
            errorMessage = "Wait for the project to finish opening before creating a file."
        } else {
            errorMessage = null
            newFileDialog = true
        }
    }

    fun requestNewProject() {
        if (isLoading) {
            errorMessage = "Wait for the project to finish opening before creating a project."
        } else {
            errorMessage = null
            newProjectDialog = true
        }
    }

    fun requestProjectImport() {
        if (isLoading || dirtyFiles.isNotEmpty()) {
            errorMessage = "Save edited files and wait for the project to finish opening before importing."
        } else {
            errorMessage = null
            importProjectName = ""
            importDialog = true
        }
    }

    fun requestProjectExport() {
        if (isLoading || dirtyFiles.isNotEmpty()) {
            errorMessage = "Save edited files and wait for the project to finish opening before exporting."
        } else {
            errorMessage = null
            exportLauncher.launch("$projectName.zip")
        }
    }

    fun openProjectPreview(compact: Boolean) {
        if (previewEntryPoint(files, activeFile) == null) {
            capabilityMessage = "No HTML file is available to preview. Create an HTML file first."
            return
        }
        rightView = "Preview"
        store.saveSelection("right_view", rightView)
        previewRevision++
        bottomView = "Terminal"
        store.saveSelection("bottom_view", bottomView)
        if (compact) compactToolsOpen = true else {
            rightExpanded = true
            store.savePanel("right_expanded", true)
        }
        bottomExpanded = true
        store.savePanel("bottom_expanded", true)
    }

    fun runProjectPreview(compact: Boolean) {
        if (dirtyFiles.isEmpty()) {
            openProjectPreview(compact)
            return
        }
        val pendingContents = mutableMapOf<String, String>()
        for (name in dirtyFiles.toList()) {
            val value = contents[name]
            if (value == null) {
                errorMessage = "The editor buffer for $name is unavailable."
                return
            }
            pendingContents[name] = value
        }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    storageMutex.withLock {
                        pendingContents.forEach { (name, value) ->
                            store.saveFile(name, value)
                            store.clearRecovery(name)
                        }
                    }
                }
                pendingContents.forEach { (name, value) ->
                    updateIndexedDiskSource(name, value)
                    if (contents[name] == value) dirtyFiles.remove(name)
                }
                isDirty = activeFile?.let { it in dirtyFiles } == true
                openProjectPreview(compact)
            } catch (error: IOException) {
                errorMessage = error.message ?: "Could not save project files before preview."
            }
        }
    }

    fun saveFile(name: String, onSaved: (() -> Unit)? = null) {
        val value = contents[name]
        if (value == null) {
            errorMessage = "The editor buffer for $name is unavailable."
            return
        }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    storageMutex.withLock {
                        store.saveFile(name, value)
                        store.clearRecovery(name)
                    }
                }
                updateIndexedDiskSource(name, value)
                if (contents[name] == value) {
                    dirtyFiles.remove(name)
                }
                isDirty = activeFile?.let { it in dirtyFiles } == true
                errorMessage = null
                diagnosticsRefreshVersion++
                onSaved?.invoke()
            } catch (error: IOException) {
                errorMessage = error.message ?: "Could not save the selected file."
            }
        }
    }

    fun saveActiveFile() {
        activeFile?.let { saveFile(it) }
    }

    suspend fun refreshProjectTree() {
        files.clear()
        files.addAll(withContext(Dispatchers.IO) { store.listFiles() })
        directories.clear()
        directories.addAll(withContext(Dispatchers.IO) { store.listDirectories() })
        projects.clear()
        projects.addAll(withContext(Dispatchers.IO) { store.projectNames() })
    }

    fun closeFile(name: String, discardChanges: Boolean = false) {
        if (name in dirtyFiles && !discardChanges) {
            closeConfirmation = name
            return
        }
        tabs.remove(name)
        contents.remove(name)
        dirtyFiles.remove(name)
        if (discardChanges) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { store.clearRecovery(name) }
                } catch (error: IOException) {
                    errorMessage = error.message ?: "Could not remove the discarded recovery copy."
                }
            }
        }
        if (activeFile == name) {
            activeFile = tabs.lastOrNull()
            isDirty = activeFile?.let { it in dirtyFiles } == true
            store.saveActiveFile(activeFile)
            activeFile?.let(::openFile)
        }
        store.saveTabs(tabs.toList())
    }

    fun loadProject(name: String, create: Boolean = false, onLoaded: (() -> Unit)? = null) {
        if (isLoading) {
            errorMessage = "Wait for the current project to finish opening first."
            return
        }
        if (dirtyFiles.isNotEmpty()) {
            errorMessage = "Save or close unsaved files before switching projects."
            return
        }
        isLoading = true
        scope.launch {
            try {
                val snapshot = withContext(Dispatchers.IO) {
                    if (create) store.createProject(name) else store.openProject(name)
                    store.initialize()
                    store.readWorkspaceSnapshot()
                }
                projectName = snapshot.projectName
                executionOutput.clear()
                projects.clear()
                projects.addAll(snapshot.projectNames)
                files.clear()
                files.addAll(snapshot.files)
                directories.clear()
                directories.addAll(withContext(Dispatchers.IO) { store.listDirectories() })
                contents.clear()
                dirtyFiles.clear()
                tabs.clear()
                tabs.addAll(snapshot.openTabs)
                activeFile = snapshot.activeFile
                snapshot.activeFile?.let { activeName ->
                    val recovery = withContext(Dispatchers.IO) { store.readRecovery(activeName) }
                    contents[activeName] = recovery ?: snapshot.activeContents.orEmpty()
                    if (recovery != null) dirtyFiles.add(activeName)
                }
                isDirty = activeFile?.let { it in dirtyFiles } == true
                errorMessage = null
                isLoading = false
                onLoaded?.invoke()
            } catch (error: IOException) {
                val rollbackError =
                    try {
                        withContext(Dispatchers.IO) { store.openProject(projectName) }
                        null
                    } catch (rollback: IOException) {
                        rollback
                    }
                val message = error.message ?: "Could not open the project."
                errorMessage =
                    rollbackError?.let {
                        "$message The previous project could not be restored: ${it.message ?: "storage error"}"
                    } ?: message
                isLoading = false
            }
        }
    }

    LaunchedEffect(store, projectRefreshKey) {
        isLoading = true
        try {
            withContext(Dispatchers.IO) { store.initialize() }
            val snapshot = withContext(Dispatchers.IO) { store.readWorkspaceSnapshot() }
            projectName = snapshot.projectName
            contents.clear()
            dirtyFiles.clear()
            executionOutput.clear()
            files.clear()
            files.addAll(snapshot.files)
            directories.clear()
            directories.addAll(withContext(Dispatchers.IO) { store.listDirectories() })
            projects.clear()
            projects.addAll(snapshot.projectNames)
            tabs.clear()
            tabs.addAll(snapshot.openTabs)
            activeFile = snapshot.activeFile
            snapshot.activeFile?.let { activeName ->
                val recovery = withContext(Dispatchers.IO) { store.readRecovery(activeName) }
                contents[activeName] = recovery ?: snapshot.activeContents.orEmpty()
                if (recovery != null) dirtyFiles.add(activeName)
            }
            isLoading = false
        } catch (error: IOException) {
            errorMessage = error.message ?: "Could not open the local project."
            isLoading = false
        }
    }

    LaunchedEffect(dirtyFiles.toList(), onUnsavedStateChanged) {
        onUnsavedStateChanged(dirtyFiles.isNotEmpty())
    }

    LaunchedEffect(importedProjectToOpen) {
        importedProjectToOpen?.let { name ->
            importedProjectToOpen = null
            loadProject(name)
        }
    }

    LaunchedEffect(searchText, projectName, isLoading) {
        if (isLoading || searchText.isBlank()) {
            searchResults.clear()
            searchTruncated = false
        } else {
            delay(250)
            try {
                val snapshot = withContext(Dispatchers.IO) { store.searchFiles(searchText) }
                searchResults.clear()
                searchResults.addAll(snapshot.results)
                searchTruncated = snapshot.truncated
            } catch (error: IOException) {
                errorMessage = error.message ?: "Could not search project files."
            }
        }
    }

    LaunchedEffect(contents.toMap(), dirtyFiles.toList(), projectName, isLoading) {
        if (!isLoading && dirtyFiles.isNotEmpty()) {
            delay(600)
            for (name in dirtyFiles.toList()) {
                val value = contents[name] ?: continue
                try {
                    withContext(Dispatchers.IO) {
                        storageMutex.withLock { store.saveRecovery(name, value) }
                    }
                } catch (error: IOException) {
                    errorMessage = error.message ?: "Could not preserve the recovery copy for $name."
                }
            }
        }
    }

    LaunchedEffect(contents.toMap(), dirtyFiles.toList(), projectName, isLoading) {
        if (!isLoading && dirtyFiles.isNotEmpty()) {
            delay(1800)
            for (name in dirtyFiles.toList()) {
                val value = contents[name] ?: continue
                try {
                    withContext(Dispatchers.IO) {
                        storageMutex.withLock {
                            store.saveFile(name, value)
                            store.clearRecovery(name)
                        }
                    }
                    updateIndexedDiskSource(name, value)
                    if (contents[name] == value) dirtyFiles.remove(name)
                } catch (error: IOException) {
                    errorMessage = error.message ?: "Could not auto-save $name."
                }
            }
            isDirty = activeFile?.let { it in dirtyFiles } == true
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        val showExplorer = leftExpanded && maxWidth >= 710.dp
        val showRight = rightExpanded && maxWidth >= 900.dp
        val compact = maxWidth < 900.dp
        val narrow = maxWidth < 710.dp
        val short = maxHeight < 420.dp
        val effectiveLeftWidth =
            leftWidth.coerceAtMost(
                (maxWidth - 56.dp - 300.dp - if (showRight) rightWidth.dp else 0.dp).value
                    .coerceAtLeast(150f),
            )

        Column(Modifier.fillMaxSize()) {
            WorkspaceTopBar(
                projectName = projectName,
                activeFile = activeFile,
                isDirty = isDirty,
                compact = compact,
                leftExpanded = leftExpanded,
                rightExpanded = rightExpanded,
                bottomExpanded = bottomExpanded && !short,
                onSave = { saveActiveFile() },
                onRun = { runProjectPreview(compact) },
                onGitHub = {
                    if (gitHubIntegration == null) {
                        capabilityMessage = "GitHub is unavailable in this workspace."
                    } else {
                        gitHubDialog = true
                    }
                },
                onSettings = onOpenSettings,
                onExtensions = onOpenExtensions,
                onNavigateRoute = onNavigateRoute,
                onToggleLeft = {
                    if (narrow) {
                        compactExplorerOpen = true
                    } else {
                        leftExpanded = !leftExpanded
                        store.savePanel("left_expanded", leftExpanded)
                    }
                },
                onToggleRight = {
                    if (compact) {
                        compactToolsOpen = true
                    } else {
                        rightExpanded = !rightExpanded
                        store.savePanel("right_expanded", rightExpanded)
                    }
                },
                onToggleBottom = {
                    if (short) {
                        compactBottomOpen = true
                    } else {
                        bottomExpanded = !bottomExpanded
                        store.savePanel("bottom_expanded", bottomExpanded)
                    }
                },
            )

            Row(Modifier.weight(1f).fillMaxWidth()) {
                WorkspaceRail(
                    selected = leftView,
                    onSelect = { view ->
                        if (narrow) {
                            leftView = view
                            store.saveSelection("left_view", view)
                            compactExplorerOpen = true
                        } else if (view == leftView && leftExpanded) {
                            leftExpanded = false
                            store.savePanel("left_expanded", false)
                        } else {
                            leftView = view
                            store.saveSelection("left_view", view)
                            leftExpanded = true
                            store.savePanel("left_expanded", true)
                        }
                    },
                )

                if (showExplorer) {
                    Surface(
                        modifier = Modifier.width(effectiveLeftWidth.dp).fillMaxHeight(),
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        LeftToolPanel(
                            selected = leftView,
                            files = files,
                            directories = directories,
                            searchResults = searchResults,
                            searchTruncated = searchTruncated,
                            projects = projects,
                            projectName = projectName,
                            activeFile = activeFile,
                            searchText = searchText,
                            onSearchTextChange = { searchText = it },
                            onOpenFile = ::openFile,
                            onNewFile = ::requestNewFile,
                            onNewFolder = { newFolderName = ""; newFolderDialog = true },
                            onImportProject = ::requestProjectImport,
                            onExportProject = ::requestProjectExport,
                            onRename = { path ->
                                moveDialog = false
                                renameValue = path.substringAfterLast('/')
                                renameDialog = path
                            },
                            onMove = { path ->
                                moveDialog = true
                                renameValue = path
                                renameDialog = path
                            },
                            onDelete = { deleteConfirmation = it },
                            onNewProject = ::requestNewProject,
                            onOpenProject = { loadProject(it) { compactExplorerOpen = false } },
                            onCapability = { capabilityMessage = it },
                        )
                    }
                    DragHandle(
                        modifier = Modifier.fillMaxHeight(),
                        onDrag = { amount ->
                            val maxPanelWidth =
                                (this@BoxWithConstraints.maxWidth - 56.dp - 300.dp - if (showRight) rightWidth.dp else 0.dp)
                                    .value.coerceAtLeast(150f).coerceAtMost(300f)
                            leftWidth = (leftWidth + amount).coerceIn(150f, maxPanelWidth)
                            store.savePanelWidth("left_width", leftWidth)
                        },
                    )
                }

                Column(Modifier.weight(1f).fillMaxHeight()) {
                    if (activeFile != null) {
                        EditorTabs(
                            tabs = tabs,
                            activeFile = activeFile,
                            isDirty = isDirty,
                            onSelect = ::openFile,
                            onClose = { closeFile(it) },
                        )
                        BreadcrumbBar(projectName, activeFile)
                    }

                    when {
                        isLoading -> MessageState("Opening Starter Project…")
                        activeFile != null -> {
                            key(activeFile) {
                                EditorSurface(
                                    fileName = activeFile.orEmpty(),
                                    value = contents[activeFile.orEmpty()].orEmpty(),
                                    onValueChange = { value ->
                                        val fileName = activeFile.orEmpty()
                                        contents[fileName] = value
                                        if (fileName !in dirtyFiles) dirtyFiles.add(fileName)
                                        isDirty = true
                                    },
                                    onSave = { saveActiveFile() },
                                    onNewFile = ::requestNewFile,
                                    onClose = { closeFile(activeFile.orEmpty()) },
                                    jumpToDiagnostic = pendingDiagnosticNavigation
                                        ?.takeIf { it.file == activeFile },
                                    diagnostics = editorDiagnostics.filter { it.file == activeFile },
                                    allDiagnostics = editorDiagnostics,
                                    symbolIndexRef = projectSymbolsRef,
                                    onJumpHandled = { pendingDiagnosticNavigation = null },
                                    onNavigateToDiagnostic = { finding ->
                                        pendingDiagnosticNavigation = finding
                                        if (finding.file != activeFile) openFile(finding.file)
                                    },
                                    pendingQuickFix = pendingDiagnosticQuickFix
                                        ?.takeIf { it.file == activeFile },
                                    onQuickFixHandled = { applied ->
                                        pendingDiagnosticQuickFix = null
                                        errorMessage = if (applied) null
                                        else "This quick fix no longer matches the current line."
                                    },
                                    onRequestQuickFix = { pendingDiagnosticQuickFix = it },
                                    onGoToDefinition = ::goToDefinition,
                                    onFindReferences = ::findReferences,
                                    onRenameSymbol = ::requestSymbolRename,
                                    isSymbolIndexLoading = symbolIndexLoading,
                                    pendingSymbolNavigation = pendingSymbolNavigation
                                        ?.takeIf { it.file == activeFile },
                                    onSymbolNavigationHandled = {
                                        pendingSymbolNavigation = null
                                    },
                                )
                            }
                        }
                        errorMessage != null -> MessageState(errorMessage.orEmpty())
                        else -> MessageState("No file is open. Choose a file or create one.")
                    }
                    errorMessage?.let { InlineError(it) }
                }

                if (showRight) {
                    DragHandle(
                        modifier = Modifier.fillMaxHeight(),
                        onDrag = { amount ->
                            val maxPanelWidth =
                                (this@BoxWithConstraints.maxWidth - 56.dp - 300.dp - effectiveLeftWidth.dp)
                                    .value.coerceAtLeast(180f).coerceAtMost(340f)
                            rightWidth = (rightWidth - amount).coerceIn(180f, maxPanelWidth)
                            store.savePanelWidth("right_width", rightWidth)
                        },
                    )
                    Surface(
                        modifier = Modifier.width(rightWidth.dp).fillMaxHeight(),
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        RightToolPanel(
                            selected = rightView,
                            onSelect = {
                                rightView = it
                                store.saveSelection("right_view", it)
                            },
                            fileName = activeFile,
                            fileContents = activeFile?.let { contents[it] }.orEmpty(),
                            projectName = projectName,
                            store = store,
                            previewEntryPoint = previewEntryPoint(files, activeFile),
                            previewRevision = previewRevision,
                            onPreviewOutput = { output ->
                                if (executionOutput.size >= MAX_EXECUTION_OUTPUT_LINES) {
                                    executionOutput.removeAt(0)
                                }
                                executionOutput.add(output)
                            },
                            onReloadPreview = { previewRevision++ },
                            aiAssistantService = aiAssistantService,
                            onApplyAiEdit = ::applyAiResponse,
                        )
                    }
                }
            }

            if (compactExplorerOpen) {
                Dialog(onDismissRequest = { compactExplorerOpen = false }) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().height(360.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        LeftToolPanel(
                            selected = leftView,
                            files = files,
                            directories = directories,
                            searchResults = searchResults,
                            searchTruncated = searchTruncated,
                            projects = projects,
                            projectName = projectName,
                            activeFile = activeFile,
                            searchText = searchText,
                            onSearchTextChange = { searchText = it },
                            onOpenFile = {
                                openFile(it)
                                compactExplorerOpen = false
                            },
                            onNewFile = {
                                compactExplorerOpen = false
                                requestNewFile()
                            },
                            onNewFolder = {
                                compactExplorerOpen = false
                                newFolderName = ""
                                newFolderDialog = true
                            },
                            onImportProject = {
                                compactExplorerOpen = false
                                requestProjectImport()
                            },
                            onExportProject = ::requestProjectExport,
                            onRename = { path ->
                                moveDialog = false
                                renameValue = path.substringAfterLast('/')
                                renameDialog = path
                            },
                            onMove = { path ->
                                moveDialog = true
                                renameValue = path
                                renameDialog = path
                            },
                            onDelete = { deleteConfirmation = it },
                            onNewProject = {
                                compactExplorerOpen = false
                                requestNewProject()
                            },
                            onOpenProject = { loadProject(it) },
                            onCapability = { capabilityMessage = it },
                        )
                    }
                }
            }

            if (compactToolsOpen) {
                Dialog(onDismissRequest = { compactToolsOpen = false }) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().height(280.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                    ) {
                        RightToolPanel(
                            selected = rightView,
                            onSelect = {
                                rightView = it
                                store.saveSelection("right_view", it)
                            },
                            fileName = activeFile,
                            fileContents = activeFile?.let { contents[it] }.orEmpty(),
                            projectName = projectName,
                            store = store,
                            previewEntryPoint = previewEntryPoint(files, activeFile),
                            previewRevision = previewRevision,
                            onPreviewOutput = { output ->
                                if (executionOutput.size >= MAX_EXECUTION_OUTPUT_LINES) {
                                    executionOutput.removeAt(0)
                                }
                                executionOutput.add(output)
                            },
                            onReloadPreview = { previewRevision++ },
                            aiAssistantService = aiAssistantService,
                            onApplyAiEdit = ::applyAiResponse,
                        )
                    }
                }
            }

            if (gitHubDialog && gitHubIntegration != null) {
                GitHubWorkspaceDialog(
                    integration = gitHubIntegration,
                    canSwitchProject = !isLoading && dirtyFiles.isEmpty(),
                    onProjectCloned = { name ->
                        gitHubDialog = false
                        loadProject(name)
                    },
                    onOpenConflictFile = { path ->
                        gitHubDialog = false
                        openFile(path)
                    },
                    onDismiss = { gitHubDialog = false },
                )
            }

            if (bottomExpanded && !short) {
                DragHandle(
                    modifier = Modifier.fillMaxWidth().height(8.dp),
                    vertical = true,
                    onDrag = { amount ->
                        bottomHeight = (bottomHeight - amount).coerceIn(92f, 250f)
                        store.savePanelWidth("bottom_height", bottomHeight)
                    },
                )
                BottomPanel(
                    height = bottomHeight.dp,
                    selected = bottomView,
                    executionOutput = executionOutput,
                    onSelect = {
                        bottomView = it
                        store.saveSelection("bottom_view", it)
                    },
                    onHide = {
                        bottomExpanded = false
                        store.savePanel("bottom_expanded", false)
                    },
                    onClearOutput = { executionOutput.clear() },
                    diagnostics = editorDiagnostics,
                    onDiagnosticClick = { finding ->
                        if (finding.file.isNotBlank()) {
                            pendingDiagnosticNavigation = finding
                            openFile(finding.file)
                            bottomView = "Problems"
                            bottomExpanded = true
                            store.saveSelection("bottom_view", bottomView)
                            store.savePanel("bottom_expanded", true)
                        }
                    },
                    onApplyQuickFix = { diagnostic ->
                        pendingDiagnosticQuickFix = diagnostic
                        if (diagnostic.file != activeFile) {
                            pendingDiagnosticNavigation = diagnostic
                            openFile(diagnostic.file)
                        }
                    },
                    references = referenceResults,
                    referenceSymbol = referenceSymbol,
                    referencesLoading = referencesLoading,
                    referencesTruncated = referencesTruncated,
                    symbolIndexLoading = symbolIndexLoading,
                    symbolIndexError = symbolIndexError,
                    symbolIndexTruncated = symbolIndexTruncated,
                    onReferenceClick = { reference ->
                        navigateToSymbol(reference.file, reference.line, reference.column, reference.name)
                    },
                )
            }
        }
    }

    if (compactBottomOpen) {
        Dialog(onDismissRequest = { compactBottomOpen = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth().height(260.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface,
            ) {
                BottomPanel(
                    height = 260.dp,
                    selected = bottomView,
                    executionOutput = executionOutput,
                    onSelect = {
                        bottomView = it
                        store.saveSelection("bottom_view", it)
                    },
                    onHide = { compactBottomOpen = false },
                    onClearOutput = { executionOutput.clear() },
                    diagnostics = editorDiagnostics,
                    onDiagnosticClick = { finding ->
                        if (finding.file.isNotBlank()) {
                            pendingDiagnosticNavigation = finding
                            openFile(finding.file)
                            bottomView = "Problems"
                            bottomExpanded = true
                            store.saveSelection("bottom_view", bottomView)
                            store.savePanel("bottom_expanded", true)
                        }
                    },
                    onApplyQuickFix = { diagnostic ->
                        pendingDiagnosticQuickFix = diagnostic
                        if (diagnostic.file != activeFile) {
                            pendingDiagnosticNavigation = diagnostic
                            openFile(diagnostic.file)
                        }
                    },
                    references = referenceResults,
                    referenceSymbol = referenceSymbol,
                    referencesLoading = referencesLoading,
                    referencesTruncated = referencesTruncated,
                    symbolIndexLoading = symbolIndexLoading,
                    symbolIndexError = symbolIndexError,
                    symbolIndexTruncated = symbolIndexTruncated,
                    onReferenceClick = { reference ->
                        navigateToSymbol(reference.file, reference.line, reference.column, reference.name)
                    },
                )
            }
        }
    }

    if (newFileDialog) {
        AlertDialog(
            onDismissRequest = { newFileDialog = false },
            title = { Text("Create project file") },
            text = {
                Column {
                    OutlinedTextField(
                        value = newFileName,
                        onValueChange = { newFileName = it },
                        label = { Text("File name or path") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions.Default,
                    )
                    errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val fileName = newFileName.trim()
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { store.createFile(fileName) }
                                refreshProjectTree()
                                newFileName = ""
                                newFileDialog = false
                                openFile(fileName)
                            } catch (error: IOException) {
                                errorMessage = error.message ?: "Could not create the file."
                            }
                        }
                    },
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { newFileDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (newFolderDialog) {
        AlertDialog(
            onDismissRequest = { newFolderDialog = false },
            title = { Text("Create project folder") },
            text = {
                Column {
                    OutlinedTextField(
                        value = newFolderName,
                        onValueChange = { newFolderName = it },
                        label = { Text("Folder path") },
                        singleLine = true,
                    )
                    errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { store.createFolder(newFolderName.trim()) }
                                refreshProjectTree()
                                newFolderDialog = false
                                errorMessage = null
                            } catch (error: IOException) {
                                errorMessage = error.message ?: "Could not create the folder."
                            }
                        }
                    },
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { newFolderDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (importDialog) {
        AlertDialog(
            onDismissRequest = { importDialog = false },
            title = { Text("Import project archive") },
            text = {
                Column {
                    OutlinedTextField(
                        value = importProjectName,
                        onValueChange = { importProjectName = it },
                        label = { Text("New project name") },
                        singleLine = true,
                    )
                    Text(
                        "Select a ZIP archive. Imports are size-limited and extracted into app-private storage.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val name = importProjectName.trim()
                        if (name.isBlank()) {
                            errorMessage = "Enter a project name before importing."
                        } else {
                            pendingImportName = name
                            importDialog = false
                            importLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                        }
                    },
                ) { Text("Choose archive") }
            },
            dismissButton = {
                TextButton(onClick = { importDialog = false }) { Text("Cancel") }
            },
        )
    }

    symbolRenameTarget?.let { symbol ->
        AlertDialog(
            onDismissRequest = { symbolRenameTarget = null },
            title = { Text("Rename symbol") },
            text = {
                Column {
                    Text(
                        "Renames whole-word text matches in the complete indexed project. Comments and strings may also match.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = symbolRenameValue,
                        onValueChange = { symbolRenameValue = it },
                        label = { Text("New name") },
                        singleLine = true,
                    )
                    if (projectTextSnapshot.truncated || projectSymbols.truncated || symbolIndexTruncated) {
                        Text(
                            "The project index is incomplete; rename cannot run safely.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !projectTextSnapshot.truncated &&
                        !projectSymbols.truncated && !symbolIndexTruncated,
                    onClick = {
                        if (applySymbolRename(symbol)) symbolRenameTarget = null
                    },
                ) { Text("Rename all") }
            },
            dismissButton = {
                TextButton(onClick = { symbolRenameTarget = null }) { Text("Cancel") }
            },
        )
    }

    renameDialog?.let { oldPath ->
        AlertDialog(
            onDismissRequest = { renameDialog = null; moveDialog = false },
            title = { Text(if (moveDialog) "Move project item" else "Rename project item") },
            text = {
                Column {
                    Text(oldPath, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(
                        value = renameValue,
                        onValueChange = { renameValue = it },
                        label = { Text(if (moveDialog) "Destination path" else "New name") },
                        singleLine = true,
                    )
                    errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val oldPrefix = "$oldPath/"
                        val parent = oldPath.substringBeforeLast('/', "").let {
                            if (it.isEmpty()) "" else "$it/"
                        }
                        val newPath =
                            if (moveDialog) renameValue.trim()
                            else parent + renameValue.trim()
                        if (dirtyFiles.any { it == oldPath || it.startsWith(oldPrefix) }) {
                            errorMessage = "Save edited files in this item before renaming it."
                        } else {
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) { store.movePath(oldPath, newPath) }
                                    val renamedTabs = tabs.map { path ->
                                        if (path == oldPath) newPath
                                        else if (path.startsWith(oldPrefix)) newPath + path.removePrefix(oldPath)
                                        else path
                                    }
                                    val renamedContents = contents.toMap().mapKeys { (path, _) ->
                                        if (path == oldPath) newPath
                                        else if (path.startsWith(oldPrefix)) newPath + path.removePrefix(oldPath)
                                        else path
                                    }
                                    contents.clear()
                                    contents.putAll(renamedContents)
                                    tabs.clear()
                                    tabs.addAll(renamedTabs)
                                    activeFile = activeFile?.let { path ->
                                        when {
                                            path == oldPath -> newPath
                                            path.startsWith(oldPrefix) -> newPath + path.removePrefix(oldPath)
                                            else -> path
                                        }
                                    }
                                    store.saveTabs(tabs.toList())
                                    store.saveActiveFile(activeFile)
                                    refreshProjectTree()
                                    renameDialog = null
                                    moveDialog = false
                                    errorMessage = null
                                } catch (error: IOException) {
                                    errorMessage = error.message ?: "Could not rename the item."
                                }
                            }
                        }
                    },
                ) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameDialog = null; moveDialog = false }) { Text("Cancel") }
            },
        )
    }

    deleteConfirmation?.let { path ->
        AlertDialog(
            onDismissRequest = { deleteConfirmation = null },
            title = { Text("Delete project item?") },
            text = {
                Text(
                    "Permanently delete $path${if (path in directories) " and all of its contents" else ""}? This cannot be undone.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val prefix = "$path/"
                        val affectedFiles = files.filter { it == path || it.startsWith(prefix) }
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) {
                                    storageMutex.withLock {
                                        affectedFiles.forEach(store::clearRecovery)
                                        store.deletePath(path)
                                    }
                                }
                                val removedTabs = tabs.filter { it == path || it.startsWith(prefix) }
                                tabs.removeAll(removedTabs.toSet())
                                removedTabs.forEach {
                                    contents.remove(it)
                                    dirtyFiles.remove(it)
                                }
                                if (activeFile?.let { it in removedTabs } == true) {
                                    activeFile = tabs.lastOrNull()
                                    store.saveActiveFile(activeFile)
                                    activeFile?.let(::openFile)
                                }
                                store.saveTabs(tabs.toList())
                                refreshProjectTree()
                                deleteConfirmation = null
                                isDirty = activeFile?.let { it in dirtyFiles } == true
                                errorMessage = null
                            } catch (error: IOException) {
                                errorMessage = error.message ?: "Could not delete the item."
                            }
                        }
                    },
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmation = null }) { Text("Cancel") }
            },
        )
    }

    if (newProjectDialog) {
        AlertDialog(
            onDismissRequest = { newProjectDialog = false },
            title = { Text("Create project") },
            text = {
                Column {
                    OutlinedTextField(
                        value = newProjectName,
                        onValueChange = { newProjectName = it },
                        label = { Text("Project name") },
                        singleLine = true,
                    )
                    errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        loadProject(newProjectName.trim(), create = true) {
                            newProjectName = ""
                            newProjectDialog = false
                        }
                    },
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { newProjectDialog = false }) { Text("Cancel") }
            },
        )
    }

    closeConfirmation?.let { name ->
        AlertDialog(
            onDismissRequest = { closeConfirmation = null },
            title = { Text("Unsaved changes") },
            text = { Text("Save changes to $name before closing the tab?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        saveFile(name) {
                            closeConfirmation = null
                            closeFile(name, discardChanges = true)
                        }
                    },
                ) { Text("Save and close") }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            closeConfirmation = null
                            closeFile(name, discardChanges = true)
                        },
                    ) { Text("Discard") }
                    TextButton(onClick = { closeConfirmation = null }) { Text("Cancel") }
                }
            },
        )
    }

    capabilityMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { capabilityMessage = null },
            title = { Text("Not available") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { capabilityMessage = null }) { Text("OK") }
            },
        )
    }
}

@Composable
private fun WorkspaceTopBar(
    projectName: String,
    activeFile: String?,
    isDirty: Boolean,
    compact: Boolean,
    leftExpanded: Boolean,
    rightExpanded: Boolean,
    bottomExpanded: Boolean,
    onSave: () -> Unit,
    onRun: () -> Unit,
    onGitHub: () -> Unit,
    onSettings: () -> Unit,
    onExtensions: () -> Unit,
    onNavigateRoute: (String) -> Unit,
    onToggleLeft: () -> Unit,
    onToggleRight: () -> Unit,
    onToggleBottom: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            modifier = Modifier.fillMaxWidth().height(54.dp).padding(horizontal = 8.dp)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            StudioNavigationMenu("home", onNavigateRoute)
            TextButton(
                onClick = onToggleLeft,
                modifier = Modifier.semantics { contentDescription = "Open file tools" },
            ) {
                Text(if (compact) "Files" else if (leftExpanded) "‹" else "☰")
            }
            Text(
                text = if (compact) "M-B Studio" else "M-B CodeSpace Studio",
                modifier = Modifier.semantics { contentDescription = "M-B CodeSpace Studio" },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                text = " / ${formatProjectName(projectName)}",
                modifier = Modifier.width(if (compact) 78.dp else 150.dp)
                    .semantics { contentDescription = "Current project $projectName" },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = if (compact) "●" else if (activeFile == null) "No file" else if (isDirty) "Unsaved" else "Saved",
                modifier = Modifier.semantics {
                    contentDescription =
                        if (activeFile == null) "No file open" else if (isDirty) "Unsaved changes" else "Saved"
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (isDirty) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            TextButton(onClick = onSave, enabled = activeFile != null && isDirty) {
                Text("Save")
            }
            Button(
                onClick = onRun,
                modifier = Modifier.defaultMinSize(minHeight = 42.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
            ) { Text("▶ Run") }
            TextButton(onClick = onGitHub) { Text(if (compact) "Git" else "GitHub") }
            TextButton(
                onClick = onExtensions,
                modifier = Modifier.semantics { contentDescription = "Open extensions" },
            ) { Text(if (compact) "Ext" else "Extensions") }
            TextButton(onClick = onToggleRight) { Text(if (compact) "Tools" else if (rightExpanded) "Panels" else "Preview") }
            TextButton(
                onClick = onToggleBottom,
                modifier = Modifier.semantics { contentDescription = "Open terminal and output" },
            ) { Text(if (compact) "Term" else if (bottomExpanded) "Terminal" else "Output") }
            TextButton(
                onClick = onSettings,
                modifier = Modifier.semantics { contentDescription = "Workspace settings" },
            ) { Text(if (compact) "⚙" else "Settings") }
        }
    }
}

@Composable
private fun WorkspaceRail(
    selected: String,
    onSelect: (String) -> Unit,
) {
    Surface(
        modifier = Modifier.width(52.dp).fillMaxHeight(),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            listOf("Explorer", "Search", "Source", "Extensions", "Projects").forEach { label ->
                val active = label == selected
                Text(
                    text = when (label) {
                        "Explorer" -> "EX"
                        "Search" -> "⌕"
                        "Source" -> "Git"
                        "Extensions" -> "EXT"
                        else -> "PRJ"
                    },
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (active) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                        .clickable(onClickLabel = "$label panel", onClick = { onSelect(label) })
                        .semantics { contentDescription = "$label panel" }
                        .padding(4.dp),
                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun LeftToolPanel(
    selected: String,
    files: List<String>,
    directories: List<String>,
    searchResults: List<ProjectSearchResult>,
    searchTruncated: Boolean,
    projects: List<String>,
    projectName: String,
    activeFile: String?,
    searchText: String,
    onSearchTextChange: (String) -> Unit,
    onOpenFile: (String) -> Unit,
    onNewFile: () -> Unit,
    onNewFolder: () -> Unit,
    onImportProject: () -> Unit,
    onExportProject: () -> Unit,
    onRename: (String) -> Unit,
    onMove: (String) -> Unit,
    onDelete: (String) -> Unit,
    onNewProject: () -> Unit,
    onOpenProject: (String) -> Unit,
    onCapability: (String) -> Unit,
) {
    var collapsedDirectories by remember(projectName) { mutableStateOf(emptySet<String>()) }
    val visibleDirectories = directories.filter { path ->
        path.split('/').dropLast(1).indices.none { index ->
            path.split('/').take(index + 1).joinToString("/") in collapsedDirectories
        }
    }
    val visibleFiles = files.filter { path ->
        path.split('/').dropLast(1).indices.none { index ->
            path.split('/').take(index + 1).joinToString("/") in collapsedDirectories
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(selected.uppercase(), style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            if (selected == "Explorer") {
                TextButton(onClick = onNewFile) { Text("+ File") }
            } else if (selected == "Projects") {
                TextButton(onClick = onNewProject) { Text("+ Project") }
            }
        }
        when (selected) {
            "Explorer" -> TextButton(onClick = onNewFolder) { Text("+ Folder") }
            "Projects" -> Row {
                TextButton(onClick = onImportProject) { Text("Import") }
                TextButton(onClick = onExportProject) { Text("Export") }
            }
        }
        Spacer(Modifier.height(8.dp))
        when (selected) {
            "Explorer" -> {
                Text(formatProjectName(projectName).uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                visibleDirectories.forEach { path ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${if (path in collapsedDirectories) "▸" else "▾"}  $path",
                            modifier = Modifier.weight(1f).padding(start = (8 + path.count { it == '/' } * 10).dp)
                                .clickable(onClickLabel = "Toggle folder $path") {
                                    collapsedDirectories = if (path in collapsedDirectories) {
                                        collapsedDirectories - path
                                    } else {
                                        collapsedDirectories + path
                                    }
                                }
                                .semantics { contentDescription = "Project folder $path" },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        TextButton(onClick = { onRename(path) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp)) { Text("Rename") }
                        TextButton(onClick = { onMove(path) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp)) { Text("Move") }
                        TextButton(onClick = { onDelete(path) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp)) { Text("Delete") }
                    }
                }
                visibleFiles.forEach { name ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (name == activeFile) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "▤  ${name.substringAfterLast('/')}",
                            modifier = Modifier.weight(1f)
                                .clickable(onClickLabel = "Open $name", onClick = { onOpenFile(name) })
                                .padding(start = (8 + name.count { it == '/' } * 10).dp, top = 8.dp, bottom = 8.dp)
                                .semantics { contentDescription = "Project file $name" },
                            color = if (name == activeFile) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = { onRename(name) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp)) { Text("Rename") }
                        TextButton(onClick = { onMove(name) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp)) { Text("Move") }
                        TextButton(onClick = { onDelete(name) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp)) { Text("Delete") }
                    }
                }
            }
            "Projects" -> {
                Text("LOCAL PROJECTS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                projects.forEach { name ->
                    Text(
                        text = "  ${if (name == projectName) "●" else "○"}  ${formatProjectName(name)}",
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (name == projectName) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable(onClickLabel = "Open ${formatProjectName(name)}", onClick = { onOpenProject(name) })
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        color = if (name == projectName) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (projects.isEmpty()) {
                    Text("No local projects.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            "Search" -> {
                OutlinedTextField(
                    value = searchText,
                    onValueChange = onSearchTextChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Search project contents") },
                    singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                searchResults.forEach { result ->
                    Text(
                        text = "${result.path}:${result.lineNumber}\n${result.linePreview}",
                        modifier = Modifier.fillMaxWidth()
                            .clickable(onClickLabel = "Open ${result.path} at line ${result.lineNumber}") {
                                onOpenFile(result.path)
                            }
                            .padding(8.dp),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (searchText.isNotBlank() && searchResults.isEmpty()) {
                    Text("No matching project content.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (searchTruncated) {
                    Text(
                        "Search was limited to 16 MiB, 1 MiB per file, or 100 results.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            "Source" -> CapabilityPanel(
                "Source control",
                "This project is stored locally. Git operations are not configured.",
                onCapability,
            )
            "Extensions" -> CapabilityPanel(
                "Extensions",
                "No editor extensions are installed in this build.",
                onCapability,
            )
        }
    }
}

@Composable
private fun CapabilityPanel(
    title: String,
    message: String,
    onCapability: (String) -> Unit,
) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(8.dp))
    Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(12.dp))
    TextButton(onClick = { onCapability("$message This capability is not available yet.") }) {
        Text("Details")
    }
}

@Composable
private fun EditorTabs(
    tabs: List<String>,
    activeFile: String?,
    isDirty: Boolean,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().height(42.dp).background(MaterialTheme.colorScheme.surfaceVariant)
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { tab ->
            val active = tab == activeFile
            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .background(if (active) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(onClickLabel = "Select $tab", onClick = { onSelect(tab) })
                    .padding(start = 12.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(tab, color = if (active) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                if (tab == activeFile && isDirty) Text("●", color = MaterialTheme.colorScheme.tertiary, fontSize = 9.sp)
                TextButton(onClick = { onClose(tab) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp)) {
                    Text("×", fontSize = 17.sp)
                }
            }
        }
    }
}

@Composable
private fun BreadcrumbBar(projectName: String, fileName: String?) {
    Row(
        modifier = Modifier.fillMaxWidth().height(32.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(formatProjectName(projectName), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("  ›  ", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(fileName.orEmpty(), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun EditorSurface(
    fileName: String,
    value: String,
    onValueChange: (String) -> Unit,
    onSave: () -> Unit,
    onNewFile: () -> Unit,
    onClose: () -> Unit,
    jumpToDiagnostic: ProjectDiagnostic? = null,
    diagnostics: List<ProjectDiagnostic> = emptyList(),
    allDiagnostics: List<ProjectDiagnostic> = diagnostics,
    symbolIndexRef: ProjectSymbolIndexRef = ProjectSymbolIndexRef(),
    isSymbolIndexLoading: Boolean = false,
    onJumpHandled: () -> Unit = {},
    onNavigateToDiagnostic: (ProjectDiagnostic) -> Unit = {},
    pendingQuickFix: ProjectDiagnostic? = null,
    onQuickFixHandled: (Boolean) -> Unit = {},
    onRequestQuickFix: (ProjectDiagnostic) -> Unit = {},
    onGoToDefinition: (String) -> Unit = {},
    onFindReferences: (String) -> Unit = {},
    onRenameSymbol: (String) -> Unit = {},
    pendingSymbolNavigation: SymbolReference? = null,
    onSymbolNavigationHandled: () -> Unit = {},
) {
    val darkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val editorScheme = remember(darkTheme) { studioEditorColorScheme(darkTheme) }
    var editor by remember { mutableStateOf<CodeEditor?>(null) }
    var showFindReplace by rememberSaveable { mutableStateOf(false) }
    var showCommandPalette by rememberSaveable { mutableStateOf(false) }
    var findText by rememberSaveable { mutableStateOf("") }
    var replaceText by rememberSaveable { mutableStateOf("") }
    var symbolHelp by remember { mutableStateOf<SymbolDocumentation?>(null) }
    var selectedDiagnostic by remember { mutableStateOf<ProjectDiagnostic?>(null) }
    var lastDiagnosticSource by remember { mutableStateOf<String?>(null) }
    var lastRenderedDiagnostics by remember { mutableStateOf<List<ProjectDiagnostic>?>(null) }
    val decoratedDiagnosticLines = remember { mutableSetOf<Int>() }

    DisposableEffect(editor) {
        onDispose { editor?.release() }
    }

    fun selectDiagnostic(finding: ProjectDiagnostic) {
        val current = editor ?: return
        val line = (finding.line - 1).coerceIn(0, current.text.lineCount - 1)
        val lineLength = current.text.getLineString(line).length
        val column = (finding.column - 1).coerceIn(0, lineLength)
        current.setSelection(line, column)
        current.ensureSelectionVisible()
        selectedDiagnostic = finding
    }

    fun navigateDiagnostic(direction: DiagnosticDirection) {
        adjacentDiagnostic(allDiagnostics, selectedDiagnostic, direction)
            ?.let(onNavigateToDiagnostic)
    }

    fun cursorSymbol(): String? {
        val current = editor ?: return null
        val cursor = current.cursor
        return identifierAt(current.text.toString(), cursor.leftLine, cursor.leftColumn)
    }

    fun showSymbolDocumentation(): Boolean {
        val symbol = cursorSymbol() ?: return false
        symbolHelp = symbolDocumentation(symbol, symbolIndexRef.value, fileName)
            ?: SymbolDocumentation(
                symbol,
                "No indexed declaration",
                fileName,
                editor?.cursor?.leftLine?.plus(1) ?: 1,
                "No documentation is available in the indexed project.",
            )
        return true
    }

    LaunchedEffect(jumpToDiagnostic, editor) {
        val target = jumpToDiagnostic
        if (target != null && target.file == fileName && editor != null) {
            selectDiagnostic(target)
            onJumpHandled()
        }
    }

    LaunchedEffect(pendingQuickFix, editor) {
        val finding = pendingQuickFix
        val current = editor
        if (finding != null && finding.file == fileName && current != null) {
            val lineIndex = finding.line - 1
            if (lineIndex !in 0 until current.text.lineCount) {
                onQuickFixHandled(false)
                return@LaunchedEffect
            }
            val line = current.text.getLineString(lineIndex)
            val replacement = applicableQuickFixReplacement(finding, line)
            if (replacement != null) {
                current.text.replace(lineIndex, 0, lineIndex, line.length, replacement)
                current.setSelection(lineIndex, replacement.length)
                current.ensureSelectionVisible()
                selectedDiagnostic = finding
                onQuickFixHandled(true)
            } else {
                onQuickFixHandled(false)
            }
        }
    }

    LaunchedEffect(pendingSymbolNavigation, editor) {
        val target = pendingSymbolNavigation
        val current = editor
        if (target != null && target.file == fileName && current != null) {
            val line = (target.line - 1).coerceIn(0, current.text.lineCount - 1)
            val column = (target.column - 1).coerceIn(0, current.text.getLineString(line).length)
            current.setSelection(line, column)
            current.ensureSelectionVisible()
            onSymbolNavigationHandled()
        }
    }

    LaunchedEffect(diagnostics) {
        if (selectedDiagnostic !in diagnostics) selectedDiagnostic = null
    }

    Column(
        modifier = Modifier.fillMaxSize()
            .semantics { contentDescription = "Code editor" }
            .background(MaterialTheme.colorScheme.background)
            .onPreviewKeyEvent { event ->
                if (event.nativeKeyEvent.action != KeyEvent.ACTION_DOWN || !event.isCtrlPressed) {
                    return@onPreviewKeyEvent false
                }
                if (event.nativeKeyEvent.isShiftPressed && event.key == Key.P) {
                    showCommandPalette = true
                    return@onPreviewKeyEvent true
                }
                when (event.key) {
                    Key.S -> { onSave(); true }
                    Key.N -> { onNewFile(); true }
                    Key.W -> { onClose(); true }
                    Key.F -> { showFindReplace = true; true }
                    Key.Z -> { editor?.undo(); true }
                    Key.Y -> { editor?.redo(); true }
                    else -> false
                }
            },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onSave) { Text("Save file") }
            TextButton(onClick = { editor?.undo() }, enabled = editor?.canUndo() == true) { Text("Undo") }
            TextButton(onClick = { editor?.redo() }, enabled = editor?.canRedo() == true) { Text("Redo") }
            TextButton(
                onClick = { navigateDiagnostic(DiagnosticDirection.PREVIOUS) },
                enabled = diagnostics.isNotEmpty(),
            ) { Text("Previous problem") }
            TextButton(
                onClick = { navigateDiagnostic(DiagnosticDirection.NEXT) },
                enabled = diagnostics.isNotEmpty(),
            ) { Text("Next problem") }
            TextButton(
                onClick = { cursorSymbol()?.let(onGoToDefinition) },
                enabled = !isSymbolIndexLoading,
            ) { Text("Definition") }
            TextButton(
                onClick = { cursorSymbol()?.let(onFindReferences) },
                enabled = !isSymbolIndexLoading,
            ) { Text("References") }
            TextButton(
                onClick = { cursorSymbol()?.let(onRenameSymbol) },
                enabled = !isSymbolIndexLoading && cursorSymbol() != null,
            ) { Text("Rename") }
            TextButton(
                onClick = { showSymbolDocumentation() },
                enabled = !isSymbolIndexLoading && cursorSymbol() != null,
            ) { Text("Docs") }
            TextButton(onClick = { editor?.hideAutoCompleteWindow() }) {
                Text("Dismiss suggestions")
            }
            TextButton(onClick = { showFindReplace = !showFindReplace }) { Text("Find / Replace") }
            TextButton(onClick = { showCommandPalette = true }) { Text("Commands") }
            Text(
                StudioFileLanguage.fromFileName(fileName).name.lowercase().replaceFirstChar(Char::uppercase),
                modifier = Modifier.padding(horizontal = 10.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
            )
        }
        selectedDiagnostic?.takeIf { it in diagnostics }?.let { finding ->
            Column(
                Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    "${finding.severity.name}  ${finding.problemLocation()}",
                    color = when (finding.severity) {
                        ProjectDiagnostic.Severity.ERROR -> MaterialTheme.colorScheme.error
                        ProjectDiagnostic.Severity.WARNING -> MaterialTheme.colorScheme.tertiary
                        ProjectDiagnostic.Severity.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    style = MaterialTheme.typography.labelSmall,
                )
                Text(finding.message, style = MaterialTheme.typography.bodySmall)
                finding.quickFix?.let { fix ->
                    TextButton(onClick = { onRequestQuickFix(finding) }) {
                        Text(fix.title)
                    }
                }
            }
        }
        if (showCommandPalette) {
            AlertDialog(
                onDismissRequest = { showCommandPalette = false },
                title = { Text("Command Palette") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "Choose a workspace command",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { showCommandPalette = false; onSave() }) {
                            Text("Save file                         Ctrl+S")
                        }
                        TextButton(onClick = { showCommandPalette = false; onNewFile() }) {
                            Text("New file                         Ctrl+N")
                        }
                        TextButton(onClick = { showCommandPalette = false; showFindReplace = true }) {
                            Text("Find / Replace                 Ctrl+F")
                        }
                        TextButton(onClick = { showCommandPalette = false; editor?.undo() }) {
                            Text("Undo                              Ctrl+Z")
                        }
                        TextButton(onClick = { showCommandPalette = false; editor?.redo() }) {
                            Text("Redo                              Ctrl+Y")
                        }
                        TextButton(onClick = { showCommandPalette = false; onClose() }) {
                            Text("Close current file          Ctrl+W")
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showCommandPalette = false }) { Text("Close") }
                },
            )
        }
        if (showFindReplace) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                OutlinedTextField(
                    value = findText,
                    onValueChange = { findText = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("Find") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = replaceText,
                    onValueChange = { replaceText = it },
                    modifier = Modifier.weight(1f),
                    label = { Text("Replace") },
                    singleLine = true,
                )
                TextButton(
                    onClick = {
                        editor?.let { current ->
                            if (findText.isNotEmpty()) {
                                current.searcher.search(findText, EditorSearcher.SearchOptions(false, false))
                                current.searcher.gotoNext()
                            }
                        }
                    },
                ) { Text("Next") }
                TextButton(
                    onClick = {
                        editor?.let { current ->
                            if (findText.isNotEmpty()) {
                                current.searcher.search(findText, EditorSearcher.SearchOptions(false, false))
                                current.searcher.replaceAll(replaceText)
                            }
                        }
                    },
                ) { Text("Replace all") }
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize().semantics {
                contentDescription = "Code editor text"
            },
            factory = { viewContext ->
                CodeEditor(viewContext).apply {
                    contentDescription = "Code editor text"
                    setTextSize(13f)
                    setLineNumberEnabled(true)
                    setDiagnosticIndicatorStyle(DiagnosticIndicatorStyle.WAVY_LINE)
                    setEditorLanguage(
                        StudioCodeLanguage(
                            StudioFileLanguage.fromFileName(fileName),
                            fileName,
                            symbolIndex = symbolIndexRef,
                        ),
                    )
                    getComponent(io.github.rosemoe.sora.widget.component.EditorAutoCompletion::class.java)
                        .apply {
                            setEnabled(true)
                            setMaxHeight((160 * resources.displayMetrics.density).toInt())
                        }
                    setOnKeyListener { _, keyCode, keyEvent ->
                        if (keyEvent.action != KeyEvent.ACTION_DOWN || !keyEvent.isCtrlPressed) {
                            false
                        } else {
                            when (keyCode) {
                                KeyEvent.KEYCODE_S -> { onSave(); true }
                                KeyEvent.KEYCODE_N -> { onNewFile(); true }
                                KeyEvent.KEYCODE_W -> { onClose(); true }
                                KeyEvent.KEYCODE_F -> { showFindReplace = true; true }
                                KeyEvent.KEYCODE_Z -> { undo(); true }
                                KeyEvent.KEYCODE_Y -> { redo(); true }
                                else -> false
                            }
                        }
                    }
                    setColorScheme(editorScheme)
                    setText(value)
                    subscribeEvent(
                        io.github.rosemoe.sora.event.ContentChangeEvent::class.java,
                    ) { _, _ ->
                        onValueChange(text.toString())
                    }
                    editor = this
                }
            },
            update = { current ->
                if (current.colorScheme !== editorScheme) current.setColorScheme(editorScheme)
                if (current.text.toString() != value) current.setText(value)
                if (lastDiagnosticSource != value || lastRenderedDiagnostics != diagnostics) {
                    applyEditorDiagnostics(
                        current,
                        fileName,
                        diagnostics,
                        decoratedDiagnosticLines,
                        darkTheme,
                    )
                    lastDiagnosticSource = value
                    lastRenderedDiagnostics = diagnostics
                }
                editor = current
            },
        )
        symbolHelp?.let { documentation ->
            AlertDialog(
                onDismissRequest = { symbolHelp = null },
                title = { Text(documentation.name) },
                text = {
                    Column {
                        Text(documentation.signature, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${documentation.file}:${documentation.line}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,
                        )
                        Spacer(Modifier.height(8.dp))
                        SelectionContainer { Text(documentation.description) }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { symbolHelp = null }) { Text("Close") }
                },
            )
        }
    }
}

private fun applyEditorDiagnostics(
    editor: CodeEditor,
    activeFile: String,
    diagnostics: List<ProjectDiagnostic>,
    decoratedLines: MutableSet<Int>,
    darkTheme: Boolean,
) {
    val content = editor.text
    val decorations = editorDiagnosticDecorations(activeFile, content.toString(), diagnostics)
    val regions = decorations.mapNotNull { decoration ->
        val line = decoration.lineIndex
        val lineText = content.getLineString(line)
        val column = decoration.columnIndex.coerceIn(0, lineText.length)
        val start = content.getCharIndex(line, column)
        val end = (start + 1).coerceAtMost(content.length)
        if (end <= start) return@mapNotNull null
        val severity = when (decoration.severity) {
            ProjectDiagnostic.Severity.ERROR -> DiagnosticRegion.SEVERITY_ERROR
            ProjectDiagnostic.Severity.WARNING -> DiagnosticRegion.SEVERITY_WARNING
            ProjectDiagnostic.Severity.INFO -> DiagnosticRegion.SEVERITY_TYPO
        }
        DiagnosticRegion(start, end, severity).apply {
            detail = DiagnosticDetail(
                decoration.message,
                decoration.message,
                emptyList(),
                decoration.code,
            )
        }
    }
    editor.setDiagnostics(DiagnosticsContainer().apply { addDiagnostics(regions) })

    val styles: Styles = editor.styles ?: return
    val lineSeverities = decorations
        .groupBy { it.lineIndex }
        .mapValues { (_, findings) ->
            findings.maxBy { finding ->
                when (finding.severity) {
                    ProjectDiagnostic.Severity.ERROR -> 3
                    ProjectDiagnostic.Severity.WARNING -> 2
                    ProjectDiagnostic.Severity.INFO -> 1
                }
            }.severity
        }
    (decoratedLines + lineSeverities.keys).forEach { line ->
        styles.eraseLineStyle(line, LineBackground::class.java)
        styles.eraseLineStyle(line, LineGutterBackground::class.java)
    }
    decoratedLines.clear()
    lineSeverities.forEach { (line, severity) ->
        val rgb = when (severity) {
            ProjectDiagnostic.Severity.ERROR -> android.graphics.Color.rgb(225, 65, 75)
            ProjectDiagnostic.Severity.WARNING -> android.graphics.Color.rgb(230, 160, 45)
            ProjectDiagnostic.Severity.INFO -> android.graphics.Color.rgb(70, 135, 220)
        }
        val backgroundAlpha = if (darkTheme) 34 else 22
        val red = android.graphics.Color.red(rgb)
        val green = android.graphics.Color.green(rgb)
        val blue = android.graphics.Color.blue(rgb)
        styles.addLineStyle(
            LineBackground(
                line,
                ConstColor(android.graphics.Color.argb(backgroundAlpha, red, green, blue)),
            ),
        )
        styles.addLineStyle(
            LineGutterBackground(line, ConstColor(android.graphics.Color.argb(90, red, green, blue))),
        )
        decoratedLines += line
    }
    editor.setStyles(styles)
}

private fun studioEditorColorScheme(darkTheme: Boolean): EditorColorScheme {
    val background = if (darkTheme) android.graphics.Color.rgb(24, 27, 33)
    else android.graphics.Color.rgb(250, 250, 252)
    val foreground = if (darkTheme) android.graphics.Color.rgb(218, 222, 230)
    else android.graphics.Color.rgb(35, 39, 45)
    val lineNumber = if (darkTheme) android.graphics.Color.rgb(122, 130, 144)
    else android.graphics.Color.rgb(116, 122, 132)
    return EditorColorScheme().apply {
        setColor(EditorColorScheme.WHOLE_BACKGROUND, background)
        setColor(EditorColorScheme.TEXT_NORMAL, foreground)
        setColor(EditorColorScheme.LINE_NUMBER, lineNumber)
    }
}

@Composable
private fun RightToolPanel(
    selected: String,
    onSelect: (String) -> Unit,
    fileName: String?,
    fileContents: String,
    projectName: String,
    store: StudioProjectStore,
    previewEntryPoint: String?,
    previewRevision: Int,
    onPreviewOutput: (ExecutionOutput) -> Unit,
    onReloadPreview: () -> Unit,
    aiAssistantService: AiAssistantService?,
    onApplyAiEdit: (String) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            listOf("Preview", "AI", "Info").forEach { option ->
                TextButton(onClick = { onSelect(option) }) {
                    Text(option, fontWeight = if (selected == option) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        Column(Modifier.fillMaxSize().padding(14.dp)) {
            when (selected) {
                "Preview" -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Project preview", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onReloadPreview) { Text("Run / reload") }
                    }
                    ProjectWebPreview(
                        store = store,
                        projectName = projectName,
                        entryPoint = previewEntryPoint,
                        reloadKey = previewRevision,
                        onConsoleOutput = onPreviewOutput,
                    )
                }
                "AI" -> {
                    AiAssistantPanel(
                        service = aiAssistantService,
                        initialContext = fileContents,
                        currentFileName = fileName,
                        onApplyResponse = onApplyAiEdit,
                    )
                }
                else -> {
                    Text("Project information", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(10.dp))
                    InfoLine("Project", formatProjectName(projectName))
                    InfoLine("Open file", fileName ?: "None")
                    InfoLine("Files", "Stored on this device")
                    InfoLine("Runtime", "WebView JavaScript (preview only)")
                }
            }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Column(Modifier.padding(vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun DragHandle(
    modifier: Modifier = Modifier,
    vertical: Boolean = false,
    onDrag: (Float) -> Unit,
) {
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            .then(
                if (vertical) {
                    Modifier.pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            onDrag(dragAmount.y)
                        }
                    }
                } else {
                    Modifier.pointerInput(Unit) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            onDrag(dragAmount.x)
                        }
                    }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (vertical) {
            Box(Modifier.width(42.dp).height(2.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)))
        } else {
            Box(Modifier.width(2.dp).fillMaxHeight().background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)))
        }
    }
}

@Composable
private fun BottomPanel(
    height: androidx.compose.ui.unit.Dp,
    selected: String,
    executionOutput: List<ExecutionOutput>,
    onSelect: (String) -> Unit,
    onHide: () -> Unit,
    onClearOutput: () -> Unit,
    diagnostics: List<ProjectDiagnostic> = emptyList(),
    onDiagnosticClick: (ProjectDiagnostic) -> Unit = {},
    onApplyQuickFix: (ProjectDiagnostic) -> Unit = {},
    references: List<SymbolReference> = emptyList(),
    referenceSymbol: String? = null,
    referencesLoading: Boolean = false,
    referencesTruncated: Boolean = false,
    symbolIndexLoading: Boolean = false,
    symbolIndexError: String? = null,
    symbolIndexTruncated: Boolean = false,
    onReferenceClick: (SymbolReference) -> Unit = {},
) {
    Surface(
        modifier = Modifier.fillMaxWidth().height(height),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().height(38.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf("Terminal", "Problems", "References", "Output", "Debug Console").forEach { label ->
                    TextButton(onClick = { onSelect(label) }) {
                        Text(label, fontWeight = if (selected == label) FontWeight.Bold else FontWeight.Normal)
                    }
                }
                Spacer(Modifier.weight(1f))
                if (selected == "Terminal") {
                    TextButton(onClick = onClearOutput) { Text("Clear output") }
                }
                TextButton(onClick = onHide) { Text("Hide") }
            }
            when (selected) {
                "Terminal" -> {
                    Column(
                        Modifier.fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(
                            "JavaScript console for the actual WebView preview. " +
                                "Android shell commands and Node.js are unavailable; no commands are simulated.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                        )
                        executionOutput.forEach { output ->
                            SelectionContainer {
                                Text(
                                    output.text,
                                    color = if (output.isError) MaterialTheme.colorScheme.error
                                    else MaterialTheme.colorScheme.onSurface,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                }
                "Problems" -> {
                    if (diagnostics.isEmpty()) {
                        MessageState("No problems found in the currently open files.")
                    } else {
                        Column(
                            Modifier.fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                "${diagnostics.count { it.severity == ProjectDiagnostic.Severity.ERROR }} errors, " +
                                    "${diagnostics.count { it.severity == ProjectDiagnostic.Severity.WARNING }} warnings, " +
                                    "${diagnostics.count { it.severity == ProjectDiagnostic.Severity.INFO }} info",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 4.dp),
                            )
                            diagnostics.forEach { finding ->
                                val item = finding.toProblemDiagnosticItem()
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(
                                        onClick = { onDiagnosticClick(finding) },
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Column(Modifier.fillMaxWidth()) {
                                        Text(
                                            "${item.severity.name}  ${item.location}",
                                            color = when (item.severity) {
                                                ProjectDiagnostic.Severity.ERROR -> MaterialTheme.colorScheme.error
                                                ProjectDiagnostic.Severity.WARNING -> MaterialTheme.colorScheme.tertiary
                                                ProjectDiagnostic.Severity.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                        Text(
                                            "${item.message} · ${finding.code}",
                                            color = MaterialTheme.colorScheme.onSurface,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                    }
                                    finding.quickFix?.let { fix ->
                                        TextButton(onClick = { onApplyQuickFix(finding) }) {
                                            Text("Fix")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                "References" -> {
                    Column(
                        Modifier.fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            referenceSymbol?.let { "References for $it" } ?: "Choose a symbol in the editor.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        when {
                            symbolIndexError != null -> MessageState(symbolIndexError)
                            symbolIndexLoading || referencesLoading -> MessageState("Indexing project symbols…")
                            referenceSymbol == null -> MessageState("Use Find References in the editor toolbar.")
                            references.isEmpty() -> MessageState("No references found for $referenceSymbol.")
                            else -> references.forEach { reference ->
                                TextButton(
                                    onClick = { onReferenceClick(reference) },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(
                                            "${reference.file}:${reference.line}:${reference.column}",
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                        Text(
                                            reference.preview,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                        if (symbolIndexTruncated) {
                            Text(
                                "Index is partial: project indexing limits were reached.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                        if (referencesTruncated) {
                            Text(
                                "Showing the first 500 matches.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }
                }
                "Output" -> MessageState("No output provider is connected.")
                else -> MessageState("A debug runtime is not configured.")
            }
        }
    }
}

private fun previewEntryPoint(files: List<String>, activeFile: String?): String? {
    val htmlFiles = files.filter {
        it.substringAfterLast('.', "").lowercase() in setOf("html", "htm")
    }
    return activeFile?.takeIf { it in htmlFiles }
        ?: htmlFiles.firstOrNull { it.substringAfterLast('/').equals("index.html", ignoreCase = true) }
        ?: htmlFiles.firstOrNull()
}

private const val MAX_EXECUTION_OUTPUT_LINES = 200

@Composable
private fun MessageState(message: String) {
    Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun InlineError(message: String) {
    Text(
        text = message,
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(8.dp),
        color = MaterialTheme.colorScheme.onErrorContainer,
        style = MaterialTheme.typography.bodySmall,
    )
}

private fun formatProjectName(name: String): String =
    name.replace('_', ' ').replace(Regex("(?<=[a-z0-9])(?=[A-Z])"), " ")
