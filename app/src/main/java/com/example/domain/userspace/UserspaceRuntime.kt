package com.example.domain.userspace

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import com.example.domain.terminal.NativePtyBridge
import java.io.File
import java.util.concurrent.TimeUnit

class UserspaceRuntime(private val context: Context) {

    fun layout(): UserspaceLayout {
        val prefix = File(context.filesDir, "usr")
        val home = File(context.filesDir, "home")
        return UserspaceLayout(
            prefixDir = prefix.absolutePath,
            homeDir = home.absolutePath,
            tmpDir = File(prefix, "tmp").absolutePath,
            sharedStorageDir = File(home, "storage").absolutePath,
            binDir = File(prefix, "bin").absolutePath,
            libDir = File(prefix, "lib").absolutePath,
            etcDir = File(prefix, "etc").absolutePath,
            dpkgStatusDir = File(prefix, "var/lib/vio-pkg").absolutePath
        )
    }

    fun ensureUserspaceBootstrapped(): UserspaceLayout {
        val l = layout()
        listOf(
            l.prefixDir,
            l.binDir,
            l.libDir,
            l.etcDir,
            File(l.etcDir, "apt").absolutePath,
            File(l.etcDir, "apt/trusted.gpg.d").absolutePath,
            l.tmpDir,
            l.dpkgStatusDir,
            File(l.dpkgStatusDir, "info").absolutePath,
            File(l.prefixDir, "share").absolutePath,
            File(l.prefixDir, "var/cache/apt").absolutePath,
            l.homeDir,
            File(l.homeDir, "bin").absolutePath,
            l.sharedStorageDir,
            File(l.homeDir, "projects").absolutePath
        ).forEach { File(it).mkdirs() }

        val etcProfile = File(l.etcDir, "profile")
        if (!etcProfile.exists()) {
            etcProfile.writeText(
                """
                # Vio Terminal Userspace Profile (Termux-compatible layout)
                export PREFIX="${l.prefixDir}"
                export HOME="${l.homeDir}"
                export TMPDIR="${l.tmpDir}"
                export TERM="xterm-256color"
                export LANG="C.UTF-8"
                export PATH="${l.binDir}:${l.binDir}/applets:${l.homeDir}/bin:/system/bin:/system/xbin"
                export LD_LIBRARY_PATH="${l.libDir}"
                """.trimIndent()
            )
        }

        val sourcesList = File(l.etcDir, "apt/sources.list")
        if (!sourcesList.exists()) {
            sourcesList.writeText(
                """
                # Vio Terminal APT Repository Configuration
                deb https://packages.termux.dev/apt/termux-main stable main
                """.trimIndent()
            )
        }

        val bashrc = File(l.homeDir, ".bashrc")
        if (!bashrc.exists()) {
            bashrc.writeText(
                """
                # Vio Userspace ~/.bashrc
                alias ll='ls -la'
                alias la='ls -A'
                """.trimIndent()
            )
        }
        return l
    }

    /**
     * Probes whether executing an ELF binary inside $PREFIX/bin (or jniLibs) is permitted
     * by Android SELinux W^X policy (`execve` from writable app_data_file vs apk nativeLibraryDir).
     */
    fun canExecutePrefixBinary(layout: UserspaceLayout): Boolean {
        val nativeBash = File(context.applicationInfo.nativeLibraryDir, "libvio_bash.so")
        if (nativeBash.exists() && nativeBash.canExecute()) return true

        val prefixBash = File(layout.binDir, "bash")
        if (!prefixBash.exists()) return false
        return probeExecutableFile(prefixBash, listOf("--version"))
    }

