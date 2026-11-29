package com.example.mobileobs.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mobileobs.data.local.VideoAssetEntity
import com.example.mobileobs.data.model.PlaylistWithVideos
import com.example.mobileobs.ui.StudioViewModel
import com.example.mobileobs.ui.components.formatBytes
import com.example.mobileobs.ui.components.formatShortDuration
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.RackBorder
import com.example.ui.theme.RackSurface
import com.example.ui.theme.RackSurfaceElevated
import com.example.ui.theme.SignalCyan
import com.example.ui.theme.SignalGreen
import com.example.ui.theme.TallyRed
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun MediaLibraryScreen(
    viewModel: StudioViewModel,
    onNavigateToStudio: () -> Unit
) {
    val videos by viewModel.videos.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val playback by viewModel.playbackState.collectAsStateWithLifecycle()
    val settings by viewModel.streamSettings.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var videoToAddToPlaylist by remember { mutableStateOf<VideoAssetEntity?>(null) }
    var playlistForAddVideo by remember { mutableStateOf<PlaylistWithVideos?>(null) }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) viewModel.importVideos(uris)
    }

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
                modifier = Modifier.testTag("tab_video_library")
            ) {
                Text("Video Library (${videos.size})")
            }
            SegmentedButton(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                shape = SegmentedButtonDefaults.itemShape(1, 2),
                modifier = Modifier.testTag("tab_playlist_manager")
            ) {
                Text("Playlists (${playlists.size})")
            }
        }

        if (selectedTab == 0) {
            // Single-video loop control + Import action bar
            Surface(
                color = RackSurface,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, RackBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Repeat, contentDescription = null, tint = SignalGreen, modifier = Modifier.size(18.dp))
                        Column {
                            Text("Infinite Video Loop", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                            Text("Auto-restart when video reaches end", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        }
                    }
                    Switch(
                        checked = settings.loopSingleVideo,
                        onCheckedChange = { enabled ->
                            viewModel.updateSettings { it.copy(loopSingleVideo = enabled) }
                        },
                        modifier = Modifier.testTag("library_infinite_loop_switch")
                    )
                }
            }

            Button(
                onClick = { videoPickerLauncher.launch(arrayOf("video/*")) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("import_local_videos_button"),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SignalCyan, contentColor = ObsidianBg)
            ) {
                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Import Local Videos (System Picker)", fontWeight = FontWeight.Bold)
            }

            if (videos.isEmpty()) {
                EmptyMediaPanel(
                    title = "No Local Videos Imported",
                    subtitle = "Tap Import Local Videos above to select MP4, MKV, or MOV files from your phone storage for looping broadcasts."
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(videos, key = { it.id }) { video ->
                        val isCurrent = playback.currentVideoId == video.id
                        Surface(
                            color = if (isCurrent) SignalCyan.copy(alpha = 0.09f) else RackSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (isCurrent) SignalCyan else RackBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("video_item_${video.id}")
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Surface(
                                        color = RackSurfaceElevated,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.size(44.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Movie,
                                            contentDescription = null,
                                            tint = if (isCurrent) SignalCyan else TextSecondary,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = video.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${formatShortDuration(video.durationMs)} • ${video.width}×${video.height} • ${formatBytes(video.fileSizeBytes)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary
                                        )
                                    }
                                    if (isCurrent) {
                                        Surface(
                                            color = SignalGreen.copy(alpha = 0.2f),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                text = "ON STAGE",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = SignalGreen,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Button(
                                        onClick = {
                                            viewModel.playVideo(video)
                                            onNavigateToStudio()
                                        },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = SignalCyan, contentColor = ObsidianBg),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Play as Source", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(
                                        onClick = { videoToAddToPlaylist = video },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "Add to playlist", modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(onClick = { viewModel.deleteVideo(video) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Remove video", tint = TallyRed)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // Playlist Manager Tab
            Button(
                onClick = { showCreatePlaylistDialog = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("create_playlist_button"),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SignalCyan, contentColor = ObsidianBg)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Create New Playlist", fontWeight = FontWeight.Bold)
            }

            if (playlists.isEmpty()) {
                EmptyMediaPanel(
                    title = "No Playlists Created",
                    subtitle = "Create a playlist to broadcast multiple videos sequentially with automatic continuous repeat."
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(playlists, key = { it.playlist.id }) { pwv ->
                        val isPlayingThis = playback.currentPlaylistId == pwv.playlist.id
                        Surface(
                            color = RackSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (isPlayingThis) SignalCyan else RackBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = pwv.playlist.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = TextPrimary
                                        )
                                        val totalDur = pwv.videos.sumOf { it.durationMs }
                                        Text(
                                            text = "${pwv.videos.size} videos • Total ${formatShortDuration(totalDur)}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("Repeat", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Switch(
                                            checked = pwv.playlist.repeatPlaylist,
                                            onCheckedChange = { viewModel.togglePlaylistRepeat(pwv.playlist) }
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            viewModel.playPlaylist(pwv)
                                            onNavigateToStudio()
                                        },
                                        enabled = pwv.videos.isNotEmpty(),
                                        colors = ButtonDefaults.buttonColors(containerColor = SignalCyan, contentColor = ObsidianBg),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.PlaylistPlay, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Play Playlist", fontWeight = FontWeight.Bold)
                                    }
                                    OutlinedButton(
                                        onClick = { playlistForAddVideo = pwv },
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Add Video")
                                    }
                                    IconButton(onClick = { viewModel.deletePlaylist(pwv.playlist) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete playlist", tint = TallyRed)
                                    }
                                }

                                if (pwv.videos.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    HorizontalDivider(color = RackBorder)
                                    Spacer(modifier = Modifier.height(6.dp))
                                    pwv.videos.forEachIndexed { idx, video ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "${idx + 1}.",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = SignalCyan,
                                                modifier = Modifier.width(24.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = video.title,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = TextPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = formatShortDuration(video.durationMs),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = TextMuted
                                                )
                                            }
                                            IconButton(
                                                onClick = { viewModel.movePlaylistItem(pwv.playlist.id, idx, idx - 1) },
                                                enabled = idx > 0
                                            ) {
                                                Icon(Icons.Default.ArrowUpward, contentDescription = "Move up", modifier = Modifier.size(16.dp))
                                            }
                                            IconButton(
                                                onClick = { viewModel.movePlaylistItem(pwv.playlist.id, idx, idx + 1) },
                                                enabled = idx < pwv.videos.lastIndex
                                            ) {
                                                Icon(Icons.Default.ArrowDownward, contentDescription = "Move down", modifier = Modifier.size(16.dp))
                                            }
                                            IconButton(
                                                onClick = { viewModel.removeVideoFromPlaylist(pwv.playlist.id, video.id) }
                                            ) {
                                                Icon(Icons.Default.Delete, contentDescription = "Remove from playlist", tint = TallyRed, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreatePlaylistDialog) {
        var name by remember { mutableStateOf("") }
        var repeatAll by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { showCreatePlaylistDialog = false },
            title = { Text("New Broadcast Playlist") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Playlist Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Repeat playlist continuously", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = repeatAll, onCheckedChange = { repeatAll = it })
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.createPlaylist(name, repeatAll)
                    showCreatePlaylistDialog = false
                }) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreatePlaylistDialog = false }) { Text("Cancel") }
            }
        )
    }

    videoToAddToPlaylist?.let { video ->
        AlertDialog(
            onDismissRequest = { videoToAddToPlaylist = null },
            title = { Text("Add '${video.title}' to Playlist") },
            text = {
                if (playlists.isEmpty()) {
                    Text("Create a playlist in the Playlists tab first.")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        playlists.forEach { pwv ->
                            OutlinedButton(
                                onClick = {
                                    viewModel.addVideoToPlaylist(pwv.playlist.id, video.id)
                                    videoToAddToPlaylist = null
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("${pwv.playlist.name} (${pwv.videos.size})")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { videoToAddToPlaylist = null }) { Text("Close") }
            }
        )
    }

    playlistForAddVideo?.let { pwv ->
        AlertDialog(
            onDismissRequest = { playlistForAddVideo = null },
            title = { Text("Add Video to '${pwv.playlist.name}'") },
            text = {
                if (videos.isEmpty()) {
                    Text("Import videos in the Video Library tab first.")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        videos.forEach { video ->
                            OutlinedButton(
                                onClick = {
                                    viewModel.addVideoToPlaylist(pwv.playlist.id, video.id)
                                    playlistForAddVideo = null
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(video.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { playlistForAddVideo = null }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun EmptyMediaPanel(title: String, subtitle: String) {
    Surface(
        color = RackSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, RackBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Default.Movie, contentDescription = null, tint = TextMuted, modifier = Modifier.size(36.dp))
            Text(title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
    }
}
