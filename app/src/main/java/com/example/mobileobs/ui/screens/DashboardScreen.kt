package com.example.mobileobs.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import com.example.mobileobs.data.model.StreamConnectionState
import com.example.mobileobs.data.model.VideoSourceMode
import com.example.mobileobs.ui.StudioViewModel
import com.example.mobileobs.ui.components.AudioVuMeterBar
import com.example.mobileobs.ui.components.BroadcastStatusBadge
import com.example.mobileobs.ui.components.LiveCompositorPreview
import com.example.mobileobs.ui.components.RackPanel
import com.example.mobileobs.ui.components.formatShortDuration
import com.example.mobileobs.ui.components.formatTimecode
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RackBorder
import com.example.ui.theme.RackSurface
import com.example.ui.theme.RackSurfaceElevated
import com.example.ui.theme.SignalCyan
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.TallyRed
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun DashboardScreen(
    viewModel: StudioViewModel,
    isExpandedWidth: Boolean,
    onNavigateToMedia: () -> Unit,
    onNavigateToOverlay: () -> Unit,
    onNavigateToAudioRec: () -> Unit,
    onNavigateToDestinations: () -> Unit,
    onNavigateToMonitor: () -> Unit
) {
    val context = LocalContext.current
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val playback by viewModel.playbackState.collectAsStateWithLifecycle()
    val capabilities by viewModel.capabilities.collectAsStateWithLifecycle()
    val destinations by viewModel.destinations.collectAsStateWithLifecycle()
    val settings by viewModel.streamSettings.collectAsStateWithLifecycle()
    val audioLevels by viewModel.audioLevels.collectAsStateWithLifecycle()
    val overlay by viewModel.overlayConfig.collectAsStateWithLifecycle()

    var useFrontCamera by remember { mutableStateOf(false) }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.importVideos(uris)
    }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.startStreaming()
    }

    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) viewModel.startCameraSource(useFrontCamera)
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            viewModel.updateSettings { it.copy(micEnabled = true, micMuted = false) }
        }
    }

    val screenCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val metrics = context.resources.displayMetrics
            viewModel.startScreenCapture(
                resultCode = result.resultCode,
                data = result.data!!,
                width = 1280,
                height = 720,
                densityDpi = metrics.densityDpi
            )
        }
    }

    val activeDestination = destinations.firstOrNull { it.isActive } ?: destinations.firstOrNull()
    val isLiveOrConnecting = telemetry.connectionState == StreamConnectionState.LIVE ||
        telemetry.connectionState == StreamConnectionState.CONNECTING ||
        telemetry.connectionState == StreamConnectionState.RECONNECTING
    val isRecording = telemetry.recordingStatus == RecordingStatus.RECORDING

    val startStreamWithNotificationCheck = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.startStreaming()
        }
    }

    val previewAndTransport: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Live OpenGL Composited Preview
            LiveCompositorPreview(
                hasActiveSource = playback.currentVideoId != null || playback.sourceMode != VideoSourceMode.VIDEO_PLAYLIST,
                onAttachSurface = { s, w, h -> viewModel.attachPreviewSurface(s, w, h) },
                onSizeChanged = { w, h -> viewModel.updatePreviewSize(w, h) },
                onDetachSurface = { viewModel.detachPreviewSurface() },
                topStartOverlay = {
                    BroadcastStatusBadge(
                        connectionState = telemetry.connectionState,
                        recordingStatus = telemetry.recordingStatus
                    )
                },
                topEndOverlay = {
                    Surface(
                        color = Color(0xCC0B0E14),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, RackBorder)
                    ) {
                        Text(
                            text = "${telemetry.activeHeight}p • ${
                                if (telemetry.actualFps > 0.5f) String.format("%.0f", telemetry.actualFps) else "${telemetry.targetFps}"
                            } FPS",
                            style = MaterialTheme.typography.labelMedium,
                            color = SignalCyan,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                },
                bottomOverlay = {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color(0xE60B0E14))
                                )
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = playback.currentVideoTitle,
                                style = MaterialTheme.typography.labelLarge,
                                color = TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = formatTimecode(
                                    if (isLiveOrConnecting) telemetry.streamDurationMs
                                    else if (isRecording) telemetry.recordingDurationMs
                                    else playback.positionMs
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isLiveOrConnecting) TallyRed else TextSecondary
                            )
                        }
                    }
                }
            )

            // Error alert banner (real engine errors only)
            if (!telemetry.lastErrorMessage.isNullOrBlank()) {
                Surface(
                    color = TallyRed.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, TallyRed.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = TallyRed,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = telemetry.lastErrorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Primary Broadcast Action Bar (Go Live / Stop Stream + Record)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        if (isLiveOrConnecting) viewModel.stopStreaming()
                        else startStreamWithNotificationCheck()
                    },
                    modifier = Modifier
                        .weight(1.45f)
                        .height(52.dp)
                        .testTag("start_stop_stream_button"),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isLiveOrConnecting) TallyRed else SignalCyan,
                        contentColor = if (isLiveOrConnecting) TextPrimary else ObsidianBg
                    )
                ) {
                    Icon(
                        imageVector = if (isLiveOrConnecting) Icons.Default.Stop else Icons.Default.Podcasts,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isLiveOrConnecting) {
                            stringResource(R.string.action_stop_stream)
                        } else {
                            stringResource(R.string.action_start_stream)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedButton(
                    onClick = {
                        if (isRecording) viewModel.stopRecording()
                        else viewModel.startRecording()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .testTag("start_stop_record_button"),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        1.5.dp,
                        if (isRecording) StudioAmber else RackBorder
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (isRecording) StudioAmber.copy(alpha = 0.15f) else RackSurface,
                        contentColor = if (isRecording) StudioAmber else TextPrimary
                    )
                ) {
                    Icon(
                        imageVector = if (isRecording) Icons.Default.Stop else Icons.Default.FiberManualRecord,
                        contentDescription = null,
                        tint = if (isRecording) StudioAmber else TallyRed,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isRecording) {
                            stringResource(R.string.action_stop_record)
                        } else {
                            stringResource(R.string.action_start_record)
                        },
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            // Video Source Switcher Row (Local Video, Camera2, Screen Capture)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = playback.sourceMode == VideoSourceMode.VIDEO_PLAYLIST,
                    onClick = { viewModel.switchToVideoSource() },
                    label = { Text("Local Video") },
                    leadingIcon = {
                        Icon(Icons.Default.Movie, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = SignalCyan.copy(alpha = 0.18f),
                        selectedLabelColor = SignalCyan,
                        selectedLeadingIconColor = SignalCyan
                    ),
                    modifier = Modifier.testTag("source_video_chip")
                )
                FilterChip(
                    selected = playback.sourceMode == VideoSourceMode.CAMERA,
                    onClick = {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                            if (playback.sourceMode == VideoSourceMode.CAMERA) {
                                useFrontCamera = !useFrontCamera
                            }
                            viewModel.startCameraSource(useFrontCamera)
                        } else {
                            cameraPermLauncher.launch(Manifest.permission.CAMERA)
                        }
                    },
                    label = {
                        Text(
                            if (playback.sourceMode == VideoSourceMode.CAMERA) "Flip Camera" else "Camera2"
                        )
                    },
                    leadingIcon = {
                        Icon(
                            if (playback.sourceMode == VideoSourceMode.CAMERA) Icons.Default.Cameraswitch else Icons.Default.Videocam,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = SignalCyan.copy(alpha = 0.18f),
                        selectedLabelColor = SignalCyan,
                        selectedLeadingIconColor = SignalCyan
                    ),
                    modifier = Modifier.testTag("source_camera_chip")
                )
                FilterChip(
                    selected = playback.sourceMode == VideoSourceMode.SCREEN_CAPTURE,
                    onClick = {
                        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        screenCaptureLauncher.launch(mpm.createScreenCaptureIntent())
                    },
                    label = { Text("Screen Capture") },
                    leadingIcon = {
                        Icon(Icons.Default.ScreenShare, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = SignalCyan.copy(alpha = 0.18f),
                        selectedLabelColor = SignalCyan,
                        selectedLeadingIconColor = SignalCyan
                    ),
                    modifier = Modifier.testTag("source_screen_chip")
                )
            }
        }
    }

    val controlPanels: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Live Telemetry Strip
            Surface(
                color = RackSurface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, RackBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onNavigateToMonitor() }
                    .testTag("telemetry_summary_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TelemetryCell("BITRATE", "${telemetry.currentBitrateKbps} kbps", SignalCyan)
                    TelemetryCell(
                        "FPS",
                        if (telemetry.actualFps > 0.5f) String.format("%.1f", telemetry.actualFps) else "${telemetry.targetFps}",
                        TextPrimary
                    )
                    TelemetryCell(
                        "DROPPED",
                        "${telemetry.droppedFrames}",
                        if (telemetry.droppedFrames > 0) StudioAmber else SignalGreen
                    )
                    Column(horizontalAlignment = Alignment.End) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (capabilities.isNetworkConnected) Icons.Default.Wifi else Icons.Default.WifiOff,
                                contentDescription = null,
                                tint = if (capabilities.isNetworkConnected) SignalGreen else TallyRed,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = capabilities.networkTypeLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (capabilities.isNetworkConnected) SignalGreen else TallyRed
                            )
                        }
                        Text(
                            text = "${capabilities.thermalStatusLabel} • ${capabilities.availableMemoryMb} MB",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextMuted
                        )
                    }
                }
            }

            // Video & Loop Playback Deck
            RackPanel(
                title = if (playback.currentPlaylistName != null) {
                    "Playlist: ${playback.currentPlaylistName}"
                } else {
                    "Video Source Deck"
                },
                icon = Icons.Default.Movie,
                trailing = {
                    TextButton(
                        onClick = { videoPickerLauncher.launch(arrayOf("video/*")) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.testTag("dashboard_pick_video_button")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Pick Video")
                    }
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = playback.currentVideoTitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (playback.queueSize > 1) {
                            Text(
                                text = "Track ${playback.currentQueueIndex + 1} of ${playback.queueSize}",
                                style = MaterialTheme.typography.labelSmall,
                                color = SignalCyan
                            )
                        }
                    }
                    FilterChip(
                        selected = settings.loopSingleVideo,
                        onClick = {
                            viewModel.updateSettings { it.copy(loopSingleVideo = !it.loopSingleVideo) }
                        },
                        label = { Text("Loop", style = MaterialTheme.typography.labelSmall) },
                        leadingIcon = {
                            Icon(Icons.Default.Repeat, contentDescription = stringResource(R.string.cd_toggle_loop), modifier = Modifier.size(14.dp))
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = SignalGreen.copy(alpha = 0.18f),
                            selectedLabelColor = SignalGreen,
                            selectedLeadingIconColor = SignalGreen
                        ),
                        modifier = Modifier.testTag("dashboard_loop_toggle")
                    )
                }

                if (playback.durationMs > 0L) {
                    val progress = (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f)
                    Slider(
                        value = progress,
                        onValueChange = { frac ->
                            viewModel.seekTo((frac * playback.durationMs).toLong())
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = SignalCyan,
                            activeTrackColor = SignalCyan,
                            inactiveTrackColor = RackSurfaceElevated
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(formatShortDuration(playback.positionMs), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        Text(formatShortDuration(playback.durationMs), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { viewModel.skipPrevious() },
                        modifier = Modifier.testTag("transport_prev_button")
                    ) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = stringResource(R.string.cd_skip_previous), tint = TextPrimary)
                    }
                    Surface(
                        color = SignalCyan.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, SignalCyan.copy(alpha = 0.45f))
                    ) {
                        IconButton(
                            onClick = { viewModel.togglePlayPause() },
                            modifier = Modifier.testTag("transport_play_pause_button")
                        ) {
                            Icon(
                                imageVector = if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = stringResource(R.string.cd_play_pause),
                                tint = SignalCyan
                            )
                        }
                    }
                    IconButton(
                        onClick = { viewModel.stopPlayback() },
                        modifier = Modifier.testTag("transport_stop_button")
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = stringResource(R.string.cd_stop_playback), tint = TextPrimary)
                    }
                    IconButton(
                        onClick = { viewModel.skipNext() },
                        modifier = Modifier.testTag("transport_next_button")
                    ) {
                        Icon(Icons.Default.SkipNext, contentDescription = stringResource(R.string.cd_skip_next), tint = TextPrimary)
                    }
                    TextButton(onClick = onNavigateToMedia) {
                        Text("Library")
                    }
                }
            }

            // Streaming Destination & Overlay Quick Status
            RackPanel(
                title = "Broadcast Destination",
                icon = Icons.Default.Cast,
                trailing = {
                    TextButton(
                        onClick = onNavigateToDestinations,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.testTag("configure_destination_button")
                    ) {
                        Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Configure")
                    }
                }
            ) {
                if (activeDestination != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${activeDestination.label} (${activeDestination.platform.displayName})",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = activeDestination.serverUrl.ifBlank { "Server URL not set" },
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Key: ${activeDestination.maskedStreamKey}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (activeDestination.hasStreamKey) SignalGreen else StudioAmber
                            )
                        }
                        Surface(
                            color = if (overlay.logoEnabled || overlay.textEnabled) SignalCyan.copy(alpha = 0.14f) else RackSurfaceElevated,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, RackBorder),
                            modifier = Modifier
                                .clickable { onNavigateToOverlay() }
                                .testTag("dashboard_overlay_shortcut")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(Icons.Default.Layers, contentDescription = null, tint = SignalCyan, modifier = Modifier.size(16.dp))
                                Text(
                                    text = if (overlay.logoEnabled || overlay.textEnabled) "Overlay ON" else "Add Logo",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextPrimary
                                )
                            }
                        }
                    }
                }
            }

            // Quick Audio Console Dock
            RackPanel(
                title = "Quick Audio Mixer",
                icon = Icons.Default.GraphicEq,
                trailing = {
                    TextButton(
                        onClick = onNavigateToAudioRec,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text("Full Console")
                    }
                }
            ) {
                // Video Audio Channel
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = { viewModel.updateSettings { it.copy(videoMuted = !it.videoMuted) } },
                        modifier = Modifier.testTag("quick_mute_video_button")
                    ) {
                        Icon(
                            imageVector = if (settings.videoMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = stringResource(R.string.cd_mute_video),
                            tint = if (settings.videoMuted) TallyRed else SignalCyan
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Video Audio", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                            Text("${(settings.videoVolume * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        }
                        AudioVuMeterBar(levelDb = audioLevels.videoPeakDb)
                        Slider(
                            value = settings.videoVolume,
                            onValueChange = { v -> viewModel.updateSettings { it.copy(videoVolume = v) } },
                            valueRange = 0f..1.5f,
                            colors = SliderDefaults.colors(thumbColor = SignalCyan, activeTrackColor = SignalCyan)
                        )
                    }
                }

                // Microphone Channel
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = {
                            if (!settings.micEnabled) {
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                                    viewModel.updateSettings { it.copy(micEnabled = true, micMuted = false) }
                                } else {
                                    micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            } else {
                                viewModel.updateSettings { it.copy(micMuted = !it.micMuted) }
                            }
                        },
                        modifier = Modifier.testTag("quick_mute_mic_button")
                    ) {
                        Icon(
                            imageVector = if (!settings.micEnabled || settings.micMuted) Icons.Default.MicOff else Icons.Default.Mic,
                            contentDescription = stringResource(R.string.cd_mute_mic),
                            tint = if (!settings.micEnabled) TextMuted else if (settings.micMuted) TallyRed else SignalGreen
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (settings.micEnabled) "Microphone (Active)" else "Microphone (Tap to Enable)",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (settings.micEnabled) TextPrimary else TextSecondary
                            )
                            Text("${(settings.micVolume * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        }
                        AudioVuMeterBar(levelDb = audioLevels.micPeakDb)
                    }
                }
            }
        }
    }

    if (isExpandedWidth) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1.15f)
                    .verticalScroll(rememberScrollState())
            ) {
                previewAndTransport()
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                controlPanels()
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            previewAndTransport()
            controlPanels()
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun TelemetryCell(label: String, value: String, valueColor: Color) {
    Column {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = valueColor,
            fontWeight = FontWeight.Bold
        )
    }
}
