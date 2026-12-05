package com.markbruise.codespace

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

internal enum class ProjectSymbolKind { CLASS, FUNCTION, VARIABLE, IMPORT }

internal data class ProjectSymbol(
    val name: String,
    val kind: ProjectSymbolKind,
    val file: String,
    val line: Int,
    val column: Int,
    val signature: String,
)

internal data class SymbolReference(
    val name: String,
    val file: String,
    val line: Int,
    val column: Int,
    val preview: String,
)

internal data class SymbolReferenceSearch(
    val results: List<SymbolReference>,
    val truncated: Boolean,
)

internal data class SymbolDocumentation(
    val name: String,
    val signature: String,
    val file: String,
    val line: Int,
    val description: String,
)

internal data class SymbolRenameResult(
    val sources: Map<String, String>,
    val occurrences: Int,
    val error: String? = null,
)

internal data class ProjectSymbolIndex(
    val sources: Map<String, String>,
    val symbols: List<ProjectSymbol>,
    val truncated: Boolean = false,
) {
    companion object {
        fun build(sources: Map<String, String>): ProjectSymbolIndex {
            val symbols = mutableListOf<ProjectSymbol>()
            var truncated = false
            for ((file, source) in sources.toSortedMap()) {
                val remaining = MAX_PROJECT_SYMBOLS - symbols.size
                if (remaining <= 0) {
                    if (indexFileSymbols(file, source, maximum = 1).isNotEmpty()) {
                        truncated = true
                        break
                    }
                    continue
                }
                val fileSymbols = indexFileSymbols(file, source, remaining + 1)
                if (fileSymbols.size > remaining) {
                    symbols.addAll(fileSymbols.take(remaining))
                    truncated = true
                    break
                }
                symbols.addAll(fileSymbols)
            }
            symbols.sortWith(compareBy<ProjectSymbol> { it.name.lowercase() }.thenBy { it.file }.thenBy { it.line })
            return ProjectSymbolIndex(sources.toMap(), symbols, truncated)
        }
    }
}

private const val MAX_PROJECT_SYMBOLS = 20_000
private const val MAX_SYMBOL_NAME_LENGTH = 256

internal data class BoundedProjectSources(
    val sources: Map<String, String>,
    val truncated: Boolean,
)

internal fun boundProjectSources(
    diskSources: Map<String, String>,
    openBuffers: Map<String, String>,
): BoundedProjectSources {
    val candidates = buildList {
        addAll(openBuffers.toSortedMap().entries)
        addAll(diskSources.filterKeys { it !in openBuffers }.toSortedMap().entries)
    }
    val sources = linkedMapOf<String, String>()
    var totalBytes = 0L
    var truncated = candidates.size > MAX_PROJECT_INTELLIGENCE_FILES
    for ((file, source) in candidates) {
        if (sources.size >= MAX_PROJECT_INTELLIGENCE_FILES) {
            truncated = true
            break
        }
        if (source.length > MAX_PROJECT_INTELLIGENCE_FILE_BYTES) {
            truncated = true
            continue
        }
        val byteSize = source.toByteArray(Charsets.UTF_8).size
        if (byteSize > MAX_PROJECT_INTELLIGENCE_FILE_BYTES ||
            totalBytes + byteSize > MAX_PROJECT_INTELLIGENCE_TOTAL_BYTES
        ) {
            truncated = true
            continue
        }
        sources[file] = source
        totalBytes += byteSize
    }
    return BoundedProjectSources(sources, truncated)
}

internal class ProjectSymbolIndexRef(
    @Volatile var value: ProjectSymbolIndex = ProjectSymbolIndex.build(emptyMap()),
)

internal data class CompletionRequest(
    val file: String,
    val language: StudioFileLanguage,
    val currentLine: String,
    val line: Int,
    val column: Int,
    val symbolIndex: ProjectSymbolIndex,
)

internal data class CompletionCandidate(
    val label: String,
    val insertText: String = label,
    val detail: String = "",
    val kind: ProjectSymbolKind? = null,
)

internal interface LanguageIntelligenceProvider {
    fun completions(request: CompletionRequest): List<CompletionCandidate>

    fun definitions(name: String, index: ProjectSymbolIndex): List<ProjectSymbol>

    fun references(name: String, index: ProjectSymbolIndex): SymbolReferenceSearch

    fun diagnostics(files: Map<String, String>): List<ProjectDiagnostic>
}

internal data class LanguageServerError(val code: Int, val message: String)

internal data class LanguageServerResponse(
    val requestId: String,
    val result: org.json.JSONObject?,
    val error: LanguageServerError?,
)

