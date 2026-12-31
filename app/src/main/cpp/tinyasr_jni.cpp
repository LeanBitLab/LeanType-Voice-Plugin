// SPDX-License-Identifier: Apache-2.0
#include <jni.h>
#include <sched.h>
#include <atomic>
#include <cstdio>
#include <string>
#include <android/log.h>
#include "tinyasr.h"

#define TAG "TinyAsrJNI"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

// set by abortTranscribe() from the cancelling thread, read between two pieces of the recording
static std::atomic<bool> g_abort{false};

// Moves this thread to the fastest cores and returns their number, 0 if unknown. A step waits for its slowest thread,
// so slow cores in the mix make it slower (see tinyasr.h).
static int pin_to_big_cores() {
    int capacity[CPU_SETSIZE], count = 0, max = 0, big = 0;
    for (; count < CPU_SETSIZE; count++) {
        char path[64];
        snprintf(path, sizeof path, "/sys/devices/system/cpu/cpu%d/cpu_capacity", count);
        FILE *file = fopen(path, "r");
        if (file == nullptr) break;
        if (fscanf(file, "%d", &capacity[count]) != 1) capacity[count] = 0;
        fclose(file);
        if (capacity[count] > max) max = capacity[count];
    }
    if (max == 0) return 0;
    cpu_set_t set;
    CPU_ZERO(&set);
    for (int i = 0; i < count; i++) {
        if (capacity[i] * 10 >= max * 9) {
            CPU_SET(i, &set);
            big++;
        }
    }
    return sched_setaffinity(0, sizeof set, &set) == 0 ? big : 0;
}

// as bytes: NewStringUTF wants modified UTF-8 and aborts on characters outside the BMP
static jbyteArray to_bytes(JNIEnv *env, const std::string &text) {
    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(text.size()));
    if (bytes != nullptr) {
        env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(text.size()), reinterpret_cast<const jbyte *>(text.data()));
    }
    return bytes;
}

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_leanbitlab_leantype_voice_offline_engine_TinyAsrNative_init(
        JNIEnv *env, jobject /* this */, jstring model_path, jstring vad_path) {
    const char *model = env->GetStringUTFChars(model_path, nullptr);
    const char *vad = env->GetStringUTFChars(vad_path, nullptr);
    char err[256] = "";
    tinyasr_models *models = tinyasr_load_file(model, vad, err, sizeof err);
    env->ReleaseStringUTFChars(model_path, model);
    env->ReleaseStringUTFChars(vad_path, vad);
    if (models == nullptr) LOGE("Failed to load the model: %s", err);
    return reinterpret_cast<jlong>(models);
}

JNIEXPORT void JNICALL
Java_com_leanbitlab_leantype_voice_offline_engine_TinyAsrNative_free(JNIEnv * /* env */, jobject /* this */, jlong models) {
    tinyasr_free(reinterpret_cast<tinyasr_models *>(models));
}

JNIEXPORT jbyteArray JNICALL
Java_com_leanbitlab_leantype_voice_offline_engine_TinyAsrNative_languages(JNIEnv *env, jobject /* this */, jlong models) {
    auto *m = reinterpret_cast<tinyasr_models *>(models);
    std::string codes;
    for (uint32_t i = 0; i < tinyasr_lang_count(m); i++) {
        if (i > 0) codes += ',';
        codes += tinyasr_lang(m, i);
    }
    return to_bytes(env, codes);
}

JNIEXPORT jbyteArray JNICALL
Java_com_leanbitlab_leantype_voice_offline_engine_TinyAsrNative_transcribe(
        JNIEnv *env, jobject /* this */, jlong models, jfloatArray pcm_data, jstring language, jint threads, jbyteArray context) {
    g_abort.store(false);
    auto *m = reinterpret_cast<tinyasr_models *>(models);

    // the thread also runs Whisper, which uses all cores: put it back at the end
    cpu_set_t before;
    const bool restore = sched_getaffinity(0, sizeof before, &before) == 0;
    const int big = pin_to_big_cores();
    tinyasr_set_threads(m, big > 0 && big < threads ? big : threads);

    const char *lang = env->GetStringUTFChars(language, nullptr);
    char err[256] = "";
    tinyasr_file *file = tinyasr_file_new(m, lang, 0, err, sizeof err);
    env->ReleaseStringUTFChars(language, lang);

    // one JSON array of words per line
    std::string result;
    if (file == nullptr) {
        LOGE("Failed to start: %s", err);
    } else {
        // makes these words more likely; the array is UTF-8 without a final 0
        if (context != nullptr) {
            std::string words(env->GetArrayLength(context), '\0');
            env->GetByteArrayRegion(context, 0, static_cast<jsize>(words.size()), reinterpret_cast<jbyte *>(&words[0]));
            tinyasr_file_set_context(file, words.c_str(), nullptr, nullptr, 0);
        }
        jfloat *samples = env->GetFloatArrayElements(pcm_data, nullptr);
        tinyasr_file_push(file, samples, env->GetArrayLength(pcm_data));
        env->ReleaseFloatArrayElements(pcm_data, samples, JNI_ABORT);
        tinyasr_file_finish(file);
        while (!g_abort.load()) {
            const char *words = tinyasr_file_next(file);
            if (words == nullptr) break;
            result += words;
            result += '\n';
        }
        tinyasr_file_free(file);
    }
    if (restore) sched_setaffinity(0, sizeof before, &before);
    return file == nullptr ? nullptr : to_bytes(env, result);
}

JNIEXPORT void JNICALL
Java_com_leanbitlab_leantype_voice_offline_engine_TinyAsrNative_abortTranscribe(JNIEnv * /* env */, jobject /* this */) {
    g_abort.store(true);
}

} // extern "C"
