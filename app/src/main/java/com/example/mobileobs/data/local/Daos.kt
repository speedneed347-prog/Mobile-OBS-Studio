package com.example.mobileobs.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DestinationDao {
    @Query("SELECT * FROM streaming_destinations ORDER BY isActive DESC, updatedAt DESC")
    fun observeAll(): Flow<List<StreamingDestinationEntity>>

    @Query("SELECT * FROM streaming_destinations WHERE isActive = 1 LIMIT 1")
    suspend fun getActive(): StreamingDestinationEntity?

    @Query("SELECT * FROM streaming_destinations WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): StreamingDestinationEntity?

    @Query("SELECT COUNT(*) FROM streaming_destinations")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: StreamingDestinationEntity): Long

    @Update
    suspend fun update(entity: StreamingDestinationEntity)

    @Query("UPDATE streaming_destinations SET isActive = 0")
    suspend fun clearAllActive()

    @Query("UPDATE streaming_destinations SET isActive = 1, updatedAt = :now WHERE id = :id")
    suspend fun markActive(id: Long, now: Long = System.currentTimeMillis())

    @Transaction
    suspend fun setActiveDestination(id: Long) {
        clearAllActive()
        markActive(id)
    }

    @Query("DELETE FROM streaming_destinations WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface VideoAssetDao {
    @Query("SELECT * FROM video_assets ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<VideoAssetEntity>>

    @Query("SELECT * FROM video_assets WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): VideoAssetEntity?

    @Query("SELECT * FROM video_assets WHERE uriString = :uriString LIMIT 1")
    suspend fun getByUri(uriString: String): VideoAssetEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: VideoAssetEntity): Long

    @Query("DELETE FROM video_assets WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY createdAt DESC")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlist_items ORDER BY sortOrder ASC, id ASC")
    fun observeAllItems(): Flow<List<PlaylistItemEntity>>

    @Query(
        """
        SELECT v.* FROM video_assets v
        INNER JOIN playlist_items pi ON pi.videoId = v.id
        WHERE pi.playlistId = :playlistId
        ORDER BY pi.sortOrder ASC, pi.id ASC
        """
    )
    suspend fun getVideosForPlaylist(playlistId: Long): List<VideoAssetEntity>

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM playlist_items WHERE playlistId = :playlistId")
    suspend fun getMaxSortOrder(playlistId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylist(entity: PlaylistEntity): Long

    @Update
    suspend fun updatePlaylist(entity: PlaylistEntity)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylistById(id: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistItem(item: PlaylistItemEntity): Long

    @Query("SELECT * FROM playlist_items WHERE playlistId = :playlistId ORDER BY sortOrder ASC, id ASC")
    suspend fun getItemsForPlaylist(playlistId: Long): List<PlaylistItemEntity>

    @Query("DELETE FROM playlist_items WHERE id = :itemId")
    suspend fun deletePlaylistItemById(itemId: Long)

    @Query("DELETE FROM playlist_items WHERE playlistId = :playlistId AND videoId = :videoId")
    suspend fun removeVideoFromPlaylist(playlistId: Long, videoId: Long)

    @Update
    suspend fun updatePlaylistItems(items: List<PlaylistItemEntity>)
}

@Dao
interface OverlayConfigDao {
    @Query("SELECT * FROM overlay_config WHERE id = 1 LIMIT 1")
    fun observeConfig(): Flow<OverlayConfigEntity?>

    @Query("SELECT * FROM overlay_config WHERE id = 1 LIMIT 1")
    suspend fun getConfig(): OverlayConfigEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: OverlayConfigEntity)
}

@Dao
interface StreamSettingsDao {
    @Query("SELECT * FROM stream_settings WHERE id = 1 LIMIT 1")
    fun observeSettings(): Flow<StreamSettingsEntity?>

    @Query("SELECT * FROM stream_settings WHERE id = 1 LIMIT 1")
    suspend fun getSettings(): StreamSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: StreamSettingsEntity)
}

@Dao
interface RecordingDao {
    @Query("SELECT * FROM recordings ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<RecordingEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: RecordingEntity): Long

    @Query("DELETE FROM recordings WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface StreamLogDao {
    @Query("SELECT * FROM stream_logs ORDER BY timestampMs DESC, id DESC LIMIT 300")
    fun observeRecent(): Flow<List<StreamLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: StreamLogEntity)

    @Query("DELETE FROM stream_logs WHERE id NOT IN (SELECT id FROM stream_logs ORDER BY timestampMs DESC, id DESC LIMIT 500)")
    suspend fun pruneOld()

    @Query("DELETE FROM stream_logs")
    suspend fun clearAll()
}
