package com.example.domain.files

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.min

data class CodeFoldBlock(
    val startLine: Int,
    val endLine: Int,
    val headerPreview: String
)

object SyntaxHighlighter {

    private val keywordsCommon = setOf(
        "fun", "val", "var", "class", "object", "interface", "enum", "data", "sealed",
        "if", "else", "when", "for", "while", "return", "import", "package", "try", "catch",
        "def", "from", "as", "with", "async", "await", "yield", "lambda", "pass", "raise",
        "function", "const", "let", "export", "default", "extends", "implements", "new",
        "public", "private", "protected", "static", "void", "int", "float", "boolean", "string",
        "true", "false", "null", "None", "True", "False", "suspend", "override", "struct"
    )

    private val keywordRegex = Regex("\\b[A-Za-z_][A-Za-z0-9_]*\\b")
    private val stringRegex = Regex("\"([^\"\\\\]|\\\\.)*\"|'([^'\\\\]|\\\\.)*'")
    private val numberRegex = Regex("\\b\\d+(\\.\\d+)?\\b")
    private val commentRegex = Regex("(//.*|#.*|/\\*[\\s\\S]*?\\*/|<!--([\\s\\S]*?)-->)")

    fun highlight(code: String, fileName: String, isDark: Boolean): AnnotatedString {
        // Avoid expensive span allocation on huge files
        if (code.length > 80_000) {
            return AnnotatedString(code)
        }
        val kwColor = if (isDark) Color(0xFFC084FC) else Color(0xFF7C3AED)
        val strColor = if (isDark) Color(0xFF6EE7B7) else Color(0xFF047857)
        val numColor = if (isDark) Color(0xFFFBBF24) else Color(0xFFB45309)
        val cmtColor = if (isDark) Color(0xFF6B7280) else Color(0xFF64748B)
        val tagColor = if (isDark) Color(0xFF7DD3FC) else Color(0xFF0369A1)

        val ext = fileName.substringAfterLast('.', "").lowercase()
        val isMarkup = ext in setOf("html", "xml", "svg")
        val isJson = ext == "json"

        return buildAnnotatedString {
            append(code)

            // Keywords
            keywordRegex.findAll(code).forEach { m ->
                if (!isMarkup && !isJson && m.value in keywordsCommon) {
                    addStyle(SpanStyle(color = kwColor, fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
                }
            }

            // XML/HTML tags
            if (isMarkup) {
                Regex("</?[A-Za-z0-9:_-]+>?|>").findAll(code).forEach { m ->
                    addStyle(SpanStyle(color = tagColor, fontWeight = FontWeight.Medium), m.range.first, m.range.last + 1)
                }
            }

            // Numbers
            numberRegex.findAll(code).forEach { m ->
                addStyle(SpanStyle(color = numColor), m.range.first, m.range.last + 1)
            }

            // Strings
            stringRegex.findAll(code).forEach { m ->
                addStyle(SpanStyle(color = strColor), m.range.first, m.range.last + 1)
            }

            // Comments override inner tokens
            commentRegex.findAll(code).forEach { m ->
                addStyle(SpanStyle(color = cmtColor, fontStyle = FontStyle.Italic), m.range.first, m.range.last + 1)
            }
        }
    }

    fun autocompleteSuggestions(code: String, prefix: String): List<String> {
        if (prefix.length < 2) return emptyList()
        val identifiers = keywordRegex.findAll(code).map { it.value }.toSet()
        return (keywordsCommon + identifiers)
            .filter { it.startsWith(prefix, ignoreCase = false) && it != prefix }
            .sorted()
            .take(8)
    }

    fun detectFoldBlocks(code: String): List<CodeFoldBlock> {
        val lines = code.lines()
        val stack = ArrayDeque<Pair<Int, String>>()
        val blocks = mutableListOf<CodeFoldBlock>()
        lines.forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (trimmed.endsWith("{")) {
                stack.addLast(idx to trimmed)
            } else if (trimmed.startsWith("}") && stack.isNotEmpty()) {
                val (startIdx, header) = stack.removeLast()
                if (idx - startIdx >= 2) {
                    blocks.add(CodeFoldBlock(startLine = startIdx + 1, endLine = idx + 1, headerPreview = header))
                }
            }
        }
        return blocks.sortedBy { it.startLine }
    }

    fun computeUnifiedDiff(oldText: String, newText: String, fileName: String): String {
        val a = oldText.lines()
        val b = newText.lines()
        val sb = StringBuilder()
        sb.appendLine("--- a/$fileName")
        sb.appendLine("+++ b/$fileName")
        val max = maxOf(a.size, b.size)
        var i = 0
        while (i < max) {
            val left = a.getOrNull(i)
            val right = b.getOrNull(i)
            when {
                left == right -> sb.appendLine("  ${left ?: ""}")
                left != null && right != null -> {
                    sb.appendLine("- $left")
                    sb.appendLine("+ $right")
                }
                left != null -> sb.appendLine("- $left")
                right != null -> sb.appendLine("+ $right")
            }
            if (sb.length > 16_000) {
                sb.appendLine("... (diff truncated)")
                break
            }
            i++
        }
        return sb.toString().trimEnd()
    }
}
