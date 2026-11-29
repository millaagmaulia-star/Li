package com.rsplive.tiktok

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build
import kotlin.math.tanh

class CleanAudioRouter(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var audioTrack: AudioTrack? = null
    private var equalizer: Equalizer? = null
    private var dynamicsProcessing: DynamicsProcessing? = null

    // Kunci Master Out maksimal 85% (0.85f) agar bersih tanpa clipping di F999
    var masterOutGain: Float = 0.80f
        set(value) {
            field = value.coerceIn(0.0f, 0.85f)
            audioTrack?.setVolume(field)
        }

    /**
     * Menyiapkan jalur output satu arah (48kHz, USAGE_MEDIA)
     * Tanpa mic monitoring / loopback agar tidak mantul atau double di TikTok Live
     */
    fun initCleanOutput(): AudioTrack {
        release()

        // Pastikan mode audio normal (bukan MODE_IN_COMMUNICATION yang memicu routing ganda)
        audioManager.mode = AudioManager.MODE_NORMAL
        audioManager.isSpeakerphoneOn = false

        val sampleRate = 48000
        val channelConfig = AudioFormat.CHANNEL_OUT_STEREO
        val audioFormat = AudioFormat.ENCODING_PCM_16BIT

        val minBufferSize = AudioTrack.getMinBufferSize(sampleRate, channelConfig, audioFormat)
        val bufferSize = (minBufferSize * 2).coerceAtLeast(4096)

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(sampleRate)
            .setChannelMask(channelConfig)
            .setEncoding(audioFormat)
            .build()

        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        // Arahkan output khusus ke Bluetooth F999 (jalur Accompany/Musik) atau kabel analog
        // Hindari mengirim balik ke USB OTG yang sedang dipakai oleh TikTok Live
        routeToExternalMusicChannel(track)

        track.setVolume(masterOutGain)
        setupStudioClarityDSP(track.audioSessionId)

        audioTrack = track
        return track
    }

    /**
     * Mengarahkan output aplikasi ke jalur musik F999 (Bluetooth A2DP / Wired)
     */
    private fun routeToExternalMusicChannel(track: AudioTrack) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)

            // Prioritas 1: Bluetooth F999 (Media Audio)
            val btA2dp = outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
            }
            if (btA2dp != null) {
                track.setPreferredDevice(btA2dp)
                return
            }

            // Prioritas 2: Jack 3.5mm (jika memakai splitter ke lubang Accompany F999)
            val wiredDevice = outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
            }
            if (wiredDevice != null) {
                track.setPreferredDevice(wiredDevice)
            }
        }
    }

    /**
     * Mengaktifkan DSP kejernihan audio (Equalizer + Limiter anti-pecah)
     */
    private fun setupStudioClarityDSP(audioSessionId: Int) {
        try {
            // 1. Equalizer untuk kejernihan vokal & musik
            equalizer = Equalizer(0, audioSessionId).apply {
                enabled = true
                val bands = numberOfBands.toInt()
                for (i in 0 until bands) {
                    val freqHz = getCenterFreq(i.toShort()) / 1000
                    when {
                        freqHz < 120 -> setBandLevel(i.toShort(), 150)   // Bass lembut (+1.5 dB)
                        freqHz in 250..500 -> setBandLevel(i.toShort(), -150) // Kurangi suara mendem (-1.5 dB)
                        freqHz in 2000..5000 -> setBandLevel(i.toShort(), 250) // Kejernihan detail (+2.5 dB)
                        freqHz > 8000 -> setBandLevel(i.toShort(), 200)  // Air/Sparkle (+2.0 dB)
                    }
                }
            }

            // 2. DynamicsProcessing Limiter (Android 9+) agar suara tidak pecah saat Master Out naik
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val config = DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                    2,
                    true, 5,
                    true, 5,
                    true, 5,
                    true
                ).build()

                dynamicsProcessing = DynamicsProcessing(0, audioSessionId, config).apply {
                    enabled = true
                    val limiter = DynamicsProcessing.Limiter(
                        true,
                        true,
                        0,
                        1.0f,
                        60.0f,
                        10.0f,
                        -1.5f, // Batas puncak aman -1.5 dB sebelum masuk F999
                        0.0f
                    )
                    setLimiterAllChannelsTo(limiter)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * Fungsi soft-limiter untuk buffer PCM 16-bit sebelum ditulis ke AudioTrack
     * Mencegah distorsi digital jika sinyal audio terlalu tinggi
     */
    fun applySoftLimiterAndWrite(pcmData: ShortArray, offset: Int = 0, size: Int = pcmData.size) {
        val track = audioTrack ?: return
        val processed = ShortArray(size)
        val gain = masterOutGain

        for (i in 0 until size) {
            val sample = (pcmData[offset + i] / 32768.0) * gain
            // Soft-clipping halus menggunakan fungsi tanh
            val limited = tanh(sample * 1.15) / tanh(1.15)
            processed[i] = (limited * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
        }

        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
            track.play()
        }
        track.write(processed, 0, size)
    }

    fun release() {
        try {
            dynamicsProcessing?.release()
            equalizer?.release()
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {
        } finally {
            dynamicsProcessing = null
            equalizer = null
            audioTrack = null
        }
    }
}
