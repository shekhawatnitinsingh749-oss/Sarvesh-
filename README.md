# Sarvesh v3.0.0 — Master AI Assistant & Offline-First Android OS Agent

Sarvesh v3.0.0 ek **futuristic dark-mode, offline-first personal AI assistant** hai jo **strict Jarvis wake-word + Reel/Video Audio Guard**, **resumable Qwen2.5 1.5B local GGUF downloader (16 KB aligned `libsarvesh_llama.so`)**, **hardware-backed `AndroidKeyStore` AES-256-GCM API key vault (`SecureVault`)**, **multi-model complexity router (`ModelRouter`)**, **autonomous ReAct `AgentLoop` (Pause/Resume + History + auto-backups + code review + GitHub repo inspector)**, **searchable categorized Memory Hub**, **defensive Security & Permission Audit Dashboard**, **Human Companion PA**, **Task Box & StreakPilot**, **SocialPilot Reels/Shorts**, **Creator Studio**, **Voice/Bluetooth Studio**, aur **Plugins** ko ek modular Android app mein jodta hai.

## New in v3.0.0 (Master AI Upgrade + Qwen & Reel-Guard Fixes)

- **Qwen2.5 Direct HTTPS Resumable Downloader & `Load Local AI` Fixes (`ModelDownloadManager.kt`, `MainActivity.kt`, `LocalInferenceEngine.kt`, `CMakeLists.txt`):**
  - Replaced stall-prone Android `DownloadManager` default with in-app **resumable HTTPS streaming** (manual 301/302/303/307/308 cross-host redirect handling for HuggingFace `xet-bridge-us`, HTTP `Range` `.part` resume, `PARTIAL_WAKE_LOCK`, live `% / MB / MB/s` progress, GGUF header verification).
  - Fixed silent Settings button feedback — every button (`Download`, `Import .gguf`, `Load Local AI`, `Unload AI`, `Cancel`, `Delete`) now updates `modelStatusTv`, shows a Toast, and pops actionable `AlertDialog`s (`Resume`, `Mobile Data override`, `Load Anyway (512 ctx)` on medium-low RAM).
  - Default `wifi_only_dl = false` so mobile-data users don't silently hang on Wi-Fi wait.
  - Added `target_link_options("-Wl,-z,max-page-size=16384")` in `CMakeLists.txt` for Android 15/16 16 KB page-size compatibility and captured `LlamaCppEngine.nativeLoadError`.
