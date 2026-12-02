package com.example.domain.userspace

data class RepoPackageInfo(
    val name: String,
    val version: String,
    val architecture: String,
    val description: String,
    val depends: List<String>,
    val filename: String, // relative path inside Termux APT repo
    val sizeBytes: Long,
    val sha256: String,
    val category: String,
    val license: String = "Open Source",
    val versionConstraints: Map<String, String> = emptyMap(), // depName -> e.g. ">= 1.2"
    val conflicts: List<String> = emptyList()
)

data class UserspaceLayout(
    val prefixDir: String,
    val homeDir: String,
    val tmpDir: String,
    val sharedStorageDir: String,
    val binDir: String,
    val libDir: String,
    val etcDir: String,
    val dpkgStatusDir: String
)

enum class UserspaceExecutionTier {
    NATIVE_PREFIX_ELF,   // $PREFIX/bin/bash or jniLibs binary actually executes via execve
    VSH_AND_HOST_BRIDGE  // Android 10+ W^X blocks execve in filesDir without jniLibs; Vio Shell + JGit + Host utilities active
}

enum class BinaryProbeStatus {
    EXECUTABLE_VERIFIED,
    UNPACKED_WX_BLOCKED,
    HOST_ANDROID_BIN,
    ABSENT
}

data class ToolProbeResult(
    val command: String,
    val path: String,
    val status: BinaryProbeStatus,
    val detail: String
)

data class UserspaceDiagnostics(
    val layout: UserspaceLayout,
    val primaryAbi: String,
    val supportedAbis: List<String>,
    val targetSdk: Int,
    val androidSdk: Int,
    val libcFlavor: String,
    val linkerPath: String,
    val prefixBootstrapped: Boolean,
    val bashBinaryPresent: Boolean,
    val nativeElfExecutable: Boolean,
    val ptyNativeLibraryPresent: Boolean,
    val prootOptionalAvailable: Boolean,
    val executionTier: UserspaceExecutionTier,
    val freeStorageBytes: Long,
    val availableRamBytes: Long,
    val totalRamBytes: Long,
    val cpuCores: Int,
    val runtimeExplanation: String,
    val toolProbes: List<ToolProbeResult> = emptyList()
)
