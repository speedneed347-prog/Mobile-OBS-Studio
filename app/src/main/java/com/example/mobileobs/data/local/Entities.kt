package com.example.mobileobs.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.mobileobs.data.model.StreamingPlatform

@Entity(tableName = "streaming_destinations")
data class StreamingDestinationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val platform: String = StreamingPlatform.CUSTOM_RTMP.name,
    val label: String,
    val serverUrl: String,
    val encryptedStreamKey: String,
    val isActive: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "video_assets")
data class VideoAssetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uriString: String,
    val title: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fileSizeBytes: Long,
    val mimeType: String,
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val repeatPlaylist: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "playlist_items",
    foreignKeys = [
        ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = VideoAssetEntity::class,
            parentColumns = ["id"],
            childColumns = ["videoId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("playlistId"), Index("videoId")]
)
data class PlaylistItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val videoId: Long,
    val sortOrder: Int
)

@Entity(tableName = "overlay_config")
data class OverlayConfigEntity(
    @PrimaryKey val id: Int = 1,
    val logoEnabled: Boolean = false,
    val logoUriString: String = "",
    val logoX: Float = 0.04f,
    val logoY: Float = 0.05f,
    val logoScale: Float = 0.18f,
    val logoAlpha: Float = 0.92f,
    val textEnabled: Boolean = false,
    val watermarkText: String = "",
    val textX: Float = 0.04f,
    val textY: Float = 0.86f,
    val textSizeSp: Float = 24f,
    val textColorArgb: Int = 0xFFFFFFFF.toInt(),
    val textBgEnabled: Boolean = true,
    val textAlpha: Float = 0.90f
)

@Entity(tableName = "stream_settings")
data class StreamSettingsEntity(
    @PrimaryKey val id: Int = 1,
    val autoQuality: Boolean = true,
    val resolutionHeight: Int = 720,
    val fps: Int = 30,
    val videoBitrateKbps: Int = 2800,
    val audioBitrateKbps: Int = 128,
    val audioSampleRateHz: Int = 44100,
    val preferredEncoderName: String = "",
    val recordingQualityHeight: Int = 720,
    val recordingBitrateKbps: Int = 4500,
    val loopSingleVideo: Boolean = true,
    val autoReconnectEnabled: Boolean = true,
    val maxReconnectAttempts: Int = 5,
    val videoVolume: Float = 1.0f,
    val videoMuted: Boolean = false,
    val micEnabled: Boolean = false,
    val micVolume: Float = 0.85f,
    val micMuted: Boolean = false,
    val monitorAudioEnabled: Boolean = true
)

@Entity(tableName = "recordings")
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val fileName: String,
    val contentUriString: String,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val width: Int,
    val height: Int,
    val status: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "stream_logs")
data class StreamLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestampMs: Long = System.currentTimeMillis(),
    val level: String,
    val category: String,
    val message: String
)
