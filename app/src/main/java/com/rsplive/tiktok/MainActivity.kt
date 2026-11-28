package com.rsplive.tiktok

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SettingsInputComponent
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SurroundSound
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rsplive.tiktok.ui.theme.NeonCyan
import com.rsplive.tiktok.ui.theme.NeonEmerald
import com.rsplive.tiktok.ui.theme.NeonMagenta
import com.rsplive.tiktok.ui.theme.RspLiveTheme
import com.rsplive.tiktok.ui.theme.StudioAmber
import com.rsplive.tiktok.ui.theme.StudioCrimson
import com.rsplive.tiktok.ui.theme.StudioObsidian
import com.rsplive.tiktok.ui.theme.StudioRackBorder
import com.rsplive.tiktok.ui.theme.StudioRackDark
import com.rsplive.tiktok.ui.theme.StudioRackElevated
import com.rsplive.tiktok.ui.theme.TextMuted
import com.rsplive.tiktok.ui.theme.TextPrimary
import com.rsplive.tiktok.ui.theme.TextSecondary
import kotlin.math.log10
import kotlin.math.roundToInt

class MixerViewModel : ViewModel() {
    val uiState = AudioEngineStateStore.state

    fun setVocalGain(gain: Float) {
        AudioEngineStateStore.update { it.copy(vocalGain = gain) }
        syncGains()
    }

    fun setMusicGain(gain: Float) {
        AudioEngineStateStore.update { it.copy(musicGain = gain) }
        syncGains()
    }

    fun setMasterGain(gain: Float) {
        AudioEngineStateStore.update { it.copy(masterGain = gain) }
        syncGains()
    }

    private fun syncGains() {
        val current = AudioEngineStateStore.current()
        NativeAudioEngine.setGains(current.vocalGain, current.musicGain, current.masterGain)
    }

    fun selectPreset(preset: DspPreset) {
        AudioEngineStateStore.update { state ->
            val isPodcast = preset == DspPreset.PODCAST_NGOBROL
            state.copy(
                selectedPreset = preset,
                reverbEnabled = !isPodcast && state.reverbEnabled
            )
        }
        NativeAudioEngine.setPreset(preset)
        if (preset == DspPreset.PODCAST_NGOBROL) {
            NativeAudioEngine.setEffectEnabled(DspEffectType.REVERB, false)
        }
    }

    fun toggleEffect(effect: DspEffectType, enabled: Boolean) {
        AudioEngineStateStore.update { state ->
            when (effect) {
                DspEffectType.NOISE_GATE -> state.copy(gateEnabled = enabled)
                DspEffectType.COMPRESSOR -> state.copy(compressorEnabled = enabled)
                DspEffectType.STEREO_WIDENER -> state.copy(stereoWidenerEnabled = enabled)
                DspEffectType.EQ -> state.copy(eqEnabled = enabled)
                DspEffectType.REVERB -> state.copy(reverbEnabled = enabled)
            }
        }
        NativeAudioEngine.setEffectEnabled(effect, enabled)
    }

    fun toggleDucking(enabled: Boolean) {
        AudioEngineStateStore.update { it.copy(duckingEnabled = enabled) }
        NativeAudioEngine.setDuckingEnabled(enabled)
    }

    fun refreshUsbStatus(audioManager: AudioManager) {
        val detected = UsbAudioInspector.detectUsbAudio(audioManager)
        AudioEngineStateStore.update { it.copy(usbStatus = detected) }
    }

    fun setStatusMessage(message: String?) {
        AudioEngineStateStore.update { it.copy(statusMessage = message) }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RspLiveTheme {
                RspLiveStudioApp()
            }
        }
    }
}

