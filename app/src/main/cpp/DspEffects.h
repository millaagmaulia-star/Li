#ifndef RSPLIVE_DSP_EFFECTS_H
#define RSPLIVE_DSP_EFFECTS_H

#include <array>
#include <atomic>
#include <cmath>
#include <cstdint>

namespace rsplive {

constexpr float kSampleRate = 48000.0f;
constexpr int32_t kSampleRateInt = 48000;
constexpr float kPi = 3.14159265358979323846f;
constexpr float kHardLimiterCeilingLinear = 0.94406088f; // -0.5 dB

inline float dbToLinear(float db) {
    return std::pow(10.0f, db * 0.05f);
}

inline float linearToDb(float linear) {
    constexpr float kMinLinear = 1e-6f;
    return 20.0f * std::log10(std::fmax(std::fabs(linear), kMinLinear));
}

// Single-Producer Single-Consumer lock-free stereo ring buffer (32-bit float interleaved)
template <size_t CapacityFrames>
class LockFreeStereoRingBuffer {
    static_assert((CapacityFrames & (CapacityFrames - 1)) == 0,
                  "CapacityFrames must be a power of 2");

public:
    LockFreeStereoRingBuffer() {
        buffer_.fill(0.0f);
    }

    void reset() {
        readIndex_.store(0, std::memory_order_release);
        writeIndex_.store(0, std::memory_order_release);
    }

    size_t availableFramesToRead() const {
        const size_t w = writeIndex_.load(std::memory_order_acquire);
        const size_t r = readIndex_.load(std::memory_order_acquire);
        return w - r;
    }

    size_t availableFramesToWrite() const {
        return CapacityFrames - availableFramesToRead();
    }

    size_t write(const float* interleavedStereo, size_t numFrames) {
        const size_t w = writeIndex_.load(std::memory_order_relaxed);
        const size_t r = readIndex_.load(std::memory_order_acquire);
        const size_t freeFrames = CapacityFrames - (w - r);
        const size_t toWrite = (numFrames < freeFrames) ? numFrames : freeFrames;

        for (size_t i = 0; i < toWrite; ++i) {
            const size_t slot = ((w + i) & kMask) * 2;
            buffer_[slot] = interleavedStereo[i * 2];
            buffer_[slot + 1] = interleavedStereo[i * 2 + 1];
        }

        writeIndex_.store(w + toWrite, std::memory_order_release);
        return toWrite;
    }

    size_t read(float* outInterleavedStereo, size_t numFrames) {
        const size_t r = readIndex_.load(std::memory_order_relaxed);
        const size_t w = writeIndex_.load(std::memory_order_acquire);
        const size_t avail = w - r;
        const size_t toRead = (numFrames < avail) ? numFrames : avail;

        for (size_t i = 0; i < toRead; ++i) {
            const size_t slot = ((r + i) & kMask) * 2;
            outInterleavedStereo[i * 2] = buffer_[slot];
            outInterleavedStereo[i * 2 + 1] = buffer_[slot + 1];
        }

        // Zero-pad underrun frames cleanly to prevent clicks or stale noise
        for (size_t i = toRead; i < numFrames; ++i) {
            outInterleavedStereo[i * 2] = 0.0f;
            outInterleavedStereo[i * 2 + 1] = 0.0f;
        }

        readIndex_.store(r + toRead, std::memory_order_release);
        return toRead;
    }

    // Discards excess frames if latency drifts above maxQueuedFrames
    void trimToMaxLatency(size_t maxQueuedFrames) {
        const size_t w = writeIndex_.load(std::memory_order_acquire);
        const size_t r = readIndex_.load(std::memory_order_relaxed);
        const size_t avail = w - r;
        if (avail > maxQueuedFrames) {
            const size_t drop = avail - (maxQueuedFrames / 2);
            readIndex_.store(r + drop, std::memory_order_release);
        }
    }

private:
    static constexpr size_t kMask = CapacityFrames - 1;
    std::array<float, CapacityFrames * 2> buffer_{};
    std::atomic<size_t> writeIndex_{0};
    std::atomic<size_t> readIndex_{0};
};

class NoiseGate {
public:
    void configure(float thresholdDb, float releaseMs);
    float processSample(float input);
    void reset();

private:
    float openThreshold_ = 0.003981f;   // -48 dB
    float closeThreshold_ = 0.002512f;  // -52 dB (4 dB hysteresis)
    float attackCoeff_ = 0.0f;
    float releaseCoeff_ = 0.0f;
    float envelope_ = 0.0f;
    float gain_ = 0.0f;
};

struct BiquadFilter {
    float b0 = 1.0f, b1 = 0.0f, b2 = 0.0f;
    float a1 = 0.0f, a2 = 0.0f;
    float z1 = 0.0f, z2 = 0.0f;

    void setHighPass(float freqHz, float q);
    void setPeaking(float freqHz, float q, float gainDb);
    void setHighShelf(float freqHz, float q, float gainDb);
    void reset();

