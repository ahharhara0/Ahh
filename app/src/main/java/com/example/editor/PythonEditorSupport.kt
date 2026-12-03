package com.example.editor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

/**
 * Syntax highlighter for Python + AutoBrowser Playwright-style symbols.
 */
class PythonSyntaxVisualTransformation(
    private val isDark: Boolean
) : VisualTransformation {

    private val keywordColor = if (isDark) Color(0xFFFF7B72) else Color(0xFFCF222E)
    private val builtinColor = if (isDark) Color(0xFF79C0FF) else Color(0xFF0550AE)
    private val apiSymbolColor = if (isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)
    private val stringColor = if (isDark) Color(0xFFA5D6FF) else Color(0xFF0A3069)
    private val commentColor = if (isDark) Color(0xFF8B949E) else Color(0xFF6E7781)
    private val numberColor = if (isDark) Color(0xFFD2A8FF) else Color(0xFF8250DF)

    private val tokenRegex = Regex(
        pattern = "(#[^\\n]*)|(\"\"\"[\\s\\S]*?\"\"\"|'''[\\s\\S]*?'''|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*')|\\b(def|class|return|if|elif|else|for|while|break|continue|pass|import|from|as|with|try|except|finally|raise|in|is|not|and|or|True|False|None|lambda|yield|async|await)\\b|\\b(page|browser|locator|sync_playwright|secrets|chromium|webview|AutomationError|ElementNotFoundError|TimeoutError)\\b|\\b(print|len|range|enumerate|str|int|float|list|dict|set|bool|open|type|isinstance)\\b|\\b(\\d+(?:\\.\\d+)?)\\b"
    )

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val builder = AnnotatedString.Builder(raw)
        tokenRegex.findAll(raw).forEach { match ->
            val style = when {
                match.groups[1] != null -> SpanStyle(color = commentColor)
                match.groups[2] != null -> SpanStyle(color = stringColor)
                match.groups[3] != null -> SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold)
                match.groups[4] != null -> SpanStyle(color = apiSymbolColor, fontWeight = FontWeight.Medium)
                match.groups[5] != null -> SpanStyle(color = builtinColor)
                match.groups[6] != null -> SpanStyle(color = numberColor)
                else -> null
            }
            if (style != null) {
                builder.addStyle(style, match.range.first, match.range.last + 1)
            }
        }
        return TransformedText(builder.toAnnotatedString(), OffsetMapping.Identity)
    }
}

object PythonEditorTools {
    data class CompletionSnippet(
        val label: String,
        val insertText: String,
        val description: String
    )

    val completions: List<CompletionSnippet> = listOf(
        CompletionSnippet("page.goto", "page.goto(\"https://\")", "Navigate to URL and wait for load"),
        CompletionSnippet("page.title", "page.title()", "Return current page title"),
        CompletionSnippet("page.url", "page.url()", "Return current page URL"),
        CompletionSnippet("page.locator", "page.locator(\"selector\")", "Create CSS element locator"),
        CompletionSnippet("get_by_text", "page.get_by_text(\"text\")", "Find element by visible text"),
        CompletionSnippet("get_by_role", "page.get_by_role(\"button\", name=\"Submit\")", "Find element by ARIA/HTML role"),
        CompletionSnippet("get_by_label", "page.get_by_label(\"Email\")", "Find input by associated label"),
        CompletionSnippet(".click()", ".click()", "DOM click on matched element"),
        CompletionSnippet(".tap()", ".tap()", "Real Android MotionEvent touch (isTrusted=true)"),
        CompletionSnippet(".fill()", ".fill(\"text\")", "Fill input value and trigger events"),
        CompletionSnippet(".select_option()", ".select_option(\"value\")", "Select <select> dropdown option"),
        CompletionSnippet(".check()", ".check()", "Check checkbox or radio button"),
        CompletionSnippet(".text_content()", ".text_content()", "Extract raw textContent"),
        CompletionSnippet(".all_text_contents()", ".all_text_contents()", "List textContent of all matches"),
        CompletionSnippet("wait_for_selector", "page.wait_for_selector(\"selector\")", "Wait until selector becomes visible"),
        CompletionSnippet("wait_for_timeout", "page.wait_for_timeout(1000)", "Sleep safely with cancellation support"),
        CompletionSnippet("extract_links", "page.extract_links()", "Extract page hyperlinks"),
        CompletionSnippet("screenshot", "page.screenshot()", "Capture WebView PNG screenshot"),
        CompletionSnippet("secrets.get", "secrets.get(\"ALIAS\")", "Read encrypted secret from Keystore vault")
    )

    fun formatPythonCode(source: String): String {
        val lines = source.replace("\r\n", "\n").replace("\t", "    ").split("\n")
        val cleaned = mutableListOf<String>()
        var blankRun = 0
        for (line in lines) {
            val trimmedEnd = line.trimEnd()
            if (trimmedEnd.isEmpty()) {
                blankRun++
                if (blankRun <= 2) cleaned.add("")
            } else {
                blankRun = 0
                cleaned.add(trimmedEnd)
            }
        }
        return cleaned.joinToString("\n").trimEnd() + "\n"
    }