internal interface LanguageServerProtocolClient {
    suspend fun initialize(requestId: String, rootUri: String): LanguageServerResponse

    suspend fun request(
        requestId: String,
        method: String,
        parameters: org.json.JSONObject?,
    ): LanguageServerResponse

    suspend fun cancel(requestId: String)

    suspend fun shutdown()
}

internal class CompletionRequestGate {
    private val requestSequence = AtomicLong()

    fun begin(): Long = requestSequence.incrementAndGet()

    fun isCurrent(request: Long): Boolean = requestSequence.get() == request
}

internal object LocalLanguageIntelligenceProvider : LanguageIntelligenceProvider {
    override fun completions(request: CompletionRequest): List<CompletionCandidate> {
        val line = request.currentLine
        val prefix = line.take(request.column.coerceIn(0, line.length))
            .takeLastWhile(::isIdentifierCharacter)
        if (prefix.length > MAX_SYMBOL_NAME_LENGTH) return emptyList()
        val beforePrefix = line.take((request.column - prefix.length).coerceAtLeast(0))
        val context = when {
            Regex("""^\s*(?:import|from|package)\b""").containsMatchIn(line) -> CompletionContext.IMPORT
            beforePrefix.endsWith('.') -> CompletionContext.MEMBER
            else -> CompletionContext.GENERAL
        }
        if (prefix.isEmpty() && context == CompletionContext.GENERAL) return emptyList()

        val candidates = linkedMapOf<String, CompletionCandidate>()
        val indexed = request.symbolIndex.symbols.asSequence()
            .filter { it.file != request.file || it.line != request.line + 1 }
            .filter { it.name.startsWith(prefix, ignoreCase = true) }
            .filter {
                when (context) {
                    CompletionContext.GENERAL -> true
                    CompletionContext.IMPORT -> it.kind == ProjectSymbolKind.IMPORT ||
                        it.kind == ProjectSymbolKind.CLASS
                    CompletionContext.MEMBER -> it.kind == ProjectSymbolKind.FUNCTION ||
                        it.kind == ProjectSymbolKind.VARIABLE
                }
            }
            .sortedWith(
                compareBy<ProjectSymbol> { !it.name.startsWith(prefix) }
                    .thenBy { it.name.length }
                    .thenBy { it.kind.ordinal }
                    .thenBy { it.name.lowercase() },
            )
            .map { CompletionCandidate(it.name, detail = "${it.kind.name.lowercase()} · ${it.file}:${it.line}", kind = it.kind) }
        indexed.forEach { candidates.putIfAbsent(it.label.lowercase(), it) }

        if (context == CompletionContext.GENERAL) {
            (request.language.keywords + languageBuiltins(request.language)).asSequence()
                .filter { it.startsWith(prefix, ignoreCase = true) }
                .sortedBy { it.lowercase() }
                .forEach { suggestion ->
                    candidates.putIfAbsent(
                        suggestion.lowercase(),
                        CompletionCandidate(suggestion, detail = if (suggestion in request.language.keywords) "keyword" else "built-in"),
                    )
                }
        }
        return candidates.values.take(MAX_COMPLETION_ITEMS)
    }

    override fun definitions(name: String, index: ProjectSymbolIndex): List<ProjectSymbol> =
        index.symbols.filter { it.name == name }
            .sortedWith(
                compareBy<ProjectSymbol> { it.kind == ProjectSymbolKind.IMPORT }
                    .thenBy { it.file }
                    .thenBy { it.line },
            )

    override fun references(name: String, index: ProjectSymbolIndex): SymbolReferenceSearch {
        if (!isIdentifier(name)) return SymbolReferenceSearch(emptyList(), truncated = false)
        val pattern = Regex("""(?<![\p{L}\p{N}_$])${Regex.escape(name)}(?![\p{L}\p{N}_$])""")
        val results = mutableListOf<SymbolReference>()
        var truncated = false
        referenceSearch@ for ((file, source) in index.sources.toSortedMap()) {
            for ((lineIndex, line) in source.lineSequence().withIndex()) {
                for (match in pattern.findAll(line)) {
                    if (results.size >= MAX_REFERENCE_RESULTS) {
                        truncated = true
                        break@referenceSearch
                    }
                    results += SymbolReference(
                        name,
                        file,
                        lineIndex + 1,
                        match.range.first + 1,
                        line.trim().take(MAX_REFERENCE_PREVIEW),
                    )
                }
            }
        }
        return SymbolReferenceSearch(results, truncated)
    }

