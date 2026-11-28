#include "OboeAudioEngine.h"

#include <jni.h>
#include <memory>

namespace {
std::unique_ptr<rsplive::OboeAudioEngine> gAudioEngine;
std::mutex gEngineLifecycleMutex;

rsplive::OboeAudioEngine* getOrCreateEngine() {
    std::lock_guard<std::mutex> lock(gEngineLifecycleMutex);
    if (!gAudioEngine) {
        gAudioEngine = std::make_unique<rsplive::OboeAudioEngine>();
    }
    return gAudioEngine.get();
}
} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_rsplive_tiktok_NativeAudioEngine_nativeStartEngine(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint inputDeviceId,
    jint outputDeviceId) {
    auto* engine = getOrCreateEngine();
    return engine->start(static_cast<int32_t>(inputDeviceId),
                         static_cast<int32_t>(outputDeviceId)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_rsplive_tiktok_NativeAudioEngine_nativeStopEngine(
    JNIEnv* /* env */,
    jobject /* thiz */) {
    std::lock_guard<std::mutex> lock(gEngineLifecycleMutex);
    if (gAudioEngine) {
        gAudioEngine->stop();
    }
}

JNIEXPORT jboolean JNICALL
Java_com_rsplive_tiktok_NativeAudioEngine_nativeRestartWithDevices(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint inputDeviceId,
    jint outputDeviceId) {
    auto* engine = getOrCreateEngine();
    return engine->restartWithDevices(static_cast<int32_t>(inputDeviceId),
                                      static_cast<int32_t>(outputDeviceId)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_rsplive_tiktok_NativeAudioEngine_nativeIsRunning(
    JNIEnv* /* env */,
    jobject /* thiz */) {
    std::lock_guard<std::mutex> lock(gEngineLifecycleMutex);
    return (gAudioEngine && gAudioEngine->isRunning()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_rsplive_tiktok_NativeAudioEngine_nativePushKaraokeAudio(
    JNIEnv* env,
    jobject /* thiz */,
    jfloatArray pcmStereoData,
    jint numFrames) {
    if (pcmStereoData == nullptr || numFrames <= 0) {
        return;
    }
    auto* engine = gAudioEngine.get();
    if (engine == nullptr || !engine->isRunning()) {
        return;
    }
    jfloat* samples = env->GetFloatArrayElements(pcmStereoData, nullptr);
    if (samples != nullptr) {
        engine->pushKaraokeAudio(samples, static_cast<int32_t>(numFrames));
        env->ReleaseFloatArrayElements(pcmStereoData, samples, JNI_ABORT);
    }
}

JNIEXPORT void JNICALL
Java_com_rsplive_tiktok_NativeAudioEngine_nativeSetGains(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jfloat vocalGain,
    jfloat musicGain,
    jfloat masterGain) {
    auto* engine = getOrCreateEngine();
    engine->setGains(vocalGain, musicGain, masterGain);
}

JNIEXPORT void JNICALL
Java_com_rsplive_tiktok_NativeAudioEngine_nativeSetPreset(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint presetIndex) {
    auto* engine = getOrCreateEngine();
    engine->setPreset(static_cast<int32_t>(presetIndex));
}

JNIEXPORT void JNICALL
Java_com_rsplive_tiktok_NativeAudioEngine_nativeSetEffectEnabled(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jint effectIndex,
    jboolean enabled) {
    auto* engine = getOrCreateEngine();
    engine->setEffectEnabled(static_cast<int32_t>(effectIndex), enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_rsplive_tiktok_NativeAudioEngine_nativeSetDuckingEnabled(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jboolean enabled) {
    auto* engine = getOrCreateEngine();
    engine->setDuckingEnabled(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_rsplive_tiktok_NativeAudioEngine_nativeGetTelemetry(
    JNIEnv* env,
    jobject /* thiz */,
    jfloatArray outTelemetry) {
    if (outTelemetry == nullptr || env->GetArrayLength(outTelemetry) < 4) {
        return;
    }
    float values[4] = {0.0f, 0.0f, 0.0f, 0.0f};
    if (gAudioEngine) {
        gAudioEngine->getTelemetry(values);
    }
    env->SetFloatArrayRegion(outTelemetry, 0, 4, values);
}

} // extern "C"
