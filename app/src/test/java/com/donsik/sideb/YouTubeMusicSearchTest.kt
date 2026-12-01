package com.donsik.sideb

import android.app.Application
import com.donsik.sideb.net.AudioExtractor
import com.donsik.sideb.net.ExtractedAudio
import com.donsik.sideb.net.TrackFilters
import com.donsik.sideb.net.YouTubeClient
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v1.0.3~v1.0.4 — 유튜브 뮤직 전환·합본 제외·일반 유튜브 차단 검증.
 *
 * 네트워크 없이 실제 응답 형태(YouTube Music `musicResponsiveListItemRenderer`,
 * 일반 검색 `videoRenderer`)를 흉내 내 파싱·정제·필터가 함께 동작하는지 봅니다.
 *  · 아티스트 칸에 유튜버 채널이 아니라 가수 이름이 들어가는지
 *  · 1시간짜리 모음·플레이리스트가 곡 목록에서 빠지는지
 *  · 단일 곡은 그대로 통과하는지
 *  · (v1.0.4) 유튜브 뮤직이 비어도 일반 유튜브 동영상으로 넘어가지 않는지
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class YouTubeMusicSearchTest {

    /** 곡 검색을 지원하지 않는 가짜 추출기 — WEB_REMIX 경로를 타게 합니다. */
    private class NoMusicExtractor(
        private val musicSongs: List<YouTubeClient.YtTrack>? = null
    ) : AudioExtractor {
        override fun extract(videoId: String): ExtractedAudio = error("not used")

        override fun search(query: String, limit: Int): List<YouTubeClient.YtTrack> = emptyList()

        override fun searchMusicSongs(query: String, limit: Int): List<YouTubeClient.YtTrack>? = musicSongs
    }

    /** 요청 호스트에 따라 다른 본문을 돌려주는 가짜 HTTP. */
    private fun cannedClient(bodies: Map<String, String>): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val host = chain.request().url.host
                val body = bodies[host] ?: "{}"
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("canned")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

    private fun musicRow(
        videoId: String,
        title: String,
        subtitle: String,
        thumb: String = "https://yt3.googleusercontent.com/art=w120-h120-l90-rj"
    ): String = """
        {"musicResponsiveListItemRenderer":{
          "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[
            {"url":"${thumb.replace("w120-h120", "w60-h60")}","width":60,"height":60},
            {"url":"$thumb","width":120,"height":120}
          ]}}},
          "overlay":{"musicItemThumbnailOverlayRenderer":{"content":{"musicPlayButtonRenderer":{
            "playNavigationEndpoint":{"watchEndpoint":{"videoId":"$videoId"}}}}}},
          "flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"$title"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"$subtitle"}]}}}
          ],
          "playlistItemData":{"videoId":"$videoId"}
        }}
    """.trimIndent()

    private fun musicBody(vararg rows: String): String = """
        {"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":{"content":{
          "sectionListRenderer":{"contents":[
            {"musicShelfRenderer":{"contents":[${rows.joinToString(",")}]}}
          ]}}}}]}}}
    """.trimIndent()

    private fun videoRow(
        videoId: String,
        title: String,
        owner: String,
        length: String
    ): String = """
        {"videoRenderer":{
          "videoId":"$videoId",
          "title":{"runs":[{"text":"$title"}]},
          "ownerText":{"runs":[{"text":"$owner"}]},
          "lengthText":{"simpleText":"$length"},
          "thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/$videoId/hqdefault.jpg"}]}
        }}
    """.trimIndent()

    private fun generalBody(vararg rows: String): String = """
        {"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{"sectionListRenderer":{"contents":[
          {"itemSectionRenderer":{"contents":[${rows.joinToString(",")}]}}
        ]}}}}}
    """.trimIndent()

    // ────────────────────────── YouTube Music ──────────────────────────

    @Test
    fun musicSearchReturnsArtistNamesAndDropsHourLongMix() = runBlocking {
        val body = musicBody(
            musicRow("NnRjwEhFU70", "밤편지", "아이유(IU) • 밤편지 • 4:14"),
            musicRow(
                "1N8hOpMqvYs",
                "Lofi Rain Chill Beats for Sleep, Study & Relax (1 Hour)",
                "Zyra Music • Lofi Rain • 1:35:38"
            ),
            musicRow("vUOXl5bgK7I", "여름밤의 꿈", "아이유(IU) • 꽃갈피 • 3:57")
        )
        val client = YouTubeClient(
            http = cannedClient(mapOf("music.youtube.com" to body)),
            extractor = NoMusicExtractor()
        )

        val tracks = client.search("아이유 밤편지", 15)

        assertEquals("1시간짜리 모음은 빠져야 합니다: $tracks", 2, tracks.size)
        assertEquals("밤편지", tracks[0].title)
        assertEquals("아티스트는 가수 이름이어야 합니다", "아이유(IU)", tracks[0].artist)
        assertEquals(254_000L, tracks[0].durationMs)
        assertTrue("앨범아트는 정사각형 큰 사이즈", tracks[0].thumbnailUrl.contains("=w544-h544"))
        assertFalse(tracks.any { it.title.contains("Chill Beats") })
    }

    @Test
    fun newPipeMusicSongsFillsInWhenRemixIsEmpty() = runBlocking {
        val fromNewPipe = YouTubeClient.YtTrack(
            videoId = "NnRjwEhFU70",
            title = "밤편지",
            artist = "아이유",
            durationMs = 254_000,
            thumbnailUrl = "https://yt3.googleusercontent.com/art=w544-h544"
        )
        val client = YouTubeClient(
            // WEB_REMIX 가 빈 응답이면 2순위(NewPipe music_songs)로 곡이 채워집니다.
            http = cannedClient(emptyMap()),
            extractor = NoMusicExtractor(musicSongs = listOf(fromNewPipe))
        )

        val tracks = client.search("아이유 밤편지", 5)

        assertEquals(1, tracks.size)
        assertEquals("아이유", tracks[0].artist)
    }

    // ────────────────────────── 일반 유튜브 차단 ──────────────────────────

    @Test
    fun generalYouTubeSearchIsNeverUsedAsFallback() = runBlocking {
        val hosts = ArrayList<String>()
        val general = generalBody(
            videoRow("NnRjwEhFU70", "IU - 밤편지 (Official Video)", "1theK (원더케이)", "4:12"),
            videoRow("vUOXl5bgK7I", "잔나비 - 가을밤에 든 생각", "잔나비", "3:07")
        )
        val client = YouTubeClient(
            http = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    hosts.add(chain.request().url.host)
                    val body = if (chain.request().url.host == "music.youtube.com") "{}" else general
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("canned")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build(),
            extractor = NoMusicExtractor(musicSongs = emptyList())
        )

        val tracks = client.search("잔나비", 10)

        assertTrue("유튜브 뮤직이 비면 유튜버 영상을 대신 주면 안 됩니다: $tracks", tracks.isEmpty())
        assertTrue("유튜브 뮤직만 시도해야 합니다: $hosts", hosts.isNotEmpty() && hosts.all { it == "music.youtube.com" })
    }

    @Test
    fun fallsBackToWholeMusicSearchWhenSongFilterIsEmpty() = runBlocking {
        val songsBody = musicBody(musicRow("NnRjwEhFU70", "밤편지", "아이유(IU) • 밤편지 • 4:14"))
        val client = YouTubeClient(
            http = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val buffer = okio.Buffer()
                    chain.request().body?.writeTo(buffer)
                    val requestText = buffer.readUtf8()
                    // '곡' 필터(params) 요청이면 빈 결과, 필터 없는 전체 검색이면 곡 한 줄
                    val body = if (requestText.contains("\"params\"")) """{"contents":{}}""" else songsBody
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("canned")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
                .build(),
            extractor = NoMusicExtractor(musicSongs = emptyList())
        )

        val tracks = client.search("밤편지", 5)

        assertEquals("곡 필터가 비면 유튜브 뮤직 전체 검색으로 한 번 더", 1, tracks.size)
        assertEquals("아이유(IU)", tracks[0].artist)
    }

    // ────────────────────────── 정제 규칙 ──────────────────────────

    @Test
    fun artistTopicSuffixAndVevoAreRemoved() {
        assertEquals("아이유", TrackFilters.cleanArtist("아이유 - Topic"))
        assertEquals("IU", TrackFilters.cleanArtist("IU - 주제"))
        assertEquals("IU", TrackFilters.cleanArtist("IUVEVO"))
        assertEquals("잔나비", TrackFilters.cleanArtist("  잔나비  "))
        assertEquals("", TrackFilters.cleanArtist("Various Artists"))
    }

    @Test
    fun titleTagsAreRemoved() {
        assertEquals("밤편지", TrackFilters.cleanTitle("밤편지 (Official Video)"))
        assertEquals("밤편지", TrackFilters.cleanTitle("[MV] 밤편지"))
        assertEquals("밤편지", TrackFilters.cleanTitle("밤편지 (가사)"))
        assertEquals("밤편지", TrackFilters.cleanTitle("밤편지 Official MV"))
        assertEquals("Dynamite", TrackFilters.cleanTitle("Dynamite (Official Music Video)"))
    }

    @Test
    fun artistIsSplitFromGeneralTitle() {
        assertEquals(
            "IU" to "밤편지",
            TrackFilters.splitArtistFromTitle("IU - 밤편지 (Official Video)")
        )
        // 곡 제목 자체에 하이픈이 있는 경우는 나누지 않습니다.
        assertNull(TrackFilters.splitArtistFromTitle("0X1=LOVESONG (I Know I Love You) feat. 서동현"))
    }

    @Test
    fun longPlaylistsAndMedleysAreRejected() {
        val compilations = listOf(
            "새벽 감성 플레이리스트",
            "최신가요 모음",
            "발라드 메들리",
            "명곡 연속듣기",
            "1시간 노동요",
            "2 Hours of Chill Lofi",
            "Full Album Stream",
            "KPOP 컴필레이션",
            "2024 히트곡 모음",
            "Playlist Mix"
        )
        for (title in compilations) {
            assertTrue(
                "합본인데 통과했습니다: $title",
                !TrackFilters.accept(title, 3 * 60_000L, fromMusic = false)
            )
        }
        // 길이만으로도 걸러집니다.
        assertFalse(TrackFilters.accept("어떤 곡", 30 * 60_000L, fromMusic = true))
        assertFalse(TrackFilters.accept("어떤 곡", 60 * 60_000L, fromMusic = false))
    }

    @Test
    fun singleTrackPasses() {
        assertTrue(TrackFilters.accept("밤편지", 254_000L, fromMusic = true))
        assertTrue(TrackFilters.accept("밤편지", 254_000L, fromMusic = false))
        // 곡 검색은 길이를 모르면 제목으로만 판단합니다.
        assertTrue(TrackFilters.accept("밤편지", 0L, fromMusic = true))
        assertFalse("일반 검색은 길이를 모르면 버립니다", TrackFilters.accept("밤편지", 0L, fromMusic = false))
    }

    @Test
    fun mixWordAloneIsNotACompilation() {
        assertFalse(TrackFilters.isCompilationTitle("Remix"))
        assertFalse(TrackFilters.isCompilationTitle("DJ Mix Session"))
        assertTrue(TrackFilters.isCompilationTitle("1 Hour Mix"))
        assertTrue(TrackFilters.isCompilationTitle("Study Chill Mix"))
    }
}
