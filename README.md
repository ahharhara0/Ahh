# AutoBrowser Pro

**AutoBrowser Pro** is a standalone native Android application built with **Kotlin**, **Jetpack Compose (Material 3)**, **Android WebView + AndroidX WebKit**, and **Chaquopy (Python 3.11)**. It combines a multi-tab browser, an interactive Python editor/console, a Playwright-compatible local automation API, hardware-backed secrets storage, and a concurrent task scheduler inside a single APK—without requiring Termux, an external server, PC, or ADB during normal operation.

---

## 1. Architecture Overview

The codebase follows a clean layered MVVM + Repository architecture under `com.example`:

- **`browser/` (`BrowserEngine`, `TabManager`, `WebViewTabController`)**:
  - Manages up to `MAX_OPEN_TABS = 12` WebView tabs with automatic idle task-tab eviction.
  - Uses `androidx.webkit.ProfileStore` + `WebViewCompat.setProfile` (when `WebViewFeature.MULTI_PROFILE` is supported) for separate cookie/storage profiles on persistent in-app profiles, isolated tasks, and private tabs.
  - Supports full-browser flows natively in-app: `window.open()` `WebViewTransport` popup tabs sharing the active profile, in-app JavaScript `alert`/`confirm`/`prompt` dialogs, zero-permission SAF `<input type="file">` uploads, Find-in-Page match navigation, and automatic cookie flushing (`onPageStarted`, `onPageFinished`, `onStop`).
  - Handles `onRenderProcessGone` crash/LMK termination cleanly and exposes `dispatchRealTouch(cssX, cssY)` via `MotionEvent` for `isTrusted == true` interactions.
  - Cancels bound automation tasks automatically if a user closes an active tab.
- **`automation/` (`AutomationBackend`, `WebViewAutomationBackend`, `OfficialPlaywrightBackend`, `JsDomScripts`)**:
  - Cleanly separates `WebViewAutomationBackend` from `OfficialPlaywrightBackend`.
  - `JsDomScripts` provides JSON-escaped DOM queries, semantic locator resolution (`__ab_text__:`, `__ab_role__:`, `__ab_label__:`), form filling, `<select>` selection, checkbox toggling, keyboard `pressKey` + form submission, pointer `hover`, `clear`, `extractTables`, `extractForms`, `inspectInteractiveElements`, `localStorage`, and element center-point calculation for `tap()`.
- **`pythonruntime/` & `src/main/python/autobrowser/`**:
  - Executes user Python 3.11 scripts in-process via **Chaquopy** on managed background threads.
  - Provides `page`, `browser`, `secrets`, and `sync_playwright()` compatibility wrappers: `browser.active_page()`, `browser.new_page(url, active)`, `browser.switch_to()`, `bring_to_front()`, `goto`, `locator`, `get_by_text`, `get_by_role`, `get_by_label`, `click`, `tap`, `fill`, `clear`, `press`, `hover`, `select_option`, `check`, `uncheck`, `text_content`, `all_text_contents`, `wait_for_selector`, `wait_for_url`, `wait_for_load_state`, `evaluate`, `screenshot`, `extract_links`, `extract_images`, `extract_tables`, `extract_forms`, `inspect_elements`, `local_storage`, and `scroll_by`.
  - Supports live **Inspect Page -> Python** script generation from any currently open WebView tab, cooperative pause/cancel/timeout checks in `sys.settrace` and a proxied `time.sleep` (`_SafeTimeProxy`), per-task stdout/stderr routing capped at `800 lines / 128 KB`, and line-numbered traceback reporting.
- **`taskmanager/` (`TaskQueue`, `TaskExecutor`)**:
  - `Mutex`-synchronized atomic `TaskQueue` enforcing a hard cap of `MAX_TASKS = 20`, duplicate prevention, priority ordering, all-or-nothing `enqueueBatchAtomic`, and per-tab lock checks (`pollNextEligible`) so concurrent tasks never collide on the same WebView.
  - Dynamically throttles `effectiveConcurrency` based on available RAM, JVM heap pressure, and device Power Saver mode.
  - Uses `AutomationForegroundService` (`dataSync`) while tasks run and `WorkManager` (`ScheduledTaskWorker`) for deferred execution.