    inline float process(float x) {
        const float y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return y;
    }
};

class ParametricEQ {
public:
    void configure(float hpfFreqHz, float presenceGainDb, float highShelfGainDb);
    float processSample(float input);
    void reset();

private:
    BiquadFilter hpf_;
    BiquadFilter midPresence_;
    BiquadFilter highShelf_;
};

class CompressorLimiter {
public:
    void configure(float thresholdDb, float ratio, float attackMs, float releaseMs, float makeupDb);
    float processSample(float input);
    void reset();

private:
    float thresholdDb_ = -18.0f;
    float ratio_ = 3.5f;
    float attackCoeff_ = 0.0f;
    float releaseCoeff_ = 0.0f;
    float makeupLinear_ = 1.0f;
    float envDb_ = -96.0f;
    float limiterEnv_ = 0.0f;
    float limiterReleaseCoeff_ = 0.0f;
};

class StereoWidener {
public:
    void configure(float widthFactor, float haasDelayMs, bool monoCenter);
    void processFrame(float inMono, float& outLeft, float& outRight);
    void processStereoFrame(float inLeft, float inRight, float& outLeft, float& outRight);
    void reset();

private:
    // Max 50ms delay at 48kHz = 2400 samples; use 4096 for safety
    static constexpr size_t kMaxDelaySamples = 4096;
    std::array<float, kMaxDelaySamples> delayLine_{};
    size_t writePos_ = 0;
    size_t delaySamples_ = 672; // 14ms default
    float sideGain_ = 1.35f;
    bool monoCenter_ = false;
};

class SchroederReverb {
public:
    SchroederReverb();
    void configure(float wetMix);
    void processStereoFrame(float inLeft, float inRight, float& outLeft, float& outRight);
    void reset();

private:
    struct CombFilter {
        std::array<float, 2048> buffer{};
        size_t size = 1024;
        size_t index = 0;
        float filterStore = 0.0f;
        float feedback = 0.78f;
        float damp = 0.25f;

        inline float process(float input) {
            const float output = buffer[index];
            filterStore = (output * (1.0f - damp)) + (filterStore * damp);
            buffer[index] = input + (filterStore * feedback);
            if (++index >= size) {
                index = 0;
            }
            return output;
        }
    };

    struct AllPassFilter {
        std::array<float, 1024> buffer{};
        size_t size = 256;
        size_t index = 0;
        float feedback = 0.5f;

        inline float process(float input) {
            const float bufOut = buffer[index];
            const float output = -input + bufOut;
            buffer[index] = input + (bufOut * feedback);
            if (++index >= size) {
                index = 0;
            }
            return output;
        }
    };

    std::array<CombFilter, 4> combL_{};
    std::array<CombFilter, 4> combR_{};
    std::array<AllPassFilter, 2> allPassL_{};
    std::array<AllPassFilter, 2> allPassR_{};
    float wetMix_ = 0.18f;
};

class SidechainAutoDucking {
public:
    SidechainAutoDucking();
    float computeMusicDuckGain(float vocalSample, bool enabled);
    float getLastDuckDb() const { return lastDuckDb_; }
    void reset();

private:
    float vocalEnv_ = 0.0f;
    float duckGain_ = 1.0f;
    float lastDuckDb_ = 0.0f;
    float envAttackCoeff_ = 0.0f;
    float envReleaseCoeff_ = 0.0f;
    float duckAttackCoeff_ = 0.0f;
    float duckReleaseCoeff_ = 0.0f;
    float thresholdLinear_ = 0.012589f; // -38 dB
    float targetDuckGain_ = 0.749894f;  // -2.5 dB
};

enum class DspPresetId : int32_t {
    LivePopBallad = 0,
    PowerRockDangdut = 1,
    PodcastNgobrol = 2,
    KaraokeHall = 3
};

class DspProcessorChain {
public:
    DspProcessorChain();

    void applyPreset(DspPresetId preset);
    void setGains(float vocalGain, float musicGain, float masterGain);
    void setEffectEnabled(int32_t effectIndex, bool enabled);
    void setDuckingEnabled(bool enabled);

    void processBlock(const float* vocalIn,
                      const float* musicStereoIn,
                      float* masterStereoOut,
                      int32_t numFrames,
                      int32_t vocalChannelCount);

    float getVocalMeterRms() const { return vocalMeterRms_.load(std::memory_order_relaxed); }
    float getMusicMeterRms() const { return musicMeterRms_.load(std::memory_order_relaxed); }
    float getMasterMeterRms() const { return masterMeterRms_.load(std::memory_order_relaxed); }
    float getDuckReductionDb() const { return duckReductionDb_.load(std::memory_order_relaxed); }

    void reset();

private:
    void syncParametersIfNeeded();

    // Atomic UI -> Audio Thread controls
    std::atomic<float> vocalGain_{1.0f};
    std::atomic<float> musicGain_{0.85f};
    std::atomic<float> masterGain_{1.0f};

    std::atomic<bool> gateEnabled_{true};
    std::atomic<bool> eqEnabled_{true};
    std::atomic<bool> compEnabled_{true};
    std::atomic<bool> stereoEnabled_{true};
    std::atomic<bool> reverbEnabled_{true};
    std::atomic<bool> duckingEnabled_{true};

    std::atomic<int32_t> pendingPreset_{0};
    std::atomic<uint32_t> presetVersion_{1};
    uint32_t appliedPresetVersion_{0};

    // Telemetry
    std::atomic<float> vocalMeterRms_{0.0f};
    std::atomic<float> musicMeterRms_{0.0f};
    std::atomic<float> masterMeterRms_{0.0f};
    std::atomic<float> duckReductionDb_{0.0f};

    // Audio-thread DSP stages
    NoiseGate noiseGate_;
    ParametricEQ eq_;
    CompressorLimiter compressor_;
    StereoWidener widener_;
    SchroederReverb reverb_;
    SidechainAutoDucking sidechain_;
};

} // namespace rsplive

#endif // RSPLIVE_DSP_EFFECTS_H
