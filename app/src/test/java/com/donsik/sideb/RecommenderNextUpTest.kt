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
import com.donsik.sideb.rec.RecMode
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
 * v1.0.2 — 취향 온보딩(좋아하는 가수)과 이어 재생(nextUpFor) 검증.
 *
 * 실제 유튜브·Gemini 대신 가짜 검색·가짜 AI 응답을 끼워 네트워크 없이 로직만 확인합니다.
 *  · 취향 가수가 재생 기록 0건에서도 추천 시드가 되는지
 *  · AI 프롬프트에 취향 가수가 항상 들어가는지
 *  · nextUpFor 가 개수·중복·제외를 지키고, AI 실패 시 통계로 넘어가는지
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecommenderNextUpTest {

    private lateinit var db: SideBDatabase
    private lateinit var repo: MusicRepository
    private lateinit var settings: SettingsStore
    private lateinit var context: Context

    private val searchedQueries = ArrayList<String>()
    private val askedPrompts = ArrayList<String>()
    private var searchResponder: (String, Int) -> List<YouTubeClient.YtTrack> = { _, _ -> emptyList() }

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
        settings.setArtistOnboardingDone(false)
        searchedQueries.clear()
        askedPrompts.clear()
        searchResponder = { _, _ -> emptyList() }
    }

    @After
    fun tearDown() {
        db.close()
    }

    // ────────────────────────── 도우미 ──────────────────────────

    private fun yt(id: String, title: String, artist: String) = YouTubeClient.YtTrack(
        videoId = id,
        title = title,
        artist = artist,
        durationMs = 200_000,
        thumbnailUrl = ""
    )

    /** 쿼리마다 서로 다른 곡 3개를 돌려주는 기본 검색. */
    private fun respondWithGenerated(prefix: String = "gen") {
        searchResponder = { query, limit ->
            (0 until minOf(limit, 3)).map { i ->
                yt("$prefix${query.hashCode().toString().replace("-", "x")}$i", "$query $i", query.substringBefore(" "))
            }
        }
    }

    private fun aiReply(items: List<Triple<String, String, String>>): GeminiClient.Reply {
        val arr = JSONArray()
        items.forEach { (query, title, artist) ->
            arr.put(JSONObject().apply {
                put("query", query)
                put("title", title)
                put("artist", artist)
                put("why", "이어 듣기 좋아요")
            })
        }
        return GeminiClient.Reply(ok = true, text = arr.toString(), model = "test-model")
    }

    private fun recommender(
        ask: (suspend (String, Int) -> GeminiClient.Reply)? = null
    ): Recommender = Recommender(
        youtube = YouTubeClient(extractor = NoAudioExtractor),
        gemini = GeminiClient(settings),
        repo = repo,
        settings = settings,
        apple = AppleMusicFeed(),
        searchFn = { query, limit ->
            searchedQueries.add(query)
            searchResponder(query, limit)
        },
        // v1.0.4 라디오(RDAMVM)는 이 테스트에서는 비워 두고 검색 폴백 경로를 검증합니다.
        radioFn = { _, _ -> emptyList() },
        askFn = { prompt, _ ->
            askedPrompts.add(prompt)
            ask?.invoke(prompt, 0) ?: GeminiClient.Reply(false, null, null, "테스트 기본 응답 없음")
        }
    )

    private fun unlockAi() {
        settings.setGeminiKey("AQ.test_key_for_unit_tests")
        settings.setAiDjEnabled(true)
        settings.setArtistOnboardingDone(true)
    }

    // ────────────────────────── 취향 가수 시드 ──────────────────────────

    @Test
    fun favorite_artists_become_seed_even_without_any_history() = runBlocking {
        settings.setFavoriteArtists(listOf("아이유", "데이식스"))
        respondWithGenerated()
        val rec = recommender()

        val picks = rec.dailyMix(4)

        assertTrue("재생 기록이 없어도 취향 가수로 추천이 나와야 합니다", picks.isNotEmpty())
        assertEquals("아이유 대표곡", searchedQueries.first())
        assertTrue(searchedQueries.any { it.startsWith("데이식스") })
    }

    @Test
    fun top_artists_put_favorites_first_when_history_is_thin() {
        val rec = recommender()
        val thin = listOf(
            TrackEntity("a1", "밤편지", "아이유"),
            TrackEntity("a2", "한 페이지가 될 수 있게", "데이식스")
        )
        val rich = (1..8).map { TrackEntity("r$it", "곡$it", "아이유") }

        assertEquals(
            listOf("뉴진스", "잔나비", "아이유", "데이식스"),
            rec.artistsForSeeds(thin, listOf("뉴진스", "잔나비"), 4)
        )
        // 기록이 충분하면 기록 순서가 먼저, 취향 가수는 그 뒤에 채워집니다.
        assertEquals(
            listOf("아이유", "뉴진스"),
            rec.artistsForSeeds(rich, listOf("뉴진스"), 2)
        )
    }

    @Test
    fun ai_prompt_always_carries_favorite_artists() = runBlocking {
        unlockAi()
        settings.setFavoriteArtists(listOf("아이유", "데이식스"))
        searchResponder = { query, _ -> listOf(yt("ai${query.hashCode()}", query, "테스트")) }
        val rec = recommender { _, _ ->
            aiReply(listOf(Triple("아이유 밤편지", "밤편지", "아이유")))
        }

        rec.dailyMix(2)

        assertTrue(askedPrompts.isNotEmpty())
        assertTrue(
            "AI 프롬프트에 취향 가수가 늘 들어가야 합니다: ${askedPrompts.first()}",
            askedPrompts.first().contains("사용자가 좋아하는 가수: 아이유, 데이식스")
        )
        assertEquals(RecMode.AI, rec.mode.value)
    }

    // ────────────────────────── 이어 재생(nextUpFor) ──────────────────────────

    @Test
    fun next_up_for_fills_eight_unique_tracks_and_excludes_seed() = runBlocking {
        settings.setFavoriteArtists(listOf("아이유"))
        val seed = TrackEntity("seed0000001", "밤편지", "아이유")
        searchResponder = { query, limit ->
            (0 until limit).map { i ->
                // 시드 곡 자체도 결과에 섞어 제외가 되는지 확인합니다.
                if (i == 0) yt("seed0000001", "밤편지", "아이유")
                else yt("q${query.hashCode().toString().replace("-", "x")}$i", "$query $i", "아이유")
            }
        }
        val rec = recommender()

        val picks = rec.nextUpFor(seed, excludeIds = setOf(seed.videoId), count = 8)

        assertEquals(8, picks.size)
        assertEquals("중복 없이 채워야 합니다", picks.size, picks.map { it.track.videoId }.toSet().size)
        assertFalse("시드 곡은 다시 넣지 않습니다", picks.any { it.track.videoId == seed.videoId })
        assertTrue(searchedQueries.first().contains("아이유"))
    }

    @Test
    fun next_up_for_respects_exclude_ids_and_count() = runBlocking {
        val seed = TrackEntity("seed0000001", "한 페이지가 될 수 있게", "데이식스")
        searchResponder = { query, limit ->
            (0 until limit).map { i -> yt("q${query.hashCode().toString().replace("-", "x")}$i", "$query $i", "데이식스") }
        }
        val rec = recommender()
        val already = setOf("q${"데이식스 대표곡".hashCode().toString().replace("-", "x")}0")

        val picks = rec.nextUpFor(seed, excludeIds = already + seed.videoId, count = 3)

        assertTrue(picks.size <= 3)
        assertTrue(picks.none { it.track.videoId in already })
        assertTrue(picks.none { it.track.videoId == seed.videoId })
    }

    @Test
    fun next_up_for_asks_ai_about_the_current_track_when_key_is_alive() = runBlocking {
        unlockAi()
        settings.setFavoriteArtists(listOf("잔나비"))
        val seed = TrackEntity("seed0000001", "밤편지", "아이유")
        searchResponder = { query, _ -> listOf(yt("ai${query.hashCode().toString().replace("-", "x")}", query, "추천")) }
        val rec = recommender { _, _ ->
            aiReply(
                listOf(
                    Triple("잔나비 주저하는 연인들", "주저하는 연인들", "잔나비"),
                    Triple("아이유 무릎", "무릎", "아이유")
                )
            )
        }

        val picks = rec.nextUpFor(seed, excludeIds = setOf(seed.videoId), count = 5)

        assertTrue("AI 가 고른 곡으로 시작해야 합니다", picks.size >= 2)
        assertEquals("이어 듣기 좋아요", picks.first().why)
        assertTrue(askedPrompts.first().contains("지금 곡: 밤편지 — 아이유"))
        assertTrue(askedPrompts.first().contains("사용자가 좋아하는 가수: 잔나비"))
    }

    @Test
    fun next_up_for_falls_back_to_stats_when_ai_is_rate_limited() = runBlocking {
        unlockAi()
        settings.setFavoriteArtists(listOf("아이유"))
        val seed = TrackEntity("seed0000001", "밤편지", "아이유")
        respondWithGenerated("stats")
        val rec = recommender { _, _ ->
            GeminiClient.Reply(false, null, null, "무료 한도 초과", rateLimited = true)
        }

        val picks = rec.nextUpFor(seed, excludeIds = setOf(seed.videoId), count = 5)

        assertTrue("AI 가 막혀도 통계 폴백으로 다음 곡이 나와야 합니다", picks.isNotEmpty())
        assertEquals(RecMode.STATS, rec.mode.value)
        assertTrue(searchedQueries.any { it == "아이유 대표곡" })
    }

    @Test
    fun next_up_for_with_no_seed_uses_favorite_artists() = runBlocking {
        settings.setFavoriteArtists(listOf("백예린"))
        respondWithGenerated("fav")
        val rec = recommender()

        val picks = rec.nextUpFor(null, count = 2)

        assertTrue(picks.isNotEmpty())
        assertEquals("백예린 인기곡", searchedQueries.first())
    }

    // ────────────────────────── 설정 저장 ──────────────────────────

    @Test
    fun favorite_artists_are_normalized_and_persisted() {
        settings.setFavoriteArtists(listOf(" 아이유 ", "아이유", "", "데이식스", "  ", "아이유"))

        assertEquals(listOf("아이유", "데이식스"), settings.favoriteArtists.value)
        assertEquals(listOf("아이유", "데이식스"), SettingsStore(context).favoriteArtists.value)

        settings.setArtistOnboardingDone(true)
        assertTrue(SettingsStore(context).artistOnboardingDone.value)
        assertFalse(SettingsStore(context).needsArtistOnboarding())
    }

    @Test
    fun onboarding_is_needed_only_until_it_is_done_or_a_taste_exists() {
        assertTrue(settings.needsArtistOnboarding())

        settings.setFavoriteArtists(listOf("윤하"))
        assertFalse("취향을 고르면 온보딩을 다시 묻지 않습니다", settings.needsArtistOnboarding())
    }

    @Test
    fun favorite_artists_are_capped_for_prompt_size() {
        val many = (1..30).map { "가수$it" }
        settings.setFavoriteArtists(many)

        assertEquals(SettingsStore.MAX_FAVORITE_ARTISTS, settings.favoriteArtists.value.size)
        assertEquals("가수1", settings.favoriteArtists.value.first())
    }
}
