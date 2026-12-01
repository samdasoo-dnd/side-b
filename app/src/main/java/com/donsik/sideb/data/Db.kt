package com.donsik.sideb.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

// ────────────────────────────── 엔티티 ──────────────────────────────

/** 유튜브에서 찾은 곡 한 곡. videoId 가 곡의 주소(스포티파이의 트랙 ID 역할). */
@Entity(tableName = "tracks")
data class TrackEntity(
    @PrimaryKey val videoId: String,
    val title: String,
    val artist: String,
    val durationMs: Long = 0L,
    val thumbnailUrl: String = "",
    val playCount: Int = 0,
    val lastPlayedAt: Long = 0L,
    val addedAt: Long = 0L,
    /** 재생 시작 후 30초 안에 넘긴 횟수 (v1.0.4) */
    val skipCount: Int = 0,
    /** 곡 길이의 70% 이상을 들은 횟수 (v1.0.4) */
    val completeCount: Int = 0
)

@Entity(tableName = "likes")
data class LikeEntity(
    @PrimaryKey val videoId: String,
    val likedAt: Long
)

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val createdAt: Long
)

@Entity(tableName = "playlist_tracks", primaryKeys = ["playlistId", "videoId"])
data class PlaylistTrackEntity(
    val playlistId: Long,
    val videoId: String,
    val position: Int,
    val addedAt: Long
)

@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val videoId: String,
    val playedAt: Long
)

/** 추천 결과 캐시(오프라인에서도 홈이 비지 않도록). */
@Entity(tableName = "cache")
data class CacheEntity(
    @PrimaryKey val key: String,
    val value: String,
    val updatedAt: Long
)

data class PlaylistWithCount(
    val id: Long,
    val name: String,
    val createdAt: Long,
    val itemCount: Int
)

// ────────────────────────────── DAO ──────────────────────────────

