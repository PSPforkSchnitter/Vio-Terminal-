package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "linux_environments")
data class LinuxEnvironmentEntity(
    @PrimaryKey val id: String,
    val name: String,
    val distroKey: String, // debian, ubuntu, arch, alpine
    val version: String,
    val architecture: String, // arm64-v8a, x86_64, etc.
    val rootfsUrl: String,
    val sha256: String,
    val packageManager: String, // apt, pacman, apk
    val status: String, // NOT_INSTALLED, DOWNLOADING, EXTRACTING, READY, RUNNING, ERROR
    val installPath: String,
    val diskUsageBytes: Long = 0L,
    val lastStartedAt: Long = 0L,
    val envVarsJson: String = "{\"HOME\":\"/root\",\"TERM\":\"xterm-256color\",\"LANG\":\"C.UTF-8\"}",
    val pathOverride: String = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
    val notes: String = ""
)

@Entity(tableName = "workspace_projects")
data class WorkspaceProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val rootUriOrPath: String,
    val isSafUri: Boolean,
    val boundDistroId: String = "debian-13",
    val activeModelProfileId: String = "",
    val autoSave: Boolean = true,
    val requireApproval: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val lastOpenedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "terminal_sessions")
data class TerminalSessionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val distroId: String,
    val workingDir: String,
    val transcript: String = "",
    val commandHistoryJson: String = "[]",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "ai_provider_profiles")
data class AiProviderProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val providerType: String, // OPENAI, GEMINI, ANTHROPIC, DEEPSEEK, OPENROUTER, CUSTOM
    val baseUrl: String,
    val modelId: String,
    val encryptedApiKey: String = "",
    val contextWindow: Int = 128000,
    val temperature: Float = 0.2f,
    val systemPrompt: String = "You are Vio Agent, a precise coding assistant operating inside a sandboxed project workspace. Always inspect files before editing and explain destructive actions clearly.",
    val isDefault: Boolean = false,
    val lastTestedStatus: String = "Untested"
)

@Entity(tableName = "agent_chat_messages")
data class AgentChatMessageEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val profileId: String,
    val role: String, // USER, ASSISTANT, TOOL, SYSTEM
    val content: String,
    val toolName: String? = null,
    val toolArgsJson: String? = null,
    val diffPreview: String? = null,
    val approvalStatus: String = "NONE", // NONE, PENDING, APPROVED, REJECTED
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "installed_agents")
data class InstalledAgentEntity(
    @PrimaryKey val id: String, // opencode, claude-code, codex, gemini-cli, aider
    val name: String,
    val packageName: String,
    val commandName: String,
    val distroId: String,
    val status: String, // NOT_INSTALLED, STAGED, INSTALLED, INCOMPATIBLE
    val version: String = "",
    val compatibilityNote: String = "",
    val lastLog: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "mcp_servers")
data class McpServerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val transport: String, // HTTP, STDIO
    val endpointOrCommand: String,
    val argsJson: String = "[]",
    val envVarsJson: String = "{}",
    val enabled: Boolean = true,
    val status: String = "DISCONNECTED",
    val toolsJson: String = "[]",
    val disabledToolsJson: String = "[]",
    val lastLogs: String = "",
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "skills")
data class SkillEntity(
    @PrimaryKey val id: String,
    val name: String,
    val format: String, // SKILL_MD, AGENTS_MD, CLAUDE_MD, CURSORRULES
    val sourceUrl: String = "",
    val description: String,
    val instructions: String,
    val enabled: Boolean = true,
    val isBuiltIn: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "snippets")
data class SnippetEntity(
    @PrimaryKey val id: String,
    val title: String,
    val category: String,
    val language: String,
    val code: String,
    val description: String,
    val usageCount: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "tutorial_progress")
data class TutorialProgressEntity(
    @PrimaryKey val lessonId: String,
    val completed: Boolean = false,
    val isFavorite: Boolean = false,
    val lastAttemptOutput: String = "",
    val completedAt: Long = 0L
)

@Entity(tableName = "audit_logs")
data class AuditLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestamp: Long = System.currentTimeMillis(),
    val actor: String, // USER, AI_AGENT, SYSTEM, GIT, ROOTFS, PKG
    val action: String,
    val target: String,
    val status: String, // ALLOWED, DENIED, SUCCESS, ERROR
    val details: String
)

@Entity(tableName = "installed_packages")
data class InstalledPackageEntity(
    @PrimaryKey val name: String,
    val version: String,
    val architecture: String,
    val description: String,
    val category: String,
    val filesExtracted: Int,
    val sizeBytes: Long,
    val sha256Verified: Boolean,
    val status: String, // INSTALLED, UNPACKED_NO_EXEC, ERROR
    val installedAt: Long = System.currentTimeMillis()
)
