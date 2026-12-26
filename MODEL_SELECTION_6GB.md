# Sarvesh offline model target — 6 GB RAM / 128 GB storage

## Device budget
The target phone reports 6 GB physical RAM and 128 GB storage. Android, the app, model weights, inference buffers, KV cache and other running apps share physical memory. A 128 GB storage figure does not mean the model can use all of it as RAM.

## Initial model tier
- Default target: 1B–2B parameter instruction model in GGUF Q4 quantization.
- Initial context target: 2,048 tokens; increase only after measuring peak memory and stability.
- Optional experiment: a 3B Q4 model only if free-memory measurements show sufficient headroom and sustained runs do not trigger Android process kills or thermal throttling.
- Not a default target: 7B/8B models. Their weights and runtime memory leave too little safe headroom on a 6 GB phone.

## Runtime
Evaluate llama.cpp Android integration for the first native inference backend. The upstream project documents an Android GUI integration and GGUF loading flow. Keep the runtime behind a Kotlin interface so it can be replaced without rewriting the chat UI.

## Required safeguards
1. Read available memory before model load and refuse with a clear explanation when headroom is insufficient.
2. Check free internal storage before download/import; allow the user to choose a model file.
3. Keep model files in app-private storage unless the user explicitly imports from shared storage.
4. Expose model name, quantization, context length, load state and inference errors in Settings.
5. Provide a low-memory mode: short context, fewer CPU threads and no background model residency.
6. Benchmark cold load, token generation, peak memory, battery drain and device temperature before choosing a default.

## Important
This is a sizing target, not a claim that a model has already been integrated or benchmarked on the device. Verify the exact SoC/ABI and run on-device measurements before final model selection.
