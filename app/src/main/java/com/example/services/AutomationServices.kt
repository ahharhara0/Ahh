package com.example.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.AutoBrowserApp
import com.example.MainActivity
import com.example.R
import com.example.taskmanager.TaskPriority
import java.util.concurrent.TimeUnit

object TaskNotificationHelper {
    const val CHANNEL_ID = "autobrowser_tasks"
    const val NOTIFICATION_ID = 1001
    const val ACTION_STOP_ALL = "com.example.ACTION_STOP_ALL_TASKS"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Automation Tasks",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Displays running and queued Python automation tasks"
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    fun buildNotification(context: Context, runningCount: Int, queuedCount: Int): Notification {
        ensureChannel(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(context, AutomationForegroundService::class.java).apply {
            action = ACTION_STOP_ALL
        }
        val stopPending = PendingIntent.getService(
            context,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = "Running: $runningCount • Queued: $queuedCount"
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("AutoBrowser Pro Automation")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "Stop All", stopPending)
            .build()
    }
}

/**
 * Android 14+ dataSync ForegroundService keeping active Python automation tasks alive
 * with live status notification and an immediate Stop All action.
 */
class AutomationForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == TaskNotificationHelper.ACTION_STOP_ALL) {
            val app = application as? AutoBrowserApp
            app?.container?.taskManager?.emergencyStopAll()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val running = intent?.getIntExtra(EXTRA_RUNNING, 0) ?: 0
        val queued = intent?.getIntExtra(EXTRA_QUEUED, 0) ?: 0
        val notification = TaskNotificationHelper.buildNotification(this, running, queued)
        startForeground(TaskNotificationHelper.NOTIFICATION_ID, notification)

        if (running == 0 && queued == 0) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        private const val EXTRA_RUNNING = "extra_running"
        private const val EXTRA_QUEUED = "extra_queued"

        fun syncServiceState(context: Context, running: Int, queued: Int) {
            runCatching {
                if (running > 0) {
                    val intent = Intent(context, AutomationForegroundService::class.java).apply {
                        putExtra(EXTRA_RUNNING, running)
                        putExtra(EXTRA_QUEUED, queued)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(intent)
                    } else {
                        context.startService(intent)
                    }
                } else {
                    context.stopService(Intent(context, AutomationForegroundService::class.java))
                }
            }
        }
    }
}

/**
 * WorkManager worker for scheduled deferred automation runs.
 */
class ScheduledTaskWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val scriptId = inputData.getString(KEY_SCRIPT_ID) ?: return Result.failure()
        val app = applicationContext as? AutoBrowserApp ?: return Result.failure()
        val script = app.container.scriptRepository.getScript(scriptId) ?: return Result.failure()

        val enqueued = app.container.taskManager.enqueueTask(
            name = "Scheduled: ${script.name}",
            scriptId = script.id,
            scriptName = script.name,
            scriptCode = script.code,
            targetTabId = null,
            isolateSession = true,
            priority = TaskPriority.NORMAL,
            allowDuplicate = true
        )
        return if (enqueued.isSuccess) Result.success() else Result.retry()
    }

    companion object {
        const val KEY_SCRIPT_ID = "script_id"

        fun scheduleScriptRun(context: Context, scriptId: String, delayMinutes: Long) {
            val data = Data.Builder()
                .putString(KEY_SCRIPT_ID, scriptId)
                .build()
            val req = OneTimeWorkRequestBuilder<ScheduledTaskWorker>()
                .setInitialDelay(delayMinutes.coerceAtLeast(1L), TimeUnit.MINUTES)
                .setInputData(data)
                .build()
            WorkManager.getInstance(context).enqueue(req)
        }
    }
}
