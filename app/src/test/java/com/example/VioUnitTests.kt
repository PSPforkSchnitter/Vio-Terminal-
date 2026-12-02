package com.example

import androidx.compose.ui.graphics.Color
import com.example.data.repository.CommandLibraryCatalog
import com.example.domain.ai.AgentRegistry
import com.example.domain.ai.AgentSupportLevel
import com.example.domain.ai.AiApiClient
import com.example.domain.ai.ToolPricingTier
import com.example.domain.files.SyntaxHighlighter
import com.example.domain.terminal.AnsiParser
import com.example.domain.terminal.NativePtyBridge
import com.example.domain.userspace.UserspaceDiagnostics
import com.example.domain.userspace.UserspaceExecutionTier
import com.example.domain.userspace.UserspaceLayout
import org.junit.Assert.*
import org.junit.Test

/**
 * Pure JVM unit tests (no Android framework / Robolectric).
 */
class VioUnitTests {

    @Test
    fun `ansi parser strips escape codes and preserves color spans`() {
        val raw = "\u001B[95mVio\u001B[0m \u001B[32mOK\u001B[0m"
        assertEquals("Vio OK", AnsiParser.stripAnsi(raw))
        val styled = AnsiParser.parseToAnnotatedString(raw, Color.White)
        assertEquals("Vio OK", styled.text)
        assertTrue(styled.spanStyles.size >= 2)
    }

    @Test
    fun `syntax highlighter folds blocks computes diff and suggests tokens`() {
        val source = """
            fun greet(name: String) {
                val message = "Hello"
                println(message)
            }
        """.trimIndent()
        val blocks = SyntaxHighlighter.detectFoldBlocks(source)
        assertEquals(1, blocks.size)
        assertEquals(1, blocks[0].startLine)
        assertEquals(4, blocks[0].endLine)

        val diff = SyntaxHighlighter.computeUnifiedDiff("line1\nold", "line1\nnew", "app.kt")
        assertTrue(diff.contains("--- a/app.kt"))
        assertTrue(diff.contains("+++ b/app.kt"))
        assertTrue(diff.contains("- old"))
        assertTrue(diff.contains("+ new"))

        val suggestions = SyntaxHighlighter.autocompleteSuggestions(source, "mes")
        assertTrue("message" in suggestions)
    }

    @Test
    fun `command library covers pkg saf git python npm and GNU tools`() {
        val names = CommandLibraryCatalog.entries.map { it.command }.toSet()
        listOf("pkg", "saf", "ls", "find", "grep", "tar", "git", "python3", "npm", "curl").forEach {
            assertTrue("Missing command $it in CommandLibraryCatalog", it in names)
        }
    }

    @Test
    fun `agent registry exposes expanded free coding tools smart mid tier models and honest support ratings`() {
        val tools = AgentRegistry.quickAiTools
        val freeNames = tools.filter { it.pricing == ToolPricingTier.FREE }.map { it.id }.toSet()
        assertTrue("quick-kilo-code" in freeNames)
        assertTrue("quick-opencode" in freeNames)
        assertTrue("quick-qwen-code" in freeNames)
        assertTrue("quick-gemini-cli" in freeNames)
        assertTrue("quick-goose" in freeNames)
        assertTrue("quick-aider" in freeNames)
        assertTrue("quick-groq" in freeNames)
        assertTrue("quick-cerebras" in freeNames)
        assertTrue("quick-mistral" in freeNames)
        assertTrue("quick-github-models" in freeNames)
        assertTrue("quick-openrouter-free" in freeNames)
        assertTrue("quick-ollama" in freeNames)
        assertTrue(tools.any { it.pricing == ToolPricingTier.PAID })

        val restrictedDiag = UserspaceDiagnostics(
            layout = UserspaceLayout("/usr", "/home", "/tmp", "/storage", "/usr/bin", "/usr/lib", "/usr/etc", "/usr/var/lib/vio-pkg"),
            primaryAbi = "arm64-v8a",
            supportedAbis = listOf("arm64-v8a"),
            targetSdk = 36,
            androidSdk = 35,
            libcFlavor = "bionic",
            linkerPath = "/system/bin/linker64",
            prefixBootstrapped = true,
            bashBinaryPresent = false,
            nativeElfExecutable = false,
            ptyNativeLibraryPresent = false,
            prootOptionalAvailable = false,
            executionTier = UserspaceExecutionTier.VSH_AND_HOST_BRIDGE,
            freeStorageBytes = 4L * 1024 * 1024 * 1024,
            availableRamBytes = 2L * 1024 * 1024 * 1024,
            totalRamBytes = 8L * 1024 * 1024 * 1024,
            cpuCores = 8,
            runtimeExplanation = ""
        )

        val ollama = tools.first { it.id == "quick-ollama" }
        assertEquals(AgentSupportLevel.SUPPORTED, ollama.evaluateSupport(restrictedDiag).first)

        val kilo = tools.first { it.id == "quick-kilo-code" }
        assertEquals(AgentSupportLevel.PARTIALLY_SUPPORTED, kilo.evaluateSupport(restrictedDiag).first)
    }

    @Test
    fun `api client redacts explicit secrets and common provider token formats`() {
        val leaked = "Authorization: Bearer sk-proj-1234567890abcdef12345 key=AIzaSyDummySecretKey1234567890 gsk_abcdef1234567890abcd my-custom-secret"
        val clean = AiApiClient.redactSecrets(leaked, listOf("my-custom-secret"))
        assertFalse(clean.contains("sk-proj-1234567890abcdef12345"))
        assertFalse(clean.contains("AIzaSyDummySecretKey1234567890"))
        assertFalse(clean.contains("gsk_abcdef1234567890abcd"))
        assertFalse(clean.contains("my-custom-secret"))
        assertTrue(clean.contains("[REDACTED]"))
    }

    @Test
    fun `native pty bridge degrades safely without crashing when native library is absent`() {
        assertFalse(NativePtyBridge.isAvailable)
        assertNotNull(NativePtyBridge.loadError)
    }
}