    override fun diagnostics(files: Map<String, String>): List<ProjectDiagnostic> =
        ProjectDiagnostics.analyzeAll(files)

    private enum class CompletionContext { GENERAL, IMPORT, MEMBER }

    private fun isIdentifier(name: String): Boolean =
        name.length <= MAX_SYMBOL_NAME_LENGTH &&
            name.isNotEmpty() && (name.first().isLetter() || name.first() == '_' || name.first() == '$') &&
            name.all(::isIdentifierCharacter)

    private fun isIdentifierCharacter(char: Char): Boolean = char.isLetterOrDigit() || char == '_' || char == '$'

    private const val MAX_COMPLETION_ITEMS = 64
    private const val MAX_REFERENCE_PREVIEW = 180
    private const val MAX_REFERENCE_RESULTS = 500
}

private fun indexFileSymbols(file: String, source: String, maximum: Int): List<ProjectSymbol> {
    val language = StudioFileLanguage.fromFileName(file)
    val result = mutableListOf<ProjectSymbol>()
    val patterns = symbolDeclarationPatterns(language)
    source.lineSequence().forEachIndexed { index, line ->
        val declaration = patterns.firstNotNullOfOrNull { pattern ->
            pattern.regex.find(line)?.let { pattern.kind to it }
        } ?: return@forEachIndexed
        val (kind, match) = declaration
        val name = match.groupValues[1]
        if (name.isBlank()) return@forEachIndexed
        val nameColumn = match.groups[1]?.range?.first ?: match.range.first
        result += ProjectSymbol(
            name = name,
            kind = kind,
            file = file,
            line = index + 1,
            column = nameColumn + 1,
            signature = line.trim().take(180),
        )
        if (result.size >= maximum) return result
    }
    return result
}

private data class SymbolDeclarationPattern(val kind: ProjectSymbolKind, val regex: Regex)

private fun symbolDeclarationPatterns(language: StudioFileLanguage): List<SymbolDeclarationPattern> {
    val identifier = "[A-Za-z_$][\\w$]*"
    val patterns = mutableListOf<SymbolDeclarationPattern>()
    fun add(kind: ProjectSymbolKind, pattern: String) {
        patterns += SymbolDeclarationPattern(kind, Regex(pattern))
    }
    when (language) {
        StudioFileLanguage.KOTLIN -> {
            add(ProjectSymbolKind.CLASS, """\b(?:class|interface|object|enum\s+class|typealias)\s+($identifier)""")
            add(ProjectSymbolKind.FUNCTION, """\bfun\s+(?:<[^>]+>\s*)?(?:$identifier\.)?($identifier)\s*\(""")
            add(ProjectSymbolKind.VARIABLE, """\b(?:val|var)\s+($identifier)""")
            add(ProjectSymbolKind.IMPORT, """^\s*import\s+.*\bas\s+($identifier)\s*$""")
            add(ProjectSymbolKind.IMPORT, """^\s*import\s+.*\.($identifier)\s*$""")
        }
        StudioFileLanguage.PYTHON -> {
            add(ProjectSymbolKind.CLASS, """^\s*class\s+([A-Za-z_]\w*)""")
            add(ProjectSymbolKind.FUNCTION, """^\s*(?:async\s+)?def\s+([A-Za-z_]\w*)\s*\(""")
            add(ProjectSymbolKind.VARIABLE, """^\s*([A-Za-z_]\w*)\s*=""")
            add(ProjectSymbolKind.IMPORT, """^\s*import\s+(?:.*\s+as\s+)?([A-Za-z_]\w*)""")
            add(ProjectSymbolKind.IMPORT, """^\s*from\s+\S+\s+import\s+(?:.*\s+as\s+)?([A-Za-z_]\w*)""")
        }
        StudioFileLanguage.JAVA -> {
            add(ProjectSymbolKind.CLASS, """\b(?:class|interface|enum|record)\s+($identifier)""")
            add(ProjectSymbolKind.FUNCTION, """^\s*(?:(?:public|protected|private|static|final|abstract|synchronized|native)\s+)*(?:<[^>]+>\s*)?[\w.$<>?]+(?:\[\])*\s+($identifier)\s*\(""")
            add(ProjectSymbolKind.VARIABLE, """\b(?:final\s+)?(?:var|boolean|byte|short|int|long|char|float|double|String|[A-Z]\w*(?:<[^>]+>)?)\s+($identifier)\s*(?:=|;)""")
            add(ProjectSymbolKind.IMPORT, """^\s*import\s+(?:static\s+)?[\w.]+\.(\w+)\s*;""")
        }
        StudioFileLanguage.JAVASCRIPT, StudioFileLanguage.TYPESCRIPT -> {
            add(ProjectSymbolKind.CLASS, """\b(?:class|interface|enum|type)\s+($identifier)""")
            add(ProjectSymbolKind.FUNCTION, """\bfunction\s+($identifier)\s*\(""")
            add(ProjectSymbolKind.FUNCTION, """\b(?:const|let|var)\s+($identifier)\s*=\s*(?:async\s+)?(?:\([^)]*\)|$identifier)\s*=>""")
            add(ProjectSymbolKind.FUNCTION, """\b(?:const|let|var)\s+($identifier)\s*=\s*(?:async\s+)?function\b""")
            add(ProjectSymbolKind.VARIABLE, """\b(?:const|let|var)\s+($identifier)""")
            add(ProjectSymbolKind.IMPORT, """^\s*import\s+($identifier)\s+from\b""")
            add(ProjectSymbolKind.IMPORT, """^\s*import\s+\{\s*(?:$identifier\s+as\s+)?($identifier)\s*}(?:\s+from\b.*)?""")
        }
        StudioFileLanguage.PHP, StudioFileLanguage.C, StudioFileLanguage.CPP -> {
            add(ProjectSymbolKind.CLASS, """\b(?:class|interface|struct|enum|type)\s+($identifier)""")
            add(ProjectSymbolKind.FUNCTION, """\b(?:function|fn)\s+($identifier)\s*\(""")
            add(ProjectSymbolKind.FUNCTION, """^\s*(?:export\s+)?(?:static\s+)?(?:[\w.$<>?]+\s+)+($identifier)\s*\(""")
            add(ProjectSymbolKind.VARIABLE, """\b(?:const|let|var)\s+($identifier)""")
            add(ProjectSymbolKind.VARIABLE, """^\s*(?:public|private|protected|static|final|readonly|const|unsigned|long|short|int|char|bool|float|double|auto|String|boolean|[A-Z]\w*(?:<[^>]+>)?)\s+($identifier)\s*(?:=|;)""")
            add(ProjectSymbolKind.IMPORT, """^\s*import\s+($identifier)\s+from\b""")
            add(ProjectSymbolKind.IMPORT, """^\s*import\s+\{\s*(?:$identifier\s+as\s+)?($identifier)\s*}(?:\s+from\b.*)?""")
            add(ProjectSymbolKind.IMPORT, """^\s*(?:import|use)\s+.*\.($identifier)\s*;?\s*$""")
        }
        else -> Unit
    }
    return patterns
}

