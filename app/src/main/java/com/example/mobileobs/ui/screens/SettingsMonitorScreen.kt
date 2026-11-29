package com.example.mobileobs.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.mobileobs.data.model.DestinationUiItem
import com.example.mobileobs.data.model.LogCategory
import com.example.mobileobs.data.model.LogLevel
import com.example.mobileobs.data.model.StreamingPlatform
import com.example.mobileobs.data.model.VideoResolutionPreset
import com.example.mobileobs.ui.StudioViewModel
import com.example.mobileobs.ui.components.BitrateSparklineChart
import com.example.mobileobs.ui.components.RackPanel
import com.example.mobileobs.ui.components.formatBytes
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
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsMonitorScreen(
    viewModel: StudioViewModel,
    initialTab: Int = 0
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val destinations by viewModel.destinations.collectAsStateWithLifecycle()
    val settings by viewModel.streamSettings.collectAsStateWithLifecycle()
    val capabilities by viewModel.capabilities.collectAsStateWithLifecycle()
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val logs by viewModel.streamLogs.collectAsStateWithLifecycle()

    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
    var editingDestination by remember { mutableStateOf<DestinationUiItem?>(null) }
    var showCreateDestinationDialog by remember { mutableStateOf(false) }
    var selectedLogCategory by remember { mutableStateOf<String?>(null) }

    val logTimeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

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
                shape = SegmentedButtonDefaults.itemShape(0, 3),
                modifier = Modifier.testTag("tab_destinations")
            ) {
                Text("RTMP", maxLines = 1)
            }
            SegmentedButton(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                shape = SegmentedButtonDefaults.itemShape(1, 3),
                modifier = Modifier.testTag("tab_quality")
            ) {
                Text("Quality", maxLines = 1)
            }
            SegmentedButton(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                shape = SegmentedButtonDefaults.itemShape(2, 3),
                modifier = Modifier.testTag("tab_monitor")
            ) {
                Text("Monitor", maxLines = 1)
            }
        }

        when (selectedTab) {
            0 -> {
                // Destinations Tab (Strictly Facebook Live, YouTube Live, Custom RTMP)
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item {
                        Surface(
                            color = SignalGreen.copy(alpha = 0.10f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, SignalGreen.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Default.Security, contentDescription = null, tint = SignalGreen, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "Stream keys are encrypted with Android Keystore AES-256-GCM, masked in UI, and strictly excluded from stream logs and cloud backups.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextPrimary
                                )
                            }
                        }
                    }

                    item {
                        Button(
                            onClick = { showCreateDestinationDialog = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("add_destination_button"),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = SignalCyan, contentColor = ObsidianBg)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Add RTMP / RTMPS Configuration", fontWeight = FontWeight.Bold)
                        }
                    }

                    items(destinations, key = { it.id }) { dest ->
                        Surface(
                            color = if (dest.isActive) SignalCyan.copy(alpha = 0.08f) else RackSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (dest.isActive) SignalCyan else RackBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("destination_card_${dest.id}")
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    RadioButton(
                                        selected = dest.isActive,
                                        onClick = { viewModel.selectActiveDestination(dest.id) }
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = dest.label,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = TextPrimary
                                            )
                                            Surface(
                                                color = platformBadgeColor(dest.platform).copy(alpha = 0.18f),
                                                shape = RoundedCornerShape(4.dp)
                                            ) {
                                                Text(
                                                    text = dest.platform.displayName,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = platformBadgeColor(dest.platform),
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = dest.serverUrl.ifBlank { "No server URL configured" },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(Icons.Default.Lock, contentDescription = null, tint = TextMuted, modifier = Modifier.size(12.dp))
                                            Text(
                                                text = dest.maskedStreamKey,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (dest.hasStreamKey) SignalGreen else StudioAmber
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { editingDestination = dest },
                                        modifier = Modifier.testTag("edit_destination_${dest.id}")
                                    ) {
                                        Icon(Icons.Default.Edit, contentDescription = "Edit destination", tint = SignalCyan)
                                    }
                                    if (destinations.size > 1) {
                                        IconButton(onClick = { viewModel.deleteDestination(dest.id) }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete destination", tint = TallyRed)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                // Streaming Quality & Hardware Capabilities Tab
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Hardware Capability Inspector Panel
                    RackPanel(
                        title = "Detected Device Capabilities",
                        icon = Icons.Default.Memory,
                        trailing = {
                            IconButton(onClick = { viewModel.refreshCapabilities() }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh hardware capabilities", tint = SignalCyan)
                            }
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Recommended Profile", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            Text(
                                text = "${capabilities.recommendedResolutionHeight}p @ ${capabilities.recommendedFps} FPS • ${capabilities.recommendedBitrateKbps} kbps",
                                style = MaterialTheme.typography.labelMedium,
                                color = SignalGreen
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Memory / Thermal", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            Text(
                                text = "${capabilities.availableMemoryMb}/${capabilities.totalMemoryMb} MB • ${capabilities.thermalStatusLabel} (${String.format(Locale.US, "%.1f", capabilities.batteryTempC)}°C)",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (capabilities.thermalSeverity >= 3) StudioAmber else TextPrimary
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Network Uplink", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            Text(
                                text = "${capabilities.networkTypeLabel} (${if (capabilities.estimatedUplinkKbps > 0) "${capabilities.estimatedUplinkKbps} kbps est." else "Measuring"})",
                                style = MaterialTheme.typography.labelSmall,
                                color = SignalCyan
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Automatic Quality Selection", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                Text("Adapts to actual device hardware, RAM, thermal & network", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            }
                            Switch(
                                checked = settings.autoQuality,
                                onCheckedChange = { auto ->
                                    if (auto) viewModel.applyRecommendedAutoQuality()
                                    else viewModel.updateSettings { it.copy(autoQuality = false) }
                                },
                                modifier = Modifier.testTag("auto_quality_switch")
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedButton(
                            onClick = { viewModel.applyRecommendedAutoQuality() },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Apply Recommended Hardware Settings")
                        }
                    }

                    // Manual / Active Video Encoding Parameters
                    RackPanel(
                        title = "Video Encoding Settings",
                        icon = Icons.Default.Tune
                    ) {
                        Text("Resolution (Hardware-Verified)", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val supportedHeights = capabilities.supportedResolutions.map { it.height }.toSet()
                            VideoResolutionPreset.ALL.forEach { preset ->
                                val isSupported = preset.height in supportedHeights
                                FilterChip(
                                    selected = settings.resolutionHeight == preset.height,
                                    enabled = isSupported,
                                    onClick = {
                                        viewModel.updateSettings {
                                            it.copy(
                                                autoQuality = false,
                                                resolutionHeight = preset.height,
                                                videoBitrateKbps = preset.recommendedBitrateKbps
                                            )
                                        }
                                    },
                                    label = { Text(if (isSupported) "${preset.height}p" else "${preset.height}p (N/A)") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = SignalCyan.copy(alpha = 0.18f),
                                        selectedLabelColor = SignalCyan
                                    )
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Frame Rate (FPS)", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(24, 25, 30, 50, 60).forEach { fps ->
                                val isSupported = fps in capabilities.supportedFps
                                FilterChip(
                                    selected = settings.fps == fps,
                                    enabled = isSupported,
                                    onClick = {
                                        viewModel.updateSettings { it.copy(autoQuality = false, fps = fps) }
                                    },
                                    label = { Text("$fps FPS") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = SignalCyan.copy(alpha = 0.18f),
                                        selectedLabelColor = SignalCyan
                                    )
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Video Bitrate", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            Text("${settings.videoBitrateKbps} kbps", style = MaterialTheme.typography.labelMedium, color = SignalCyan)
                        }
                        Slider(
                            value = settings.videoBitrateKbps.toFloat(),
                            onValueChange = { v ->
                                viewModel.updateSettings { it.copy(autoQuality = false, videoBitrateKbps = v.toInt()) }
                            },
                            valueRange = 500f..10000f,
                            colors = SliderDefaults.colors(thumbColor = SignalCyan, activeTrackColor = SignalCyan)
                        )

                        Spacer(modifier = Modifier.height(8.dp))
                        Text("H.264 Video Encoder", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                        Spacer(modifier = Modifier.height(6.dp))
                        capabilities.encoders.forEach { encoder ->
                            val selected = settings.preferredEncoderName == encoder.name ||
                                (settings.preferredEncoderName.isBlank() && encoder.name == capabilities.recommendedEncoderName)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selected,
                                    onClick = {
                                        viewModel.updateSettings { it.copy(preferredEncoderName = encoder.name) }
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = encoder.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${if (encoder.isHardwareAccelerated) "Hardware Accelerated" else "Software"} • Max ${encoder.supportedHeights.maxOrNull() ?: 720}p",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (encoder.isHardwareAccelerated) SignalGreen else StudioAmber
                                    )
                                }
                            }
                        }
                    }

                    // Audio Encoding & Reconnection Reliability Settings
                    RackPanel(title = "Audio Encoding & Reconnection", icon = Icons.Default.CheckCircle) {
                        Text("Audio Bitrate (AAC-LC)", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(64, 96, 128, 192, 256).forEach { kbps ->
                                FilterChip(
                                    selected = settings.audioBitrateKbps == kbps,
                                    onClick = { viewModel.updateSettings { it.copy(audioBitrateKbps = kbps) } },
                                    label = { Text("${kbps}k") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = SignalCyan.copy(alpha = 0.18f),
                                        selectedLabelColor = SignalCyan
                                    )
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Audio Sample Rate", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(44100, 48000).forEach { rate ->
                                FilterChip(
                                    selected = settings.audioSampleRateHz == rate,
                                    onClick = { viewModel.updateSettings { it.copy(audioSampleRateHz = rate) } },
                                    label = { Text("${rate / 1000.0} kHz") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = SignalCyan.copy(alpha = 0.18f),
                                        selectedLabelColor = SignalCyan
                                    )
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        HorizontalDivider(color = RackBorder)
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Auto-Reconnect on Drop", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                Text("Exponential backoff retry on network interruption", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                            }
                            Switch(
                                checked = settings.autoReconnectEnabled,
                                onCheckedChange = { enabled ->
                                    viewModel.updateSettings { it.copy(autoReconnectEnabled = enabled) }
                                }
                            )
                        }
                        if (settings.autoReconnectEnabled) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Max Reconnect Attempts", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                                Text("${settings.maxReconnectAttempts}", style = MaterialTheme.typography.labelMedium, color = SignalCyan)
                            }
                            Slider(
                                value = settings.maxReconnectAttempts.toFloat(),
                                onValueChange = { v ->
                                    viewModel.updateSettings { it.copy(maxReconnectAttempts = v.toInt()) }
                                },
                                valueRange = 1f..15f,
                                steps = 13,
                                colors = SliderDefaults.colors(thumbColor = SignalCyan, activeTrackColor = SignalCyan)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                }
            }

            else -> {
                // Stream Monitoring & Logs Tab
                val filteredLogs = if (selectedLogCategory == null) logs else logs.filter { it.category == selectedLogCategory }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item {
                        RackPanel(
                            title = "Live Stream Health & Telemetry",
                            icon = Icons.Default.MonitorHeart
                        ) {
                            BitrateSparklineChart(
                                historyKbps = telemetry.bitrateHistoryKbps,
                                targetBitrateKbps = telemetry.targetBitrateKbps.coerceAtLeast(1000)
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                StatPair("STATUS", telemetry.connectionState.badgeText, SignalCyan)
                                StatPair("DURATION", formatTimecode(telemetry.streamDurationMs), TextPrimary)
                                StatPair("UPLOAD", "${telemetry.currentBitrateKbps} kbps", SignalGreen)
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                StatPair("FRAMES", "${telemetry.totalVideoFrames}", TextPrimary)
                                StatPair(
                                    "DROPPED",
                                    "${telemetry.droppedFrames}",
                                    if (telemetry.droppedFrames > 0) StudioAmber else SignalGreen
                                )
                                StatPair("DATA SENT", formatBytes(telemetry.totalBytesSent), TextPrimary)
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                StatPair("SERVICE", if (telemetry.isServiceForeground) "Foreground ON" else "Idle", SignalCyan)
                                StatPair("THERMAL", "${capabilities.thermalStatusLabel} (${String.format(Locale.US, "%.1f", capabilities.batteryTempC)}°C)", TextPrimary)
                                StatPair("A/V SYNC", "${telemetry.avSyncOffsetMs} ms", TextPrimary)
                            }
                        }
                    }

                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Stream Diagnostic Logs (${filteredLogs.size})", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                            Row {
                                IconButton(
                                    onClick = {
                                        val dump = filteredLogs.joinToString("\n") { entry ->
                                            "[${logTimeFmt.format(Date(entry.timestampMs))}] [${entry.level}/${entry.category}] ${entry.message}"
                                        }
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("MobileOBSLogs", dump))
                                    }
                                ) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy logs", tint = SignalCyan)
                                }
                                IconButton(
                                    onClick = { viewModel.clearStreamLogs() },
                                    modifier = Modifier.testTag("clear_logs_button")
                                ) {
                                    Icon(Icons.Default.DeleteSweep, contentDescription = "Clear logs", tint = TallyRed)
                                }
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = selectedLogCategory == null,
                                onClick = { selectedLogCategory = null },
                                label = { Text("ALL", style = MaterialTheme.typography.labelSmall) }
                            )
                            LogCategory.entries.forEach { cat ->
                                FilterChip(
                                    selected = selectedLogCategory == cat.name,
                                    onClick = { selectedLogCategory = cat.name },
                                    label = { Text(cat.name, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }

                    if (filteredLogs.isEmpty()) {
                        item {
                            Surface(
                                color = RackSurface,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, RackBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "No log entries yet. RTMP connection events, encoder status, and playback transitions appear here.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextMuted,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }
                    } else {
                        items(filteredLogs, key = { it.id }) { entry ->
                            val levelColor = when (entry.level) {
                                LogLevel.ERROR.name -> TallyRed
                                LogLevel.WARN.name -> StudioAmber
                                else -> SignalCyan
                            }
                            Surface(
                                color = RackSurface,
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, RackBorder.copy(alpha = 0.6f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Text(
                                        text = logTimeFmt.format(Date(entry.timestampMs)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextMuted
                                    )
                                    Text(
                                        text = entry.category,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = levelColor,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = entry.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDestinationDialog) {
        DestinationEditorDialog(
            initial = null,
            loadExistingKey = { "" },
            onDismiss = { showCreateDestinationDialog = false },
            onSave = { platform, label, url, key, setActive ->
                viewModel.saveDestination(null, platform, label, url, key, setActive)
                showCreateDestinationDialog = false
            }
        )
    }

    editingDestination?.let { dest ->
        DestinationEditorDialog(
            initial = dest,
            loadExistingKey = { viewModel.getDecryptedStreamKey(dest.id) },
            onDismiss = { editingDestination = null },
            onSave = { platform, label, url, key, setActive ->
                viewModel.saveDestination(dest.id, platform, label, url, key, setActive)
                editingDestination = null
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DestinationEditorDialog(
    initial: DestinationUiItem?,
    loadExistingKey: suspend () -> String,
    onDismiss: () -> Unit,
    onSave: (StreamingPlatform, String, String, String?, Boolean) -> Unit
) {
    var platform by remember { mutableStateOf(initial?.platform ?: StreamingPlatform.YOUTUBE_LIVE) }
    var label by remember { mutableStateOf(initial?.label ?: platform.displayName) }
    var serverUrl by remember { mutableStateOf(initial?.serverUrl ?: platform.defaultServerUrl) }
    var streamKeyInput by remember { mutableStateOf("") }
    var keyModified by remember { mutableStateOf(initial == null) }
    var showKeyPlain by remember { mutableStateOf(false) }
    var setActive by remember { mutableStateOf(initial?.isActive ?: true) }

    LaunchedEffect(initial?.id) {
        if (initial != null && initial.hasStreamKey) {
            streamKeyInput = loadExistingKey()
            keyModified = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add Streaming Destination" else "Edit Destination") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text("Streaming Platform", style = MaterialTheme.typography.labelLarge, color = TextSecondary)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StreamingPlatform.entries.forEach { p ->
                        FilterChip(
                            selected = platform == p,
                            onClick = {
                                platform = p
                                if (initial == null || label in StreamingPlatform.entries.map { it.displayName }) {
                                    label = p.displayName
                                }
                                if (serverUrl.isBlank() || serverUrl in StreamingPlatform.entries.map { it.defaultServerUrl }) {
                                    serverUrl = p.defaultServerUrl
                                }
                            },
                            label = { Text(p.displayName, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }

                Text(platform.hint, style = MaterialTheme.typography.bodySmall, color = TextMuted)

                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Profile Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = { Text("RTMP / RTMPS Server URL") },
                    placeholder = { Text(platform.defaultServerUrl) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("destination_url_input")
                )

                OutlinedTextField(
                    value = streamKeyInput,
                    onValueChange = {
                        streamKeyInput = it
                        keyModified = true
                    },
                    label = { Text("Stream Key (Encrypted at Rest)") },
                    singleLine = true,
                    visualTransformation = if (showKeyPlain) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKeyPlain = !showKeyPlain }) {
                            Icon(
                                imageVector = if (showKeyPlain) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = stringResource(R.string.cd_toggle_stream_key)
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("destination_key_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Set as Active Destination", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = setActive, onCheckedChange = { setActive = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val keyArg = if (keyModified) streamKeyInput else null
                    onSave(platform, label, serverUrl, keyArg, setActive)
                },
                modifier = Modifier.testTag("save_destination_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun StatPair(label: String, value: String, color: Color) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Text(value, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.Bold)
    }
}

private fun platformBadgeColor(platform: StreamingPlatform): Color = when (platform) {
    StreamingPlatform.FACEBOOK_LIVE -> Color(0xFF3B82F6)
    StreamingPlatform.YOUTUBE_LIVE -> TallyRed
    StreamingPlatform.CUSTOM_RTMP -> SignalCyan
}
