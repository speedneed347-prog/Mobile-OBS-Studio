package com.example.mobileobs.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.mobileobs.data.model.RecordingStatus
import com.example.mobileobs.data.model.VideoResolutionPreset
import com.example.mobileobs.ui.StudioViewModel
import com.example.mobileobs.ui.components.AudioVuMeterBar
import com.example.mobileobs.ui.components.RackPanel
import com.example.mobileobs.ui.components.formatBytes
import com.example.mobileobs.ui.components.formatShortDuration
import com.example.mobileobs.ui.components.formatTimecode
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RackBorder
import com.example.ui.theme.RackSurface
import com.example.ui.theme.SignalCyan
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.TallyRed
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AudioRecordingScreen(
    viewModel: StudioViewModel
) {
    val context = LocalContext.current
    val settings by viewModel.streamSettings.collectAsStateWithLifecycle()
    val audioLevels by viewModel.audioLevels.collectAsStateWithLifecycle()
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val capabilities by viewModel.capabilities.collectAsStateWithLifecycle()
    val recordings by viewModel.recordings.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.updateSettings { it.copy(micEnabled = true, micMuted = false) }
        }
    }

    val isRecording = telemetry.recordingStatus == RecordingStatus.RECORDING
    val dateFmt = remember { SimpleDateFormat("MMM dd, HH:mm", Locale.US) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                shape = SegmentedButtonDefaults.itemShape(0, 2),
                modifier = Modifier.testTag("tab_audio_console")
            ) {
                Text("Audio Mixer")
            }
            SegmentedButton(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                shape = SegmentedButtonDefaults.itemShape(1, 2),
                modifier = Modifier.testTag("tab_local_recording")
            ) {
                Text("Recording (${recordings.size})")
            }
        }

        if (selectedTab == 0) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Video Audio Channel
                RackPanel(
                    title = "Video Source Audio",
                    icon = Icons.AutoMirrored.Filled.VolumeUp,
                    trailing = {
                        OutlinedButton(
                            onClick = { viewModel.updateSettings { it.copy(videoMuted = !it.videoMuted) } },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            border = BorderStroke(1.dp, if (settings.videoMuted) TallyRed else RackBorder),
                            modifier = Modifier.testTag("audio_video_mute_button")
                        ) {
                            Icon(
                                imageVector = if (settings.videoMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = stringResource(R.string.cd_mute_video),
                                tint = if (settings.videoMuted) TallyRed else SignalCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (settings.videoMuted) "Muted" else "Active")
                        }
                    }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Broadcast Level", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        Text(
                            text = "${String.format(Locale.US, "%.1f", audioLevels.videoPeakDb)} dB • ${(settings.videoVolume * 100).toInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = SignalCyan
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    AudioVuMeterBar(levelDb = audioLevels.videoPeakDb)
                    Slider(
                        value = settings.videoVolume,
                        onValueChange = { v -> viewModel.updateSettings { it.copy(videoVolume = v) } },
                        valueRange = 0f..1.5f,
                        colors = SliderDefaults.colors(thumbColor = SignalCyan, activeTrackColor = SignalCyan)
                    )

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
                            Icon(Icons.Default.Headphones, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(18.dp))
                            Column {
                                Text("Local Speaker Monitor", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                                Text("Turn off to silence phone speaker while still streaming video audio", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                            }
                        }
                        Switch(
                            checked = settings.monitorAudioEnabled,
                            onCheckedChange = { enabled ->
                                viewModel.updateSettings { it.copy(monitorAudioEnabled = enabled) }
                            },
                            modifier = Modifier.testTag("speaker_monitor_switch")
                        )
                    }
                }

                // Microphone Input Channel
                RackPanel(
                    title = "Microphone Input (Voiceover)",
                    icon = Icons.Default.Mic,
                    trailing = {
                        Switch(
                            checked = settings.micEnabled,
                            onCheckedChange = { enable ->
                                if (enable) {
                                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                        viewModel.updateSettings { it.copy(micEnabled = true, micMuted = false) }
                                    } else {
                                        micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                } else {
                                    viewModel.updateSettings { it.copy(micEnabled = false) }
                                }
                            },
                            modifier = Modifier.testTag("mic_enable_switch")
                        )
                    }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (settings.micEnabled) "Live Mic Feed Mixed into Stream" else "Enable to mix microphone audio",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        Text(
                            text = "${String.format(Locale.US, "%.1f", audioLevels.micPeakDb)} dB",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (settings.micEnabled) SignalGreen else TextMuted
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    AudioVuMeterBar(levelDb = audioLevels.micPeakDb)
                    Slider(
                        value = settings.micVolume,
                        onValueChange = { v -> viewModel.updateSettings { it.copy(micVolume = v) } },
                        enabled = settings.micEnabled,
                        valueRange = 0f..1.5f,
                        colors = SliderDefaults.colors(thumbColor = SignalGreen, activeTrackColor = SignalGreen)
                    )
                    if (settings.micEnabled) {
                        OutlinedButton(
                            onClick = { viewModel.updateSettings { it.copy(micMuted = !it.micMuted) } },
                            border = BorderStroke(1.dp, if (settings.micMuted) TallyRed else RackBorder),
                            modifier = Modifier.testTag("mic_mute_button")
                        ) {
                            Icon(
                                imageVector = if (settings.micMuted) Icons.Default.MicOff else Icons.Default.Mic,
                                contentDescription = stringResource(R.string.cd_mute_mic),
                                tint = if (settings.micMuted) TallyRed else SignalGreen,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (settings.micMuted) "Unmute Microphone" else "Mute Microphone")
                        }
                    }
                }

                // Master Bus & A/V Synchronization Telemetry
                RackPanel(
                    title = "Master Output Bus & A/V Sync",
                    icon = Icons.Default.GraphicEq
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("AAC-LC Stereo Output", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        Text(
                            text = "${settings.audioSampleRateHz / 1000.0} kHz • ${settings.audioBitrateKbps} kbps",
                            style = MaterialTheme.typography.labelMedium,
                            color = SignalCyan
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    AudioVuMeterBar(levelDb = audioLevels.masterPeakDb)
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val offset = telemetry.avSyncOffsetMs
                        val syncHealthy = abs(offset) <= 120L
                        Icon(
                            Icons.Default.Sync,
                            contentDescription = null,
                            tint = if (syncHealthy) SignalGreen else StudioAmber,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "A/V Sync Drift: ${offset} ms (${if (syncHealthy) "Locked" else "Adjusting"})",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (syncHealthy) SignalGreen else StudioAmber
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        } else {
            // Local Recording Tab
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 20.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                item {
                    RackPanel(
                        title = "Local MP4 Recorder (Includes Overlays & Audio)",
                        icon = Icons.Default.FiberManualRecord
                    ) {
                        if (isRecording) {
                            Surface(
                                color = TallyRed.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, TallyRed.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = telemetry.recordingFileName ?: "Recording...",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${formatTimecode(telemetry.recordingDurationMs)} • ${formatBytes(telemetry.recordingFileSizeBytes)}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = StudioAmber
                                        )
                                    }
                                    Button(
                                        onClick = { viewModel.stopRecording() },
                                        colors = ButtonDefaults.buttonColors(containerColor = TallyRed, contentColor = TextPrimary),
                                        modifier = Modifier.testTag("recording_tab_stop_button")
                                    ) {
                                        Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Stop")
                                    }
                                }
                            }
                        } else {
                            Text("Recording Resolution", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                            Spacer(modifier = Modifier.height(6.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                capabilities.supportedResolutions.forEach { preset ->
                                    FilterChip(
                                        selected = settings.recordingQualityHeight == preset.height,
                                        onClick = {
                                            viewModel.updateSettings {
                                                it.copy(
                                                    recordingQualityHeight = preset.height,
                                                    recordingBitrateKbps = (preset.recommendedBitrateKbps * 1.4f).toInt()
                                                )
                                            }
                                        },
                                        label = { Text("${preset.height}p") },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = SignalCyan.copy(alpha = 0.18f),
                                            selectedLabelColor = SignalCyan
                                        )
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Recording Bitrate", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                Text("${settings.recordingBitrateKbps} kbps", style = MaterialTheme.typography.labelMedium, color = SignalCyan)
                            }
                            Slider(
                                value = settings.recordingBitrateKbps.toFloat(),
                                onValueChange = { kbps ->
                                    viewModel.updateSettings { it.copy(recordingBitrateKbps = kbps.toInt()) }
                                },
                                valueRange = 1200f..12000f,
                                colors = SliderDefaults.colors(thumbColor = SignalCyan, activeTrackColor = SignalCyan)
                            )
                            Text(
                                text = "Saved to Movies/MobileOBSStudio (Scoped Storage)",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = { viewModel.startRecording() },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("recording_tab_start_button"),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = TallyRed, contentColor = TextPrimary)
                            ) {
                                Icon(Icons.Default.FiberManualRecord, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Start Local MP4 Recording", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                if (recordings.isEmpty()) {
                    item {
                        Surface(
                            color = RackSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, RackBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.VideoFile, contentDescription = null, tint = TextMuted, modifier = Modifier.size(32.dp))
                                Text("No Saved Recordings Yet", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                Text(
                                    "Recordings capture the live OpenGL composited video with your logo, watermark, and mixed audio.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                            }
                        }
                    }
                } else {
                    items(recordings, key = { it.id }) { rec ->
                        Surface(
                            color = RackSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, RackBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Default.VideoFile, contentDescription = null, tint = SignalCyan, modifier = Modifier.size(28.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = rec.fileName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${rec.width}×${rec.height} • ${formatShortDuration(rec.durationMs)} • ${formatBytes(rec.fileSizeBytes)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextSecondary
                                    )
                                    Text(
                                        text = "${dateFmt.format(Date(rec.createdAt))} • ${rec.status}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (rec.status == "COMPLETED") SignalGreen else StudioAmber
                                    )
                                }
                                IconButton(onClick = {
                                    runCatching {
                                        val intent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(Uri.parse(rec.contentUriString), "video/mp4")
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(intent)
                                    }
                                }) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "Play recording", tint = SignalCyan)
                                }
                                IconButton(onClick = {
                                    runCatching {
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "video/mp4"
                                            putExtra(Intent.EXTRA_STREAM, Uri.parse(rec.contentUriString))
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(share, "Share Recording"))
                                    }
                                }) {
                                    Icon(Icons.Default.Share, contentDescription = "Share recording", tint = TextPrimary)
                                }
                                IconButton(onClick = { viewModel.deleteRecording(rec) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete recording", tint = TallyRed)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
