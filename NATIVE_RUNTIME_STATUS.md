# Native runtime integration status

- Model download UI and Android DownloadManager path are implemented.
- Download target is stored in app-specific external files storage, not public Downloads.
- Download completion is checked for a minimum expected file size and GGUF magic header.
- The chat UI clearly reports that native inference is not ready.
- `LocalInferenceEngine` defines a local-only boundary and fails explicitly while native code is absent.

## Remaining before offline AI works
1. Integrate upstream llama.cpp Android example/native libraries and JNI bindings.
2. Verify the exact Hugging Face artifact filename and download response on-device.
3. Add checksum verification using a published checksum if available.
4. Build and test on the target Vivo device; measure RAM, temperature, generation speed and battery.
5. Add local persistence and offline speech components after text inference works.

Do not label the app fully offline-capable until a real model loads and generates output in airplane mode.
