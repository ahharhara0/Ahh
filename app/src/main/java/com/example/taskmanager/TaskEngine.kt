package com.example.taskmanager

import com.example.automation.AutomationEngine
import com.example.browser.TabManager
import com.example.pythonruntime.PythonRuntime
import com.example.security.ScriptCapability
import com.example.security.ScriptPermissions
import com.example.sessions.BrowserSessionManager
import com.example.storage.LogRepository
import com.example.storage.SecretRepository
import com.example.storage.SettingsDataStore
import com.example.storage.TaskEntity
import com.example.storage.TaskRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class DuplicateTaskException(message: String) : IllegalStateException(message)

/**
 * Atomic, Mutex-synchronized task queue enforcing:
 * - Hard cap of MAX_TASKS (20) total registered tasks in the system
 * - Atomic single enqueue & all-or-nothing enqueueBatch
 * - Duplicate prevention across queued + active tasks
 * - Priority ordering and non-conflicting WebView scheduling
 */
class TaskQueue {
    private val mutex = Mutex()
    private val queue = ArrayList<AutomationTask>()
    private val registeredIds = LinkedHashSet<String>()
    private val activeFingerprints = HashMap<String, String>() // taskId -> "scriptId::tabId"

    suspend fun syncRegisteredFromStorage(existing: List<AutomationTask>) = mutex.withLock {
        registeredIds.clear()
        activeFingerprints.clear()
        existing.forEach { t ->
            registeredIds.add(t.id)
            if (t.status == TaskStatus.QUEUED || t.status == TaskStatus.RUNNING || t.status == TaskStatus.PAUSED) {
                activeFingerprints[t.id] = fingerprint(t.scriptId, t.targetTabId)
            }
        }
    }

    suspend fun enqueue(
        task: AutomationTask,
        allowDuplicate: Boolean
    ): Result<AutomationTask> = mutex.withLock {
        if (registeredIds.size >= MAX_TASKS) {
            return@withLock Result.failure(
                IllegalStateException("Task limit reached ($MAX_TASKS max registered tasks). Clear finished tasks to add more.")
            )
        }
        val fp = fingerprint(task.scriptId, task.targetTabId)
        if (!allowDuplicate && activeFingerprints.containsValue(fp)) {
            return@withLock Result.failure(
                DuplicateTaskException("Task '${task.name}' is already queued or running for this target.")
            )
        }
        registeredIds.add(task.id)
        activeFingerprints[task.id] = fp
        queue.add(task)
        sortQueue()
        Result.success(task)
    }

    suspend fun enqueueBatchAtomic(
        batch: List<AutomationTask>,
        allowDuplicates: Boolean
    ): Result<List<AutomationTask>> = mutex.withLock {
        if (batch.isEmpty()) return@withLock Result.success(emptyList())
        if (registeredIds.size + batch.size > MAX_TASKS) {
            return@withLock Result.failure(
                IllegalStateException(
                    "Atomic batch rejected: adding ${batch.size} tasks would exceed the $MAX_TASKS task limit (currently ${registeredIds.size})."
                )
            )
        }
        if (!allowDuplicates) {
            val batchFps = HashSet<String>()
            for (item in batch) {
                val fp = fingerprint(item.scriptId, item.targetTabId)
                if (activeFingerprints.containsValue(fp) || !batchFps.add(fp)) {
                    return@withLock Result.failure(
                        DuplicateTaskException("Atomic batch rejected: duplicate task '${item.name}' detected.")
                    )
                }
            }
        }
        batch.forEach { item ->
            registeredIds.add(item.id)
            activeFingerprints[item.id] = fingerprint(item.scriptId, item.targetTabId)
            queue.add(item)
        }
        sortQueue()
        Result.success(batch)
    }

    suspend fun pollNextEligible(isTabLocked: (String) -> Boolean): AutomationTask? = mutex.withLock {
        val idx = queue.indexOfFirst { task ->
            task.isolateSession || task.targetTabId == null || !isTabLocked(task.targetTabId)
        }
        if (idx >= 0) queue.removeAt(idx) else null
    }

    suspend fun markFinished(taskId: String) = mutex.withLock {
        activeFingerprints.remove(taskId)
    }

