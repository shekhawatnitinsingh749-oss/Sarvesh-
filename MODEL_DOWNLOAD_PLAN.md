# Sarvesh model download and offline-first plan

## User-approved behavior
Download the AI model once while internet is available. After a successful download and local validation, all chat inference must run on-device without a cloud AI API or internet connection.

## First model candidate
- Publisher/repository: Qwen / Qwen2.5-1.5B-Instruct-GGUF
- Variant: Q4_K_M
- Approximate model file size: 1.12 GB (verify exact file size from the repository before download)
- License shown on the model repository: Apache-2.0
- Format: GGUF
- Why this first: a small instruction-tuned model is a safer initial memory target for a phone with 6 GB physical RAM than a 7B/8B model. This is a first candidate, not a claim of device benchmark results.

Official model page:
https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF

## Runtime candidate
Use llama.cpp's Android integration as the first native inference backend. Its Android example demonstrates reading GGUF metadata, loading a model from app-private storage, and streaming generated tokens to Kotlin via Flow.

Official Android integration guide:
https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md

## Download lifecycle
1. Show the user the model name, approximate size, source, and required free storage before starting.
2. Download only after explicit user action, preferably on unmetered Wi-Fi by default.
3. Save to app-private model storage; do not store the model in the public Downloads folder by default.
4. Support pause/resume where the chosen transfer implementation allows it, and report progress and failure state.
5. Validate completed file length and GGUF metadata before marking the model ready.
6. Keep a local model-ready state so chat can launch with airplane mode enabled.
7. Never send prompts, chat history, or files to a cloud inference endpoint.

## Memory and reliability
- Start with a conservative 2,048-token context.
- Check available memory and storage before loading.
- Unload the model when memory pressure is high or the user leaves the AI session.
- Benchmark on the actual device for load time, generation speed, peak memory, heat, and battery before increasing context or trying a 3B model.

## Current implementation status
This document records the selected first candidate and required lifecycle. The Android chat screen exists, but model download, native llama.cpp integration, and actual offline inference are not yet implemented.
