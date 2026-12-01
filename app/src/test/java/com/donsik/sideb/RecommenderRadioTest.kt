package com.donsik.sideb

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.donsik.sideb.data.MusicRepository
import com.donsik.sideb.data.SettingsStore
import com.donsik.sideb.data.SideBDatabase
import com.donsik.sideb.data.TrackEntity
import com.donsik.sideb.net.AppleMusicFeed
import com.donsik.sideb.net.GeminiClient
import com.donsik.sideb.net.NoAudioExtractor
import com.donsik.sideb.net.YouTubeClient
import com.donsik.sideb.rec.Recommender
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
 * v1.0.4 — 유튜브 뮤직 연관 라디오(RDAMVM) 우선 추천 + 스킵/완청 취향 반영 검증.
 *
 *  · 라디오가 있으면 검색어 폴백을 쓰지 않고 라디오 순서대로 이어 붙이는지
 *  · 계속 넘긴 가수는 후보에서 빠지고, 끝까지 들은 가수는 앞으로 당겨지는지
 *  · AI DJ 가 켜져 있으면 백지 생성이 아니라 **라디오 후보 안에서만** 고르고 이유(why)를 붙이는지
 *  · 라디오가 비었을 때만 기존 통계·검색 폴백으로 가는지
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecommenderRadioTest {

    private lateinit var db: SideBDatabase
    private lateinit var repo: MusicRepository
    private lateinit var settings: SettingsStore
    private lateinit var context: Context

    private val searchedQueries = ArrayList<String>()
    private val askedPrompts = ArrayList<String>()
    private val radioCalls = ArrayList<String>()
    private var radio: List<YouTubeClient.YtTrack> = emptyList()
    private var searchResponder: (String, Int) -> List<YouTubeClient.YtTrack> = { _, _ -> emptyList() }
    private var askReply: GeminiClient.Reply = GeminiClient.Reply(false, null, null, "테스트 기본 응답 없음")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SideBDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = MusicRepository(db.dao())
        settings = SettingsStore(context)
        settings.setGeminiKey("")
        settings.setFavoriteArtists(emptyList())
        settings.setArtistOnboardingDone(true)
        searchedQueries.clear()
        askedPrompts.clear()
        radioCalls.clear()
        radio = emptyList()
        searchResponder = { _, _ -> emptyList() }
        askReply = GeminiClient.Reply(false, null, null, "테스트 기본 응답 없음")
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun yt(id: String, title: String, artist: String) = YouTubeClient.YtTrack(
        videoId = id,
        title = title,
        artist = artist,
        durationMs = 200_000,
        thumbnailUrl = "https://yt3.googleusercontent.com/art=w544-h544"
    )

    private fun recommender(): Recommender = Recommender(
        youtube = YouTubeClient(extractor = NoAudioExtractor),
        gemini = GeminiClient(settings),
        repo = repo,
        settings = settings,
        apple = AppleMusicFeed(),
        searchFn = { query, limit ->
            searchedQueries.add(query)
            searchResponder(query, limit)
        },
        radioFn = { videoId, _ ->
            radioCalls.add(videoId)
            radio
        },
        askFn = { prompt, _ ->
            askedPrompts.add(prompt)
            askReply
        }
    )

    private fun unlockAi() {
        settings.setGeminiKey("AQ.test_key_for_unit_tests")
        settings.setAiDjEnabled(true)
    }

    private fun seedTrack(id: String = "UcP8Zajrtuw", artist: String = "HYBS") =
        TrackEntity(
            videoId = id,
            title = "Rockstar",
            artist = artist,
            durationMs = 183_000,
            thumbnailUrl = "https://yt3.googleusercontent.com/art=w544-h544"
        )

    /** 아티스트의 스킵/완청 기록을 실제 DB 카운터로 남깁니다. */
    private suspend fun record(artist: String, plays: Int, skips: Int, completes: Int) {
        var n = 0
        repeat(maxOf(1, plays)) {
            val id = "seed${artist.hashCode().toString().replace("-", "x")}$n"
            n += 1
            repo.rememberTracks(
                listOf(
                    TrackEntity(
                        videoId = id,
                        title = "곡$n",
                        artist = artist,
                        durationMs = 200_000,
                        thumbnailUrl = "https://yt3.googleusercontent.com/art=w544-h544"
                    )
                )
            )
            repeat(plays) { repo.recordPlay(id) }
            repeat(skips) { repo.recordSkip(id) }
            repeat(completes) { repo.recordComplete(id) }
        }
    }

    // ────────────────────────── 라디오 우선 ──────────────────────────

    @Test
    fun radioOrderIsUsedBeforeSearchFallback() = runBlocking {
        radio = listOf(
            yt("UcP8Zajrtuw", "Rockstar", "HYBS"), // 시드 자신 → 제외
            yt("OFFICIAL002", "Run Away", "HYBS"),
            yt("OFFICIAL003", "Moonlight", "WIM"),
            yt("OFFICIAL004", "Daisy", "Delorians")
        )
        val seed = seedTrack()

        val picks = recommender().nextUpFor(seed, excludeIds = emptySet(), count = 2)

        assertEquals("라디오 순서대로: $picks", listOf("OFFICIAL002", "OFFICIAL003"), picks.map { it.track.videoId })
        assertTrue("검색 폴백을 쓰지 않습니다: $searchedQueries", searchedQueries.isEmpty())
        assertEquals(listOf("UcP8Zajrtuw"), radioCalls)
        assertTrue("이유가 붙어야 합니다: ${picks.first().why}", picks.first().why.isNotBlank())
        assertTrue("시드 아티스트가 이유에 보입니다", picks.first().why.contains("HYBS"))
    }

    @Test
    fun excludedIdsAreRespected() = runBlocking {
        radio = listOf(
            yt("UcP8Zajrtuw", "Rockstar", "HYBS"),
            yt("OFFICIAL002", "Run Away", "HYBS"),
            yt("OFFICIAL003", "Moonlight", "WIM")
        )

        val picks = recommender().nextUpFor(seedTrack(), excludeIds = setOf("OFFICIAL002"), count = 3)

        assertEquals(listOf("OFFICIAL003"), picks.map { it.track.videoId })
    }

    @Test
    fun skippedArtistIsDroppedAndCompletedArtistIsPulledForward() = runBlocking {
        // '계속 넘긴' 가수 — 후보에서 빠져야 합니다
        record("넘긴가수", plays = 1, skips = 4, completes = 0)
        // '끝까지 듣는' 가수 — 뒤에 있어도 앞으로 당겨져야 합니다
        record("좋아가수", plays = 1, skips = 0, completes = 3)

        radio = listOf(
            yt("UcP8Zajrtuw", "Rockstar", "HYBS"), // 시드
            yt("OFFICIAL002", "A1", "중간가수1"),
            yt("OFFICIAL003", "A2", "중간가수2"),
            yt("OFFICIAL004", "A3", "중간가수3"),
            yt("OFFICIAL005", "B1", "넘긴가수"),
            yt("OFFICIAL006", "C1", "좋아가수")
        )

        val picks = recommender().nextUpFor(seedTrack(), count = 6)
        val ids = picks.map { it.track.videoId }

        assertFalse("계속 넘긴 가수는 빠집니다: $ids", "OFFICIAL005" in ids)
        assertEquals("완청 가수는 맨 앞으로", "OFFICIAL006", ids.first())
    }

    @Test
    fun emptyRadioFallsBackToStatsSearch() = runBlocking {
        radio = emptyList()
        searchResponder = { query, _ -> listOf(yt("SEARCH00001", "$query 곡", "HYBS")) }

        val picks = recommender().nextUpFor(seedTrack(), count = 3)

        assertEquals(listOf("UcP8Zajrtuw"), radioCalls)
        assertTrue("라디오가 비면 검색 폴백: $searchedQueries", searchedQueries.isNotEmpty())
        assertEquals("SEARCH00001", picks.first().track.videoId)
    }

    // ────────────────────────── AI DJ ──────────────────────────

    @Test
    fun aiPicksFromRadioCandidatesOnly() = runBlocking {
        unlockAi()
        radio = listOf(
            yt("UcP8Zajrtuw", "Rockstar", "HYBS"),
            yt("OFFICIAL002", "Run Away", "HYBS"),
            yt("OFFICIAL003", "Moonlight", "WIM"),
            yt("OFFICIAL004", "Daisy", "Delorians")
        )
        val arr = JSONArray().apply {
            put(JSONObject().apply { put("n", 3); put("why", "잔잔한 인디 R&B") })
            put(JSONObject().apply { put("n", 2); put("why", "HYBS와 같은 결") })
        }
        askReply = GeminiClient.Reply(ok = true, text = arr.toString(), model = "test")

        val picks = recommender().nextUpFor(seedTrack(), count = 3)

        assertEquals(
            "AI 가 고른 번호 순서(시드 제외 후보 기준)",
            listOf("OFFICIAL004", "OFFICIAL003"),
            picks.map { it.track.videoId }
        )
        assertEquals("잔잔한 인디 R&B", picks[0].why)
        val prompt = askedPrompts.first()
        assertTrue("후보 목록을 프롬프트에 넣습니다", prompt.contains("Run Away — HYBS"))
        assertTrue("백지 생성 금지 규칙", prompt.contains("목록에 없는 곡은 절대 만들지 마"))
    }

    @Test
    fun aiFailureKeepsRadioOrderWithoutAi() = runBlocking {
        unlockAi()
        radio = listOf(
            yt("UcP8Zajrtuw", "Rockstar", "HYBS"),
            yt("OFFICIAL002", "Run Away", "HYBS"),
            yt("OFFICIAL003", "Moonlight", "WIM")
        )
        askReply = GeminiClient.Reply(false, null, null, "한도 초과", rateLimited = true)

        val picks = recommender().nextUpFor(seedTrack(), count = 2)

        assertEquals(
            "AI 가 죽어도 라디오 순위는 그대로",
            listOf("OFFICIAL002", "OFFICIAL003"),
            picks.map { it.track.videoId }
        )
    }
}