@Composable
fun RspLiveStudioApp(mixerViewModel: MixerViewModel = viewModel()) {
    val context = LocalContext.current
    val uiState by mixerViewModel.uiState.collectAsStateWithLifecycle()

    // Live USB OTG hot-plug monitoring even while engine is idle
    DisposableEffect(context) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        mixerViewModel.refreshUsbStatus(audioManager)
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                mixerViewModel.refreshUsbStatus(audioManager)
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                mixerViewModel.refreshUsbStatus(audioManager)
            }
        }
        audioManager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        onDispose {
            audioManager.unregisterAudioDeviceCallback(callback)
        }
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        startAudioForegroundService(
            context = context,
            resultCode = result.resultCode,
            data = result.data
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val recordGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

        if (!recordGranted) {
            mixerViewModel.setStatusMessage(context.getString(R.string.permission_audio_required))
            return@rememberLauncherForActivityResult
        }

        mixerViewModel.setStatusMessage(null)
        val mpManager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(mpManager.createScreenCaptureIntent())
    }

    fun requestAndStartEngine() {
        val requiredPermissions = buildList {
            if (ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.RECORD_AUDIO)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (requiredPermissions.isNotEmpty()) {
            permissionLauncher.launch(requiredPermissions.toTypedArray())
        } else {
            val mpManager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjectionLauncher.launch(mpManager.createScreenCaptureIntent())
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(StudioObsidian),
        containerColor = StudioObsidian,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            StudioBottomActionBar(
                isRunning = uiState.isEngineRunning,
                onToggleEngine = {
                    if (uiState.isEngineRunning) {
                        stopAudioForegroundService(context)
                    } else {
                        requestAndStartEngine()
                    }
                }
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF0E1522),
                            StudioObsidian,
                            Color(0xFF070A10)
                        )
                    )
                )
        ) {
            val isWideScreen = maxWidth >= 700.dp

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .widthIn(max = 960.dp)
                    .align(Alignment.TopCenter),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                StudioHeaderCard(uiState = uiState)

                uiState.statusMessage?.let { errorMsg ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = StudioCrimson.copy(alpha = 0.16f)),
                        border = BorderStroke(1.dp, StudioCrimson.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            text = errorMsg,
                            color = TextPrimary,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                SignalMonitorSection(uiState = uiState)

                if (isWideScreen) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            GainMixerSection(
                                uiState = uiState,
                                onVocalChange = mixerViewModel::setVocalGain,
                                onMusicChange = mixerViewModel::setMusicGain,
                                onMasterChange = mixerViewModel::setMasterGain
                            )
                            PresetSelectorSection(
                                selectedPreset = uiState.selectedPreset,
                                onSelectPreset = mixerViewModel::selectPreset
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            DspEffectsRackSection(
                                uiState = uiState,
                                onToggleEffect = mixerViewModel::toggleEffect,
                                onToggleDucking = mixerViewModel::toggleDucking
                            )
                        }
                    }
                } else {
                    GainMixerSection(
                        uiState = uiState,
                        onVocalChange = mixerViewModel::setVocalGain,
                        onMusicChange = mixerViewModel::setMusicGain,
                        onMasterChange = mixerViewModel::setMasterGain
                    )
                    PresetSelectorSection(
                        selectedPreset = uiState.selectedPreset,
                        onSelectPreset = mixerViewModel::selectPreset
                    )
                    DspEffectsRackSection(
                        uiState = uiState,
                        onToggleEffect = mixerViewModel::toggleEffect,
                        onToggleDucking = mixerViewModel::toggleDucking
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun StudioHeaderCard(uiState: AudioEngineUiState) {
    val usbConnected = uiState.usbStatus.isUsbConnected
    val badgeColor by animateColorAsState(
        targetValue = if (usbConnected) NeonEmerald else StudioAmber,
        animationSpec = tween(250),
        label = "usbBadgeColor"
    )
    val engineColor by animateColorAsState(
        targetValue = if (uiState.isEngineRunning) NeonMagenta else TextMuted,
        animationSpec = tween(250),
        label = "engineColor"
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = StudioRackDark),
        border = BorderStroke(1.dp, StudioRackBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(NeonCyan.copy(alpha = 0.28f), NeonMagenta.copy(alpha = 0.28f))
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.GraphicEq,
                            contentDescription = stringResource(R.string.app_name),
                            tint = NeonCyan,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall,
                            color = TextPrimary
                        )
                        Text(
                            text = stringResource(R.string.app_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Surface(
                    color = engineColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, engineColor.copy(alpha = 0.6f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(engineColor)
                        )
                        Text(
                            text = if (uiState.isEngineRunning) {
                                stringResource(R.string.status_engine_active)
                            } else {
                                stringResource(R.string.status_engine_idle)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = engineColor
                        )
                    }
                }
            }

            HorizontalDivider(color = StudioRackBorder)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Usb,
                        contentDescription = stringResource(R.string.status_usb_connected),
                        tint = badgeColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Text(
                            text = if (usbConnected) {
                                "${uiState.usbStatus.deviceName} • 48kHz Stereo"
                            } else {
                                stringResource(R.string.status_usb_disconnected)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = badgeColor,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (uiState.isPlaybackCaptureActive) {
                                stringResource(R.string.status_capture_active)
                            } else {
                                stringResource(R.string.status_capture_inactive)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }

                Surface(
                    color = StudioRackElevated,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, StudioRackBorder)
                ) {
                    Text(
                        text = "32-BIT FLOAT",
                        style = MaterialTheme.typography.labelMedium,
                        color = NeonCyan,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SignalMonitorSection(uiState: AudioEngineUiState) {
    val isDucking = uiState.isEngineRunning && uiState.duckReductionDb < -0.4f

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = StudioRackDark),
        border = BorderStroke(1.dp, StudioRackBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.section_meters),
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary
                )
                Surface(
                    color = if (isDucking) StudioAmber.copy(alpha = 0.2f) else StudioRackElevated,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(
                        1.dp,
                        if (isDucking) StudioAmber else StudioRackBorder
                    )
                ) {
                    Text(
                        text = if (isDucking) {
                            "DUCK ${"%.1f".format(uiState.duckReductionDb)}dB"
                        } else {
                            stringResource(R.string.ducking_badge)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isDucking) StudioAmber else TextMuted,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            MeterRow(label = "VOCAL", rms = uiState.vocalMeterRms, accentColor = NeonCyan)
            MeterRow(label = "MUSIC", rms = uiState.musicMeterRms, accentColor = NeonMagenta)
            MeterRow(label = "MASTER", rms = uiState.masterMeterRms, accentColor = NeonEmerald)
        }
    }
}

@Composable
private fun MeterRow(label: String, rms: Float, accentColor: Color) {
    val normalized = rmsToNormalizedMeter(rms)
    val animatedLevel by animateFloatAsState(
        targetValue = normalized,
        animationSpec = tween(durationMillis = 60),
        label = "meter_$label"
    )
    val dbText = if (rms <= 0.0001f) "-∞ dB" else "${"%.1f".format(20f * log10(rms))} dB"

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary,
            modifier = Modifier.width(58.dp)
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(StudioRackElevated)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animatedLevel.coerceIn(0f, 1f))
                    .height(10.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(accentColor, StudioAmber, StudioCrimson)
                        )
                    )
            )
        }
        Text(
            text = dbText,
            style = MaterialTheme.typography.labelMedium,
            color = TextPrimary,
            modifier = Modifier.width(58.dp)
        )
    }
}

