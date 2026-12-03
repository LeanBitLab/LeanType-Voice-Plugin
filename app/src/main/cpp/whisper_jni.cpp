// SPDX-License-Identifier: Apache-2.0
#include <jni.h>
#include <algorithm>
#include <cstring>
#include <chrono>
#include <string>
#include <set>
#include <vector>
#include <android/log.h>
#include "whisper.h"
#include "ggml-backend.h"
#include <atomic>
#include <dlfcn.h>
#include <sched.h>
#include <unistd.h>

#define TAG "WhisperJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

static void whisper_android_log_callback(enum ggml_log_level level, const char * text, void * /* user_data */) {
    if (text == nullptr || level == GGML_LOG_LEVEL_DEBUG) return;
    int android_level = ANDROID_LOG_INFO;
    if (level == GGML_LOG_LEVEL_ERROR) android_level = ANDROID_LOG_ERROR;
    else if (level == GGML_LOG_LEVEL_WARN) android_level = ANDROID_LOG_WARN;
    else if (level == GGML_LOG_LEVEL_DEBUG) android_level = ANDROID_LOG_DEBUG;
    __android_log_print(android_level, "WhisperNativeLog", "%s", text);
}

/** Runs Whisper and puts the recognized text into [result]; returns the code of whisper_full */
static int run_whisper(whisper_context *ctx, const whisper_full_params &params, const float *samples, int len,
                       std::string &result) {
    const auto start = std::chrono::steady_clock::now();
    const int ret = whisper_full(ctx, params, samples, len);
    const long long ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - start).count();
    LOGI("whisper_full completed with code %d in %lld ms (audio_ctx %d)", ret, ms, params.audio_ctx);
    if (ret != 0) return ret;
    const int n_segments = whisper_full_n_segments(ctx);
    for (int i = 0; i < n_segments; ++i) {
        const char *text = whisper_full_get_segment_text(ctx, i);
        if (text == nullptr) continue;
        std::string s(text);
        if (s.find("[BLANK_AUDIO]") == std::string::npos && s.find("(blank audio)") == std::string::npos) {
            result += s;
        }
    }
    return 0;
}

/**
 * Whether the text repeats itself: a run of at least 3 words directly repeated ("a b c a b c"), or the same
 * 5 words twice anywhere. With the shortened window, normal Whisper models sometimes write a part twice,
 * with small differences ("Bruder" / "Bode"); 5 identical words in a row are still in both copies, while
 * people rarely say the same 5 words twice in one dictation. Ignores case and punctuation.
 */
static bool has_repeated_words(const std::string &text) {
    std::vector<std::string> words;
    std::string word;
    for (const char c : text) {
        if (c == ' ' || c == '\n' || c == '\t') {
            if (!word.empty()) { words.push_back(word); word.clear(); }
        } else if (c == '.' || c == ',' || c == '!' || c == '?' || c == ';' || c == ':' || c == '"') {
            continue;
        } else {
            word += (char) ((c >= 'A' && c <= 'Z') ? c - 'A' + 'a' : c);
        }
    }
    if (!word.empty()) words.push_back(word);
    const size_t n = words.size();
    for (size_t length = 3; length * 2 <= n; length++) {
        for (size_t i = 0; i + 2 * length <= n; i++) {
            if (std::equal(words.begin() + i, words.begin() + i + length, words.begin() + i + length)) return true;
        }
    }
    constexpr size_t SAME_WORDS = 5;
    std::set<std::string> seen;
    for (size_t i = 0; i + SAME_WORDS <= n; i++) {
        std::string key;
        for (size_t k = 0; k < SAME_WORDS; k++) key += words[i + k] + ' ';
        if (!seen.insert(key).second) return true;
    }
    return false;
}

extern "C" {

// The CPU backend is loaded at runtime, the variant that fits this CPU, from the folder of this library
JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM * /* vm */, void * /* reserved */) {
    Dl_info info;
    if (dladdr((void *) &JNI_OnLoad, &info) != 0 && info.dli_fname != nullptr) {
        std::string dir(info.dli_fname);
        dir = dir.substr(0, dir.find_last_of('/'));
        ggml_backend_load_all_from_path(dir.c_str());
        LOGI("ggml backends loaded from the library folder, %zu devices", ggml_backend_dev_count());
    } else {
        ggml_backend_load_all();
        LOGI("ggml backends loaded, %zu devices", ggml_backend_dev_count());
    }
    return JNI_VERSION_1_6;
}


