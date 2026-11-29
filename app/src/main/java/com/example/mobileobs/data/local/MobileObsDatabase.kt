package com.example.mobileobs.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        StreamingDestinationEntity::class,
        VideoAssetEntity::class,
        PlaylistEntity::class,
        PlaylistItemEntity::class,
        OverlayConfigEntity::class,
        StreamSettingsEntity::class,
        RecordingEntity::class,
        StreamLogEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class MobileObsDatabase : RoomDatabase() {
    abstract fun destinationDao(): DestinationDao
    abstract fun videoAssetDao(): VideoAssetDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun overlayConfigDao(): OverlayConfigDao
    abstract fun streamSettingsDao(): StreamSettingsDao
    abstract fun recordingDao(): RecordingDao
    abstract fun streamLogDao(): StreamLogDao

    companion object {
        @Volatile
        private var INSTANCE: MobileObsDatabase? = null

        fun getInstance(context: Context): MobileObsDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    MobileObsDatabase::class.java,
                    "mobile_obs_studio.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
