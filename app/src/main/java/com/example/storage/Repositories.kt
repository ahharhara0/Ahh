package com.example.storage

import com.example.security.KeystoreManager
import com.example.security.SensitiveDataRedactor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

interface ScriptRepository {
    val scripts: Flow<List<ScriptEntity>>
    suspend fun seedDefaultsIfEmpty()
    suspend fun getScript(id: String): ScriptEntity?
    suspend fun saveScript(script: ScriptEntity)
    suspend fun deleteScript(id: String)
}

interface LogRepository {
    val recentLogs: Flow<List<TaskLogEntity>>
    fun logsForTask(taskId: String): Flow<List<TaskLogEntity>>
    suspend fun appendLog(
        taskId: String,
        scriptName: String,
        level: String,
        message: String,
        lineNumber: Int? = null,
        traceback: String? = null
    )
    suspend fun clearAll()
    suspend fun clearForTask(taskId: String)
    suspend fun exportLogsAsJson(): String
    suspend fun exportLogsAsText(): String
}

interface TaskRepository {
    val tasks: Flow<List<TaskEntity>>
    suspend fun upsertTask(task: TaskEntity)
    suspend fun getTask(id: String): TaskEntity?
    suspend fun deleteTask(id: String)
    suspend fun clearFinished()
    suspend fun markInterruptedActiveTasksOnStartup(): List<TaskEntity>
}

interface BrowserRepository {
    val bookmarks: Flow<List<BookmarkEntity>>
    val history: Flow<List<HistoryEntity>>
    suspend fun toggleBookmark(title: String, url: String)
    suspend fun deleteBookmark(id: Long)
    suspend fun recordHistory(title: String, url: String)
    suspend fun clearHistory()
    suspend fun isBookmarked(url: String): Boolean
}

class RoomScriptRepository(private val dao: ScriptDao) : ScriptRepository {
    override val scripts: Flow<List<ScriptEntity>> = dao.observeAllScripts()

    override suspend fun seedDefaultsIfEmpty() {
        val now = System.currentTimeMillis()
        val btcTemplate = ScriptEntity(
            id = "template_btc_automation",
            name = "btc_automation_android.py",
            folder = "Templates",
            code = com.example.editor.BTC_AUTOMATION_ANDROID_SCRIPT,
            isTemplate = true,
            createdAt = now - 4000,
            updatedAt = now - 4000
        )
        if (dao.count() > 0) {
            val existingBtc = dao.getById("template_btc_automation")
            if (existingBtc == null || existingBtc.isTemplate) {
                dao.upsert(btcTemplate)
            }
            return
        }
        dao.upsertAll(
            listOf(
                ScriptEntity(
                    id = "starter_extract_headings",
                    name = "extract_example.py",
                    folder = "Starter",
                    code = """
                        # AutoBrowser Pro - Quick Start
                        page.goto("https://example.com")
                        print("Page Title:", page.title())
                        heading = page.locator("h1").text_content()
                        print("Heading:", heading)
                        links = page.locator("a").all_text_contents()
                        print("Links:", links)
                    """.trimIndent(),
                    isTemplate = false,
                    createdAt = now,
                    updatedAt = now
                ),
                ScriptEntity(
                    id = "template_search_form",
                    name = "search_and_extract.py",
                    folder = "Templates",
                    code = """
                        # Form Fill & Wait Example
                        page.goto("https://duckduckgo.com")
                        page.wait_for_selector("input[name='q']")
                        page.locator("input[name='q']").fill("Android WebView automation")
                        page.locator("button[type='submit']").click()
                        page.wait_for_timeout(1500)
                        print("Current URL:", page.url())
                        print("Title:", page.title())
                    """.trimIndent(),
                    isTemplate = true,
                    createdAt = now - 1000,
                    updatedAt = now - 1000
                ),
                ScriptEntity(
                    id = "template_dom_scrape",
                    name = "dom_links_scraper.py",
                    folder = "Templates",
                    code = """
                        # Extract structured links & attributes
                        page.goto("https://news.ycombinator.com")
                        page.wait_for_selector(".titleline > a")
                        titles = page.locator(".titleline > a").all_text_contents()
                        count = page.locator(".titleline > a").count()
                        print(f"Found {count} stories:")
                        for i, t in enumerate(titles[:5]):
                            href = page.locator(".titleline > a").nth(i).get_attribute("href")
                            print(f"{i+1}. {t} -> {href}")
                    """.trimIndent(),
                    isTemplate = true,
                    createdAt = now - 2000,
                    updatedAt = now - 2000
                ),
                ScriptEntity(
                    id = "template_playwright_style",
                    name = "browser_context_demo.py",
                    folder = "Templates",
                    code = """
                        # Standard Playwright sync_api script (runs directly inside AutoBrowser WebView)
                        from playwright.sync_api import sync_playwright, TimeoutError as PlaywrightTimeoutError

                        with sync_playwright() as p:
                            context = p.chromium.launch_persistent_context(user_data_dir="profile")
                            tab1 = context.pages[0] if context.pages else context.new_page()
                            tab1.goto("https://example.com", wait_until="domcontentloaded")
                            print("Tab 1 URL:", tab1.url, "| Title:", tab1.title())
                            tab1.locator('a:has-text("More information"):visible').first.wait_for(state="visible", timeout=5000)
                            tab1.evaluate("window.scrollTo(0, document.body.scrollHeight)")
                            print("Done!")
                    """.trimIndent(),
                    isTemplate = true,
                    createdAt = now - 3000,
                    updatedAt = now - 3000
                ),
                btcTemplate
            )
        )
    }