    fun findMatchIndices(source: String, query: String): List<Int> {
        if (query.isBlank()) return emptyList()
        val matches = mutableListOf<Int>()
        var index = source.indexOf(query, ignoreCase = true)
        while (index >= 0) {
            matches.add(index)
            index = source.indexOf(query, startIndex = index + query.length, ignoreCase = true)
        }
        return matches
    }

    fun replaceFirst(source: String, query: String, replacement: String, startFrom: Int = 0): String {
        if (query.isEmpty()) return source
        val idx = source.indexOf(query, startIndex = startFrom.coerceIn(0, source.length), ignoreCase = true)
            .takeIf { it >= 0 }
            ?: source.indexOf(query, ignoreCase = true)
        if (idx < 0) return source
        return source.substring(0, idx) + replacement + source.substring(idx + query.length)
    }

    fun replaceAll(source: String, query: String, replacement: String): String {
        if (query.isEmpty()) return source
        return source.replace(query, replacement, ignoreCase = true)
    }
}

data class ApiDocEntry(
    val category: String,
    val signature: String,
    val summary: String,
    val example: String
)

data class ExampleScriptEntry(
    val title: String,
    val description: String,
    val code: String
)

object ApiDocumentationCatalog {
    val apiDocs = listOf(
        ApiDocEntry("Page", "page.goto(url, timeout=None)", "Opens HTTPS URL in target WebView tab and waits for page load.", "page.goto(\"https://example.com\")"),
        ApiDocEntry("Page", "page.title() / page.url() / page.content()", "Returns current page title, URL, or full outerHTML.", "print(page.title(), page.url())"),
        ApiDocEntry("Page", "page.get_by_text(text, exact=False)", "Semantic text locator returning a standard Locator.", "page.get_by_text(\"More information\").click()"),
        ApiDocEntry("Page", "page.get_by_role(role, name=None)", "Finds controls by HTML/ARIA role (button, link, textbox, checkbox).", "page.get_by_role(\"button\", name=\"Search\").click()"),
        ApiDocEntry("Page", "page.get_by_label(text, exact=False)", "Finds form inputs via <label>, aria-label, or placeholder.", "page.get_by_label(\"Email\").fill(\"user@example.com\")"),
        ApiDocEntry("Page", "page.wait_for_selector(selector, state='visible', timeout=None)", "Polls DOM until element appears or hides.", "page.wait_for_selector(\".result\")"),
        ApiDocEntry("Page", "page.evaluate(js_expr)", "Evaluates capability-approved JavaScript inside the page.", "h = page.evaluate(\"document.body.scrollHeight\")"),
        ApiDocEntry("Page", "page.screenshot(path=None)", "Saves a PNG snapshot to private app storage and returns path.", "path = page.screenshot()"),
        ApiDocEntry("Locator", "locator.click() vs locator.tap()", "click() triggers DOM click; tap() dispatches real Android MotionEvent touch (isTrusted=true).", "page.locator(\"button\").tap()"),
        ApiDocEntry("Locator", "locator.fill(value) / select_option(value) / check() / uncheck()", "Controls text fields, dropdowns, checkboxes, and radio inputs.", "page.locator(\"select#country\").select_option(\"SA\")"),
        ApiDocEntry("Locator", "locator.text_content() / all_text_contents()", "Reads single or list text values from matched elements.", "items = page.locator(\".item\").all_text_contents()"),
        ApiDocEntry("Security", "secrets.get(alias)", "Prompts/checks capability permission and reads hardware-encrypted secret.", "pwd = secrets.get(\"MY_PASSWORD\")"),
        ApiDocEntry("Limitations", "WebView DOM Constraints", "Cross-origin iframes and closed Shadow DOM block JS inspection; native file upload dialogs and OS alerts are sandboxed; DOM click() produces isTrusted=false (use tap() for visible MotionEvent input).", "# Use locator.tap() when isTrusted=true is required")
    )

    val examples = listOf(
        ExampleScriptEntry(
            title = "1. Extract Page Heading & Links",
            description = "Navigates to example.com, prints title, h1 text, and all extracted links.",
            code = """
                page.goto("https://example.com")
                print("Title:", page.title())
                print("Heading:", page.locator("h1").text_content())
                for link in page.extract_links():
                    print(link["text"], "->", link["href"])
            """.trimIndent()
        ),
        ExampleScriptEntry(
            title = "2. Semantic Locators & Search Form",
            description = "Uses get_by_role / CSS fill, clicks submit, waits, and prints resulting URL.",
            code = """
                page.goto("https://duckduckgo.com")
                page.wait_for_selector("input[name='q']")
                page.locator("input[name='q']").fill("Android WebView automation")
                page.locator("button[type='submit']").click()
                page.wait_for_timeout(1500)
                print("Navigated to:", page.url())
            """.trimIndent()
        ),
        ExampleScriptEntry(
            title = "3. Multi-Element Scraping & Screenshot",
            description = "Counts elements, iterates nth() locators, scrolls, and saves a screenshot.",
            code = """
                page.goto("https://news.ycombinator.com")
                page.wait_for_selector(".titleline > a")
                total = page.locator(".titleline > a").count()
                print("Total stories:", total)
                for i in range(min(3, total)):
                    title = page.locator(".titleline > a").nth(i).text_content()
                    print(f"[{i+1}] {title}")
                page.scroll_by(0, 600)
                shot = page.screenshot()
                print("Saved screenshot:", shot)
            """.trimIndent()
        )
    )
}
