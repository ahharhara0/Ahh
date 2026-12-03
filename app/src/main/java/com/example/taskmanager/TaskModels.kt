package com.example.taskmanager

import com.example.security.ScriptCapability
import com.example.security.ScriptPermissions
import kotlinx.coroutines.flow.StateFlow

enum class TaskStatus {
    QUEUED,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

enum class TaskPriority(val weight: Int, val label: String) {
    LOW(1, "Low"),
    NORMAL(2, "Normal"),
    HIGH(3, "High")
}

data class AutomationTask(
    val id: String,
    val name: String,
    val scriptId: String,
    val scriptName: String,
    val scriptCode: String,
    val targetTabId: String?,
    val isolateSession: Boolean = true,
    val sessionId: String = "pending",
    val status: TaskStatus = TaskStatus.QUEUED,
    val priority: TaskPriority = TaskPriority.NORMAL,
    val progress: Float = 0f,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    val resultSummary: String? = null,
    val errorReason: String? = null,
    val errorLineNumber: Int? = null,
    val wasInterruptedOnRestart: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

data class ScriptErrorInfo(
    val taskId: String,
    val scriptId: String,
    val scriptName: String,
    val lineNumber: Int?,
    val message: String,
    val traceback: String?
)

data class PendingCapabilityRequest(
    val requestId: String,
    val taskId: String,
    val scriptName: String,
    val capability: ScriptCapability,
    val detail: String
)

interface TaskManager {
    val tasks: StateFlow<List<AutomationTask>>
    val runningCount: StateFlow<Int>
    val queuedCount: StateFlow<Int>
    val effectiveConcurrency: StateFlow<Int>
    val lastScriptError: StateFlow<ScriptErrorInfo?>
    val pendingCapabilityRequest: StateFlow<PendingCapabilityRequest?>

    suspend fun enqueueTask(
        name: String,
        scriptId: String,
        scriptName: String,
        scriptCode: String,
        targetTabId: String?,
        isolateSession: Boolean,
        priority: TaskPriority = TaskPriority.NORMAL,
        allowDuplicate: Boolean = false,
        permissions: ScriptPermissions = ScriptPermissions()
    ): Result<AutomationTask>

    suspend fun enqueueBatch(
        tasksToQueue: List<AutomationTask>,
        allowDuplicates: Boolean = false,
        permissions: ScriptPermissions = ScriptPermissions()
    ): Result<List<AutomationTask>>

    fun pauseTask(taskId: String)
    fun resumeTask(taskId: String)
    fun cancelTask(taskId: String)
    fun cancelTasksForTab(tabId: String)
    fun emergencyStopAll()
    suspend fun retryTask(taskId: String): Result<AutomationTask>
    suspend fun updatePriority(taskId: String, priority: TaskPriority)
    suspend fun clearFinished()
    suspend fun deleteTask(taskId: String)
    fun setMaxConcurrency(limit: Int)
    fun respondToCapabilityRequest(requestId: String, granted: Boolean)
    fun clearScriptError()
    suspend fun recoverOnStartup(): List<AutomationTask>
}
