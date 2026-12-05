package com.markbruise.codespace

import android.os.Bundle
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.analysis.AsyncIncrementalAnalyzeManager
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.lang.analysis.IncrementalAnalyzeManager.LineTokenizeResult
import io.github.rosemoe.sora.lang.completion.CompletionPublisher
import io.github.rosemoe.sora.lang.completion.CompletionCancelledException
import io.github.rosemoe.sora.lang.completion.SimpleCompletionItem
import io.github.rosemoe.sora.lang.styling.CodeBlock
import io.github.rosemoe.sora.lang.styling.Span
import io.github.rosemoe.sora.lang.styling.SpanFactory
import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.text.ContentReference
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme

enum class StudioFileLanguage(
    val keywords: Set<String>,
    val markup: Boolean = false,
    val supportsBlockComments: Boolean = true,
    val supportsLineComments: Boolean = true,
) {
    HTML(emptySet(), markup = true),
    CSS(setOf("animation", "background", "border", "color", "display", "flex", "font", "grid", "height", "margin", "padding", "position", "width"), supportsLineComments = false),
    JAVASCRIPT(setOf("async", "await", "break", "case", "class", "const", "continue", "default", "else", "export", "extends", "false", "for", "from", "function", "if", "import", "let", "new", "null", "return", "this", "throw", "true", "try", "typeof", "var", "while")),
    TYPESCRIPT(setOf("as", "async", "await", "boolean", "break", "case", "class", "const", "continue", "default", "else", "enum", "export", "extends", "false", "for", "from", "function", "if", "implements", "import", "interface", "let", "new", "null", "number", "private", "protected", "public", "return", "string", "this", "throw", "true", "try", "type", "typeof", "var", "void", "while")),
    JSON(emptySet(), supportsBlockComments = false, supportsLineComments = false),
    MARKDOWN(emptySet(), supportsBlockComments = false, supportsLineComments = false),
    XML(emptySet(), markup = true),
    KOTLIN(setOf("as", "break", "by", "class", "companion", "const", "constructor", "continue", "data", "else", "enum", "false", "for", "fun", "if", "import", "in", "interface", "is", "it", "lateinit", "null", "object", "open", "override", "package", "private", "protected", "public", "return", "sealed", "super", "this", "throw", "true", "try", "typealias", "val", "var", "when", "while")),
    PYTHON(setOf("and", "as", "assert", "async", "await", "break", "class", "continue", "def", "del", "elif", "else", "except", "False", "finally", "for", "from", "global", "if", "import", "in", "is", "lambda", "None", "nonlocal", "not", "or", "pass", "raise", "return", "True", "try", "while", "with", "yield"), supportsBlockComments = false),
    JAVA(setOf("abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const", "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float", "for", "if", "implements", "import", "instanceof", "int", "interface", "long", "native", "new", "package", "private", "protected", "public", "return", "short", "static", "super", "switch", "synchronized", "this", "throw", "throws", "try", "void", "volatile", "while")),
    C(setOf("auto", "break", "case", "char", "const", "continue", "default", "do", "double", "else", "enum", "extern", "float", "for", "goto", "if", "inline", "int", "long", "register", "restrict", "return", "short", "signed", "sizeof", "static", "struct", "switch", "typedef", "union", "unsigned", "void", "volatile", "while")),
    CPP(setOf("alignas", "alignof", "auto", "bool", "break", "case", "catch", "char", "class", "const", "constexpr", "continue", "decltype", "default", "delete", "do", "double", "else", "enum", "explicit", "export", "extern", "false", "float", "for", "friend", "if", "inline", "int", "long", "namespace", "new", "nullptr", "operator", "private", "protected", "public", "return", "short", "signed", "sizeof", "static", "struct", "switch", "template", "this", "throw", "true", "try", "typedef", "typename", "union", "unsigned", "using", "virtual", "void", "volatile", "while")),
    PHP(setOf("abstract", "and", "array", "as", "break", "callable", "case", "catch", "class", "clone", "const", "continue", "declare", "default", "do", "echo", "else", "elseif", "endfor", "endforeach", "extends", "final", "for", "foreach", "function", "if", "implements", "include", "instanceof", "interface", "namespace", "new", "or", "private", "protected", "public", "require", "return", "static", "switch", "throw", "trait", "try", "use", "var", "while", "xor")),
    PLAIN_TEXT(emptySet(), supportsBlockComments = false, supportsLineComments = false);

    companion object {
        fun fromFileName(fileName: String): StudioFileLanguage =
            when (fileName.substringAfterLast('.', "").lowercase()) {
                "html", "htm" -> HTML
                "css" -> CSS
                "js", "mjs", "cjs" -> JAVASCRIPT
                "ts", "mts", "cts" -> TYPESCRIPT
                "json" -> JSON
                "md", "markdown" -> MARKDOWN
                "xml", "svg" -> XML
                "kt", "kts" -> KOTLIN
                "py", "pyw" -> PYTHON
                "java" -> JAVA
                "c", "h" -> C
                "cc", "cpp", "cxx", "hpp", "hh", "hxx" -> CPP
                "php", "phtml" -> PHP
                else -> PLAIN_TEXT
            }
    }
}

