package com.example.domain.userspace

import android.content.Context
import android.os.Build
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.ArchiveEntry
import org.apache.commons.compress.archivers.ArchiveInputStream
import org.apache.commons.compress.archivers.ar.ArArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class AptRepoConfig(
    val repoUrl: String = "https://packages.termux.dev/apt/termux-main",
    val suite: String = "stable",
    val component: String = "main"
)

data class PackageInstallResult(
    val success: Boolean,
    val packageName: String,
    val version: String,
    val filesExtracted: Int,
    val sha256Verified: Boolean,
    val dependenciesInstalled: List<String> = emptyList(),
    val message: String,
    val logs: List<String> = emptyList()
)

data class PackageRemoveResult(
    val success: Boolean,
    val packageName: String,
    val filesRemoved: Int,
    val message: String
)

data class PackageIndexRefreshResult(
    val packages: List<RepoPackageInfo>,
    val inReleaseSha256Verified: Boolean,
    val pgpVerified: Boolean,
    val pgpNote: String,
    val fromCache: Boolean,
    val repoConfig: AptRepoConfig
)

/**
 * Termux/Debian-compatible APT/.deb package manager for Vio Userspace ($PREFIX = filesDir/usr).
 *
 * Implements:
 * - Configurable `$PREFIX/etc/apt/sources.list` repositories
 * - `InRelease` SHA-256 verification + honest OpenPGP (`gpgv` + `$PREFIX/etc/apt/trusted.gpg.d`) inspection
 * - Debian version constraint comparison (`>=`, `<=`, `=`, `<<`, `>>`) & `Conflicts:` validation
 * - Topological dependency resolution with cycle protection
 * - Pre-flight storage check, atomic `.deb.part` streaming, SHA-256 verification
 * - File ownership & cross-package conflict detection (`var/lib/vio-pkg/info/<pkg>.list`)
 * - Safe extraction (`.gz`, `.xz`, raw `.tar`; explicit diagnostic error for `.zst`) with symlinks & hardlinks
 * - Rollback on corrupted archives, offline `.deb` cache, upgrade, and clean removal
 */
