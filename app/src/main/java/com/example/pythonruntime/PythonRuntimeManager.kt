package com.example.pythonruntime

import android.content.Context
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.example.security.BridgeSecurityGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Manages the embedded Chaquopy CPython 3.11 interpreter lifecycle, module loading,
 * background thread execution, timeout enforcement, and clean traceback reporting.
 */
class PythonRuntimeManager(
    private val context: Context
) : PythonRuntime {

    private val _isInitialized = MutableStateFlow(false)
    override val isInitialized: StateFlow<Boolean> = _isInitialized.asStateFlow()

    override val pythonVersion: String = "CPython 3.11 (Chaquopy 17.2)"

    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    override fun ensureStarted() {
        if (!Python.isStarted()) {
            Python.start(AndroidPlatform(context.applicationContext))
        }
        _isInitialized.value = true
    }

    override suspend fun executeScript(
        taskId: String,
        scriptName: String,
        code: String,
        bridge: PythonBridgeCallback,
        defaultTabId: String,
        scriptTimeoutMs: Long
    ): PythonExecutionResult = withContext(Dispatchers.IO) {
        val validation = BridgeSecurityGuard.validatePythonCode(code)
        if (validation.isFailure) {
            return@withContext PythonExecutionResult(
                status = "FAILED",
                message = validation.exceptionOrNull()?.message ?: "Script failed security validation."
            )
        }

        ensureStarted()
        val workspaceDir = java.io.File(context.filesDir, "python_workspace").apply { mkdirs() }.absolutePath
        val py = Python.getInstance()
        val runnerModule = py.getModule("autobrowser.runtime.runner")
        val rawResult = runnerModule.callAttr(
            "run_user_script",
            taskId,
            scriptName,
            code,
            bridge,
            defaultTabId,
            scriptTimeoutMs,
            workspaceDir
        ).toString()

        runCatching {
            val obj = json.parseToJsonElement(rawResult).jsonObject
            PythonExecutionResult(
                status = obj["status"]?.jsonPrimitive?.content ?: "FAILED",
                message = obj["message"]?.jsonPrimitive?.content ?: "Unknown result",
                lineNumber = obj["lineNumber"]?.jsonPrimitive?.intOrNull,
                traceback = obj["traceback"]?.jsonPrimitive?.content
            )
        }.getOrElse { parseErr ->
            PythonExecutionResult(
                status = "FAILED",
                message = "Failed to parse Python runner output: ${parseErr.message}"
            )
        }
    }
}
