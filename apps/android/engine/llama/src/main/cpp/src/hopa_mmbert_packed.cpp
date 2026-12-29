// Packed prefix-shared attention mmBERT ranker (GGUF, CPU-only).
// Ported from hopa/integrations/androidworld/scorer_server/scorer_server.cpp
// so every candidate attends to a SINGLE shared copy of (BOS + goal + hist + scr)
// plus only itself, with zero HTTP or subprocess IPC.
#include <jni.h>

#include <algorithm>
#include <cstdint>
#include <string>
#include <vector>

#include "llama.h"

namespace {

struct PackedScorerSession {
    llama_model * model = nullptr;
    llama_context * context = nullptr;
    const llama_vocab * vocab = nullptr;
    llama_token bos = 0;
    llama_token eos = 0;
    uint32_t n_seq_max = 1;
    int enc_limit = 512;
};

std::string to_string(JNIEnv * env, jstring value) {
    if (value == nullptr) return {};
    const char * chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(value, chars);
    return out;
}

std::vector<llama_token> tokenize_raw(const llama_vocab * vocab, const std::string & text) {
    std::vector<llama_token> tokens;
    if (vocab == nullptr || text.empty()) return tokens;
    const int needed = -llama_tokenize(
            vocab, text.c_str(), static_cast<int32_t>(text.size()),
            nullptr, 0, false, false);
    if (needed <= 0) return tokens;
    tokens.resize(static_cast<size_t>(needed));
    const int got = llama_tokenize(
            vocab, text.c_str(), static_cast<int32_t>(text.size()),
            tokens.data(), static_cast<int32_t>(tokens.size()), false, false);
    tokens.resize(got < 0 ? 0 : static_cast<size_t>(got));
    return tokens;
}

void set_batch_seq_id(llama_batch & batch, int32_t index, int32_t slot, llama_seq_id seq_id) {
    batch.seq_id[index][slot] = seq_id;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_hopa_mmbert_PackedMmBertScorer_nativeLoad(
        JNIEnv * env,
        jobject /* thiz */,
        jstring path,
        jint threads) {
    const std::string modelPath = to_string(env, path);
    if (modelPath.empty()) return 0;

    llama_backend_init();

    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;  // CPU-only in this phase.
    llama_model * model = llama_model_load_from_file(modelPath.c_str(), mp);
    if (model == nullptr) return 0;

    const int safeThreads = std::max(1, static_cast<int>(threads));
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = 512;
    cp.n_batch = 8192;
    cp.n_ubatch = 8192;
    cp.n_seq_max = std::min<uint32_t>(64u, static_cast<uint32_t>(llama_max_parallel_sequences()));
    cp.embeddings = true;
    cp.pooling_type = LLAMA_POOLING_TYPE_RANK;
    cp.n_threads = safeThreads;
    cp.n_threads_batch = safeThreads;

    llama_context * context = llama_init_from_model(model, cp);
    if (context == nullptr) {
        llama_model_free(model);
        return 0;
    }

    const llama_vocab * vocab = llama_model_get_vocab(model);
    auto * session = new PackedScorerSession{
            model,
            context,
            vocab,
            llama_vocab_bos(vocab),
            llama_vocab_eos(vocab),
            cp.n_seq_max,
            std::min<int>(static_cast<int>(llama_n_batch(context)),
                          static_cast<int>(llama_n_ubatch(context))),
    };
    return reinterpret_cast<jlong>(session);
}

JNIEXPORT jfloatArray JNICALL
Java_com_hopa_mmbert_PackedMmBertScorer_nativeScorePacked(
        JNIEnv * env,
        jobject /* thiz */,
        jlong handle,
        jstring goalText,
        jstring histText,
        jstring screenText,
        jobjectArray candTexts) {
    auto * session = reinterpret_cast<PackedScorerSession *>(handle);
    if (session == nullptr || candTexts == nullptr) return nullptr;

    const jsize nC = env->GetArrayLength(candTexts);
    if (nC < 2) return nullptr;

    auto goal = tokenize_raw(session->vocab, to_string(env, goalText));
    if (goal.size() > 80) goal.resize(80);
    auto hist = tokenize_raw(session->vocab, to_string(env, histText));
    auto scr = tokenize_raw(session->vocab, to_string(env, screenText));
    if (scr.size() > 192) scr.resize(192);

    std::vector<std::vector<llama_token>> cands;
    cands.reserve(static_cast<size_t>(nC));
    size_t maxCand = 0;
    for (jsize i = 0; i < nC; ++i) {
        auto item = static_cast<jstring>(env->GetObjectArrayElement(candTexts, i));
        auto tok = tokenize_raw(session->vocab, to_string(env, item));
        env->DeleteLocalRef(item);
        if (tok.size() > 77) tok.resize(77);
        std::vector<llama_token> seq;
        seq.reserve(tok.size() + 2);
        seq.push_back(session->eos);
        seq.insert(seq.end(), tok.begin(), tok.end());
        seq.push_back(session->eos);
        maxCand = std::max(maxCand, seq.size());
        cands.push_back(std::move(seq));
    }

    // Keep prefix + longest candidate inside n_ctx: trim history from the left, then screen.
    const size_t budget = 500 > maxCand ? 500 - maxCand : 0;
    std::vector<llama_token> prefix;
    prefix.reserve(1 + goal.size() + hist.size() + scr.size());
    prefix.push_back(session->bos);
    prefix.insert(prefix.end(), goal.begin(), goal.end());
    const size_t room = budget > prefix.size() ? budget - prefix.size() : 0;
    if (hist.size() + scr.size() > room) {
        const size_t histRoom = room > scr.size() ? room - scr.size() : 0;
        if (hist.size() > histRoom) {
            hist.erase(hist.begin(), hist.end() - static_cast<std::ptrdiff_t>(histRoom));
        }
        if (hist.size() + scr.size() > room) {
            scr.resize(room > hist.size() ? room - hist.size() : 0);
        }
    }
    prefix.insert(prefix.end(), hist.begin(), hist.end());
    prefix.insert(prefix.end(), scr.begin(), scr.end());

    const size_t prefixLen = prefix.size();
    std::vector<float> scores(static_cast<size_t>(nC), -1e6f);
    llama_memory_t mem = llama_get_memory(session->context);
    const bool hasEncoder = llama_model_has_encoder(session->model);

    bool ok = true;
    for (int c0 = 0; c0 < nC && ok;) {
        size_t totalTokens = prefixLen;
        int c1 = c0;
        while (c1 < nC &&
               (c1 - c0) < static_cast<int>(session->n_seq_max) &&
               static_cast<int>(totalTokens + cands[static_cast<size_t>(c1)].size()) <= session->enc_limit) {
            totalTokens += cands[static_cast<size_t>(c1)].size();
            ++c1;
        }
        if (c1 == c0) {
            ok = false;
            break;
        }
        const int k = c1 - c0;
        if (mem != nullptr) llama_memory_clear(mem, true);

        llama_batch batch = llama_batch_init(static_cast<int32_t>(totalTokens), 0, k);
        // Shared prefix: every token carries all k sequence IDs of this chunk.
        for (size_t p = 0; p < prefixLen; ++p) {
            const int32_t idx = static_cast<int32_t>(p);
            batch.token[idx] = prefix[p];
            batch.pos[idx] = static_cast<llama_pos>(p);
            batch.n_seq_id[idx] = k;
            for (int s = 0; s < k; ++s) {
                set_batch_seq_id(batch, idx, s, static_cast<llama_seq_id>(s));
            }
            batch.logits[idx] = 1;
        }
        // Candidates: each token attends only to prefix + its own sequence ID.
        size_t cursor = prefixLen;
        for (int c = 0; c < k; ++c) {
            const auto & cand = cands[static_cast<size_t>(c0 + c)];
            for (size_t j = 0; j < cand.size(); ++j) {
                const int32_t idx = static_cast<int32_t>(cursor);
                batch.token[idx] = cand[j];
                batch.pos[idx] = static_cast<llama_pos>(prefixLen + j);
                batch.n_seq_id[idx] = 1;
                set_batch_seq_id(batch, idx, 0, static_cast<llama_seq_id>(c));
                batch.logits[idx] = 1;
                ++cursor;
            }
        }
        batch.n_tokens = static_cast<int32_t>(totalTokens);

        const int rc = hasEncoder
                ? llama_encode(session->context, batch)
                : llama_decode(session->context, batch);
        llama_batch_free(batch);
        if (rc != 0) {
            ok = false;
            break;
        }
        for (int c = 0; c < k; ++c) {
            const float * emb = llama_get_embeddings_seq(session->context, c);
            if (emb == nullptr) {
                ok = false;
                break;
            }
            scores[static_cast<size_t>(c0 + c)] = emb[0];
        }
        if (mem != nullptr) llama_memory_clear(mem, true);
        c0 = c1;
    }
    if (mem != nullptr) llama_memory_clear(mem, true);
    if (!ok) return nullptr;

    jfloatArray out = env->NewFloatArray(nC);
    if (out != nullptr) {
        env->SetFloatArrayRegion(out, 0, nC, scores.data());
    }
    return out;
}

JNIEXPORT void JNICALL
Java_com_hopa_mmbert_PackedMmBertScorer_nativeFree(
        JNIEnv * /* env */,
        jobject /* thiz */,
        jlong handle) {
    auto * session = reinterpret_cast<PackedScorerSession *>(handle);
    if (session == nullptr) return;
    llama_free(session->context);
    llama_model_free(session->model);
    delete session;
}

}  // extern "C"