internal fun definitionTarget(
    name: String,
    index: ProjectSymbolIndex,
    provider: LanguageIntelligenceProvider = LocalLanguageIntelligenceProvider,
    currentFile: String? = null,
): SymbolReference? {
    val definitions = provider.definitions(name, index)
    val symbol = definitions.firstOrNull() ?: return null
    val best = definitions.minWithOrNull(
        compareBy<ProjectSymbol> { it.kind == ProjectSymbolKind.IMPORT }
            .thenBy { it.file != currentFile }
            .thenBy { it.file }
            .thenBy { it.line },
    ) ?: symbol
    return SymbolReference(name, best.file, best.line, best.column, best.signature)
}

internal fun symbolDocumentation(
    name: String,
    index: ProjectSymbolIndex,
    currentFile: String? = null,
): SymbolDocumentation? {
    val target = definitionTarget(name, index, currentFile = currentFile) ?: return null
    val source = index.sources[target.file] ?: return null
    val lines = source.split('\n')
    val before = lines.take((target.line - 1).coerceAtLeast(0))
    val comments = before.takeLastWhile { line ->
        val trimmed = line.trim()
        trimmed.startsWith("//") || trimmed.startsWith("#") ||
            trimmed.startsWith("*") || trimmed.startsWith("/*")
    }.map { line ->
        line.trim().removePrefix("/**").removePrefix("/*").removePrefix("*/")
            .removePrefix("*").removePrefix("//").removePrefix("#").trim()
    }.filter(String::isNotBlank).joinToString("\n").take(MAX_DOCUMENTATION_LENGTH)
    return SymbolDocumentation(
        name = name,
        signature = target.preview,
        file = target.file,
        line = target.line,
        description = comments.ifBlank { "No documentation comment is available for this symbol." },
    )
}

