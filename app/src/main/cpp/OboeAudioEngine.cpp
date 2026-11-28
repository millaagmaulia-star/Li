#include "OboeAudioEngine.h"

#include <android/log.h>
#include <algorithm>
#include <thread>

#define LOG_TAG "rspLiveOboe"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace rsplive {

OboeAudioEngine::OboeAudioEngine()
    : inputCallback_(std::make_unique<InputStreamCallback>(this)),
      outputCallback_(std::make_unique<OutputStreamCallback>(this)),
      errorCallback_(std::make_unique<StreamErrorCallback>(this)) {
    inputStagingBuffer_.fill(0.0f);
    vocalScratch_.fill(0.0f);
    musicScratch_.fill(0.0f);
}

OboeAudioEngine::~OboeAudioEngine() {
    stop();
}

bool OboeAudioEngine::start(int32_t inputDeviceId, int32_t outputDeviceId) {
    std::lock_guard<std::mutex> lock(streamMutex_);
    isStopping_.store(false, std::memory_order_release);

    if (isRunning_.load(std::memory_order_acquire)) {
        closeStreamsLocked();
    }

    inputDeviceId_.store(inputDeviceId, std::memory_order_relaxed);
    outputDeviceId_.store(outputDeviceId, std::memory_order_relaxed);

    vocalRingBuffer_.reset();
    musicRingBuffer_.reset();
    dspChain_.reset();

    if (!openStreamsLocked(inputDeviceId, outputDeviceId)) {
        closeStreamsLocked();
        isRunning_.store(false, std::memory_order_release);
        return false;
    }

    isRunning_.store(true, std::memory_order_release);
    LOGI("Audio engine started @ 48000 Hz (inDev=%d, outDev=%d)", inputDeviceId, outputDeviceId);
    return true;
}

void OboeAudioEngine::stop() {
    isStopping_.store(true, std::memory_order_release);
    std::lock_guard<std::mutex> lock(streamMutex_);
    closeStreamsLocked();
    isRunning_.store(false, std::memory_order_release);
    dspChain_.reset();
    LOGI("Audio engine stopped");
}

bool OboeAudioEngine::restartWithDevices(int32_t inputDeviceId, int32_t outputDeviceId) {
    if (!isRunning_.load(std::memory_order_acquire)) {
        inputDeviceId_.store(inputDeviceId, std::memory_order_relaxed);
        outputDeviceId_.store(outputDeviceId, std::memory_order_relaxed);
        return true;
    }
    return start(inputDeviceId, outputDeviceId);
}

