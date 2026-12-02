package com.example.domain.linux

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import java.io.File

enum class ExecutionMode {
    PROOT_LINUX,
    ANDROID_HOST_SHELL
}

data class RuntimeDiagnostics(
    val primaryAbi: String,
    val supportedAbis: List<String>,
    val prootBinaryFound: Boolean,
    val prootBinaryPath: String,
    val executionMode: ExecutionMode,
    val androidVersion: String,
    val kernelRelease: String,
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val totalStorageBytes: Long,
    val freeStorageBytes: Long,
    val cpuCores: Int,
    val honestyNote: String
)

class PRootRuntime(private val context: Context) {

    fun inspectRuntime(): RuntimeDiagnostics {
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val prootFile = File(nativeDir, "libproot.so")
        val prootExists = prootFile.exists() && prootFile.canExecute()

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val statFs = StatFs(context.filesDir.absolutePath)
        val totalStorage = statFs.blockCountLong * statFs.blockSizeLong
        val freeStorage = statFs.availableBlocksLong * statFs.blockSizeLong

        val kernel = System.getProperty("os.version") ?: "unknown"
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"

        val honestyNote = if (prootExists) {
            "libproot.so detected at ${prootFile.absolutePath}. Full PRoot user-space chroot execution enabled."
        } else {
            "No bundled libproot.so in nativeLibraryDir (Android 10+ W^X blocks executing downloaded binaries from app data, and Play policy prohibits remote native binary loading). Rootfs filesystems are real on-disk trees, while interactive shell commands run honestly via Android /system/bin/sh inside isolated workspace directories."
        }

        return RuntimeDiagnostics(
            primaryAbi = primaryAbi,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            prootBinaryFound = prootExists,
            prootBinaryPath = prootFile.absolutePath,
            executionMode = if (prootExists) ExecutionMode.PROOT_LINUX else ExecutionMode.ANDROID_HOST_SHELL,
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            kernelRelease = kernel,
            totalRamBytes = memInfo.totalMem,
            availableRamBytes = memInfo.availMem,
            totalStorageBytes = totalStorage,
            freeStorageBytes = freeStorage,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            honestyNote = honestyNote
        )
    }

    fun buildShellProcessBuilder(
        distroId: String,
        workingDir: File,
        extraEnv: Map<String, String> = emptyMap(),
        pathOverride: String? = null
    ): Pair<ProcessBuilder, ExecutionMode> {
        val diag = inspectRuntime()
        val rootfsDir = File(context.filesDir, "linux/$distroId")
        val effectiveWorkDir = when {
            workingDir.exists() && workingDir.isDirectory -> workingDir
            rootfsDir.exists() -> File(rootfsDir, "root").apply { mkdirs() }
            else -> context.filesDir
        }

        val pb = if (diag.prootBinaryFound && rootfsDir.exists()) {
            val shell = if (File(rootfsDir, "bin/bash").exists()) "/bin/bash" else "/bin/sh"
            val cmd = mutableListOf(
                diag.prootBinaryPath,
                "-r", rootfsDir.absolutePath,
                "-0",
                "-w", "/root",
                "-b", "/dev",
                "-b", "/proc",
                "-b", "/sys",
                "-b", "${effectiveWorkDir.absolutePath}:/workspace",
                shell, "-i"
            )
            ProcessBuilder(cmd)
        } else {
            ProcessBuilder("/system/bin/sh", "-i")
        }

        pb.directory(effectiveWorkDir)
        pb.redirectErrorStream(false)

        val env = pb.environment()
        env["TERM"] = "xterm-256color"
        env["HOME"] = effectiveWorkDir.absolutePath
        env["VIO_DISTRO"] = distroId
        env["VIO_ROOTFS"] = rootfsDir.absolutePath
        env["TMPDIR"] = context.cacheDir.absolutePath
        if (!pathOverride.isNullOrBlank()) {
            val currentPath = env["PATH"] ?: "/system/bin:/system/xbin"
            env["PATH"] = "$currentPath:$pathOverride"
        }
        extraEnv.forEach { (k, v) -> if (k.isNotBlank()) env[k] = v }

        return pb to diag.executionMode
    }
}
