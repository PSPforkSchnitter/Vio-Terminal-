package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.VioTerminalApp
import com.example.data.local.InstalledPackageEntity
import com.example.data.local.LinuxEnvironmentEntity
import com.example.domain.linux.RootFsInstallProgress
import com.example.domain.userspace.RepoPackageInfo
import com.example.domain.userspace.UserspaceDiagnostics
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

class LinuxViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as VioTerminalApp
    private val repo = app.container.repository
    private val rootFs = app.container.rootFsManager
    val userspaceRuntime = app.container.userspaceRuntime
    private val packageManager = app.container.packageManager
    val prootRuntime = app.container.prootRuntime

    val environments: StateFlow<List<LinuxEnvironmentEntity>> = repo.environments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val installedPackages: StateFlow<List<InstalledPackageEntity>> = repo.installedPackages
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _userspaceDiag = MutableStateFlow(userspaceRuntime.inspect())
    val userspaceDiag: StateFlow<UserspaceDiagnostics> = _userspaceDiag.asStateFlow()

    private val _repoPackages = MutableStateFlow(packageManager.curatedCorePackages())
    val repoPackages: StateFlow<List<RepoPackageInfo>> = _repoPackages.asStateFlow()

    private val _repoConfig = MutableStateFlow(packageManager.readRepositoryConfig())
    val repoConfig: StateFlow<com.example.domain.userspace.AptRepoConfig> = _repoConfig.asStateFlow()

    private val _pkgProgress = MutableStateFlow<Pair<Float, String>?>(null)
    val pkgProgress: StateFlow<Pair<Float, String>?> = _pkgProgress.asStateFlow()

    private val _isPkgBusy = MutableStateFlow(false)
    val isPkgBusy: StateFlow<Boolean> = _isPkgBusy.asStateFlow()

    private val _installProgress = MutableStateFlow<Map<String, RootFsInstallProgress>>(emptyMap())
    val installProgress: StateFlow<Map<String, RootFsInstallProgress>> = _installProgress.asStateFlow()

    private val _actionLog = MutableStateFlow<String?>(null)
    val actionLog: StateFlow<String?> = _actionLog.asStateFlow()

    fun dismissLog() {
        _actionLog.value = null
    }

    fun refreshUserspace() {
        _userspaceDiag.value = userspaceRuntime.inspect()
        _repoConfig.value = packageManager.readRepositoryConfig()
    }

    fun saveRepoConfig(url: String, suite: String, component: String) {
        _repoConfig.value = packageManager.saveRepositoryConfig(
            com.example.domain.userspace.AptRepoConfig(url, suite, component)
        )
        _actionLog.value = "Updated \$PREFIX/etc/apt/sources.list"
    }

    fun resetRepoConfig() {
        _repoConfig.value = packageManager.resetRepositoryConfig()
        _actionLog.value = "Reset sources.list to Termux default"
    }

    fun clearPkgCache() {
        val n = packageManager.clearPackageCache()
        _actionLog.value = "Cleared $n cached .deb archive(s) from \$PREFIX/var/cache/apt"
    }

    fun refreshPackageIndex() {
        if (_isPkgBusy.value) return
        viewModelScope.launch {
            _isPkgBusy.value = true
            _actionLog.value = "Syncing APT index (${_repoConfig.value.repoUrl} • ${packageManager.currentTermuxArch()})..."
            packageManager.refreshRepositoryIndexDetailed().fold(
                onSuccess = { res ->
                    _repoPackages.value = res.packages
                    repo.logAudit("PKG", "APT_UPDATE", res.repoConfig.repoUrl, "SUCCESS", "Indexed ${res.packages.size} packages (${res.pgpNote})")
                    _actionLog.value = "Synced ${res.packages.size} packages. ${res.pgpNote}"
                },
                onFailure = { err ->
                    _actionLog.value = "pkg update failed: ${err.message}"
                }
            )
            _isPkgBusy.value = false
        }
    }

    fun installUserspacePackage(pkg: RepoPackageInfo) {
        if (_isPkgBusy.value) return
        viewModelScope.launch {
            _isPkgBusy.value = true
            _pkgProgress.value = 0.05f to "Preparing ${pkg.name}..."
            var target = pkg
            if (target.filename.isBlank()) {
                _actionLog.value = "Fetching APT index to resolve ${pkg.name}..."
                packageManager.refreshRepositoryIndex().onSuccess { list ->
                    _repoPackages.value = list
                    list.firstOrNull { it.name == pkg.name }?.let { target = it }
                }
            }
            _actionLog.value = "Resolving dependencies & installing ${target.name} (${target.version}) into \$PREFIX..."
            val res = packageManager.installPackageWithDependencies(target, _repoPackages.value) { prog, step ->
                _pkgProgress.value = prog to step
            }
            _pkgProgress.value = null
            _userspaceDiag.value = userspaceRuntime.inspect()
            if (res.success) {
                val execOk = _userspaceDiag.value.nativeElfExecutable
                val catalogMap = _repoPackages.value.associateBy { it.name }
                (res.dependenciesInstalled + res.packageName).forEach { name ->
                    val info = catalogMap[name]
                    repo.upsertInstalledPackage(
                        InstalledPackageEntity(
                            name = name,
                            version = if (name == res.packageName) res.version else info?.version ?: "dep",
                            architecture = info?.architecture ?: target.architecture,
                            description = info?.description ?: target.description,
                            category = info?.category ?: target.category,
                            filesExtracted = if (name == res.packageName) res.filesExtracted else 1,
                            sizeBytes = info?.sizeBytes ?: target.sizeBytes,
                            sha256Verified = res.sha256Verified,
                            status = if (execOk) "INSTALLED" else "UNPACKED_NO_EXEC"
                        )
                    )
                }
            }
            repo.logAudit("PKG", "INSTALL_${target.name.uppercase()}", "\$PREFIX", if (res.success) "SUCCESS" else "ERROR", res.message)
            _actionLog.value = res.message
            _isPkgBusy.value = false
        }
    }

    fun removeInstalledPackage(pkg: InstalledPackageEntity) {
        viewModelScope.launch {
            val res = packageManager.removePackage(pkg.name)
            repo.deleteInstalledPackage(pkg.name)
            _userspaceDiag.value = userspaceRuntime.inspect()
            repo.logAudit("PKG", "REMOVE_${pkg.name.uppercase()}", "\$PREFIX", "SUCCESS", res.message)
            _actionLog.value = res.message
        }
    }

    // Optional PRoot Distro Management
    fun installEnvironment(env: LinuxEnvironmentEntity) {
        if (_installProgress.value.containsKey(env.id)) return
        viewModelScope.launch {
            repo.upsertEnvironment(env.copy(status = "DOWNLOADING"))
            val result = rootFs.installDistro(env.id, env.rootfsUrl) { prog ->
                _installProgress.update { it + (env.id to prog) }
            }
            _installProgress.update { it - env.id }
            val updated = env.copy(
                status = if (result.success) "READY" else "ERROR",
                diskUsageBytes = result.diskUsageBytes,
                sha256 = if (result.sha256Verified) "Verified ${result.sha256Computed.take(12)}..." else env.sha256,
                lastStartedAt = if (result.success) System.currentTimeMillis() else env.lastStartedAt
            )
            repo.upsertEnvironment(updated)
            repo.logAudit(
                actor = "ROOTFS",
                action = "INSTALL_${env.distroKey.uppercase()}",
                target = env.installPath,
                status = if (result.success) "SUCCESS" else "ERROR",
                details = result.message
            )
            _actionLog.value = "${env.name}: ${result.message}"
        }
    }

    fun updateEnvVarsAndPath(env: LinuxEnvironmentEntity, envPairs: Map<String, String>, pathOverride: String) {
        viewModelScope.launch {
            val json = JSONObject(envPairs).toString()
            repo.upsertEnvironment(env.copy(envVarsJson = json, pathOverride = pathOverride))
            _actionLog.value = "Updated environment variables and PATH for ${env.name}."
        }
    }

    fun backupEnvironment(env: LinuxEnvironmentEntity, destUri: Uri? = null) {
        viewModelScope.launch {
            _actionLog.value = "Creating .tar.gz backup for ${env.name}..."
            rootFs.createBackupArchive(env.id, destUri).fold(
                onSuccess = { file ->
                    repo.logAudit("ROOTFS", "BACKUP", file.name, "SUCCESS", "Size ${rootFs.formatSize(file.length())}")
                    _actionLog.value = "Backup created: ${file.name} (${rootFs.formatSize(file.length())})"
                },
                onFailure = { err ->
                    _actionLog.value = "Backup failed: ${err.message}"
                }
            )
        }
    }

    fun restoreEnvironment(env: LinuxEnvironmentEntity, sourceUri: Uri) {
        viewModelScope.launch {
            _actionLog.value = "Restoring ${env.name} from archive..."
            rootFs.restoreBackupArchive(env.id, sourceUri).fold(
                onSuccess = { count ->
                    val size = rootFs.calculateDirSize(File(env.installPath))
                    repo.upsertEnvironment(env.copy(status = "READY", diskUsageBytes = size))
                    repo.logAudit("ROOTFS", "RESTORE", env.id, "SUCCESS", "Restored $count entries")
                    _actionLog.value = "Restored $count files (${rootFs.formatSize(size)})."
                },
                onFailure = { err ->
                    _actionLog.value = "Restore failed: ${err.message}"
                }
            )
        }
    }

    fun deleteEnvironment(env: LinuxEnvironmentEntity) {
        viewModelScope.launch {
            rootFs.deleteEnvironment(env.id)
            repo.upsertEnvironment(env.copy(status = "NOT_INSTALLED", diskUsageBytes = 0L))
            repo.logAudit("ROOTFS", "DELETE", env.id, "SUCCESS", "Removed rootfs directory")
            _actionLog.value = "Removed ${env.name} rootfs."
        }
    }

    fun listRootfsTopDirs(env: LinuxEnvironmentEntity): List<String> {
        val dir = File(env.installPath)
        if (!dir.exists()) return emptyList()
        return dir.listFiles()?.sortedBy { it.name }?.map {
            if (it.isDirectory) "${it.name}/" else "${it.name} (${rootFs.formatSize(it.length())})"
        } ?: emptyList()
    }
}