    override suspend fun getScript(id: String): ScriptEntity? = dao.getById(id)

    override suspend fun saveScript(script: ScriptEntity) {
        val withId = if (script.id.isBlank()) script.copy(id = UUID.randomUUID().toString()) else script
        dao.upsert(withId.copy(updatedAt = System.currentTimeMillis()))
    }

    override suspend fun deleteScript(id: String) = dao.deleteById(id)
}

class RoomLogRepository(private val dao: TaskLogDao) : LogRepository {
    private val json = Json { prettyPrint = true }

    override val recentLogs: Flow<List<TaskLogEntity>> =
        dao.observeRecentLogs(500).map { it.reversed() }

    override fun logsForTask(taskId: String): Flow<List<TaskLogEntity>> =
        dao.observeLogsForTask(taskId)

    override suspend fun appendLog(
        taskId: String,
        scriptName: String,
        level: String,
        message: String,
        lineNumber: Int?,
        traceback: String?
    ) {
        val redactedMsg = SensitiveDataRedactor.redact(message)
        val redactedTrace = traceback?.let { SensitiveDataRedactor.redact(it) }
        dao.insert(
            TaskLogEntity(
                taskId = taskId,
                scriptName = scriptName,
                level = level,
                message = redactedMsg,
                lineNumber = lineNumber,
                traceback = redactedTrace,
                timestamp = System.currentTimeMillis()
            )
        )
        dao.trimOldLogs(2000)
    }

    override suspend fun clearAll() = dao.clearAll()

    override suspend fun clearForTask(taskId: String) = dao.clearForTask(taskId)

    override suspend fun exportLogsAsJson(): String {
        val logs = dao.getAllSync()
        return json.encodeToString(logs)
    }

    override suspend fun exportLogsAsText(): String {
        val logs = dao.getAllSync()
        return buildString {
            logs.forEach { log ->
                append("[${log.timestamp}] [${log.level}] [${log.taskId}] ${log.scriptName}")
                if (log.lineNumber != null) append(":${log.lineNumber}")
                append(" -> ${log.message}\n")
                if (!log.traceback.isNullOrBlank()) {
                    append(log.traceback).append("\n")
                }
            }
        }
    }
}

class RoomTaskRepository(private val dao: TaskDao) : TaskRepository {
    override val tasks: Flow<List<TaskEntity>> = dao.observeAllTasks()

