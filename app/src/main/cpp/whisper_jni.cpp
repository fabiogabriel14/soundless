// Ponte JNI para o whisper.cpp: transcrição com tempo por palavra.
// Saída: UTF-8, uma linha de cabeçalho "lang\t<código>" seguida de
// "início_ms\tfim_ms\tconfiança\tinício_dtw_ms\ttexto" para cada palavra
// (início_dtw_ms = -1 quando o alinhamento DTW não está disponível).
#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <cstring>
#include <string>
#include <vector>
#include "whisper.h"

#define TAG "SoundlessWhisper"

namespace {

struct Ctx {
    whisper_context *w = nullptr;
    std::atomic<bool> abort{false};
};

struct Progress {
    JNIEnv *env;
    jobject listener;
    jmethodID method;
};

void on_progress(whisper_context *, whisper_state *, int p, void *ud) {
    auto *pr = static_cast<Progress *>(ud);
    if (pr && pr->listener) pr->env->CallVoidMethod(pr->listener, pr->method, (jint) p);
}

bool on_abort(void *ud) { return static_cast<Ctx *>(ud)->abort.load(); }

void quiet_log(enum ggml_log_level level, const char *text, void *) {
    if (level >= GGML_LOG_LEVEL_WARN) __android_log_print(ANDROID_LOG_WARN, TAG, "%s", text);
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_soundless_app_subtitles_Whisper_nativeInit(JNIEnv *env, jclass, jstring path, jint aheads) {
    whisper_log_set(quiet_log, nullptr);
    const char *p = env->GetStringUTFChars(path, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    if (aheads > 0) {
        // Alinhamento DTW: tempo de cada palavra bem mais preciso.
        // Não funciona com flash attention, então ela é desligada.
        cp.flash_attn = false;
        cp.dtw_token_timestamps = true;
        cp.dtw_aheads_preset = static_cast<whisper_alignment_heads_preset>(aheads);
    }
    whisper_context *w = whisper_init_from_file_with_params(p, cp);
    env->ReleaseStringUTFChars(path, p);
    if (!w) return 0;
    auto *c = new Ctx();
    c->w = w;
    return reinterpret_cast<jlong>(c);
}

JNIEXPORT void JNICALL
Java_com_soundless_app_subtitles_Whisper_nativeFree(JNIEnv *, jclass, jlong h) {
    auto *c = reinterpret_cast<Ctx *>(h);
    if (!c) return;
    whisper_free(c->w);
    delete c;
}

JNIEXPORT void JNICALL
Java_com_soundless_app_subtitles_Whisper_nativeAbort(JNIEnv *, jclass, jlong h) {
    auto *c = reinterpret_cast<Ctx *>(h);
    if (c) c->abort.store(true);
}

JNIEXPORT jbyteArray JNICALL
Java_com_soundless_app_subtitles_Whisper_nativeTranscribe(
        JNIEnv *env, jclass, jlong h, jfloatArray pcm, jstring lang, jint threads,
        jstring prompt, jobject listener) {
    auto *c = reinterpret_cast<Ctx *>(h);
    if (!c) return nullptr;
    c->abort.store(false);

    const jsize n = env->GetArrayLength(pcm);
    std::vector<float> data(n);
    env->GetFloatArrayRegion(pcm, 0, n, data.data());

    const char *l = env->GetStringUTFChars(lang, nullptr);
    std::string language(l);
    env->ReleaseStringUTFChars(lang, l);
    std::string initial;
    if (prompt) {
        const char *pp = env->GetStringUTFChars(prompt, nullptr);
        initial = pp;
        env->ReleaseStringUTFChars(prompt, pp);
    }

    whisper_full_params wp = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    wp.n_threads = threads > 0 ? threads : 4;
    wp.language = language.c_str();
    wp.detect_language = false;
    wp.translate = false;
    wp.print_progress = false;
    wp.print_realtime = false;
    wp.print_special = false;
    wp.print_timestamps = false;
    wp.token_timestamps = true;   // tempo por palavra
    wp.max_len = 1;               // um segmento por palavra...
    wp.split_on_word = true;      // ...sem quebrar palavras em pedaços
    wp.suppress_blank = true;
    wp.suppress_nst = true;       // sem "[Música]", "(risos)" etc.
    if (!initial.empty()) wp.initial_prompt = initial.c_str();

    Progress pr{env, listener, nullptr};
    if (listener) {
        jclass cls = env->GetObjectClass(listener);
        pr.method = env->GetMethodID(cls, "onProgress", "(I)V");
        wp.progress_callback = on_progress;
        wp.progress_callback_user_data = &pr;
    }
    wp.abort_callback = on_abort;
    wp.abort_callback_user_data = c;

    if (whisper_full(c->w, wp, data.data(), (int) data.size()) != 0) return nullptr;

    std::string out;
    out += "lang\t";
    out += whisper_lang_str(whisper_full_lang_id(c->w));
    out += "\n";
    const int segs = whisper_full_n_segments(c->w);
    for (int i = 0; i < segs; ++i) {
        const char *text = whisper_full_get_segment_text(c->w, i);
        if (!text || !*text) continue;
        const int64_t t0 = whisper_full_get_segment_t0(c->w, i) * 10;
        const int64_t t1 = whisper_full_get_segment_t1(c->w, i) * 10;
        float p = 0.f;
        const int nt = whisper_full_n_tokens(c->w, i);
        int counted = 0;
        int64_t dtw = -1;
        for (int k = 0; k < nt; ++k) {
            whisper_token_data td = whisper_full_get_token_data(c->w, i, k);
            if (td.id >= whisper_token_eot(c->w)) continue;  // tokens especiais
            if (dtw < 0 && td.t_dtw >= 0) dtw = td.t_dtw * 10;  // 1º token de texto = início da palavra
            p += td.p;
            counted++;
        }
        if (counted > 0) p /= (float) counted;
        std::string t(text);
        for (char &ch : t) if (ch == '\t' || ch == '\n') ch = ' ';
        out += std::to_string(t0) + "\t" + std::to_string(t1) + "\t" + std::to_string(p) + "\t" +
               std::to_string(dtw) + "\t" + t + "\n";
    }

    jbyteArray arr = env->NewByteArray((jsize) out.size());
    env->SetByteArrayRegion(arr, 0, (jsize) out.size(), reinterpret_cast<const jbyte *>(out.data()));
    return arr;
}

}  // extern "C"
