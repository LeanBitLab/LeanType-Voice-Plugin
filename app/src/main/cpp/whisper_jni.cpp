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
#include <dlfcn.h>

#define TAG "WhisperJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

static void whisper_android_log_callback(enum ggml_log_level level, const char * text, void * /* user_data */) {
    if (text == nullptr) return;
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


JNIEXPORT jlong JNICALL
Java_com_leanbitlab_leantype_voice_offline_engine_WhisperNative_init(
        JNIEnv *env,
        jobject /* this */,
        jstring model_path) {
    if (model_path == nullptr) {
        LOGE("Model path is null");
        return 0;
    }

    whisper_log_set(whisper_android_log_callback, nullptr);

    const char *path = env->GetStringUTFChars(model_path, nullptr);
    LOGI("Initializing whisper from file: %s", path);

    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;

    // without a loaded CPU backend whisper.cpp would crash the process instead of failing
    if (ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU) == nullptr) {
        LOGE("no CPU backend loaded");
        env->ReleaseStringUTFChars(model_path, path);
        return 0;
    }
    struct whisper_context *ctx = whisper_init_from_file_with_params(path, cparams);
    env->ReleaseStringUTFChars(model_path, path);

    if (ctx == nullptr) {
        LOGE("Failed to initialize whisper context from file");
        return 0;
    }

    LOGI("Whisper context initialized successfully: %p (multilingual: %d)", ctx, whisper_is_multilingual(ctx));
    return reinterpret_cast<jlong>(ctx);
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

JNIEXPORT jstring JNICALL
Java_com_leanbitlab_leantype_voice_offline_engine_WhisperNative_transcribe(
        JNIEnv *env,
        jobject /* this */,
        jlong context_ptr,
        jfloatArray pcm_data,
        jstring language,
        jint threads,
        jstring initial_prompt) {
    if (context_ptr == 0 || pcm_data == nullptr) {
        return env->NewStringUTF("");
    }

    auto *ctx = reinterpret_cast<struct whisper_context *>(context_ptr);
    jsize len = env->GetArrayLength(pcm_data);
    if (len <= 0) {
        return env->NewStringUTF("");
    }

    jfloat *samples = env->GetFloatArrayElements(pcm_data, nullptr);

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = threads > 0 ? threads : 4;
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

    const bool is_multilingual = whisper_is_multilingual(ctx) != 0;
    const char *lang_str = nullptr;
    if (language != nullptr) {
        lang_str = env->GetStringUTFChars(language, nullptr);
    }

    const char *prompt_str = nullptr;
    if (initial_prompt != nullptr) {
        prompt_str = env->GetStringUTFChars(initial_prompt, nullptr);
        if (prompt_str != nullptr && strlen(prompt_str) > 0) {
            params.initial_prompt = prompt_str;
        }
    }

    std::string active_lang = "en";
    if (!is_multilingual) {
        params.language = "en";
        params.detect_language = false;
    } else if (lang_str != nullptr && std::string(lang_str) != "auto" && std::string(lang_str).length() > 0) {
        active_lang = lang_str;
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
    int ret = run_whisper(ctx, params, samples, len, result);
    // Models not trained for a shorter window (all but the ACFT ones) sometimes repeat a sentence with it:
    // then once more with the full 30 s window
    if (ret == 0 && params.audio_ctx > 0 && has_repeated_words(result)) {
        LOGI("repetition with audio_ctx %d, again with the full window", params.audio_ctx);
        params.audio_ctx = 0;
        std::string again;
        // if the second run fails, the first result is still better than nothing
        if (run_whisper(ctx, params, samples, len, again) == 0) result = again;
    }

    if (lang_str != nullptr) {
        env->ReleaseStringUTFChars(language, lang_str);
    }
    if (prompt_str != nullptr) {
        env->ReleaseStringUTFChars(initial_prompt, prompt_str);
    }
    env->ReleaseFloatArrayElements(pcm_data, samples, JNI_ABORT);

    if (ret != 0) {
        LOGE("whisper_full failed with code: %d", ret);
        return env->NewStringUTF("");
    }
    LOGI("whisper_full result: %zu bytes", result.size());

    return env->NewStringUTF(result.c_str());
}

} // extern "C"