@Composable
private fun GainMixerSection(
    uiState: AudioEngineUiState,
    onVocalChange: (Float) -> Unit,
    onMusicChange: (Float) -> Unit,
    onMasterChange: (Float) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = StudioRackDark),
        border = BorderStroke(1.dp, StudioRackBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Tune,
                    contentDescription = stringResource(R.string.section_mixer),
                    tint = NeonCyan,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.section_mixer),
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary
                )
            }

            GainSliderRow(
                label = stringResource(R.string.label_vocal_gain),
                icon = Icons.Filled.Mic,
                value = uiState.vocalGain,
                valueRange = 0f..2.0f,
                accentColor = NeonCyan,
                testTag = "slider_vocal_gain",
                onValueChange = onVocalChange
            )

            GainSliderRow(
                label = stringResource(R.string.label_music_gain),
                icon = Icons.Filled.MusicNote,
                value = uiState.musicGain,
                valueRange = 0f..1.5f,
                accentColor = NeonMagenta,
                testTag = "slider_music_gain",
                onValueChange = onMusicChange
            )

            GainSliderRow(
                label = stringResource(R.string.label_master_out),
                icon = Icons.Filled.VolumeUp,
                value = uiState.masterGain,
                valueRange = 0f..1.5f,
                accentColor = NeonEmerald,
                testTag = "slider_master_out",
                onValueChange = onMasterChange
            )
        }
    }
}

