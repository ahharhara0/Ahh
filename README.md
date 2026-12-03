# AutoBrowser Pro

**AutoBrowser Pro** is a standalone native Android application built with **Kotlin**, **Jetpack Compose (Material 3)**, **Android WebView + AndroidX WebKit**, and **Chaquopy (Python 3.11)**. It combines a multi-tab browser, an interactive Python editor/console, a Playwright-compatible local automation API, hardware-backed secrets storage, and a concurrent task scheduler inside a single APK—without requiring Termux, an external server, PC, or ADB during normal operation.

---

## 1. Architecture Overview

The codebase follows a clean layered MVVM + Repository architecture under `com.example`:

- **`browser/` (`BrowserEngine`, `TabManager`, `WebViewTabController`)**:
  - Manages up to `MAX_OPEN_TABS = 12` WebView tabs with automatic idle task-tab eviction.
  - Uses `androidx.webkit.ProfileStore` + `WebViewCompat.setProfile` (when `WebViewFeature.MULTI_PROFILE` is supported) for separate cookie/storage profiles on isolated tasks and private tabs.
  - Handles `onRenderProcessGone` crash/LMK termination cleanly and exposes `dispatchRealTouch(cssX, cssY)` via `MotionEvent` for `isTrusted == true` interactions.
  - Cancels bound automation tasks automatically if a user closes an active tab.
- **`automation/` (`AutomationBackend`, `WebViewAutomationBackend`, `OfficialPlaywrightBackend`, `JsDomScripts`)**:
  - Cleanly separates `WebViewAutomationBackend` from `OfficialPlaywrightBackend`.
  - `JsDomScripts` provides JSON-escaped DOM queries, semantic locator resolution (`__ab_text__:`, `__ab_role__:`, `__ab_label__:`), form filling, `<select>` selection, checkbox toggling, and element center-point calculation for `tap()`.
- **`pythonruntime/` & `src/main/python/autobrowser/`**:
  - Executes user Python 3.11 scripts in-process via **Chaquopy** on managed background threads.
  - Provides `page`, `browser`, `secrets`, and `sync_playwright()` compatibility wrappers: `goto`, `locator`, `get_by_text`, `get_by_role`, `get_by_label`, `click`, `tap`, `fill`, `select_option`, `check`, `uncheck`, `text_content`, `all_text_contents`, `wait_for_selector`, `evaluate`, `screenshot`, `extract_links`, `extract_images`, and `scroll_by`.
  - Supports cooperative pause/cancel/timeout checks in `sys.settrace` and a proxied `time.sleep` (`_SafeTimeProxy`), per-task stdout/stderr routing capped at `800 lines / 128 KB`, and line-numbered traceback reporting.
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
   - Native file-upload choosers and OS permission/alert dialogs cannot be driven directly by JS selectors.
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

## 7. Google Sign-In & Official OAuth Setup (Google Cloud Console)

AutoBrowser Pro uses **Android Credential Manager** (`GetSignInWithGoogleOption`, `GetGoogleIdOption`, `ClearCredentialStateRequest`), **Google Identity `AuthorizationClient`**, and **Chrome Custom Tabs (`androidx.browser`)** with strict policy compliance:

- **Strict Session Separation**: Signing into AutoBrowser Pro with Google does **not** inject tokens or cookies into WebView, spoof the WebView User-Agent, or wipe existing WebView site cookies/LocalStorage on sign-in, account switching, or sign-out.
- **No Client Secret in APK**: Only the public **Web Application Client ID** (`*.apps.googleusercontent.com`) is configured (either in Settings -> Google Account & OAuth or `app/src/main/res/values/strings.xml` -> `google_web_client_id`). Never embed an OAuth Client Secret in Android client code.
- **WebView OAuth Protection**: Embedded WebView navigation to Google OAuth sign-in endpoints (`accounts.google.com/o/oauth2/...`, `/v3/signin`, `/ServiceLogin`) is intercepted and offered via official **Chrome Custom Tabs**, returning to the app via `com.aistudio.autobrowserpro.kxmpzq:/oauth2redirect`.

### Step-by-Step Google Cloud Console Configuration

1. Open [Google Cloud Console](https://console.cloud.google.com/) and create or select a project.
2. Configure **Google Auth Platform / OAuth Consent Screen** (App name: `AutoBrowser Pro`, support email, and test users if in Testing mode).
3. Extract your **SHA-1** and **SHA-256** signing fingerprints:
   ```bash
   # Debug keystore
   keytool -list -v -keystore debug.keystore -alias androiddebugkey -storepass android -keypass android

   # Release / Upload keystore
   keytool -list -v -keystore path/to/upload-keystore.jks -alias upload
   ```
   *(If distributing via Google Play App Signing, also copy the App Signing Certificate SHA-1/SHA-256 from Play Console -> App integrity.)*
4. Create **Credentials -> Create credentials -> OAuth client ID**:
   - **Client 1 — Android**:
     - Package name: `com.aistudio.autobrowserpro.kxmpzq`
     - SHA-1 certificate fingerprint: *(from step 3 — create separate Android clients if needed for Debug vs Release)*
   - **Client 2 — Web application** (required by Credential Manager as `serverClientId`):
     - Copy the generated **Client ID** (`xxxxxxxx.apps.googleusercontent.com`) — **do NOT copy the Client Secret into the Android app**.
5. Paste the Web Client ID in **AutoBrowser Pro -> Account icon -> Google Cloud OAuth Setup & Web Client ID -> Save Web Client ID** (or set `<string name="google_web_client_id" translatable="false">...</string>` in `app/src/main/res/values/strings.xml` before building).
6. For incremental least-privilege scopes (`drive.readonly`, `gmail.readonly`, `youtube.readonly`), enable **Google Drive API**, **Gmail API**, and **YouTube Data API v3** in **APIs & Services -> Library** and authorize them individually in the Account sheet.
