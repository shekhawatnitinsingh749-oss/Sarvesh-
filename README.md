# Sarvesh v2.9 (Offline-First Personal Android Assistant)

Sarvesh v2.9 ek **offline-first Android assistant** hai jo `main` ke saare voice/phone assistant features aur `feature/offline-red-ai-core` ke local AI (`llama.cpp` + Qwen2.5 1.5B GGUF) architecture aur **Red & Light UI** ko ek clean Gradle project mein jodta hai.

## Mukhya Features (Bina API Key & Offline Mode Ready)

- **Instant Built-in Offline Assistant (Zero download, Zero API key)**
  - Device controls: Torch on/off, Volume, Alarm, Timer, Media (play/pause/next/prev), Settings shortcuts (Wi-Fi, Bluetooth, Hotspot, Location, Airplane, Display, Sound, Battery Saver)
  - Calls & Messaging (with confirmation gate): Fuzzy Hindi ↔ Roman contact/app match, Call (speakerphone), Answer/End Call, SMS, WhatsApp (with Accessibility auto-send)
  - Missed-Call Auto-Reply & Auto-Answer (customizable SMS + speaker playback)
  - **Offline Natural-Language Scheduler** (one-time, `daily`, `weekly`, boot reschedule, list/delete/clear): `"5 minute baad yaad dilao pani pina"`, `"kal subah 7 baje yaad dilao gym"`, `"roz subah 8 baje yaad dilao dawai"`, `"har somvar 9 baje ..."`
  - **Offline Notes & Personal Memory**: `"yaad rakho ..."`, `"mere notes dikhao"`, `"note 1 delete karo"`, `"mera naam Nitin hai"`
  - **Offline Calculator & Unit Converter** (safe parser, no eval): `+ - * / % ^ ()`, `sqrt`, percentages (`2000 ka 15 percent`), Hinglish math (`25 aur 40 jodo`), unit conversions (`km/mi`, `kg/g/lb`, `c/f`, `m/ft/cm`, `l/ml`, `gb/mb/kb`)
  - **Offline Device Diagnostics**: RAM, Storage, Android version, ABI, Battery + charging status, Network & Local AI status
  - **Offline Coding & Ethical Hacking Tutor**: Python, Kotlin, Java, JavaScript/Web, C++, Git, Linux/Termux, SQL, Networking, OWASP Top 10, nmap/Wireshark/Burp legal lab guides (illegal attacks / malware refused cleanly)
- **Optional On-Device Local AI (`llama.cpp` JNI + Qwen2.5-1.5B-Instruct Q4_K_M GGUF)**
  - Target device profile: **6 GB RAM / 128 GB storage / `arm64-v8a`**
  - Wi-Fi-first one-time download (~1.12 GB, Apache-2.0) **ya local `.gguf` file import** (Android file picker)
  - Free-storage & free-RAM safety checks, context selector (`1024` / `1536` / `2048`), Load/Unload/Delete controls, `onTrimMemory` auto-unload under critical RAM pressure
  - ChatML prompt formatting with `parse_special = true`, UTF-8 safety sanitization, mobile CPU thread tuning
- **Voice Mode & Background Service**
  - Animated Red & Light **Voice Orb**, continuous conversation window, `"Hello Sarvesh"` wake word, optional always-listening mode
  - `SpeechRecognizer` with `EXTRA_PREFER_OFFLINE` hint when offline, TTS voice picker marking `(offline)` vs `(online)` voices
  - Hindi (Devanagari), Hinglish (Roman), and English support + persistent local chat history
- **Optional Gemini API Brain**
  - Zaroori nahi hai! Agar API key di jaye aur internet ho to `Auto` mode online Gemini use karta hai; offline ya bina key ke turant Local AI / built-in offline engine par chalta hai.

## Brain Modes

1. **Auto (Offline-first)** — Local commands → Local Qwen2.5 (if loaded & offline/no key) → Gemini API (if online & key set) → Built-in offline fallback
2. **Offline Only** — Zero network calls (airplane mode ready)
3. **Online Priority** — Local commands → Gemini API → Local Qwen2.5 / built-in offline fallback

## Security

- `android:allowBackup="false"` so API keys and local notes are not auto-backed up unexpectedly
- Confirmation required before sending SMS, WhatsApp, ambiguous calls, and scheduled messages
- No arbitrary shell execution from AI output
- API keys are masked in error messages and never printed

## Build Commands

- **Full APK with native `llama.cpp` (`arm64-v8a`, requires NDK 27.2 & CMake 3.22.1)**:
  ```bash
  gradle :app:testDebugUnitTest :app:assembleDebug
  ```
- **Fast Kotlin + Unit Test build without NDK** (built-in offline engine + optional Gemini):
  ```bash
  gradle :app:testDebugUnitTest :app:assembleDebug -PenableLlamaNative=false
  ```

GitHub Actions (`.github/workflows/build.yml`) runs unit tests and builds the full native `arm64-v8a` APK with `libsarvesh_llama.so`.