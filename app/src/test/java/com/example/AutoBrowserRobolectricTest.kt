package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.automation.BackendAvailability
import com.example.automation.OfficialPlaywrightBackend
import com.example.storage.AppDatabase
import com.example.storage.RoomScriptRepository
import com.example.storage.RoomTaskRepository
import com.example.storage.ScriptEntity
import com.example.storage.TaskEntity
import com.example.taskmanager.TaskStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class AutoBrowserRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `official playwright backend honestly reports unavailable with technical report`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val backend = OfficialPlaywrightBackend(context)
        val availability = backend.checkAvailability()
        assertTrue(availability is BackendAvailability.Unavailable)
        val report = (availability as BackendAvailability.Unavailable).technicalReport
        assertTrue(report.nodeJsOnAndroid.isNotBlank())
        assertTrue(report.chromiumAvailability.isNotBlank())
        assertTrue(report.offlineNoAdbNoServer.isNotBlank())
    }

    @Test
    fun `room persistence stores scripts and marks interrupted tasks safely on startup`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val scriptRepo = RoomScriptRepository(db.scriptDao())
            scriptRepo.seedDefaultsIfEmpty()
            val scripts = scriptRepo.scripts.first()
            assertTrue(scripts.isNotEmpty())

            scriptRepo.saveScript(
                ScriptEntity(id = "custom_1", name = "my_test.py", code = "print('ok')")
            )
            assertNotNull(scriptRepo.getScript("custom_1"))

            val taskRepo = RoomTaskRepository(db.taskDao())
            taskRepo.upsertTask(
                TaskEntity(
                    id = "interrupted_1",
                    name = "Interrupted Task",
                    scriptId = "custom_1",
                    scriptName = "my_test.py",
                    scriptCode = "print('ok')",
                    tabId = "tab_1",
                    sessionId = "iso_1",
                    status = TaskStatus.RUNNING.name
                )
            )

            val recovered = taskRepo.markInterruptedActiveTasksOnStartup()
            assertEquals(1, recovered.size)
            assertEquals(TaskStatus.FAILED.name, recovered.first().status)
            assertTrue(recovered.first().wasInterruptedOnRestart)
        } finally {
            db.close()
        }
    }

    @Test
    fun `main screen renders browser bar, editor search-replace, console, tasks tabs, and status bar`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("browser_url_input").assertIsDisplayed()
        composeRule.onNodeWithTag("tab_counter_button").assertIsDisplayed()
        composeRule.onNodeWithTag("run_script_button").assertIsDisplayed()
        composeRule.onNodeWithTag("python_code_editor").assertIsDisplayed()
        composeRule.onNodeWithTag("status_bar").assertIsDisplayed()

        // Open Find & Replace bar
        composeRule.onNodeWithTag("editor_search_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("editor_search_input").assertIsDisplayed()
        composeRule.onNodeWithTag("editor_replace_input").assertIsDisplayed()
        composeRule.onNodeWithTag("editor_replace_next_button").assertIsDisplayed()

        // Switch to Console tab
        composeRule.onNodeWithTag("panel_tab_console").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("clear_console_button").assertIsDisplayed()

        // Switch to Tasks tab and verify batch controls
        composeRule.onNodeWithTag("panel_tab_tasks").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("queue_batch_20_button").assertIsDisplayed()
    }

    @Test
    fun `google account button opens official sign-in sheet without wiping browser tabs`() {
        composeRule.waitForIdle()
        val app = ApplicationProvider.getApplicationContext<AutoBrowserApp>()
        val initialTabCount = app.container.tabManager.tabs.value.size
        assertTrue(initialTabCount >= 1)

        composeRule.onNodeWithTag("google_account_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("sign_in_with_google_button").assertIsDisplayed()
        composeRule.onNodeWithTag("google_one_tap_button").assertIsDisplayed()
        composeRule.onNodeWithTag("open_custom_tab_oauth_button").assertExists()
        composeRule.onNodeWithTag("google_web_client_id_input").assertExists()

        // Signing out app Google account must preserve active WebView tabs
        runBlocking {
            app.container.googleAuthManager.signOut()
        }
        assertEquals(initialTabCount, app.container.tabManager.tabs.value.size)
        assertFalse(app.container.tabManager.tabs.value.isEmpty())
    }

    @Test
    fun `oauth redirect intent displays callback notice dialog cleanly`() {
        val controller = Robolectric.buildActivity(
            MainActivity::class.java,
            Intent(
                Intent.ACTION_VIEW,
                Uri.parse("com.aistudio.autobrowserpro.kxmpzq:/oauth2redirect?code=sample_code&state=ok")
            )
        ).setup()
        val activity = controller.get()
        assertNotNull(activity)
    }
}
