#ifndef RSPLIVE_OBOE_AUDIO_ENGINE_H
#define RSPLIVE_OBOE_AUDIO_ENGINE_H

#include "DspEffects.h"

#include <array>
#include <atomic>
#include <memory>
#include <mutex>
#include <oboe/Oboe.h>

namespace rsplive {

class OboeAudioEngine {
public:
    OboeAudioEngine();
    ~OboeAudioEngine();

    bool start(int32_t inputDeviceId, int32_t outputDeviceId);
    void stop();
    bool restartWithDevices(int32_t inputDeviceId, int32_t outputDeviceId);

    bool isRunning() const { return isRunning_.load(std::memory_order_acquire); }

    void pushKaraokeAudio(const float* stereoFloatPcm, int32_t numFrames);

    void setGains(float vocalGain, float musicGain, float masterGain);
    void setPreset(int32_t presetIndex);
    void setEffectEnabled(int32_t effectIndex, bool enabled);
    void setDuckingEnabled(bool enabled);

    void getTelemetry(float outTelemetry[4]) const;

private:
    class InputStreamCallback final : public oboe::AudioStreamDataCallback {
    public:
        explicit InputStreamCallback(OboeAudioEngine* engine) : engine_(engine) {}
        oboe::DataCallbackResult onAudioReady(oboe::AudioStream* audioStream,
                                              void* audioData,
                                              int32_t numFrames) override;
    private:
        OboeAudioEngine* engine_;
    };

    class OutputStreamCallback final : public oboe::AudioStreamDataCallback {
    public:
        explicit OutputStreamCallback(OboeAudioEngine* engine) : engine_(engine) {}
        oboe::DataCallbackResult onAudioReady(oboe::AudioStream* audioStream,
                                              void* audioData,
                                              int32_t numFrames) override;
    private:
        OboeAudioEngine* engine_;
    };

    class StreamErrorCallback final : public oboe::AudioStreamErrorCallback {
    public:
        explicit StreamErrorCallback(OboeAudioEngine* engine) : engine_(engine) {}
        void onErrorAfterClose(oboe::AudioStream* audioStream, oboe::Result error) override;
    private:
        OboeAudioEngine* engine_;
    };

    bool openStreamsLocked(int32_t inputDeviceId, int32_t outputDeviceId);
    void closeStreamsLocked();
    void handleStreamDisconnect();

    static constexpr size_t kRingBufferFrames = 16384; // ~341ms at 48kHz
    static constexpr int32_t kMaxChunkFrames = 2048;

    std::mutex streamMutex_;
    std::shared_ptr<oboe::AudioStream> inputStream_;
    std::shared_ptr<oboe::AudioStream> outputStream_;

    std::unique_ptr<InputStreamCallback> inputCallback_;
    std::unique_ptr<OutputStreamCallback> outputCallback_;
    std::unique_ptr<StreamErrorCallback> errorCallback_;

    LockFreeStereoRingBuffer<kRingBufferFrames> vocalRingBuffer_;
    LockFreeStereoRingBuffer<kRingBufferFrames> musicRingBuffer_;

    // Pre-allocated audio-thread scratch buffers (zero heap allocation in callback)
    std::array<float, kMaxChunkFrames * 2> inputStagingBuffer_{};
    std::array<float, kMaxChunkFrames * 2> vocalScratch_{};
    std::array<float, kMaxChunkFrames * 2> musicScratch_{};

    DspProcessorChain dspChain_;

    std::atomic<bool> isRunning_{false};
    std::atomic<bool> isStopping_{false};
    std::atomic<int32_t> inputDeviceId_{0};
    std::atomic<int32_t> outputDeviceId_{0};
    std::atomic<int32_t> inputChannelCount_{1};
};

} // namespace rsplive

#endif // RSPLIVE_OBOE_AUDIO_ENGINE_H
