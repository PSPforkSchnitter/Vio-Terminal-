package com.example.data.repository

import android.content.Context
import com.example.core.datastore.AppSettings
import com.example.core.datastore.BackgroundConfig
import com.example.core.datastore.SettingsDataStore
import com.example.core.datastore.ThemeMode
import com.example.core.security.CryptoManager
import com.example.data.local.*
import kotlinx.coroutines.flow.Flow

class VioRepository(
    private val context: Context,
    private val db: VioDatabase,
    val settingsStore: SettingsDataStore,
    val crypto: CryptoManager
) {
    val environments: Flow<List<LinuxEnvironmentEntity>> = db.linuxEnvironmentDao().observeAll()
    val workspaces: Flow<List<WorkspaceProjectEntity>> = db.workspaceProjectDao().observeAll()
    val terminalSessions: Flow<List<TerminalSessionEntity>> = db.terminalSessionDao().observeAll()
    val aiProfiles: Flow<List<AiProviderProfileEntity>> = db.aiProfileDao().observeAll()
    val installedAgents: Flow<List<InstalledAgentEntity>> = db.installedAgentDao().observeAll()
    val mcpServers: Flow<List<McpServerEntity>> = db.mcpServerDao().observeAll()
    val skills: Flow<List<SkillEntity>> = db.skillDao().observeAll()
    val snippets: Flow<List<SnippetEntity>> = db.snippetDao().observeAll()
    val tutorialProgress: Flow<List<TutorialProgressEntity>> = db.tutorialProgressDao().observeAll()
    val auditLogs: Flow<List<AuditLogEntity>> = db.auditLogDao().observeRecent()
    val installedPackages: Flow<List<InstalledPackageEntity>> = db.installedPackageDao().observeAll()
    val settings: Flow<AppSettings> = settingsStore.settingsFlow

    fun observeProjectChat(projectId: String): Flow<List<AgentChatMessageEntity>> =
        db.agentChatDao().observeByProject(projectId)

    suspend fun ensureSeeded() {
        db.linuxEnvironmentDao().insertAllIgnore(SeedDataProvider.defaultEnvironments(context))
        if (db.workspaceProjectDao().getById("vio-starter") == null) {
            db.workspaceProjectDao().upsert(SeedDataProvider.defaultWorkspace(context))
        }
        db.aiProfileDao().insertAllIgnore(SeedDataProvider.defaultAiProfiles())
        db.installedAgentDao().insertAllIgnore(SeedDataProvider.defaultInstalledAgents())
        db.skillDao().insertAllIgnore(SeedDataProvider.defaultSkills())
        db.snippetDao().insertAllIgnore(SeedDataProvider.defaultSnippets())
    }

    suspend fun upsertEnvironment(env: LinuxEnvironmentEntity) = db.linuxEnvironmentDao().upsert(env)
    suspend fun getEnvironment(id: String) = db.linuxEnvironmentDao().getById(id)

    suspend fun upsertWorkspace(project: WorkspaceProjectEntity) = db.workspaceProjectDao().upsert(project)
    suspend fun deleteWorkspace(id: String) = db.workspaceProjectDao().deleteById(id)

    suspend fun upsertTerminalSession(session: TerminalSessionEntity) = db.terminalSessionDao().upsert(session)
    suspend fun deleteTerminalSession(id: String) = db.terminalSessionDao().deleteById(id)

    suspend fun upsertAiProfile(profile: AiProviderProfileEntity) = db.aiProfileDao().upsert(profile)
    suspend fun deleteAiProfile(id: String) = db.aiProfileDao().deleteById(id)

    suspend fun upsertChatMessage(msg: AgentChatMessageEntity) = db.agentChatDao().upsert(msg)
    suspend fun clearProjectChat(projectId: String) = db.agentChatDao().clearProjectChat(projectId)

    suspend fun upsertInstalledAgent(agent: InstalledAgentEntity) = db.installedAgentDao().upsert(agent)

    suspend fun upsertMcpServer(server: McpServerEntity) = db.mcpServerDao().upsert(server)
    suspend fun deleteMcpServer(id: String) = db.mcpServerDao().deleteById(id)

    suspend fun upsertSkill(skill: SkillEntity) = db.skillDao().upsert(skill)
    suspend fun deleteSkill(id: String) = db.skillDao().deleteById(id)

    suspend fun upsertSnippet(snippet: SnippetEntity) = db.snippetDao().upsert(snippet)
    suspend fun deleteSnippet(id: String) = db.snippetDao().deleteById(id)

    suspend fun upsertTutorialProgress(progress: TutorialProgressEntity) = db.tutorialProgressDao().upsert(progress)

    suspend fun logAudit(actor: String, action: String, target: String, status: String, details: String) {
        db.auditLogDao().insert(
            AuditLogEntity(
                actor = actor,
                action = action,
                target = target,
                status = status,
                details = details
            )
        )
    }

    suspend fun clearAuditLogs() = db.auditLogDao().clearAll()

    suspend fun upsertInstalledPackage(pkg: InstalledPackageEntity) = db.installedPackageDao().upsert(pkg)
    suspend fun deleteInstalledPackage(name: String) = db.installedPackageDao().deleteByName(name)

    // Settings delegates
    suspend fun setThemeMode(mode: ThemeMode) = settingsStore.setThemeMode(mode)
    suspend fun updateBackground(isDark: Boolean, config: BackgroundConfig) = settingsStore.updateBackground(isDark, config)
    suspend fun setTerminalFontSize(size: Float) = settingsStore.setTerminalFontSize(size)
    suspend fun setEditorFontSize(size: Float) = settingsStore.setEditorFontSize(size)
    suspend fun setEditorAutoSave(enabled: Boolean) = settingsStore.setEditorAutoSave(enabled)
    suspend fun setActiveDistroId(id: String) = settingsStore.setActiveDistroId(id)
    suspend fun setOfflineMode(enabled: Boolean) = settingsStore.setOfflineMode(enabled)
    suspend fun setRequireToolApproval(enabled: Boolean) = settingsStore.setRequireToolApproval(enabled)
    suspend fun setGitHubCredentials(rawToken: String, username: String) {
        val enc = if (rawToken.isBlank()) "" else crypto.encrypt(rawToken)
        settingsStore.setGitHubAuth(enc, username)
    }
    suspend fun setLastSelectedAiSelection(toolId: String?, profileId: String?) =
        settingsStore.setLastSelectedAiSelection(toolId, profileId)
    fun decryptSecret(encrypted: String): String = crypto.decrypt(encrypted)
    fun encryptSecret(raw: String): String = crypto.encrypt(raw)
}