/** Releases JNI resources when leaving the scope, also through an exception */
struct ScopedUtfChars {
    JNIEnv *env; jstring str; const char *chars;
    ScopedUtfChars(JNIEnv *e, jstring s) : env(e), str(s), chars(s != nullptr ? e->GetStringUTFChars(s, nullptr) : nullptr) {}
    ~ScopedUtfChars() { if (chars != nullptr) env->ReleaseStringUTFChars(str, chars); }
};
struct ScopedFloats {
    JNIEnv *env; jfloatArray array; jfloat *data;
    ScopedFloats(JNIEnv *e, jfloatArray a) : env(e), array(a), data(e->GetFloatArrayElements(a, nullptr)) {}
    ~ScopedFloats() { if (data != nullptr) env->ReleaseFloatArrayElements(array, data, JNI_ABORT); }
};

/**
 * Threads limited to the cores the process may use (at least 1): more threads than cores only wait for
 * each other, and every thread count gets its own pool that is kept, so the number of pools stays small.
 */
static int clamp_threads(int requested) {
    int cores = 0;
    cpu_set_t allowed;
    CPU_ZERO(&allowed);
    if (sched_getaffinity(getpid(), sizeof(allowed), &allowed) == 0) cores = CPU_COUNT(&allowed);
    if (cores <= 0) cores = 8;
    if (requested <= 0) requested = 4;
    return std::max(1, std::min(requested, cores));
}

/**
 * Set when the running recognition is cancelled: whisper.cpp checks it after each encoder pass and each
 * decoding step and stops, so a cancelled or overdue recognition does not hold up the next one
 */
static std::atomic<bool> g_abort{false};
static bool abort_requested(void * /* data */) { return g_abort.load(std::memory_order_relaxed); }

static jlong init_impl(JNIEnv *env, jstring model_path) {
    if (model_path == nullptr) {
        LOGE("Model path is null");
        return 0;
    }

    whisper_log_set(whisper_android_log_callback, nullptr);

    // without a loaded CPU backend whisper.cpp would crash the process instead of failing
    if (ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU) == nullptr) {
        LOGE("no CPU backend loaded");
        return 0;
    }

    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;

    ScopedUtfChars path(env, model_path);
    if (path.chars == nullptr) return 0;
    LOGI("Initializing whisper from file: %s", path.chars);
    struct whisper_context *ctx = whisper_init_from_file_with_params(path.chars, cparams);
    if (ctx == nullptr) {
        LOGE("Failed to initialize whisper context from file");
        return 0;
    }

    LOGI("Whisper context initialized successfully: %p (multilingual: %d)", ctx, whisper_is_multilingual(ctx));
    return reinterpret_cast<jlong>(ctx);
}

