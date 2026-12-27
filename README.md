# Sarvesh v2.9.1 — Studio Offline-First Android Assistant

Sarvesh v2.9.1 ek **offline-first personal Android assistant** hai jo bina API key ke fast commands, smart messaging, live microphone waveform, custom crimson S-core icon, Away Mode Auto-DM, battery charge alerts, Claude/AI app watchdog, Job Helper, aur optional on-device `llama.cpp` (Qwen2.5 1.5B GGUF) ko ek unique **Red & Light Studio UI** mein jodta hai.

## New in v2.9.1 (Real-World Upgrade)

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