    suspend fun unregister(taskId: String) = mutex.withLock {
        registeredIds.remove(taskId)
        activeFingerprints.remove(taskId)
        queue.removeAll { it.id == taskId }
    }

    suspend fun unregisterMany(taskIds: Collection<String>) = mutex.withLock {
        val idSet = taskIds.toSet()
        registeredIds.removeAll(idSet)
        idSet.forEach { activeFingerprints.remove(it) }
        queue.removeAll { it.id in idSet }
    }

    suspend fun removeFromQueueOnly(taskId: String): Boolean = mutex.withLock {
        activeFingerprints.remove(taskId)
        queue.removeAll { it.id == taskId }
    }

    suspend fun clearActiveQueue(): List<AutomationTask> = mutex.withLock {
        val removed = queue.toList()
        removed.forEach { activeFingerprints.remove(it.id) }
        queue.clear()
        removed
    }

    suspend fun reprioritize(taskId: String, priority: TaskPriority) = mutex.withLock {
        val idx = queue.indexOfFirst { it.id == taskId }
        if (idx >= 0) {
            queue[idx] = queue[idx].copy(priority = priority)
            sortQueue()
        }
    }

    private fun sortQueue() {
        queue.sortWith(compareByDescending<AutomationTask> { it.priority.weight }.thenBy { it.createdAt })
    }

    private fun fingerprint(scriptId: String, tabId: String?): String =
        "$scriptId::${tabId ?: "auto"}"

    companion object {
        const val MAX_TASKS = 20
    }
}

/**
 * Executes queued Python automation tasks with:
 * - Dynamic concurrency throttling based on RAM, heap pressure, and power-save mode
 * - Per-tab lock awareness so two tasks never execute concurrently on the same WebView
 * - Reference-counted session lifecycle & clean tab-close cancellation
 * - Line-level Python error reporting and capability approval prompts
 */
