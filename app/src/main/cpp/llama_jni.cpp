#include <jni.h>
#include <android/log.h>
#include <llama.h>

#include <cstdint>
#include <string>
#include <vector>

#define LOG_TAG "SarveshLlama"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

struct SarveshHandle {
    llama_model * model = nullptr;
    llama_context * context = nullptr;
    const llama_vocab * vocab = nullptr;
};

extern "C" JNIEXPORT jlong JNICALL
Java_com_nitin_jarvis_LlamaCppEngine_nativeLoadModel(
        JNIEnv * env, jobject, jstring model_path, jint context_size) {
    if (model_path == nullptr || context_size < 512 || context_size > 2048) {
        return 0;
    }

    const char * path = env->GetStringUTFChars(model_path, nullptr);
    if (path == nullptr) return 0;

    llama_backend_init();
    auto model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;

    auto * model = llama_model_load_from_file(path, model_params);
    env->ReleaseStringUTFChars(model_path, path);

    if (model == nullptr) {
        LOGE("Unable to load GGUF model");
        return 0;
    }

    auto context_params = llama_context_default_params();
    context_params.n_ctx = static_cast<uint32_t>(context_size);
    context_params.n_batch = 256;
    context_params.n_ubatch = 128;

    auto * context = llama_init_from_model(model, context_params);
    if (context == nullptr) {
        llama_model_free(model);
        LOGE("Unable to create llama context");
        return 0;
    }

    auto * handle = new SarveshHandle();
    handle->model = model;
    handle->context = context;
    handle->vocab = llama_model_get_vocab(model);
    return reinterpret_cast<jlong>(handle);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_nitin_jarvis_LlamaCppEngine_nativeGenerate(
        JNIEnv * env, jobject, jlong native_handle, jstring prompt, jint max_tokens) {
    auto * handle = reinterpret_cast<SarveshHandle *>(native_handle);
    if (handle == nullptr || handle->context == nullptr || prompt == nullptr) {
        return env->NewStringUTF("Model is not loaded.");
    }

    const char * prompt_chars = env->GetStringUTFChars(prompt, nullptr);
    if (prompt_chars == nullptr) return env->NewStringUTF("");

    const std::string user_text(prompt_chars);
    env->ReleaseStringUTFChars(prompt, prompt_chars);

    // This first implementation is single-turn. Clear the previous KV cache
    // so an old conversation cannot silently contaminate the next request.
    llama_memory_clear(llama_get_memory(handle->context), true);

    const std::string prompt_text =
        "<|im_start|>system\\nYou are Sarvesh, a helpful Hindi and English AI assistant. "
        "Answer accurately, explain clearly, and never claim to perform an action you cannot perform."
        "<|im_end|>\\n<|im_start|>user\\n" + user_text +
        "<|im_end|>\\n<|im_start|>assistant\\n";

    const int32_t token_capacity = static_cast<int32_t>(prompt_text.size()) + 16;
    std::vector<llama_token> tokens(static_cast<size_t>(token_capacity));
    const int32_t token_count = llama_tokenize(
        handle->vocab, prompt_text.c_str(), static_cast<int32_t>(prompt_text.size()),
        tokens.data(), token_capacity, true, false);

    if (token_count <= 0 || token_count > token_capacity) {
        return env->NewStringUTF("Prompt tokenization failed.");
    }

    auto batch = llama_batch_get_one(tokens.data(), token_count);
    if (llama_decode(handle->context, batch) != 0) {
        return env->NewStringUTF("Prompt evaluation failed.");
    }

    auto sampler_params = llama_sampler_chain_default_params();
    auto * sampler = llama_sampler_chain_init(sampler_params);
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.90f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string output;
    const int32_t limit = max_tokens > 0 ? (max_tokens > 256 ? 256 : max_tokens) : 128;
    char piece[512];

    for (int32_t i = 0; i < limit; ++i) {
        const llama_token token = llama_sampler_sample(sampler, handle->context, -1);
        llama_sampler_accept(sampler, token);
        if (llama_vocab_is_eog(handle->vocab, token)) break;

        const int32_t piece_size = llama_token_to_piece(
            handle->vocab, token, piece, sizeof(piece), 0, true);
        if (piece_size > 0) output.append(piece, static_cast<size_t>(piece_size));

        auto next_batch = llama_batch_get_one(const_cast<llama_token *>(&token), 1);
        if (llama_decode(handle->context, next_batch) != 0) break;
    }

    llama_sampler_free(sampler);
    return env->NewStringUTF(output.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_nitin_jarvis_LlamaCppEngine_nativeRelease(
        JNIEnv *, jobject, jlong native_handle) {
    auto * handle = reinterpret_cast<SarveshHandle *>(native_handle);
    if (handle == nullptr) return;
    if (handle->context != nullptr) llama_free(handle->context);
    if (handle->model != nullptr) llama_model_free(handle->model);
    delete handle;
}
