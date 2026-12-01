package com.donsik.sideb

import android.app.Application
import com.donsik.sideb.net.AudioExtractor
import com.donsik.sideb.net.ExtractedAudio
import com.donsik.sideb.net.YouTubeClient
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v1.0.4 — 유튜브 뮤직 '연관 라디오'(RDAMVM) 파싱 + 아티스트 프로필 검색 파싱 검증.
 *
 * 실제 응답 구조(2026-12-01 `music.youtube.com/youtubei/v1/next` · `.../search` 를 curl 로 확인:
 * `playlistPanelVideoRenderer`, 아티스트 검색 `musicResponsiveListItemRenderer` + `MUSIC_PAGE_TYPE_ARTIST`)를
 * 그대로 흉내 냅니다. JSON 은 org.json 으로 만들어 형식 오류가 섞이지 않게 했습니다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class YouTubeRadioTest {

    private class NoExtractor : AudioExtractor {
        override fun extract(videoId: String): ExtractedAudio = error("not used")
        override fun search(query: String, limit: Int): List<YouTubeClient.YtTrack> = emptyList()
        override fun searchMusicSongs(query: String, limit: Int): List<YouTubeClient.YtTrack>? = emptyList()
    }

    private val paths = ArrayList<String>()
    private val bodies = ArrayList<String>()

    private fun cannedClient(body: String): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                paths.add(chain.request().url.encodedPath)
                val buffer = okio.Buffer()
                chain.request().body?.writeTo(buffer)
                bodies.add(buffer.readUtf8())
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("canned")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

    // ────────────────────────── 라디오 응답 만들기 ──────────────────────────

    private fun text(value: String) = JSONObject().put("runs", JSONArray().put(JSONObject().put("text", value)))

    private fun panelItem(
        videoId: String,
        title: String,
        shortByline: String? = null,
        longByline: String? = null,
        length: String = "3:30"
    ): JSONObject {
        val thumbs = JSONArray()
            .put(JSONObject().put("url", "https://yt3.googleusercontent.com/art=w60-h60-l90-rj").put("width", 60))
            .put(JSONObject().put("url", "https://yt3.googleusercontent.com/art=w120-h120-l90-rj").put("width", 120))
        return JSONObject().apply {
            put("videoId", videoId)
            put("title", text(title))
            if (shortByline != null) put("shortBylineText", text(shortByline))
            if (longByline != null) {
                val runs = JSONArray()
                    .put(
                        JSONObject().put("text", longByline).put(
                            "navigationEndpoint",
                            JSONObject().put(
                                "browseEndpoint",
                                JSONObject().put("browseId", "UC123").put(
                                    "browseEndpointContextSupportedConfigs",
                                    JSONObject().put(
                                        "browseEndpointContextMusicConfig",
                                        JSONObject().put("pageType", "MUSIC_PAGE_TYPE_ARTIST")
                                    )
                                )
                            )
                        )
                    )
                    .put(JSONObject().put("text", " • "))
                    .put(JSONObject().put("text", "Some Album"))
                put("longBylineText", JSONObject().put("runs", runs))
            }
            put("lengthText", JSONObject().put("simpleText", length))
            put("thumbnail", JSONObject().put("thumbnails", thumbs))
        }
    }

    private fun radioBody(vararg items: JSONObject): String {
        val contents = JSONArray()
        items.forEach { contents.put(JSONObject().put("playlistPanelVideoRenderer", it)) }
        val panel = JSONObject().put("contents", contents)
        val root = JSONObject().put(
            "contents",
            JSONObject().put(
                "singleColumnMusicWatchNextResultsRenderer",
                JSONObject().put(
                    "tabbedRenderer",
                    JSONObject().put(
                        "watchNextTabbedResultsRenderer",
                        JSONObject().put(
                            "tabs",
                            JSONArray().put(
                                JSONObject().put(
                                    "tabRenderer",
                                    JSONObject().put(
                                        "content",
                                        JSONObject().put(
                                            "musicQueueRenderer",
                                            JSONObject().put(
                                                "content",
                                                JSONObject().put("playlistPanelRenderer", panel)
                                            )
                                        )
                                    )
                                )
                            )
                        )
                    )
                )
            )
        )
        return root.toString()
    }

    @Test
    fun radioParsesTracksAndDropsSeedAndLongMix() = runBlocking {
        val body = radioBody(
            panelItem("UcP8Zajrtuw", "Rockstar", shortByline = "HYBS", length = "3:03"), // 시드 자신
            panelItem("IahrSQ5Ra9w", "Run Away", shortByline = "HYBS", length = "3:39"),
            panelItem("VDUBi41X8qI", "I Feel Good", longByline = "Pink Sweat$", length = "2:17"),
            panelItem("abcdefghijk", "Lofi Study Mix 1 Hour", shortByline = "Zyra Music", length = "1:02:00"),
            panelItem("tooShort", "깨진 항목", shortByline = "누구")
        )
        val client = YouTubeClient(http = cannedClient(body), extractor = NoExtractor())

        val tracks = client.upNextRadio("UcP8Zajrtuw", 20)
        assertEquals("시드·12분 초과·깨진 ID 제외: $tracks", 2, tracks.size)
        assertEquals("Run Away", tracks[0].title)
        assertEquals("HYBS", tracks[0].artist)
        assertEquals(219_000L, tracks[0].durationMs)
        assertTrue("정사각형 큰 앨범아트", tracks[0].thumbnailUrl.contains("=w544-h544"))
        assertEquals("shortByline 이 없으면 longByline 첫 항목", "Pink Sweat$", tracks[1].artist)
        assertFalse(tracks.any { it.videoId == "UcP8Zajrtuw" })
        assertTrue("next 엔드포인트로 요청: ${paths.first()}", paths.first().endsWith("/youtubei/v1/next"))
        assertTrue("RDAMVM 라디오 요청", bodies.first().contains("RDAMVMUcP8Zajrtuw"))
    }

    @Test
    fun radioCachesResultPerSeed() = runBlocking {
        val body = radioBody(panelItem("IahrSQ5Ra9w", "Run Away", shortByline = "HYBS"))
        val client = YouTubeClient(http = cannedClient(body), extractor = NoExtractor())

        client.upNextRadio("UcP8Zajrtuw", 10)
        client.upNextRadio("UcP8Zajrtuw", 10)

        assertEquals("같은 시드는 한 번만 요청", 1, paths.size)
    }

    // ────────────────────────── 아티스트 검색 ──────────────────────────

    private fun artistRow(
        browseId: String,
        name: String,
        subtitle: String,
        pageType: String = "MUSIC_PAGE_TYPE_ARTIST"
    ): JSONObject {
        val thumbs = JSONArray()
            .put(JSONObject().put("url", "https://lh3.googleusercontent.com/p=w60-h60-p-l90-rj").put("width", 60))
            .put(JSONObject().put("url", "https://lh3.googleusercontent.com/p=w120-h120-p-l90-rj").put("width", 120))
        val flex = JSONArray()
            .put(JSONObject().put("musicResponsiveListItemFlexColumnRenderer", JSONObject().put("text", text(name))))
            .put(
                JSONObject().put(
                    "musicResponsiveListItemFlexColumnRenderer",
                    JSONObject().put("text", text(subtitle))
                )
            )
        return JSONObject().apply {
            put(
                "thumbnail",
                JSONObject().put("musicThumbnailRenderer", JSONObject().put("thumbnail", JSONObject().put("thumbnails", thumbs)))
            )
            put(
                "navigationEndpoint",
                JSONObject().put(
                    "browseEndpoint",
                    JSONObject().put("browseId", browseId).put(
                        "browseEndpointContextSupportedConfigs",
                        JSONObject().put("browseEndpointContextMusicConfig", JSONObject().put("pageType", pageType))
                    )
                )
            )
            put("flexColumns", flex)
        }
    }

    private fun artistBody(vararg rows: JSONObject): String {
        val contents = JSONArray()
        rows.forEach { contents.put(JSONObject().put("musicResponsiveListItemRenderer", it)) }
        return JSONObject().put(
            "contents",
            JSONObject().put(
                "tabbedSearchResultsRenderer",
                JSONObject().put(
                    "tabs",
                    JSONArray().put(
                        JSONObject().put(
                            "tabRenderer",
                            JSONObject().put(
                                "content",
                                JSONObject().put(
                                    "sectionListRenderer",
                                    JSONObject().put(
                                        "contents",
                                        JSONArray().put(
                                            JSONObject().put(
                                                "musicShelfRenderer",
                                                JSONObject().put("contents", contents)
                                            )
                                        )
                                    )
                                )
                            )
                        )
                    )
                )
            )
        ).toString()
    }

    @Test
    fun artistSearchReturnsProfilesOnly() = runBlocking {
        val body = artistBody(
            artistRow("UCUbg9yP3GhrNoaWxsMsn0Gg", "HYBS", "아티스트 • 월간 시청자 536만명"),
            artistRow("UCUbg9yP3GhrNoaWxsMsn0Gg", "HYBS", "아티스트 • 월간 시청자 536만명"), // 중복
            artistRow("MPREb_AUE7m96XcKy", "Making Steak", "앨범", pageType = "MUSIC_PAGE_TYPE_ALBUM"),
            artistRow("UCvo_DEy2mKzCldNSCFhhYVQ", "hybs", "아티스트 • 구독자 2.46천명")
        )
        val client = YouTubeClient(http = cannedClient(body), extractor = NoExtractor())

        val artists = client.searchArtists("HYBS", 8)

        assertEquals("아티스트 페이지만, 중복 제외: $artists", 2, artists.size)
        assertEquals("HYBS", artists[0].name)
        assertEquals("UCUbg9yP3GhrNoaWxsMsn0Gg", artists[0].browseId)
        assertEquals("라벨은 '아티스트'를 걷어 내고", "월간 시청자 536만명", artists[0].subtitle)
        assertTrue("프로필 사진", artists[0].thumbnailUrl.contains("googleusercontent"))
        assertEquals("hybs", artists[1].name)
        assertEquals("구독자 2.46천명", artists[1].subtitle)
        assertTrue("아티스트 필터 파라미터로 요청", bodies.first().contains("EgWKAQIgAWoKEAMQBBAJEAoQBQ"))
    }
}
