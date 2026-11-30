package com.donsik.sideb

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.donsik.sideb.data.MusicRepository
import com.donsik.sideb.data.SideBDatabase
import com.donsik.sideb.data.TrackEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Room 저장소 검증 — 좋아요·플레이리스트·최근 재생 쿼리가 실제로 도는지 확인합니다.
 * (앱을 켜지 않고 JVM 에서 돌아가는 실제 SQLite 로 테스트)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MusicRepositoryTest {

    private lateinit var db: SideBDatabase
    private lateinit var repo: MusicRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, SideBDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = MusicRepository(db.dao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun track(id: String, title: String, artist: String) = TrackEntity(
        videoId = id,
        title = title,
        artist = artist,
        durationMs = 200_000,
        thumbnailUrl = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
    )

    @Test
    fun like_toggle_and_list() = runBlocking {
        repo.rememberTracks(listOf(track("aaaaaaaaaaa", "밤편지", "아이유"), track("bbbbbbbbbbb", "NEON", "A2O")))

        assertFalse(repo.isLikedNow("aaaaaaaaaaa"))
        assertTrue(repo.toggleLike("aaaaaaaaaaa"))
        assertTrue(repo.isLikedNow("aaaaaaaaaaa"))

        val liked = repo.likedTracks.first()
        assertEquals(1, liked.size)
        assertEquals("밤편지", liked[0].title)

        assertFalse(repo.toggleLike("aaaaaaaaaaa"))
        assertEquals(0, repo.likedTracks.first().size)
    }

    @Test
    fun playlist_create_add_remove() = runBlocking {
        val a = track("aaaaaaaaaaa", "밤편지", "아이유")
        val b = track("bbbbbbbbbbb", "NEON", "A2O")
        repo.rememberTracks(listOf(a, b))

        val id = repo.createPlaylist("새벽 드라이브")
        repo.addToPlaylist(id, a.videoId)
        repo.addToPlaylist(id, b.videoId)
        // 중복 추가는 무시
        repo.addToPlaylist(id, a.videoId)

        val lists = repo.playlists.first()
        assertEquals(1, lists.size)
        assertEquals("새벽 드라이브", lists[0].name)
        assertEquals(2, lists[0].itemCount)

        val items = repo.playlistTracksNow(id)
        assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb"), items.map { it.videoId })

        repo.removeFromPlaylist(id, a.videoId)
        assertEquals(1, repo.playlistTracksNow(id).size)

        repo.deletePlaylist(id)
        assertEquals(0, repo.playlists.first().size)
    }

    @Test
    fun recent_tracks_follow_last_played() = runBlocking {
        val a = track("aaaaaaaaaaa", "밤편지", "아이유")
        val b = track("bbbbbbbbbbb", "NEON", "A2O")
        repo.rememberTracks(listOf(a, b))

        repo.recordPlay(a.videoId)
        Thread.sleep(5)
        repo.recordPlay(b.videoId)

        val recent = repo.recentTracksNow(10)
        assertEquals(listOf("bbbbbbbbbbb", "aaaaaaaaaaa"), recent.map { it.videoId })

        val top = repo.topTracks(10)
        assertEquals("bbbbbbbbbbb", top[0].videoId)
        assertEquals(1, top[0].playCount)
    }

    @Test
    fun cache_roundtrip() = runBlocking {
        repo.putCache("home_daily", "[\"aaaaaaaaaaa\",\"bbbbbbbbbbb\"]")
        val cached = repo.getCache("home_daily")
        assertEquals("[\"aaaaaaaaaaa\",\"bbbbbbbbbbb\"]", cached?.value)
    }
}