    fun probeExecutableFile(file: File, args: List<String> = listOf("--version")): Boolean {
        if (!file.exists()) return false
        return try {
            file.setExecutable(true, true)
            val proc = ProcessBuilder(listOf(file.absolutePath) + args)
                .redirectErrorStream(true)
                .start()
            val finished = proc.waitFor(2, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                false
            } else {
                proc.exitValue() == 0
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun probeInstalledBinaries(layout: UserspaceLayout): List<ToolProbeResult> {
        val commands = listOf(
            "bash" to "--version",
            "python3" to "--version",
            "git" to "--version",
            "node" to "--version",
            "ssh" to "-V",
            "curl" to "--version",
            "tar" to "--version",
            "vim" to "--version",
            "nano" to "--version",
            "less" to "--version"
        )
        val nativeDir = context.applicationInfo.nativeLibraryDir
        return commands.map { (cmd, flag) ->
            val jniCandidate = File(nativeDir, "libvio_${cmd}.so")
            val prefixCandidate = File(layout.binDir, cmd)
            val hostCandidate = File("/system/bin", cmd)
            when {
                jniCandidate.exists() && probeExecutableFile(jniCandidate, listOf(flag)) ->
                    ToolProbeResult(cmd, jniCandidate.absolutePath, BinaryProbeStatus.EXECUTABLE_VERIFIED, "Verified native jniLibs executable.")
                prefixCandidate.exists() -> {
                    val ok = probeExecutableFile(prefixCandidate, listOf(flag))
                    if (ok) {
                        ToolProbeResult(cmd, prefixCandidate.absolutePath, BinaryProbeStatus.EXECUTABLE_VERIFIED, "Executed directly in \$PREFIX/bin.")
                    } else {
                        ToolProbeResult(
                            cmd,
                            prefixCandidate.absolutePath,
                            BinaryProbeStatus.UNPACKED_WX_BLOCKED,
                            "Unpacked in \$PREFIX/bin, blocked from execve() by Android W^X / linker namespace without jniLibs."
                        )
                    }
                }
                hostCandidate.exists() ->
                    ToolProbeResult(cmd, hostCandidate.absolutePath, BinaryProbeStatus.HOST_ANDROID_BIN, "Available from Android /system/bin.")
                else ->
                    ToolProbeResult(cmd, prefixCandidate.absolutePath, BinaryProbeStatus.ABSENT, "Not installed in \$PREFIX/bin.")
            }
        }
    }

    fun inspect(): UserspaceDiagnostics {
        val l = ensureUserspaceBootstrapped()
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val ptyLib = File(nativeDir, "libvio_pty.so")
        val prootLib = File(nativeDir, "libproot.so")
        val bashExists = File(l.binDir, "bash").exists() || File(nativeDir, "libvio_bash.so").exists()
        val canExecPrefix = canExecutePrefixBinary(l)

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val statFs = StatFs(context.filesDir.absolutePath)
        val freeBytes = statFs.availableBlocksLong * statFs.blockSizeLong
        val primaryAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"
        val targetSdk = context.applicationInfo.targetSdkVersion

        val is64 = primaryAbi.contains("64")
        val linkerPath = if (File("/system/bin/linker64").exists()) {
            if (is64) "/system/bin/linker64" else "/system/bin/linker"
        } else {
            "/lib64/ld-linux-x86-64.so.2 (host JVM)"
        }
        val libcFlavor = if (File("/system/lib64/libc.so").exists() || File("/system/lib/libc.so").exists()) {
            "Android Bionic libc (incompatible with standard desktop glibc binaries without PRoot)"
        } else {
            "Host JVM libc"
        }

        val tier = if (canExecPrefix) {
            UserspaceExecutionTier.NATIVE_PREFIX_ELF
        } else {
            UserspaceExecutionTier.VSH_AND_HOST_BRIDGE
        }

        val ptyReady = NativePtyBridge.isAvailable || ptyLib.exists()

        val explanation = buildString {
            if (canExecPrefix) {
                append("Native \$PREFIX/bin ELF execution verified. ")
            } else if (targetSdk >= 29) {
                append("Vio Userspace (\$PREFIX & \$HOME) active on disk. Android 10+ W^X (targetSdk=$targetSdk) blocks execve() on extracted binaries in app data unless packaged inside APK jniLibs/*.so; Vio bridges pkg, JGit, SAF storage, and host utilities without PRoot. ")
            } else {
                append("Vio Userspace initialized at ${l.prefixDir}. ")
            }
            if (!ptyReady) {
                append("PTY status: Pipe fallback (NDK libvio_pty.so not bundled).")
            } else {
                append("PTY status: Native JNI forkpty active.")
            }
        }

        return UserspaceDiagnostics(
            layout = l,
            primaryAbi = primaryAbi,
            supportedAbis = Build.SUPPORTED_ABIS.toList(),
            targetSdk = targetSdk,
            androidSdk = Build.VERSION.SDK_INT,
            libcFlavor = libcFlavor,
            linkerPath = linkerPath,
            prefixBootstrapped = File(l.etcDir, "profile").exists(),
            bashBinaryPresent = bashExists,
            nativeElfExecutable = canExecPrefix,
            ptyNativeLibraryPresent = ptyReady,
            prootOptionalAvailable = prootLib.exists(),
            executionTier = tier,
            freeStorageBytes = freeBytes,
            availableRamBytes = memInfo.availMem,
            totalRamBytes = memInfo.totalMem,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            runtimeExplanation = explanation,
            toolProbes = probeInstalledBinaries(l)
        )
    }

    fun resolveShellExecutableAndArgs(layout: UserspaceLayout): Pair<String, List<String>> {
        val nativeBash = File(context.applicationInfo.nativeLibraryDir, "libvio_bash.so")
        val prefixBash = File(layout.binDir, "bash")
        val canExec = canExecutePrefixBinary(layout)
        return when {
            nativeBash.exists() && nativeBash.canExecute() -> nativeBash.absolutePath to listOf("-i")
            canExec && prefixBash.exists() -> prefixBash.absolutePath to listOf("-i")
            else -> {
                val shPath = if (File("/system/bin/sh").exists()) "/system/bin/sh" else "/bin/sh"
                shPath to listOf("-i")
            }
        }
    }

    fun buildUserspaceEnvironmentMap(
        layout: UserspaceLayout,
        extraEnv: Map<String, String> = emptyMap(),
        pathOverride: String? = null
    ): Map<String, String> {
        val env = LinkedHashMap<String, String>(System.getenv())
        env["PREFIX"] = layout.prefixDir
        env["HOME"] = layout.homeDir
        env["TMPDIR"] = layout.tmpDir
        env["TERM"] = "xterm-256color"
        env["LANG"] = "C.UTF-8"
        env["LD_LIBRARY_PATH"] = layout.libDir
        env["VIO_SHARED"] = layout.sharedStorageDir
        val basePath = "${layout.binDir}:${layout.binDir}/applets:${layout.homeDir}/bin:/system/bin:/system/xbin"
        env["PATH"] = if (pathOverride.isNullOrBlank()) basePath else "$basePath:$pathOverride"
        extraEnv.forEach { (k, v) -> if (k.isNotBlank()) env[k] = v }
        return env
    }

    fun buildUserspaceProcessBuilder(
        workingDir: File,
        extraEnv: Map<String, String> = emptyMap(),
        pathOverride: String? = null
    ): Pair<ProcessBuilder, UserspaceExecutionTier> {
        val l = ensureUserspaceBootstrapped()
        val canExec = canExecutePrefixBinary(l)
        val (exe, args) = resolveShellExecutableAndArgs(l)

        val pb = ProcessBuilder(listOf(exe) + args)
        val effectiveDir = if (workingDir.exists() && workingDir.isDirectory) workingDir else File(l.homeDir)
        pb.directory(effectiveDir)
        pb.redirectErrorStream(false)

        val env = pb.environment()
        env.putAll(buildUserspaceEnvironmentMap(l, extraEnv, pathOverride))

        val tier = if (canExec) UserspaceExecutionTier.NATIVE_PREFIX_ELF else UserspaceExecutionTier.VSH_AND_HOST_BRIDGE
        return pb to tier
    }
}
