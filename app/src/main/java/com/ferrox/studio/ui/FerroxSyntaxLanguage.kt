package com.ferrox.studio.ui

import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.lang.styling.MappedSpans
import io.github.rosemoe.sora.lang.styling.Styles
import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.lang.util.BaseAnalyzeManager
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private object SyntaxWordSets {
    val CODE_KEYWORDS = setOf(
        "fn", "let", "mut", "pub", "struct", "enum", "impl", "trait", "match", "use", "mod",
        "crate", "where", "async", "await", "move", "ref", "self", "super", "type", "const", "static",
        "fun", "val", "var", "class", "interface", "object", "package", "import", "override", "data",
        "sealed", "suspend", "companion", "when", "is", "in", "as", "return", "if", "else", "for",
        "while", "do", "break", "continue", "try", "catch", "finally", "throw", "new", "void",
        "public", "private", "protected", "internal", "open", "abstract", "final", "extends",
        "implements", "function", "export", "default", "from", "switch", "case", "def", "lambda",
        "with", "yield", "pass", "elif", "except", "raise", "true", "false", "null", "nil", "None",
        "True", "False", "this", "typeof", "instanceof", "sizeof", "typedef", "include", "define",
        "fi", "then", "esac", "done", "local", "echo", "exit"
    )

    val TYPE_WORDS = setOf(
        "String", "Int", "Long", "Float", "Double", "Boolean", "Unit", "Any", "List", "Map", "Set",
        "Result", "Option", "Vec", "Path", "PathBuf", "File", "Context", "Modifier", "Color",
        "usize", "isize", "u8", "u16", "u32", "u64", "i8", "i16", "i32", "i64", "f32", "f64", "bool",
        "str", "char", "int", "float", "double", "boolean", "void", "number", "string", "any",
        "Promise", "Array", "Record", "Composable"
    )
}

class FerroxSyntaxLanguage(private val fileExtension: String) : EmptyLanguage() {
    private val manager = FerroxAnalyzeManager(fileExtension.lowercase())

    override fun getAnalyzeManager(): AnalyzeManager = manager
}

