package com.rsplive.tiktok

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class DspPreset(
    val index: Int,
    val title: String,
    val specSummary: String
) {
    LIVE_POP_BALLAD(
        index = 0,
        title = "Live Pop & Ballad",
        specSummary = "Gate -48dB • HPF 90Hz • Comp 3.5:1 • Stereo 135% 14ms • Rev 18%"
    ),
    POWER_ROCK_DANGDUT(
        index = 1,
        title = "Power & Rock/Dangdut",
        specSummary = "Gate -42dB • HPF 110Hz • +3.5dB • Comp 5.0:1 • Stereo 150% 18ms • Rev 12%"
    ),
    PODCAST_NGOBROL(
        index = 2,
        title = "Podcast / Ngobrol",
        specSummary = "Gate -45dB • HPF 80Hz • Comp 3.0:1 • Stereo 100% Mono Center • Rev 0%"
    ),
    KARAOKE_HALL(
        index = 3,
        title = "Karaoke Hall",
        specSummary = "Gate -46dB • HPF 100Hz • Comp 4.0:1 • Stereo 175% 22ms • Rev 28%"
    )
}

enum class DspEffectType(val index: Int, val label: String, val detail: String) {
    NOISE_GATE(0, "Noise Gate", "Potong desis kipas & ruangan"),
    COMPRESSOR(1, "Compressor", "Attack 10ms • Rel 80ms • Limiter -0.5dB"),
    STEREO_WIDENER(2, "Stereo Widener", "Mid-Side + Haas Delay 14–22ms"),
    EQ(3, "EQ", "HPF 80–110Hz • Presence • High Shelf"),
    REVERB(4, "Reverb", "Schroeder / Freeverb Vocal Space")
}

data class UsbAudioDeviceStatus(
    val isUsbConnected: Boolean = false,
    val deviceName: String = "Internal Audio",
    val inputDeviceId: Int = 0,
    val outputDeviceId: Int = 0
)

data class AudioEngineUiState(
    val isEngineRunning: Boolean = false,
    val isPlaybackCaptureActive: Boolean = false,
    val usbStatus: UsbAudioDeviceStatus = UsbAudioDeviceStatus(),
    val vocalGain: Float = 1.0f,
    val musicGain: Float = 0.85f,
    val masterGain: Float = 1.0f,
    val selectedPreset: DspPreset = DspPreset.LIVE_POP_BALLAD,
    val gateEnabled: Boolean = true,
    val compressorEnabled: Boolean = true,
    val stereoWidenerEnabled: Boolean = true,
    val eqEnabled: Boolean = true,
    val reverbEnabled: Boolean = true,
    val duckingEnabled: Boolean = true,
    val vocalMeterRms: Float = 0f,
    val musicMeterRms: Float = 0f,
    val masterMeterRms: Float = 0f,
    val duckReductionDb: Float = 0f,
    val statusMessage: String? = null
)

object AudioEngineStateStore {
    private val _state = MutableStateFlow(AudioEngineUiState())
    val state: StateFlow<AudioEngineUiState> = _state.asStateFlow()

    fun update(transform: (AudioEngineUiState) -> AudioEngineUiState) {
        _state.update(transform)
    }

    fun current(): AudioEngineUiState = _state.value
}

object NativeAudioEngine {
    @Volatile
    private var nativeLoaded = false

    init {
        try {
            System.loadLibrary("rsplive_dsp")
            nativeLoaded = true
        } catch (_: UnsatisfiedLinkError) {
            nativeLoaded = false
        }
    }

    fun startEngine(inputDeviceId: Int, outputDeviceId: Int): Boolean {
        if (!nativeLoaded) return false
        return nativeStartEngine(inputDeviceId, outputDeviceId)
    }

    fun stopEngine() {
        if (!nativeLoaded) return
        nativeStopEngine()
    }

    fun restartWithDevices(inputDeviceId: Int, outputDeviceId: Int): Boolean {
        if (!nativeLoaded) return false
        return nativeRestartWithDevices(inputDeviceId, outputDeviceId)
    }

    fun isRunning(): Boolean {
        if (!nativeLoaded) return false
        return nativeIsRunning()
    }

    fun pushKaraokeAudio(pcmStereoData: FloatArray, numFrames: Int) {
        if (!nativeLoaded) return
        nativePushKaraokeAudio(pcmStereoData, numFrames)
    }

    fun setGains(vocalGain: Float, musicGain: Float, masterGain: Float) {
        if (!nativeLoaded) return
        nativeSetGains(vocalGain, musicGain, masterGain)
    }

    fun setPreset(preset: DspPreset) {
        if (!nativeLoaded) return
        nativeSetPreset(preset.index)
    }

    fun setEffectEnabled(effect: DspEffectType, enabled: Boolean) {
        if (!nativeLoaded) return
        nativeSetEffectEnabled(effect.index, enabled)
    }

    fun setDuckingEnabled(enabled: Boolean) {
        if (!nativeLoaded) return
        nativeSetDuckingEnabled(enabled)
    }

    fun readTelemetry(outBuffer: FloatArray) {
        if (!nativeLoaded || outBuffer.size < 4) {
            outBuffer.fill(0f)
            return
        }
        nativeGetTelemetry(outBuffer)
    }

    private external fun nativeStartEngine(inputDeviceId: Int, outputDeviceId: Int): Boolean
    private external fun nativeStopEngine()
    private external fun nativeRestartWithDevices(inputDeviceId: Int, outputDeviceId: Int): Boolean
    private external fun nativeIsRunning(): Boolean
    private external fun nativePushKaraokeAudio(pcmStereoData: FloatArray, numFrames: Int)
    private external fun nativeSetGains(vocalGain: Float, musicGain: Float, masterGain: Float)
    private external fun nativeSetPreset(presetIndex: Int)
    private external fun nativeSetEffectEnabled(effectIndex: Int, enabled: Boolean)
    private external fun nativeSetDuckingEnabled(enabled: Boolean)
    private external fun nativeGetTelemetry(outTelemetry: FloatArray)
}
