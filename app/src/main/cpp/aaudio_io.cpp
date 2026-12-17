// Motorul rapid: AAudio (Android 8+), cu fluxuri „low latency” și, dacă se poate, acces exclusiv (MMAP).
// Procesarea vocii rămâne în Kotlin; aici doar citim din microfon și scriem în ieșire, blocant.
#include <jni.h>
#include <aaudio/AAudio.h>
#include <android/log.h>
#include <cstdio>
#include <cstring>

#define TAG "KaraokeAAudio"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

struct Duplex {
    AAudioStream *in = nullptr;
    AAudioStream *out = nullptr;
};

static AAudioStream *openStream(bool input, int32_t rate, int32_t deviceId, bool exclusive) {
    AAudioStreamBuilder *b = nullptr;
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK) return nullptr;
    AAudioStreamBuilder_setDirection(b, input ? AAUDIO_DIRECTION_INPUT : AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setPerformanceMode(b, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    AAudioStreamBuilder_setSharingMode(b, exclusive ? AAUDIO_SHARING_MODE_EXCLUSIVE : AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setChannelCount(b, 1);
    AAudioStreamBuilder_setSampleRate(b, rate);
    if (deviceId != 0) AAudioStreamBuilder_setDeviceId(b, deviceId);
    if (input) {
        if (__builtin_available(android 28, *)) {
            AAudioStreamBuilder_setInputPreset(b, AAUDIO_INPUT_PRESET_VOICE_PERFORMANCE);
        }
    } else {
        if (__builtin_available(android 28, *)) {
            AAudioStreamBuilder_setUsage(b, AAUDIO_USAGE_MEDIA);
            AAudioStreamBuilder_setContentType(b, AAUDIO_CONTENT_TYPE_MUSIC);
        }
    }
    AAudioStream *s = nullptr;
    aaudio_result_t r = AAudioStreamBuilder_openStream(b, &s);
    AAudioStreamBuilder_delete(b);
    if (r != AAUDIO_OK) {
        LOGE("open %s failed: %s", input ? "input" : "output", AAudio_convertResultToText(r));
        return nullptr;
    }
    return s;
}

static void closeAll(Duplex *d) {
    if (d->in) { AAudioStream_requestStop(d->in); AAudioStream_close(d->in); d->in = nullptr; }
    if (d->out) { AAudioStream_requestStop(d->out); AAudioStream_close(d->out); d->out = nullptr; }
}

extern "C" {

JNIEXPORT jlong JNICALL
Java_ro_karaoke_mic_FastIo_nativeOpen(JNIEnv *, jclass, jint rate, jint inDev, jint outDev, jint bursts) {
    auto *d = new Duplex();
    d->out = openStream(false, rate, outDev, true);
    if (!d->out) d->out = openStream(false, rate, outDev, false);
    // microfonul pe aceeași frecvență ca ieșirea
    int32_t realRate = d->out ? AAudioStream_getSampleRate(d->out) : rate;
    d->in = openStream(true, realRate, inDev, true);
    if (!d->in) d->in = openStream(true, realRate, inDev, false);
    if (!d->in || !d->out || AAudioStream_getSampleRate(d->in) != realRate) {
        closeAll(d);
        delete d;
        return 0;
    }
    int32_t burst = AAudioStream_getFramesPerBurst(d->out);
    AAudioStream_setBufferSizeInFrames(d->out, burst * (bursts < 1 ? 1 : bursts));
    if (AAudioStream_requestStart(d->in) != AAUDIO_OK || AAudioStream_requestStart(d->out) != AAUDIO_OK) {
        closeAll(d);
        delete d;
        return 0;
    }
    return reinterpret_cast<jlong>(d);
}

JNIEXPORT jint JNICALL
Java_ro_karaoke_mic_FastIo_nativeRead(JNIEnv *env, jclass, jlong h, jshortArray arr, jint n) {
    auto *d = reinterpret_cast<Duplex *>(h);
    jshort *p = env->GetShortArrayElements(arr, nullptr);
    aaudio_result_t r = AAudioStream_read(d->in, p, n, 200LL * 1000000LL);
    env->ReleaseShortArrayElements(arr, p, 0);
    return r;
}

JNIEXPORT jint JNICALL
Java_ro_karaoke_mic_FastIo_nativeWrite(JNIEnv *env, jclass, jlong h, jshortArray arr, jint n) {
    auto *d = reinterpret_cast<Duplex *>(h);
    jshort *p = env->GetShortArrayElements(arr, nullptr);
    aaudio_result_t r = AAudioStream_write(d->out, p, n, 200LL * 1000000LL);
    env->ReleaseShortArrayElements(arr, p, JNI_ABORT);
    return r;
}

/** [rata, bloc, buffer ieșire, id microfon, id ieșire, exclusiv in, exclusiv out, underrun-uri, capacitate] */
JNIEXPORT jintArray JNICALL
Java_ro_karaoke_mic_FastIo_nativeInfo(JNIEnv *env, jclass, jlong h) {
    auto *d = reinterpret_cast<Duplex *>(h);
    jint v[9];
    v[0] = AAudioStream_getSampleRate(d->out);
    v[1] = AAudioStream_getFramesPerBurst(d->out);
    v[2] = AAudioStream_getBufferSizeInFrames(d->out);
    v[3] = AAudioStream_getDeviceId(d->in);
    v[4] = AAudioStream_getDeviceId(d->out);
    v[5] = AAudioStream_getSharingMode(d->in) == AAUDIO_SHARING_MODE_EXCLUSIVE ? 1 : 0;
    v[6] = AAudioStream_getSharingMode(d->out) == AAUDIO_SHARING_MODE_EXCLUSIVE ? 1 : 0;
    v[7] = AAudioStream_getXRunCount(d->out);
    v[8] = AAudioStream_getBufferCapacityInFrames(d->out);
    jintArray a = env->NewIntArray(9);
    env->SetIntArrayRegion(a, 0, 9, v);
    return a;
}

JNIEXPORT void JNICALL
Java_ro_karaoke_mic_FastIo_nativeSetBuffer(JNIEnv *, jclass, jlong h, jint bursts) {
    auto *d = reinterpret_cast<Duplex *>(h);
    int32_t burst = AAudioStream_getFramesPerBurst(d->out);
    AAudioStream_setBufferSizeInFrames(d->out, burst * (bursts < 1 ? 1 : bursts));
}

JNIEXPORT void JNICALL
Java_ro_karaoke_mic_FastIo_nativeClose(JNIEnv *, jclass, jlong h) {
    auto *d = reinterpret_cast<Duplex *>(h);
    closeAll(d);
    delete d;
}

}