@Dao
interface MusicDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrack(track: TrackEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTracks(tracks: List<TrackEntity>)

    @Query("SELECT * FROM tracks WHERE videoId = :videoId")
    suspend fun track(videoId: String): TrackEntity?

    @Query("SELECT * FROM tracks WHERE videoId = :videoId")
    fun trackFlow(videoId: String): Flow<TrackEntity?>

    @Query("SELECT * FROM tracks WHERE videoId IN (:ids)")
    suspend fun tracksByIds(ids: List<String>): List<TrackEntity>

    @Query("SELECT * FROM tracks ORDER BY addedAt DESC LIMIT :limit")
    fun allTracks(limit: Int): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE playCount > 0 ORDER BY playCount DESC, lastPlayedAt DESC LIMIT :limit")
    suspend fun topTracks(limit: Int): List<TrackEntity>

    /** v1.0.4 — 30초 안에 넘긴 횟수 */
    @Query("UPDATE tracks SET skipCount = skipCount + 1 WHERE videoId = :videoId")
    suspend fun bumpSkip(videoId: String)

    /** v1.0.4 — 곡 길이의 70% 이상 들은 횟수 */
    @Query("UPDATE tracks SET completeCount = completeCount + 1 WHERE videoId = :videoId")
    suspend fun bumpComplete(videoId: String)

    /** v1.0.4 — 취향 계산용(재생·스킵·완청 기록이 있는 곡만) */
    @Query("SELECT * FROM tracks WHERE playCount > 0 OR skipCount > 0 OR completeCount > 0")
    suspend fun tasteRows(): List<TrackEntity>

    @Query("UPDATE tracks SET playCount = playCount + 1, lastPlayedAt = :at WHERE videoId = :videoId")
    suspend fun bumpPlay(videoId: String, at: Long)

    // ── 좋아요 ──
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun like(like: LikeEntity)

    @Query("DELETE FROM likes WHERE videoId = :videoId")
    suspend fun unlike(videoId: String)

    @Query("SELECT EXISTS(SELECT 1 FROM likes WHERE videoId = :videoId)")
    suspend fun isLikedNow(videoId: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM likes WHERE videoId = :videoId)")
    fun isLiked(videoId: String): Flow<Boolean>

    @Query("SELECT t.* FROM tracks t INNER JOIN likes l ON t.videoId = l.videoId ORDER BY l.likedAt DESC")
    fun likedTracks(): Flow<List<TrackEntity>>

    @Query("SELECT t.* FROM tracks t INNER JOIN likes l ON t.videoId = l.videoId ORDER BY l.likedAt DESC LIMIT :limit")
    suspend fun likedTracksNow(limit: Int): List<TrackEntity>

    @Query("SELECT COUNT(*) FROM likes")
    fun likeCount(): Flow<Int>

    // ── 플레이리스트 ──
    @Insert
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Query("UPDATE playlists SET name = :name WHERE id = :id")
    suspend fun renamePlaylist(id: Long, name: String)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :id")
    suspend fun deletePlaylistItems(id: Long)

    @Query(
        "SELECT p.id AS id, p.name AS name, p.createdAt AS createdAt, " +
            "(SELECT COUNT(*) FROM playlist_tracks pt WHERE pt.playlistId = p.id) AS itemCount " +
            "FROM playlists p ORDER BY p.createdAt ASC"
    )
    fun playlists(): Flow<List<PlaylistWithCount>>

    @Query("SELECT * FROM playlists ORDER BY createdAt ASC")
    suspend fun playlistsNow(): List<PlaylistEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addToPlaylist(item: PlaylistTrackEntity)

    @Query("SELECT COALESCE(MAX(position), 0) + 1 FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun nextPosition(playlistId: Long): Int

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND videoId = :videoId")
    suspend fun removeFromPlaylist(playlistId: Long, videoId: String)

    @Query(
        "SELECT t.* FROM tracks t INNER JOIN playlist_tracks pt ON t.videoId = pt.videoId " +
            "WHERE pt.playlistId = :playlistId ORDER BY pt.position ASC"
    )
    fun playlistTracks(playlistId: Long): Flow<List<TrackEntity>>

    @Query(
        "SELECT t.* FROM tracks t INNER JOIN playlist_tracks pt ON t.videoId = pt.videoId " +
            "WHERE pt.playlistId = :playlistId ORDER BY pt.position ASC"
    )
    suspend fun playlistTracksNow(playlistId: Long): List<TrackEntity>

    @Query("SELECT COUNT(*) FROM playlist_tracks WHERE playlistId = :playlistId AND videoId = :videoId")
    suspend fun inPlaylist(playlistId: Long, videoId: String): Int

    // ── 재생 기록 ──
    @Insert
    suspend fun insertHistory(history: HistoryEntity)

    @Query(
        "SELECT t.* FROM tracks t INNER JOIN (SELECT videoId, MAX(playedAt) AS m FROM history GROUP BY videoId) h " +
            "ON t.videoId = h.videoId ORDER BY h.m DESC LIMIT :limit"
    )
    fun recentTracks(limit: Int): Flow<List<TrackEntity>>

    @Query(
        "SELECT t.* FROM tracks t INNER JOIN (SELECT videoId, MAX(playedAt) AS m FROM history GROUP BY videoId) h " +
            "ON t.videoId = h.videoId ORDER BY h.m DESC LIMIT :limit"
    )
    suspend fun recentTracksNow(limit: Int): List<TrackEntity>

    @Query("SELECT COUNT(*) FROM history")
    suspend fun historyCount(): Int

    /** v1.0.4 기록 정리 — 이 곡의 재생 기록을 지워 '이어 듣기'·추천 시드에서 뻐니다. */
    @Query("DELETE FROM history WHERE videoId = :videoId")
    suspend fun deleteHistory(videoId: String)

    /** v1.0.4 기록 정리 — 유튜버 영상 한 줄을 지웁니다(좋아요·플레이리스트에 없을 때만). */
    @Query("DELETE FROM tracks WHERE videoId = :videoId")
    suspend fun deleteTrack(videoId: String)

    /** 이 곡이 어느 플레이리스트에든 담겨 있는지. */
    @Query("SELECT COUNT(*) FROM playlist_tracks WHERE videoId = :videoId")
    suspend fun playlistUses(videoId: String): Int

    @Query("DELETE FROM cache")
    suspend fun clearCache()

    // ── 캐시 ──
    @Query("SELECT * FROM cache WHERE key = :key")
    suspend fun cache(key: String): CacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCache(cache: CacheEntity)
}

// ────────────────────────────── DB ──────────────────────────────

@Database(
    entities = [
        TrackEntity::class,
        LikeEntity::class,
        PlaylistEntity::class,
        PlaylistTrackEntity::class,
        HistoryEntity::class,
        CacheEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class SideBDatabase : RoomDatabase() {
    abstract fun dao(): MusicDao

    companion object {
        /**
         * v1.0.3(스키마 1) → v1.0.4(스키마 2).
         *
         * 스킵·완청 카운터 두 칸만 더합니다.
         * `fallbackToDestructiveMigration` 에 맡기면 좋아요·플레이리스트·취향 가수가
         * 날아가므로 반드시 ALTER TABLE 로 제자리에서 올립니다.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN skipCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tracks ADD COLUMN completeCount INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun build(context: Context): SideBDatabase =
            Room.databaseBuilder(context, SideBDatabase::class.java, "sideb.db")
                .addMigrations(MIGRATION_1_2)
                .fallbackToDestructiveMigration()
                .build()
    }
}

// ────────────────────────────── 리포지토리 ──────────────────────────────

/** 화면과 서비스가 함께 쓰는 로컬 저장소 입구. */
class MusicRepository(private val dao: MusicDao) {

    val likedTracks: Flow<List<TrackEntity>> = dao.likedTracks()
    val likeCount: Flow<Int> = dao.likeCount()
    val playlists: Flow<List<PlaylistWithCount>> = dao.playlists()

    fun isLiked(videoId: String): Flow<Boolean> = dao.isLiked(videoId)
    suspend fun isLikedNow(videoId: String): Boolean = dao.isLikedNow(videoId)

    fun recentTracks(limit: Int = 40): Flow<List<TrackEntity>> = dao.recentTracks(limit)
    suspend fun recentTracksNow(limit: Int = 40): List<TrackEntity> = dao.recentTracksNow(limit)

    suspend fun track(videoId: String): TrackEntity? = dao.track(videoId)

    suspend fun tracksByIds(ids: List<String>): List<TrackEntity> =
        if (ids.isEmpty()) emptyList() else dao.tracksByIds(ids)

    /** 검색 결과를 DB 에 넣고, 이미 있던 곡의 재생 수는 유지합니다. */
    suspend fun rememberTracks(tracks: List<TrackEntity>) {
        val now = System.currentTimeMillis()
        val rows = tracks.map { t ->
            val old = dao.track(t.videoId)
            t.copy(
                playCount = old?.playCount ?: 0,
                lastPlayedAt = old?.lastPlayedAt ?: 0L,
                addedAt = old?.addedAt ?: now
            )
        }
        dao.upsertTracks(rows)
    }

    suspend fun toggleLike(videoId: String): Boolean {
        val liked = dao.isLikedNow(videoId)
        if (liked) {
            dao.unlike(videoId)
        } else {
            dao.like(LikeEntity(videoId, System.currentTimeMillis()))
        }
        return !liked
    }

    suspend fun recordPlay(videoId: String) {
        val now = System.currentTimeMillis()
        dao.bumpPlay(videoId, now)
        dao.insertHistory(HistoryEntity(videoId = videoId, playedAt = now))
    }

    /** v1.0.4 — 30초 안에 넘겼습니다(취향 감점 신호). */
    suspend fun recordSkip(videoId: String) {
        if (videoId.isBlank()) return
        dao.bumpSkip(videoId)
    }

    /** v1.0.4 — 끝까지 들었습니다(취향 가점 신호). */
    suspend fun recordComplete(videoId: String) {
        if (videoId.isBlank()) return
        dao.bumpComplete(videoId)
    }

    /** v1.0.4 — 가수별 재생·스킵·완청 기록. */
    suspend fun artistTaste(): Map<String, ArtistTaste> {
        val rows = dao.tasteRows()
        val likedIds = dao.likedTracksNow(200).map { it.videoId }.toSet()
        return TasteScoring.fromTracks(rows, likedIds)
    }

    suspend fun topTracks(limit: Int = 12): List<TrackEntity> = dao.topTracks(limit)
    suspend fun likedTracksNow(limit: Int = 40): List<TrackEntity> = dao.likedTracksNow(limit)

    suspend fun createPlaylist(name: String): Long =
        dao.insertPlaylist(PlaylistEntity(name = name.trim(), createdAt = System.currentTimeMillis()))

    suspend fun renamePlaylist(id: Long, name: String) = dao.renamePlaylist(id, name.trim())

    suspend fun deletePlaylist(id: Long) {
        dao.deletePlaylistItems(id)
        dao.deletePlaylist(id)
    }

    suspend fun addToPlaylist(playlistId: Long, videoId: String) {
        val exists = dao.inPlaylist(playlistId, videoId)
        if (exists == 0) {
            dao.addToPlaylist(
                PlaylistTrackEntity(
                    playlistId = playlistId,
                    videoId = videoId,
                    position = dao.nextPosition(playlistId),
                    addedAt = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun removeFromPlaylist(playlistId: Long, videoId: String) =
        dao.removeFromPlaylist(playlistId, videoId)

    fun playlistTracks(playlistId: Long): Flow<List<TrackEntity>> = dao.playlistTracks(playlistId)
    suspend fun playlistTracksNow(playlistId: Long): List<TrackEntity> = dao.playlistTracksNow(playlistId)
    suspend fun playlistsNow(): List<PlaylistEntity> = dao.playlistsNow()

    suspend fun putCache(key: String, value: String) =
        dao.putCache(CacheEntity(key, value, System.currentTimeMillis()))

    suspend fun getCache(key: String): CacheEntity? = dao.cache(key)

    /** v1.0.4 — 홈·오토 추천 캐시를 모두 버려 새 추천으로 바로 버꿉니다. */
    suspend fun clearCache() = dao.clearCache()

    /** v1.0.4 — 이 곡의 재생 기록만 지워 '이어 듣기'·추천 시드에서 뻐니다(좋아요는 그대로). */
    suspend fun forgetFromRecent(videoId: String) = dao.deleteHistory(videoId)

    /** v1.0.4 — 이 곡이 어떤 플레이리스트에든 담겨 있는지. */
    suspend fun isInAnyPlaylist(videoId: String): Boolean = dao.playlistUses(videoId) > 0

    /** v1.0.4 — 정리된 곡이 어떤 플레이리스트에도 없을 때만 곡 자체를 지웁니다. */
    suspend fun forgetTrack(videoId: String) {
        if (dao.playlistUses(videoId) > 0) return
        if (dao.isLikedNow(videoId)) return
        dao.deleteTrack(videoId)
    }
}
