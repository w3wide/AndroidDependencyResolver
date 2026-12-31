package com.w3wide.resolver

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

class RegexAndroidCompatibilityTest {
    @Test
    fun `no main source regex contains unescaped closing brace that breaks Android ICU`() {
        val mainDir = File("src/main/kotlin")
        assertTrue(mainDir.isDirectory, "Expected src/main/kotlin directory")

        val regexLiteral = Regex("""Regex\s*\(\s*(?:"([^"]*)"|\"\"\"(.*?)\"\"\")""", setOf(RegexOption.DOT_MATCHES_ALL))
        val violations = mutableListOf<String>()

        mainDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val content = file.readText()
                regexLiteral.findAll(content).forEach { match ->
                    val pattern = match.groupValues[1].ifEmpty { match.groupValues[2] }
                    if (hasUnescapedClosingBrace(pattern)) {
                        violations.add("${file.path}: $pattern")
                    }
                }
            }

        assertTrue(violations.isEmpty(), "Android ICU-incompatible regex patterns found:\n${violations.joinToString("\n")}")
    }

    @Test
    fun `no main source imports desktop-only StAX APIs missing on Android`() {
        val mainDir = File("src/main/kotlin")
        val forbidden = listOf("import javax.xml.stream", "import java.awt", "import javax.swing")
        val violations = mutableListOf<String>()

        mainDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                file.readLines().forEachIndexed { idx, line ->
                    if (forbidden.any { line.trimStart().startsWith(it) }) {
                        violations.add("${file.path}:${idx + 1}: $line")
                    }
                }
            }

        assertTrue(violations.isEmpty(), "Forbidden desktop-only imports found:\n${violations.joinToString("\n")}")
    }

    private fun hasUnescapedClosingBrace(pattern: String): Boolean {
        var inCharClass = false
        var escaped = false
        var openBraces = 0

        for (ch in pattern) {
            if (escaped) {
                escaped = false
                continue
            }
            when (ch) {
                '\\' -> escaped = true
                '[' -> inCharClass = true
                ']' -> inCharClass = false
                '{' -> if (!inCharClass) openBraces++
                '}' -> if (!inCharClass) {
                    if (openBraces == 0) return true
                    openBraces--
                }
            }
        }
        return false
    }
}