@Composable
private fun GainSliderRow(
    label: String,
    icon: ImageVector,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    accentColor: Color,
    testTag: String,
    onValueChange: (Float) -> Unit
) {
    val percent = (value * 100f).roundToInt()
    val dbStr = if (value <= 0.01f) "MUTE" else {
        val db = 20f * log10(value)
        if (db >= 0f) "+${"%.1f".format(db)} dB" else "${"%.1f".format(db)} dB"
    }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                    color = TextPrimary
                )
            }
            Text(
                text = "$percent% ($dbStr)",
                style = MaterialTheme.typography.labelMedium,
                color = accentColor
            )
        }

        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag),
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = StudioRackElevated
            )
        )
    }
}

@Composable
private fun PresetSelectorSection(
    selectedPreset: DspPreset,
    onSelectPreset: (DspPreset) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = StudioRackDark),
        border = BorderStroke(1.dp, StudioRackBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Headset,
                    contentDescription = stringResource(R.string.section_presets),
                    tint = NeonMagenta,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.section_presets),
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary
                )
            }

            val presets = DspPreset.entries
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.chunked(2).forEach { rowPresets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowPresets.forEach { preset ->
                            val isSelected = preset == selectedPreset
                            PresetButtonCard(
                                preset = preset,
                                isSelected = isSelected,
                                modifier = Modifier.weight(1f),
                                onClick = { onSelectPreset(preset) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetButtonCard(
    preset: DspPreset,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val containerColor = if (isSelected) NeonCyan.copy(alpha = 0.16f) else StudioRackElevated
    val borderColor = if (isSelected) NeonCyan else StudioRackBorder

    Surface(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag("preset_btn_${preset.index}"),
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = preset.title,
                style = MaterialTheme.typography.titleMedium,
                color = if (isSelected) NeonCyan else TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = preset.specSummary,
                style = MaterialTheme.typography.bodySmall,
                color = if (isSelected) TextPrimary.copy(alpha = 0.9f) else TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DspEffectsRackSection(
    uiState: AudioEngineUiState,
    onToggleEffect: (DspEffectType, Boolean) -> Unit,
    onToggleDucking: (Boolean) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = StudioRackDark),
        border = BorderStroke(1.dp, StudioRackBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.SettingsInputComponent,
                    contentDescription = stringResource(R.string.section_effects),
                    tint = NeonCyan,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.section_effects),
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary
                )
            }

            EffectSwitchRow(
                title = stringResource(R.string.effect_noise_gate),
                subtitle = DspEffectType.NOISE_GATE.detail,
                checked = uiState.gateEnabled,
                testTag = "switch_noise_gate",
                onCheckedChange = { onToggleEffect(DspEffectType.NOISE_GATE, it) }
            )
            HorizontalDivider(color = StudioRackBorder.copy(alpha = 0.6f))

            EffectSwitchRow(
                title = stringResource(R.string.effect_eq),
                subtitle = DspEffectType.EQ.detail,
                checked = uiState.eqEnabled,
                testTag = "switch_eq",
                onCheckedChange = { onToggleEffect(DspEffectType.EQ, it) }
            )
            HorizontalDivider(color = StudioRackBorder.copy(alpha = 0.6f))

            EffectSwitchRow(
                title = stringResource(R.string.effect_compressor),
                subtitle = DspEffectType.COMPRESSOR.detail,
                checked = uiState.compressorEnabled,
                testTag = "switch_compressor",
                onCheckedChange = { onToggleEffect(DspEffectType.COMPRESSOR, it) }
            )
            HorizontalDivider(color = StudioRackBorder.copy(alpha = 0.6f))

            EffectSwitchRow(
                title = stringResource(R.string.effect_stereo_widener),
                subtitle = DspEffectType.STEREO_WIDENER.detail,
                checked = uiState.stereoWidenerEnabled,
                testTag = "switch_stereo_widener",
                onCheckedChange = { onToggleEffect(DspEffectType.STEREO_WIDENER, it) }
            )
            HorizontalDivider(color = StudioRackBorder.copy(alpha = 0.6f))

            EffectSwitchRow(
                title = stringResource(R.string.effect_reverb),
                subtitle = DspEffectType.REVERB.detail,
                checked = uiState.reverbEnabled,
                testTag = "switch_reverb",
                onCheckedChange = { onToggleEffect(DspEffectType.REVERB, it) }
            )
            HorizontalDivider(color = StudioRackBorder.copy(alpha = 0.6f))

            EffectSwitchRow(
                title = stringResource(R.string.effect_auto_ducking),
                subtitle = "Turunkan musik -2.5dB otomatis saat vokal aktif (250ms)",
                checked = uiState.duckingEnabled,
                accentColor = StudioAmber,
                icon = Icons.Filled.SurroundSound,
                testTag = "switch_auto_ducking",
                onCheckedChange = onToggleDucking
            )
        }
    }
}

@Composable
private fun EffectSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    accentColor: Color = NeonCyan,
    icon: ImageVector? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = if (checked) accentColor else TextMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (checked) TextPrimary else TextSecondary
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = StudioObsidian,
                checkedTrackColor = accentColor,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = StudioRackElevated,
                uncheckedBorderColor = StudioRackBorder
            )
        )
    }
}