bool OboeAudioEngine::openStreamsLocked(int32_t inputDeviceId, int32_t outputDeviceId) {
    // 1. Open Output Stream (Master Mix -> USB Soundcard F999 with USAGE_MEDIA Stereo)
    oboe::AudioStreamBuilder outBuilder;
    outBuilder.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setFormat(oboe::AudioFormat::Float)
        ->setSampleRate(kSampleRateInt)
        ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Best)
        ->setChannelCount(oboe::ChannelCount::Stereo)
        ->setUsage(oboe::Usage::Media)
        ->setContentType(oboe::ContentType::Music)
        ->setDataCallback(outputCallback_.get())
        ->setErrorCallback(errorCallback_.get());

    if (outputDeviceId > 0) {
        outBuilder.setDeviceId(outputDeviceId);
    }

    oboe::Result outResult = outBuilder.openStream(outputStream_);
    if (outResult != oboe::Result::OK && outputDeviceId > 0) {
        LOGW("Failed opening explicit output device %d (%s), retrying default output",
             outputDeviceId, oboe::convertToText(outResult));
        outBuilder.setDeviceId(oboe::kUnspecified);
        outResult = outBuilder.openStream(outputStream_);
    }

    if (outResult != oboe::Result::OK || !outputStream_) {
        LOGE("Failed to open Oboe output stream: %s", oboe::convertToText(outResult));
        return false;
    }

    // Tune buffer size to 2x framesPerBurst for low-latency stability without xruns
    const int32_t outBurst = outputStream_->getFramesPerBurst();
    if (outBurst > 0) {
        outputStream_->setBufferSizeInFrames(outBurst * 2);
    }

    // 2. Open Input Stream (Vocal <- USB Soundcard F999)
    oboe::AudioStreamBuilder inBuilder;
    inBuilder.setDirection(oboe::Direction::Input)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setFormat(oboe::AudioFormat::Float)
        ->setSampleRate(kSampleRateInt)
        ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Best)
        ->setInputPreset(oboe::InputPreset::Unprocessed)
        ->setDataCallback(inputCallback_.get())
        ->setErrorCallback(errorCallback_.get());

    if (inputDeviceId > 0) {
        inBuilder.setDeviceId(inputDeviceId);
    }

    oboe::Result inResult = inBuilder.openStream(inputStream_);
    if (inResult != oboe::Result::OK) {
        LOGW("Unprocessed/Device input failed (%s), retrying VoicePerformance/default",
             oboe::convertToText(inResult));
        inBuilder.setInputPreset(oboe::InputPreset::VoicePerformance);
        if (inputDeviceId > 0) {
            inBuilder.setDeviceId(oboe::kUnspecified);
        }
        inResult = inBuilder.openStream(inputStream_);
    }

    if (inResult != oboe::Result::OK || !inputStream_) {
        LOGE("Failed to open Oboe input stream: %s", oboe::convertToText(inResult));
        return false;
    }

    inputChannelCount_.store(inputStream_->getChannelCount(), std::memory_order_release);
    LOGI("Streams opened: Out(SR=%d, Ch=%d, Burst=%d, Dev=%d) In(SR=%d, Ch=%d, Burst=%d, Dev=%d)",
         outputStream_->getSampleRate(),
         outputStream_->getChannelCount(),
         outputStream_->getFramesPerBurst(),
         outputStream_->getDeviceId(),
         inputStream_->getSampleRate(),
         inputStream_->getChannelCount(),
         inputStream_->getFramesPerBurst(),
         inputStream_->getDeviceId());

    // Start input stream first so vocal ring buffer primes cleanly
    oboe::Result startIn = inputStream_->requestStart();
    if (startIn != oboe::Result::OK) {
        LOGE("Failed to start Oboe input stream: %s", oboe::convertToText(startIn));
        return false;
    }

    oboe::Result startOut = outputStream_->requestStart();
    if (startOut != oboe::Result::OK) {
        LOGE("Failed to start Oboe output stream: %s", oboe::convertToText(startOut));
        return false;
    }

    return true;
}

void OboeAudioEngine::closeStreamsLocked() {
    if (inputStream_) {
        inputStream_->stop();
        inputStream_->close();
        inputStream_.reset();
    }
    if (outputStream_) {
        outputStream_->stop();
        outputStream_->close();
        outputStream_.reset();
    }
}

void OboeAudioEngine::handleStreamDisconnect() {
    if (isStopping_.load(std::memory_order_acquire)) {
        return;
    }
    const int32_t inDev = inputDeviceId_.load(std::memory_order_relaxed);
    const int32_t outDev = outputDeviceId_.load(std::memory_order_relaxed);
    std::thread([this, inDev, outDev]() {
        if (!isStopping_.load(std::memory_order_acquire)) {
            LOGW("Recovering Oboe streams after disconnect...");
            start(inDev, outDev);
        }
    }).detach();
}

void OboeAudioEngine::pushKaraokeAudio(const float* stereoFloatPcm, int32_t numFrames) {
    if (!isRunning_.load(std::memory_order_acquire) || stereoFloatPcm == nullptr || numFrames <= 0) {
        return;
    }
    musicRingBuffer_.write(stereoFloatPcm, static_cast<size_t>(numFrames));
    // Keep playback capture latency bounded below ~85ms (4096 frames @ 48kHz)
    musicRingBuffer_.trimToMaxLatency(4096);
}

