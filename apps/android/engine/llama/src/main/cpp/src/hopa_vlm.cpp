// In-process multimodal VLM engine (GGUF + mmproj via llama.cpp mtmd, CPU-only).
// Accepts raw JPEG/PNG byte arrays directly over JNI: zero HTTP, zero base64.
// Supports text-only calls (empty images array) for ParamExtractor reuse on the
// same lazy-loaded model handle.
#include <jni.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <string>
#include <vector>

#ifdef __ANDROID__
#include <android/log.h>
#define VLM_LOGI(...) __android_log_print(ANDROID_LOG_INFO, "HopaVlmNative", __VA_ARGS__)
#define VLM_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "HopaVlmNative", __VA_ARGS__)
#else
#define VLM_LOGI(...) ((void)0)
#define VLM_LOGE(...) ((void)0)
#endif

#include "llama.h"
#ifdef HOPA_HAS_MTMD
#include "mtmd.h"
#include "mtmd-helper.h"
#endif

namespace {

struct VlmSession {
    llama_model * model = nullptr;
    llama_context * context = nullptr;
    const llama_vocab * vocab = nullptr;
#ifdef HOPA_HAS_MTMD
    mtmd_context * mtmd = nullptr;
#endif
};

std::atomic<bool> g_vlm_cancel{false};

std::string to_string(JNIEnv * env, jstring value) {
    if (value == nullptr) return {};
    const char * chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(value, chars);
    return out;
}

std::vector<llama_token> tokenize_prompt(
        const llama_vocab * vocab,
        const std::string & text,
        bool addSpecial) {
    if (vocab == nullptr || text.empty()) return {};
    int32_t cap = static_cast<int32_t>(text.size()) + 16;
    std::vector<llama_token> tokens(static_cast<size_t>(cap));
    int32_t n = llama_tokenize(
            vocab, text.c_str(), static_cast<int32_t>(text.size()),
            tokens.data(), cap, addSpecial, true);
    if (n < 0) {
        cap = -n;
        tokens.resize(static_cast<size_t>(cap));
        n = llama_tokenize(
                vocab, text.c_str(), static_cast<int32_t>(text.size()),
                tokens.data(), cap, addSpecial, true);
    }
    if (n <= 0) return {};
    tokens.resize(static_cast<size_t>(n));
    return tokens;
}

llama_sampler * build_sampler(
        const llama_vocab * vocab,
        const std::string & grammarText,
        float temperature,
        float topP,
        int topK,
        float repeatPenalty) {
    llama_sampler * chain = llama_sampler_chain_init(llama_sampler_chain_default_params());
    if (repeatPenalty > 1.0f) {
        llama_sampler_chain_add(
                chain,
                llama_sampler_init_penalties(
                        llama_vocab_n_tokens(vocab), 64, repeatPenalty, 0.0f, 0.0f));
    }
    if (!grammarText.empty()) {
        llama_sampler * constrained = llama_sampler_init_grammar(vocab, grammarText.c_str(), "root");
        if (constrained != nullptr) llama_sampler_chain_add(chain, constrained);
    }
    if (topK > 0) llama_sampler_chain_add(chain, llama_sampler_init_top_k(topK));
    llama_sampler_chain_add(chain, llama_sampler_init_top_p(topP, 1));
    llama_sampler_chain_add(chain, llama_sampler_init_min_p(0.05f, 1));
    if (temperature > 0.0f) {
        llama_sampler_chain_add(chain, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(chain, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    } else {
        llama_sampler_chain_add(chain, llama_sampler_init_greedy());
    }
    return chain;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_hopa_engine_llama_LlamaVlmEngine_nativeVlmLoad(
        JNIEnv * env,
        jobject /* thiz */,
        jstring modelPathJ,
        jstring mmprojPathJ,
        jint contextTokens,
        jint threads,
        jint imageMaxTokens) {
    const std::string modelPath = to_string(env, modelPathJ);
    const std::string mmprojPath = to_string(env, mmprojPathJ);
    if (modelPath.empty()) return 0;

    llama_backend_init();

    const int safeThreads = std::max(1, static_cast<int>(threads));
    const auto t0 = std::chrono::steady_clock::now();
    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;  // CPU-only in this phase.
    llama_model * model = llama_model_load_from_file(modelPath.c_str(), mp);
    if (model == nullptr) {
        VLM_LOGE("model load failed: %s", modelPath.c_str());
        return 0;
    }
    const auto t1 = std::chrono::steady_clock::now();

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = static_cast<uint32_t>(std::max(1024, static_cast<int>(contextTokens)));
    cp.n_batch = 512;
    cp.n_threads = safeThreads;
    cp.n_threads_batch = safeThreads;
    llama_context * context = llama_init_from_model(model, cp);
    if (context == nullptr) {
        VLM_LOGE("context init failed");
        llama_model_free(model);
        return 0;
    }
    const auto t2 = std::chrono::steady_clock::now();

    auto * session = new VlmSession{model, context, llama_model_get_vocab(model)};
#ifdef HOPA_HAS_MTMD
    if (!mmprojPath.empty()) {
        mtmd_context_params vp = mtmd_context_params_default();
        vp.use_gpu = false;  // CPU-only in this phase.
        vp.n_threads = safeThreads;
        vp.print_timings = false;
        vp.warmup = false;  // Avoid slow 1472x1472 CPU warmup on lazy load.
        if (imageMaxTokens > 0) {
            vp.image_max_tokens = static_cast<int>(imageMaxTokens);
        }
        session->mtmd = mtmd_init_from_file(mmprojPath.c_str(), model, vp);
        if (session->mtmd == nullptr) {
            VLM_LOGE("mtmd init failed: %s", mmprojPath.c_str());
            llama_free(context);
            llama_model_free(model);
            delete session;
            return 0;
        }
    }
#endif
    const auto t3 = std::chrono::steady_clock::now();
    const auto ms = [](auto a, auto b) {
        return std::chrono::duration_cast<std::chrono::milliseconds>(b - a).count();
    };
    VLM_LOGI("loaded threads=%d ctx=%d imgMaxTok=%d modelMs=%lld ctxMs=%lld mtmdMs=%lld",
             safeThreads, static_cast<int>(cp.n_ctx), static_cast<int>(imageMaxTokens),
             static_cast<long long>(ms(t0, t1)),
             static_cast<long long>(ms(t1, t2)),
             static_cast<long long>(ms(t2, t3)));
    return reinterpret_cast<jlong>(session);
}

JNIEXPORT void JNICALL
Java_com_hopa_engine_llama_LlamaVlmEngine_nativeVlmFree(
        JNIEnv * /* env */,
        jobject /* thiz */,
        jlong handle) {
    auto * session = reinterpret_cast<VlmSession *>(handle);
    if (session == nullptr) return;
#ifdef HOPA_HAS_MTMD
    if (session->mtmd != nullptr) mtmd_free(session->mtmd);
#endif
    llama_free(session->context);
    llama_model_free(session->model);
    delete session;
}

JNIEXPORT void JNICALL
Java_com_hopa_engine_llama_LlamaVlmEngine_nativeVlmCancel(
        JNIEnv * /* env */,
        jobject /* thiz */) {
    g_vlm_cancel.store(true);
}

JNIEXPORT jboolean JNICALL
Java_com_hopa_engine_llama_LlamaVlmEngine_nativeHasVisionSupport(
        JNIEnv * /* env */,
        jobject /* thiz */) {
#ifdef HOPA_HAS_MTMD
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jstring JNICALL
Java_com_hopa_engine_llama_LlamaVlmEngine_nativeVlmComplete(
        JNIEnv * env,
        jobject /* thiz */,
        jlong handle,
        jstring promptJ,
        jobjectArray imagesJ,
        jint maxTokens,
        jstring grammarJ,
        jfloat temperature,
        jfloat topP,
        jint topK,
        jfloat repeatPenalty,
        jobject sink) {
    auto * session = reinterpret_cast<VlmSession *>(handle);
    if (session == nullptr) return nullptr;

    g_vlm_cancel.store(false);
    llama_memory_clear(llama_get_memory(session->context), true);

    const std::string prompt = to_string(env, promptJ);
    if (prompt.empty()) return env->NewStringUTF("");
    const std::string grammarText = to_string(env, grammarJ);
    const jsize imageCount = imagesJ != nullptr ? env->GetArrayLength(imagesJ) : 0;
    const auto tStart = std::chrono::steady_clock::now();
    const auto ms = [](auto a, auto b) {
        return std::chrono::duration_cast<std::chrono::milliseconds>(b - a).count();
    };
    VLM_LOGI("complete start imgs=%d promptLen=%zu maxTok=%d",
             static_cast<int>(imageCount), prompt.size(), static_cast<int>(maxTokens));

    bool prefillOk = true;
#ifdef HOPA_HAS_MTMD
    if (imageCount > 0) {
        if (session->mtmd == nullptr) return nullptr;
        std::vector<mtmd_bitmap *> bitmaps;
        bitmaps.reserve(static_cast<size_t>(imageCount));
        for (jsize i = 0; i < imageCount; ++i) {
            auto arr = static_cast<jbyteArray>(env->GetObjectArrayElement(imagesJ, i));
            if (arr == nullptr) continue;
            const jsize len = env->GetArrayLength(arr);
            jbyte * raw = env->GetByteArrayElements(arr, nullptr);
            if (raw != nullptr && len > 0) {
                mtmd_helper_bitmap_wrapper wrap = mtmd_helper_bitmap_init_from_buf(
                        session->mtmd,
                        reinterpret_cast<const unsigned char *>(raw),
                        static_cast<size_t>(len),
                        false,
                        mtmd_helper_init_opt_default());
                if (wrap.bitmap != nullptr) bitmaps.push_back(wrap.bitmap);
                VLM_LOGI("bitmap[%d] bytes=%d ok=%d", static_cast<int>(i), static_cast<int>(len), wrap.bitmap != nullptr ? 1 : 0);
            }
            if (raw != nullptr) env->ReleaseByteArrayElements(arr, raw, JNI_ABORT);
            env->DeleteLocalRef(arr);
        }
        const auto tBmp = std::chrono::steady_clock::now();
        std::vector<const mtmd_bitmap *> constBitmaps(bitmaps.begin(), bitmaps.end());
        mtmd_input_chunks * chunks = mtmd_input_chunks_init();
        mtmd_input_text inputText{prompt.c_str(), prompt.size(), true, true};
        const int32_t tokRc = mtmd_tokenize(
                session->mtmd, chunks, &inputText,
                constBitmaps.data(), constBitmaps.size());
        const auto tTok = std::chrono::steady_clock::now();
        VLM_LOGI("mtmd_tokenize rc=%d bmpMs=%lld tokMs=%lld",
                 static_cast<int>(tokRc),
                 static_cast<long long>(ms(tStart, tBmp)),
                 static_cast<long long>(ms(tBmp, tTok)));
        llama_pos nPast = 0;
        if (tokRc == 0) {
            prefillOk = mtmd_helper_eval_chunks(
                    session->mtmd, session->context, chunks,
                    nPast, 0, 512, true, &nPast) == 0;
        } else {
            prefillOk = false;
        }
        const auto tEval = std::chrono::steady_clock::now();
        VLM_LOGI("mtmd_eval ok=%d nPast=%d evalMs=%lld",
                 prefillOk ? 1 : 0, static_cast<int>(nPast),
                 static_cast<long long>(ms(tTok, tEval)));
        mtmd_input_chunks_free(chunks);
        for (mtmd_bitmap * bmp : bitmaps) mtmd_bitmap_free(bmp);
    } else
#else
    if (imageCount > 0) {
        return nullptr;  // Built without mtmd support.
    }
#endif
    {
        auto tokens = tokenize_prompt(session->vocab, prompt, true);
        if (tokens.empty()) return env->NewStringUTF("");
        const int32_t ctxLimit = static_cast<int32_t>(llama_n_ctx(session->context));
        const int32_t keep = ctxLimit - maxTokens - 64;
        if (keep <= 0) return env->NewStringUTF("");
        if (static_cast<int32_t>(tokens.size()) > keep) {
            tokens.erase(tokens.begin(), tokens.end() - keep);
        }
        for (int32_t off = 0; off < static_cast<int32_t>(tokens.size()); off += 512) {
            const int32_t sz = std::min<int32_t>(512, static_cast<int32_t>(tokens.size()) - off);
            llama_batch batch = llama_batch_get_one(tokens.data() + off, sz);
            if (llama_decode(session->context, batch) != 0) {
                prefillOk = false;
                break;
            }
        }
    }
    if (!prefillOk) return nullptr;

    jclass sinkClass = nullptr;
    jmethodID sinkMethod = nullptr;
    if (sink != nullptr) {
        sinkClass = env->GetObjectClass(sink);
        sinkMethod = env->GetMethodID(sinkClass, "onToken", "(Ljava/lang/String;)V");
    }

    const auto tDecStart = std::chrono::steady_clock::now();
    llama_sampler * chain = build_sampler(
            session->vocab, grammarText, temperature, topP, topK, repeatPenalty);
    std::string out;
    int32_t genCount = 0;
    for (int32_t gen = 0; gen < maxTokens && !g_vlm_cancel.load(); ++gen) {
        llama_token tok = llama_sampler_sample(chain, session->context, -1);
        if (llama_vocab_is_eog(session->vocab, tok)) break;
        ++genCount;
        char piece[256];
        const int32_t len = llama_token_to_piece(session->vocab, tok, piece, sizeof(piece), 0, true);
        if (len > 0) {
            out.append(piece, static_cast<size_t>(len));
            if (sink != nullptr && sinkMethod != nullptr) {
                jstring chunk = env->NewStringUTF(std::string(piece, static_cast<size_t>(len)).c_str());
                env->CallVoidMethod(sink, sinkMethod, chunk);
                env->DeleteLocalRef(chunk);
            }
        }
        llama_batch next = llama_batch_get_one(&tok, 1);
        if (llama_decode(session->context, next) != 0) break;
    }

    llama_sampler_free(chain);
    if (sinkClass != nullptr) env->DeleteLocalRef(sinkClass);
    const auto tEnd = std::chrono::steady_clock::now();
    VLM_LOGI("complete done genTok=%d decMs=%lld totalMs=%lld outLen=%zu",
             static_cast<int>(genCount),
             static_cast<long long>(ms(tDecStart, tEnd)),
             static_cast<long long>(ms(tStart, tEnd)),
             out.size());
    return env->NewStringUTF(out.c_str());
}

}  // extern "C"
