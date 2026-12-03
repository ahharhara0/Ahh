package com.example.storage

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "scripts")
data class ScriptEntity(
    @PrimaryKey val id: String,
    val name: String,
    val folder: String = "Default",
    val code: String,
    val isTemplate: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "tasks")
data class TaskEntity(
    @PrimaryKey val id: String,
    val name: String,
    val scriptId: String,
    val scriptName: String,
    val scriptCode: String,
    val tabId: String?,
    val sessionId: String,
    val status: String,
    val priority: Int = 0,
    val progress: Float = 0f,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    val resultSummary: String? = null,
    val errorReason: String? = null,
    val wasInterruptedOnRestart: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "task_logs")
data class TaskLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: String,
    val scriptName: String,
    val level: String,
    val message: String,
    val lineNumber: Int? = null,
    val traceback: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "bookmarks")
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val url: String,
    val folder: String = "General",
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val url: String,
    val visitedAt: Long = System.currentTimeMillis()
)

@Serializable
@Entity(tableName = "run_configs")
data class RunConfigEntity(
    @PrimaryKey val id: String = "default",
    val maxConcurrency: Int = 1,
    val defaultTimeoutMs: Long = 15_000L,
    val isolateCookiesPerTask: Boolean = true,
    val restoreTabsOnLaunch: Boolean = true,
    val autoSaveScripts: Boolean = true
)

@Entity(tableName = "secrets")
data class SecretEntity(
    @PrimaryKey val alias: String,
    val encryptedBase64: String,
    val ivBase64: String,
    val createdAt: Long = System.currentTimeMillis()
)
