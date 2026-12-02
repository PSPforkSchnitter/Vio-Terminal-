package com.example.domain.terminal

import android.content.Context
import android.os.Build
import com.example.data.local.InstalledPackageEntity
import com.example.data.repository.VioRepository
import com.example.domain.git.GitManager
import com.example.domain.linux.ExecutionMode
import com.example.domain.linux.PRootRuntime
import com.example.domain.userspace.RepoPackageInfo
import com.example.domain.userspace.UserspaceExecutionTier
import com.example.domain.userspace.UserspaceRuntime
import com.example.domain.userspace.VioPackageManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class SessionRuntimeKind {
    VIO_NATIVE_ELF,
    VIO_USERSPACE_BRIDGE,
    OPTIONAL_PROOT
}

data class TerminalTabState(
    val id: String,
    val title: String,
    val environmentId: String, // "vio-userspace" by default, or optional PRoot distro id
    val workingDir: String,
    val runtimeKind: SessionRuntimeKind,
    val ptyActive: Boolean,
    val cols: Int = 80,
    val rows: Int = 24,
    val output: String,
    val isRunning: Boolean,
    val lastExitCode: Int? = null,
    val lastErrorSnippet: String = "",
    val history: List<String> = emptyList()
)

class TerminalSessionManager(
    private val context: Context,
    private val userspaceRuntime: UserspaceRuntime,
    private val prootRuntime: PRootRuntime,
    private val packageManager: VioPackageManager,
    private val gitManager: GitManager,
    private val repository: VioRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var cachedRepoIndex: List<RepoPackageInfo> = emptyList()

    private sealed interface SessionHandle {
        data class PipeProcess(
            val process: Process,
            val writer: BufferedWriter,
            val jobs: List<Job>
        ) : SessionHandle

        data class NativePty(
            val pty: NativePtyBridge.PtyProcess,
            val jobs: List<Job>
        ) : SessionHandle
    }

    private val handles = ConcurrentHashMap<String, SessionHandle>()
    private val writeMutexes = ConcurrentHashMap<String, Mutex>()
    @OptIn(ExperimentalCoroutinesApi::class)
    private val writeDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val _tabs = MutableStateFlow<List<TerminalTabState>>(emptyList())
    val tabs: StateFlow<List<TerminalTabState>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow<String?>(null)
    val activeTabId: StateFlow<String?> = _activeTabId.asStateFlow()

    private val pwdMarkerPrefix = "__VIO_PWD__:"

    fun ensureDefaultSession(environmentId: String, envVarsJson: String, pathOverride: String) {
        if (_tabs.value.isEmpty()) {
            createSession(environmentId, null, envVarsJson, pathOverride)
        }
    }

    fun createSession(
        environmentId: String = "vio-userspace",
        initialWorkDir: File? = null,
        envVarsJson: String = "{}",
        pathOverride: String = ""
    ): String {
        val id = UUID.randomUUID().toString().take(8)
        val layout = userspaceRuntime.ensureUserspaceBootstrapped()
        val defaultDir = initialWorkDir ?: File(context.filesDir, "workspaces/vio-starter").let {
            if (it.exists()) it else File(layout.homeDir)
        }
        val envMap = parseEnvJson(envVarsJson)

        val useOptionalProot = environmentId != "vio-userspace" &&
            prootRuntime.inspectRuntime().prootBinaryFound &&
            File(context.filesDir, "linux/$environmentId").exists()

        val (pb, runtimeKind) = if (useOptionalProot) {
            val (prootPb, mode) = prootRuntime.buildShellProcessBuilder(environmentId, defaultDir, envMap, pathOverride)
            prootPb to if (mode == ExecutionMode.PROOT_LINUX) SessionRuntimeKind.OPTIONAL_PROOT else SessionRuntimeKind.VIO_USERSPACE_BRIDGE
        } else {
            val (userPb, tier) = userspaceRuntime.buildUserspaceProcessBuilder(defaultDir, envMap, pathOverride)
            val kind = if (tier == UserspaceExecutionTier.NATIVE_PREFIX_ELF) {
                SessionRuntimeKind.VIO_NATIVE_ELF
            } else {
                SessionRuntimeKind.VIO_USERSPACE_BRIDGE
            }
            userPb to kind
        }

        val ptyReady = NativePtyBridge.isAvailable
        val banner = buildString {
            when (runtimeKind) {
                SessionRuntimeKind.VIO_NATIVE_ELF -> append("\u001B[95mVio Terminal\u001B[0m • Native ARM64 Userspace (\$PREFIX)\n")
                SessionRuntimeKind.OPTIONAL_PROOT -> append("\u001B[95mVio Terminal\u001B[0m • Optional PRoot ($environmentId)\n")
                SessionRuntimeKind.VIO_USERSPACE_BRIDGE -> {
                    append("\u001B[95mVio Terminal\u001B[0m • Vio Userspace (\$PREFIX) + Host Bridge\n")
                    append("\u001B[90mBuilt-in: pkg (APT/.deb), git (JGit), saf, cd, export, shell utilities\u001B[0m\n")
                }
            }
            append(
                if (ptyReady) "\u001B[92mPTY: kernel forkpty active (TIOCSWINSZ + SIGINT)\u001B[0m\n"
                else "\u001B[93mPTY: Pipe fallback (libvio_pty.so NDK build not packaged)\u001B[0m\n"
            )
            append("\u001B[90mPREFIX=${layout.prefixDir}\u001B[0m\n")
            append("\u001B[90mcwd=${defaultDir.absolutePath}\u001B[0m\n\n$ ")
        }

        val tab = TerminalTabState(
            id = id,
            title = "vsh-${_tabs.value.size + 1}",
            environmentId = environmentId,
            workingDir = defaultDir.absolutePath,
            runtimeKind = runtimeKind,
            ptyActive = ptyReady,
            output = banner,
            isRunning = false
        )
        _tabs.update { it + tab }
        _activeTabId.value = id
        startProcessForTab(id, pb, defaultDir, rows = 24, cols = 80)
        return id
    }

    private fun startProcessForTab(
        tabId: String,
        pb: ProcessBuilder,
        workDir: File,
        rows: Int,
        cols: Int
    ) {
        if (NativePtyBridge.isAvailable) {
            val cmdList = pb.command()
            val exe = cmdList.firstOrNull() ?: "/system/bin/sh"
            val args = cmdList.drop(1)
            val ptyProc = NativePtyBridge.openPtyProcess(
                executable = exe,
                cwd = workDir.absolutePath,
                args = args,
                envMap = pb.environment(),
                rows = rows,
                cols = cols
            )
            if (ptyProc != null) {
                val readJob = scope.launch {
                    runCatching {
                        val buf = ByteArray(4096)
                        val carry = StringBuilder()
                        while (isActive) {
                            val n = NativePtyBridge.read(ptyProc.masterFd, buf)
                            if (n <= 0) break
                            val chunk = String(buf, 0, n, Charsets.UTF_8)
                            val filtered = extractPwdMarkers(tabId, carry, chunk)
                            if (filtered.isNotEmpty()) appendOutput(tabId, filtered, isError = false)
                        }
                    }
                }
                val waitJob = scope.launch {
                    val code = NativePtyBridge.waitForExit(ptyProc.pid)
                    NativePtyBridge.close(ptyProc.masterFd)
                    _tabs.update { list ->
                        list.map {
                            if (it.id == tabId) {
                                it.copy(
                                    isRunning = false,
                                    lastExitCode = code,
                                    output = trimBuffer(it.output + "\n\u001B[90m[PTY shell exited with code $code]\u001B[0m\n")
                                )
                            } else it
                        }
                    }
                }
                handles[tabId] = SessionHandle.NativePty(ptyProc, listOf(readJob, waitJob))
                _tabs.update { list -> list.map { if (it.id == tabId) it.copy(isRunning = true, ptyActive = true) else it } }
                return
            }
        }

        // Pipe ProcessBuilder fallback when NDK libvio_pty.so is unavailable
        try {
            val process = pb.start()
            val writer = BufferedWriter(OutputStreamWriter(process.outputStream))

            val outJob = scope.launch {
                runCatching {
                    val buf = ByteArray(4096)
                    val stream = process.inputStream
                    val lineCarry = StringBuilder()
                    while (isActive) {
                        val read = stream.read(buf)
                        if (read <= 0) break
                        val chunk = String(buf, 0, read, Charsets.UTF_8)
                        val filtered = extractPwdMarkers(tabId, lineCarry, chunk)
                        if (filtered.isNotEmpty()) {
                            appendOutput(tabId, filtered, isError = false)
                        }
                    }
                }
            }

            val errJob = scope.launch {
                runCatching {
                    val buf = ByteArray(4096)
                    val stream = process.errorStream
                    while (isActive) {
                        val read = stream.read(buf)
                        if (read <= 0) break
                        val chunk = String(buf, 0, read, Charsets.UTF_8)
                        appendOutput(tabId, "\u001B[91m$chunk\u001B[0m", isError = true, rawErr = chunk)
                    }
                }
            }

            val waitJob = scope.launch {
                val code = process.waitFor()
                _tabs.update { list ->
                    list.map {
                        if (it.id == tabId) {
                            it.copy(
                                isRunning = false,
                                lastExitCode = code,
                                output = trimBuffer(it.output + "\n\u001B[90m[Shell exited with code $code]\u001B[0m\n")
                            )
                        } else it
                    }
                }
            }

            handles[tabId] = SessionHandle.PipeProcess(process, writer, listOf(outJob, errJob, waitJob))
            _tabs.update { list -> list.map { if (it.id == tabId) it.copy(isRunning = true, ptyActive = false) else it } }
        } catch (e: Exception) {
            appendOutput(tabId, "\u001B[91mFailed to start userspace shell: ${e.message}\u001B[0m\n", isError = true, rawErr = e.message.orEmpty())
        }
    }

    fun resizeSession(tabId: String, cols: Int, rows: Int) {
        val safeCols = cols.coerceIn(24, 300)
        val safeRows = rows.coerceIn(8, 120)
        _tabs.update { list ->
            list.map {
                if (it.id == tabId && (it.cols != safeCols || it.rows != safeRows)) {
                    it.copy(cols = safeCols, rows = safeRows)
                } else it
            }
        }
        val handle = handles[tabId]
        if (handle is SessionHandle.NativePty) {
            scope.launch { NativePtyBridge.resize(handle.pty.masterFd, safeRows, safeCols) }
        }
    }

    private fun extractPwdMarkers(tabId: String, carry: StringBuilder, incoming: String): String {
        carry.append(incoming)
        val out = StringBuilder()
        while (true) {
            val nl = carry.indexOf('\n')
            if (nl < 0) {
                val str = carry.toString()
                if (!str.startsWith(pwdMarkerPrefix) && !pwdMarkerPrefix.startsWith(str)) {
                    out.append(str)
                    carry.setLength(0)
                }
                break
            }
            val line = carry.substring(0, nl + 1)
            carry.delete(0, nl + 1)
            val trimmed = line.trim()
            if (trimmed.startsWith(pwdMarkerPrefix)) {
                val newPwd = trimmed.removePrefix(pwdMarkerPrefix).trim()
                if (newPwd.isNotBlank()) {
                    _tabs.update { list -> list.map { if (it.id == tabId) it.copy(workingDir = newPwd) else it } }
                }
            } else {
                out.append(line)
            }
        }
        return out.toString()
    }

    private fun appendOutput(tabId: String, chunk: String, isError: Boolean, rawErr: String = "") {
        _tabs.update { list ->
            list.map { tab ->
                if (tab.id == tabId) {
                    tab.copy(
                        output = trimBuffer(tab.output + chunk),
                        lastErrorSnippet = if (isError && rawErr.isNotBlank()) rawErr.takeLast(600) else tab.lastErrorSnippet
                    )
                } else tab
            }
        }
    }

    fun sendCommand(tabId: String, command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return

        val tab = _tabs.value.firstOrNull { it.id == tabId } ?: return
        _tabs.update { list ->
            list.map {
                if (it.id == tabId) {
                    val nextHist = (it.history.filterNot { h -> h == trimmed } + trimmed).takeLast(100)
                    it.copy(history = nextHist)
                } else it
            }
        }

        if (trimmed == "clear") {
            clearOutput(tabId)
            return
        }
        if (trimmed == "pkg" || trimmed.startsWith("pkg ")) {
            appendOutput(tabId, "$trimmed\n", isError = false)
            scope.launch { handlePkgCommand(tabId, trimmed) }
            return
        }
        if (trimmed == "saf" || trimmed.startsWith("saf ")) {
            appendOutput(tabId, "$trimmed\n", isError = false)
            scope.launch { handleSafCommand(tabId, trimmed) }
            return
        }
        if (tab.runtimeKind == SessionRuntimeKind.VIO_USERSPACE_BRIDGE && (trimmed == "git" || trimmed.startsWith("git "))) {
            appendOutput(tabId, "$trimmed\n", isError = false)
            scope.launch { handleGitBridgeCommand(tabId, File(tab.workingDir), trimmed) }
            return
        }

        val firstToken = trimmed.split(Regex("\\s+")).firstOrNull().orEmpty()
        val unpackedBin = if (firstToken.isNotBlank()) File(userspaceRuntime.layout().binDir, firstToken) else null
        if (tab.runtimeKind == SessionRuntimeKind.VIO_USERSPACE_BRIDGE &&
            unpackedBin != null && unpackedBin.exists() &&
            !userspaceRuntime.inspect().nativeElfExecutable
        ) {
            appendOutput(
                tabId,
                "$trimmed\n\u001B[93m[Vio W^X Notice] '$firstToken' is unpacked at ${unpackedBin.absolutePath}, " +
                    "but Android 10+ (targetSdk=${context.applicationInfo.targetSdkVersion}) blocks execve() in writable app storage without jniLibs/*.so.\u001B[0m\n",
                isError = false
            )
        }

        if (handles[tabId] == null || !tab.isRunning) {
            restartSession(tabId)
        }
        val activeHandle = handles[tabId] ?: return
        val mutex = writeMutexes.getOrPut(tabId) { Mutex() }
        val payload = "$trimmed\nprintf '\\n${pwdMarkerPrefix}%s\\n\\033[90m[%s]\\033[0m $ ' \"\$PWD\" \"\$PWD\"\n"
        if (activeHandle is SessionHandle.PipeProcess) {
            appendOutput(tabId, "$trimmed\n", isError = false)
        }
        scope.launch(writeDispatcher) {
            mutex.withLock {
                runCatching {
                    when (activeHandle) {
                        is SessionHandle.NativePty -> {
                            NativePtyBridge.write(activeHandle.pty.masterFd, payload.toByteArray(Charsets.UTF_8))
                        }
                        is SessionHandle.PipeProcess -> {
                            activeHandle.writer.write(payload)
                            activeHandle.writer.flush()
                        }
                    }
                }.onFailure { err ->
                    appendOutput(tabId, "\u001B[91mWrite failed: ${err.message}\u001B[0m\n", isError = true, rawErr = err.message.orEmpty())
                }
            }
        }
    }

    private suspend fun handlePkgCommand(tabId: String, command: String) {
        val parts = command.split(Regex("\\s+"))
        val sub = parts.getOrNull(1) ?: "help"
        val arg = parts.getOrNull(2).orEmpty()

        when (sub) {
            "update" -> {
                val repo = packageManager.readRepositoryConfig()
                appendOutput(tabId, "\u001B[36mFetching APT index (${repo.repoUrl} • ${packageManager.currentTermuxArch()})...\u001B[0m\n", false)
                packageManager.refreshRepositoryIndexDetailed().fold(
                    onSuccess = { res ->
                        cachedRepoIndex = res.packages
                        appendOutput(tabId, "\u001B[92mSynced ${res.packages.size} packages (${res.pgpNote})\u001B[0m\n$ ", false)
                    },
                    onFailure = { err ->
                        appendOutput(tabId, "\u001B[91mpkg update failed: ${err.message}\u001B[0m\n$ ", true, err.message.orEmpty())
                    }
                )
            }
            "upgrade" -> {
                appendOutput(tabId, "\u001B[36mChecking installed \$PREFIX packages for upgrades...\u001B[0m\n", false)
                packageManager.refreshRepositoryIndexDetailed().fold(
                    onSuccess = { res ->
                        cachedRepoIndex = res.packages
                        val map = res.packages.associateBy { it.name }
                        val installed = repository.installedPackages.first()
                        val outdated = installed.mapNotNull { inst ->
                            val latest = map[inst.name]
                            if (latest != null && packageManager.compareDebianVersions(latest.version, inst.version) > 0) latest else null
                        }
                        if (outdated.isEmpty()) {
                            appendOutput(tabId, "\u001B[92mAll ${installed.size} installed package(s) are up to date.\u001B[0m\n$ ", false)
                        } else {
                            var upgraded = 0
                            for (pkg in outdated) {
                                val r = packageManager.installPackageWithDependencies(pkg, res.packages)
                                if (r.success) {
                                    upgraded++
                                    recordInstalledPackage(pkg, r.filesExtracted, r.sha256Verified)
                                }
                                appendOutput(tabId, "${r.message}\n", !r.success)
                            }
                            appendOutput(tabId, "\u001B[92mUpgraded $upgraded/${outdated.size} package(s).\u001B[0m\n$ ", false)
                        }
                    },
                    onFailure = { err ->
                        appendOutput(tabId, "\u001B[91mpkg upgrade failed: ${err.message}\u001B[0m\n$ ", true, err.message.orEmpty())
                    }
                )
            }
            "search" -> {
                val pool = cachedRepoIndex.ifEmpty { packageManager.curatedCorePackages() }
                val matches = pool.filter { it.name.contains(arg, true) || it.description.contains(arg, true) }.take(20)
                val out = if (matches.isEmpty()) "No packages matching '$arg'.\n"
                else matches.joinToString("\n") { "${it.name}/${it.version} [${it.architecture}] — ${it.description}" } + "\n"
                appendOutput(tabId, "$out$ ", false)
            }
            "list-installed" -> {
                val installed = repository.installedPackages.first()
                val out = if (installed.isEmpty()) "No packages unpacked in \$PREFIX yet.\n"
                else installed.joinToString("\n") { "${it.name} (${it.version}) • ${it.filesExtracted} files • ${it.status}" } + "\n"
                appendOutput(tabId, "$out$ ", false)
            }
            "files" -> {
                if (arg.isBlank()) {
                    appendOutput(tabId, "Usage: pkg files <package-name>\n$ ", true, "Missing package name")
                    return
                }
                val files = packageManager.getPackageFiles(arg)
                val out = if (files.isEmpty()) "No tracked files for '$arg'.\n" else files.take(60).joinToString("\n") + "\n"
                appendOutput(tabId, "$out$ ", false)
            }
            "owns" -> {
                if (arg.isBlank()) {
                    appendOutput(tabId, "Usage: pkg owns <relative-path-in-prefix>\n$ ", true, "Missing path")
                    return
                }
                val owner = packageManager.findFileOwner(arg)
                val out = if (owner == null) "No package owns '$arg'.\n" else "'$arg' is owned by package '$owner'.\n"
                appendOutput(tabId, "$out$ ", false)
            }
            "cache-list" -> {
                val cached = packageManager.listCachedDebs()
                val out = if (cached.isEmpty()) "Offline .deb cache is empty.\n"
                else cached.joinToString("\n") { "${it.name} (${it.length() / 1024} KB)" } + "\n"
                appendOutput(tabId, "$out$ ", false)
            }
            "cache-clean" -> {
                val deleted = packageManager.clearPackageCache()
                appendOutput(tabId, "Purged $deleted cached .deb archive(s).\n$ ", false)
            }
            "repo" -> {
                val cfg = packageManager.readRepositoryConfig()
                appendOutput(tabId, "deb ${cfg.repoUrl} ${cfg.suite} ${cfg.component}\n$ ", false)
            }
            "install" -> {
                if (arg.isBlank()) {
                    appendOutput(tabId, "Usage: pkg install <package-name>\n$ ", true, "Missing package name")
                    return
                }
                if (cachedRepoIndex.isEmpty()) {
                    appendOutput(tabId, "\u001B[36mRefreshing APT index first...\u001B[0m\n", false)
                    packageManager.refreshRepositoryIndex().onSuccess { cachedRepoIndex = it }
                }
                val pool = cachedRepoIndex.ifEmpty { packageManager.curatedCorePackages() }
                val target = pool.firstOrNull { it.name == arg }
                    ?: packageManager.curatedCorePackages().firstOrNull { it.name == arg }
                if (target == null) {
                    appendOutput(tabId, "\u001B[91mPackage '$arg' not found in repository.\u001B[0m\n$ ", true, "Package not found")
                    return
                }
                appendOutput(tabId, "Resolving dependencies & downloading ${target.name} (${target.version})...\n", false)
                val res = packageManager.installPackageWithDependencies(target, pool)
                if (res.success) {
                    val poolMap = pool.associateBy { it.name }
                    (res.dependenciesInstalled + res.packageName).forEach { pkgName ->
                        val info = poolMap[pkgName] ?: target
                        recordInstalledPackage(info, if (pkgName == res.packageName) res.filesExtracted else 1, res.sha256Verified)
                    }
                    appendOutput(tabId, "\u001B[92m${res.message}\u001B[0m\n$ ", false)
                } else {
                    appendOutput(tabId, "\u001B[91m${res.message}\u001B[0m\n$ ", true, res.message)
                }
            }
            "remove", "uninstall" -> {
                if (arg.isBlank()) {
                    appendOutput(tabId, "Usage: pkg remove <package-name>\n$ ", true, "Missing package name")
                    return
                }
                val res = packageManager.removePackage(arg)
                repository.deleteInstalledPackage(arg)
                appendOutput(tabId, "\u001B[92m${res.message}\u001B[0m\n$ ", false)
            }
            else -> {
                appendOutput(
                    tabId,
                    "Vio pkg (Termux/Debian-compatible APT client)\n" +
                        "  pkg update             Refresh index & verify InRelease SHA-256\n" +
                        "  pkg upgrade            Upgrade installed packages in \$PREFIX\n" +
                        "  pkg search <query>     Search packages\n" +
                        "  pkg install <name>     Resolve constraints, check conflicts, verify SHA-256 & unpack .deb\n" +
                        "  pkg remove <name>      Remove package files & ownership\n" +
                        "  pkg files <name>       List files owned by package\n" +
                        "  pkg owns <relpath>     Find which package owns a file\n" +
                        "  pkg cache-list|clean   Inspect or purge cached .deb files\n" +
                        "  pkg repo               Show active sources.list entry\n" +
                        "  pkg list-installed     List packages in \$PREFIX\n$ ",
                    false
                )
            }
        }
    }

    private suspend fun recordInstalledPackage(info: RepoPackageInfo, filesCount: Int, shaVerified: Boolean) {
        val execTier = userspaceRuntime.inspect().nativeElfExecutable
        repository.upsertInstalledPackage(
            InstalledPackageEntity(
                name = info.name,
                version = info.version,
                architecture = info.architecture,
                description = info.description,
                category = info.category,
                filesExtracted = filesCount,
                sizeBytes = info.sizeBytes,
                sha256Verified = shaVerified,
                status = if (execTier) "INSTALLED" else "UNPACKED_NO_EXEC"
            )
        )
    }

    private suspend fun handleSafCommand(tabId: String, command: String) {
        val workspaces = repository.workspaces.first()
        val sub = command.split(Regex("\\s+")).getOrNull(1) ?: "ls"
        if (sub == "ls") {
            val lines = workspaces.joinToString("\n") { w ->
                val kind = if (w.isSafUri) "SAF" else "LOCAL"
                "[$kind] ${w.name} -> ${w.rootUriOrPath}"
            }
            appendOutput(tabId, "$lines\n$ ", false)
        } else {
            appendOutput(tabId, "Usage: saf ls\n$ ", false)
        }
    }

    private suspend fun handleGitBridgeCommand(tabId: String, cwd: File, command: String) {
        val parts = command.split(Regex("\\s+"))
        val sub = parts.getOrNull(1) ?: "status"
        val out = when (sub) {
            "--version", "version" -> "git version 2.x (Vio JGit 5.13 Embedded Engine)"
            "init" -> gitManager.initRepo(cwd).fold({ it }, { "fatal: ${it.message}" })
            "status" -> {
                val st = gitManager.inspectRepo(cwd)
                if (!st.isRepo) "fatal: not a git repository (run `git init`)"
                else if (parts.contains("-sb") || parts.contains("-s")) {
                    buildString {
                        appendLine("## ${st.currentBranch}")
                        st.modifiedFiles.forEach { appendLine(" M $it") }
                        st.stagedFiles.forEach { appendLine("A  $it") }
                        st.untrackedFiles.forEach { appendLine("?? $it") }
                    }.trimEnd()
                } else {
                    "On branch ${st.currentBranch}\nModified: ${st.modifiedFiles}\nUntracked: ${st.untrackedFiles}\nStaged: ${st.stagedFiles}"
                }
            }
            "add" -> {
                val pattern = parts.getOrNull(2) ?: "."
                gitManager.stagePath(cwd, pattern).fold({ it }, { "fatal: ${it.message}" })
            }
            "branch" -> {
                val st = gitManager.inspectRepo(cwd)
                if (!st.isRepo) "fatal: not a git repository"
                else st.branches.joinToString("\n") { if (it == st.currentBranch) "* $it" else "  $it" }
            }
            "checkout" -> {
                val createNew = parts.contains("-b")
                val brName = parts.lastOrNull { !it.startsWith("-") && it != "checkout" }.orEmpty()
                if (brName.isBlank()) "Usage: git checkout [-b] <branch>"
                else gitManager.createOrCheckoutBranch(cwd, brName, createNew).fold({ it }, { "error: ${it.message}" })
            }
            "remote" -> {
                val st = gitManager.inspectRepo(cwd)
                if (!st.isRepo) "fatal: not a git repository"
                else if (st.remoteUrl.isBlank()) "(no remotes configured)"
                else "origin\t${st.remoteUrl} (fetch)\norigin\t${st.remoteUrl} (push)"
            }
            "log" -> {
                val st = gitManager.inspectRepo(cwd)
                if (!st.isRepo) "fatal: not a git repository"
                else st.recentCommits.joinToString("\n") { "${it.shortHash} ${it.message} (${it.author}, ${it.dateFormatted})" }
                    .ifBlank { "No commits yet." }
            }
            "diff" -> {
                val st = gitManager.inspectRepo(cwd)
                st.workingDiff.ifBlank { "(no unstaged changes)" }
            }
            "commit" -> {
                val msg = command.substringAfter("-m", "").trim().trim('"', '\'')
                if (msg.isBlank()) "Usage: git commit -m \"message\""
                else gitManager.stageAllAndCommit(cwd, msg).fold({ it }, { "error: ${it.message}" })
            }
            else -> "JGit Bridge supports: git --version, init, status [-sb], add <path>, branch, checkout [-b] <br>, log, diff, remote, commit -m \"msg\"."
        }
        appendOutput(tabId, "$out\n$ ", false)
    }

    fun sendRawInput(tabId: String, raw: String) {
        val handle = handles[tabId] ?: return
        scope.launch {
            runCatching {
                when (handle) {
                    is SessionHandle.NativePty -> NativePtyBridge.write(handle.pty.masterFd, raw.toByteArray(Charsets.UTF_8))
                    is SessionHandle.PipeProcess -> {
                        handle.writer.write(raw)
                        handle.writer.flush()
                    }
                }
            }
        }
    }

    fun sendInterruptCtrlC(tabId: String) {
        val handle = handles[tabId]
        if (handle is SessionHandle.NativePty) {
            scope.launch {
                NativePtyBridge.write(handle.pty.masterFd, byteArrayOf(0x03))
                NativePtyBridge.sendSignal(handle.pty.pid, NativePtyBridge.SIGINT)
            }
            appendOutput(tabId, "^C", isError = false)
        } else {
            appendOutput(tabId, "^C (pipe fallback restarting shell)\n", isError = false)
            restartSession(tabId)
        }
    }

    fun clearOutput(tabId: String) {
        _tabs.update { list ->
            list.map { if (it.id == tabId) it.copy(output = "$ ", lastErrorSnippet = "") else it }
        }
    }

    fun restartSession(tabId: String) {
        val existing = _tabs.value.firstOrNull { it.id == tabId } ?: return
        killHandle(tabId)
        val dir = File(existing.workingDir)
        val (pb, _) = userspaceRuntime.buildUserspaceProcessBuilder(dir)
        startProcessForTab(tabId, pb, dir, existing.rows, existing.cols)
    }

    fun selectTab(tabId: String) {
        _activeTabId.value = tabId
    }

    fun closeTab(tabId: String) {
        killHandle(tabId)
        _tabs.update { list -> list.filterNot { it.id == tabId } }
        if (_activeTabId.value == tabId) {
            _activeTabId.value = _tabs.value.lastOrNull()?.id
        }
    }

    fun autocompletePrefix(tabId: String, currentInput: String): List<String> {
        val tab = _tabs.value.firstOrNull { it.id == tabId } ?: return emptyList()
        val token = currentInput.substringAfterLast(' ').trim()
        val dirFiles = File(tab.workingDir).listFiles()?.map { if (it.isDirectory) "${it.name}/" else it.name } ?: emptyList()
        val binFiles = File(userspaceRuntime.layout().binDir).listFiles()?.map { it.name } ?: emptyList()
        val builtins = listOf(
            "pkg", "pkg update", "pkg upgrade", "pkg search", "pkg install",
            "pkg remove", "pkg files", "pkg owns", "pkg cache-list", "pkg repo",
            "pkg list-installed", "git", "saf ls", "ls", "cd", "pwd", "cat",
            "mkdir", "rm", "cp", "mv", "grep", "find", "env", "uname", "clear"
        )
        val candidates = (dirFiles + binFiles + builtins).distinct()
        return if (token.isBlank()) candidates.take(8) else candidates.filter { it.startsWith(token) }.take(8)
    }

    private fun killHandle(tabId: String) {
        handles.remove(tabId)?.let { h ->
            when (h) {
                is SessionHandle.NativePty -> {
                    NativePtyBridge.sendSignal(h.pty.pid, NativePtyBridge.SIGTERM)
                    NativePtyBridge.close(h.pty.masterFd)
                    h.jobs.forEach { it.cancel() }
                }
                is SessionHandle.PipeProcess -> {
                    runCatching { h.writer.close() }
                    runCatching { h.process.destroy() }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        runCatching { h.process.destroyForcibly() }
                    }
                    h.jobs.forEach { it.cancel() }
                }
            }
        }
    }

    fun shutdownAll() {
        handles.keys.toList().forEach { killHandle(it) }
        scope.cancel()
    }

    private fun trimBuffer(text: String): String {
        val maxLen = 40_000
        return if (text.length > maxLen) text.takeLast(maxLen) else text
    }

    private fun parseEnvJson(json: String): Map<String, String> {
        return runCatching {
            val obj = JSONObject(json)
            buildMap { obj.keys().forEach { k -> put(k, obj.optString(k)) } }
        }.getOrDefault(emptyMap())
    }
}
