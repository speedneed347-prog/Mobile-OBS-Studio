package com.example.mobileobs.data.repository

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.example.mobileobs.data.local.MobileObsDatabase
import com.example.mobileobs.data.local.OverlayConfigEntity
import com.example.mobileobs.data.local.PlaylistEntity
import com.example.mobileobs.data.local.PlaylistItemEntity
import com.example.mobileobs.data.local.RecordingEntity
import com.example.mobileobs.data.local.StreamLogEntity
import com.example.mobileobs.data.local.StreamSettingsEntity
import com.example.mobileobs.data.local.StreamingDestinationEntity
import com.example.mobileobs.data.local.VideoAssetEntity
import com.example.mobileobs.data.model.DestinationUiItem
import com.example.mobileobs.data.model.LogCategory
import com.example.mobileobs.data.model.LogLevel
import com.example.mobileobs.data.model.PlaylistWithVideos
import com.example.mobileobs.data.model.StreamingPlatform
import com.example.mobileobs.security.StreamKeyVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

class StudioRepository(
    private val context: Context,
    private val database: MobileObsDatabase
) {
    private val destinationDao = database.destinationDao()
    private val videoDao = database.videoAssetDao()
    private val playlistDao = database.playlistDao()
    private val overlayDao = database.overlayConfigDao()
    private val settingsDao = database.streamSettingsDao()
    private val recordingDao = database.recordingDao()
    private val logDao = database.streamLogDao()

    val destinations: Flow<List<DestinationUiItem>> = destinationDao.observeAll().map { list ->
        list.map { entity ->
            val decrypted = StreamKeyVault.decrypt(entity.encryptedStreamKey)
            val platform = runCatching { StreamingPlatform.valueOf(entity.platform) }
                .getOrDefault(StreamingPlatform.CUSTOM_RTMP)
            DestinationUiItem(
                id = entity.id,
                platform = platform,
                label = entity.label,
                serverUrl = entity.serverUrl,
                maskedStreamKey = StreamKeyVault.maskKey(decrypted),
                hasStreamKey = decrypted.isNotEmpty(),
                isActive = entity.isActive
            )
        }
    }

    val videos: Flow<List<VideoAssetEntity>> = videoDao.observeAll()

    val playlistsWithVideos: Flow<List<PlaylistWithVideos>> = combine(
        playlistDao.observePlaylists(),
        playlistDao.observeAllItems(),
        videoDao.observeAll()
    ) { playlists, items, allVideos ->
        val videoMap = allVideos.associateBy { it.id }
        playlists.map { playlist ->
            val orderedVideos = items
                .filter { it.playlistId == playlist.id }
                .sortedBy { it.sortOrder }
                .mapNotNull { videoMap[it.videoId] }
            PlaylistWithVideos(playlist = playlist, videos = orderedVideos)
        }
    }

    val overlayConfig: Flow<OverlayConfigEntity> = overlayDao.observeConfig().map {
        it ?: OverlayConfigEntity()
    }

    val streamSettings: Flow<StreamSettingsEntity> = settingsDao.observeSettings().map {
        it ?: StreamSettingsEntity()
    }

    val recordings: Flow<List<RecordingEntity>> = recordingDao.observeAll()

    val streamLogs: Flow<List<StreamLogEntity>> = logDao.observeRecent()

    suspend fun ensureDefaultsInitialized() = withContext(Dispatchers.IO) {
        if (overlayDao.getConfig() == null) {
            overlayDao.upsert(OverlayConfigEntity())
        }
        if (settingsDao.getSettings() == null) {
            settingsDao.upsert(StreamSettingsEntity())
        }
        if (destinationDao.count() == 0) {
            // Seed empty platform presets (no fake stream keys) so user can immediately configure Facebook, YouTube, or Custom RTMP
            destinationDao.insert(
                StreamingDestinationEntity(
                    platform = StreamingPlatform.YOUTUBE_LIVE.name,
                    label = "YouTube Live",
                    serverUrl = StreamingPlatform.YOUTUBE_LIVE.defaultServerUrl,
                    encryptedStreamKey = "",
                    isActive = true
                )
            )
            destinationDao.insert(
                StreamingDestinationEntity(
                    platform = StreamingPlatform.FACEBOOK_LIVE.name,
                    label = "Facebook Live",
                    serverUrl = StreamingPlatform.FACEBOOK_LIVE.defaultServerUrl,
                    encryptedStreamKey = "",
                    isActive = false
                )
            )
            destinationDao.insert(
                StreamingDestinationEntity(
                    platform = StreamingPlatform.CUSTOM_RTMP.name,
                    label = "Custom RTMP Server",
                    serverUrl = "",
                    encryptedStreamKey = "",
                    isActive = false
                )
            )
        }
    }

    suspend fun saveDestination(
        id: Long?,
        platform: StreamingPlatform,
        label: String,
        serverUrl: String,
        newRawStreamKey: String?,
        setActive: Boolean
    ): Long = withContext(Dispatchers.IO) {
        val cleanUrl = serverUrl.trim()
        val cleanLabel = label.trim().ifEmpty { platform.displayName }
        val existing = id?.let { destinationDao.getById(it) }
        val encryptedKey = when {
            newRawStreamKey == null -> existing?.encryptedStreamKey ?: ""
            newRawStreamKey.isBlank() -> ""
            else -> StreamKeyVault.encrypt(newRawStreamKey)
        }
        val now = System.currentTimeMillis()
        val entity = if (existing != null) {
            existing.copy(
                platform = platform.name,
                label = cleanLabel,
                serverUrl = cleanUrl,
                encryptedStreamKey = encryptedKey,
                updatedAt = now
            )
        } else {
            StreamingDestinationEntity(
                platform = platform.name,
                label = cleanLabel,
                serverUrl = cleanUrl,
                encryptedStreamKey = encryptedKey,
                isActive = false,
                createdAt = now,
                updatedAt = now
            )
        }
        val savedId = if (existing != null) {
            destinationDao.update(entity)
            existing.id
        } else {
            destinationDao.insert(entity)
        }
        if (setActive) {
            destinationDao.setActiveDestination(savedId)
        }
        addLog(LogLevel.INFO, LogCategory.SYSTEM, "Saved destination '$cleanLabel' (${platform.displayName})")
        savedId
    }

    suspend fun setActiveDestination(id: Long) = withContext(Dispatchers.IO) {
        destinationDao.setActiveDestination(id)
    }

    suspend fun deleteDestination(id: Long) = withContext(Dispatchers.IO) {
        destinationDao.deleteById(id)
    }

    suspend fun getActiveDestinationCredentials(): Triple<StreamingDestinationEntity, StreamingPlatform, String>? =
        withContext(Dispatchers.IO) {
            val active = destinationDao.getActive() ?: return@withContext null
            val platform = runCatching { StreamingPlatform.valueOf(active.platform) }
                .getOrDefault(StreamingPlatform.CUSTOM_RTMP)
            val key = StreamKeyVault.decrypt(active.encryptedStreamKey)
            Triple(active, platform, key)
        }

    suspend fun getDecryptedStreamKey(destinationId: Long): String = withContext(Dispatchers.IO) {
        val entity = destinationDao.getById(destinationId) ?: return@withContext ""
        StreamKeyVault.decrypt(entity.encryptedStreamKey)
    }

    suspend fun importVideoFromUri(uri: Uri): Result<VideoAssetEntity> = withContext(Dispatchers.IO) {
        runCatching {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // Non-persistable provider URI (e.g. Photo Picker); still accessible during current session
            }

            val existing = videoDao.getByUri(uri.toString())
            if (existing != null) {
                return@runCatching existing
            }

            var displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "Video"
            var fileSize = 0L
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIndex >= 0) {
                        displayName = cursor.getString(nameIndex) ?: displayName
                    }
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        fileSize = cursor.getLong(sizeIndex)
                    }
                }
            }

            val mimeType = context.contentResolver.getType(uri) ?: "video/mp4"
            var durationMs = 0L
            var width = 0
            var height = 0
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 0
                val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 0
                val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                    ?.toIntOrNull() ?: 0
                if (rotation == 90 || rotation == 270) {
                    width = rawH
                    height = rawW
                } else {
                    width = rawW
                    height = rawH
                }
            } finally {
                runCatching { retriever.release() }
            }

            val entity = VideoAssetEntity(
                uriString = uri.toString(),
                title = displayName,
                durationMs = durationMs,
                width = width,
                height = height,
                fileSizeBytes = fileSize,
                mimeType = mimeType
            )
            val id = videoDao.insert(entity)
            addLog(LogLevel.INFO, LogCategory.PLAYBACK, "Imported video '$displayName' (${width}x${height})")
            entity.copy(id = id)
        }
    }

    suspend fun deleteVideo(videoId: Long) = withContext(Dispatchers.IO) {
        videoDao.deleteById(videoId)
    }

    suspend fun createPlaylist(name: String, repeatPlaylist: Boolean = true): Long = withContext(Dispatchers.IO) {
        val cleanName = name.trim().ifEmpty { "Playlist" }
        playlistDao.insertPlaylist(PlaylistEntity(name = cleanName, repeatPlaylist = repeatPlaylist))
    }

    suspend fun updatePlaylistRepeat(playlist: PlaylistEntity, repeat: Boolean) = withContext(Dispatchers.IO) {
        playlistDao.updatePlaylist(playlist.copy(repeatPlaylist = repeat))
    }

    suspend fun deletePlaylist(playlistId: Long) = withContext(Dispatchers.IO) {
        playlistDao.deletePlaylistById(playlistId)
    }

    suspend fun addVideoToPlaylist(playlistId: Long, videoId: Long) = withContext(Dispatchers.IO) {
        val nextOrder = playlistDao.getMaxSortOrder(playlistId) + 1
        playlistDao.insertPlaylistItem(
            PlaylistItemEntity(
                playlistId = playlistId,
                videoId = videoId,
                sortOrder = nextOrder
            )
        )
    }

    suspend fun removeVideoFromPlaylist(playlistId: Long, videoId: Long) = withContext(Dispatchers.IO) {
        playlistDao.removeVideoFromPlaylist(playlistId, videoId)
    }

    suspend fun movePlaylistItem(playlistId: Long, fromIndex: Int, toIndex: Int) = withContext(Dispatchers.IO) {
        val items = playlistDao.getItemsForPlaylist(playlistId).toMutableList()
        if (fromIndex !in items.indices || toIndex !in items.indices) return@withContext
        val moved = items.removeAt(fromIndex)
        items.add(toIndex, moved)
        val reindexed = items.mapIndexed { idx, item -> item.copy(sortOrder = idx) }
        playlistDao.updatePlaylistItems(reindexed)
    }

    suspend fun getPlaylistVideos(playlistId: Long): List<VideoAssetEntity> = withContext(Dispatchers.IO) {
        playlistDao.getVideosForPlaylist(playlistId)
    }

    suspend fun saveOverlayConfig(config: OverlayConfigEntity) = withContext(Dispatchers.IO) {
        overlayDao.upsert(config.copy(id = 1))
    }

    suspend fun getOverlayConfig(): OverlayConfigEntity = withContext(Dispatchers.IO) {
        overlayDao.getConfig() ?: OverlayConfigEntity()
    }

    suspend fun persistLogoUriPermission(uri: Uri) = withContext(Dispatchers.IO) {
        try {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            // Photo Picker URIs may be temporary; copy into app internal files dir so logo survives app restarts!
        }
    }

    /**
     * Copies a selected logo image into app-private internal storage so the OpenGL compositor
     * always has reliable read access across background sessions and app restarts without needing storage permissions.
     */
    suspend fun copyLogoToInternalStorage(uri: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val destFile = java.io.File(context.filesDir, "studio_brand_logo.img")
            context.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: error("Unable to open selected logo image")
            Uri.fromFile(destFile).toString()
        }
    }

    suspend fun saveStreamSettings(settings: StreamSettingsEntity) = withContext(Dispatchers.IO) {
        settingsDao.upsert(settings.copy(id = 1))
    }

    suspend fun getStreamSettings(): StreamSettingsEntity = withContext(Dispatchers.IO) {
        settingsDao.getSettings() ?: StreamSettingsEntity()
    }

    suspend fun addRecording(entity: RecordingEntity): Long = withContext(Dispatchers.IO) {
        recordingDao.insert(entity)
    }

    suspend fun deleteRecording(recording: RecordingEntity) = withContext(Dispatchers.IO) {
        runCatching {
            val uri = Uri.parse(recording.contentUriString)
            if (uri.scheme == "content") {
                context.contentResolver.delete(uri, null, null)
            } else if (uri.scheme == "file" && uri.path != null) {
                java.io.File(uri.path!!).delete()
            }
        }
        recordingDao.deleteById(recording.id)
    }

    suspend fun addLog(
        level: LogLevel,
        category: LogCategory,
        message: String,
        rawKeyToRedact: String? = null
    ) = withContext(Dispatchers.IO) {
        val safeMessage = StreamKeyVault.redactSensitive(message, rawKeyToRedact)
        logDao.insert(
            StreamLogEntity(
                timestampMs = System.currentTimeMillis(),
                level = level.name,
                category = category.name,
                message = safeMessage
            )
        )
        logDao.pruneOld()
    }

    suspend fun clearLogs() = withContext(Dispatchers.IO) {
        logDao.clearAll()
    }
}