/** The recognized text as UTF-8 bytes: JNI's NewStringUTF only takes modified UTF-8, the model may emit other bytes */
static std::string transcribe_impl(JNIEnv *env, jlong context_ptr, jfloatArray pcm_data, jstring language,
                                   jint threads, jstring initial_prompt) {
    if (context_ptr == 0 || pcm_data == nullptr) return "";

    auto *ctx = reinterpret_cast<struct whisper_context *>(context_ptr);
    const jsize len = env->GetArrayLength(pcm_data);
    if (len <= 0) return "";

    ScopedFloats samples(env, pcm_data);
    if (samples.data == nullptr) return "";  // a Java exception is pending: no further JNI calls

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = clamp_threads(threads);
    params.single_segment = false;
    params.no_context = true;
    params.no_timestamps = true;
    params.temperature_inc = 0.0f;
    params.print_realtime = false;
    params.print_progress = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.suppress_blank = true;
    params.suppress_nst = true;
    params.abort_callback = abort_requested;
    params.abort_callback_user_data = nullptr;

    const bool is_multilingual = whisper_is_multilingual(ctx) != 0;
    ScopedUtfChars lang(env, language);
    if (language != nullptr && lang.chars == nullptr) return "";  // out of memory, exception pending
    ScopedUtfChars prompt(env, initial_prompt);
    if (initial_prompt != nullptr && prompt.chars == nullptr) return "";
    if (prompt.chars != nullptr && strlen(prompt.chars) > 0) params.initial_prompt = prompt.chars;

    std::string active_lang = "en";
    if (!is_multilingual) {
        params.language = "en";
        params.detect_language = false;
    } else if (lang.chars != nullptr && std::string(lang.chars) != "auto" && std::string(lang.chars).length() > 0) {
        active_lang = lang.chars;
        params.language = active_lang.c_str();
        params.detect_language = false;
    } else {
        params.language = "auto";
        params.detect_language = false;
    }

    // Whisper computes a 30 s window (1500 audio frames, 50 per second) even for 3 s of speech. A window
    // fitting the audio, with some room, makes the encoder several times faster. Only up to 30 s: longer
    // audio is cut into 30 s windows, all of them full.
    // Not for languages written without spaces: the repetition check below can't see repeats there.
    const float seconds = (float) len / WHISPER_SAMPLE_RATE;
    static const std::set<std::string> no_spaces = {"zh", "ja", "th", "lo", "my", "km", "bo", "yue"};
    if (seconds < 30.0f && no_spaces.count(params.language) == 0) {
        const int frames = (int) (seconds * 50.0f) + 64;
        const int audio_ctx = ((frames + 63) / 64) * 64;
        if (audio_ctx < 1500) params.audio_ctx = audio_ctx;
    }

    // only numbers, never the prompt or the text: they are what the user said
    LOGI("Starting whisper_full: %.2f s of audio, audio_ctx %d, language %s, threads %d, prompt %s",
         seconds, params.audio_ctx, params.language, params.n_threads, params.initial_prompt ? "yes" : "no");

    std::string result;
    const int ret = run_whisper(ctx, params, samples.data, len, result);
    if (ret != 0) {
        if (g_abort.load()) { LOGI("whisper_full cancelled"); return ""; }
        LOGE("whisper_full failed with code: %d", ret);
        return "";
    }
    // Models not trained for a shorter window (all but the ACFT ones) sometimes repeat a sentence with it:
    // then once more with the full 30 s window
    if (params.audio_ctx > 0 && !g_abort.load() && has_repeated_words(result)) {
        LOGI("repetition with audio_ctx %d, again with the full window", params.audio_ctx);
        params.audio_ctx = 0;
        std::string again;
        // if the second run fails, the first result is still better than nothing
        if (run_whisper(ctx, params, samples.data, len, again) == 0) result = again;
    }
    LOGI("whisper_full result: %zu bytes", result.size());
    return result;
}

// Every exception is caught here: one through JNI would end the process (e.g. a model file asking for
// more memory than there is).

JNIEXPORT jlong JNICALL
Java_com_leanbitlab_leantype_voice_offline_engine_WhisperNative_init(
        JNIEnv *env,
        jobject /* this */,
        jstring model_path) {
    try {
        return init_impl(env, model_path);
    } catch (...) {
        LOGE("loading the model failed: exception");
    }
    return 0;
}

JNIEXPORT void JNICALL
Java_com_leanbitlab_leantype_voice_offline_engine_WhisperNative_free(
        JNIEnv * /* env */,
        jobject /* this */,
        jlong context_ptr) {
    if (context_ptr != 0) {
        auto *ctx = reinterpret_cast<struct whisper_context *>(context_ptr);
        LOGI("Freeing whisper context: %p", ctx);
        whisper_free(ctx);
    }
}

/** Stops the running recognition after its current encoder pass or decoding step */
JNIEXPORT void JNICALL
Java_com_leanbitlab_leantype_voice_offline_engine_WhisperNative_abort(JNIEnv * /* env */, jobject /* this */) {
    g_abort.store(true);
}

/** Before a recognition starts: an earlier cancel must not stop it */
JNIEXPORT void JNICALL
Java_com_leanbitlab_leantype_voice_offline_engine_WhisperNative_resetAbort(JNIEnv * /* env */, jobject /* this */) {
    g_abort.store(false);
}

JNIEXPORT jbyteArray JNICALL
Java_com_leanbitlab_leantype_voice_offline_engine_WhisperNative_transcribeBytes(
        JNIEnv *env,
        jobject /* this */,
        jlong context_ptr,
        jfloatArray pcm_data,
        jstring language,
        jint threads,
        jstring initial_prompt) {
    std::string result;
    try {
        result = transcribe_impl(env, context_ptr, pcm_data, language, threads, initial_prompt);
    } catch (...) {
        LOGE("recognition failed: exception");
        result.clear();
    }
    // after a failed JNI call (out of memory) a Java exception is pending: return it as is
    if (env->ExceptionCheck()) return nullptr;
    jbyteArray bytes = env->NewByteArray((jsize) result.size());
    if (bytes != nullptr && !result.empty()) {
        env->SetByteArrayRegion(bytes, 0, (jsize) result.size(), reinterpret_cast<const jbyte *>(result.data()));
    }
    return bytes;
}

} // extern "C"