internal fun renameSymbolSources(
    oldName: String,
    newName: String,
    index: ProjectSymbolIndex,
): SymbolRenameResult {
    if (!isIdentifierName(oldName)) {
        return SymbolRenameResult(emptyMap(), 0, "The selected symbol name is not a valid identifier.")
    }
    if (!isIdentifierName(newName)) {
        return SymbolRenameResult(emptyMap(), 0, "Enter a valid identifier name.")
    }
    if (index.truncated) {
        return SymbolRenameResult(emptyMap(), 0, "Rename is unavailable because the symbol index is incomplete.")
    }
    if (oldName == newName) return SymbolRenameResult(index.sources, 0)
    if (index.symbols.any { it.name == newName }) {
        return SymbolRenameResult(emptyMap(), 0, "\"$newName\" is already declared in the indexed project.")
    }
    if (index.symbols.none { it.name == oldName }) {
        return SymbolRenameResult(emptyMap(), 0, "\"$oldName\" has no indexed declaration.")
    }
    val pattern = Regex("""(?<![\p{L}\p{N}_$])${Regex.escape(oldName)}(?![\p{L}\p{N}_$])""")
    var occurrences = 0
    val renamed = index.sources.mapValues { (_, source) ->
        pattern.replace(source) {
            occurrences++
            newName
        }
    }
    return SymbolRenameResult(renamed, occurrences)
}

private fun isIdentifierName(name: String): Boolean =
    name.length in 1..MAX_SYMBOL_NAME_LENGTH &&
        (name.first().isLetter() || name.first() == '_' || name.first() == '$') &&
        name.all { it.isLetterOrDigit() || it == '_' || it == '$' }

private fun languageBuiltins(language: StudioFileLanguage): Set<String> = when (language) {
    StudioFileLanguage.KOTLIN -> setOf("println", "print", "require", "check", "listOf", "mapOf", "setOf", "mutableListOf", "TODO")
    StudioFileLanguage.JAVA -> setOf("String", "System", "Integer", "List", "Map", "Set", "ArrayList", "HashMap", "Objects")
    StudioFileLanguage.JAVASCRIPT -> setOf("console", "Promise", "Array", "Object", "Map", "Set", "JSON", "Math", "Date", "Error", "fetch")
    StudioFileLanguage.TYPESCRIPT -> setOf("console", "Promise", "Array", "Object", "Map", "Set", "JSON", "Math", "Date", "Error", "fetch")
    StudioFileLanguage.PYTHON -> setOf("print", "len", "range", "str", "int", "float", "list", "dict", "set", "tuple", "enumerate", "zip", "isinstance")
    else -> emptySet()
}

private const val MAX_DOCUMENTATION_LENGTH = 2_000

internal class SymbolIndexScheduler(
    private val scope: CoroutineScope,
    private val debounceMillis: Long = 120,
    private val onIndex: (ProjectSymbolIndex) -> Unit,
) {
    private var pending: Job? = null
    private var generation = 0L

    fun schedule(sources: Map<String, String>) {
        val snapshot = sources.toMap()
        val request = ++generation
        pending?.cancel()
        pending = scope.launch {
            delay(debounceMillis)
            val index = withContext(Dispatchers.Default) { ProjectSymbolIndex.build(snapshot) }
            if (request == generation) onIndex(index)
        }
    }

    fun cancel() {
        generation++
        pending?.cancel()
        pending = null
    }
}

internal fun identifierAt(source: String, lineIndex: Int, column: Int): String? {
    val line = source.lineSequence().drop(lineIndex).firstOrNull() ?: return null
    val safeColumn = column.coerceIn(0, line.length)
    val cursorIndex = when {
        safeColumn < line.length && isIdentifierPart(line[safeColumn]) -> safeColumn
        safeColumn > 0 && isIdentifierPart(line[safeColumn - 1]) &&
            (safeColumn == line.length || !isIdentifierPart(line[safeColumn])) -> safeColumn - 1
        else -> return null
    }
    val start = (cursorIndex downTo 0).firstOrNull { !isIdentifierPart(line[it]) }?.plus(1) ?: 0
    val end = (cursorIndex until line.length).firstOrNull { !isIdentifierPart(line[it]) } ?: line.length
    return line.substring(start, end).takeIf {
        it.isNotBlank() && it.length <= MAX_SYMBOL_NAME_LENGTH
    }
}

internal fun completionPrefixLength(line: String, column: Int): Int =
    line.take(column.coerceIn(0, line.length)).takeLastWhile {
        it.isLetterOrDigit() || it == '_' || it == '$'
    }.length

private fun isIdentifierPart(char: Char): Boolean = char.isLetterOrDigit() || char == '_' || char == '$'
