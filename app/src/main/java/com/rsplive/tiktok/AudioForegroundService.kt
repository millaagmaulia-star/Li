package com.rsplive.tiktok

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

object UsbAudioInspector {
    fun detectUsbAudio(audioManager: AudioManager): UsbAudioDeviceStatus {
        val inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)

        val usbIn = inputs.firstOrNull { isUsbDevice(it) }
        val usbOut = outputs.firstOrNull { isUsbDevice(it) }

        val isConnected = usbIn != null || usbOut != null
        val rawName = (usbOut?.productName ?: usbIn?.productName)?.toString()?.trim()
        val displayName = when {
            !isConnected -> "Internal Audio"
            !rawName.isNullOrBlank() -> rawName
            else -> "USB Soundcard F999"
        }

        return UsbAudioDeviceStatus(
            isUsbConnected = isConnected,
            deviceName = displayName,
            inputDeviceId = usbIn?.id ?: 0,
            outputDeviceId = usbOut?.id ?: 0
        )
    }

    private fun isUsbDevice(info: AudioDeviceInfo): Boolean {
        return info.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            info.type == AudioDeviceInfo.TYPE_USB_HEADSET
    }
}

class AudioForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var captureJob: Job? = null
    private var telemetryJob: Job? = null

    private var audioManager: AudioManager? = null
    private var mediaProjection: MediaProjection? = null
    private var playbackCaptureRecord: AudioRecord? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshUsbDevicesAndRoute()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshUsbDevicesAndRoute()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager?.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
        refreshUsbDevicesAndRoute(restartIfRunning = false)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopEngineAndSelf()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                val resultCode = intent?.getIntExtra(EXTRA_PROJECTION_RESULT_CODE, Activity.RESULT_CANCELED)
                    ?: Activity.RESULT_CANCELED
                val projectionData = intent?.let {
                    IntentCompat.getParcelableExtra(it, EXTRA_PROJECTION_DATA, Intent::class.java)
                }
                val hasProjection = (resultCode == Activity.RESULT_OK && projectionData != null)

                val usb = audioManager?.let { UsbAudioInspector.detectUsbAudio(it) }
                    ?: UsbAudioDeviceStatus()
                AudioEngineStateStore.update { it.copy(usbStatus = usb) }

                val fgType = resolveForegroundServiceType(hasProjection)
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    buildNotification(usb),
                    fgType
                )

                startAudioPipeline(resultCode, projectionData, usb)
            }
        }
        return START_STICKY
    }

    private fun resolveForegroundServiceType(hasProjection: Boolean): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (hasProjection) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            type
        } else {
            if (hasProjection) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        }
    }

    private fun startAudioPipeline(
        projectionResultCode: Int,
        projectionData: Intent?,
        usb: UsbAudioDeviceStatus
    ) {
        acquireWakeLock()

        val state = AudioEngineStateStore.current()
        NativeAudioEngine.setGains(state.vocalGain, state.musicGain, state.masterGain)
        NativeAudioEngine.setPreset(state.selectedPreset)
        NativeAudioEngine.setEffectEnabled(DspEffectType.NOISE_GATE, state.gateEnabled)
        NativeAudioEngine.setEffectEnabled(DspEffectType.COMPRESSOR, state.compressorEnabled)
        NativeAudioEngine.setEffectEnabled(DspEffectType.STEREO_WIDENER, state.stereoWidenerEnabled)
        NativeAudioEngine.setEffectEnabled(DspEffectType.EQ, state.eqEnabled)
        NativeAudioEngine.setEffectEnabled(DspEffectType.REVERB, state.reverbEnabled)
        NativeAudioEngine.setDuckingEnabled(state.duckingEnabled)

        val started = NativeAudioEngine.startEngine(usb.inputDeviceId, usb.outputDeviceId)
        if (!started) {
            AudioEngineStateStore.update {
                it.copy(
                    isEngineRunning = false,
                    isPlaybackCaptureActive = false,
                    statusMessage = "Gagal membuka stream audio Oboe 48kHz"
                )
            }
            stopEngineAndSelf()
            return
        }

        val captureActive = if (projectionResultCode == Activity.RESULT_OK && projectionData != null) {
            startInternalPlaybackCapture(projectionResultCode, projectionData)
        } else {
            false
        }

        AudioEngineStateStore.update {
            it.copy(
                isEngineRunning = true,
                isPlaybackCaptureActive = captureActive,
                usbStatus = usb,
                statusMessage = null
            )
        }

        startTelemetryLoop()
    }

    @SuppressLint("MissingPermission")
    private fun startInternalPlaybackCapture(resultCode: Int, data: Intent): Boolean {
        stopPlaybackCapture()
        return try {
            val mpManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = mpManager.getMediaProjection(resultCode, data) ?: return false

            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopPlaybackCapture()
                    AudioEngineStateStore.update { it.copy(isPlaybackCaptureActive = false) }
                }
            }, mainHandler)

            val captureConfig = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .excludeUid(Process.myUid())
                .build()

            val audioFormat = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(SAMPLE_RATE_HZ)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()

            val minBufBytes = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_FLOAT
            ).coerceAtLeast(FRAMES_PER_CAPTURE_READ * 2 * Float.SIZE_BYTES)

            val record = AudioRecord.Builder()
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(minBufBytes * 2)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()

            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                projection.stop()
                return false
            }

            mediaProjection = projection
            playbackCaptureRecord = record
            record.startRecording()

            captureJob = serviceScope.launch(Dispatchers.IO) {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
                val floatBuffer = FloatArray(FRAMES_PER_CAPTURE_READ * 2)
                while (isActive && NativeAudioEngine.isRunning()) {
                    val floatsRead = record.read(
                        floatBuffer,
                        0,
                        floatBuffer.size,
                        AudioRecord.READ_BLOCKING
                    )
                    if (floatsRead > 0) {
                        val framesRead = floatsRead / 2
                        if (framesRead > 0) {
                            NativeAudioEngine.pushKaraokeAudio(floatBuffer, framesRead)
                        }
                    } else if (floatsRead < 0) {
                        delay(5L)
                    }
                }
            }
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
    }

    private fun stopPlaybackCapture() {
        captureJob?.cancel()
        captureJob = null
        try {
            playbackCaptureRecord?.let { rec ->
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
                rec.release()
            }
        } catch (_: IllegalStateException) {
        }
        playbackCaptureRecord = null

        try {
            mediaProjection?.stop()
        } catch (_: IllegalStateException) {
        }
        mediaProjection = null
    }

    private fun startTelemetryLoop() {
        telemetryJob?.cancel()
        telemetryJob = serviceScope.launch(Dispatchers.Default) {
            val telemetry = FloatArray(4)
            while (isActive && NativeAudioEngine.isRunning()) {
                NativeAudioEngine.readTelemetry(telemetry)
                AudioEngineStateStore.update {
                    it.copy(
                        vocalMeterRms = telemetry[0],
                        musicMeterRms = telemetry[1],
                        masterMeterRms = telemetry[2],
                        duckReductionDb = telemetry[3]
                    )
                }
                delay(45L)
            }
        }
    }

    private fun refreshUsbDevicesAndRoute(restartIfRunning: Boolean = true) {
        val manager = audioManager ?: return
        val prev = AudioEngineStateStore.current().usbStatus
        val updated = UsbAudioInspector.detectUsbAudio(manager)
        AudioEngineStateStore.update { it.copy(usbStatus = updated) }

        val deviceChanged = prev.inputDeviceId != updated.inputDeviceId ||
            prev.outputDeviceId != updated.outputDeviceId ||
            prev.isUsbConnected != updated.isUsbConnected

        if (restartIfRunning && deviceChanged && NativeAudioEngine.isRunning()) {
            NativeAudioEngine.restartWithDevices(updated.inputDeviceId, updated.outputDeviceId)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildNotification(updated))
        }
    }

    private fun stopEngineAndSelf() {
        telemetryJob?.cancel()
        telemetryJob = null
        stopPlaybackCapture()
        NativeAudioEngine.stopEngine()
        releaseWakeLock()
        AudioEngineStateStore.update {
            it.copy(
                isEngineRunning = false,
                isPlaybackCaptureActive = false,
                vocalMeterRms = 0f,
                musicMeterRms = 0f,
                masterMeterRms = 0f,
                duckReductionDb = 0f
            )
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "rspLive:AudioEngineWakeLock")
        }
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire(6 * 60 * 60 * 1000L) // Max 6 hours live session
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: RuntimeException) {
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            getString(R.string.notification_channel_id),
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.app_subtitle)
            setShowBadge(false)
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(usb: UsbAudioDeviceStatus): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            101,
            Intent(this, AudioForegroundService::class.java).apply {
                action = ACTION_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val bodyText = if (usb.isUsbConnected) {
            "${usb.deviceName} • 48kHz Stereo Aktif"
        } else {
            getString(R.string.notification_body_internal)
        }

        return NotificationCompat.Builder(this, getString(R.string.notification_channel_id))
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(bodyText)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openAppIntent)
            .addAction(
                android.R.drawable.ic_media_pause,
                getString(R.string.notification_action_stop),
                stopIntent
            )
            .build()
    }

    override fun onDestroy() {
        audioManager?.unregisterAudioDeviceCallback(audioDeviceCallback)
        stopPlaybackCapture()
        NativeAudioEngine.stopEngine()
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.rsplive.tiktok.action.START_ENGINE"
        const val ACTION_STOP = "com.rsplive.tiktok.action.STOP_ENGINE"
        const val EXTRA_PROJECTION_RESULT_CODE = "extra_projection_result_code"
        const val EXTRA_PROJECTION_DATA = "extra_projection_data"
        private const val NOTIFICATION_ID = 7999
        private const val SAMPLE_RATE_HZ = 48000
        private const val FRAMES_PER_CAPTURE_READ = 256
    }
}
