#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <mutex>
#include <string>
#include <vector>
#include <unistd.h>
#include <stdio.h>
#include <string.h>

#include "llama.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "ctrl_llama", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "ctrl_llama", __VA_ARGS__)

static std::mutex g_mutex;
static llama_model * g_model = nullptr;
static llama_context * g_ctx = nullptr;
static std::atomic<bool> g_stop{false};
static bool g_backend_ready = false;

static long read_rss_bytes() {
    FILE * f = fopen("/proc/self/statm", "r");
    if (!f) return 0;
    long pages = 0;
    long rss = 0;
    if (fscanf(f, "%ld %ld", &pages, &rss) != 2) {
        fclose(f);
        return 0;
    }
    fclose(f);
    return rss * sysconf(_SC_PAGESIZE);
}

static void unload_locked() {
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_dev_sevin_ctrl_inference_LlamaNative_nativeInit(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_backend_ready) {
        llama_backend_init();
        g_backend_ready = true;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_sevin_ctrl_inference_LlamaNative_nativeLoad(
        JNIEnv * env, jobject, jstring jpath, jint nCtx, jint nThreads, jint nGpuLayers) {
    const char * path = env->GetStringUTFChars(jpath, nullptr);
    std::lock_guard<std::mutex> lock(g_mutex);
    unload_locked();
    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = nGpuLayers;
    g_model = llama_model_load_from_file(path, mparams);
    env->ReleaseStringUTFChars(jpath, path);
    if (!g_model) {
        LOGE("failed to load model");
        return JNI_FALSE;
    }
    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = nCtx > 0 ? (uint32_t) nCtx : 2048;
    cparams.n_threads = nThreads > 0 ? nThreads : 4;
    cparams.n_threads_batch = cparams.n_threads;
    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) {
        llama_model_free(g_model);
        g_model = nullptr;
        LOGE("failed to create context");
        return JNI_FALSE;
    }
    LOGI("model loaded ctx=%u threads=%d gpu_layers=%d", cparams.n_ctx, cparams.n_threads, nGpuLayers);
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_sevin_ctrl_inference_LlamaNative_nativeUnload(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    unload_locked();
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_sevin_ctrl_inference_LlamaNative_nativeIsLoaded(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return g_model && g_ctx ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_sevin_ctrl_inference_LlamaNative_nativeStop(JNIEnv *, jobject) {
    g_stop.store(true);
}

extern "C" JNIEXPORT jlong JNICALL
Java_dev_sevin_ctrl_inference_LlamaNative_nativeRssBytes(JNIEnv *, jobject) {
    return (jlong) read_rss_bytes();
}

extern "C" JNIEXPORT jstring JNICALL
Java_dev_sevin_ctrl_inference_LlamaNative_nativeGenerate(
        JNIEnv * env, jobject, jstring jprompt, jstring jgrammar,
        jint maxTokens, jfloat temperature, jobject callback) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx) {
        return env->NewStringUTF("");
    }
    g_stop.store(false);

    const char * prompt = env->GetStringUTFChars(jprompt, nullptr);
    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    const int n_prompt_max = (int) strlen(prompt) + 8;
    std::vector<llama_token> tokens(n_prompt_max);
    int n_tokens = llama_tokenize(vocab, prompt, (int32_t) strlen(prompt),
                                  tokens.data(), (int32_t) tokens.size(), true, true);
    env->ReleaseStringUTFChars(jprompt, prompt);
    if (n_tokens < 0) {
        tokens.resize(-n_tokens);
        // retry omitted; fail closed
        return env->NewStringUTF("");
    }
    tokens.resize(n_tokens);

    llama_memory_clear(llama_get_memory(g_ctx), true);

    llama_batch_ext * batch = llama_batch_ext_init(g_ctx);
    for (int i = 0; i < n_tokens; ++i) {
        int idx = llama_batch_ext_add_token(batch, 0, tokens[i]);
        if (idx < 0) break;
        llama_pos pos = i;
        llama_batch_ext_set_pos(batch, idx, &pos);
        llama_batch_ext_set_output_logits(batch, idx, i == n_tokens - 1);
    }
    if (llama_process(g_ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
        llama_batch_ext_free(batch);
        return env->NewStringUTF("");
    }

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    if (jgrammar) {
        const char * grammar = env->GetStringUTFChars(jgrammar, nullptr);
        if (grammar && grammar[0]) {
            llama_sampler * grm = llama_sampler_init_grammar(vocab, grammar, "root");
            if (grm) llama_sampler_chain_add(smpl, grm);
        }
        env->ReleaseStringUTFChars(jgrammar, grammar);
    }
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature > 0 ? temperature : 0.2f));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    jclass cbClass = env->GetObjectClass(callback);
    jmethodID onToken = env->GetMethodID(cbClass, "onToken", "(Ljava/lang/String;)V");

    std::string out;
    llama_pos n_past = n_tokens;
    const int limit = maxTokens > 0 ? maxTokens : 256;
    for (int i = 0; i < limit; ++i) {
        if (g_stop.load()) break;
        llama_token tok = llama_sampler_sample(smpl, g_ctx, -1);
        if (llama_vocab_is_eog(vocab, tok)) break;
        char piece[256];
        int n = llama_token_to_piece(vocab, tok, piece, sizeof(piece), 0, false);
        if (n > 0) {
            std::string chunk(piece, piece + n);
            out += chunk;
            if (onToken) {
                jstring jchunk = env->NewStringUTF(chunk.c_str());
                env->CallVoidMethod(callback, onToken, jchunk);
                env->DeleteLocalRef(jchunk);
            }
        }
        llama_batch_ext_clear(batch);
        int idx = llama_batch_ext_add_token(batch, 0, tok);
        llama_batch_ext_set_pos(batch, idx, &n_past);
        llama_batch_ext_set_output_logits(batch, idx, true);
        n_past += 1;
        if (llama_process(g_ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) break;
    }

    llama_sampler_free(smpl);
    llama_batch_ext_free(batch);
    return env->NewStringUTF(out.c_str());
}