- **`security/` (`BridgeSecurityGuard`, `UrlSecurityPolicy`, `KeystoreVault`, `SensitiveDataRedactor`)**:
  - Enforces HTTPS-only defaults (with explicit user confirmation for `http://` and downloads) and blocks dangerous schemes (`javascript:`, `file://`, `content://`, `intent://`).
  - Capability-based script checks (`ScriptPermissions`: `EVALUATE_JS`, `ACCESS_SECRET`, `DOWNLOAD_FILE`, plus optional `allowedDomains`) with interactive runtime user approval dialogs.
  - Encrypts Vault secrets using **Android Keystore AES-256-GCM** and redacts registered secrets, Bearer tokens, cookies, and passwords from Console logs.
- **`storage/`**: Room (`AppDatabase` for scripts, tasks, logs, bookmarks, history) and Jetpack DataStore (`SettingsDataStore`).
- **`ui/`**: Adaptive Compose split/fullscreen workspace (`AutoBrowserMainScreen`), Find & Replace + syntax-highlighted editor + inline line-error banner (`EditorAndConsoleComponents`), live console & task manager (`TaskAndSheetComponents`), and Vault/Settings sheets (`SettingsAndDialogs`).

---

## 2. Known Platform Capabilities & Honest Limitations

AutoBrowser Pro explicitly documents and reports what Android WebView + Chaquopy can and cannot do locally:

1. **Official Playwright Engine (`OfficialPlaywrightBackend`)**:
   - **Unavailable locally on Android** without external servers/ADB: upstream Python `playwright` requires spawning a native Node.js driver binary and standalone Chromium headless binary, which cannot be packed inside a standard APK (size/ABI/SELinux constraints). `OfficialPlaywrightBackend` stays cleanly separated, reports `Unavailable`, and opens a detailed technical feasibility dialog.
2. **Multi-Profile Cookie Isolation**:
   - On Android WebView builds supporting `WebViewFeature.MULTI_PROFILE`, isolated tasks and private tabs receive distinct `ProfileStore` cookie & storage jars.
   - On older Android System WebView builds lacking `MULTI_PROFILE`, `CookieManager` is process-global; the app honestly displays `Iso:Legacy` in the status bar and Settings rather than claiming full cookie isolation.
3. **WebView DOM Constraints**:
   - Cross-origin `<iframe>`s and closed Shadow DOM trees block JavaScript DOM inspection due to browser Same-Origin Policy.
   - JavaScript `alert`/`confirm`/`prompt` and `<input type="file">` upload pickers work interactively in-app for user browsing, while automated scripts interact directly with WebView DOM controls via Python selectors.
   - `locator.click()` dispatches DOM events (`isTrusted == false`); use `locator.tap()` when visible `MotionEvent` touch input (`isTrusted == true`) is required.
4. **Cooperative Python Cancellation**:
   - User-code loops and `time.sleep()` stop within ~100 ms when paused/cancelled; however, a blocking C-extension syscall inside Python cannot be forcefully killed without tearing down the process.
5. **Chaquopy Native Packages**:
   - Pure-Python packages work locally; arbitrary desktop wheels requiring C/Rust compilation without Android Bionic support fail with an ABI diagnostic hint.

---

## 3. Toolchain & Dependencies

- **Android Gradle Plugin (AGP)**: `9.1.1`
- **Gradle**: `9.3.1`
- **Kotlin**: `2.4.21` (with KSP `2.3.14` and Compose Compiler)
- **Chaquopy**: `17.2.0` (embedded **Python `3.11`**, ABIs: `arm64-v8a`, `x86_64`)
- **Android SDK**: `compileSdk = 36`, `targetSdk = 36`, `minSdk = 24`, Java `11`
- **Key Libraries**: Jetpack Compose BOM `2024.09.00`, Material 3, AndroidX WebKit `1.18.0`, Room `2.7.0`, DataStore `1.1.7`, WorkManager `2.12.0`, Kotlinx Serialization `1.11.0`, Coroutines `1.10.2`.