- **Jarvis Strict Wake Word & Reel/Video Audio Guard (`VoiceGate.kt`, `JarvisService.kt`, `VoiceFix.kt`, `Local.kt`):**
  - **Reel / Video Audio Guard (ON by default):** pauses background `SpeechRecognizer` and releases Bluetooth SCO while `isMusicActive == true` or foreground app is Instagram/YouTube/Spotify/video players so Reel audio never mutes/ducks and Reel speakers are never obeyed.
  - **Strict Start-of-Utterance Wake Gate:** background listening only triggers on explicit prefix (`"Hello Sarvesh"`, `"Hey Jarvis"`, `"Sarvesh ..."`, `"hey service ..."`), never mid-sentence video speech. Expiring 10s `commandModeUntil` + short 8s follow-up only when Sarvesh actually asked a question.
  - Fixed `Local.kt` misrouting (`yt`/`insta` word boundaries so `"python"`/`"install"` never misfire; informational questions don't hijack into `reel_scroll`, `streak_play`, `settings`, `call`, or `open_app`).
  - *Honest note:* Android's standard `SpeechRecognizer` does not expose raw PCM audio for forensic speaker voiceprint matching; strict wake prefix + Reel Audio Guard + explicit mic override is the reliable, non-root solution.
- **Multi-Model Router & Encrypted Vault (`ModelRouter.kt`, `SecureVault.kt`):**
  - Classifies query complexity (`FAST_LOCAL` / `LOCAL_LLM` / `GEMINI_LITE` / `GEMINI_PRO` / `VISION_GEMINI`) with automatic fallback and zero hardcoded keys.
  - Encrypts optional Gemini API key using **`AndroidKeyStore` AES-256-GCM** with transparent migration from legacy plaintext preferences and automatic log redaction.
- **Autonomous `AgentLoop` v2, Backups, Code Review & GitHub Browser (`AgentLoop.kt`, `AgentTools.kt`, `AgentConsoleActivity.kt`):**
  - Added **Pause / Resume**, **persistent Task History**, transient error retry, automatic `.bak` backups before `ws_write`/`ws_replace`/`rm` (`restore <file>`), static `review <file>` security/bug scanner, read-only public `gh <owner/repo>` repo browser, and persistent `research` history.
- **Advanced Memory Hub (`MemoryStore.kt`, `ChatStore.kt`, `MemoryDashboardActivity.kt`):**
  - Categorized memories (`note`, `preference`, `fact`, `project`), search, add/edit/delete, export, privacy toggle (`memory_enabled`), keyword-relevant context retrieval, and timestamped searchable chat history.
- **Defensive Cybersecurity & Privacy Hub (`SecurityAuditor.kt`, `PrivacySecurityActivity.kt`):**
  - Real `PackageManager` installed-app permission risk scanner (SMS + Overlay/APK-Install/Mic/Camera/GPS combos), AES-256-GCM vault migration/wipe, network/HTTPS posture, and safe legal cybersecurity lab guide.
- **Workflow Automation Conditions & Execution Logs (`Workflows.kt`):**
  - Conditional evaluator (`battery<30`, `battery>80`, `charging`, `offline`, `online`, `night`, `morning`) and persistent routine execution logs.
- **Futuristic Obsidian Dark Theme (`UiWidgets.kt`, `MainActivity.kt`):**
  - Default **Obsidian Dark** (`#080C14` / `#101725` cards / Crimson `#E11D48` + Cyan `#22D3EE` accents) with a live **Dark / Light Theme toggle** in Settings!

## Previous in v2.9.5 (Human Companion Mode — Unlock PA, Job/Email Digest & Mirror Eye)

- **Phone Unlock Human Greeting (`JarvisService` + `DailyBrief.kt`)**
  - Phone unlock (`ACTION_USER_PRESENT`) hote hi time-of-day human greeting (`Good morning` / `Dopahar ho gayi — khana khaya?` / `Dinner hua?`) + unread **Emails**, **Apna**, **WorkIndia**, **Naukri**, **Indeed**, **LinkedIn**, **Internshala** counts aur pending **Duolingo/Matiks** streaks bolta aur heads-up notification deta hai.
  - Configurable cooldown (`15m` / `30m` / `60m`), silent/vibrate ringer mode par khud chup rehta hai, aur notification mein seedha **`Dekho (Look)`** button milta hai.
- **Private Local Email & Job Inbox Digest (`SarveshNotificationListener` + `DailyBrief.kt`)**
  - Zero passwords, zero cloud upload — notifications seedha phone par locally classify hote hain (`email` / `job`) even when Away Mode is OFF.
  - Voice: `"daily brief"`, `"emails batao"`, `"workindia / apna koi job available hai"`, `"jobs batao"`.
- **Opt-In Front Camera Mirror Eye (`HumanVisionActivity.kt`)**
  - Zero hidden background spying, zero disk photo saves (frame processed in memory & recycled immediately).
  - **Online (optional Gemini Vision API key):** live camera se genuinely dekhta hai (khana kha rahe ho, padh rahe ho, thake lag rahe ho, smile kar rahe ho) aur dostana Hinglish mein bol kar puchta hai!
  - **Offline / No Key:** real room lighting check (`bright`/`dim`) + warm check-in + quick chips (`Khana kha raha hoon`, `Padh raha hoon`, `Thak gaya hoon`, `Bore ho raha hoon`, `Office mein hoon`).
- **Caring Human Life Check-In Replies (`Local.kt` + `VoiceFix.kt`)**
  - `"khana kha raha hoon"`, `"padh raha hoon"`, `"thak gaya hoon"`, `"bore ho raha hoon"`, `"office mein hoon"` par natural dostana jawab deta hai aur relevant help suggest karta hai (`study mode`, `night mode`, `away mode`, `phonk`).

## Previous in v2.9.4 (Task Box, Streaks, Edge Sidebar, Nano Banana 2 & Better Hearing)

- **Task Box & Daily Streak Control Center (`TaskBoxActivity` + upgraded `Tasks.kt`)**
  - Visual queue with exact `TimePickerDialog` scheduling, `Daily`/`Weekly`/`Once` repeat, status pills (`DONE`/`CHECK`/`RUN`), **`Run Now`**, WakeLock reliability, aur recurring re-arming **before** execution (taaki agle din ka streak alarm kabhi miss na ho).
  - Survives reboot, APK updates (`MY_PACKAGE_REPLACED`), aur timezone changes.
  - Voice: `"task box kholo"`, `"roz subah 8 baje duolingo aur matiks daily streak puri karo"`.
- **StreakPilot for Duolingo & Matiks (`StreakPilot.kt`)**
  - Daily streak counter (`DONE TODAY` / `PENDING`), queue launch (`duolingo,matiks`), safe menu auto-advance (`Start`/`Continue`/`Next`/`Play` — **Super/Max/Free Trial/Buy/UPI/Ads strictly blocked**).
  - **Offline Matiks Math Solver:** reads visible arithmetic/comparison expressions (`12 + 7 = ?`, `8 × 9`, `72 ÷ 8`, `45 ? 19`, `12²`, `√81`), solves in 0 ms offline, and taps matching choice button when readable via Accessibility.
  - *Honest note:* Login/CAPTCHA/anti-bot gates bypass nahi kiye jate; custom Canvas/WebGL games ya Duolingo audio/translation quizzes par Sarvesh honestly alert karta hai aur screen-read/streak tracking deta hai.
- **Independent Floating Edge Sidebar (`FloatingSidebarService.kt`)**
  - Draggable crimson pill docked on screen edge over **ANY app** (`SYSTEM_ALERT_WINDOW`). Expand for 1-tap **Mic**, **Task Box**, **Duolingo**, **Matiks**, **Read Screen**, **Stop Active Pilot**, aur **Open App**. Voice: `"sidebar on"` / `"sidebar band karo"`.
- **Nano Banana 2 (AI Image) + Upgraded Offline HD Studio (`MediaStudio.kt` + `ImageStudioActivity.kt`)**
  - Dual-mode studio: **Offline HD** (7 styles incl. `Aurora` & `Gold`, dual radial mesh glow, bokeh orbs, diagonal glass sheen, gallery border & text shadows — 100% offline/free) + **Nano Banana 2 (AI)** (`gemini-nano-banana-2.1` → `gemini-3.1-flash-image` → `gemini-2.5-flash-image` + reference photo editing).
  - *Honest note:* Cloud Nano Banana 2 API ke liye internet aur paid-tier image billing wali Gemini API key chahiye; 6 GB phone par locally diffusion impractical hai.
- **Improved Hearing & Hinglish ASR (`VoiceFix.kt`)**
  - Auto-corrects common Indian-accent/Devanagari mishearings (`dualingo`→`duolingo`, `matics`/`matrix`→`matiks`, `strike`→`streak`, `bano banana`→`nano banana 2`, `spotyfy`/`funk`→`spotify`/`phonk`, `side bar`→`sidebar`).
  - Top-5 candidate ranking, Android 13+ **`EXTRA_BIASING_STRINGS`**, longer natural pause tolerance (`1500ms`/`1100ms`/`1200ms`), 260ms TTS echo guard, aur `ERROR_NETWORK` offline retry.

## Previous in v2.9.3 (Real-Device Fixes + Co-Pilot + Self-Learning)

- **Spotify / YT Music / JioSaavn Auto-Play**
  - `"Spotify on kar phonk song play"` ab blind media-key dabane ke bajay Spotify kholta hai, `MEDIA_PLAY_FROM_SEARCH` / `spotify:search:` bhejta hai, aur Accessibility se **Play** / top result tap karta hai (YT Music / YouTube fallback ke saath).
- **Reliable WhatsApp Auto-Send (Multi-Window + Gesture Tap)**
  - `findWindowRoot()` ab Gboard/IME keyboard ke neeche asli WhatsApp window dhoondhta hai; `dispatchGesture` 60 ms tap fallback (`canPerformGestures="true"`), Indian `0XXXXXXXXXX` / `00...` number normalization, message verb-stripping fixes (`"Ravi ko message send karo hello"` → `"hello"`), exact `lastActionDiag` Control Center readout, aur chat mein 1-tap **Open Accessibility (OFF → ON)** button.
  - *Install note:* Update ke baad ek baar **Settings → Accessibility → Sarvesh OFF karke dubara ON** karein taaki Android gesture permission activate kare.
- **Interactive AI / Chat App Co-Pilot (`AppWatch` + `ai_reply`)**
  - `"claude mein game banao aur jo poocha wo bata dena"` prompt bhejkar **Send** dabata hai, safe `"Continue generating"` auto-click karta hai, aur app ke pooche hue sawal ko padh kar bolta hai.
  - Active chat par `"is chat par dhyan rakho"` aur seedha jawab bhejne ke liye `"reply <jawab>"` / `"jawab do <jawab>"`.
- **Self-Adapting Settings & Custom Rules (`SelfConfig`)**
  - Bol kar apne rules sikhao: `"jab main gym kahun to volume 90 karo aur spotify par phonk play karo"` → baad mein sirf `"gym"` kaho!
  - Live setting updates: `"ab se Hindi mein bolo"`, `"ab se mujhe boss kaho"`, `"bina pooche message bhejo"`, `"apne rules dikhao"`.

## Previous in v2.9.2 (Human-Like + PC Workspace + Media Studio)

- **Photo / Image / File Attachment System (`+` button in composer)**
  - Attach photos (`image/*`) or text/code files (`*/*`) directly in chat with live thumbnail preview chip & remove button.
  - **Offline:** inspects real image dimensions, size, and dominant average color; reads text/code file previews straight into chat.
  - **Online (optional Gemini Vision):** sends resized JPEG `inlineData` (max 768px) or file content so Sarvesh can analyze photos & code directly.
- **Offline Image Studio (`ImageStudioActivity`)**
  - Create high-res PNG **Posters, Logos, Wallpapers & Graphic Cards** 100% offline (`Crimson`, `Neon`, `Ocean`, `Sunset`, `Minimal` styles; `1:1`, `9:16`, `16:9`), save to `Pictures/Sarvesh` Gallery, share PNG, or generate straight from chat (`"poster banao Happy Birthday Ravi"`).
- **Human Follow-up Memory (`ContextTracker`)**
  - Remembers last contact, message, channel, volume, app & AI prompt: `"usko call karo"`, `"wahi message SMS par bhejo"`, `"thoda aur badhao"`, `"wahi app dubara kholo"`, plus varied natural Hinglish/Hindi/English acknowledgments.
- **PC-Style Multi-Step Routines & Command Chaining (`Workflows`)**
  - Built-in: `"morning routine"`, `"study mode"`, `"night mode"`, `"coding mode"`.
  - Create/run/delete custom `;`-separated routines right inside **Control Center > Studio Tools & PC Routines**.
  - Multi-command chaining: `"torch on karo aur phir battery batao"`.
- **Offline File Desk & Sandboxed HTML/JS Live Preview (`FileDeskActivity`)**
  - Local scratchpad tabs, SAF **Open / Save As** for code & text files, monospace editor, and strictly sandboxed offline `WebView` (`blockNetworkLoads = true`, `allowFileAccess = false`) to run HTML/JS mini-apps offline!
- **Guided Screen Agent + Safety Guard (`JarvisAccessibility`)**
  - Human-readable `"screen par kya hai"` summary & `"next dabao"` natural tapping.
  - Strictly blocks auto-clicking sensitive buttons (`Pay Now`, `UPI`, `Transfer`, `Buy`, `Delete Account`, `Uninstall`, `Factory Reset`).

## Previous in v2.9.1 (Real-World Upgrade)

- **Fast Smart Messaging (No Slow Draft Hang)**
  - `"bhai Ravi ko message karo"` jaise bina message body wale commands ab turant (0 ms) draft prompt kholte hain — `WhatsApp` / `SMS` switch pills + `Bolo / Speak` + `Radd` buttons ke saath.
  - **Direct `whatsapp://send` deep-link** (slow `wa.me` web redirect hataya) + **smart polling auto-send** (`com.whatsapp:id/send`, `com.whatsapp.w4b:id/send`, Hindi `"भेजें"`, voice-note button excluded).
  - Direct background SMS send (clear `SEND_SMS` permission check) + optional `Direct Send (exact match)` toggle in Settings (default OFF for safety).
  - Cached launcher app list + cached TTS voice selection + tightened Gemini timeouts (`3.5s` connect / `7s` read).
- **Live Inline Microphone & Audio-Reactive Voice Orb**
  - Chat mic ab clunky popup dialog nahi kholta — inline `SpeechRecognizer` + **live RMS equalizer `WaveformView`** + **real-time partial transcript** seedha input box mein! Tap again to send instantly.
  - Voice Mode **`OrbView`** live voice volume par react karta hai, live transcript dikhata hai, **tap-to-interrupt** aur **Pause/Resume** support karta hai.
- **Unique Outside App Icon & Inside Studio UI**
  - Rich crimson-to-garnet radial gradient adaptive icon + geometric white Sarvesh **S-core** + soundwave halo + gold AI spark + Android 13+ monochrome themed layer.
  - 16 crisp custom vector icons (zero mismatched system emojis), `BrandMarkView`, hero welcome card, crimson gradient user bubbles, accent-bar assistant cards, floating pill composer.
  - **Control Center Settings**: Telemetry Hero Card (live RAM/Storage bars, Battery %, Network, Active AI), Segmented Pill Selectors (`Auto/Offline/Online`, `हिंदी/Hinglish/English`, `0.6x–1.25x`, `1024/1536/2048 ctx`, `80%/85%/90%/100%`), sleek Switches, aur live **Permissions Health Checklist**.
- **Auto-Typing & Claude / AI App Watchdog**
  - `"type karo ..."` / `"likho ..."` (editable node finder + clipboard fallback).
  - `"claude se calculator app banana hai"` (also ChatGPT/Gemini): app kholta hai, prompt type/paste karta hai, aur **foreground watchdog (`AppWatch`)** se completion / error / `"Continue"` prompts voice + notification se alert karta hai (`"watch band karo"` / `"claude status"`).
- **Battery Charge Alert**
  - Default **80% charge alert** (configurable: `80%` / `85%` / `90%` / `100%` + `20%` low battery alert). Voice command: `"80% charge ho jaye to batana"`, `"charge alert band karo"`. Anti-spam latch resets on unplug.
- **Away Mode & Auto-DM (`SarveshNotificationListener`)**
  - `"away mode on"` / `"main bahar ja raha hoon, kisi ka phone aaye to baat kar lena"` / `"main wapas aa gaya"`.
  - Incoming WhatsApp, WhatsApp Business, Instagram DM, SMS, aur Telegram notifications par official Android `RemoteInput` direct reply (10-min per-sender cooldown, group chats skipped, local **Auto-Reply Log**).
  - *Honest Android note:* Non-root Android call uplink audio mein synthesized TTS inject block karta hai; isliye unanswered call par **Away SMS** + speaker greeting + **Auto-DM** sabse reliable tareeka hai.
- **Offline Job Profile & Career Helper (`JobHelper`)**
  - Save profile offline (Name, Role, Skills, Exp, City, Phone, Email) → `"resume banao"`, `"cover letter banao"`, `"hr message"`, `"interview prep"`, ya `"naukri/linkedin search python developer"`.

## Build Commands

- Full native `arm64-v8a` APK (`libsarvesh_llama.so` + unit tests):
  ```bash
  gradle :app:testDebugUnitTest :app:assembleDebug
  ```
- Fast build without NDK:
  ```bash
  gradle :app:testDebugUnitTest :app:assembleDebug -PenableLlamaNative=false
  ```

GitHub Actions (`.github/workflows/build.yml`) runs unit tests and builds the full native `arm64-v8a` APK with `libsarvesh_llama.so`.