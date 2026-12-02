package com.example.domain.terminal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

/**
 * Parses VT100/ANSI SGR escape sequences into Compose AnnotatedString spans.
 */
object AnsiParser {

    private val ansiRegex = Regex("\u001B\\[([0-9;]*)([A-Za-z])")

    private val standardColors = listOf(
        Color(0xFF1E1E2E), // 0 black
        Color(0xFFF38BA8), // 1 red
        Color(0xFFA6E3A1), // 2 green
        Color(0xFFF9E2AF), // 3 yellow
        Color(0xFF89B4FA), // 4 blue
        Color(0xFFCBA6F7), // 5 magenta / violet
        Color(0xFF94E2D5), // 6 cyan
        Color(0xFFCDD6F4)  // 7 white
    )

    private val brightColors = listOf(
        Color(0xFF6C7086), // 8 bright black
        Color(0xFFFF6B8B), // 9 bright red
        Color(0xFF6EE7B7), // 10 bright green
        Color(0xFFFDE68A), // 11 bright yellow
        Color(0xFF93C5FD), // 12 bright blue
        Color(0xFFD8B4FE), // 13 bright magenta
        Color(0xFF67E8F9), // 14 bright cyan
        Color(0xFFFFFFFF)  // 15 bright white
    )

    fun stripAnsi(raw: String): String = ansiRegex.replace(raw, "")

    fun parseToAnnotatedString(raw: String, defaultColor: Color): AnnotatedString {
        // Handle clear screen sequence by taking substring after last \u001b[2J
        val clearIdx = raw.lastIndexOf("\u001B[2J")
        val text = if (clearIdx >= 0) raw.substring(clearIdx + 4) else raw

        return buildAnnotatedString {
            var currentFg: Color? = null
            var currentBg: Color? = null
            var isBold = false
            var isItalic = false
            var isUnderline = false
            var lastIndex = 0

            fun currentStyle(): SpanStyle = SpanStyle(
                color = currentFg ?: defaultColor,
                background = currentBg ?: Color.Unspecified,
                fontWeight = if (isBold) FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (isItalic) FontStyle.Italic else FontStyle.Normal,
                textDecoration = if (isUnderline) TextDecoration.Underline else TextDecoration.None
            )

            for (match in ansiRegex.findAll(text)) {
                if (match.range.first > lastIndex) {
                    val segment = text.substring(lastIndex, match.range.first)
                    pushStyle(currentStyle())
                    append(segment)
                    pop()
                }
                val command = match.groupValues[2]
                if (command == "m") {
                    val paramsStr = match.groupValues[1]
                    val codes = if (paramsStr.isEmpty()) listOf(0) else paramsStr.split(';').mapNotNull { it.toIntOrNull() }
                    var i = 0
                    while (i < codes.size) {
                        when (val c = codes[i]) {
                            0 -> {
                                currentFg = null
                                currentBg = null
                                isBold = false
                                isItalic = false
                                isUnderline = false
                            }
                            1 -> isBold = true
                            3 -> isItalic = true
                            4 -> isUnderline = true
                            22 -> isBold = false
                            23 -> isItalic = false
                            24 -> isUnderline = false
                            in 30..37 -> currentFg = standardColors[c - 30]
                            39 -> currentFg = null
                            in 40..47 -> currentBg = standardColors[c - 40]
                            49 -> currentBg = null
                            in 90..97 -> currentFg = brightColors[c - 90]
                            in 100..107 -> currentBg = brightColors[c - 100]
                            38, 48 -> {
                                if (i + 2 < codes.size && codes[i + 1] == 5) {
                                    val color256 = xterm256Color(codes[i + 2])
                                    if (c == 38) currentFg = color256 else currentBg = color256
                                    i += 2
                                }
                            }
                        }
                        i++
                    }
                }
                lastIndex = match.range.last + 1
            }

            if (lastIndex < text.length) {
                pushStyle(currentStyle())
                append(text.substring(lastIndex))
                pop()
            }
        }
    }

    private fun xterm256Color(index: Int): Color {
        if (index in 0..7) return standardColors[index]
        if (index in 8..15) return brightColors[index - 8]
        if (index in 16..231) {
            val n = index - 16
            val r = (n / 36) * 51
            val g = ((n % 36) / 6) * 51
            val b = (n % 6) * 51
            return Color(r, g, b)
        }
        val gray = ((index - 232).coerceIn(0, 23) * 10) + 8
        return Color(gray, gray, gray)
    }
}