---

## 4. Permissions & Background Execution (`AndroidManifest.xml`)

- `INTERNET` & `ACCESS_NETWORK_STATE`: In-app WebView browsing and connectivity detection.
- `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_DATA_SYNC`: Keeps `AutomationForegroundService` alive during long-running user-initiated automation jobs.
- `POST_NOTIFICATIONS`: Runtime-requested on Android 13+ (API 33+) to display foreground execution status and emergency-stop actions.

---

## 5. Building & Testing

### Build Debug APK
```bash
./gradlew :app:assembleDebug
```
*(In environments without wrapper, use `gradle :app:assembleDebug`.)*  
Output path: `app/build/outputs/apk/debug/app-debug.apk`

### Build Release APK
Set upload keystore environment variables (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`) or use Android Studio's **Build > Generate Signed Bundle / APK**, then run:
```bash
./gradlew :app:assembleRelease
```
Output path: `app/build/outputs/apk/release/app-release.apk`

### Run Unit & Python Tests
```bash
# Pure JVM unit tests (Queue atomicity, capability security, JS builders, URL policy, editor tools)
./gradlew :app:testDebugUnitTest --tests com.example.AutoBrowserUnitTests --tests com.example.ExampleUnitTest

# Full Robolectric + Compose UI tests (requires internet/Maven cache for Robolectric android-all SDK jars)
./gradlew :app:testDebugUnitTest

# Host Python 3.11 runtime unit tests
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s app/src/test/python -v
```

---

## 6. GitHub Actions CI/CD

A ready-to-run workflow is included at `.github/workflows/android-ci.yml`.
On every push to `main`/`master`, pull request, or manual **Run workflow** dispatch, GitHub Actions will:
1. Set up **JDK 21**, **Python 3.11**, and **Gradle**.
2. Decode `debug.keystore.base64` into `debug.keystore` automatically.
3. Run the Python unit tests (`app/src/test/python`) and Android/Robolectric tests (`:app:testDebugUnitTest`).
4. Build and upload `app-debug.apk` as a downloadable artifact (`autobrowser-pro-debug-apk`).
5. Optionally build and upload a signed `app-release.apk` if you add these repository secrets in **GitHub > Settings > Secrets and variables > Actions**:
   - `RELEASE_KEYSTORE_BASE64`: Base64-encoded `.jks` upload keystore (with key alias `upload`).
   - `RELEASE_STORE_PASSWORD`: Keystore password.
   - `RELEASE_KEY_PASSWORD`: Key password.

---

## 7. In-App Persistent Sessions & Browser Profiles

AutoBrowser Pro keeps web browsing, logins, and session persistence **inside the app itself** without relying on Android Credential Manager or opening external Chrome Custom Tabs:

- **Shared Across Every App Tab**: Every normal (non-private) tab inherits the active in-app WebView profile (`InAppProfileManager`). Signing into any website inside a tab automatically saves cookies (`CookieManager.flush()`) and `WebStorage` inside AutoBrowser Pro's local sandbox so every new page or tab opened in the app sees the same logged-in session and preserves it across app restarts.
- **Persistent Custom Profiles**: On WebView builds supporting `WebViewFeature.MULTI_PROFILE`, users can create and switch between multiple persistent in-app profiles inside the **In-App Sessions & Profiles** sheet without deleting saved profiles when tabs close.
- **Honest Google WebView Constraint**: Google's own authentication servers (`accounts.google.com`) block embedded Android WebViews with `Error 403 disallowed_useragent`. AutoBrowser Pro keeps all browsing in-app and does **not** spoof `User-Agent` headers or collect Google passwords.

