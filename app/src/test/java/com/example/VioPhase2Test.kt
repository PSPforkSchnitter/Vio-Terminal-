package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.core.datastore.SettingsDataStore
import com.example.core.security.CryptoManager
import com.example.data.local.AiProviderProfileEntity
import com.example.data.local.VioDatabase
import com.example.data.local.WorkspaceProjectEntity
import com.example.data.repository.SeedDataProvider
import com.example.data.repository.VioRepository
import com.example.domain.ai.AgentToolExecutor
import com.example.domain.ai.AiApiClient
import com.example.domain.ai.AiTurnMessage
import com.example.domain.ai.McpClient
import com.example.domain.files.StorageBridge
import com.example.domain.git.GitManager
import com.example.domain.linux.PRootRuntime
import com.example.domain.terminal.TerminalSessionManager
import com.example.domain.userspace.AptRepoConfig
import com.example.domain.userspace.UserspaceRuntime
import com.example.domain.userspace.VioPackageManager
import com.example.ui.components.AiQuickInstallSideDrawer
import com.example.ui.components.SideAiEdgeButton
import com.example.ui.theme.VioTerminalTheme
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.ArchiveEntry
import org.apache.commons.compress.archivers.ArchiveOutputStream
import org.apache.commons.compress.archivers.ar.ArArchiveEntry
import org.apache.commons.compress.archivers.ar.ArArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.ServerSocket
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class VioPhase2Test {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `package manager enforces version constraints file ownership conflicts honest pgp and zst rejection`() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val rt = UserspaceRuntime(context)
            val pkgMgr = VioPackageManager(context, rt)

            // 1. Repository sources.list persistence & reset
            val customCfg = AptRepoConfig("https://mirror.example.org/termux-main", "stable", "main")
            pkgMgr.saveRepositoryConfig(customCfg)
            assertEquals("https://mirror.example.org/termux-main", pkgMgr.readRepositoryConfig().repoUrl)
            pkgMgr.resetRepositoryConfig()
            assertTrue(pkgMgr.readRepositoryConfig().repoUrl.contains("packages.termux.dev"))

            // 2. Debian version comparator & constraints
            assertTrue(pkgMgr.compareDebianVersions("3.12.2-1", "3.12.1") > 0)
            assertTrue(pkgMgr.satisfiesVersionConstraint("3.12.2", ">= 3.12.0"))
            assertFalse(pkgMgr.satisfiesVersionConstraint("3.10.0", ">= 3.12.0"))
            assertTrue(pkgMgr.satisfiesVersionConstraint("1.0~rc1", "<< 1.0"))

            // 3. Honest OpenPGP verification (does not fake verification when gpgv/keyring absent)
            val inRelease = "-----BEGIN PGP SIGNED MESSAGE-----\nSuite: stable\n-----BEGIN PGP SIGNATURE-----\nabc\n-----END PGP SIGNATURE-----"
            val (pgpOk, pgpNote) = pkgMgr.verifyInReleaseOpenPgp(inRelease, rt.layout())
            assertFalse(pgpOk)
            assertTrue(pgpNote.contains("gpgv") || pgpNote.contains("keyring", ignoreCase = true))

            // 4. Cross-package file conflict detection
            val deb1 = File(context.cacheDir, "pkg_alpha.deb")
            val deb2 = File(context.cacheDir, "pkg_beta.deb")
            writeSyntheticDeb(deb1, mapOf("data/data/com.termux/files/usr/bin/shared-tool" to "alpha".toByteArray()))
            writeSyntheticDeb(deb2, mapOf("data/data/com.termux/files/usr/bin/shared-tool" to "beta".toByteArray()))

            val r1 = pkgMgr.installLocalDebArchive(deb1, "pkg-alpha", "1.0", "aarch64", true)
            assertTrue(r1.success)
            assertEquals("pkg-alpha", pkgMgr.findFileOwner("bin/shared-tool"))

            val r2 = pkgMgr.installLocalDebArchive(deb2, "pkg-beta", "1.0", "aarch64", true)
            assertFalse("Expected cross-package file conflict to block overwrite", r2.success)
            assertTrue(r2.message.contains("conflict", ignoreCase = true))

            // Clean up
            pkgMgr.removePackage("pkg-alpha")
            deb1.delete()
            deb2.delete()

            // 5. Explicit .zst rejection
            val zstDeb = File(context.cacheDir, "zst_pkg.deb")
            FileOutputStream(zstDeb).use { fos ->
                ArArchiveOutputStream(fos).use { ar ->
                    @Suppress("UNCHECKED_CAST")
                    val compat = ar as ArchiveOutputStream<ArchiveEntry>
                    val payload = byteArrayOf(0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte())
                    compat.putArchiveEntry(ArArchiveEntry("data.tar.zst", payload.size.toLong()))
                    compat.write(payload)
                    compat.closeArchiveEntry()
                }
            }
            val zstRes = pkgMgr.installLocalDebArchive(zstDeb, "zst-pkg", "1.0", "aarch64", false)
            assertFalse(zstRes.success)
            assertTrue(zstRes.message.contains(".zst", ignoreCase = true))
            zstDeb.delete()
        }
    }

    @Test
    fun `agent tool executor supports apply_patch run_tests git_commit mandatory destructive gate and secret redaction`() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = VioDatabase.getInstance(context)
            val repo = VioRepository(context, db, SettingsDataStore(context), CryptoManager())
            val rt = UserspaceRuntime(context)
            val bridge = StorageBridge(context)
            val git = GitManager()
            val mcp = McpClient()
            val executor = AgentToolExecutor(bridge, git, mcp, repo, rt)

            val wsDir = File(context.cacheDir, "phase2_agent_ws_${System.currentTimeMillis()}").apply { mkdirs() }
            val proj = WorkspaceProjectEntity("ws-p2", "ws-p2", wsDir.absolutePath, isSafUri = false)
            git.initRepo(wsDir)

            // 1. Destructive command ALWAYS requires approval even when requireApprovalSetting=false
            assertTrue(executor.requiresUserApproval("run_command", """{"command":"rm -rf /"}""", false))
            assertFalse(executor.requiresUserApproval("write_file", """{"path":"a.txt","content":"hi"}""", false))

            // 2. apply_patch
            executor.execute(proj, "write_file", """{"path":"calc.py","content":"def add(a, b):\n    return a - b\n"}""", emptyList())
            val patchArgs = """{"path":"calc.py","patch":"@@ -1,2 +1,2 @@\n def add(a, b):\n-    return a - b\n+    return a + b"}"""
            val patchRes = executor.execute(proj, "apply_patch", patchArgs, emptyList())
            assertTrue(patchRes.contains("Applied patch"))
            assertTrue(File(wsDir, "calc.py").readText().contains("return a + b"))

            // 3. Path traversal safety
            val escapeRes = executor.execute(proj, "read_file", """{"path":"../../etc/passwd"}""", emptyList())
            assertTrue(escapeRes.contains("Error"))

            // 4. git_commit
            val commitRes = executor.execute(proj, "git_commit", """{"message":"feat: fix add"}""", emptyList())
            assertTrue(commitRes.contains("Committed changes"))

            // 5. Secret redaction in execute output
            val secretToken = "sk-test-99887766554433221100"
            val echoRes = executor.execute(proj, "run_command", """{"command":"echo token=$secretToken"}""", emptyList(), listOf(secretToken))
            assertFalse(echoRes.contains(secretToken))
            assertTrue(echoRes.contains("[REDACTED]"))

            wsDir.deleteRecursively()
        }
    }

    @Test
    fun `ai api client parses SSE streaming chunks cleanly`() {
        runBlocking {
            val serverSocket = ServerSocket(0)
            val port = serverSocket.localPort
            val serverThread = thread {
                val client = serverSocket.accept()
                val input = client.getInputStream().bufferedReader()
                var contentLength = 0
                while (true) {
                    val line = input.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", true)) {
                        contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                    }
                }
                if (contentLength > 0) {
                    val buf = CharArray(contentLength)
                    input.read(buf, 0, contentLength)
                }
                val sse = buildString {
                    append("data: {\"choices\":[{\"delta\":{\"content\":\"Hello \"}}]}\n\n")
                    append("data: {\"choices\":[{\"delta\":{\"content\":\"Streaming!\"}}]}\n\n")
                    append("data: [DONE]\n\n")
                }.toByteArray(Charsets.UTF_8)
                val headers = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nContent-Length: ${sse.size}\r\nConnection: close\r\n\r\n"
                client.getOutputStream().write(headers.toByteArray(Charsets.UTF_8))
                client.getOutputStream().write(sse)
                client.getOutputStream().flush()
                client.close()
                serverSocket.close()
            }

            val api = AiApiClient()
            val profile = AiProviderProfileEntity(
                id = "test-sse",
                name = "SSE Mock",
                providerType = "CUSTOM",
                baseUrl = "http://127.0.0.1:$port/v1/chat/completions",
                modelId = "qwen-3-32b"
            )
            val chunks = mutableListOf<String>()
            val res = api.completeStreaming(
                profile = profile,
                apiKey = "test-key",
                messages = listOf(AiTurnMessage("user", "hi")),
                tools = emptyList(),
                onDelta = { chunks.add(it) }
            )
            serverThread.join(3000)
            assertTrue(res.isSuccess)
            assertEquals("Hello Streaming!", res.getOrThrow().text)
            assertEquals(listOf("Hello ", "Streaming!"), chunks)
        }
    }

    @Test
    fun `terminal session manager resize and pkg helper commands work in fallback mode`() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = VioDatabase.getInstance(context)
            val repo = VioRepository(context, db, SettingsDataStore(context), CryptoManager())
            val rt = UserspaceRuntime(context)
            val pkgMgr = VioPackageManager(context, rt)
            val proot = PRootRuntime(context)
            val git = GitManager()
            val mgr = TerminalSessionManager(context, rt, proot, pkgMgr, git, repo)

            val ws = File(context.cacheDir, "term_resize_${System.currentTimeMillis()}").apply { mkdirs() }
            val tabId = mgr.createSession("vio-userspace", ws, pathOverride = "/usr/bin:/bin")
            mgr.resizeSession(tabId, 110, 32)
            mgr.sendCommand(tabId, "pkg repo")
            val deadline = System.currentTimeMillis() + 3000
            while (System.currentTimeMillis() < deadline) {
                if (mgr.tabs.value.first { it.id == tabId }.output.contains("deb https://")) break
                kotlinx.coroutines.delay(50)
            }

            val snap = mgr.tabs.value.first { it.id == tabId }
            assertEquals(110, snap.cols)
            assertEquals(32, snap.rows)
            assertTrue("Expected deb repo output, got: ${snap.output}", snap.output.contains("deb https://"))

            mgr.shutdownAll()
            ws.deleteRecursively()
        }
    }

    @Test
    fun `compose ai quick dock edge button and drawer search filter and config render properly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val diag = UserspaceRuntime(context).inspect()
        val profiles = SeedDataProvider.defaultAiProfiles()
        var openedToolId = ""
        var edgeClicks = 0

        composeRule.setContent {
            var drawerOpen by remember { mutableStateOf(false) }
            VioTerminalTheme {
                SideAiEdgeButton(onClick = {
                    edgeClicks++
                    drawerOpen = true
                })
                AiQuickInstallSideDrawer(
                    visible = drawerOpen,
                    userspaceDiag = diag,
                    aiProfiles = profiles,
                    lastSelectedToolId = "quick-kilo-code",
                    onDismiss = { drawerOpen = false },
                    onInstallAndOpen = { tool, _ -> openedToolId = tool.id }
                )
            }
        }

        composeRule.onNodeWithTag("side_ai_dock_btn").assertIsDisplayed().performClick()
        assertEquals(1, edgeClicks)

        composeRule.onNodeWithTag("ai_quick_drawer").assertIsDisplayed()
        composeRule.onNodeWithText("Kilo Code CLI & Free Gateway").assertIsDisplayed()

        // Remembered lastSelectedToolId starts expanded; clicking toggle collapses it
        composeRule.onNodeWithText("Runtime Dependencies").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_config_quick-kilo-code").performClick()
        composeRule.onNodeWithText("Runtime Dependencies").assertDoesNotExist()

        // Switch to Free filter and search for Cerebras
        composeRule.onNodeWithTag("ai_dock_filter_1").performClick()
        composeRule.onNodeWithTag("ai_dock_search_input").performTextReplacement("Cerebras")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Cerebras Qwen 3 32B Shell").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_install_open_quick-cerebras").performClick()
        assertEquals("quick-cerebras", openedToolId)
    }

    @Suppress("UNCHECKED_CAST")
    private fun writeSyntheticDeb(dest: File, entries: Map<String, ByteArray>) {
        val tarGzBytes = ByteArrayOutputStream().use { baos ->
            GzipCompressorOutputStream(baos).use { gz ->
                TarArchiveOutputStream(gz).use { tar ->
                    tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                    val compatTar = tar as ArchiveOutputStream<ArchiveEntry>
                    entries.forEach { (path, content) ->
                        val entry = TarArchiveEntry(path)
                        entry.size = content.size.toLong()
                        entry.mode = 0b111_101_101
                        compatTar.putArchiveEntry(entry)
                        compatTar.write(content)
                        compatTar.closeArchiveEntry()
                    }
                }
            }
            baos.toByteArray()
        }

        FileOutputStream(dest).use { fos ->
            ArArchiveOutputStream(fos).use { ar ->
                val compatAr = ar as ArchiveOutputStream<ArchiveEntry>
                val debianBinary = "2.0\n".toByteArray()
                compatAr.putArchiveEntry(ArArchiveEntry("debian-binary", debianBinary.size.toLong()))
                compatAr.write(debianBinary)
                compatAr.closeArchiveEntry()

                compatAr.putArchiveEntry(ArArchiveEntry("data.tar.gz", tarGzBytes.size.toLong()))
                compatAr.write(tarGzBytes)
                compatAr.closeArchiveEntry()
            }
        }
    }
}
