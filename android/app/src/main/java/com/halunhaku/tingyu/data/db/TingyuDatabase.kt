package com.halunhaku.tingyu.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Room database holding the 4 shared library tables (tracks, music_sources,
 * playlists, playlist_items).
 *
 * Room enables `PRAGMA foreign_keys = ON` on every connection, so deleting a
 * track or playlist cascades into playlist_items exactly like the desktop
 * client's writable connection.
 */
@Database(
    entities = [
        TrackEntity::class,
        MusicSourceEntity::class,
        PlaylistEntity::class,
        PlaylistItemEntity::class,
    ],
    version = TingyuDatabase.SCHEMA_VERSION,
    exportSchema = true,
)
abstract class TingyuDatabase : RoomDatabase() {

    abstract fun trackDao(): TrackDao

    abstract fun sourceDao(): SourceDao

    abstract fun playlistDao(): PlaylistDao

    companion object {
        const val SCHEMA_VERSION = 1
        const val DATABASE_NAME = "tingyu.db"

        /** Builds the on-device database. Room's FK enforcement is always on. */
        fun build(context: Context): TingyuDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                TingyuDatabase::class.java,
                DATABASE_NAME,
            ).build()
    }
}
