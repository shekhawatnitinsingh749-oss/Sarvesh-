# Sarvesh 2.9 — Offline-first development

## Current branch
`feature/offline-red-ai-core`

## Baseline added
- Android Gradle project structure
- Kotlin + Jetpack Compose
- Red and light visual theme (no black UI)
- Initial chat screen shell
- Existing application ID retained: `com.nitin.jarvis`

## Important capability boundary
The current chat screen is only a UI shell. It does not yet contain a local language model and must not be described as a working ChatGPT-equivalent offline assistant.

## Next engineering stages
1. Inspect the exact phone RAM, free storage, Android version and CPU/ABI before selecting a quantized model.
2. Integrate an Android-compatible local inference runtime (evaluate llama.cpp/Android NDK support and model licensing).
3. Add model download/import, checksum validation, storage checks and explicit offline model status.
4. Add persistent local conversation memory with user controls.
5. Add speech-to-text and text-to-speech with offline-capable language packs where available.
6. Add Android actions behind explicit permissions and confirmation for sensitive actions.
7. Add tests and CI build verification.

## Security
- No cloud AI API keys or remote inference endpoints belong in the offline core.
- Never execute arbitrary shell commands from model output.
- Require user confirmation for messages, calls, file deletion, settings changes or other consequential actions.