internal class StudioCodeLanguage(
    private val fileLanguage: StudioFileLanguage,
    private val fileName: String = "",
    private val provider: LanguageIntelligenceProvider = LocalLanguageIntelligenceProvider,
    private val symbolIndex: ProjectSymbolIndexRef = ProjectSymbolIndexRef(),
) : EmptyLanguage() {
    private val analyzer = StudioAnalyzeManager(fileLanguage)
    private val completionRequests = CompletionRequestGate()
    @Volatile
    private var destroyed = false

    override fun getAnalyzeManager(): AnalyzeManager = analyzer

    override fun requireAutoComplete(
        content: ContentReference,
        position: CharPosition,
        publisher: CompletionPublisher,
        extraArguments: Bundle,
    ) {
        val request = completionRequests.begin()
        try {
            Thread.sleep(COMPLETION_DEBOUNCE_MILLIS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw CompletionCancelledException()
        }
        if (!completionRequests.isCurrent(request) || destroyed) {
            throw CompletionCancelledException()
        }

        val line = content.getLine(position.line)
        val prefixLength = completionPrefixLength(line, position.column)
        val requestContext = CompletionRequest(
            file = fileName,
            language = fileLanguage,
            currentLine = line,
            line = position.line,
            column = position.column,
            symbolIndex = symbolIndex.value,
        )
        provider.completions(requestContext).forEach { candidate ->
            publisher.addItem(
                SimpleCompletionItem(prefixLength, candidate.insertText)
                    .label(candidate.label)
                    .desc(candidate.detail),
            )
        }
    }

    override fun destroy() {
        destroyed = true
        analyzer.destroy()
    }

    private class StudioAnalyzeManager(
        private val language: StudioFileLanguage,
    ) : AsyncIncrementalAnalyzeManager<CommentState, Span>() {
        override fun getInitialState() = CommentState()

        override fun stateEquals(state: CommentState?, another: CommentState?): Boolean =
            state?.inBlockComment == another?.inBlockComment

        override fun tokenizeLine(
            line: CharSequence,
            state: CommentState,
            lineIndex: Int,
        ): LineTokenizeResult<CommentState, Span> {
            val spans = mutableListOf<Span>()
            var inComment = state.inBlockComment
            var index = 0
            while (index < line.length) {
                val start = index
                val style = when {
                    inComment -> {
                        val close = if (language.markup) "-->" else "*/"
                        val end = line.indexOf(close, index)
                        if (end < 0) {
                            index = line.length
                        } else {
                            index = end + close.length
                            inComment = false
                        }
                        EditorColorScheme.COMMENT
                    }
                    language.markup && line.startsWith("<!--", index) -> {
                        val end = line.indexOf("-->", index + 4)
                        if (end < 0) {
                            inComment = true
                            index = line.length
                        } else {
                            index = end + 3
                        }
                        EditorColorScheme.COMMENT
                    }
                    language.supportsBlockComments && line.startsWith("/*", index) -> {
                        val end = line.indexOf("*/", index + 2)
                        if (end < 0) {
                            inComment = true
                            index = line.length
                        } else {
                            index = end + 2
                        }
                        EditorColorScheme.COMMENT
                    }
                    !language.markup && language.supportsLineComments &&
                        (line.startsWith("//", index) ||
                            (language in setOf(StudioFileLanguage.PYTHON, StudioFileLanguage.PHP) && line[index] == '#')) -> {
                        index = line.length
                        EditorColorScheme.COMMENT
                    }
                    line[index] == '"' || line[index] == '\'' || line[index] == '`' -> {
                        val quote = line[index++]
                        var escaped = false
                        while (index < line.length) {
                            val char = line[index++]
                            if (char == quote && !escaped) break
                            escaped = char == '\\' && !escaped
                            if (char != '\\') escaped = false
                        }
                        EditorColorScheme.LITERAL
                    }
                    language.markup && (line[index] == '<' || line[index] == '>' || line[index] == '/') -> {
                        index++
                        EditorColorScheme.OPERATOR
                    }
                    language.markup && line[index].isLetter() -> {
                        index++
                        while (index < line.length &&
                            (line[index].isLetterOrDigit() || line[index] in setOf('-', '_', ':', '.'))
                        ) index++
                        val previous = if (start > 0) line[start - 1] else '\u0000'
                        if (previous == '<' || previous == '/') {
                            EditorColorScheme.HTML_TAG
                        } else {
                            EditorColorScheme.ATTRIBUTE_NAME
                        }
                    }
                    line[index].isDigit() -> {
                        index++
                        while (index < line.length &&
                            (line[index].isLetterOrDigit() || line[index] in setOf('.', '_'))
                        ) index++
                        EditorColorScheme.LITERAL
                    }
                    line[index].isLetter() || line[index] == '_' || line[index] == '$' -> {
                        index++
                        while (index < line.length &&
                            (line[index].isLetterOrDigit() || line[index] == '_' || line[index] == '$')
                        ) index++
                        if (line.subSequence(start, index).toString() in language.keywords) {
                            EditorColorScheme.KEYWORD
                        } else {
                            EditorColorScheme.TEXT_NORMAL
                        }
                    }
                    else -> {
                        index++
                        EditorColorScheme.OPERATOR
                    }
                }
                spans += SpanFactory.obtainNoExt(start, TextStyle.makeStyle(style))
            }
            if (spans.isEmpty()) {
                spans += SpanFactory.obtainNoExt(0, TextStyle.makeStyle(EditorColorScheme.TEXT_NORMAL))
            }
            return LineTokenizeResult(CommentState(inComment), spans, spans)
        }

        override fun generateSpansForLine(
            lineResult: LineTokenizeResult<CommentState, Span>,
        ): List<Span> = lineResult.tokens

        override fun computeBlocks(
            text: Content,
            delegate: AsyncIncrementalAnalyzeManager<CommentState, Span>.CodeBlockAnalyzeDelegate,
        ): List<CodeBlock> = emptyList()
    }

    private data class CommentState(val inBlockComment: Boolean = false)

    private companion object {
        const val COMPLETION_DEBOUNCE_MILLIS = 90L
    }
}
