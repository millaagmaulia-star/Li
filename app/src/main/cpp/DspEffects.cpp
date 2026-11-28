#include "DspEffects.h"

#include <algorithm>

namespace rsplive {

namespace {
inline float timeMsToCoeff(float ms) {
    if (ms <= 0.05f) return 0.0f;
    return std::exp(-1.0f / ((ms * 0.001f) * kSampleRate));
}

inline float softHardLimit(float sample) {
    const float absVal = std::fabs(sample);
    if (absVal <= kHardLimiterCeilingLinear) {
        return sample;
    }
    const float sign = (sample >= 0.0f) ? 1.0f : -1.0f;
    const float excess = absVal - kHardLimiterCeilingLinear;
    // Smooth saturation right into -0.5 dB ceiling, strictly clamped
    const float compressed = kHardLimiterCeilingLinear + (0.04f * std::tanh(excess * 15.0f));
    return sign * std::fmin(compressed, kHardLimiterCeilingLinear);
}
} // namespace

// ---------------- NoiseGate ----------------

void NoiseGate::configure(float thresholdDb, float releaseMs) {
    openThreshold_ = dbToLinear(thresholdDb);
    closeThreshold_ = dbToLinear(thresholdDb - 4.0f);
    attackCoeff_ = timeMsToCoeff(2.0f);
    releaseCoeff_ = timeMsToCoeff(releaseMs);
}

void NoiseGate::reset() {
    envelope_ = 0.0f;
    gain_ = 0.0f;
}

float NoiseGate::processSample(float input) {
    const float absIn = std::fabs(input);
    const float envCoeff = (absIn > envelope_) ? attackCoeff_ : releaseCoeff_;
    envelope_ = envCoeff * envelope_ + (1.0f - envCoeff) * absIn;

    const float targetGain = (envelope_ >= openThreshold_) ? 1.0f
                           : (envelope_ <= closeThreshold_) ? 0.0f
                           : gain_;
    const float gainCoeff = (targetGain > gain_) ? attackCoeff_ : releaseCoeff_;
    gain_ = gainCoeff * gain_ + (1.0f - gainCoeff) * targetGain;

    return input * gain_;
}

// ---------------- BiquadFilter ----------------

void BiquadFilter::reset() {
    z1 = 0.0f;
    z2 = 0.0f;
}

void BiquadFilter::setHighPass(float freqHz, float q) {
    const float w0 = 2.0f * kPi * (freqHz / kSampleRate);
    const float cosW0 = std::cos(w0);
    const float sinW0 = std::sin(w0);
    const float alpha = sinW0 / (2.0f * q);
    const float a0 = 1.0f + alpha;

    b0 = ((1.0f + cosW0) * 0.5f) / a0;
    b1 = (-(1.0f + cosW0)) / a0;
    b2 = ((1.0f + cosW0) * 0.5f) / a0;
    a1 = (-2.0f * cosW0) / a0;
    a2 = (1.0f - alpha) / a0;
}

void BiquadFilter::setPeaking(float freqHz, float q, float gainDb) {
    const float a = std::pow(10.0f, gainDb / 40.0f);
    const float w0 = 2.0f * kPi * (freqHz / kSampleRate);
    const float cosW0 = std::cos(w0);
    const float sinW0 = std::sin(w0);
    const float alpha = sinW0 / (2.0f * q);
    const float a0 = 1.0f + (alpha / a);

    b0 = (1.0f + (alpha * a)) / a0;
    b1 = (-2.0f * cosW0) / a0;
    b2 = (1.0f - (alpha * a)) / a0;
    a1 = (-2.0f * cosW0) / a0;
    a2 = (1.0f - (alpha / a)) / a0;
}

void BiquadFilter::setHighShelf(float freqHz, float q, float gainDb) {
    const float a = std::pow(10.0f, gainDb / 40.0f);
    const float w0 = 2.0f * kPi * (freqHz / kSampleRate);
    const float cosW0 = std::cos(w0);
    const float sinW0 = std::sin(w0);
    const float alpha = sinW0 / (2.0f * q);
    const float twoSqrtAAlpha = 2.0f * std::sqrt(a) * alpha;
    const float a0 = (a + 1.0f) - ((a - 1.0f) * cosW0) + twoSqrtAAlpha;

    b0 = (a * ((a + 1.0f) + ((a - 1.0f) * cosW0) + twoSqrtAAlpha)) / a0;
    b1 = (-2.0f * a * ((a - 1.0f) + ((a + 1.0f) * cosW0))) / a0;
    b2 = (a * ((a + 1.0f) + ((a - 1.0f) * cosW0) - twoSqrtAAlpha)) / a0;
    a1 = (2.0f * ((a - 1.0f) - ((a + 1.0f) * cosW0))) / a0;
    a2 = ((a + 1.0f) - ((a - 1.0f) * cosW0) - twoSqrtAAlpha) / a0;
}

// ---------------- ParametricEQ ----------------

void ParametricEQ::configure(float hpfFreqHz, float presenceGainDb, float highShelfGainDb) {
    hpf_.setHighPass(hpfFreqHz, 0.7071f);
    midPresence_.setPeaking(3200.0f, 1.15f, presenceGainDb);
    highShelf_.setHighShelf(8500.0f, 0.7071f, highShelfGainDb);
}

void ParametricEQ::reset() {
    hpf_.reset();
    midPresence_.reset();
    highShelf_.reset();
}

float ParametricEQ::processSample(float input) {
    float s = hpf_.process(input);
    s = midPresence_.process(s);
    s = highShelf_.process(s);
    return s;
}

// ---------------- CompressorLimiter ----------------

void CompressorLimiter::configure(float thresholdDb,
                                  float ratio,
                                  float attackMs,
                                  float releaseMs,
                                  float makeupDb) {
    thresholdDb_ = thresholdDb;
    ratio_ = std::fmax(1.0f, ratio);
    attackCoeff_ = timeMsToCoeff(attackMs);
    releaseCoeff_ = timeMsToCoeff(releaseMs);
    makeupLinear_ = dbToLinear(makeupDb);
    limiterReleaseCoeff_ = timeMsToCoeff(40.0f);
}

void CompressorLimiter::reset() {
    envDb_ = -96.0f;
    limiterEnv_ = 0.0f;
}

float CompressorLimiter::processSample(float input) {
    const float inDb = linearToDb(input);
    const float coeff = (inDb > envDb_) ? attackCoeff_ : releaseCoeff_;
    envDb_ = coeff * envDb_ + (1.0f - coeff) * inDb;

    // 4 dB soft knee compressor
    constexpr float kKneeWidth = 4.0f;
    float gainReductionDb = 0.0f;
    const float overDb = envDb_ - thresholdDb_;

    if (overDb > (kKneeWidth * 0.5f)) {
        gainReductionDb = overDb * (1.0f - (1.0f / ratio_));
    } else if (overDb > -(kKneeWidth * 0.5f)) {
        const float x = overDb + (kKneeWidth * 0.5f);
        gainReductionDb = ((1.0f - (1.0f / ratio_)) * x * x) / (2.0f * kKneeWidth);
    }

    const float compGain = dbToLinear(-gainReductionDb) * makeupLinear_;
    float out = input * compGain;

    // Peak Limiter with -0.5 dB ceiling
    const float absOut = std::fabs(out);
    if (absOut > limiterEnv_) {
        limiterEnv_ = absOut;
    } else {
        limiterEnv_ = limiterReleaseCoeff_ * limiterEnv_ + (1.0f - limiterReleaseCoeff_) * absOut;
    }

    if (limiterEnv_ > kHardLimiterCeilingLinear) {
        out *= (kHardLimiterCeilingLinear / limiterEnv_);
    }

    return softHardLimit(out);
}

// ---------------- StereoWidener ----------------

void StereoWidener::configure(float widthFactor, float haasDelayMs, bool monoCenter) {
    sideGain_ = std::clamp(widthFactor, 0.0f, 2.0f);
    monoCenter_ = monoCenter;
    const size_t samples = static_cast<size_t>((haasDelayMs * 0.001f) * kSampleRate);
    delaySamples_ = std::min(samples, kMaxDelaySamples - 1);
}

void StereoWidener::reset() {
    delayLine_.fill(0.0f);
    writePos_ = 0;
}

void StereoWidener::processFrame(float inMono, float& outLeft, float& outRight) {
    // Store current mono sample in circular delay buffer for Haas effect
    delayLine_[writePos_] = inMono;
    const size_t readPos = (writePos_ + kMaxDelaySamples - delaySamples_) % kMaxDelaySamples;
    const float delayedSample = delayLine_[readPos];
    writePos_ = (writePos_ + 1) % kMaxDelaySamples;

    if (monoCenter_ || delaySamples_ == 0) {
        outLeft = inMono;
        outRight = inMono;
        return;
    }

    // Create Haas stereo pair then apply Mid-Side width scaling
    const float rawL = inMono;
    const float rawR = (inMono * 0.35f) + (delayedSample * 0.65f);

    const float mid = 0.5f * (rawL + rawR);
    const float side = 0.5f * (rawL - rawR) * sideGain_;

    outLeft = mid + side;
    outRight = mid - side;
}

void StereoWidener::processStereoFrame(float inLeft, float inRight, float& outLeft, float& outRight) {
    if (monoCenter_) {
        const float center = 0.5f * (inLeft + inRight);
        outLeft = center;
        outRight = center;
        return;
    }

    const float mid = 0.5f * (inLeft + inRight);
    const float side = 0.5f * (inLeft - inRight) * sideGain_;
    outLeft = mid + side;
    outRight = mid - side;
}

// ---------------- SchroederReverb ----------------

SchroederReverb::SchroederReverb() {
    // Classic Freeverb-inspired prime delay lengths scaled for 48kHz
    constexpr std::array<size_t, 4> kCombSizesL = {1213, 1361, 1499, 1657};
    constexpr std::array<size_t, 4> kCombSizesR = {1237, 1381, 1523, 1693};
    constexpr std::array<size_t, 2> kAllPassSizesL = {241, 607};
    constexpr std::array<size_t, 2> kAllPassSizesR = {263, 631};

    for (size_t i = 0; i < 4; ++i) {
        combL_[i].size = kCombSizesL[i];
        combL_[i].feedback = 0.80f;
        combL_[i].damp = 0.28f;

        combR_[i].size = kCombSizesR[i];
        combR_[i].feedback = 0.80f;
        combR_[i].damp = 0.28f;
    }

    for (size_t i = 0; i < 2; ++i) {
        allPassL_[i].size = kAllPassSizesL[i];
        allPassL_[i].feedback = 0.5f;

        allPassR_[i].size = kAllPassSizesR[i];
        allPassR_[i].feedback = 0.5f;
    }
}

void SchroederReverb::configure(float wetMix) {
    wetMix_ = std::clamp(wetMix, 0.0f, 0.65f);
}

void SchroederReverb::reset() {
    for (auto& c : combL_) {
        c.buffer.fill(0.0f);
        c.index = 0;
        c.filterStore = 0.0f;
    }
    for (auto& c : combR_) {
        c.buffer.fill(0.0f);
        c.index = 0;
        c.filterStore = 0.0f;
    }
    for (auto& ap : allPassL_) {
        ap.buffer.fill(0.0f);
        ap.index = 0;
    }
    for (auto& ap : allPassR_) {
        ap.buffer.fill(0.0f);
        ap.index = 0;
    }
}

void SchroederReverb::processStereoFrame(float inLeft, float inRight, float& outLeft, float& outRight) {
    if (wetMix_ <= 0.001f) {
        outLeft = inLeft;
        outRight = inRight;
        return;
    }

    const float inputSum = (inLeft + inRight) * 0.15f;
    float wetL = 0.0f;
    float wetR = 0.0f;

    for (size_t i = 0; i < 4; ++i) {
        wetL += combL_[i].process(inputSum);
        wetR += combR_[i].process(inputSum);
    }

    wetL = allPassL_[0].process(wetL);
    wetL = allPassL_[1].process(wetL);

    wetR = allPassR_[0].process(wetR);
    wetR = allPassR_[1].process(wetR);

    const float dryMix = 1.0f - (wetMix_ * 0.35f);
    outLeft = (inLeft * dryMix) + (wetL * wetMix_);
    outRight = (inRight * dryMix) + (wetR * wetMix_);
}

// ---------------- SidechainAutoDucking ----------------

SidechainAutoDucking::SidechainAutoDucking() {
    envAttackCoeff_ = timeMsToCoeff(5.0f);
    envReleaseCoeff_ = timeMsToCoeff(60.0f);
    duckAttackCoeff_ = timeMsToCoeff(15.0f);
    duckReleaseCoeff_ = timeMsToCoeff(250.0f); // Smooth 250ms recovery
    thresholdLinear_ = dbToLinear(-38.0f);
    targetDuckGain_ = dbToLinear(-2.5f);     // -2.5 dB ducking
}

void SidechainAutoDucking::reset() {
    vocalEnv_ = 0.0f;
    duckGain_ = 1.0f;
    lastDuckDb_ = 0.0f;
}

float SidechainAutoDucking::computeMusicDuckGain(float vocalSample, bool enabled) {
    if (!enabled) {
        duckGain_ = 1.0f;
        lastDuckDb_ = 0.0f;
        return 1.0f;
    }

    const float absVocal = std::fabs(vocalSample);
    const float envCoeff = (absVocal > vocalEnv_) ? envAttackCoeff_ : envReleaseCoeff_;
    vocalEnv_ = envCoeff * vocalEnv_ + (1.0f - envCoeff) * absVocal;

    const float target = (vocalEnv_ > thresholdLinear_) ? targetDuckGain_ : 1.0f;
    const float duckCoeff = (target < duckGain_) ? duckAttackCoeff_ : duckReleaseCoeff_;
    duckGain_ = duckCoeff * duckGain_ + (1.0f - duckCoeff) * target;

    lastDuckDb_ = linearToDb(duckGain_);
    return duckGain_;
}

// ---------------- DspProcessorChain ----------------

DspProcessorChain::DspProcessorChain() {
    applyPreset(DspPresetId::LivePopBallad);
    syncParametersIfNeeded();
}

void DspProcessorChain::applyPreset(DspPresetId preset) {
    pendingPreset_.store(static_cast<int32_t>(preset), std::memory_order_release);
    presetVersion_.fetch_add(1, std::memory_order_release);
}

void DspProcessorChain::setGains(float vocalGain, float musicGain, float masterGain) {
    vocalGain_.store(std::clamp(vocalGain, 0.0f, 2.5f), std::memory_order_relaxed);
    musicGain_.store(std::clamp(musicGain, 0.0f, 2.0f), std::memory_order_relaxed);
    masterGain_.store(std::clamp(masterGain, 0.0f, 2.0f), std::memory_order_relaxed);
}

void DspProcessorChain::setEffectEnabled(int32_t effectIndex, bool enabled) {
    switch (effectIndex) {
        case 0: gateEnabled_.store(enabled, std::memory_order_relaxed); break;
        case 1: compEnabled_.store(enabled, std::memory_order_relaxed); break;
        case 2: stereoEnabled_.store(enabled, std::memory_order_relaxed); break;
        case 3: eqEnabled_.store(enabled, std::memory_order_relaxed); break;
        case 4: reverbEnabled_.store(enabled, std::memory_order_relaxed); break;
        default: break;
    }
}

void DspProcessorChain::setDuckingEnabled(bool enabled) {
    duckingEnabled_.store(enabled, std::memory_order_relaxed);
}

void DspProcessorChain::reset() {
    noiseGate_.reset();
    eq_.reset();
    compressor_.reset();
    widener_.reset();
    reverb_.reset();
    sidechain_.reset();
    vocalMeterRms_.store(0.0f, std::memory_order_relaxed);
    musicMeterRms_.store(0.0f, std::memory_order_relaxed);
    masterMeterRms_.store(0.0f, std::memory_order_relaxed);
    duckReductionDb_.store(0.0f, std::memory_order_relaxed);
}

void DspProcessorChain::syncParametersIfNeeded() {
    const uint32_t ver = presetVersion_.load(std::memory_order_acquire);
    if (ver == appliedPresetVersion_) {
        return;
    }

    const auto preset = static_cast<DspPresetId>(pendingPreset_.load(std::memory_order_acquire));
    switch (preset) {
        case DspPresetId::LivePopBallad:
            // Gate -48dB, HPF 90Hz, Comp -18dB 3.5:1, Stereo 135% 14ms, Reverb 18%
            noiseGate_.configure(-48.0f, 120.0f);
            eq_.configure(90.0f, 1.5f, 1.5f);
            compressor_.configure(-18.0f, 3.5f, 10.0f, 80.0f, 3.0f);
            widener_.configure(1.35f, 14.0f, false);
            reverb_.configure(0.18f);
            break;

        case DspPresetId::PowerRockDangdut:
            // Gate -42dB, HPF 110Hz, Presence +3.5dB, Comp -22dB 5.0:1, Stereo 150% 18ms, Reverb 12%
            noiseGate_.configure(-42.0f, 100.0f);
            eq_.configure(110.0f, 3.5f, 2.0f);
            compressor_.configure(-22.0f, 5.0f, 10.0f, 80.0f, 4.5f);
            widener_.configure(1.50f, 18.0f, false);
            reverb_.configure(0.12f);
            break;

        case DspPresetId::PodcastNgobrol:
            // Gate -45dB, HPF 80Hz, Comp -16dB 3.0:1, Stereo 100% Mono Center, Reverb 0%
            noiseGate_.configure(-45.0f, 140.0f);
            eq_.configure(80.0f, 2.0f, 0.5f);
            compressor_.configure(-16.0f, 3.0f, 10.0f, 80.0f, 2.5f);
            widener_.configure(0.0f, 0.0f, true);
            reverb_.configure(0.0f);
            break;

        case DspPresetId::KaraokeHall:
            // Gate -46dB, HPF 100Hz, Comp -20dB 4.0:1, Stereo 175% 22ms, Reverb 28%
            noiseGate_.configure(-46.0f, 150.0f);
            eq_.configure(100.0f, 2.0f, 2.5f);
            compressor_.configure(-20.0f, 4.0f, 10.0f, 80.0f, 3.5f);
            widener_.configure(1.75f, 22.0f, false);
            reverb_.configure(0.28f);
            break;
    }

    appliedPresetVersion_ = ver;
}

void DspProcessorChain::processBlock(const float* vocalIn,
                                     const float* musicStereoIn,
                                     float* masterStereoOut,
                                     int32_t numFrames,
                                     int32_t vocalChannelCount) {
    if (numFrames <= 0) return;

    syncParametersIfNeeded();

    const float vGain = vocalGain_.load(std::memory_order_relaxed);
    const float mGain = musicGain_.load(std::memory_order_relaxed);
    const float outGain = masterGain_.load(std::memory_order_relaxed);

    const bool useGate = gateEnabled_.load(std::memory_order_relaxed);
    const bool useEq = eqEnabled_.load(std::memory_order_relaxed);
    const bool useComp = compEnabled_.load(std::memory_order_relaxed);
    const bool useStereo = stereoEnabled_.load(std::memory_order_relaxed);
    const bool useReverb = reverbEnabled_.load(std::memory_order_relaxed);
    const bool useDucking = duckingEnabled_.load(std::memory_order_relaxed);

    float vocalSumSq = 0.0f;
    float musicSumSq = 0.0f;
    float masterSumSq = 0.0f;

    for (int32_t i = 0; i < numFrames; ++i) {
        // 1. Sum vocal input to mono core for clean vocal DSP processing
        float vMono = 0.0f;
        if (vocalChannelCount >= 2) {
            vMono = 0.5f * (vocalIn[i * 2] + vocalIn[i * 2 + 1]);
        } else {
            vMono = vocalIn[i];
        }
        vMono *= vGain;

        // 2. Noise Gate
        if (useGate) {
            vMono = noiseGate_.processSample(vMono);
        }

        // 3. Parametric EQ (HPF + Presence + High Shelf)
        if (useEq) {
            vMono = eq_.processSample(vMono);
        }

        // 4. Compressor & -0.5dB Hard Limiter
        if (useComp) {
            vMono = compressor_.processSample(vMono);
        }

        vocalSumSq += vMono * vMono;

        // 5. Sidechain Auto-Ducking (-2.5dB when vocal active, 250ms release)
        const float duckGain = sidechain_.computeMusicDuckGain(vMono, useDucking);

        // 6. Stereo Widener (Mid-Side + Haas Effect) on Vocal
        float vLeft = vMono;
        float vRight = vMono;
        if (useStereo) {
            widener_.processFrame(vMono, vLeft, vRight);
        }

        // 7. Schroeder Reverb on Vocal
        if (useReverb) {
            reverb_.processStereoFrame(vLeft, vRight, vLeft, vRight);
        }

        // 8. Karaoke Music Stereo Input + Ducking
        const float mLeft = musicStereoIn[i * 2] * mGain * duckGain;
        const float mRight = musicStereoIn[i * 2 + 1] * mGain * duckGain;
        musicSumSq += 0.5f * (mLeft * mLeft + mRight * mRight);

        // 9. Master Mix + Final -0.5dB Safety Limiter
        const float mixL = softHardLimit((vLeft + mLeft) * outGain);
        const float mixR = softHardLimit((vRight + mRight) * outGain);

        masterStereoOut[i * 2] = mixL;
        masterStereoOut[i * 2 + 1] = mixR;
        masterSumSq += 0.5f * (mixL * mixL + mixR * mixR);
    }

    const float invFrames = 1.0f / static_cast<float>(numFrames);
    vocalMeterRms_.store(std::sqrt(vocalSumSq * invFrames), std::memory_order_relaxed);
    musicMeterRms_.store(std::sqrt(musicSumSq * invFrames), std::memory_order_relaxed);
    masterMeterRms_.store(std::sqrt(masterSumSq * invFrames), std::memory_order_relaxed);
    duckReductionDb_.store(sidechain_.getLastDuckDb(), std::memory_order_relaxed);
}

} // namespace rsplive
