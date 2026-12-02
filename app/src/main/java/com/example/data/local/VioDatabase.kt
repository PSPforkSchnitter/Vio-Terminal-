package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        LinuxEnvironmentEntity::class,
        WorkspaceProjectEntity::class,
        TerminalSessionEntity::class,
        AiProviderProfileEntity::class,
        AgentChatMessageEntity::class,
        InstalledAgentEntity::class,
        McpServerEntity::class,
        SkillEntity::class,
        SnippetEntity::class,
        TutorialProgressEntity::class,
        AuditLogEntity::class,
        InstalledPackageEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class VioDatabase : RoomDatabase() {
    abstract fun linuxEnvironmentDao(): LinuxEnvironmentDao
    abstract fun workspaceProjectDao(): WorkspaceProjectDao
    abstract fun terminalSessionDao(): TerminalSessionDao
    abstract fun aiProfileDao(): AiProfileDao
    abstract fun agentChatDao(): AgentChatDao
    abstract fun installedAgentDao(): InstalledAgentDao
    abstract fun mcpServerDao(): McpServerDao
    abstract fun skillDao(): SkillDao
    abstract fun snippetDao(): SnippetDao
    abstract fun tutorialProgressDao(): TutorialProgressDao
    abstract fun auditLogDao(): AuditLogDao
    abstract fun installedPackageDao(): InstalledPackageDao

    companion object {
        @Volatile
        private var INSTANCE: VioDatabase? = null

        fun getInstance(context: Context): VioDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    VioDatabase::class.java,
                    "vio_terminal.db"
                ).fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
