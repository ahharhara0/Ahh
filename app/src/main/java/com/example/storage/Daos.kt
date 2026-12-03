package com.example.storage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ScriptDao {
    @Query("SELECT * FROM scripts ORDER BY isTemplate ASC, folder ASC, updatedAt DESC")
    fun observeAllScripts(): Flow<List<ScriptEntity>>

    @Query("SELECT * FROM scripts WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ScriptEntity?

    @Query("SELECT COUNT(*) FROM scripts")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(script: ScriptEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(scripts: List<ScriptEntity>)

    @Query("DELETE FROM scripts WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks ORDER BY createdAt DESC")
    fun observeAllTasks(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks WHERE status IN ('RUNNING', 'PAUSED', 'QUEUED')")
    suspend fun getActiveTasksSync(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): TaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(task: TaskEntity)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM tasks WHERE status IN ('COMPLETED', 'FAILED', 'CANCELLED')")
    suspend fun clearFinished()
}

@Dao
interface TaskLogDao {
    @Query("SELECT * FROM task_logs ORDER BY timestamp DESC, id DESC LIMIT :limit")
    fun observeRecentLogs(limit: Int = 500): Flow<List<TaskLogEntity>>

    @Query("SELECT * FROM task_logs WHERE taskId = :taskId ORDER BY timestamp ASC, id ASC")
    fun observeLogsForTask(taskId: String): Flow<List<TaskLogEntity>>

    @Query("SELECT * FROM task_logs ORDER BY timestamp ASC, id ASC")
    suspend fun getAllSync(): List<TaskLogEntity>

    @Insert
    suspend fun insert(log: TaskLogEntity)

    @Query("DELETE FROM task_logs WHERE id NOT IN (SELECT id FROM task_logs ORDER BY timestamp DESC, id DESC LIMIT :maxRows)")
    suspend fun trimOldLogs(maxRows: Int = 2000)

    @Query("DELETE FROM task_logs")
    suspend fun clearAll()

    @Query("DELETE FROM task_logs WHERE taskId = :taskId")
    suspend fun clearForTask(taskId: String)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC")
    fun observeBookmarks(): Flow<List<BookmarkEntity>>

    @Query("SELECT * FROM bookmarks WHERE url = :url LIMIT 1")
    suspend fun findByUrl(url: String): BookmarkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM bookmarks WHERE url = :url")
    suspend fun deleteByUrl(url: String)
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY visitedAt DESC LIMIT 200")
    fun observeHistory(): Flow<List<HistoryEntity>>

    @Insert
    suspend fun insert(entry: HistoryEntity)

    @Query("DELETE FROM history")
    suspend fun clearAll()
}

@Dao
interface RunConfigDao {
    @Query("SELECT * FROM run_configs WHERE id = 'default' LIMIT 1")
    fun observeDefaultConfig(): Flow<RunConfigEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(config: RunConfigEntity)
}

@Dao
interface SecretDao {
    @Query("SELECT * FROM secrets ORDER BY alias ASC")
    fun observeAll(): Flow<List<SecretEntity>>

    @Query("SELECT * FROM secrets WHERE alias = :alias LIMIT 1")
    suspend fun getByAlias(alias: String): SecretEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(secret: SecretEntity)

    @Query("DELETE FROM secrets WHERE alias = :alias")
    suspend fun deleteByAlias(alias: String)
}
