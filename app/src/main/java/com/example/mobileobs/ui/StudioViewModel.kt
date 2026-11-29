package com.example.mobileobs.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.mobileobs.MobileObsApplication
import com.example.mobileobs.data.local.OverlayConfigEntity
import com.example.mobileobs.data.local.PlaylistEntity
import com.example.mobileobs.data.local.RecordingEntity
import com.example.mobileobs.data.local.StreamLogEntity
import com.example.mobileobs.data.local.StreamSettingsEntity
import com.example.mobileobs.data.local.VideoAssetEntity
import com.example.mobileobs.data.model.AudioLevels
import com.example.mobileobs.data.model.BroadcastTelemetry
import com.example.mobileobs.data.model.DestinationUiItem
import com.example.mobileobs.data.model.DeviceCapabilities
import com.example.mobileobs.data.model.PlaybackStateSnapshot
import com.example.mobileobs.data.model.PlaylistWithVideos
import com.example.mobileobs.data.model.StreamingPlatform
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class StudioViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as MobileObsApplication
    private val repository = app.repository
    private val engine = app.broadcastEngine

    val destinations: StateFlow<List<DestinationUiItem>> = repository.destinations
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val videos: StateFlow<List<VideoAssetEntity>> = repository.videos
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<PlaylistWithVideos>> = repository.playlistsWithVideos
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val overlayConfig: StateFlow<OverlayConfigEntity> = repository.overlayConfig
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OverlayConfigEntity())

    val streamSettings: StateFlow<StreamSettingsEntity> = repository.streamSettings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StreamSettingsEntity())

    val recordings: StateFlow<List<RecordingEntity>> = repository.recordings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val streamLogs: StateFlow<List<StreamLogEntity>> = repository.streamLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val telemetry: StateFlow<BroadcastTelemetry> = engine.telemetry
    val playbackState: StateFlow<PlaybackStateSnapshot> = engine.playbackState
    val capabilities: StateFlow<DeviceCapabilities> = engine.capabilities
    val audioLevels: StateFlow<AudioLevels> = engine.audioLevels

    private val _userMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val userMessages: SharedFlow<String> = _userMessages.asSharedFlow()

    // Preview Surface binding
    fun attachPreviewSurface(surface: Surface, width: Int, height: Int) {
        engine.attachPreviewSurface(surface, width, height)
    }

    fun updatePreviewSize(width: Int, height: Int) {
        engine.updatePreviewSize(width, height)
    }

    fun detachPreviewSurface() {
        engine.detachPreviewSurface()
    }

    // Streaming & Recording controls
    fun startStreaming() = engine.startStreaming()
    fun stopStreaming() = engine.stopStreaming()
    fun startRecording() = engine.startRecording()
    fun stopRecording() = engine.stopRecording(interrupted = false)

    // Playback controls
    fun togglePlayPause() = engine.togglePlayPause()
    fun stopPlayback() = engine.stopPlayback()
    fun skipNext() = engine.skipNext()
    fun skipPrevious() = engine.skipPrevious()
    fun seekTo(posMs: Long) = engine.seekTo(posMs)

    fun switchToVideoSource() = engine.switchToVideoSource()
    fun startCameraSource(front: Boolean) = engine.startCameraSource(front)
    fun startScreenCapture(resultCode: Int, data: Intent, width: Int, height: Int, densityDpi: Int) {
        engine.startScreenCaptureSource(resultCode, data, width, height, densityDpi)
    }

    fun refreshCapabilities() {
        engine.refreshDeviceCapabilities()
    }

    // Video library
    fun importVideos(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            var importedCount = 0
            var firstImported: VideoAssetEntity? = null
            for (uri in uris) {
                repository.importVideoFromUri(uri)
                    .onSuccess { asset ->
                        importedCount++
                        if (firstImported == null) firstImported = asset
                    }
                    .onFailure { err ->
                        _userMessages.tryEmit("Failed to import video: ${err.message}")
                    }
            }
            if (importedCount > 0) {
                _userMessages.tryEmit(
                    if (importedCount == 1) "Imported '${firstImported?.title}'"
                    else "Imported $importedCount videos"
                )
                // If no video is currently loaded on stage, automatically stage the newly imported video
                if (playbackState.value.currentVideoId == null && firstImported != null) {
                    engine.playSingleVideo(firstImported!!)
                }
            }
        }
    }

    fun playVideo(video: VideoAssetEntity) {
        engine.playSingleVideo(video)
    }

    fun deleteVideo(video: VideoAssetEntity) {
        viewModelScope.launch {
            repository.deleteVideo(video.id)
            _userMessages.tryEmit("Removed '${video.title}' from library")
        }
    }

    // Playlists
    fun createPlaylist(name: String, repeatAll: Boolean) {
        viewModelScope.launch {
            repository.createPlaylist(name, repeatAll)
            _userMessages.tryEmit("Created playlist '${name.trim().ifEmpty { "Playlist" }}'")
        }
    }

    fun deletePlaylist(playlist: PlaylistEntity) {
        viewModelScope.launch {
            repository.deletePlaylist(playlist.id)
            _userMessages.tryEmit("Deleted playlist '${playlist.name}'")
        }
    }

    fun togglePlaylistRepeat(playlist: PlaylistEntity) {
        val next = !playlist.repeatPlaylist
        viewModelScope.launch {
            repository.updatePlaylistRepeat(playlist, next)
            if (playbackState.value.currentPlaylistId == playlist.id) {
                engine.setRepeatPlaylist(next)
            }
        }
    }

    fun addVideoToPlaylist(playlistId: Long, videoId: Long) {
        viewModelScope.launch {
            repository.addVideoToPlaylist(playlistId, videoId)
            _userMessages.tryEmit("Added video to playlist")
        }
    }

    fun removeVideoFromPlaylist(playlistId: Long, videoId: Long) {
        viewModelScope.launch {
            repository.removeVideoFromPlaylist(playlistId, videoId)
        }
    }

    fun movePlaylistItem(playlistId: Long, fromIndex: Int, toIndex: Int) {
        viewModelScope.launch {
            repository.movePlaylistItem(playlistId, fromIndex, toIndex)
        }
    }

    fun playPlaylist(playlistWithVideos: PlaylistWithVideos) {
        if (playlistWithVideos.videos.isEmpty()) {
            _userMessages.tryEmit("Add at least one video to '${playlistWithVideos.playlist.name}' first")
            return
        }
        engine.playPlaylist(
            playlistId = playlistWithVideos.playlist.id,
            name = playlistWithVideos.playlist.name,
            videos = playlistWithVideos.videos,
            repeatAll = playlistWithVideos.playlist.repeatPlaylist
        )
        _userMessages.tryEmit("Playing playlist '${playlistWithVideos.playlist.name}'")
    }

    // Overlays
    fun importLogoImage(uri: Uri) {
        viewModelScope.launch {
            repository.persistLogoUriPermission(uri)
            repository.copyLogoToInternalStorage(uri)
                .onSuccess { localUri ->
                    val updated = overlayConfig.value.copy(
                        logoUriString = localUri,
                        logoEnabled = true
                    )
                    updateOverlay(updated, persist = true)
                    _userMessages.tryEmit("Brand logo loaded into live compositor")
                }
                .onFailure { err ->
                    _userMessages.tryEmit("Unable to load logo image: ${err.message}")
                }
        }
    }

    fun updateOverlay(config: OverlayConfigEntity, persist: Boolean = true) {
        engine.applyOverlayConfig(config)
        if (persist) {
            viewModelScope.launch {
                repository.saveOverlayConfig(config)
            }
        }
    }

    fun clearLogo() {
        val updated = overlayConfig.value.copy(logoEnabled = false, logoUriString = "")
        updateOverlay(updated, persist = true)
    }

    // Destinations
    fun saveDestination(
        id: Long?,
        platform: StreamingPlatform,
        label: String,
        serverUrl: String,
        newStreamKey: String?,
        setActive: Boolean
    ) {
        viewModelScope.launch {
            repository.saveDestination(id, platform, label, serverUrl, newStreamKey, setActive)
            _userMessages.tryEmit("Saved ${platform.displayName} configuration")
        }
    }

    fun selectActiveDestination(id: Long) {
        viewModelScope.launch {
            repository.setActiveDestination(id)
        }
    }

    fun deleteDestination(id: Long) {
        viewModelScope.launch {
            repository.deleteDestination(id)
            _userMessages.tryEmit("Destination deleted")
        }
    }

    suspend fun getDecryptedStreamKey(destinationId: Long): String =
        repository.getDecryptedStreamKey(destinationId)

    // Stream & Audio & Recording settings
    fun updateSettings(transform: (StreamSettingsEntity) -> StreamSettingsEntity) {
        val next = transform(streamSettings.value)
        engine.applySettingsLive(next)
        viewModelScope.launch {
            repository.saveStreamSettings(next)
        }
    }

    fun applyRecommendedAutoQuality() {
        val caps = engine.refreshDeviceCapabilities()
        updateSettings {
            it.copy(
                autoQuality = true,
                resolutionHeight = caps.recommendedResolutionHeight,
                fps = caps.recommendedFps,
                videoBitrateKbps = caps.recommendedBitrateKbps,
                preferredEncoderName = caps.recommendedEncoderName
            )
        }
        _userMessages.tryEmit(
            "Applied hardware profile: ${caps.recommendedResolutionHeight}p @ ${caps.recommendedFps} FPS (${caps.recommendedBitrateKbps} kbps)"
        )
    }

    // Recordings & Logs
    fun deleteRecording(recording: RecordingEntity) {
        viewModelScope.launch {
            repository.deleteRecording(recording)
            _userMessages.tryEmit("Deleted recording '${recording.fileName}'")
        }
    }

    fun clearStreamLogs() {
        viewModelScope.launch {
            repository.clearLogs()
            _userMessages.tryEmit("Cleared stream logs")
        }
    }
}