private class FerroxAnalyzeManager(private val ext: String) : BaseAnalyzeManager() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var pendingJob: Job? = null

    private val isMarkup = ext in setOf("html", "htm", "xml", "svg")
    private val isHashComment = ext in setOf("py", "sh", "bash", "zsh", "toml", "yaml", "yml", "rb")
    private val isMarkdown = ext in setOf("md", "markdown")
    private val isCss = ext in setOf("css", "scss")

    override fun insert(start: CharPosition, end: CharPosition, insertedContent: CharSequence) {
        scheduleAnalyze(75L)
    }

    override fun delete(start: CharPosition, end: CharPosition, deletedContent: CharSequence) {
        scheduleAnalyze(75L)
    }

    override fun rerun() {
        scheduleAnalyze(0L)
    }

    override fun destroy() {
        pendingJob?.cancel()
        scope.cancel()
        super.destroy()
    }

    private fun scheduleAnalyze(delayMs: Long) {
        pendingJob?.cancel()
        pendingJob = scope.launch {
            if (delayMs > 0) delay(delayMs)
            val ref = contentRef ?: return@launch
            val rcv = receiver ?: return@launch

            val result = runCatching {
                val linesCount = ref.lineCount.coerceAtMost(4000)
                val builder = MappedSpans.Builder(linesCount.coerceAtLeast(16))
                var inBlockComment = false

                for (lineIdx in 0 until linesCount) {
                    if (!isActive) return@runCatching null
                    val line = ref.getLine(lineIdx)
                    inBlockComment = tokenizeLine(lineIdx, line, builder, inBlockComment)
                }
                val lastLine = (linesCount - 1).coerceAtLeast(0)
                builder.determine(lastLine)
                builder.addNormalIfNull()
                Styles(builder.build())
            }.getOrNull()

            if (result != null && isActive) {
                rcv.setStyles(this@FerroxAnalyzeManager, result)
            }
        }
    }

    private fun emit(builder: MappedSpans.Builder, line: Int, col: Int, colorId: Int) {
        builder.addIfNeeded(line, col, TextStyle.makeStyle(colorId))
    }

    private fun tokenizeLine(
        lineIdx: Int,
        line: String,
        builder: MappedSpans.Builder,
        startInBlockComment: Boolean
    ): Boolean {
        val len = line.length
        if (len == 0) return startInBlockComment

        var i = 0
        var inBlock = startInBlockComment

        if (!inBlock && (line[0] == ' ' || line[0] == '\t')) {
            emit(builder, lineIdx, 0, EditorColorScheme.TEXT_NORMAL)
        }

        if (isMarkdown) {
            val trimmed = line.trimStart()
            when {
                trimmed.startsWith("#") -> {
                    emit(builder, lineIdx, 0, EditorColorScheme.KEYWORD)
                    return false
                }
                trimmed.startsWith("```") -> {
                    emit(builder, lineIdx, 0, EditorColorScheme.FUNCTION_NAME)
                    return false
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("> ") -> {
                    emit(builder, lineIdx, 0, EditorColorScheme.OPERATOR)
                    val idxAfter = line.indexOf(trimmed[0]) + 1
                    if (idxAfter < len) emit(builder, lineIdx, idxAfter, EditorColorScheme.TEXT_NORMAL)
                    return false
                }
            }
        }

        while (i < len) {
            if (inBlock) {
                emit(builder, lineIdx, i, EditorColorScheme.COMMENT)
                val endIdx = if (isMarkup) line.indexOf("-->", i) else line.indexOf("*/", i)
                if (endIdx >= 0) {
                    val step = if (isMarkup) 3 else 2
                    i = endIdx + step
                    inBlock = false
                    continue
                } else {
                    return true
                }
            }

            val ch = line[i]

            // Whitespace
            if (ch == ' ' || ch == '\t') {
                i++
                continue
            }

            // Comments
            if (isMarkup && line.startsWith("<!--", i)) {
                emit(builder, lineIdx, i, EditorColorScheme.COMMENT)
                val close = line.indexOf("-->", i + 4)
                if (close >= 0) {
                    i = close + 3
                    continue
                } else {
                    return true
                }
            }
            if (!isMarkup && ch == '/' && i + 1 < len && line[i + 1] == '/') {
                emit(builder, lineIdx, i, EditorColorScheme.COMMENT)
                return false
            }
            if (!isMarkup && ch == '/' && i + 1 < len && line[i + 1] == '*') {
                emit(builder, lineIdx, i, EditorColorScheme.COMMENT)
                val close = line.indexOf("*/", i + 2)
                if (close >= 0) {
                    i = close + 2
                    continue
                } else {
                    return true
                }
            }
            if (isHashComment && ch == '#') {
                emit(builder, lineIdx, i, EditorColorScheme.COMMENT)
                return false
            }

            // Markup tags: <tag attr="val">
            if (isMarkup && ch == '<') {
                emit(builder, lineIdx, i, EditorColorScheme.OPERATOR)
                i++
                if (i < len && (line[i] == '/' || line[i] == '!')) {
                    i++
                }
                val tagStart = i
                while (i < len && (line[i].isLetterOrDigit() || line[i] == '-' || line[i] == '_' || line[i] == ':')) {
                    i++
                }
                if (i > tagStart) {
                    emit(builder, lineIdx, tagStart, EditorColorScheme.HTML_TAG)
                }
                continue
            }
            if (isMarkup && ch == '>') {
                emit(builder, lineIdx, i, EditorColorScheme.OPERATOR)
                i++
                continue
            }

            // Strings ("...", '...', `...`)
            if (ch == '"' || ch == '\'' || ch == '`') {
                val color = if (isMarkup) EditorColorScheme.ATTRIBUTE_VALUE else EditorColorScheme.LITERAL
                emit(builder, lineIdx, i, color)
                val quote = ch
                i++
                while (i < len) {
                    if (line[i] == '\\' && i + 1 < len) {
                        i += 2
                        continue
                    }
                    if (line[i] == quote) {
                        i++
                        break
                    }
                    i++
                }
                continue
            }

            // Annotations / attributes / Rust macros
            if (ch == '@' || (ext == "rs" && ch == '#' && i + 1 < len && line[i + 1] == '[')) {
                emit(builder, lineIdx, i, EditorColorScheme.ANNOTATION)
                i++
                while (i < len && (line[i].isLetterOrDigit() || line[i] == '_')) i++
                continue
            }

            // CSS #hex or selectors
            if (isCss && ch == '#') {
                emit(builder, lineIdx, i, EditorColorScheme.LITERAL)
                i++
                while (i < len && (line[i].isLetterOrDigit() || line[i] == '-' || line[i] == '_')) i++
                continue
            }

            // Numbers
            if (ch.isDigit()) {
                emit(builder, lineIdx, i, EditorColorScheme.LITERAL)
                i++
                while (i < len && (line[i].isLetterOrDigit() || line[i] == '.' || line[i] == '_')) i++
                continue
            }

            // Identifiers & keywords
            if (ch.isLetter() || ch == '_') {
                val start = i
                i++
                while (i < len && (line[i].isLetterOrDigit() || line[i] == '_' || (isCss && line[i] == '-'))) {
                    i++
                }
                val word = line.substring(start, i)
                val nextChar = if (i < len) line[i] else ' '
                val colorId = when {
                    isMarkup && nextChar == '=' -> EditorColorScheme.ATTRIBUTE_NAME
                    isCss && nextChar == ':' -> EditorColorScheme.ATTRIBUTE_NAME
                    word in SyntaxWordSets.CODE_KEYWORDS -> EditorColorScheme.KEYWORD
                    word in SyntaxWordSets.TYPE_WORDS -> EditorColorScheme.FUNCTION_NAME
                    nextChar == '(' || nextChar == '!' -> EditorColorScheme.FUNCTION_NAME
                    word.first().isUpperCase() -> EditorColorScheme.IDENTIFIER_VAR
                    else -> EditorColorScheme.TEXT_NORMAL
                }
                emit(builder, lineIdx, start, colorId)
                continue
            }

            // Operators / punctuation
            if (ch in "{}()[]+-*/%=!<>&|.,:;?~^") {
                emit(builder, lineIdx, i, EditorColorScheme.OPERATOR)
                i++
                continue
            }

            emit(builder, lineIdx, i, EditorColorScheme.TEXT_NORMAL)
            i++
        }
        return inBlock
    }
}
