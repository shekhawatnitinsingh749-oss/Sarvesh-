# Native runtime integration status

## Implemented in this branch
- Android NDK/CMake configuration for the `arm64-v8a` ABI.
- Pinned llama.cpp source revision fetched at CMake configure time.
- JNI bridge for model loading, context creation, tokenization, decoding, sampling and release.
- Kotlin `LlamaCppEngine` implementation connected to the JNI bridge.
- Chat UI now exposes separate Download Model, Load Local AI and Send actions.
- A GitHub Actions workflow attempts a debug APK build and uploads the APK artifact.

## Important verification status
The code has been committed, but this environment has not run Android Gradle/NDK compilation or tested it on the user's Vivo device. The GitHub Actions run has not yet been confirmed. Treat this as integration code awaiting build verification, not a verified APK.

## Device profile
- Target ABI: arm64-v8a
- RAM: 6 GB physical
- Storage: 128 GB
- Initial context cap: 2,048 tokens
- Initial model candidate: Qwen2.5-1.5B-Instruct Q4_K_M GGUF (1.12 GB)

## Next verification steps
1. Run the Android debug workflow and fix compiler/linker errors from the pinned llama.cpp revision.
2. Install the debug APK on the target phone.
3. Download the model on Wi-Fi, validate the GGUF, then load it.
4. Enable airplane mode and verify prompt generation end-to-end.
5. Measure memory, generation speed, device temperature and battery drain.
6. Only then mark the offline assistant as ready.

No cloud inference fallback is implemented or permitted.
