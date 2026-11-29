package com.example.mobileobs.data.model

import com.example.mobileobs.data.local.PlaylistEntity
import com.example.mobileobs.data.local.VideoAssetEntity

enum class StreamingPlatform(
    val displayName: String,
    val defaultServerUrl: String,
    val hint: String
) {
    FACEBOOK_LIVE(
        displayName = "Facebook Live",
        defaultServerUrl = "rtmps://live-api-s.facebook.com:443/rtmp/",
        hint = "Use RTMPS Server URL & persistent or single-use Stream Key from Meta Live Producer"
    ),
    YOUTUBE_LIVE(
        displayName = "YouTube Live",
        defaultServerUrl = "rtmps://a.rtmps.youtube.com/live2",
        hint = "Use RTMP or RTMPS Stream URL & Stream Key from YouTube Studio"
    ),
    CUSTOM_RTMP(
        displayName = "Custom RTMP",
        defaultServerUrl = "rtmp://",
        hint = "Enter any compatible RTMP or RTMPS ingest URL and Stream Key"
    )
}

enum class VideoSourceMode(val label: String) {
    VIDEO_PLAYLIST("Local Video / Playlist"),
    CAMERA("Camera2"),
    SCREEN_CAPTURE("Screen Capture")
}

enum class StreamConnectionState(val badgeText: String) {
    IDLE("STANDBY"),
    CONNECTING("CONNECTING"),
    LIVE("LIVE"),
    RECONNECTING("RECONNECTING"),
    ERROR("ERROR")
}

enum class RecordingStatus(val label: String) {
    IDLE("IDLE"),
    RECORDING("REC"),
    FINALIZING("SAVING"),
    ERROR("ERROR")
}

enum class LogLevel { INFO, WARN, ERROR }

enum class LogCategory { RTMP, ENCODER, PLAYBACK, AUDIO, RECORDING, SYSTEM }

data class VideoResolutionPreset(
    val height: Int,
    val width: Int,
    val label: String,
    val recommendedBitrateKbps: Int
) {
    companion object {
        val ALL = listOf(
            VideoResolutionPreset(360, 640, "360p (640×360)", 900),
            VideoResolutionPreset(480, 854, "480p (854×480)", 1500),
            VideoResolutionPreset(720, 1280, "720p HD (1280×720)", 3200),
            VideoResolutionPreset(1080, 1920, "1080p Full HD (1920×1080)", 5500)
        )

        fun forHeight(height: Int): VideoResolutionPreset =
            ALL.firstOrNull { it.height == height } ?: ALL[2]
    }
}

data class EncoderOption(
    val name: String,
    val isHardwareAccelerated: Boolean,
    val supportedHeights: List<Int>,
    val supportedFps: List<Int>,
    val maxBitrateKbps: Int
)

data class DeviceCapabilities(
    val encoders: List<EncoderOption> = emptyList(),
    val supportedResolutions: List<VideoResolutionPreset> = listOf(
        VideoResolutionPreset.forHeight(360),
        VideoResolutionPreset.forHeight(480),
        VideoResolutionPreset.forHeight(720)
    ),
    val supportedFps: List<Int> = listOf(24, 25, 30),
    val recommendedEncoderName: String = "",
    val recommendedResolutionHeight: Int = 720,
    val recommendedFps: Int = 30,
    val recommendedBitrateKbps: Int = 2500,
    val availableMemoryMb: Long = 0L,
    val totalMemoryMb: Long = 0L,
    val thermalStatusLabel: String = "Nominal",
    val thermalSeverity: Int = 0,
    val batteryTempC: Float = 0f,
    val networkTypeLabel: String = "Unknown",
    val isNetworkConnected: Boolean = false,
    val estimatedUplinkKbps: Int = 0
)

data class AudioLevels(
    val videoPeakDb: Float = -60f,
    val micPeakDb: Float = -60f,
    val masterPeakDb: Float = -60f
)

data class PlaybackStateSnapshot(
    val sourceMode: VideoSourceMode = VideoSourceMode.VIDEO_PLAYLIST,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val currentVideoId: Long? = null,
    val currentVideoTitle: String = "No video selected",
    val currentPlaylistId: Long? = null,
    val currentPlaylistName: String? = null,
    val currentQueueIndex: Int = 0,
    val queueSize: Int = 0,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val loopSingleVideo: Boolean = true,
    val repeatPlaylist: Boolean = true
)

data class BroadcastTelemetry(
    val connectionState: StreamConnectionState = StreamConnectionState.IDLE,
    val activeDestinationLabel: String = "Not configured",
    val activePlatform: StreamingPlatform? = null,
    val streamDurationMs: Long = 0L,
    val currentBitrateKbps: Int = 0,
    val targetBitrateKbps: Int = 0,
    val bitrateHistoryKbps: List<Int> = emptyList(),
    val actualFps: Float = 0f,
    val targetFps: Int = 30,
    val activeWidth: Int = 1280,
    val activeHeight: Int = 720,
    val droppedFrames: Long = 0L,
    val totalVideoFrames: Long = 0L,
    val totalBytesSent: Long = 0L,
    val reconnectAttempt: Int = 0,
    val maxReconnectAttempts: Int = 5,
    val lastErrorMessage: String? = null,
    val recordingStatus: RecordingStatus = RecordingStatus.IDLE,
    val recordingDurationMs: Long = 0L,
    val recordingFileSizeBytes: Long = 0L,
    val recordingFileName: String? = null,
    val avSyncOffsetMs: Long = 0L,
    val isServiceForeground: Boolean = false
)

data class PlaylistWithVideos(
    val playlist: PlaylistEntity,
    val videos: List<VideoAssetEntity>
)

data class DestinationUiItem(
    val id: Long,
    val platform: StreamingPlatform,
    val label: String,
    val serverUrl: String,
    val maskedStreamKey: String,
    val hasStreamKey: Boolean,
    val isActive: Boolean
)
