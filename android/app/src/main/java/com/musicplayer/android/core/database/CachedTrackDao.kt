package com.musicplayer.android.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CachedTrackDao {
    @Query("SELECT * FROM cached_tracks ORDER BY cachedAtTimestamp DESC")
    fun getAllCachedTracks(): Flow<List<CachedTrackEntity>>

    @Query("SELECT * FROM cached_tracks WHERE title LIKE '%' || :query || '%' OR artist LIKE '%' || :query || '%' ORDER BY cachedAtTimestamp DESC")
    fun searchCachedTracks(query: String): Flow<List<CachedTrackEntity>>

    @Query("SELECT * FROM cached_tracks WHERE id = :id LIMIT 1")
    suspend fun getTrackById(id: String): CachedTrackEntity?

    @Query("SELECT * FROM cached_tracks WHERE id = :id LIMIT 1")
    fun getTrackByIdDirect(id: String): CachedTrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTrack(track: CachedTrackEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMetadataIfAbsent(track: CachedTrackEntity)

    @Query("DELETE FROM cached_tracks WHERE id = :id")
    suspend fun deleteTrack(id: String)

    @Query("DELETE FROM cached_tracks")
    suspend fun clearAll()

    /** Synchronous snapshot for offline fallback — returns list once, not a reactive stream */
    @Query("SELECT * FROM cached_tracks ORDER BY cachedAtTimestamp DESC LIMIT 200")
    suspend fun getAllCachedTracksSync(): List<CachedTrackEntity>

    /** Returns all rows with a localFilePath (never truncated by metadata-only search rows). */
    @Query("SELECT * FROM cached_tracks WHERE localFilePath IS NOT NULL ORDER BY cachedAtTimestamp DESC")
    suspend fun getDownloadedTracksSync(): List<CachedTrackEntity>
}
