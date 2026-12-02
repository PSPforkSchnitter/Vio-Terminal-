package com.example.domain.linux

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

data class RootFsInstallProgress(
    val stage: String,
    val progressFraction: Float, // -1f if indeterminate
    val detail: String
)

data class RootFsInstallResult(
    val success: Boolean,
    val installPath: String,
    val sha256Computed: String,
    val sha256Verified: Boolean,
    val extractedFiles: Int,
    val diskUsageBytes: Long,
    val message: String
)

class RootFSManager(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun installDistro(
        distroId: String,
        rootfsUrl: String,
        onProgress: (RootFsInstallProgress) -> Unit
    ): RootFsInstallResult = withContext(Dispatchers.IO) {
        if (rootfsUrl == "UNSUPPORTED_ARCH") {
            return@withContext RootFsInstallResult(
                success = false,
                installPath = "",
                sha256Computed = "",
                sha256Verified = false,
                extractedFiles = 0,
                diskUsageBytes = 0L,
                message = "Architecture unsupported for this official rootfs image."
            )
        }

        val targetDir = File(context.filesDir, "linux/$distroId")
        val cacheDir = File(context.cacheDir, "rootfs_downloads").apply { mkdirs() }

        try {
            onProgress(RootFsInstallProgress("Resolving source", -1f, "Checking $rootfsUrl"))
            val (resolvedArchiveUrl, expectedSha256) = resolveArchiveAndChecksum(rootfsUrl)

            val ext = when {
                resolvedArchiveUrl.endsWith(".tar.xz") -> "tar.xz"
                else -> "tar.gz"
            }
            val archiveFile = File(cacheDir, "$distroId.$ext")

            onProgress(RootFsInstallProgress("Downloading rootfs", 0f, resolvedArchiveUrl))
            val computedSha256 = downloadWithSha256(resolvedArchiveUrl, archiveFile) { read, total ->
                val frac = if (total > 0) (read.toFloat() / total.toFloat()).coerceIn(0f, 1f) else -1f
                val mbRead = String.format("%.1f MB", read / (1024f * 1024f))
                val mbTotal = if (total > 0) String.format(" / %.1f MB", total / (1024f * 1024f)) else ""
                onProgress(RootFsInstallProgress("Downloading rootfs", frac, "$mbRead$mbTotal"))
            }

            val checksumVerified = if (expectedSha256 != null) {
                if (!expectedSha256.equals(computedSha256, ignoreCase = true)) {
                    archiveFile.delete()
                    return@withContext RootFsInstallResult(
                        success = false,
                        installPath = targetDir.absolutePath,
                        sha256Computed = computedSha256,
                        sha256Verified = false,
                        extractedFiles = 0,
                        diskUsageBytes = 0L,
                        message = "SHA-256 verification failed! Expected $expectedSha256, got $computedSha256"
                    )
                }
                true
            } else {
                false
            }

            if (targetDir.exists()) {
                targetDir.deleteRecursively()
            }
            targetDir.mkdirs()

            onProgress(RootFsInstallProgress("Extracting filesystem", -1f, "Unpacking $ext safely..."))
            val extractedCount = extractTarSafely(archiveFile, targetDir, ext == "tar.xz") { count ->
                if (count % 250 == 0) {
                    onProgress(RootFsInstallProgress("Extracting filesystem", -1f, "Extracted $count entries..."))
                }
            }

            bootstrapRootfsConfigs(targetDir, distroId)
            archiveFile.delete()

            val usage = calculateDirSize(targetDir)
            val hasShell = File(targetDir, "bin/bash").exists() ||
                File(targetDir, "bin/sh").exists() ||
                File(targetDir, "usr/bin/bash").exists()

            RootFsInstallResult(
                success = hasShell && extractedCount > 0,
                installPath = targetDir.absolutePath,
                sha256Computed = computedSha256,
                sha256Verified = checksumVerified,
                extractedFiles = extractedCount,
                diskUsageBytes = usage,
                message = if (hasShell) {
                    "Installed $extractedCount files (${formatSize(usage)}). SHA-256: ${computedSha256.take(12)}..."
                } else {
                    "Extraction finished ($extractedCount files), but /bin/sh or /bin/bash was not found."
                }
            )
        } catch (e: Exception) {
            RootFsInstallResult(
                success = false,
                installPath = targetDir.absolutePath,
                sha256Computed = "",
                sha256Verified = false,
                extractedFiles = 0,
                diskUsageBytes = calculateDirSize(targetDir),
                message = e.message ?: "Installation error"
            )
        }
    }

    private fun resolveArchiveAndChecksum(baseUrl: String): Pair<String, String?> {
        // Direct tarball (e.g. Alpine or Arch ARM)
        if (baseUrl.endsWith(".tar.gz") || baseUrl.endsWith(".tar.xz")) {
            // Try fetching Alpine .sha256 if available
            val shaUrl = "$baseUrl.sha256"
            val sha = runCatching {
                client.newCall(Request.Builder().url(shaUrl).build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        resp.body?.string()?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.takeIf { it.length == 64 }
                    } else null
                }
            }.getOrNull()
            return baseUrl to sha
        }

        // LXC image directory (Debian / Ubuntu)
        val dirHtml = client.newCall(Request.Builder().url(baseUrl).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} fetching $baseUrl")
            resp.body?.string() ?: throw IllegalStateException("Empty directory listing from $baseUrl")
        }

        val matcher = Pattern.compile("href=\"(20\\d{6}_\\d{2}:\\d{2}/)\"").matcher(dirHtml)
        val builds = mutableListOf<String>()
        while (matcher.find()) {
            matcher.group(1)?.let { builds.add(it) }
        }
        val latest = builds.maxOrNull() ?: throw IllegalStateException("No LXC rootfs build directory found at $baseUrl")
        val buildUrl = baseUrl.trimEnd('/') + "/" + latest
        val rootfsUrl = buildUrl + "rootfs.tar.xz"

        val expectedSha = runCatching {
            client.newCall(Request.Builder().url(buildUrl + "SHA256SUMS").build()).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    body.lines().firstOrNull { it.contains("rootfs.tar.xz") }
                        ?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.takeIf { it.length == 64 }
                } else null
            }
        }.getOrNull()

        return rootfsUrl to expectedSha
    }

    private fun downloadWithSha256(
        url: String,
        dest: File,
        onBytes: (Long, Long) -> Unit
    ): String {
        val req = Request.Builder().url(url).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Download failed: HTTP ${resp.code} ($url)")
            val body = resp.body ?: throw IllegalStateException("Empty response body")
            val total = body.contentLength()
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            body.byteStream().use { input ->
                FileOutputStream(dest).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read
                        onBytes(downloaded, total)
                    }
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }

    private fun extractTarSafely(
        archive: File,
        targetDir: File,
        isXz: Boolean,
        onEntry: (Int) -> Unit
    ): Int {
        val targetCanonical = targetDir.canonicalPath + File.separator
        var count = 0
        BufferedInputStream(FileInputStream(archive)).use { bis ->
            val decompressed = if (isXz) XZCompressorInputStream(bis) else GzipCompressorInputStream(bis)
            decompressed.use { compIn ->
                TarArchiveInputStream(compIn).use { tarIn ->
                    @Suppress("UNCHECKED_CAST")
                    val compatTarIn = tarIn as org.apache.commons.compress.archivers.ArchiveInputStream<org.apache.commons.compress.archivers.ArchiveEntry>
                    while (true) {
                        val entry = compatTarIn.nextEntry as? TarArchiveEntry ?: break
                        val name = entry.name.removePrefix("./")
                        if (name.isBlank() || name.startsWith("dev/")) continue
                        val outFile = File(targetDir, name)
                        val outCanonical = outFile.canonicalPath
                        if (!outCanonical.startsWith(targetCanonical) && outCanonical != targetDir.canonicalPath) {
                            throw SecurityException("Blocked unsafe path traversal entry: ${entry.name}")
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else if (entry.isSymbolicLink) {
                            // Keep safe placeholder or recreate symlink if API allows
                            outFile.parentFile?.mkdirs()
                            runCatching {
                                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                    java.nio.file.Files.deleteIfExists(outFile.toPath())
                                    java.nio.file.Files.createSymbolicLink(
                                        outFile.toPath(),
                                        java.nio.file.Paths.get(entry.linkName)
                                    )
                                }
                            }
                        } else if (entry.isFile) {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                tarIn.copyTo(fos)
                            }
                            if ((entry.mode and 0b001_000_000) != 0) {
                                outFile.setExecutable(true, false)
                            }
                        }
                        count++
                        onEntry(count)
                    }
                }
            }
        }
        return count
    }

    private fun bootstrapRootfsConfigs(targetDir: File, distroId: String) {
        val etcDir = File(targetDir, "etc").apply { mkdirs() }
        File(etcDir, "resolv.conf").writeText("nameserver 8.8.8.8\nnameserver 1.1.1.1\n")
        File(etcDir, "hosts").writeText("127.0.0.1 localhost\n::1 localhost\n")
        val rootHome = File(targetDir, "root").apply { mkdirs() }
        File(rootHome, ".bashrc").writeText(
            """
            # Vio Terminal Linux Profile ($distroId)
            export HOME=/root
            export TERM=xterm-256color
            export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
            alias ll='ls -la'
            """.trimIndent()
        )
    }

    suspend fun createBackupArchive(distroId: String, destUri: Uri? = null): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val sourceDir = File(context.filesDir, "linux/$distroId")
            require(sourceDir.exists()) { "Environment $distroId is not installed." }
            val backupsDir = File(context.filesDir, "backups").apply { mkdirs() }
            val outFile = File(backupsDir, "${distroId}_backup_${System.currentTimeMillis()}.tar.gz")
            TarArchiveOutputStream(
                GzipCompressorOutputStream(BufferedOutputStream(FileOutputStream(outFile)))
            ).use { tarOut ->
                tarOut.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                addDirToTar(tarOut, sourceDir, "")
            }
            if (destUri != null) {
                context.contentResolver.openOutputStream(destUri)?.use { out ->
                    outFile.inputStream().use { it.copyTo(out) }
                }
            }
            outFile
        }
    }

    suspend fun restoreBackupArchive(distroId: String, sourceUri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val tempFile = File(context.cacheDir, "restore_${distroId}.tar.gz")
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                FileOutputStream(tempFile).use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("Cannot open backup file")
            val targetDir = File(context.filesDir, "linux/$distroId")
            if (targetDir.exists()) targetDir.deleteRecursively()
            targetDir.mkdirs()
            val count = extractTarSafely(tempFile, targetDir, isXz = false) {}
            tempFile.delete()
            count
        }
    }

    private fun addDirToTar(tarOut: TarArchiveOutputStream, dir: File, base: String) {
        val children = dir.listFiles() ?: return
        for (file in children) {
            val entryName = if (base.isEmpty()) file.name else "$base/${file.name}"
            val entry = TarArchiveEntry(file, entryName)
            @Suppress("UNCHECKED_CAST")
            (tarOut as org.apache.commons.compress.archivers.ArchiveOutputStream<org.apache.commons.compress.archivers.ArchiveEntry>).putArchiveEntry(entry)
            if (file.isFile) {
                FileInputStream(file).use { it.copyTo(tarOut) }
                tarOut.closeArchiveEntry()
            } else {
                tarOut.closeArchiveEntry()
                addDirToTar(tarOut, file, entryName)
            }
        }
    }

    fun deleteEnvironment(distroId: String): Boolean {
        val targetDir = File(context.filesDir, "linux/$distroId")
        return if (targetDir.exists()) targetDir.deleteRecursively() else true
    }

    fun calculateDirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format("%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format("%.1f MB", mb)
        return String.format("%.2f GB", mb / 1024.0)
    }
}
