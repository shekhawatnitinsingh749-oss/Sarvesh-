#include <jni.h>
#include <android/log.h>
#include <llama.h>

#include <algorithm>
#include <cstdint>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#define LOG_TAG "SarveshLlama"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::once_flag g_backend_once;

struct SarveshHandle {
    std::mutex mu;
    llama_model * model = nullptr;
    llama_context * context = nullptr;
    const llama_vocab * vocab = nullptr;
};

// Android CheckJNI aborts on invalid UTF-8 (for example a Devanagari character split at max_tokens).
std::string sanitize_utf8(const std::string & in) {
    std::string out;
    out.reserve(in.size());
    size_t i = 0;
    const size_t n = in.size();
    while (i < n) {
        const unsigned char c = static_cast<unsigned char>(in[i]);
        if (c < 0x80) {
            out.push_back(static_cast<char>(c));
            ++i;
        } else if ((c & 0xE0) == 0xC0 && i + 1 < n &&
                   (static_cast<unsigned char>(in[i + 1]) & 0xC0) == 0x80) {
            out.append(in, i, 2);
            i += 2;
        } else if ((c & 0xF0) == 0xE0 && i + 2 < n &&
                   (static_cast<unsigned char>(in[i + 1]) & 0xC0) == 0x80 &&
                   (static_cast<unsigned char>(in[i + 2]) & 0xC0) == 0x80) {
            out.append(in, i, 3);
            i += 3;
        } else if ((c & 0xF8) == 0xF0 && i + 3 < n &&
                   (static_cast<unsigned char>(in[i + 1]) & 0xC0) == 0x80 &&
                   (static_cast<unsigned char>(in[i + 2]) & 0xC0) == 0x80 &&
                   (static_cast<unsigned char>(in[i + 3]) & 0xC0) == 0x80) {
            out.append(in, i, 4);
            i += 4;
        } else {
            ++i;
        }
    }
    return out;
}

int32_t choose_threads() {
    const unsigned int hw = std::thread::hardware_concurrency();
    if (hw <= 2) return 1;
    return static_cast<int32_t>(std::min(4u, std::max(2u, hw / 2)));
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_nitin_jarvis_LlamaCppEngine_nativeLoadModel(
        JNIEnv * env, jobject, jstring model_path, jint context_size) {
    if (model_path == nullptr || context_size < 512 || context_size > 2048) {
        return 0;
    }

    const char * path = env->GetStringUTFChars(model_path, nullptr);
    if (path == nullptr) return 0;

    std::call_once(g_backend_once, []() {
        llama_backend_init();
    });

    auto model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;

    auto * model = llama_model_load_from_file(path, model_params);
    env->ReleaseStringUTFChars(model_path, path);

    if (model == nullptr) {
        LOGE("Unable to load GGUF model");
        return 0;
    }

    const int32_t threads = choose_threads();
    auto context_params = llama_context_default_params();
    context_params.n_ctx = static_cast<uint32_t>(context_size);
    context_params.n_batch = 256;
    context_params.n_ubatch = 128;
    context_params.n_threads = threads;
    context_params.n_threads_batch = threads;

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
    if (handle == nullptr || prompt == nullptr) {
        return env->NewStringUTF("Model is not loaded.");
    }

    const char * prompt_chars = env->GetStringUTFChars(prompt, nullptr);
    if (prompt_chars == nullptr) return env->NewStringUTF("");
    const std::string prompt_text(prompt_chars);
    env->ReleaseStringUTFChars(prompt, prompt_chars);

    std::lock_guard<std::mutex> lock(handle->mu);
    if (handle->context == nullptr || handle->vocab == nullptr) {
        return env->NewStringUTF("Model is not loaded.");
    }

    // Clear previous KV cache so each formatted prompt starts cleanly within the bounded context.
    llama_memory_clear(llama_get_memory(handle->context), true);

    const int32_t token_capacity = static_cast<int32_t>(prompt_text.size()) + 32;
    std::vector<llama_token> tokens(static_cast<size_t>(token_capacity));
    // parse_special=true is required so Qwen2.5 ChatML tokens (<|im_start|>, <|im_end|>) tokenize correctly.
    const int32_t token_count = llama_tokenize(
        handle->vocab,
        prompt_text.c_str(),
        static_cast<int32_t>(prompt_text.size()),
        tokens.data(),
        token_capacity,
        true,
        true
    );

    if (token_count <= 0 || token_count > token_capacity) {
        return env->NewStringUTF("Prompt tokenization failed.");
    }

    const uint32_t n_ctx = llama_n_ctx(handle->context);
    if (static_cast<uint32_t>(token_count) >= n_ctx - 16) {
        return env->NewStringUTF("Prompt is too long for local context window.");
    }

    auto batch = llama_batch_get_one(tokens.data(), token_count);
    if (llama_decode(handle->context, batch) != 0) {
        return env->NewStringUTF("Prompt evaluation failed.");
    }

    auto sampler_params = llama_sampler_chain_default_params();
    auto * sampler = llama_sampler_chain_init(sampler_params);
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.90f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.65f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string output;
    const int32_t limit = max_tokens > 0 ? std::min<int32_t>(max_tokens, 384) : 192;
    char piece[512];
    const std::string stop_tag = "<|im_end|>";

    for (int32_t i = 0; i < limit; ++i) {
        const llama_token token = llama_sampler_sample(sampler, handle->context, -1);
        llama_sampler_accept(sampler, token);
        if (llama_vocab_is_eog(handle->vocab, token)) break;

        const int32_t piece_size = llama_token_to_piece(
            handle->vocab, token, piece, sizeof(piece), 0, true);
        if (piece_size > 0) {
            output.append(piece, static_cast<size_t>(piece_size));
            const size_t stop_pos = output.find(stop_tag);
            if (stop_pos != std::string::npos) {
                output.erase(stop_pos);
                break;
            }
        }

        auto next_batch = llama_batch_get_one(const_cast<llama_token *>(&token), 1);
        if (llama_decode(handle->context, next_batch) != 0) break;
    }

    llama_sampler_free(sampler);
    const std::string clean = sanitize_utf8(output);
    return env->NewStringUTF(clean.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_nitin_jarvis_LlamaCppEngine_nativeRelease(
        JNIEnv *, jobject, jlong native_handle) {
    auto * handle = reinterpret_cast<SarveshHandle *>(native_handle);
    if (handle == nullptr) return;
    {
        std::lock_guard<std::mutex> lock(handle->mu);
        if (handle->context != nullptr) {
            llama_free(handle->context);
            handle->context = nullptr;
        }
        if (handle->model != nullptr) {
            llama_model_free(handle->model);
            handle->model = nullptr;
        }
        handle->vocab = nullptr;
    }
    delete handle;
}
