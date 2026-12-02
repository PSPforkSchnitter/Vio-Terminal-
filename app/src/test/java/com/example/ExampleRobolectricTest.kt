package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.security.CryptoManager
import com.example.data.local.McpServerEntity
import com.example.data.local.VioDatabase
import com.example.data.local.WorkspaceProjectEntity
import com.example.data.repository.VioRepository
import com.example.core.datastore.SettingsDataStore
import com.example.domain.ai.AgentRegistry
import com.example.domain.ai.AgentSupportLevel
import com.example.domain.ai.AgentToolExecutor
import com.example.domain.ai.McpClient
import com.example.domain.files.StorageBridge
import com.example.domain.git.GitManager
import com.example.domain.linux.PRootRuntime
import com.example.domain.terminal.TerminalSessionManager
import com.example.domain.userspace.RepoPackageInfo
import com.example.domain.userspace.UserspaceRuntime
import com.example.domain.userspace.VioPackageManager
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.ArchiveEntry
import org.apache.commons.compress.archivers.ArchiveOutputStream
import org.apache.commons.compress.archivers.ar.ArArchiveEntry
import org.apache.commons.compress.archivers.ar.ArArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * Robolectric & Local Integration Tests.
 *
 * NOTE ON DEVICE-ONLY COVERAGE:
 * Physical Android 10+ SELinux W^X execve() enforcement, live SAF `OpenDocumentTree` user grants,
 * and on-device ARM64 `/system/bin/sh` / kernel PTY behavior require a physical Android device
 * and are explicitly NOT faked here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches Vio Terminal`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Vio Terminal", appName)
    }

    @Test
    fun `userspace runtime bootstraps Termux-style PREFIX HOME and env`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rt = UserspaceRuntime(context)
        val diag = rt.inspect()
        assertTrue(diag.prefixBootstrapped)
        assertTrue(File(diag.layout.prefixDir, "etc/profile").exists())
        assertTrue(File(diag.layout.homeDir, ".bashrc").exists())
        assertTrue(File(diag.layout.binDir).exists())
        assertTrue(File(diag.layout.dpkgStatusDir).exists())

        val (pb, _) = rt.buildUserspaceProcessBuilder(File(diag.layout.homeDir))
        assertEquals(diag.layout.prefixDir, pb.environment()["PREFIX"])
        assertEquals(diag.layout.homeDir, pb.environment()["HOME"])
        assertTrue(pb.environment()["PATH"].orEmpty().contains(diag.layout.binDir))
    }

    @Test
    fun `package manager parses APT Packages InRelease resolves deps and installs or removes deb`() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val rt = UserspaceRuntime(context)
            val pkgMgr = VioPackageManager(context, rt)

            // 1. Expanded catalog check
            val coreNames = pkgMgr.curatedCorePackages().map { it.name }.toSet()
            assertTrue(setOf("bash", "coreutils", "findutils", "grep", "sed", "gawk", "tar", "gzip", "nano", "vim", "curl", "wget", "less", "procps", "python", "git", "nodejs", "openssh").all { it in coreNames })

            // 2. Parse InRelease SHA256
            val inRelease = """
                -----BEGIN PGP SIGNED MESSAGE-----
                Suite: stable
                SHA256:
                 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef 12345 main/binary-aarch64/Packages
            """.trimIndent()
            assertEquals(
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                pkgMgr.parseInReleasePackagesSha256(inRelease, "aarch64")
            )

            // 3. Parse APT Packages & topological dependency resolution with cycle guard
            val rawPackages = """
                Package: libz
                Version: 1.3.1
                Filename: pool/main/libz.deb
                Size: 100
                SHA256: aaaa
                Description: zlib runtime

                Package: py-dep
                Version: 3.12
                Depends: libz (>= 1.2)
                Filename: pool/main/py.deb
                Size: 200
                SHA256: bbbb
                Description: python runtime
            """.trimIndent()
            val parsed = pkgMgr.parseAptPackagesIndex(rawPackages, "aarch64")
            val catalog = parsed.associateBy { it.name }
            val order = pkgMgr.resolveDependencyOrder("py-dep", catalog, emptySet())
            assertEquals(listOf("libz", "py-dep"), order.map { it.name })

            // 4. Create real .deb (ar + data.tar.gz), unpack into $PREFIX, verify manifest + clean removal
            val debFile = File(context.cacheDir, "hello_1.0.deb")
            writeSyntheticDeb(
                dest = debFile,
                entries = mapOf("data/data/com.termux/files/usr/bin/hello-vio" to "#!/bin/sh\necho hi\n".toByteArray())
            )
            val installRes = pkgMgr.installLocalDebArchive(debFile, "hello-vio", "1.0", "aarch64", true)
            assertTrue(installRes.success)
            val installedBin = File(rt.layout().binDir, "hello-vio")
            assertTrue(installedBin.exists())
            assertTrue(File(rt.layout().dpkgStatusDir, "info/hello-vio.list").exists())
            assertTrue(pkgMgr.readInstalledStatusMap().containsKey("hello-vio"))

            val removeRes = pkgMgr.removePackage("hello-vio")
            assertTrue(removeRes.success)
            assertEquals(1, removeRes.filesRemoved)
            assertFalse(installedBin.exists())
            assertFalse(pkgMgr.readInstalledStatusMap().containsKey("hello-vio"))
            debFile.delete()

            // 5. Corrupted .deb rollback test
            val badDeb = File(context.cacheDir, "corrupt.deb").apply { writeText("not-an-ar-archive") }
            val failRes = pkgMgr.installLocalDebArchive(badDeb, "corrupt", "1.0", "aarch64", false)
            assertFalse(failRes.success)
            badDeb.delete()
        }
    }

    @Test
    fun `storage bridge handles large multi-chunk UTF-8 files copy move and path boundary`() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val root = File(context.cacheDir, "test_ws_${System.currentTimeMillis()}").apply { mkdirs() }
            val bridge = StorageBridge(context)

            assertNull(bridge.resolveLocalSafe(root, "../outside.txt"))

            // >120 KB UTF-8 file (previously exposed partial InputStream.read bug!)
            val largeContent = buildString {
                repeat(2500) { idx ->
                    append("line-$idx: Привет Vio Terminal UTF-8 🚀\n")
                }
            }
            assertTrue(largeContent.toByteArray(Charsets.UTF_8).size > 100_000)

            assertTrue(bridge.writeTextFile(root.absolutePath, false, "src/large.txt", largeContent).isSuccess)
            val readRes = bridge.readTextFile(root.absolutePath, false, "src/large.txt").getOrThrow()
            assertEquals(largeContent.length, readRes.content.length)
            assertEquals(largeContent, readRes.content)
            assertFalse(readRes.isTruncated)

            // Copy & Move
            assertTrue(bridge.copyOrMoveEntry(root.absolutePath, false, "src/large.txt", "src/large_copy.txt", false).isSuccess)
            assertTrue(File(root, "src/large_copy.txt").exists())
            assertTrue(bridge.copyOrMoveEntry(root.absolutePath, false, "src/large_copy.txt", "moved/large_moved.txt", true).isSuccess)
            assertFalse(File(root, "src/large_copy.txt").exists())
            assertTrue(File(root, "moved/large_moved.txt").exists())

            root.deleteRecursively()
        }
    }

    @Test
    fun `git manager initializes stages commits branches and generates diff`() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repoDir = File(context.cacheDir, "test_git_${System.currentTimeMillis()}").apply { mkdirs() }
            File(repoDir, "README.md").writeText("# Vio Test\n")

            val git = GitManager()
            assertTrue(git.initRepo(repoDir).isSuccess)
            assertTrue(git.stagePath(repoDir, "README.md").isSuccess)
            assertTrue(git.stageAllAndCommit(repoDir, "Initial commit").isSuccess)
            assertTrue(git.createOrCheckoutBranch(repoDir, "feat/userspace", true).isSuccess)

            File(repoDir, "README.md").writeText("# Vio Test\nUpdated\n")
            val state = git.inspectRepo(repoDir)
            assertTrue(state.isRepo)
            assertEquals("feat/userspace", state.currentBranch)
            assertTrue(state.workingDiff.contains("+Updated"))

            repoDir.deleteRecursively()
        }
    }

    @Test
    fun `agent tool executor edits workspace files and mcp client communicates via JSON-RPC`() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = VioDatabase.getInstance(context)
            val repo = VioRepository(context, db, SettingsDataStore(context), CryptoManager())
            val rt = UserspaceRuntime(context)
            val bridge = StorageBridge(context)
            val git = GitManager()
            val mcp = McpClient()
            val executor = AgentToolExecutor(bridge, git, mcp, repo, rt)

            val wsDir = File(context.cacheDir, "agent_ws_${System.currentTimeMillis()}").apply { mkdirs() }
            val proj = WorkspaceProjectEntity("ws-test", "ws-test", wsDir.absolutePath, isSafUri = false)

            val writeOut = executor.execute(proj, "write_file", """{"path":"app.py","content":"print('hello')\n"}""", emptyList())
            assertTrue(writeOut.contains("Successfully wrote"))

            val editOut = executor.execute(proj, "edit_file", """{"path":"app.py","old_text":"hello","new_text":"vio"}""", emptyList())
            assertTrue(editOut.contains("Edited"))

            val readOut = executor.execute(proj, "read_file", """{"path":"app.py"}""", emptyList())
            assertTrue(readOut.contains("print('vio')"))

            // Real local HTTP JSON-RPC 2.0 server test for McpClient
            val serverSocket = ServerSocket(0)
            val port = serverSocket.localPort
            val serverThread = thread {
                repeat(3) {
                    val client = serverSocket.accept()
                    val input = client.getInputStream()
                    val headerBytes = ByteArrayOutputStream()
                    var matched = 0
                    while (true) {
                        val b = input.read()
                        if (b == -1) break
                        headerBytes.write(b)
                        matched = when {
                            (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                            matched == 1 && b == '\n'.code -> 2
                            matched == 3 && b == '\n'.code -> 4
                            b == '\r'.code -> 1
                            else -> 0
                        }
                        if (matched == 4) break
                    }
                    val headersText = headerBytes.toString(Charsets.UTF_8.name())
                    val contentLength = headersText.lines()
                        .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                        ?.substringAfter(":")
                        ?.trim()
                        ?.toIntOrNull() ?: 0
                    val bodyBytes = ByteArray(contentLength)
                    var totalRead = 0
                    while (totalRead < contentLength) {
                        val n = input.read(bodyBytes, totalRead, contentLength - totalRead)
                        if (n == -1) break
                        totalRead += n
                    }
                    val reqStr = String(bodyBytes, 0, totalRead, Charsets.UTF_8)
                    val respJson = when {
                        reqStr.contains("\"initialize\"") -> """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2024-11-05"}}"""
                        reqStr.contains("tools\\/list") || reqStr.contains("tools/list") -> """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"echo_tool","description":"Echo back"}]}}"""
                        else -> """{"jsonrpc":"2.0","id":2,"result":{"content":[{"text":"pong"}]}}"""
                    }
                    val respPayload = respJson.toByteArray(Charsets.UTF_8)
                    val httpResp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${respPayload.size}\r\nConnection: close\r\n\r\n"
                    client.getOutputStream().write(httpResp.toByteArray(Charsets.UTF_8))
                    client.getOutputStream().write(respPayload)
                    client.getOutputStream().flush()
                    client.close()
                }
                serverSocket.close()
            }

            val mcpServer = McpServerEntity(
                id = "mcp_local",
                name = "LocalTest",
                transport = "HTTP",
                endpointOrCommand = "http://127.0.0.1:$port/mcp"
            )
            val sync = mcp.discoverTools(mcpServer)
            assertTrue(sync.connected)
            assertEquals(listOf("echo_tool"), sync.tools.map { it.name })

            val callRes = mcp.callTool(mcpServer, "echo_tool", "{}")
            assertTrue(callRes.isSuccess)
            assertTrue(callRes.getOrThrow().contains("pong"))
            serverThread.join(3000)
            wsDir.deleteRecursively()
        }
    }

    @Test
    fun `terminal session manager supports multi-tab lifecycle git bridge and pkg search`() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = VioDatabase.getInstance(context)
            val repo = VioRepository(context, db, SettingsDataStore(context), CryptoManager())
            val rt = UserspaceRuntime(context)
            val pkgMgr = VioPackageManager(context, rt)
            val proot = PRootRuntime(context)
            val git = GitManager()
            val mgr = TerminalSessionManager(context, rt, proot, pkgMgr, git, repo)

            val ws1 = File(context.cacheDir, "term_ws1_${System.currentTimeMillis()}").apply { mkdirs() }
            val subDir = File(ws1, "sub").apply { mkdirs() }
            val t1 = mgr.createSession("vio-userspace", ws1, pathOverride = "/usr/bin:/bin")
            val t2 = mgr.createSession("vio-userspace", ws1, pathOverride = "/usr/bin:/bin")
            val t3 = mgr.createSession("vio-userspace", ws1, pathOverride = "/usr/bin:/bin")
            val t4 = mgr.createSession("vio-userspace", ws1, pathOverride = "/usr/bin:/bin")
            val t5 = mgr.createSession("vio-userspace", ws1, pathOverride = "/usr/bin:/bin")
            assertEquals(5, mgr.tabs.value.size)

            mgr.sendCommand(t1, "pkg search python")
            mgr.sendCommand(t1, "git init")
            mgr.sendCommand(t1, "git status")
            // Real POSIX shell commands: env, pipes, I/O redirection, and cd workingDir sync
            mgr.sendCommand(t1, "echo P=\$PREFIX H=\$HOME")
            mgr.sendCommand(t1, "echo vio_pipe_ok | tr a-z A-Z")
            mgr.sendCommand(t1, "echo redir_ok > redir.txt && cat redir.txt")
            mgr.sendCommand(t1, "cd sub && pwd")

            val deadline = System.currentTimeMillis() + 5000
            while (System.currentTimeMillis() < deadline) {
                val snap = mgr.tabs.value.first { it.id == t1 }
                if (snap.output.contains("VIO_PIPE_OK") &&
                    snap.output.contains("redir_ok") &&
                    snap.workingDir.endsWith("/sub")
                ) {
                    break
                }
                kotlinx.coroutines.delay(50)
            }

            val tab1 = mgr.tabs.value.first { it.id == t1 }
            val out1 = tab1.output
            assertTrue(out1.contains("python"))
            assertTrue(out1.contains("Initialized Git repository") || File(ws1, ".git").exists())
            assertTrue("Expected PREFIX env in shell output", out1.contains("P=${rt.layout().prefixDir}"))
            assertTrue("Expected HOME env in shell output", out1.contains("H=${rt.layout().homeDir}"))
            assertTrue("Expected pipe output", out1.contains("VIO_PIPE_OK"))
            assertTrue("Expected redirection output", out1.contains("redir_ok"))
            assertTrue("Expected redir.txt created", File(ws1, "redir.txt").exists())
            assertTrue("Expected workingDir synced to sub", tab1.workingDir.endsWith("/sub"))

            // Output buffer cap stress check (<= 40_000 chars)
            mgr.sendCommand(t2, "python3 -c 'print(\"x\"*50000)' 2>/dev/null || seq 1 15000")
            kotlinx.coroutines.delay(450)
            assertTrue(mgr.tabs.value.first { it.id == t2 }.output.length <= 40_000)

            mgr.closeTab(t5)
            mgr.closeTab(t4)
            mgr.closeTab(t3)
            mgr.closeTab(t2)
            assertEquals(1, mgr.tabs.value.size)
            mgr.shutdownAll()
            ws1.deleteRecursively()
        }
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
                        entry.mode = 0b111_101_101 // 0755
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