class VioPackageManager(
    private val context: Context,
    private val userspaceRuntime: UserspaceRuntime
) {
    private val defaultRepoUrl = "https://packages.termux.dev/apt/termux-main"
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun currentTermuxArch(): String {
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
        return when {
            abi.contains("arm64") -> "aarch64"
            abi.contains("x86_64") -> "x86_64"
            abi.contains("armeabi") -> "arm"
            abi.contains("x86") -> "i686"
            else -> "aarch64"
        }
    }

    fun readRepositoryConfig(): AptRepoConfig {
        val layout = userspaceRuntime.ensureUserspaceBootstrapped()
        val sourcesFile = File(layout.etcDir, "apt/sources.list")
        if (!sourcesFile.exists()) return AptRepoConfig()
        val line = sourcesFile.readLines()
            .map { it.trim() }
            .firstOrNull { it.startsWith("deb ") }
            ?: return AptRepoConfig()
        val tokens = line.split(Regex("\\s+"))
        val url = tokens.getOrNull(1)?.trimEnd('/') ?: defaultRepoUrl
        val suite = tokens.getOrNull(2) ?: "stable"
        val comp = tokens.getOrNull(3) ?: "main"
        return AptRepoConfig(url, suite, comp)
    }

    fun saveRepositoryConfig(config: AptRepoConfig): AptRepoConfig {
        val layout = userspaceRuntime.ensureUserspaceBootstrapped()
        val clean = AptRepoConfig(
            repoUrl = config.repoUrl.trim().trimEnd('/').ifBlank { defaultRepoUrl },
            suite = config.suite.trim().ifBlank { "stable" },
            component = config.component.trim().ifBlank { "main" }
        )
        val sourcesFile = File(layout.etcDir, "apt/sources.list").apply { parentFile?.mkdirs() }
        sourcesFile.writeText(
            """
            # Vio Terminal APT Repository Configuration
            deb ${clean.repoUrl} ${clean.suite} ${clean.component}
            """.trimIndent() + "\n"
        )
        return clean
    }

    fun resetRepositoryConfig(): AptRepoConfig = saveRepositoryConfig(AptRepoConfig())

    fun curatedCorePackages(): List<RepoPackageInfo> {
        val arch = currentTermuxArch()
        return listOf(
            RepoPackageInfo("bash", "5.2.37", arch, "GNU Bourne-Again SHell", listOf("ncurses", "readline"), "", 820_000, "", "Shell", "GPL-3.0"),
            RepoPackageInfo("coreutils", "9.6", arch, "GNU basic file, shell and text utilities", listOf("libandroid-support", "libiconv"), "", 1_900_000, "", "GNU Core", "GPL-3.0"),
            RepoPackageInfo("findutils", "4.10.0", arch, "GNU find, xargs, and locate utilities", listOf("libandroid-support"), "", 310_000, "", "GNU Core", "GPL-3.0"),
            RepoPackageInfo("grep", "3.11", arch, "GNU regular expression pattern matcher", listOf("pcre2"), "", 240_000, "", "GNU Core", "GPL-3.0"),
            RepoPackageInfo("sed", "4.9", arch, "GNU stream editor for filtering text", listOf("libandroid-support"), "", 180_000, "", "GNU Core", "GPL-3.0"),
            RepoPackageInfo("gawk", "5.3.1", arch, "GNU Awk pattern scanning & processing language", listOf("libgmp", "libmpfr", "readline"), "", 720_000, "", "GNU Core", "GPL-3.0"),
            RepoPackageInfo("tar", "1.35", arch, "GNU tar tape archiver", listOf("libandroid-support", "libiconv"), "", 420_000, "", "Archives", "GPL-3.0"),
            RepoPackageInfo("gzip", "1.13", arch, "GNU data compression utilities", emptyList(), "", 110_000, "", "Archives", "GPL-3.0"),
            RepoPackageInfo("nano", "8.3", arch, "Small & friendly terminal text editor", listOf("ncurses"), "", 320_000, "", "Editors", "GPL-3.0"),
            RepoPackageInfo("vim", "9.1.1000", arch, "Vi IMproved terminal text editor", listOf("ncurses", "libiconv"), "", 4_200_000, "", "Editors", "Vim License"),
            RepoPackageInfo("neovim", "0.10.4", arch, "Hyperextensible Vim-based text editor", listOf("luajit", "libuv"), "", 5_100_000, "", "Editors", "Apache-2.0"),
            RepoPackageInfo("less", "668", arch, "Terminal pager utility", listOf("ncurses", "pcre2"), "", 150_000, "", "Utilities", "GPL-3.0 / BSD"),
            RepoPackageInfo("procps", "3.3.17", arch, "Process monitoring utilities (ps, top, free, uptime where permitted)", listOf("ncurses"), "", 260_000, "", "System", "GPL-2.0"),
            RepoPackageInfo("curl", "8.12.1", arch, "HTTP/HTTPS transfer CLI", listOf("openssl", "zlib"), "", 390_000, "", "Network", "MIT/curl"),
            RepoPackageInfo("wget", "1.25.0", arch, "Non-interactive network downloader", listOf("openssl", "zlib", "pcre2"), "", 460_000, "", "Network", "GPL-3.0"),
            RepoPackageInfo("jq", "1.7.1", arch, "Command-line JSON processor", listOf("oniguruma"), "", 260_000, "", "Utilities", "MIT"),
            RepoPackageInfo("python", "3.12.9", arch, "Python 3 interpreter & pip", listOf("openssl", "libffi", "zlib"), "", 18_500_000, "", "Runtimes", "PSF-2.0"),
            RepoPackageInfo("git", "2.48.1", arch, "Fast distributed version control system", listOf("libcurl", "openssl", "zlib"), "", 6_400_000, "", "VCS", "GPL-2.0"),
            RepoPackageInfo("nodejs", "22.13.1", arch, "Node.js JavaScript runtime & npm", listOf("openssl", "c-ares", "libuv"), "", 24_000_000, "", "Runtimes", "MIT"),
            RepoPackageInfo("openssh", "9.9p2", arch, "OpenSSH client & key utilities", listOf("openssl", "ldns", "zlib"), "", 1_450_000, "", "Network", "BSD"),
            RepoPackageInfo("clang", "19.1.7", arch, "C/C++ compiler frontend & toolchain", listOf("lld", "llvm"), "", 42_000_000, "", "Build", "Apache-2.0"),
            RepoPackageInfo("make", "4.4.1", arch, "GNU Make build automation", emptyList(), "", 280_000, "", "Build", "GPL-3.0"),
            RepoPackageInfo("tmux", "3.5a", arch, "Terminal multiplexer", listOf("libevent", "ncurses"), "", 440_000, "", "Shell", "ISC"),
            RepoPackageInfo("proot", "5.1.107", arch, "Optional user-space chroot for Debian/Ubuntu/Alpine", listOf("libtalloc"), "", 180_000, "", "Optional PRoot", "GPL-2.0")
        )
    }

    suspend fun refreshRepositoryIndexDetailed(): Result<PackageIndexRefreshResult> = withContext(Dispatchers.IO) {
        val layout = userspaceRuntime.ensureUserspaceBootstrapped()
        val cacheFile = File(layout.prefixDir, "var/cache/apt/Packages.cache")
        val inReleaseCache = File(layout.prefixDir, "var/cache/apt/InRelease.cache")
        val arch = currentTermuxArch()
        val repo = readRepositoryConfig()

        runCatching {
            val inReleaseText = runCatching {
                client.newCall(Request.Builder().url("${repo.repoUrl}/dists/${repo.suite}/InRelease").build()).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }
            }.getOrDefault("")

            if (inReleaseText.isNotBlank()) {
                inReleaseCache.parentFile?.mkdirs()
                inReleaseCache.writeText(inReleaseText.take(250_000))
            }

            val expectedPackagesSha = if (inReleaseText.isNotBlank()) {
                parseInReleasePackagesSha256(inReleaseText, arch, repo.component)
            } else null

            val (pgpVerified, pgpStatusMsg) = verifyInReleaseOpenPgp(inReleaseText, layout)

            val indexUrl = "${repo.repoUrl}/dists/${repo.suite}/${repo.component}/binary-$arch/Packages"
            val text = client.newCall(Request.Builder().url(indexUrl).build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("APT index HTTP ${resp.code} at $indexUrl")
                resp.body?.string() ?: throw IllegalStateException("Empty Packages index")
            }

            val actualSha = sha256Hex(text.toByteArray(Charsets.UTF_8))
            val verifiedAgainstInRelease = if (expectedPackagesSha != null) {
                if (!expectedPackagesSha.equals(actualSha, ignoreCase = true)) {
                    throw SecurityException("APT Packages SHA-256 mismatch against InRelease!")
                }
                true
            } else {
                false
            }

            val parsed = parseAptPackagesIndex(text, arch)
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(text.take(2_500_000))
            PackageIndexRefreshResult(
                packages = parsed,
                inReleaseSha256Verified = verifiedAgainstInRelease,
                pgpVerified = pgpVerified,
                pgpNote = buildString {
                    if (verifiedAgainstInRelease) {
                        append("Packages SHA-256 matched InRelease over TLS. ")
                    } else {
                        append("Downloaded over HTTPS TLS; InRelease digest unavailable. ")
                    }
                    append(pgpStatusMsg)
                },
                fromCache = false,
                repoConfig = repo
            )
        }.recoverCatching { netErr ->
            if (cacheFile.exists() && cacheFile.length() > 0L) {
                val cached = parseAptPackagesIndex(cacheFile.readText(), arch)
                if (cached.isNotEmpty()) {
                    return@recoverCatching PackageIndexRefreshResult(
                        packages = cached,
                        inReleaseSha256Verified = false,
                        pgpVerified = false,
                        pgpNote = "Loaded offline APT index cache (${netErr.message}).",
                        fromCache = true,
                        repoConfig = repo
                    )
                }
            }
            throw netErr
        }
    }

    suspend fun refreshRepositoryIndex(): Result<List<RepoPackageInfo>> {
        return refreshRepositoryIndexDetailed().map { it.packages }
    }

    /**
     * Checks OpenPGP clearsigned `InRelease`: parses PGP signature header honestly and delegates
     * cryptographic verification to `$PREFIX/bin/gpgv` + `$PREFIX/etc/apt/trusted.gpg.d/` if both exist.
     * Never falsifies PGP verification if no keyring/verifier is available.
     */
    internal fun verifyInReleaseOpenPgp(inReleaseText: String, layout: UserspaceLayout): Pair<Boolean, String> {
        if (!inReleaseText.contains("-----BEGIN PGP SIGNATURE-----")) {
            return false to "No OpenPGP signature block in InRelease."
        }
        val keyringFiles = File(layout.etcDir, "apt/trusted.gpg.d").listFiles()
            ?.filter { it.isFile && (it.name.endsWith(".gpg") || it.name.endsWith(".asc") || it.name.endsWith(".kbx")) }
            .orEmpty()
        val gpgv = File(layout.binDir, "gpgv")
        if (gpgv.exists() && userspaceRuntime.probeExecutableFile(gpgv, listOf("--version")) && keyringFiles.isNotEmpty()) {
            val tmpSig = File(layout.tmpDir, "inrelease_verify.asc").apply { writeText(inReleaseText) }
            val ok = runCatching {
                val cmd = mutableListOf(gpgv.absolutePath)
                keyringFiles.forEach { kf -> cmd.addAll(listOf("--keyring", kf.absolutePath)) }
                cmd.add(tmpSig.absolutePath)
                val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
                proc.waitFor(5, TimeUnit.SECONDS) && proc.exitValue() == 0
            }.getOrDefault(false)
            tmpSig.delete()
            return if (ok) {
                true to "OpenPGP signature verified via trusted keyring."
            } else {
                false to "OpenPGP gpgv verification failed against trusted keyring."
            }
        }
        return false to "OpenPGP cryptographic verification unverified (requires executable gpgv + trusted key in \$PREFIX/etc/apt/trusted.gpg.d)."
    }

    internal fun parseInReleasePackagesSha256(
        inReleaseText: String,
        arch: String,
        component: String = "main"
    ): String? {
        val targetRel = "$component/binary-$arch/Packages"
        var inSha256Block = false
        for (line in inReleaseText.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed == "SHA256:") {
                inSha256Block = true
                continue
            }
            if (inSha256Block) {
                if (trimmed.endsWith(":") && !trimmed.contains(" ")) break
                val parts = trimmed.split(Regex("\\s+"))
                if (parts.size >= 3 && parts[0].length == 64 && parts[2] == targetRel) {
                    return parts[0]
                }
            }
        }
        return null
    }

    internal fun parseAptPackagesIndex(raw: String, arch: String): List<RepoPackageInfo> {
        val coreNames = curatedCorePackages().associateBy { it.name }
        val results = mutableListOf<RepoPackageInfo>()
        var name = ""
        var version = ""
        var desc = ""
        var filename = ""
        var sha256 = ""
        var size = 0L
        var depends = emptyList<String>()
        var constraints = emptyMap<String, String>()
        var conflicts = emptyList<String>()

        fun flush() {
            if (name.isNotBlank() && filename.isNotBlank()) {
                val core = coreNames[name]
                val cat = core?.category ?: when {
                    name.startsWith("python") || name.startsWith("node") || name.startsWith("ruby") -> "Runtimes"
                    name.contains("git") || name.contains("ssh") || name == "curl" || name == "wget" -> "Network"
                    name in setOf("bash", "zsh", "fish", "tmux") -> "Shell"
                    name == "proot" -> "Optional PRoot"
                    else -> "Packages"
                }
                results.add(
                    RepoPackageInfo(
                        name = name,
                        version = version,
                        architecture = arch,
                        description = desc.ifBlank { "Termux $arch package" },
                        depends = depends,
                        filename = filename,
                        sizeBytes = size,
                        sha256 = sha256,
                        category = cat,
                        license = core?.license ?: "Open Source",
                        versionConstraints = constraints,
                        conflicts = conflicts
                    )
                )
            }
            name = ""; version = ""; desc = ""; filename = ""; sha256 = ""; size = 0L
            depends = emptyList(); constraints = emptyMap(); conflicts = emptyList()
        }

        raw.lineSequence().forEach { line ->
            if (line.isBlank()) {
                flush()
            } else when {
                line.startsWith("Package: ") -> name = line.removePrefix("Package: ").trim()
                line.startsWith("Version: ") -> version = line.removePrefix("Version: ").trim()
                line.startsWith("Description: ") -> desc = line.removePrefix("Description: ").trim()
                line.startsWith("Filename: ") -> filename = line.removePrefix("Filename: ").trim()
                line.startsWith("SHA256: ") -> sha256 = line.removePrefix("SHA256: ").trim()
                line.startsWith("Size: ") -> size = line.removePrefix("Size: ").trim().toLongOrNull() ?: 0L
                line.startsWith("Depends: ") -> {
                    val depList = mutableListOf<String>()
                    val map = mutableMapOf<String, String>()
                    line.removePrefix("Depends: ").split(",").forEach { rawDep ->
                        val firstAlt = rawDep.substringBefore("|").trim()
                        val pkgName = firstAlt.substringBefore(" ").substringBefore("(").trim()
                        if (pkgName.isNotBlank()) {
                            depList.add(pkgName)
                            val parenOpen = firstAlt.indexOf('(')
                            val parenClose = firstAlt.indexOf(')')
                            if (parenOpen >= 0 && parenClose > parenOpen) {
                                map[pkgName] = firstAlt.substring(parenOpen + 1, parenClose).trim()
                            }
                        }
                    }
                    depends = depList
                    constraints = map
                }
                line.startsWith("Conflicts: ") -> {
                    conflicts = line.removePrefix("Conflicts: ").split(",")
                        .map { it.trim().substringBefore(" ").substringBefore("(").trim() }
                        .filter { it.isNotBlank() }
                }
            }
        }
        flush()

        val priority = curatedCorePackages().map { it.name }.withIndex().associate { it.value to it.index }
        return results.sortedWith(compareBy<RepoPackageInfo> { priority[it.name] ?: Int.MAX_VALUE }.thenBy { it.name })
    }

    /**
     * Compares Debian-style package versions (`[epoch:]upstream[-debian_revision]`),
     * handling `~` (sorts before everything, including empty string) and numeric segments.
     */
    fun compareDebianVersions(a: String, b: String): Int {
        fun splitEpoch(v: String): Pair<Int, String> {
            val idx = v.indexOf(':')
            return if (idx > 0) (v.substring(0, idx).toIntOrNull() ?: 0) to v.substring(idx + 1) else 0 to v
        }
        fun splitRev(v: String): Pair<String, String> {
            val idx = v.lastIndexOf('-')
            return if (idx >= 0) v.substring(0, idx) to v.substring(idx + 1) else v to ""
        }
        fun cmpPart(x: String, y: String): Int {
            var i = 0
            var j = 0
            fun charOrder(c: Char): Int = when {
                c == '~' -> -1
                c.isDigit() -> 0
                c.isLetter() -> c.code
                else -> c.code + 256
            }
            while (i < x.length || j < y.length) {
                while ((i < x.length && !x[i].isDigit()) || (j < y.length && !y[j].isDigit())) {
                    val cx = if (i < x.length) charOrder(x[i]) else 0
                    val cy = if (j < y.length) charOrder(y[j]) else 0
                    if (cx != cy) return cx.compareTo(cy)
                    if (i < x.length) i++
                    if (j < y.length) j++
                }
                val startI = i
                while (i < x.length && x[i].isDigit()) i++
                val startJ = j
                while (j < y.length && y[j].isDigit()) j++
                val numX = x.substring(startI, i).trimStart('0').ifEmpty { "0" }
                val numY = y.substring(startJ, j).trimStart('0').ifEmpty { "0" }
                if (numX.length != numY.length) return numX.length.compareTo(numY.length)
                val cmp = numX.compareTo(numY)
                if (cmp != 0) return cmp
            }
            return 0
        }

        val (ea, ra) = splitEpoch(a.trim())
        val (eb, rb) = splitEpoch(b.trim())
        if (ea != eb) return ea.compareTo(eb)
        val (ua, da) = splitRev(ra)
        val (ub, db) = splitRev(rb)
        val uCmp = cmpPart(ua, ub)
        return if (uCmp != 0) uCmp else cmpPart(da, db)
    }

    fun satisfiesVersionConstraint(candidateVersion: String, constraint: String): Boolean {
        val trimmed = constraint.trim()
        if (trimmed.isBlank()) return true
        val ops = listOf(">=", "<=", "<<", ">>", "=")
        val op = ops.firstOrNull { trimmed.startsWith(it) } ?: return true
        val reqVer = trimmed.removePrefix(op).trim()
        val cmp = compareDebianVersions(candidateVersion, reqVer)
        return when (op) {
            ">=" -> cmp >= 0
            "<=" -> cmp <= 0
            "<<" -> cmp < 0
            ">>" -> cmp > 0
            "=" -> cmp == 0
            else -> true
        }
    }

    internal fun resolveDependencyOrder(
        targetName: String,
        catalog: Map<String, RepoPackageInfo>,
        installedVersions: Map<String, String> = readInstalledStatusMap()
    ): List<RepoPackageInfo> {
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()
        val ordered = mutableListOf<RepoPackageInfo>()

        fun dfs(pkgName: String) {
            if (pkgName in visited || pkgName in visiting) return
            val info = catalog[pkgName] ?: return

            // Check conflicts against already-installed packages
            val conflicting = info.conflicts.firstOrNull { it in installedVersions.keys && it != pkgName }
            if (conflicting != null) {
                throw IllegalStateException("Package '$pkgName' conflicts with installed package '$conflicting'.")
            }

            visiting.add(pkgName)
            info.depends.forEach { dep ->
                val constraint = info.versionConstraints[dep].orEmpty()
                val installedVer = installedVersions[dep]
                val candidate = catalog[dep]
                if (installedVer != null && constraint.isNotBlank() && !satisfiesVersionConstraint(installedVer, constraint)) {
                    // Installed version doesn't satisfy constraint; check if repo has newer version
                    if (candidate != null && satisfiesVersionConstraint(candidate.version, constraint)) {
                        dfs(dep)
                    } else {
                        throw IllegalStateException("Dependency '$dep' version $installedVer does not satisfy ($constraint) for '$pkgName'.")
                    }
                } else if (installedVer == null) {
                    if (candidate != null && constraint.isNotBlank() && !satisfiesVersionConstraint(candidate.version, constraint)) {
                        throw IllegalStateException("Available '$dep' (${candidate.version}) does not satisfy ($constraint) required by '$pkgName'.")
                    }
                    dfs(dep)
                }
            }
            visiting.remove(pkgName)
            visited.add(pkgName)
            ordered.add(info)
        }

        dfs(targetName)
        return ordered
    }

    // Legacy overload preserved for compatibility
    internal fun resolveDependencyOrder(
        targetName: String,
        catalog: Map<String, RepoPackageInfo>,
        alreadyInstalled: Set<String>
    ): List<RepoPackageInfo> = resolveDependencyOrder(
        targetName = targetName,
        catalog = catalog,
        installedVersions = alreadyInstalled.associateWith { catalog[it]?.version ?: "0" }
    )

    suspend fun installPackageWithDependencies(
        pkg: RepoPackageInfo,
        catalogList: List<RepoPackageInfo>,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): PackageInstallResult = withContext(Dispatchers.IO) {
        val logs = mutableListOf<String>()
        val catalogMap = catalogList.associateBy { it.name } + (pkg.name to pkg)
        val installedMap = readInstalledStatusMap()

        val plan = try {
            onProgress(0.05f, "Resolving dependencies & version constraints for ${pkg.name}...")
            resolveDependencyOrder(pkg.name, catalogMap, installedMap).ifEmpty { listOf(pkg) }
        } catch (e: Exception) {
            return@withContext PackageInstallResult(
                success = false,
                packageName = pkg.name,
                version = pkg.version,
                filesExtracted = 0,
                sha256Verified = false,
                message = e.message ?: "Dependency resolution error",
                logs = listOf("Dependency resolution failed: ${e.message}")
            )
        }

        val depsInstalled = mutableListOf<String>()
        var totalFiles = 0
        var lastResult: PackageInstallResult? = null
        val totalSteps = plan.size.coerceAtLeast(1)

        for ((idx, item) in plan.withIndex()) {
            if (item.name != pkg.name && item.filename.isBlank()) {
                logs.add("Skipped metadata-only dep ${item.name} (refresh index to resolve download URL)")
                continue
            }
            val stepBase = (idx.toFloat() / totalSteps)
            onProgress(stepBase + 0.1f / totalSteps, "Installing ${item.name} (${item.version})...")
            val res = installPackage(item)
            logs.addAll(res.logs)
            if (!res.success) {
                return@withContext res.copy(
                    packageName = pkg.name,
                    dependenciesInstalled = depsInstalled,
                    message = if (item.name == pkg.name) res.message else "Dependency '${item.name}' failed: ${res.message}",
                    logs = logs
                )
            }
            totalFiles += res.filesExtracted
            if (item.name != pkg.name) depsInstalled.add(item.name)
            lastResult = res
            onProgress((idx + 1f) / totalSteps, "Completed ${item.name}")
        }

        val rootRes = lastResult ?: return@withContext installPackage(pkg)
        rootRes.copy(
            packageName = pkg.name,
            version = pkg.version,
            filesExtracted = totalFiles,
            dependenciesInstalled = depsInstalled,
            message = buildString {
                append(rootRes.message)
                if (depsInstalled.isNotEmpty()) {
                    append(" Dependencies resolved & unpacked: ${depsInstalled.joinToString(", ")}.")
                }
            },
            logs = logs
        )
    }

    suspend fun installPackage(pkg: RepoPackageInfo): PackageInstallResult = withContext(Dispatchers.IO) {
        val layout = userspaceRuntime.ensureUserspaceBootstrapped()
        val logs = mutableListOf<String>()
        if (pkg.filename.isBlank()) {
            return@withContext PackageInstallResult(
                success = false,
                packageName = pkg.name,
                version = pkg.version,
                filesExtracted = 0,
                sha256Verified = false,
                message = "Run `pkg update` (Refresh Index) first to resolve official .deb download path for ${pkg.name}.",
                logs = listOf("Missing Filename path for ${pkg.name}; refresh APT index first.")
            )
        }

        val freeBytes = runCatching {
            val sf = StatFs(layout.prefixDir)
            sf.availableBlocksLong * sf.blockSizeLong
        }.getOrDefault(Long.MAX_VALUE)
        val requiredBytes = (pkg.sizeBytes * 3L).coerceAtLeast(4L * 1024L * 1024L)
        if (freeBytes < requiredBytes) {
            return@withContext PackageInstallResult(
                success = false,
                packageName = pkg.name,
                version = pkg.version,
                filesExtracted = 0,
                sha256Verified = false,
                message = "Insufficient storage: ${freeBytes / (1024 * 1024)} MB free, requires ~${requiredBytes / (1024 * 1024)} MB."
            )
        }

        val repo = readRepositoryConfig()
        val url = "${repo.repoUrl}/${pkg.filename.trimStart('/')}"
        val cacheDir = File(layout.prefixDir, "var/cache/apt").apply { mkdirs() }
        val partialDeb = File(cacheDir, "${pkg.name}_${pkg.version}.deb.part")
        val debFile = File(cacheDir, "${pkg.name}_${pkg.version}.deb")
        partialDeb.delete()

        try {
            if (!debFile.exists() || debFile.length() == 0L) {
                logs.add("Downloading $url")
                val digest = MessageDigest.getInstance("SHA-256")
                client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Download failed: HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty .deb body")
                    body.byteStream().use { input ->
                        FileOutputStream(partialDeb).use { out ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val r = input.read(buf)
                                if (r <= 0) break
                                out.write(buf, 0, r)
                                digest.update(buf, 0, r)
                            }
                        }
                    }
                }
                if (!partialDeb.renameTo(debFile)) {
                    partialDeb.copyTo(debFile, overwrite = true)
                    partialDeb.delete()
                }
                val computedSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (pkg.sha256.length == 64 && !pkg.sha256.equals(computedSha, ignoreCase = true)) {
                    debFile.delete()
                    return@withContext PackageInstallResult(
                        success = false,
                        packageName = pkg.name,
                        version = pkg.version,
                        filesExtracted = 0,
                        sha256Verified = false,
                        message = "SHA-256 mismatch for ${pkg.name}! Expected ${pkg.sha256.take(12)}..., got ${computedSha.take(12)}...",
                        logs = logs + "SHA-256 verification FAILED"
                    )
                }
                logs.add("SHA-256 verified (${computedSha.take(12)}...)")
            } else {
                val computedSha = sha256Hex(debFile.readBytes())
                if (pkg.sha256.length == 64 && !pkg.sha256.equals(computedSha, ignoreCase = true)) {
                    debFile.delete()
                    throw SecurityException("Cached .deb SHA-256 mismatch; purged corrupted cache.")
                }
                logs.add("Used verified offline cache ${debFile.name}")
            }

            val result = installLocalDebArchive(
                debFile = debFile,
                packageName = pkg.name,
                version = pkg.version,
                architecture = pkg.architecture,
                sha256Verified = pkg.sha256.length == 64
            )
            result.copy(logs = logs + result.logs)
        } catch (e: Exception) {
            partialDeb.delete()
            PackageInstallResult(
                success = false,
                packageName = pkg.name,
                version = pkg.version,
                filesExtracted = 0,
                sha256Verified = false,
                message = e.message ?: "Package installation failed",
                logs = logs + "Error: ${e.message}"
            )
        }
    }

    /**
     * Unpacks a verified `.deb` archive into `$PREFIX` atomically with cross-package file conflict
     * detection, manifest recording, and full rollback on failure.
     */
    internal fun installLocalDebArchive(
        debFile: File,
        packageName: String,
        version: String,
        architecture: String,
        sha256Verified: Boolean,
        allowOverwriteOwnedByOthers: Boolean = false
    ): PackageInstallResult {
        val layout = userspaceRuntime.ensureUserspaceBootstrapped()
        val prefixDir = File(layout.prefixDir)
        val extractedPaths = mutableListOf<String>()
        val ownershipMap = buildOwnershipIndex(excludingPackage = packageName)

        return try {
            val count = extractDebDataToPrefix(
                debFile = debFile,
                prefixDir = prefixDir,
                recordedPaths = extractedPaths,
                ownershipMap = ownershipMap,
                allowOverwrite = allowOverwriteOwnedByOthers
            )
            if (count == 0) {
                throw IllegalStateException("Corrupted or empty .deb archive: no data.tar.* entries extracted")
            }

            val infoDir = File(layout.dpkgStatusDir, "info").apply { mkdirs() }
            File(infoDir, "$packageName.list").writeText(extractedPaths.joinToString("\n"))
            updateDpkgStatusEntry(packageName, version, architecture, "install ok installed")

            val execCheck = if (packageName == "bash") userspaceRuntime.canExecutePrefixBinary(layout) else false
            val execNote = if (!userspaceRuntime.inspect().nativeElfExecutable) {
                " Files unpacked into \$PREFIX; Android 10+ W^X blocks execve() of downloaded ELF binaries without jniLibs."
            } else if (execCheck) {
                " Binary verified executable in \$PREFIX/bin."
            } else ""

            PackageInstallResult(
                success = true,
                packageName = packageName,
                version = version,
                filesExtracted = count,
                sha256Verified = sha256Verified,
                message = "Unpacked $count item(s) of $packageName ($version) into \$PREFIX.$execNote",
                logs = listOf("Unpacked $count item(s) -> info/$packageName.list")
            )
        } catch (e: Exception) {
            extractedPaths.asReversed().forEach { rel ->
                runCatching { File(prefixDir, rel).delete() }
            }
            PackageInstallResult(
                success = false,
                packageName = packageName,
                version = version,
                filesExtracted = 0,
                sha256Verified = sha256Verified,
                message = "Install rolled back for $packageName: ${e.message}",
                logs = listOf("Rollback completed: ${e.message}")
            )
        }
    }

    fun getPackageFiles(packageName: String): List<String> {
        val listFile = File(userspaceRuntime.layout().dpkgStatusDir, "info/$packageName.list")
        return if (listFile.exists()) listFile.readLines().filter { it.isNotBlank() } else emptyList()
    }

    fun findFileOwner(relativePath: String): String? {
        val normalized = relativePath.trimStart('/')
        return buildOwnershipIndex(excludingPackage = null)[normalized]
    }

    fun listCachedDebs(): List<File> {
        val cacheDir = File(userspaceRuntime.layout().prefixDir, "var/cache/apt")
        return cacheDir.listFiles()?.filter { it.isFile && it.name.endsWith(".deb") }?.sortedBy { it.name }.orEmpty()
    }

    fun clearPackageCache(): Int {
        val debs = listCachedDebs()
        var deleted = 0
        debs.forEach { if (it.delete()) deleted++ }
        return deleted
    }

    private fun buildOwnershipIndex(excludingPackage: String?): Map<String, String> {
        val infoDir = File(userspaceRuntime.layout().dpkgStatusDir, "info")
        if (!infoDir.exists()) return emptyMap()
        val owners = HashMap<String, String>()
        infoDir.listFiles()?.filter { it.isFile && it.name.endsWith(".list") }?.forEach { file ->
            val pkg = file.name.removeSuffix(".list")
            if (pkg != excludingPackage) {
                file.forEachLine { rel ->
                    val clean = rel.trim()
                    if (clean.isNotBlank()) owners[clean] = pkg
                }
            }
        }
        return owners
    }

    suspend fun removePackage(packageName: String): PackageRemoveResult = withContext(Dispatchers.IO) {
        val layout = userspaceRuntime.ensureUserspaceBootstrapped()
        val prefixDir = File(layout.prefixDir)
        val listFile = File(layout.dpkgStatusDir, "info/$packageName.list")
        var removedCount = 0
        if (listFile.exists()) {
            val lines = listFile.readLines().filter { it.isNotBlank() }
            lines.asReversed().forEach { rel ->
                val f = File(prefixDir, rel)
                if (f.exists() && !f.isDirectory && f.delete()) {
                    removedCount++
                }
            }
            listFile.delete()
        }
        removeDpkgStatusEntry(packageName)
        PackageRemoveResult(
            success = true,
            packageName = packageName,
            filesRemoved = removedCount,
            message = "Removed $packageName ($removedCount file(s) cleaned from \$PREFIX)."
        )
    }

    internal fun readInstalledStatusMap(): Map<String, String> {
        val statusFile = File(userspaceRuntime.layout().dpkgStatusDir, "status")
        if (!statusFile.exists()) return emptyMap()
        val map = mutableMapOf<String, String>()
        var pkg = ""
        var ver = ""
        statusFile.forEachLine { line ->
            if (line.isBlank()) {
                if (pkg.isNotBlank()) map[pkg] = ver
                pkg = ""; ver = ""
            } else if (line.startsWith("Package: ")) {
                pkg = line.removePrefix("Package: ").trim()
            } else if (line.startsWith("Version: ")) {
                ver = line.removePrefix("Version: ").trim()
            }
        }
        if (pkg.isNotBlank()) map[pkg] = ver
        return map
    }

    private fun updateDpkgStatusEntry(name: String, version: String, arch: String, status: String) {
        val statusFile = File(userspaceRuntime.layout().dpkgStatusDir, "status").apply {
            parentFile?.mkdirs()
        }
        val existing = parseStatusBlocks(if (statusFile.exists()) statusFile.readText() else "")
            .filterNot { it["Package"] == name }
            .toMutableList()
        existing.add(
            mapOf(
                "Package" to name,
                "Status" to status,
                "Architecture" to arch,
                "Version" to version
            )
        )
        statusFile.writeText(
            existing.joinToString("\n\n") { blk ->
                blk.entries.joinToString("\n") { "${it.key}: ${it.value}" }
            } + "\n"
        )
    }

    private fun removeDpkgStatusEntry(name: String) {
        val statusFile = File(userspaceRuntime.layout().dpkgStatusDir, "status")
        if (!statusFile.exists()) return
        val remaining = parseStatusBlocks(statusFile.readText()).filterNot { it["Package"] == name }
        statusFile.writeText(
            if (remaining.isEmpty()) "" else remaining.joinToString("\n\n") { blk ->
                blk.entries.joinToString("\n") { "${it.key}: ${it.value}" }
            } + "\n"
        )
    }

    private fun parseStatusBlocks(raw: String): List<Map<String, String>> {
        if (raw.isBlank()) return emptyList()
        return raw.split(Regex("\\n\\s*\\n")).mapNotNull { block ->
            val map = linkedMapOf<String, String>()
            block.lineSequence().forEach { line ->
                val idx = line.indexOf(':')
                if (idx > 0) map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            }
            if (map.containsKey("Package")) map else null
        }
    }

    private fun extractDebDataToPrefix(
        debFile: File,
        prefixDir: File,
        recordedPaths: MutableList<String>,
        ownershipMap: Map<String, String>,
        allowOverwrite: Boolean
    ): Int {
        val targetCanonical = prefixDir.canonicalPath + File.separator
        var count = 0
        var foundDataTar = false
        BufferedInputStream(debFile.inputStream()).use { bis ->
            ArArchiveInputStream(bis).use { arIn ->
                @Suppress("UNCHECKED_CAST")
                val compatArIn = arIn as ArchiveInputStream<ArchiveEntry>
                while (true) {
                    val arEntry = compatArIn.nextEntry ?: break
                    if (arEntry.name.startsWith("data.tar")) {
                        foundDataTar = true
                        val bytes = arIn.readBytes()
                        val rawStream = ByteArrayInputStream(bytes)
                        val decompressed = when {
                            arEntry.name.endsWith(".xz") -> XZCompressorInputStream(rawStream)
                            arEntry.name.endsWith(".gz") -> GzipCompressorInputStream(rawStream)
                            arEntry.name.endsWith(".zst") -> throw UnsupportedOperationException(
                                "Zstandard (.zst) .deb payload (${arEntry.name}) is not supported without a native zstd decoder; choose an .xz/.gz package."
                            )
                            else -> rawStream
                        }
                        decompressed.use { comp ->
                            TarArchiveInputStream(comp).use { tarIn ->
                                @Suppress("UNCHECKED_CAST")
                                val compatTarIn = tarIn as ArchiveInputStream<ArchiveEntry>
                                while (true) {
                                    val entry = compatTarIn.nextEntry as? TarArchiveEntry ?: break
                                    val rawName = entry.name.removePrefix("./")
                                    val mappedRel = rawName
                                        .removePrefix("data/data/com.termux/files/usr/")
                                        .removePrefix("data/data/com.termux/files/usr")
                                        .trimStart('/')
                                    if (mappedRel.isBlank()) continue
                                    val outFile = File(prefixDir, mappedRel)
                                    val outCanon = outFile.canonicalPath
                                    if (!outCanon.startsWith(targetCanonical) && outCanon != prefixDir.canonicalPath) {
                                        throw SecurityException("Blocked unsafe deb entry: ${entry.name}")
                                    }

                                    if (!entry.isDirectory && !allowOverwrite) {
                                        val owner = ownershipMap[mappedRel]
                                        if (owner != null) {
                                            throw IllegalStateException("File conflict: '$mappedRel' is already owned by installed package '$owner'.")
                                        }
                                    }

                                    when {
                                        entry.isDirectory -> outFile.mkdirs()
                                        entry.isSymbolicLink -> {
                                            outFile.parentFile?.mkdirs()
                                            val linkTarget = entry.linkName
                                                .removePrefix("/data/data/com.termux/files/usr/")
                                                .let { if (entry.linkName.startsWith("/data/data/com.termux/files/usr/")) "${prefixDir.absolutePath}/$it" else entry.linkName }
                                            runCatching {
                                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                                    Files.deleteIfExists(outFile.toPath())
                                                    Files.createSymbolicLink(outFile.toPath(), Paths.get(linkTarget))
                                                }
                                            }
                                            recordedPaths.add(mappedRel)
                                            count++
                                        }
                                        entry.isLink -> {
                                            outFile.parentFile?.mkdirs()
                                            val targetRel = entry.linkName.removePrefix("./")
                                                .removePrefix("data/data/com.termux/files/usr/")
                                                .trimStart('/')
                                            val targetFile = File(prefixDir, targetRel)
                                            runCatching {
                                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && targetFile.exists()) {
                                                    Files.deleteIfExists(outFile.toPath())
                                                    Files.createLink(outFile.toPath(), targetFile.toPath())
                                                } else if (targetFile.exists()) {
                                                    targetFile.copyTo(outFile, overwrite = true)
                                                }
                                            }
                                            recordedPaths.add(mappedRel)
                                            count++
                                        }
                                        entry.isFile -> {
                                            outFile.parentFile?.mkdirs()
                                            FileOutputStream(outFile).use { fos -> tarIn.copyTo(fos) }
                                            if ((entry.mode and 0b001_000_000) != 0) {
                                                outFile.setExecutable(true, false)
                                            }
                                            recordedPaths.add(mappedRel)
                                            count++
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!foundDataTar) {
            throw IllegalStateException("Invalid .deb: missing data.tar.* member")
        }
        return count
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
