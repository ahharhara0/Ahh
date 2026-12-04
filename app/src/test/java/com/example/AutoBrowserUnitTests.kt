package com.example

import com.example.automation.JsDomScripts
import com.example.browser.WebViewTabController
import com.example.editor.PythonEditorTools
import com.example.security.BridgeSecurityGuard
import com.example.sessions.InAppBrowserProfile
import com.example.sessions.InAppProfileManager
import com.example.security.ScriptPermissions
import com.example.security.SensitiveDataRedactor
import com.example.security.UrlSecurityPolicy
import com.example.taskmanager.AutomationTask
import com.example.taskmanager.DuplicateTaskException
import com.example.taskmanager.TaskPriority
import com.example.taskmanager.TaskQueue
import com.example.taskmanager.TaskStatus
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoBrowserUnitTests {

    @Test
    fun `url security policy upgrades bare domains to https and blocks dangerous schemes`() {
        val bare = UrlSecurityPolicy.evaluateNavigation("example.com", httpsOnly = true)
        assertTrue(bare is UrlSecurityPolicy.UrlDecision.Allowed)
        assertEquals("https://example.com", (bare as UrlSecurityPolicy.UrlDecision.Allowed).normalizedUrl)

        val search = UrlSecurityPolicy.evaluateNavigation("python playwright", httpsOnly = true)
        assertTrue(search is UrlSecurityPolicy.UrlDecision.Allowed)
        assertTrue((search as UrlSecurityPolicy.UrlDecision.Allowed).normalizedUrl.startsWith("https://duckduckgo.com/?q="))

        val blockedJs = UrlSecurityPolicy.evaluateNavigation("javascript:alert(1)", httpsOnly = true)
        assertTrue(blockedJs is UrlSecurityPolicy.UrlDecision.Blocked)

        val blockedFile = UrlSecurityPolicy.evaluateNavigation("file:///etc/passwd", httpsOnly = true)
        assertTrue(blockedFile is UrlSecurityPolicy.UrlDecision.Blocked)

        val blockedContent = UrlSecurityPolicy.evaluateNavigation("content://settings/secure", httpsOnly = true)
        assertTrue(blockedContent is UrlSecurityPolicy.UrlDecision.Blocked)

        val httpUpgraded = UrlSecurityPolicy.evaluateNavigation("http://example.com", httpsOnly = true)
        assertTrue(httpUpgraded is UrlSecurityPolicy.UrlDecision.Allowed)
        assertEquals("https://example.com", (httpUpgraded as UrlSecurityPolicy.UrlDecision.Allowed).normalizedUrl)
        assertTrue(UrlSecurityPolicy.isScriptPermissionRequired("goto", "http://example.com"))

        val httpAllowed = UrlSecurityPolicy.evaluateNavigation("http://example.com", httpsOnly = false)
        assertTrue(httpAllowed is UrlSecurityPolicy.UrlDecision.Allowed)
    }

    @Test
    fun `bridge security guard enforces capability permissions, domain allowlists, and restricted tokens`() {
        val deniedPerms = ScriptPermissions(allowEvaluateJs = false)
        assertTrue(BridgeSecurityGuard.validateEvaluateScript("document.title", deniedPerms).isFailure)

        val grantedPerms = ScriptPermissions(
            allowEvaluateJs = true,
            allowedDomains = setOf("example.com", "sub.trusted.org")
        )
        assertTrue(BridgeSecurityGuard.validateEvaluateScript("document.title", grantedPerms).isSuccess)
        assertTrue(BridgeSecurityGuard.validateEvaluateScript("file:///data/user/0", grantedPerms).isFailure)
        assertTrue(BridgeSecurityGuard.validateEvaluateScript("java.lang.Runtime.getRuntime()", grantedPerms).isFailure)
        assertTrue(BridgeSecurityGuard.validateEvaluateScript("a".repeat(70_000), grantedPerms).isFailure)

        assertTrue(BridgeSecurityGuard.isDomainAllowed("https://example.com/path", grantedPerms).isSuccess)
        assertTrue(BridgeSecurityGuard.isDomainAllowed("https://app.example.com", grantedPerms).isSuccess)
        assertTrue(BridgeSecurityGuard.isDomainAllowed("https://evil.com", grantedPerms).isFailure)
    }

    @Test
    fun `sensitive data redactor masks tokens passwords cookies and vault secrets`() {
        SensitiveDataRedactor.registerSecretValue("MyUltraSecret99")
        val input = "Authorization: Bearer abc123xyz\nCookie: session=xyz\npassword=hello\nval=MyUltraSecret99"
        val redacted = SensitiveDataRedactor.redact(input)
        assertFalse(redacted.contains("abc123xyz"))
        assertFalse(redacted.contains("session=xyz"))
        assertFalse(redacted.contains("hello"))
        assertFalse(redacted.contains("MyUltraSecret99"))
        assertTrue(redacted.contains("[REDACTED]"))
        assertTrue(redacted.contains("[REDACTED_SECRET]"))
        SensitiveDataRedactor.unregisterSecretValue("MyUltraSecret99")
    }

    @Test
    fun `python editor tools format code, search matches, and replace first or all`() {
        val raw = "def f():\n\tprint('hi')   \n\n\n\n\treturn 1"
        val formatted = PythonEditorTools.formatPythonCode(raw)
        assertFalse(formatted.contains("\t"))
        assertTrue(formatted.contains("    print('hi')"))

        val src = "page.goto('a'); page.title()"
        val matches = PythonEditorTools.findMatchIndices(src, "page")
        assertEquals(listOf(0, 16), matches)

        val repOne = PythonEditorTools.replaceFirst(src, "page", "p", startFrom = 5)
        assertEquals("page.goto('a'); p.title()", repOne)

        val repAll = PythonEditorTools.replaceAll(src, "page", "p")
        assertEquals("p.goto('a'); p.title()", repAll)
    }

    @Test
    fun `task queue enforces 20 task cap, duplicate protection, and priority order`() = runTest {
        val queue = TaskQueue()

        val low = AutomationTask("t1", "Low", "s1", "s1.py", "print(1)", "tab1", isolateSession = false, priority = TaskPriority.LOW, createdAt = 1L)
        val high = AutomationTask("t2", "High", "s2", "s2.py", "print(2)", "tab2", isolateSession = false, priority = TaskPriority.HIGH, createdAt = 2L)
        assertTrue(queue.enqueue(low, allowDuplicate = false).isSuccess)
        assertTrue(queue.enqueue(high, allowDuplicate = false).isSuccess)

        // Duplicate rejection across active fingerprints
        val dup = AutomationTask("t3", "Dup", "s1", "s1.py", "print(1)", "tab1", isolateSession = false)
        val dupResult = queue.enqueue(dup, allowDuplicate = false)
        assertTrue(dupResult.exceptionOrNull() is DuplicateTaskException)

        // High priority polled first when tabs are unlocked
        assertEquals("t2", queue.pollNextEligible { false }?.id)
        assertEquals("t1", queue.pollNextEligible { false }?.id)
    }

    @Test
    fun `task queue remains atomic when 30 coroutines race to enqueue against 20-task hard cap`() = runTest {
        val queue = TaskQueue()
        val jobs = (1..30).map { idx ->
            async {
                queue.enqueue(
                    task = AutomationTask(
                        id = "race_$idx",
                        name = "Race $idx",
                        scriptId = "s_$idx",
                        scriptName = "s_$idx.py",
                        scriptCode = "print($idx)",
                        targetTabId = null,
                        isolateSession = true
                    ),
                    allowDuplicate = true
                )
            }
        }
        val results = jobs.awaitAll()
        assertEquals(20, results.count { it.isSuccess })
        assertEquals(10, results.count { it.isFailure })
    }

    @Test
    fun `enqueueBatchAtomic is all-or-nothing and never partially inserts overflowing batches`() = runTest {
        val queue = TaskQueue()
        val initial15 = (1..15).map { idx ->
            AutomationTask("init_$idx", "Init $idx", "s_$idx", "s.py", "print(1)", null, isolateSession = true)
        }
        assertTrue(queue.enqueueBatchAtomic(initial15, allowDuplicates = true).isSuccess)

        // Attempting to add 10 more would exceed MAX_TASKS (20) -> entire batch must be rejected
        val overflow10 = (16..25).map { idx ->
            AutomationTask("over_$idx", "Over $idx", "s_$idx", "s.py", "print(1)", null, isolateSession = true)
        }
        assertTrue(queue.enqueueBatchAtomic(overflow10, allowDuplicates = true).isFailure)

        // Verify 5 slots remain free (zero partial inserts occurred)
        val remaining5 = (16..20).map { idx ->
            AutomationTask("ok_$idx", "Ok $idx", "s_$idx", "s.py", "print(1)", null, isolateSession = true)
        }
        assertTrue(queue.enqueueBatchAtomic(remaining5, allowDuplicates = true).isSuccess)
    }

    @Test
    fun `pollNextEligible skips shared tasks targeting locked tabs while scheduling unlocked or isolated tasks`() = runTest {
        val queue = TaskQueue()
        val sharedLocked = AutomationTask("t_locked", "Shared Locked", "s1", "s1.py", "print(1)", "tab_A", isolateSession = false, priority = TaskPriority.HIGH, createdAt = 1L)
        val sharedFree = AutomationTask("t_free", "Shared Free", "s2", "s2.py", "print(2)", "tab_B", isolateSession = false, priority = TaskPriority.NORMAL, createdAt = 2L)
        val isolated = AutomationTask("t_iso", "Isolated", "s3", "s3.py", "print(3)", "tab_A", isolateSession = true, priority = TaskPriority.LOW, createdAt = 3L)

        queue.enqueue(sharedLocked, allowDuplicate = false)
        queue.enqueue(sharedFree, allowDuplicate = false)
        queue.enqueue(isolated, allowDuplicate = false)

        val lockedTabs = setOf("tab_A")
        // First poll skips high-priority sharedLocked because tab_A is busy, and returns sharedFree
        val first = queue.pollNextEligible { it in lockedTabs }
        assertEquals("t_free", first?.id)

        // Second poll still skips sharedLocked, returns isolated (gets its own tab/profile)
        val second = queue.pollNextEligible { it in lockedTabs }
        assertEquals("t_iso", second?.id)

        // Still queued until tab_A unlocks
        assertEquals(null, queue.pollNextEligible { it in lockedTabs })
        assertEquals("t_locked", queue.pollNextEligible { false }?.id)
    }

    @Test
    fun `js dom scripts properly escape selector quotes and support semantic locators tap selectOption and setChecked`() {
        val fillScript = JsDomScripts.fill("input[name='q']", 0, "hello \"world\"")
        assertTrue(fillScript.contains("__abResolveAll"))
        assertTrue(fillScript.contains("dispatchEvent"))
        assertTrue(fillScript.contains("JSON.stringify"))

        val centerScript = JsDomScripts.elementCenter("__ab_text__:{\"text\":\"Sign In\",\"exact\":false}", 0)
        assertTrue(centerScript.contains("__ab_text__:"))
        assertTrue(centerScript.contains("getBoundingClientRect"))

        val selectScript = JsDomScripts.selectOption("select#country", 0, "SA")
        assertTrue(selectScript.contains("el.options.length"))
        assertTrue(selectScript.contains("change"))

        val checkScript = JsDomScripts.setChecked("input[type='checkbox']", 0, true)
        assertTrue(checkScript.contains("checked"))

        val linksScript = JsDomScripts.extractLinks()
        assertTrue(linksScript.contains("a[href]"))
    }

    @Test
    fun `persistent in-app profiles are preserved while only ephemeral private and isolated profiles are marked disposable`() {
        assertTrue(WebViewTabController.isEphemeralProfileName("priv_tab_1234"))
        assertTrue(WebViewTabController.isEphemeralProfileName("iso_task_5678"))
        assertFalse(WebViewTabController.isEphemeralProfileName("Default"))
        assertFalse(WebViewTabController.isEphemeralProfileName("inapp_prof_abcd"))

        val builtIn = InAppBrowserProfile(
            id = InAppProfileManager.DEFAULT_PROFILE_ID,
            displayName = "Default",
            webViewProfileName = "Default",
            isBuiltIn = true
        )
        assertTrue(builtIn.isBuiltIn)
        assertEquals("default", builtIn.id)
    }

    @Test
    fun `new full-browser js dom scripts generate pressKey hover clear extractTables forms and inspector`() {
        val pressJs = JsDomScripts.pressKey("input[name='q']", 0, "Enter")
        assertTrue(pressJs.contains("KeyboardEvent"))
        assertTrue(pressJs.contains("requestSubmit"))

        val hoverJs = JsDomScripts.hover(".menu-item", 0)
        assertTrue(hoverJs.contains("mouseover"))
        assertTrue(hoverJs.contains("mouseenter"))

        val clearJs = JsDomScripts.clearInput("#email", 0)
        assertTrue(clearJs.contains("dispatchEvent"))

        val tablesJs = JsDomScripts.extractTables()
        assertTrue(tablesJs.contains("querySelectorAll('table')"))

        val formsJs = JsDomScripts.extractForms()
        assertTrue(formsJs.contains("ftype === 'password'"))

        val inspectJs = JsDomScripts.inspectInteractiveElements()
        assertTrue(inspectJs.contains("aria-label"))

        val lsGet = JsDomScripts.getLocalStorage()
        assertTrue(lsGet.contains("window.localStorage"))
    }

    @Test
    fun `page-to-python script generator converts inspected dom json into runnable python script`() {
        val mockEvalResult = """
            "{\"ok\":true,\"value\":{\"url\":\"https://shop.example.com/login\",\"title\":\"Shop Login\",\"elements\":[{\"tag\":\"input\",\"type\":\"email\",\"selector\":\"#user_email\",\"text\":\"\",\"placeholder\":\"Email\",\"ariaLabel\":\"\"},{\"tag\":\"input\",\"type\":\"password\",\"selector\":\"#user_pass\",\"text\":\"\",\"placeholder\":\"Password\",\"ariaLabel\":\"\"},{\"tag\":\"button\",\"type\":\"submit\",\"selector\":\"#login_btn\",\"text\":\"Sign In\",\"placeholder\":\"\",\"ariaLabel\":\"\"}]}}"
        """.trimIndent()
        val generated = PythonEditorTools.generateAutomationScriptFromInspection(mockEvalResult)
        assertTrue(generated.contains("active = browser.active_page()"))
        assertTrue(generated.contains("#user_email"))
        assertTrue(generated.contains("secrets.get(\"MY_PASSWORD\")"))
        assertTrue(generated.contains("#login_btn"))
        assertTrue(generated.contains("https://shop.example.com/login"))
    }

    @Test
    fun `js dom scripts support has-text, visible, frame_locator, chained locators, inputValue, boundingBox, and arrow evalUserScript`() {
        val hasTextFill = JsDomScripts.click("button:has-text(\"Configure\"):visible", 0)
        assertTrue(hasTextFill.contains("__abStripPseudo"))
        assertTrue(hasTextFill.contains("__abIsElVisible"))

        val frameSelector = "__ab_frame__:{\"frames\":[\"iframe[title=\\\"Preview\\\"]\"],\"target\":\"__ab_chain__:[\\\"__ab_role__:{\\\\\"role\\\\\":\\\\\"group\\\\\",\\\\\"name\\\\\":\\\\\"Performance Profile\\\\\",\\\\\"exact\\\\\":false}\\\",\\\"__ab_role__:{\\\\\"role\\\\\":\\\\\"button\\\\\",\\\\\"name\\\\\":\\\\\"Ultra\\\\\",\\\\\"exact\\\\\":true}\\\"]\"}"
        val frameClick = JsDomScripts.click(frameSelector, 0)
        assertTrue(frameClick.contains("__ab_frame__:"))
        assertTrue(frameClick.contains("contentDocument"))
        assertTrue(frameClick.contains("__ab_chain__:"))

        val inputValJs = JsDomScripts.inputValue("#target-address-input", 0)
        assertTrue(inputValJs.contains("el.value"))

        val boxJs = JsDomScripts.boundingBox("button.launch-button", 0)
        assertTrue(boxJs.contains("getBoundingClientRect"))

        val scrollJs = JsDomScripts.scrollIntoView("button.launch-button", 0)
        assertTrue(scrollJs.contains("scrollIntoView"))

        val evalArrowJs = JsDomScripts.evalUserScript("() => window.location.href")
        assertTrue(evalArrowJs.contains("typeof __res === 'function'"))

        val evalOnElJs = JsDomScripts.evalOnElement("#submit", 0, "el => el.scrollIntoView()", "null")
        assertTrue(evalOnElJs.contains("__fn(el, null)"))
    }

    @Test
    fun `cross-origin frame agent script and react-touch dom helpers include required bridges`() {
        val frameInspectJs = JsDomScripts.inspectFrameTarget("iframe[title=\"Preview\"]")
        assertTrue(frameInspectJs.contains("sameOrigin"))
        assertTrue(frameInspectJs.contains("window.innerWidth"))

        val agentJs = JsDomScripts.frameAgentScript()
        assertTrue(agentJs.contains("__abFrameBus"))
        assertTrue(agentJs.contains("ab_hello"))
        assertTrue(agentJs.contains("ab_reply"))
        assertTrue(agentJs.contains("_valueTracker"))
        assertTrue(agentJs.contains("aria-checked"))
        assertTrue(agentJs.contains("PointerEvent"))

        val fillJs = JsDomScripts.fill("#target-address-input", 0, "1PWo3")
        assertTrue(fillJs.contains("_valueTracker"))

        val centerJs = JsDomScripts.elementCenter("button.launch-button", 0)
        assertTrue(centerJs.contains("vw:"))
        assertTrue(centerJs.contains("vh:"))

        val moveJs = JsDomScripts.mouseMove(120.0, 240.0)
        assertTrue(moveJs.contains("PointerEvent"))

        val checkJs = JsDomScripts.setChecked("#authorization-checkbox", 0, true)
        assertTrue(checkJs.contains("aria-checked"))
    }
}