    override suspend fun upsertTask(task: TaskEntity) = dao.upsert(task)

    override suspend fun getTask(id: String): TaskEntity? = dao.getById(id)

    override suspend fun deleteTask(id: String) = dao.deleteById(id)

    override suspend fun clearFinished() = dao.clearFinished()

    override suspend fun markInterruptedActiveTasksOnStartup(): List<TaskEntity> {
        val active = dao.getActiveTasksSync()
        val updated = active.map { task ->
            val wasRunning = task.status == "RUNNING" || task.status == "PAUSED"
            val next = if (wasRunning) {
                task.copy(
                    status = "FAILED",
                    finishedAt = System.currentTimeMillis(),
                    errorReason = "Process terminated by Android OS before completion. Ready for safe resume.",
                    wasInterruptedOnRestart = true
                )
            } else {
                task.copy(wasInterruptedOnRestart = true)
            }
            dao.upsert(next)
            next
        }
        return updated
    }
}

class RoomBrowserRepository(
    private val bookmarkDao: BookmarkDao,
    private val historyDao: HistoryDao
) : BrowserRepository {
    override val bookmarks: Flow<List<BookmarkEntity>> = bookmarkDao.observeBookmarks()
    override val history: Flow<List<HistoryEntity>> = historyDao.observeHistory()

    override suspend fun toggleBookmark(title: String, url: String) {
        if (url.isBlank() || url == "about:blank") return
        val existing = bookmarkDao.findByUrl(url)
        if (existing != null) {
            bookmarkDao.deleteByUrl(url)
        } else {
            bookmarkDao.insert(BookmarkEntity(title = title.ifBlank { url }, url = url))
        }
    }

    override suspend fun deleteBookmark(id: Long) = bookmarkDao.deleteById(id)

    override suspend fun recordHistory(title: String, url: String) {
        if (url.isBlank() || url == "about:blank") return
        historyDao.insert(HistoryEntity(title = title.ifBlank { url }, url = url))
    }

    override suspend fun clearHistory() = historyDao.clearAll()

    override suspend fun isBookmarked(url: String): Boolean = bookmarkDao.findByUrl(url) != null
}

class SecretRepository(
    private val secretDao: SecretDao,
    private val keystoreManager: KeystoreManager
) {
    val secretAliases: Flow<List<String>> = secretDao.observeAll().map { list ->
        list.map { it.alias }
    }

    suspend fun saveSecret(alias: String, plainValue: String) {
        val cleanAlias = alias.trim()
        require(cleanAlias.isNotEmpty()) { "Secret alias cannot be empty" }
        val payload = keystoreManager.encrypt(plainValue)
        secretDao.upsert(
            SecretEntity(
                alias = cleanAlias,
                encryptedBase64 = payload.cipherTextBase64,
                ivBase64 = payload.ivBase64
            )
        )
        SensitiveDataRedactor.registerSecretValue(plainValue)
    }

    suspend fun getSecret(alias: String): String? {
        val entity = secretDao.getByAlias(alias) ?: return null
        return runCatching {
            keystoreManager.decrypt(entity.encryptedBase64, entity.ivBase64).also {
                SensitiveDataRedactor.registerSecretValue(it)
            }
        }.getOrNull()
    }

    suspend fun deleteSecret(alias: String) {
        getSecret(alias)?.let { SensitiveDataRedactor.unregisterSecretValue(it) }
        secretDao.deleteByAlias(alias)
    }
}

@Serializable
data class ConfigExportBundle(
    val settings: ExportableSettings,
    val scripts: List<ScriptEntity>,
    val bookmarks: List<BookmarkEntity>
)

@Serializable
data class ExportableSettings(
    val maxConcurrency: Int,
    val commandTimeoutMs: Long,
    val httpsOnly: Boolean,
    val restoreTabsOnLaunch: Boolean,
    val autoSaveScripts: Boolean,
    val isolateCookiesPerTask: Boolean
)