@Composable
private fun StudioBottomActionBar(
    isRunning: Boolean,
    onToggleEngine: () -> Unit
) {
    val buttonColor by animateColorAsState(
        targetValue = if (isRunning) StudioCrimson else NeonCyan,
        animationSpec = tween(250),
        label = "mainActionBtnColor"
    )
    val contentColor = if (isRunning) TextPrimary else StudioObsidian

    Surface(
        color = StudioRackDark.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, StudioRackBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Button(
                onClick = onToggleEngine,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .height(54.dp)
                    .testTag("btn_toggle_engine"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = buttonColor,
                    contentColor = contentColor
                ),
                contentPadding = PaddingValues(horizontal = 16.dp)
            ) {
                Icon(
                    imageVector = if (isRunning) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                    contentDescription = if (isRunning) {
                        stringResource(R.string.btn_stop_engine)
                    } else {
                        stringResource(R.string.btn_start_engine)
                    },
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isRunning) {
                        stringResource(R.string.btn_stop_engine)
                    } else {
                        stringResource(R.string.btn_start_engine)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }
    }
}

private fun rmsToNormalizedMeter(rms: Float): Float {
    if (rms <= 0.0001f) return 0f
    val db = 20f * log10(rms)
    // Map -60 dB .. 0 dB -> 0.0f .. 1.0f
    return ((db + 60f) / 60f).coerceIn(0f, 1f)
}

private fun startAudioForegroundService(context: Context, resultCode: Int, data: Intent?) {
    val intent = Intent(context, AudioForegroundService::class.java).apply {
        action = AudioForegroundService.ACTION_START
        putExtra(AudioForegroundService.EXTRA_PROJECTION_RESULT_CODE, resultCode)
        if (data != null) {
            putExtra(AudioForegroundService.EXTRA_PROJECTION_DATA, data)
        }
    }
    ContextCompat.startForegroundService(context, intent)
}

private fun stopAudioForegroundService(context: Context) {
    val intent = Intent(context, AudioForegroundService::class.java).apply {
        action = AudioForegroundService.ACTION_STOP
    }
    context.startService(intent)
}