class TaskExecutor(
    private val taskRepository: TaskRepository,
    private val logRepository: LogRepository,
    private val pythonRuntime: PythonRuntime,
    private val automationEngine: AutomationEngine,
    private val tabManager: TabManager,
    private val sessionManager: BrowserSessionManager,
    private val secretRepository: SecretRepository,
    private val settingsDataStore: SettingsDataStore,
    private val onActiveRunningChanged: (runningCount: Int, queuedCount: Int) -> Unit
) : TaskManager {

    private class ExecutionControl(
        val permissions: ScriptPermissions,
        val targetTabId: String?
    ) {
        val cancelled = AtomicBoolean(false)
        val paused = AtomicBoolean(false)
        @Volatile var activeTabId: String? = targetTabId
        @Volatile var job: Job? = null
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val queue = TaskQueue()
    private val dispatchMutex = Mutex()
    private val controls = ConcurrentHashMap<String, ExecutionControl>()
    private val taskPermissions = ConcurrentHashMap<String, ScriptPermissions>()
    private val pendingCapabilityDeferreds = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    @Volatile
    private var userMaxConcurrency: Int = 1

    private val _tasks = MutableStateFlow<List<AutomationTask>>(emptyList())
    override val tasks: StateFlow<List<AutomationTask>> = _tasks.asStateFlow()

    private val _runningCount = MutableStateFlow(0)
    override val runningCount: StateFlow<Int> = _runningCount.asStateFlow()

    private val _queuedCount = MutableStateFlow(0)
    override val queuedCount: StateFlow<Int> = _queuedCount.asStateFlow()

    private val _effectiveConcurrency = MutableStateFlow(1)
    override val effectiveConcurrency: StateFlow<Int> = _effectiveConcurrency.asStateFlow()

    private val _lastScriptError = MutableStateFlow<ScriptErrorInfo?>(null)
    override val lastScriptError: StateFlow<ScriptErrorInfo?> = _lastScriptError.asStateFlow()

    private val _pendingCapabilityRequest = MutableStateFlow<PendingCapabilityRequest?>(null)
    override val pendingCapabilityRequest: StateFlow<PendingCapabilityRequest?> = _pendingCapabilityRequest.asStateFlow()

    init {
        scope.launch {
            settingsDataStore.settingsFlow.collect { settings ->
                userMaxConcurrency = settings.maxConcurrency.coerceIn(1, 4)
                recomputeEffectiveConcurrency()
                scheduleNextIfCapacity()
            }
        }
        scope.launch {
            sessionManager.resourceSnapshot.collect {
                recomputeEffectiveConcurrency()
            }
        }
        scope.launch {
            taskRepository.tasks.collect { entities ->
                val mapped = entities.map { it.toDomain() }
                _tasks.value = mapped
                queue.syncRegisteredFromStorage(mapped)
                val running = mapped.count { it.status == TaskStatus.RUNNING || it.status == TaskStatus.PAUSED }
                val queued = mapped.count { it.status == TaskStatus.QUEUED }
                _runningCount.value = running
                _queuedCount.value = queued
                onActiveRunningChanged(running, queued)
            }
        }
    }

    private fun recomputeEffectiveConcurrency() {
        val snap = sessionManager.resourceSnapshot.value
        val recommended = snap.recommendedMaxConcurrency.coerceIn(1, 4)
        _effectiveConcurrency.value = minOf(userMaxConcurrency, recommended).coerceAtLeast(1)
    }

    override suspend fun enqueueTask(
        name: String,
        scriptId: String,
        scriptName: String,
        scriptCode: String,
        targetTabId: String?,
        isolateSession: Boolean,
        priority: TaskPriority,
        allowDuplicate: Boolean,
        permissions: ScriptPermissions
    ): Result<AutomationTask> {
        val task = AutomationTask(
            id = "task_${UUID.randomUUID().toString().take(8)}",
            name = name.ifBlank { scriptName },
            scriptId = scriptId,
            scriptName = scriptName,
            scriptCode = scriptCode,
            targetTabId = targetTabId,
            isolateSession = isolateSession,
            priority = priority,
            status = TaskStatus.QUEUED
        )
        val res = queue.enqueue(task, allowDuplicate)
        if (res.isSuccess) {
            taskPermissions[task.id] = permissions
            taskRepository.upsertTask(task.toEntity())
            logRepository.appendLog(
                task.id,
                scriptName,
                "INFO",
                "Queued task '${task.name}' (priority=${priority.label}, isolated=$isolateSession)"
            )
            scheduleNextIfCapacity()
        }
        return res
    }

    override suspend fun enqueueBatch(
        tasksToQueue: List<AutomationTask>,
        allowDuplicates: Boolean,
        permissions: ScriptPermissions
    ): Result<List<AutomationTask>> {
        val normalized = tasksToQueue.map { item ->
            item.copy(
                id = if (item.id.isBlank()) "task_${UUID.randomUUID().toString().take(8)}" else item.id,
                status = TaskStatus.QUEUED
            )
        }
        val res = queue.enqueueBatchAtomic(normalized, allowDuplicates)
        if (res.isSuccess) {
            normalized.forEach { t ->
                taskPermissions[t.id] = permissions
                taskRepository.upsertTask(t.toEntity())
            }
            logRepository.appendLog(
                "batch",
                "BatchQueue",
                "INFO",
                "Atomically queued ${normalized.size} task(s)."
            )
            scheduleNextIfCapacity()
        }
        return res
    }

    override fun pauseTask(taskId: String) {
        val ctrl = controls[taskId] ?: return
        ctrl.paused.set(true)
        scope.launch {
            taskRepository.getTask(taskId)?.let { entity ->
                if (entity.status == TaskStatus.RUNNING.name) {
                    taskRepository.upsertTask(entity.copy(status = TaskStatus.PAUSED.name))
                    logRepository.appendLog(taskId, entity.scriptName, "WARN", "Task paused.")
                }
            }
        }
    }

    override fun resumeTask(taskId: String) {
        val ctrl = controls[taskId] ?: return
        ctrl.paused.set(false)
        scope.launch {
            taskRepository.getTask(taskId)?.let { entity ->
                if (entity.status == TaskStatus.PAUSED.name) {
                    taskRepository.upsertTask(entity.copy(status = TaskStatus.RUNNING.name))
                    logRepository.appendLog(taskId, entity.scriptName, "INFO", "Task resumed.")
                }
            }
        }
    }

    override fun cancelTask(taskId: String) {
        controls[taskId]?.let { ctrl ->
            ctrl.cancelled.set(true)
            ctrl.paused.set(false)
        }
        scope.launch {
            val removedFromQueue = queue.removeFromQueueOnly(taskId)
            taskRepository.getTask(taskId)?.let { entity ->
                if (entity.status == TaskStatus.QUEUED.name || removedFromQueue || entity.status == TaskStatus.RUNNING.name || entity.status == TaskStatus.PAUSED.name) {
                    taskRepository.upsertTask(
                        entity.copy(
                            status = TaskStatus.CANCELLED.name,
                            finishedAt = System.currentTimeMillis(),
                            errorReason = "Cancelled by user"
                        )
                    )
                    logRepository.appendLog(taskId, entity.scriptName, "WARN", "Task cancelled by user.")
                }
            }
            scheduleNextIfCapacity()
        }
    }

    override fun cancelTasksForTab(tabId: String) {
        controls.entries
            .filter { it.value.activeTabId == tabId || it.value.targetTabId == tabId }
            .forEach { (taskId, ctrl) ->
                ctrl.cancelled.set(true)
                ctrl.paused.set(false)
                scope.launch {
                    logRepository.appendLog(taskId, "TabGuard", "WARN", "Target tab $tabId was closed; cancelling running task safely.")
                }
            }
    }

    override fun emergencyStopAll() {
        scope.launch {
            queue.clearActiveQueue()
            pendingCapabilityDeferreds.values.forEach { it.complete(false) }
            pendingCapabilityDeferreds.clear()
            _pendingCapabilityRequest.value = null

            controls.values.forEach { ctrl ->
                ctrl.cancelled.set(true)
                ctrl.paused.set(false)
                ctrl.job?.cancel(CancellationException("Emergency stop"))
            }
            val active = _tasks.value.filter {
                it.status == TaskStatus.QUEUED || it.status == TaskStatus.RUNNING || it.status == TaskStatus.PAUSED
            }
            val now = System.currentTimeMillis()
            active.forEach { task ->
                queue.markFinished(task.id)
                taskRepository.upsertTask(
                    task.copy(
                        status = TaskStatus.CANCELLED,
                        finishedAt = now,
                        errorReason = "Emergency Stop triggered"
                    ).toEntity()
                )
            }
            logRepository.appendLog("system", "EmergencyStop", "WARN", "Emergency Stop terminated ${active.size} active/queued task(s).")
        }
    }

    override suspend fun retryTask(taskId: String): Result<AutomationTask> {
        val existing = taskRepository.getTask(taskId)?.toDomain()
            ?: return Result.failure(IllegalArgumentException("Task not found"))
        return enqueueTask(
            name = existing.name,
            scriptId = existing.scriptId,
            scriptName = existing.scriptName,
            scriptCode = existing.scriptCode,
            targetTabId = existing.targetTabId,
            isolateSession = existing.isolateSession,
            priority = existing.priority,
            allowDuplicate = true
        )
    }

    override suspend fun updatePriority(taskId: String, priority: TaskPriority) {
        queue.reprioritize(taskId, priority)
        taskRepository.getTask(taskId)?.let { entity ->
            taskRepository.upsertTask(entity.copy(priority = priority.weight))
        }
    }

    override suspend fun clearFinished() {
        val finishedIds = _tasks.value
            .filter { it.status == TaskStatus.COMPLETED || it.status == TaskStatus.FAILED || it.status == TaskStatus.CANCELLED }
            .map { it.id }
        queue.unregisterMany(finishedIds)
        taskRepository.clearFinished()
    }

    override suspend fun deleteTask(taskId: String) {
        cancelTask(taskId)
        queue.unregister(taskId)
        taskRepository.deleteTask(taskId)
    }

    override fun setMaxConcurrency(limit: Int) {
        userMaxConcurrency = limit.coerceIn(1, 4)
        recomputeEffectiveConcurrency()
        scheduleNextIfCapacity()
    }

    override fun respondToCapabilityRequest(requestId: String, granted: Boolean) {
        pendingCapabilityDeferreds.remove(requestId)?.complete(granted)
        if (_pendingCapabilityRequest.value?.requestId == requestId) {
            _pendingCapabilityRequest.value = null
        }
    }

    override fun clearScriptError() {
        _lastScriptError.value = null
    }

    override suspend fun recoverOnStartup(): List<AutomationTask> {
        val interrupted = taskRepository.markInterruptedActiveTasksOnStartup().map { it.toDomain() }
        if (interrupted.isNotEmpty()) {
            logRepository.appendLog(
                taskId = "system",
                scriptName = "Recovery",
                level = "WARN",
                message = "Recovered ${interrupted.size} task(s) from previous app session. Previously running tasks were marked interrupted and can be safely resumed."
            )
            interrupted.filter { it.status == TaskStatus.QUEUED }.forEach { queuedTask ->
                queue.enqueue(queuedTask, allowDuplicate = true)
            }
            scheduleNextIfCapacity()
        }
        return interrupted
    }

    private fun scheduleNextIfCapacity() {
        scope.launch {
            dispatchMutex.withLock {
                recomputeEffectiveConcurrency()
                val limit = _effectiveConcurrency.value
                while (controls.size < limit) {
                    val next = queue.pollNextEligible { tabId ->
                        tabManager.isTabLocked(tabId) ||
                            controls.values.any { it.activeTabId == tabId }
                    } ?: break
                    launchTask(next)
                }
            }
        }
    }

    private fun launchTask(task: AutomationTask) {
        val perms = taskPermissions.remove(task.id) ?: ScriptPermissions()
        val control = ExecutionControl(perms, task.targetTabId)
        controls[task.id] = control

        val job = scope.launch {
            var sessionId: String? = null
            try {
                val settings = settingsDataStore.settingsFlow.first()
                val session = sessionManager.acquireSession(
                    taskId = task.id,
                    preferredTabId = task.targetTabId,
                    isolateSession = task.isolateSession
                )
                sessionId = session.id
                control.activeTabId = session.tabId

                val runningEntity = task.copy(
                    status = TaskStatus.RUNNING,
                    sessionId = session.id,
                    targetTabId = session.tabId,
                    startedAt = System.currentTimeMillis(),
                    progress = 0.1f,
                    wasInterruptedOnRestart = false
                ).toEntity()
                taskRepository.upsertTask(runningEntity)

                val backend = automationEngine.getActiveBackend()
                logRepository.appendLog(
                    taskId = task.id,
                    scriptName = task.scriptName,
                    level = "INFO",
                    message = "Running '${task.name}' on ${backend.displayName} (tab=${session.tabId}, session=${session.id}, isolated=${session.isTruePlatformIsolation})"
                )

                val bridge = backend.createBridge(
                    taskId = task.id,
                    scriptName = task.scriptName,
                    defaultTabId = session.tabId,
                    sessionId = session.id,
                    defaultCommandTimeoutMs = settings.commandTimeoutMs,
                    permissions = control.permissions,
                    isCancelledFn = { control.cancelled.get() },
                    waitIfPausedFn = {
                        while (control.paused.get() && !control.cancelled.get()) {
                            Thread.sleep(100)
                        }
                    },
                    onLogFn = { level, message, lineNumber, traceback ->
                        scope.launch(Dispatchers.IO) {
                            logRepository.appendLog(task.id, task.scriptName, level, message, lineNumber, traceback)
                        }
                    },
                    onRequestCapabilityFn = { capability, detail ->
                        val reqId = "cap_${UUID.randomUUID().toString().take(8)}"
                        val deferred = CompletableDeferred<Boolean>()
                        pendingCapabilityDeferreds[reqId] = deferred
                        _pendingCapabilityRequest.value = PendingCapabilityRequest(
                            requestId = reqId,
                            taskId = task.id,
                            scriptName = task.scriptName,
                            capability = capability,
                            detail = detail
                        )
                        runBlocking {
                            runCatching { deferred.await() }.getOrDefault(false)
                        }
                    },
                    onSecretLookupFn = { alias ->
                        runBlocking { secretRepository.getSecret(alias) }
                    }
                )

                val execResult = pythonRuntime.executeScript(
                    taskId = task.id,
                    scriptName = task.scriptName,
                    code = task.scriptCode,
                    bridge = bridge,
                    defaultTabId = session.tabId,
                    scriptTimeoutMs = 300_000L
                )

                val finalStatus = when {
                    control.cancelled.get() || execResult.status == "CANCELLED" -> TaskStatus.CANCELLED
                    execResult.status == "COMPLETED" -> TaskStatus.COMPLETED
                    else -> TaskStatus.FAILED
                }

                if (finalStatus == TaskStatus.FAILED) {
                    _lastScriptError.value = ScriptErrorInfo(
                        taskId = task.id,
                        scriptId = task.scriptId,
                        scriptName = task.scriptName,
                        lineNumber = execResult.lineNumber,
                        message = execResult.message,
                        traceback = execResult.traceback
                    )
                }

                taskRepository.upsertTask(
                    runningEntity.copy(
                        status = finalStatus.name,
                        progress = if (finalStatus == TaskStatus.COMPLETED) 1f else 0.5f,
                        finishedAt = System.currentTimeMillis(),
                        resultSummary = if (finalStatus == TaskStatus.COMPLETED) execResult.message else null,
                        errorReason = if (finalStatus != TaskStatus.COMPLETED) execResult.message else null
                    )
                )

                val logLevel = when (finalStatus) {
                    TaskStatus.COMPLETED -> "INFO"
                    TaskStatus.CANCELLED -> "WARN"
                    else -> "ERROR"
                }
                logRepository.appendLog(task.id, task.scriptName, logLevel, execResult.message, execResult.lineNumber, null)
            } catch (ce: CancellationException) {
                taskRepository.getTask(task.id)?.let { current ->
                    taskRepository.upsertTask(
                        current.copy(
                            status = TaskStatus.CANCELLED.name,
                            finishedAt = System.currentTimeMillis(),
                            errorReason = ce.message ?: "Cancelled"
                        )
                    )
                }
            } catch (t: Throwable) {
                taskRepository.getTask(task.id)?.let { current ->
                    taskRepository.upsertTask(
                        current.copy(
                            status = TaskStatus.FAILED.name,
                            finishedAt = System.currentTimeMillis(),
                            errorReason = t.message ?: t.javaClass.simpleName
                        )
                    )
                }
                logRepository.appendLog(task.id, task.scriptName, "ERROR", "Task execution error: ${t.message}")
            } finally {
                controls.remove(task.id)
                queue.markFinished(task.id)
                sessionId?.let { sessionManager.releaseSession(it) }
                sessionManager.refreshTelemetry()
                scheduleNextIfCapacity()
            }
        }
        control.job = job
    }

    private fun AutomationTask.toEntity() = TaskEntity(
        id = id,
        name = name,
        scriptId = scriptId,
        scriptName = scriptName,
        scriptCode = scriptCode,
        tabId = targetTabId,
        sessionId = sessionId,
        status = status.name,
        priority = priority.weight,
        progress = progress,
        startedAt = startedAt,
        finishedAt = finishedAt,
        resultSummary = resultSummary,
        errorReason = errorReason,
        wasInterruptedOnRestart = wasInterruptedOnRestart,
        createdAt = createdAt
    )

    private fun TaskEntity.toDomain() = AutomationTask(
        id = id,
        name = name,
        scriptId = scriptId,
        scriptName = scriptName,
        scriptCode = scriptCode,
        targetTabId = tabId,
        isolateSession = sessionId.startsWith("iso_"),
        sessionId = sessionId,
        status = runCatching { TaskStatus.valueOf(status) }.getOrDefault(TaskStatus.FAILED),
        priority = TaskPriority.entries.firstOrNull { it.weight == priority } ?: TaskPriority.NORMAL,
        progress = progress,
        startedAt = startedAt,
        finishedAt = finishedAt,
        resultSummary = resultSummary,
        errorReason = errorReason,
        wasInterruptedOnRestart = wasInterruptedOnRestart,
        createdAt = createdAt
    )
}