void OboeAudioEngine::setGains(float vocalGain, float musicGain, float masterGain) {
    dspChain_.setGains(vocalGain, musicGain, masterGain);
}

void OboeAudioEngine::setPreset(int32_t presetIndex) {
    const int32_t clamped = std::clamp(presetIndex, 0, 3);
    dspChain_.applyPreset(static_cast<DspPresetId>(clamped));
}

void OboeAudioEngine::setEffectEnabled(int32_t effectIndex, bool enabled) {
    dspChain_.setEffectEnabled(effectIndex, enabled);
}

void OboeAudioEngine::setDuckingEnabled(bool enabled) {
    dspChain_.setDuckingEnabled(enabled);
}

void OboeAudioEngine::getTelemetry(float outTelemetry[4]) const {
    outTelemetry[0] = dspChain_.getVocalMeterRms();
    outTelemetry[1] = dspChain_.getMusicMeterRms();
    outTelemetry[2] = dspChain_.getMasterMeterRms();
    outTelemetry[3] = dspChain_.getDuckReductionDb();
}

oboe::DataCallbackResult OboeAudioEngine::InputStreamCallback::onAudioReady(
    oboe::AudioStream* audioStream,
    void* audioData,
    int32_t numFrames) {
    if (engine_->isStopping_.load(std::memory_order_acquire)) {
        return oboe::DataCallbackResult::Stop;
    }

    const auto* floatIn = static_cast<const float*>(audioData);
    const int32_t channels = audioStream->getChannelCount();

    int32_t offset = 0;
    while (offset < numFrames) {
        const int32_t chunk = std::min(numFrames - offset, kMaxChunkFrames);
        if (channels >= 2) {
            for (int32_t i = 0; i < chunk; ++i) {
                const int32_t srcIdx = (offset + i) * channels;
                engine_->inputStagingBuffer_[i * 2] = floatIn[srcIdx];
                engine_->inputStagingBuffer_[i * 2 + 1] = floatIn[srcIdx + 1];
            }
        } else {
            for (int32_t i = 0; i < chunk; ++i) {
                const float s = floatIn[offset + i];
                engine_->inputStagingBuffer_[i * 2] = s;
                engine_->inputStagingBuffer_[i * 2 + 1] = s;
            }
        }
        engine_->vocalRingBuffer_.write(engine_->inputStagingBuffer_.data(), static_cast<size_t>(chunk));
        offset += chunk;
    }

    // Keep vocal latency ultra-tight (< ~32ms = 1536 frames @ 48kHz)
    engine_->vocalRingBuffer_.trimToMaxLatency(1536);
    return oboe::DataCallbackResult::Continue;
}

oboe::DataCallbackResult OboeAudioEngine::OutputStreamCallback::onAudioReady(
    oboe::AudioStream* /* audioStream */,
    void* audioData,
    int32_t numFrames) {
    if (engine_->isStopping_.load(std::memory_order_acquire)) {
        return oboe::DataCallbackResult::Stop;
    }

    auto* floatOut = static_cast<float*>(audioData);
    int32_t offset = 0;
    while (offset < numFrames) {
        const int32_t chunk = std::min(numFrames - offset, kMaxChunkFrames);
        engine_->vocalRingBuffer_.read(engine_->vocalScratch_.data(), static_cast<size_t>(chunk));
        engine_->musicRingBuffer_.read(engine_->musicScratch_.data(), static_cast<size_t>(chunk));

        engine_->dspChain_.processBlock(
            engine_->vocalScratch_.data(),
            engine_->musicScratch_.data(),
            floatOut + (offset * 2),
            chunk,
            2
        );
        offset += chunk;
    }

    return oboe::DataCallbackResult::Continue;
}

void OboeAudioEngine::StreamErrorCallback::onErrorAfterClose(
    oboe::AudioStream* /* audioStream */,
    oboe::Result error) {
    LOGW("Oboe stream error after close: %s", oboe::convertToText(error));
    if (error == oboe::Result::ErrorDisconnected) {
        engine_->handleStreamDisconnect();
    }
}

} // namespace rsplive
