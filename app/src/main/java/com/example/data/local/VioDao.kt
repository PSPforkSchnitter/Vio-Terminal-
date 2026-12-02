package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface LinuxEnvironmentDao {
    @Query("SELECT * FROM linux_environments ORDER BY name ASC")
    fun observeAll(): Flow<List<LinuxEnvironmentEntity>>

    @Query("SELECT * FROM linux_environments WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): LinuxEnvironmentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: LinuxEnvironmentEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(items: List<LinuxEnvironmentEntity>)
}

@Dao
interface WorkspaceProjectDao {
    @Query("SELECT * FROM workspace_projects ORDER BY lastOpenedAt DESC")
    fun observeAll(): Flow<List<WorkspaceProjectEntity>>

    @Query("SELECT * FROM workspace_projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): WorkspaceProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: WorkspaceProjectEntity)

    @Query("DELETE FROM workspace_projects WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface TerminalSessionDao {
    @Query("SELECT * FROM terminal_sessions ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<TerminalSessionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(session: TerminalSessionEntity)

    @Query("DELETE FROM terminal_sessions WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface AiProfileDao {
    @Query("SELECT * FROM ai_provider_profiles ORDER BY isDefault DESC, name ASC")
    fun observeAll(): Flow<List<AiProviderProfileEntity>>

    @Query("SELECT * FROM ai_provider_profiles WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): AiProviderProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: AiProviderProfileEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(items: List<AiProviderProfileEntity>)

    @Query("DELETE FROM ai_provider_profiles WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface AgentChatDao {
    @Query("SELECT * FROM agent_chat_messages WHERE projectId = :projectId ORDER BY timestamp ASC")
    fun observeByProject(projectId: String): Flow<List<AgentChatMessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(msg: AgentChatMessageEntity)

    @Query("DELETE FROM agent_chat_messages WHERE projectId = :projectId")
    suspend fun clearProjectChat(projectId: String)
}

@Dao
interface InstalledAgentDao {
    @Query("SELECT * FROM installed_agents ORDER BY name ASC")
    fun observeAll(): Flow<List<InstalledAgentEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(agent: InstalledAgentEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(items: List<InstalledAgentEntity>)
}

@Dao
interface McpServerDao {
    @Query("SELECT * FROM mcp_servers ORDER BY name ASC")
    fun observeAll(): Flow<List<McpServerEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(server: McpServerEntity)

    @Query("DELETE FROM mcp_servers WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface SkillDao {
    @Query("SELECT * FROM skills ORDER BY isBuiltIn DESC, name ASC")
    fun observeAll(): Flow<List<SkillEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(skill: SkillEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(items: List<SkillEntity>)

    @Query("DELETE FROM skills WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface SnippetDao {
    @Query("SELECT * FROM snippets ORDER BY usageCount DESC, updatedAt DESC")
    fun observeAll(): Flow<List<SnippetEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(snippet: SnippetEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(items: List<SnippetEntity>)

    @Query("DELETE FROM snippets WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface TutorialProgressDao {
    @Query("SELECT * FROM tutorial_progress")
    fun observeAll(): Flow<List<TutorialProgressEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(progress: TutorialProgressEntity)
}

@Dao
interface AuditLogDao {
    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC LIMIT 250")
    fun observeRecent(): Flow<List<AuditLogEntity>>

    @Insert
    suspend fun insert(log: AuditLogEntity)

    @Query("DELETE FROM audit_logs")
    suspend fun clearAll()
}

@Dao
interface InstalledPackageDao {
    @Query("SELECT * FROM installed_packages ORDER BY name ASC")
    fun observeAll(): Flow<List<InstalledPackageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(pkg: InstalledPackageEntity)

    @Query("DELETE FROM installed_packages WHERE name = :name")
    suspend fun deleteByName(name: String)
}
