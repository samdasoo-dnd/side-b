package com.donsik.sideb

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.donsik.sideb.data.LibraryCleaner
import com.donsik.sideb.data.MusicRepository
import com.donsik.sideb.data.SettingsStore
import com.donsik.sideb.data.SideBDatabase
import com.donsik.sideb.data.TrackEntity
import com.donsik.sideb.net.TrackFilters
import com.donsik.sideb.net.YouTubeClient
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v1.0.4 — 기존 일반 유튜브 기록 정리(마이그레이션) 검증.
 *
 * 실제 유튜브 대신 가짜 검색을 끼워 네트워크 없이 확인합니다.
 *  · 유튜버 영상(썸네일 i.ytimg.com, 채널명 아티스트)이 유튜브 뮤직 정식 곡으로 갱신되는지
 *  · 정식 음원이 없는 유튜버 영상은 '이어 듣기'에서 빠지되 좋아요는 지켜지는지
 *  · 네트워크가 막혔을 때는 기록을 지우지 않고 다음 실행으로 미루는지
 *  · 이미 유튜브 뮤직 곡인 기록은 건드리지 않는지
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibraryCleanerTest {

    private lateinit var db: SideBDatabase
    private lateinit var repo: MusicRepository
    private lateinit var context: Context

    private val searched = ArrayList<String>()
    private var responder: (String, Int) -> List<YouTubeClient.YtTrack> = { _, _ -> emptyList() }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SideBDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = MusicRepository(db.dao())
        searched.clear()
        responder = { _, _ -> emptyList() }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun cleaner() = LibraryCleaner(repo) { query, limit ->
        searched.add(query)
        responder(query, limit)
    }

    /** v1.0.3 이전에 일반 유튜브 검색으로 들어온 기록(사용자가 보낸 스크린샷의 '웅키' 영상). */
    private fun legacyTrack(
        id: String,
        title: String,
        artist: String
    ) = TrackEntity(
        videoId = id,
        title = title,
        artist = artist,
        durationMs = 250_000,
        thumbnailUrl = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
    )

    private fun officialTrack(id: String, title: String, artist: String) = TrackEntity(
        videoId = id,
        title = title,
        artist = artist,
        durationMs = 260_000,
        thumbnailUrl = "https://lh3.googleusercontent.com/abc123=w544-h544-l90-rj"
    )

    private fun official(id: String, title: String, artist: String) = YouTubeClient.YtTrack(
        videoId = id,
        title = title,
        artist = artist,
        durationMs = 260_000,
        thumbnailUrl = "https://lh3.googleusercontent.com/abc123=w544-h544-l90-rj"
    )

    // ────────────────────────── 판정 규칙 ──────────────────────────

    @Test
    fun youtuberVideoIsDetectedAsLegacy() {
        assertTrue(
            TrackFilters.isLegacyGeneralVideo(
                "[굿 윌 헌팅] Oasis - Live Forever",
                "웅키",
                "https://i.ytimg.com/vi/abc/hqdefault.jpg"
            )
        )
        assertTrue(
            TrackFilters.isLegacyGeneralVideo(
                "Yellow (한글 가사 해석)",
                "웅키",
                "https://lh3.googleusercontent.com/x=w544-h544"
            )
        )
        assertTrue("가수 칸이 빈 기록", TrackFilters.isLegacyGeneralVideo("어떤 영상", "", ""))
        assertFalse(
            "유튜브 뮤직 곡은 건드리지 않습니다",
            TrackFilters.isLegacyGeneralVideo(
                "Live Forever",
                "Oasis",
                "https://lh3.googleusercontent.com/abc=w544-h544-l90-rj"
            )
        )
    }

    @Test
    fun leadingBracketTagsAreStripped() {
        assertEquals("Oasis - Live Forever", TrackFilters.stripLeadingTags("[굿 윌 헌팅] Oasis - Live Forever"))
        assertEquals("밤편지", TrackFilters.stripLeadingTags("[MV] 밤편지"))
        assertEquals("Live Forever", TrackFilters.stripLeadingTags("Live Forever"))
    }

    // ────────────────────────── 정리 동작 ──────────────────────────

    @Test
    fun legacyYoutuberTrackIsRefreshedToOfficialSong() = runBlocking {
        val legacy = legacyTrack("WUNGKI00001", "[굿 윌 헌팅] Oasis - Live Forever", "웅키")
        repo.rememberTracks(listOf(legacy))
        repo.recordPlay(legacy.videoId)

        responder = { query, _ ->
            if (query.contains("Live Forever", true)) listOf(official("OFFICIAL001", "Live Forever", "Oasis"))
            else emptyList()
        }

        val result = cleaner().run()

        assertEquals(1, result.scanned)
        assertEquals(1, result.refreshed)
        assertEquals(0, result.removed)
        assertFalse(result.aborted)

        val recent = repo.recentTracksNow(10)
        assertEquals(1, recent.size)
        assertEquals("아티스트는 원곡 가수로 바뀌어야 합니다", "Oasis", recent[0].artist)
        assertEquals("Live Forever", recent[0].title)
        assertTrue("정사각형 앨범아트", recent[0].thumbnailUrl.contains("googleusercontent"))
        assertEquals("재생 수는 유지", 1, recent[0].playCount)
        assertTrue("가수+곡명으로 먼저 검색", searched.first().contains("Oasis", true))
    }

    @Test
    fun unmatchedYoutuberVideoLeavesRecentButKeepsLike() = runBlocking {
        val likedLegacy = legacyTrack("WUNGKI00002", "Yellow (한글 가사 해석)", "웅키")
        val plainLegacy = legacyTrack("WUNGKI00003", "아무 유튜버 브이로그", "웅키")
        repo.rememberTracks(listOf(likedLegacy, plainLegacy))
        repo.toggleLike(likedLegacy.videoId)
        repo.recordPlay(likedLegacy.videoId)
        repo.recordPlay(plainLegacy.videoId)

        responder = { _, _ -> emptyList() } // 유튜브 뮤직에 정식 곡이 없음

        val result = cleaner().run()

        assertEquals(2, result.removed)
        assertEquals(1, result.kept)
        assertTrue("이어 듣기에는 남지 않습니다", repo.recentTracksNow(10).isEmpty())
        assertEquals("좋아요는 지켜집니다", 1, repo.likedTracksNow(10).size)
        assertNotNull("좋아요 곡 행은 남습니다", repo.track(likedLegacy.videoId))
        assertNull("좋아요도 플레이리스트도 없는 곡은 지웁니다", repo.track(plainLegacy.videoId))
    }

    @Test
    fun networkFailureDoesNotDeleteHistory() = runBlocking {
        val legacy = legacyTrack("WUNGKI00004", "[굿 윌 헌팅] Oasis - Live Forever", "웅키")
        repo.rememberTracks(listOf(legacy))
        repo.recordPlay(legacy.videoId)

        responder = { _, _ -> throw java.io.IOException("offline") }

        val result = cleaner().run()

        assertTrue("다음 실행에서 다시 시도해야 합니다", result.aborted)
        assertEquals(0, result.removed)
        assertEquals(0, result.refreshed)
        assertEquals("검색이 막혔을 때는 기록을 지우지 않습니다", 1, repo.recentTracksNow(10).size)
        assertEquals("[굿 윌 헌팅] Oasis - Live Forever", repo.recentTracksNow(10)[0].title)
    }

    @Test
    fun cleanLibraryIsNotTouched() = runBlocking {
        repo.rememberTracks(
            listOf(
                officialTrack("OFFICIAL002", "밤편지", "아이유"),
                officialTrack("OFFICIAL003", "Live Forever", "Oasis")
            )
        )
        repo.recordPlay("OFFICIAL002")
        repo.recordPlay("OFFICIAL003")

        val result = cleaner().run()

        assertEquals(0, result.scanned)
        assertTrue("이미 유튜브 뮤직 곡이면 검색하지 않습니다: $searched", searched.isEmpty())
        assertEquals(2, repo.recentTracksNow(10).size)
    }

    @Test
    fun cleanedHistorySeedsOfficialArtists() = runBlocking {
        val legacy = legacyTrack("WUNGKI00005", "[굿 윌 헌팅] Oasis - Live Forever", "웅키")
        repo.rememberTracks(listOf(legacy))
        repo.recordPlay(legacy.videoId)

        responder = { query, _ ->
            if (query.contains("Live Forever", true)) listOf(official("OFFICIAL004", "Live Forever", "Oasis"))
            else emptyList()
        }
        cleaner().run()

        val artists = repo.recentTracksNow(10).map { it.artist }
        assertEquals(listOf("Oasis"), artists)
        assertFalse("유튜버 이름은 추천 시드에서 빠집니다", artists.any { it == "웅키" })
    }

    @Test
    fun bestMatchRejectsUnrelatedTitles() {
        val legacy = legacyTrack("WUNGKI00006", "Oasis - Wonderwall", "웅키")
        val unmatched = cleaner().bestMatch(
            legacy,
            listOf(official("OFFICIAL005", "Live Forever", "Oasis"))
        )
        assertNull("제목이 전혀 다른 곡으로 바꾸지 않습니다", unmatched)
    }

    // ────────────────────────── 설정 플래그 ──────────────────────────

    @Test
    fun migrationFlagStartsNeededAndSticks() {
        val settings = SettingsStore(context)
        assertTrue(settings.needsYtMusicMigration())
        settings.markYtMusicMigrated()
        assertFalse(settings.needsYtMusicMigration())
        // 앱을 다시 켜도(새 인스턴스) 유지됩니다.
        assertFalse(SettingsStore(context).needsYtMusicMigration())
    }
}
