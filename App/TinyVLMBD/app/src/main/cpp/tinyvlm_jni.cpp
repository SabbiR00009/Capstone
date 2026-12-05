// TinyVLM BD — JNI bridge to llama.cpp (text) + libmtmd (Gemma 3n vision).
// Written against llama.cpp commit 1094646c1fb706b0bc7cf3569c707a173032a01d.
//
// One native engine = one model + one context + one mtmd context. The KV cache holds ONE
// conversation at a time; Kotlin (LlamaCppEngine) tells us whether to continue the cached
// conversation or to reset and re-feed the whole history (image + earlier turns).

#include <jni.h>

#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#ifdef __ANDROID__
#include <android/log.h>
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "TinyVLM-native", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "TinyVLM-native", __VA_ARGS__)
#else
#define LOGI(...) do { std::fprintf(stderr, __VA_ARGS__); std::fprintf(stderr, "\n"); } while (0)
#define LOGE(...) LOGI(__VA_ARGS__)
#endif

namespace {

enum StopReason : int { STOP_NONE = 0, STOP_EOG = 1, STOP_LIMIT = 2, STOP_CANCEL = 3, STOP_CTX_FULL = 4, STOP_ERROR = 5 };

struct Engine {
    llama_model     * model = nullptr;
    llama_context   * ctx   = nullptr;
    mtmd_context    * mctx  = nullptr;
    llama_sampler   * smpl  = nullptr;
    llama_batch_ext * batch = nullptr;
    const llama_vocab * vocab = nullptr;
    int32_t   n_batch = 512;
    llama_pos n_past  = 0;
    int       last_stop = STOP_NONE;
    int64_t   last_prompt_us = 0;
    int64_t   last_gen_us = 0;
    int32_t   last_prompt_tokens = 0;
    double    last_conf_sum = 0.0;   // sum of p(chosen token) over generated tokens
    int32_t   last_conf_n = 0;
};

// Probability of [tok] under the softmax of the last logits (same "confidence" as NB07/NB08:
// mean probability of the generated tokens, greedy decoding).
double token_prob(Engine * e, llama_token tok) {
    const float * logits = llama_get_logits_ith(e->ctx, -1);
    if (!logits) return 0.0;
    const int32_t n = llama_vocab_n_tokens(e->vocab);
    float mx = logits[0];
    for (int32_t i = 1; i < n; ++i) if (logits[i] > mx) mx = logits[i];
    double sum = 0.0;
    for (int32_t i = 0; i < n; ++i) sum += std::exp((double) logits[i] - mx);
    return std::exp((double) logits[tok] - mx) / sum;
}

std::string jstr(JNIEnv * env, jstring s) {
    if (!s) return {};
    const char * c = env->GetStringUTFChars(s, nullptr);
    // GetStringUTFChars returns *modified* UTF-8; Bangla (BMP) is identical to standard UTF-8.
    std::string out(c);
    env->ReleaseStringUTFChars(s, c);
    return out;
}

// Length of the longest prefix of buf that ends on a complete UTF-8 code point.
size_t utf8_complete_prefix(const std::string & buf) {
    const size_t n = buf.size();
    if (n == 0) return 0;
    // look back at most 3 bytes for a lead byte
    for (size_t back = 1; back <= 4 && back <= n; ++back) {
        const unsigned char c = (unsigned char) buf[n - back];
        if ((c & 0xC0) == 0x80) continue;            // continuation byte
        size_t need = 1;
        if      ((c & 0x80) == 0x00) need = 1;
        else if ((c & 0xE0) == 0xC0) need = 2;
        else if ((c & 0xF0) == 0xE0) need = 3;
        else if ((c & 0xF8) == 0xF0) need = 4;
        return back >= need ? n : n - back;          // incomplete last char → cut before it
    }
    return n; // malformed; let Kotlin's decoder replace it
}

bool decode_token(Engine * e, llama_token tok) {
    llama_batch_ext_clear(e->batch);
    const int32_t idx = llama_batch_ext_add_token(e->batch, 0, tok);
    const llama_pos pos = e->n_past;
    llama_batch_ext_set_pos(e->batch, idx, &pos);
    llama_batch_ext_set_output_logits(e->batch, idx, true);
    if (llama_process(e->ctx, LLAMA_PROCESS_TYPE_DECODE, e->batch) != 0) return false;
    e->n_past += 1;
    return true;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_example_tinyvlmbd_engine_LlamaNative_nativeLoad(JNIEnv * env, jclass,
        jstring jmodel, jstring jmmproj, jint n_threads, jint n_ctx) {
    llama_backend_init();
    auto * e = new Engine();
    const std::string model_path = jstr(env, jmodel);
    const std::string mmproj_path = jstr(env, jmmproj);

    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0;      // CPU (KleidiAI on arm64)
    mp.load_mode = LLAMA_LOAD_MODE_MMAP; // weights stay in the page cache, not the Java heap
    e->model = llama_model_load_from_file(model_path.c_str(), mp);
    if (!e->model) { LOGE("model load failed: %s", model_path.c_str()); delete e; return 0; }
    e->vocab = llama_model_get_vocab(e->model);

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = (uint32_t) n_ctx;
    cp.n_batch = (uint32_t) e->n_batch;
    cp.n_ubatch = (uint32_t) e->n_batch;
    cp.n_threads = n_threads;
    cp.n_threads_batch = n_threads;
    e->ctx = llama_init_from_model(e->model, cp);
    if (!e->ctx) { LOGE("context init failed"); llama_model_free(e->model); delete e; return 0; }

    mtmd_context_params mcp = mtmd_context_params_default();
    mcp.use_gpu = false;
    mcp.n_threads = n_threads;
    mcp.print_timings = false;
    mcp.warmup = false;
    e->mctx = mtmd_init_from_file(mmproj_path.c_str(), e->model, mcp);
    if (!e->mctx || !mtmd_support_vision(e->mctx)) {
        LOGE("mmproj load failed or has no vision: %s", mmproj_path.c_str());
        if (e->mctx) mtmd_free(e->mctx);
        llama_free(e->ctx); llama_model_free(e->model); delete e; return 0;
    }

    auto sp = llama_sampler_chain_default_params();
    e->smpl = llama_sampler_chain_init(sp);
    llama_sampler_chain_add(e->smpl, llama_sampler_init_greedy()); // greedy, like NB08 (do_sample=False)
    e->batch = llama_batch_ext_init(e->ctx);
    LOGI("loaded model=%s mmproj=%s n_ctx=%d threads=%d", model_path.c_str(), mmproj_path.c_str(), n_ctx, n_threads);
    return reinterpret_cast<jlong>(e);
}

JNIEXPORT void JNICALL
Java_com_example_tinyvlmbd_engine_LlamaNative_nativeFree(JNIEnv *, jclass, jlong h) {
    auto * e = reinterpret_cast<Engine *>(h);
    if (!e) return;
    if (e->batch) llama_batch_ext_free(e->batch);
    if (e->smpl) llama_sampler_free(e->smpl);
    if (e->mctx) mtmd_free(e->mctx);
    if (e->ctx) llama_free(e->ctx);
    if (e->model) llama_model_free(e->model);
    delete e;
}

/**
 * Evaluate [text] and generate up to [max_tokens] tokens, streaming UTF-8 pieces to
 * callback.onPiece(byte[]): Boolean (false = cancel).
 *
 * reset = true  → clear the KV cache, add BOS, and feed [text] which must contain exactly one
 *                 media marker "<__media__>" when [rgb] is given (RGB888, width × height).
 * reset = false → continue the cached conversation: [text] is appended without BOS.
 *
 * Returns the number of generated tokens, or a negative error code.
 */
JNIEXPORT jint JNICALL
Java_com_example_tinyvlmbd_engine_LlamaNative_nativeGenerate(JNIEnv * env, jclass, jlong h,
        jboolean reset, jbyteArray jrgb, jint width, jint height, jstring jtext, jint max_tokens,
        jobject callback) {
    auto * e = reinterpret_cast<Engine *>(h);
    if (!e) return -1;
    e->last_stop = STOP_ERROR;

    jclass cb_cls = env->GetObjectClass(callback);
    jmethodID on_piece = env->GetMethodID(cb_cls, "onPiece", "([B)Z");
    if (!on_piece) return -2;

    if (reset) {
        llama_memory_clear(llama_get_memory(e->ctx), true);
        e->n_past = 0;
    }

    const std::string text = jstr(env, jtext);
    mtmd_input_text in_text;
    in_text.text = text.c_str();
    in_text.text_len = text.size();
    in_text.add_special = reset;   // BOS only at the start of a conversation
    in_text.parse_special = true;  // <start_of_turn> etc. are control tokens

    mtmd_bitmap * bmp = nullptr;
    if (jrgb) {
        const jsize n = env->GetArrayLength(jrgb);
        if (n != width * height * 3) return -3;
        std::vector<unsigned char> rgb((size_t) n);
        env->GetByteArrayRegion(jrgb, 0, n, reinterpret_cast<jbyte *>(rgb.data()));
        bmp = mtmd_bitmap_init((uint32_t) width, (uint32_t) height, rgb.data());
        if (!bmp) return -4;
    }

    mtmd_input_chunks * chunks = mtmd_input_chunks_init();
    const mtmd_bitmap * bitmaps[1] = { bmp };
    const int32_t tok_res = mtmd_tokenize(e->mctx, chunks, &in_text, bmp ? bitmaps : nullptr, bmp ? 1 : 0);
    if (bmp) mtmd_bitmap_free(bmp);
    if (tok_res != 0) { mtmd_input_chunks_free(chunks); LOGE("mtmd_tokenize failed: %d", tok_res); return -5; }

    const size_t n_prompt = mtmd_helper_get_n_tokens(chunks);
    const uint32_t n_ctx = llama_n_ctx(e->ctx);
    if (e->n_past + (llama_pos) n_prompt + 8 >= (llama_pos) n_ctx) {
        mtmd_input_chunks_free(chunks);
        e->last_stop = STOP_CTX_FULL;
        return -6;
    }

    const int64_t t0 = llama_time_us();
    llama_pos new_n_past = e->n_past;
    const int32_t ev = mtmd_helper_eval_chunks(e->mctx, e->ctx, chunks, e->n_past, 0, e->n_batch, true, &new_n_past);
    mtmd_input_chunks_free(chunks);
    if (ev != 0) { LOGE("eval_chunks failed: %d", ev); return -7; }
    e->n_past = new_n_past;
    e->last_prompt_tokens = (int32_t) n_prompt;
    const int64_t t1 = llama_time_us();
    e->last_prompt_us = t1 - t0;

    std::string pending;
    int generated = 0;
    e->last_conf_sum = 0.0; e->last_conf_n = 0;
    e->last_stop = STOP_LIMIT;
    for (; generated < max_tokens; ++generated) {
        const llama_token tok = llama_sampler_sample(e->smpl, e->ctx, -1);
        e->last_conf_sum += token_prob(e, tok);   // includes the end-of-turn token, as NB07 did
        e->last_conf_n += 1;
        if (llama_vocab_is_eog(e->vocab, tok)) { e->last_stop = STOP_EOG; break; }

        char buf[256];
        const int n = llama_token_to_piece(e->vocab, tok, buf, sizeof(buf), 0, /*special*/ false);
        if (n > 0) pending.append(buf, (size_t) n);

        const size_t ok = utf8_complete_prefix(pending);
        if (ok > 0) {
            jbyteArray arr = env->NewByteArray((jsize) ok);
            env->SetByteArrayRegion(arr, 0, (jsize) ok, reinterpret_cast<const jbyte *>(pending.data()));
            const jboolean go = env->CallBooleanMethod(callback, on_piece, arr);
            env->DeleteLocalRef(arr);
            pending.erase(0, ok);
            if (env->ExceptionCheck() || !go) { e->last_stop = STOP_CANCEL; ++generated; break; }
        }

        if (e->n_past + 1 >= (llama_pos) n_ctx) { e->last_stop = STOP_CTX_FULL; ++generated; break; }
        if (!decode_token(e, tok)) { e->last_stop = STOP_ERROR; ++generated; break; }
    }
    if (!pending.empty() && e->last_stop != STOP_CANCEL) {
        jbyteArray arr = env->NewByteArray((jsize) pending.size());
        env->SetByteArrayRegion(arr, 0, (jsize) pending.size(), reinterpret_cast<const jbyte *>(pending.data()));
        env->CallBooleanMethod(callback, on_piece, arr);
        env->DeleteLocalRef(arr);
    }
    e->last_gen_us = llama_time_us() - t1;
    return generated;
}

/** [lastStopReason, promptTokens, promptMillis, genMillis, meanTokenProb×1e6] of the last nativeGenerate call. */
JNIEXPORT jintArray JNICALL
Java_com_example_tinyvlmbd_engine_LlamaNative_nativeLastStats(JNIEnv * env, jclass, jlong h) {
    auto * e = reinterpret_cast<Engine *>(h);
    jint v[5] = {0, 0, 0, 0, -1};
    if (e) {
        v[0] = e->last_stop;
        v[1] = e->last_prompt_tokens;
        v[2] = (jint) (e->last_prompt_us / 1000);
        v[3] = (jint) (e->last_gen_us / 1000);
        v[4] = e->last_conf_n > 0 ? (jint) std::lround(1e6 * e->last_conf_sum / e->last_conf_n) : -1;
    }
    jintArray out = env->NewIntArray(5);
    env->SetIntArrayRegion(out, 0, 5, v);
    return out;
}

} // extern "C"
