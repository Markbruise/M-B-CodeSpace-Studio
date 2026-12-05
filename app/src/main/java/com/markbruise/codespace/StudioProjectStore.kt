package com.markbruise.codespace

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.ByteArrayOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONException

data class LocalProjectSnapshot(
    val projectName: String,
    val projectNames: List<String>,
    val files: List<String>,
    val openTabs: List<String>,
    val activeFile: String?,
    val activeContents: String?,
)

data class ProjectSearchResult(
    val path: String,
    val lineNumber: Int,
    val linePreview: String,
)

data class ProjectSearchSnapshot(
    val results: List<ProjectSearchResult>,
    val truncated: Boolean,
)

data class ProjectTextSnapshot(
    val sources: Map<String, String>,
    val truncated: Boolean,
)

internal const val MAX_PROJECT_INTELLIGENCE_FILES = 200
internal const val MAX_PROJECT_INTELLIGENCE_FILE_BYTES = 512 * 1024L
internal const val MAX_PROJECT_INTELLIGENCE_TOTAL_BYTES = 8 * 1024 * 1024L

data class PreviewAsset(
    val mimeType: String,
    val bytes: ByteArray,
)

class StudioProjectStore(
    context: Context,
    private val templateRegistry: ProjectTemplateRegistry = ProjectTemplateRegistry(),
) {
    private val preferences =
        context.getSharedPreferences("workspace_state", Context.MODE_PRIVATE)
    private val projectRoot = File(context.filesDir, "projects")
    private val projectDirectory: File
        get() = File(projectRoot, activeProject())

    @Throws(IOException::class)
    fun initialize(seedNewProject: Boolean = false) {
        if (!projectRoot.exists() && !projectRoot.mkdirs()) {
            throw IOException("Could not create the local projects directory.")
        }
        cleanupInterruptedImports()
        if (!projectDirectory.exists() && !projectDirectory.mkdirs()) {
            throw IOException("Could not create the local project directory.")
        }
        restoreInterruptedWrites(projectDirectory)
        val seedKey = projectKey(KEY_STARTER_SEEDED)
        val shouldSeed = seedNewProject || activeProject() == DEFAULT_PROJECT
        if (shouldSeed && !preferences.getBoolean(seedKey, false)) {
            val readme = File(projectDirectory, "README.md")
            if (!readme.exists()) {
                writeAtomically(
                    readme,
                    "# Starter Project\n\nCreate files and edit them in the workspace.\n",
                )
            }
            val source = File(projectDirectory, "main.py")
            if (!source.exists()) {
                writeAtomically(source, "def main():\n    print(\"Hello from CodeSpace\")\n\nmain()\n")
            }
            preferences.edit().putBoolean(seedKey, true).apply()
        }
    }

    @Throws(IOException::class)
    fun createProject(name: String) {
        validateProjectName(name)
        val directory = File(projectRoot, name)
        if (directory.exists()) {
            throw IOException("A project named $name already exists.")
        }
        if (!directory.mkdirs()) {
            throw IOException("Could not create project $name.")
        }
        val previousProject = activeProject()
        preferences.edit().putString(KEY_ACTIVE_PROJECT, name).apply()
        try {
            initialize(seedNewProject = true)
        } catch (error: IOException) {
            preferences.edit().putString(KEY_ACTIVE_PROJECT, previousProject).apply()
            if (!deleteRecursively(directory)) {
                error.addSuppressed(IOException("Could not remove the incomplete project $name."))
            }
            throw error
        }
    }

    @Throws(IOException::class)
    fun createProject(
        name: String,
        location: String,
        templateId: String,
        language: String? = null,
    ) {
        validateProjectName(name)
        val template = templateRegistry.find(templateId)
            ?: throw IOException("The selected project template is not available.")
        val selectedLanguage = language ?: template.language
        if (selectedLanguage !in SUPPORTED_PROJECT_LANGUAGES) {
            throw IOException("Select a supported project language.")
        }
        if (!projectRoot.exists() && !projectRoot.mkdirs()) {
            throw IOException("Could not create the local projects directory.")
        }
        val relativePath = if (location.isBlank()) name else "${location.trimEnd('/')}/$name"
        validateProjectLocation(location)
        val destination = resolveUnder(projectRoot, relativePath)
        if (destination.exists()) {
            throw IOException("A project already exists at $relativePath.")
        }
        if (!destination.mkdirs()) {
            throw IOException("Could not create project $name at $location.")
        }
        try {
            for ((path, contents) in template.files) {
                writeAtomically(resolveUnder(destination, path), contents)
            }
            writeAtomically(File(destination, PROJECT_MARKER), "${template.id}\n$selectedLanguage")
            preferences.edit().putString(KEY_ACTIVE_PROJECT, relativePath).apply()
        } catch (error: Exception) {
            if (!deleteRecursively(destination)) {
                error.addSuppressed(IOException("Could not remove the incomplete project $relativePath."))
            }
            if (error is IOException) throw error
            throw IOException("Could not create project $relativePath.", error)
        }
    }

    @Throws(IOException::class)
    fun createGeneratedProject(folderName: String, files: Map<String, String>) {
        validateProjectName(folderName)
        if (files.isEmpty() || files.size > AiGeneratedProjectParser.MAX_FILES) {
            throw IOException("Generated projects must contain between 1 and ${AiGeneratedProjectParser.MAX_FILES} files.")
        }
        var totalBytes = 0L
        val paths = files.keys
        if (paths.any { path ->
                path.isBlank() || path.length > 500 || path.startsWith('/') ||
                    path.contains('\\') || path.any { it.code < 32 } ||
                    path.split('/').any {
                        it.isBlank() || it == "." || it == ".." || it.startsWith(".") ||
                            it == ".git" || it == ".recovery"
                    }
            } || paths.any { path ->
                paths.any { other -> other != path && other.startsWith("$path/") }
            }
        ) {
            throw IOException("Generated project paths must be safe and cannot conflict.")
        }
        for ((path, contents) in files) {
            resolveUnder(projectDirectory, "$folderName/$path")
            totalBytes += contents.toByteArray(Charsets.UTF_8).size
            if (totalBytes > AiGeneratedProjectParser.MAX_TOTAL_BYTES) {
                throw IOException("Generated project files exceed the 1 MiB size limit.")
            }
        }
        val destination = resolveProjectPath(folderName)
        if (destination.exists()) throw IOException("A project folder named $folderName already exists.")
        val staging = File(projectDirectory, ".ai-${UUID.randomUUID()}.generating")
        if (!staging.mkdirs()) throw IOException("Could not stage generated project files.")
        try {
            files.forEach { (path, contents) ->
                writeAtomically(resolveUnder(staging, path), contents)
            }
            try {
                Files.move(staging.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                if (!staging.renameTo(destination)) {
                    throw IOException("Could not finalize the generated project files.")
                }
            }
        } catch (error: Exception) {
            if (!deleteRecursively(staging)) {
                error.addSuppressed(IOException("Could not remove the incomplete generated files."))
            }
            if (error is IOException) throw error
            throw IOException("Could not create the generated project files.", error)
        }
    }

    @Throws(IOException::class)
    fun importProject(name: String, input: InputStream, location: String = "") {
        validateProjectName(name)
        validateProjectLocation(location)
        if (!projectRoot.exists() && !projectRoot.mkdirs()) {
            throw IOException("Could not create the local projects directory.")
        }
        val relativePath = if (location.isBlank()) name else "${location.trimEnd('/')}/$name"
        val destination = resolveUnder(projectRoot, relativePath)
        if (destination.exists()) {
            throw IOException("A project already exists at $relativePath.")
        }
        val parent = destination.parentFile
            ?: throw IOException("Could not resolve the project destination.")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Could not create the selected project location.")
        }
        val staging = File(projectRoot, ".$name-${UUID.randomUUID()}.importing")
        if (!staging.mkdirs()) {
            throw IOException("Could not stage the imported project.")
        }
        var totalBytes = 0L
        var entryCount = 0
        try {
            val archive = ZipInputStream(input)
            while (true) {
                val entry = archive.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_ARCHIVE_ENTRIES) {
                    throw IOException("The project archive has too many entries.")
                }
                val relativePath = entry.name.trimEnd('/')
                if (relativePath.isNotEmpty()) {
                    if (relativePath.length > MAX_ARCHIVE_PATH_LENGTH ||
                        relativePath.split('/').any {
                            it == ".recovery" || it == ".git" || it == PROJECT_MARKER
                        }
                    ) {
                        throw IOException("The project archive contains a reserved or oversized path.")
                    }
                    val target = resolveUnder(staging, relativePath)
                    if (entry.isDirectory) {
                        if (target.exists() && !target.isDirectory) {
                            throw IOException("The project archive has conflicting paths at $relativePath.")
                        }
                        if (!target.exists() && !target.mkdirs()) {
                            throw IOException("Could not create folder $relativePath.")
                        }
                    } else {
                        if (target.exists()) {
                            throw IOException("The project archive contains a duplicate path: $relativePath.")
                        }
                        val parent = target.parentFile
                        if (parent != null && !parent.exists() && !parent.mkdirs()) {
                            throw IOException("Could not create a folder for $relativePath.")
                        }
                        FileOutputStream(target).use { output ->
                            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                            var entryBytes = 0L
                            while (true) {
                                val count = archive.read(buffer)
                                if (count < 0) break
                                entryBytes += count
                                totalBytes += count
                                if (entryBytes > MAX_ARCHIVE_ENTRY_BYTES ||
                                    totalBytes > MAX_ARCHIVE_TOTAL_BYTES
                                ) {
                                    throw IOException("The project archive exceeds the import size limit.")
                                }
                                output.write(buffer, 0, count)
                            }
                            output.fd.sync()
                        }
                    }
                }
                archive.closeEntry()
            }
            if (entryCount == 0) {
                throw IOException("The selected archive contains no project files.")
            }
            writeAtomically(File(staging, PROJECT_MARKER), "imported")
            try {
                Files.move(staging.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                if (!staging.renameTo(destination)) {
                    throw IOException("Could not finalize the imported project.")
                }
            }
        } catch (error: Exception) {
            if (!deleteRecursively(staging)) {
                error.addSuppressed(IOException("Could not remove the incomplete imported project."))
            }
            if (error is IOException) throw error
            throw IOException("Could not import the project archive.", error)
        }
    }

    @Throws(IOException::class)
    fun exportProject(output: OutputStream) {
        val archive = ZipOutputStream(output)
        var entryCount = 0
        for (relativePath in listDirectories() + listFiles()) {
            if (++entryCount > MAX_ARCHIVE_ENTRIES) {
                throw IOException("The project has too many entries to export.")
            }
            val source = resolveProjectPath(relativePath)
            if (source.isDirectory) {
                archive.putNextEntry(ZipEntry("$relativePath/"))
                archive.closeEntry()
            } else if (source.isFile) {
                archive.putNextEntry(ZipEntry(relativePath))
                source.inputStream().use { it.copyTo(archive) }
                archive.closeEntry()
            }
        }
        archive.finish()
        archive.flush()
    }

    @Throws(IOException::class)
    fun openProject(name: String) {
        validateProjectLocation(name)
        val directory = resolveUnder(projectRoot, name)
        if (!directory.isDirectory) {
            throw IOException("Project $name is not available.")
        }
        preferences.edit().putString(KEY_ACTIVE_PROJECT, name).apply()
    }

    @Throws(IOException::class)
    internal fun createGitCloneStaging(name: String): Pair<File, File> {
        validateProjectName(name)
        if (!projectRoot.exists() && !projectRoot.mkdirs()) {
            throw IOException("Could not create the local projects directory.")
        }
        val destination = File(projectRoot, name)
        if (destination.exists()) {
            throw IOException("A project named $name already exists.")
        }
        val staging = File(projectRoot, ".$name-${UUID.randomUUID()}.cloning")
        return staging to destination
    }

    @Throws(IOException::class)
    internal fun finishGitClone(name: String, staging: File, destination: File) {
        validateProjectName(name)
        val canonicalRoot = projectRoot.canonicalFile
        if (staging.canonicalFile.parentFile != canonicalRoot ||
            destination.canonicalFile != File(canonicalRoot, name) ||
            !staging.isDirectory || destination.exists()
        ) {
            throw IOException("The cloned project could not be safely finalized.")
        }
        try {
            Files.move(staging.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            if (!staging.renameTo(destination)) {
                throw IOException("Could not finalize the cloned project.")
            }
        }
        openProject(name)
    }

    @Throws(IOException::class)
    internal fun discardGitClone(staging: File) {
        val canonicalRoot = projectRoot.canonicalFile
        if (staging.canonicalFile.parentFile != canonicalRoot ||
            !staging.name.matches(GIT_CLONE_STAGING_NAME)
        ) {
            throw IOException("Refusing to remove an unexpected clone staging path.")
        }
        if (staging.exists() && !deleteRecursively(staging)) {
            throw IOException("Could not remove the incomplete cloned project.")
        }
    }

    @Throws(IOException::class)
    internal fun activeProjectDirectory(): File {
        val directory = projectDirectory.canonicalFile
        if (!directory.path.startsWith(projectRoot.canonicalPath + File.separator) ||
            !directory.isDirectory
        ) {
            throw IOException("The active project directory is unavailable.")
        }
        return directory
    }

    @Throws(IOException::class)
    fun projectNames(): List<String> {
        if (!projectRoot.isDirectory) {
            throw IOException("The local projects directory is unavailable.")
        }
        val projects = mutableSetOf<String>()
        fun visit(directory: File) {
            val children = directory.listFiles()
                ?: throw IOException("Could not read the local project list.")
            if (directory != projectRoot && children.any { it.name == PROJECT_MARKER }) {
                projects += directory.relativeTo(projectRoot).invariantSeparatorsPath
            }
            for (child in children) {
                if (child.isDirectory && !child.name.startsWith(".") &&
                    !Files.isSymbolicLink(child.toPath())
                ) {
                    if (directory == projectRoot) projects += child.name
                    visit(child)
                }
            }
        }
        visit(projectRoot)
        val markedPaths = projects.toList()
        projectRoot.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(".") && !Files.isSymbolicLink(it.toPath()) }
            ?.forEach { directory ->
                if (markedPaths.none { it.startsWith(directory.name + "/") }) {
                    projects += directory.name
                }
            }
        return projects.sorted()
    }

    fun activeProject(): String =
        preferences.getString(KEY_ACTIVE_PROJECT, DEFAULT_PROJECT) ?: DEFAULT_PROJECT

    fun availableProjectTemplates(): List<ProjectTemplate> = templateRegistry.all()

    fun replaceRemoteProjectTemplates(templates: List<ProjectTemplate>) {
        templateRegistry.replaceRemoteTemplates(templates)
    }

    @Throws(IOException::class)
    fun readWorkspaceSnapshot(): LocalProjectSnapshot {
        val projectFiles = listFiles()
        val savedOpenTabs = savedTabs().filter { it in projectFiles && canOpenInEditor(it) }
        val selectedFile = activeFile()?.takeIf { it in projectFiles && canOpenInEditor(it) }
            ?: savedOpenTabs.lastOrNull()
            ?: projectFiles.firstOrNull(::canOpenInEditor)
        val openTabs = (savedOpenTabs + listOfNotNull(selectedFile)).distinct()
        saveActiveFile(selectedFile)
        saveTabs(openTabs)
        return LocalProjectSnapshot(
            projectName = activeProject(),
            projectNames = projectNames(),
            files = projectFiles,
            openTabs = openTabs,
            activeFile = selectedFile,
            activeContents = selectedFile?.let(::readFile),
        )
    }

    @Throws(IOException::class)
    fun listFiles(): List<String> = listPaths { it.isFile }

    @Throws(IOException::class)
    fun listDirectories(): List<String> = listPaths { it.isDirectory }

    @Throws(IOException::class)
    fun readProjectTextSnapshot(): ProjectTextSnapshot {
        val paths = listFiles()
        val sources = linkedMapOf<String, String>()
        var totalBytes = 0L
        var truncated = paths.size > MAX_PROJECT_INTELLIGENCE_FILES
        for (path in paths.take(MAX_PROJECT_INTELLIGENCE_FILES)) {
            val file = resolveProjectPath(path)
            val length = file.length()
            if (length > MAX_PROJECT_INTELLIGENCE_FILE_BYTES ||
                totalBytes + length > MAX_PROJECT_INTELLIGENCE_TOTAL_BYTES
            ) {
                truncated = true
                continue
            }
            sources[path] = readEditorText(file, path)
            totalBytes += length
        }
        return ProjectTextSnapshot(sources, truncated)
    }

    @Throws(IOException::class)
    fun searchFiles(query: String): ProjectSearchSnapshot {
        val needle = query.trim()
        if (needle.isEmpty()) return ProjectSearchSnapshot(emptyList(), truncated = false)
        val results = mutableListOf<ProjectSearchResult>()
        var scannedBytes = 0L
        var truncated = false
        for (path in listFiles()) {
            val file = resolveProjectPath(path)
            if (file.length() > MAX_SEARCH_FILE_BYTES) {
                truncated = true
                continue
            }
            if (scannedBytes + file.length() > MAX_SEARCH_TOTAL_BYTES) {
                truncated = true
                break
            }
            scannedBytes += file.length()
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEachIndexed { index, line ->
                    if (line.contains(needle, ignoreCase = true)) {
                        results += ProjectSearchResult(
                            path = path,
                            lineNumber = index + 1,
                            linePreview = line.trim().take(MAX_SEARCH_PREVIEW_LENGTH),
                        )
                        if (results.size >= MAX_SEARCH_RESULTS) {
                            truncated = true
                            return@useLines
                        }
                    }
                }
            }
            if (results.size >= MAX_SEARCH_RESULTS) break
        }
        return ProjectSearchSnapshot(results, truncated)
    }

    @Throws(IOException::class)
    fun readFile(name: String): String {
        val file = resolveProjectPath(name)
        if (!file.isFile) throw IOException("The selected file no longer exists.")
        return readEditorText(file, name)
    }

    @Throws(IOException::class)
    fun readPreviewAsset(projectName: String, path: String): PreviewAsset {
        validateProjectName(projectName)
        if (path.split('/').any { it.startsWith('.') }) {
            throw IOException("Hidden project files are not available to the web preview.")
        }
        val project = File(projectRoot, projectName)
        if (!project.isDirectory) throw IOException("The selected project is unavailable.")
        val file = resolveUnder(project, path)
        val extension = file.extension.lowercase()
        val mimeType = PREVIEW_MIME_TYPES[extension]
            ?: throw IOException("This file type is not available to the web preview.")
        val maximumBytes = if (extension in HTML_EXTENSIONS) {
            MAX_PREVIEW_HTML_BYTES
        } else {
            MAX_PREVIEW_ASSET_BYTES
        }
        if (!file.isFile) throw IOException("The preview file $path does not exist.")
        if (file.length() > maximumBytes) {
            throw IOException("The preview file $path exceeds the $maximumBytes byte limit.")
        }
        val bytes = ByteArrayOutputStream(file.length().toInt()).use { output ->
            file.inputStream().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > maximumBytes) {
                        throw IOException("The preview file $path exceeds the $maximumBytes byte limit.")
                    }
                    output.write(buffer, 0, count)
                }
            }
            output.toByteArray()
        }
        return PreviewAsset(mimeType, bytes)
    }

    @Throws(IOException::class)
    fun saveFile(name: String, contents: String) {
        writeEditorFile(resolveProjectPath(name), contents, name)
    }

    @Throws(IOException::class)
    fun saveRecovery(name: String, contents: String) {
        val recoveryRoot = File(projectDirectory, ".recovery")
        if (!recoveryRoot.exists() && !recoveryRoot.mkdirs()) {
            throw IOException("Could not create the document recovery area.")
        }
        val recoveryFile = File(recoveryRoot, "${UUID.nameUUIDFromBytes(name.toByteArray())}.recovery")
        writeEditorFile(recoveryFile, contents, name)
    }

    @Throws(IOException::class)
    fun readRecovery(name: String): String? {
        val recoveryFile = recoveryFile(name)
        return if (recoveryFile.isFile) readEditorText(recoveryFile, name) else null
    }

    @Throws(IOException::class)
    fun clearRecovery(name: String) {
        val recoveryFile = recoveryFile(name)
        if (recoveryFile.exists() && !recoveryFile.delete()) {
            throw IOException("Could not clear the recovery copy for $name.")
        }
    }

    @Throws(IOException::class)
    fun createFile(name: String) {
        val target = resolveProjectPath(name)
        if (target.exists()) {
            throw IOException("An item named $name already exists.")
        }
        writeAtomically(target, "")
    }

    @Throws(IOException::class)
    fun createFolder(name: String) {
        val target = resolveProjectPath(name)
        if (target.exists()) {
            throw IOException("An item named $name already exists.")
        }
        if (!target.mkdirs()) {
            throw IOException("Could not create folder $name.")
        }
    }

    @Throws(IOException::class)
    fun movePath(sourcePath: String, destinationPath: String) {
        val source = resolveProjectPath(sourcePath)
        val destination = resolveProjectPath(destinationPath)
        if (!source.exists()) throw IOException("The selected item no longer exists.")
        if (destination.exists()) throw IOException("An item named $destinationPath already exists.")
        if (hasRecovery(source)) {
            throw IOException("Open and save recovered edits before renaming or moving this item.")
        }
        if (source.isDirectory &&
            (destination.canonicalPath == source.canonicalPath ||
                destination.canonicalPath.startsWith(source.canonicalPath + File.separator))
        ) {
            throw IOException("A folder cannot be moved into itself.")
        }
        val parent = destination.parentFile
        if (parent == null || !parent.isDirectory) {
            throw IOException("The destination folder does not exist.")
        }
        try {
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            if (!source.renameTo(destination)) {
                throw IOException("Could not move $sourcePath.")
            }
        } catch (error: IOException) {
            throw IOException("Could not move $sourcePath.", error)
        }
    }

    @Throws(IOException::class)
    fun deletePath(path: String) {
        val target = resolveProjectPath(path)
        if (!target.exists()) throw IOException("The selected item no longer exists.")
        if (hasRecovery(target)) {
            throw IOException("Open and save recovered edits before deleting this item.")
        }
        if (!deleteRecursively(target)) throw IOException("Could not delete $path.")
    }

    @Throws(IOException::class)
    fun savedTabs(): List<String> {
        val saved = preferences.getString(projectKey(KEY_TABS), "[]") ?: "[]"
        return try {
            val array = JSONArray(saved)
            List(array.length()) { index -> array.getString(index) }
        } catch (error: JSONException) {
            throw IOException("The saved editor tabs are invalid.", error)
        }
    }

    fun saveTabs(tabs: List<String>) {
        preferences.edit().putString(projectKey(KEY_TABS), JSONArray(tabs).toString()).apply()
    }

    fun activeFile(): String? = preferences.getString(projectKey(KEY_ACTIVE_FILE), null)

    fun saveActiveFile(name: String?) {
        preferences.edit().putString(projectKey(KEY_ACTIVE_FILE), name).apply()
    }

    fun savedPanel(key: String, default: Boolean): Boolean =
        preferences.getBoolean(key, default)

    fun savePanel(key: String, expanded: Boolean) {
        preferences.edit().putBoolean(key, expanded).apply()
    }

    fun savedPanelWidth(key: String, default: Float): Float =
        preferences.getFloat(key, default)

    fun savePanelWidth(key: String, width: Float) {
        preferences.edit().putFloat(key, width).apply()
    }

    fun savedSelection(key: String, default: String): String =
        preferences.getString(key, default) ?: default

    fun saveSelection(key: String, selection: String) {
        preferences.edit().putString(key, selection).apply()
    }

    private fun listPaths(accept: (File) -> Boolean): List<String> {
        if (!projectDirectory.isDirectory) {
            throw IOException("The local project directory is unavailable.")
        }
        val result = mutableListOf<String>()
        fun visit(directory: File) {
            val children = directory.listFiles()
                ?: throw IOException("Could not read project folder ${directory.name}.")
            for (child in children) {
                if (Files.isSymbolicLink(child.toPath())) continue
                if (child.name == ".recovery" || child.name == ".git" ||
                    child.name.matches(GENERATED_STAGING_NAME) ||
                    child.name == PROJECT_MARKER || isAtomicWriteArtifact(child.name)
                ) continue
                if (accept(child)) {
                    result += child.relativeTo(projectDirectory).invariantSeparatorsPath
                }
                if (child.isDirectory) visit(child)
            }
        }
        visit(projectDirectory)
        return result.sorted()
    }

    private fun resolveProjectPath(path: String): File = resolveUnder(projectDirectory, path)

    private fun recoveryFile(name: String): File {
        resolveProjectPath(name)
        return File(
            File(projectDirectory, ".recovery"),
            "${UUID.nameUUIDFromBytes(name.toByteArray())}.recovery",
        )
    }

    private fun filesUnder(item: File): List<String> {
        if (Files.isSymbolicLink(item.toPath())) {
            throw IOException("Symbolic links are not supported in project file operations.")
        }
        if (item.isFile) return listOf(item.relativeTo(projectDirectory).invariantSeparatorsPath)
        val children = item.listFiles()
            ?: throw IOException("Could not inspect folder ${item.name} before moving it.")
        return children
            .filter {
                it.name != ".recovery" && it.name != ".git" && !isAtomicWriteArtifact(it.name)
            }
            .flatMap(::filesUnder)
    }

    private fun hasRecovery(item: File): Boolean =
        filesUnder(item).any { recoveryFile(it).exists() }

    private fun canOpenInEditor(name: String): Boolean {
        val recovery = recoveryFile(name)
        val file = if (recovery.isFile) recovery else resolveProjectPath(name)
        return file.isFile && file.length() <= MAX_EDITOR_FILE_BYTES
    }

    private fun readEditorText(file: File, name: String): String {
        if (file.length() > MAX_EDITOR_FILE_BYTES) {
            throw IOException("The file $name exceeds the 4 MiB editor limit.")
        }
        val output = ByteArrayOutputStream(minOf(file.length(), MAX_EDITOR_FILE_BYTES).toInt())
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var totalBytes = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                totalBytes += count
                if (totalBytes > MAX_EDITOR_FILE_BYTES) {
                    throw IOException("The file $name exceeds the 4 MiB editor limit.")
                }
                output.write(buffer, 0, count)
            }
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private fun writeEditorFile(file: File, contents: String, name: String) {
        if (contents.length.toLong() > MAX_EDITOR_FILE_BYTES) {
            throw IOException("The file $name exceeds the 4 MiB editor limit.")
        }
        val bytes = contents.toByteArray(Charsets.UTF_8)
        if (bytes.size.toLong() > MAX_EDITOR_FILE_BYTES) {
            throw IOException("The file $name exceeds the 4 MiB editor limit.")
        }
        writeAtomically(file, bytes)
    }

    private fun resolveUnder(root: File, path: String): File {
        if (path.isBlank() || path.startsWith('/') || path.contains('\\') ||
            path.any { it.code < 32 } ||
            path.split('/').any {
                it.isBlank() || it == "." || it == ".." || it == ".recovery" || it == ".git"
            }
        ) {
            throw IOException("Use a valid project-relative path.")
        }
        val canonicalRoot = root.canonicalFile
        val target = File(canonicalRoot, path).canonicalFile
        if (!target.path.startsWith(canonicalRoot.path + File.separator)) {
            throw IOException("The selected path is outside the project.")
        }
        return target
    }

    private fun validateProjectName(name: String) {
        if (name.isBlank() || name.startsWith(".") || name in setOf(".", "..") ||
            name.contains('/') || name.contains('\\') || name.any { it.code < 32 }
        ) {
            throw IOException("Use a project name without folder separators.")
        }
    }

    private fun validateProjectLocation(location: String) {
        if (location.isBlank()) return
        if (location.startsWith('/') || location.contains('\\') ||
            location.split('/').any {
                it.isBlank() || it == "." || it == ".." || it.startsWith(".") ||
                    it.any { character -> character.code < 32 }
            }
        ) {
            throw IOException("Use a valid folder path inside the app's Projects directory.")
        }
    }

    private fun writeAtomically(target: File, contents: String) {
        writeAtomically(target, contents.toByteArray(Charsets.UTF_8))
    }

    private fun writeAtomically(target: File, contents: ByteArray) {
        val parent = target.parentFile
        if (parent == null || (!parent.exists() && !parent.mkdirs())) {
            throw IOException("Could not create a folder for ${target.name}.")
        }
        val suffix = UUID.randomUUID().toString()
        val temporary = File(parent, ".${target.name}.$suffix.tmp")
        val backup = File(parent, ".${target.name}.$suffix.bak")
        try {
            FileOutputStream(temporary).use { stream ->
                stream.write(contents)
                stream.fd.sync()
            }
            if (target.isFile && !target.copyTo(backup, overwrite = false).exists()) {
                throw IOException("Could not preserve ${target.name} before saving.")
            }
            try {
                Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            if (backup.exists() && !backup.delete()) {
                throw IOException("Saved ${target.name}, but could not remove its recovery copy.")
            }
        } catch (error: Exception) {
            if (!target.exists() && backup.exists() && !backup.renameTo(target)) {
                throw IOException("Saving failed and the previous ${target.name} could not be restored.", error)
            }
            if (error is IOException) throw error
            throw IOException("Could not save ${target.name}.", error)
        } finally {
            if (temporary.exists()) temporary.delete()
            if (backup.exists() && target.exists()) backup.delete()
        }
    }

    @Throws(IOException::class)
    private fun restoreInterruptedWrites(directory: File) {
        val children = directory.listFiles()
            ?: throw IOException("Could not inspect interrupted saves in ${directory.name}.")
        for (child in children) {
            if (Files.isSymbolicLink(child.toPath())) continue
            if (child.isDirectory && child.name.matches(GENERATED_STAGING_NAME)) {
                if (!deleteRecursively(child)) {
                    throw IOException("Could not remove interrupted AI-generated project files.")
                }
                continue
            }
            if (child.isDirectory) {
                if (child.name == ".git" || child.name == ".recovery") continue
                restoreInterruptedWrites(child)
            } else if (isAtomicWriteArtifact(child.name) && child.name.endsWith(".bak")) {
                val originalName = child.name.removePrefix(".").substringBeforeLast('.')
                    .substringBeforeLast('.')
                val original = File(child.parentFile, originalName)
                if (!original.exists()) {
                    if (!child.renameTo(original)) {
                        throw IOException("Could not restore the previous save for $originalName.")
                    }
                } else if (!child.delete()) {
                    throw IOException("Could not remove a completed recovery copy for $originalName.")
                }
            } else if (isAtomicWriteArtifact(child.name) && child.name.endsWith(".tmp")) {
                if (!child.delete()) {
                    throw IOException("Could not remove an incomplete temporary save.")
                }
            }
        }
    }

    private fun cleanupInterruptedImports() {
        val children = projectRoot.listFiles()
            ?: throw IOException("Could not inspect staged project imports.")
        for (child in children) {
            if (child.isDirectory &&
                (child.name.matches(IMPORT_STAGING_NAME) || child.name.matches(GIT_CLONE_STAGING_NAME))
            ) {
                if (!deleteRecursively(child)) {
                    throw IOException("Could not remove an interrupted project import.")
                }
            }
        }
    }

    private fun isAtomicWriteArtifact(name: String): Boolean =
        name.matches(Regex("""^\..+\.[0-9a-fA-F-]{36}\.(tmp|bak)$"""))

    private fun deleteRecursively(file: File): Boolean {
        if (Files.isSymbolicLink(file.toPath())) return file.delete()
        if (file.isDirectory) {
            val children = file.listFiles() ?: return false
            for (child in children) {
                if (!deleteRecursively(child)) return false
            }
        }
        return file.delete()
    }

    private fun projectKey(key: String): String = "${activeProject()}_$key"

    private companion object {
        const val KEY_TABS = "workspace_tabs_json"
        const val KEY_ACTIVE_FILE = "workspace_active_file"
        const val KEY_ACTIVE_PROJECT = "workspace_active_project"
        const val KEY_STARTER_SEEDED = "workspace_starter_seeded"
        const val DEFAULT_PROJECT = "StarterProject"
        private const val PROJECT_MARKER = ".codespace-project"
        private val GENERATED_STAGING_NAME = Regex("\\.ai-[0-9a-f-]{36}\\.generating")
        private val SUPPORTED_PROJECT_LANGUAGES =
            setOf("Other", "Kotlin", "Java", "Python", "HTML/CSS/JavaScript")
        const val MAX_ARCHIVE_ENTRIES = 5_000
        const val MAX_ARCHIVE_ENTRY_BYTES = 32L * 1024 * 1024
        const val MAX_ARCHIVE_TOTAL_BYTES = 128L * 1024 * 1024
        const val MAX_ARCHIVE_PATH_LENGTH = 4_096
        const val MAX_SEARCH_FILE_BYTES = 1L * 1024 * 1024
        const val MAX_SEARCH_TOTAL_BYTES = 16L * 1024 * 1024
        const val MAX_SEARCH_RESULTS = 100
        const val MAX_SEARCH_PREVIEW_LENGTH = 200
        private const val MAX_EDITOR_FILE_BYTES = 4L * 1024 * 1024
        const val MAX_PREVIEW_HTML_BYTES = 1024 * 1024
        const val MAX_PREVIEW_ASSET_BYTES = 2 * 1024 * 1024
        val HTML_EXTENSIONS = setOf("html", "htm")
        val PREVIEW_MIME_TYPES = mapOf(
            "html" to "text/html",
            "htm" to "text/html",
            "css" to "text/css",
            "js" to "text/javascript",
            "mjs" to "text/javascript",
            "json" to "application/json",
            "svg" to "image/svg+xml",
            "png" to "image/png",
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "gif" to "image/gif",
            "webp" to "image/webp",
            "ico" to "image/x-icon",
            "woff" to "font/woff",
            "woff2" to "font/woff2",
            "ttf" to "font/ttf",
            "otf" to "font/otf",
        )
        val IMPORT_STAGING_NAME = Regex("""^\..+-[0-9a-fA-F-]{36}\.importing$""")
        val GIT_CLONE_STAGING_NAME = Regex("""^\..+-[0-9a-fA-F-]{36}\.cloning$""")
    }
}
