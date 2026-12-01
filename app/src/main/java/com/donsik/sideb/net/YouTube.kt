package com.donsik.sideb.net

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * 유튜브 검색 + 오디오 스트림 추출.
 *
 * 재생은 웹 플레이어를 띄우지 않고, 오디오 스트림 주소만 받아
 * Media3 ExoPlayer 로 재생합니다(광고·영상 UI 없음).
 *
 * 스트림 주소 추출 순서:
 *  1) NewPipeExtractor — 서명(signatureCipher)·n-param 해독과 클라이언트 폴백 내장 (1순위)
 *  2) InnerTube 직접 호출 — ANDROID_VR → IOS → ANDROID
 * 모두 실패하면 실패 사유를 모아 [StreamException] 으로 던져 화면에 그대로 보여 줍니다.
 */
class YouTubeClient(
    private val http: OkHttpClient = defaultClient(),
    extractor: AudioExtractor? = null
) {

    /** 1순위 추출기 — 기본값은 NewPipeExtractor(서명·n-param 해독 내장). 테스트에서는 가짜 구현을 넣습니다. */
    private val extractor: AudioExtractor = extractor ?: NewPipeBridge(http)

    data class YtTrack(
        val videoId: String,
        val title: String,
        val artist: String,
        val durationMs: Long,
        val thumbnailUrl: String
    )

    /** 유튜브 뮤직 아티스트(가수) 한 명 — 취향 온보딩의 프로필 카드용. */
    data class YtArtist(
        val browseId: String,
        val name: String,
        val thumbnailUrl: String,
        /** "아티스트" / "월간 시청자 536만명" 같은 짧은 라벨 */
        val subtitle: String = ""
    )

    data class ResolvedStream(
        val videoId: String,
        val url: String,
        val expiresAt: Long,
        val mimeType: String,
        val client: String
    )

    class StreamException(
        message: String,
        val details: List<String> = emptyList()
    ) : Exception(message) {
        val detailText: String get() = details.joinToString(" · ")
    }

    private val resolved = ConcurrentHashMap<String, ResolvedStream>()
    private val radioCache = ConcurrentHashMap<String, Pair<Long, List<YtTrack>>>()
    private val visitorMutex = Mutex()

    @Volatile
    private var visitorData: String = ""

    /** YouTube Music 곡 검색이 연속으로 실패할 때 잠시 건너뛰기 위한 시각. */
    @Volatile
    private var musicSongsCooldownUntil: Long = 0L

    // ────────────────────────── 검색 ──────────────────────────

    /**
     * 검색 (v1.0.4 — 100% 유튜브 뮤직).
     *
     * 1순위  YouTube Music InnerTube(WEB_REMIX) — 곡(songs) 필터. 한국어 곡명·가수명
     * 2순위  YouTube Music '곡(songs)' — NewPipeExtractor (한국어 제목이 영어로 오는 경우가 있어 2순위)
     * 3순위  YouTube Music InnerTube — 필터 없이(곡·영상이 섞인) 검색. 그래도 유튜브 뮤직 안에서만 고릅니다.
     *
     * 일반 유튜브(www.youtube.com) 동영상 검색은 v1.0.4 에서 **완전히 제거**했습니다.
     * 유튜버 채널 영상은 검색·추천·큐 어디에도 들어오지 않습니다.
     * 유튜브 뮤직이 모두 비면 빈 목록을 돌려주고, 화면은 '결과 없음'을 안내합니다.
     */
    suspend fun search(query: String, limit: Int = 15): List<YtTrack> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        // 1순위 — YouTube Music InnerTube '곡' 필터. hl=ko 로 곡명·가수명이 한국어 그대로 옵니다.
        searchMusicRemix(trimmed, limit, MUSIC_SONGS_PARAMS)
            .takeIf { it.isNotEmpty() }
            ?.let { return@withContext it }

        // 2순위 — NewPipe 의 music_songs 검색(같은 '곡' 필터, 파싱은 라이브러리가 담당)
        searchMusicSongs(trimmed, limit)
            .takeIf { it.isNotEmpty() }
            ?.let { return@withContext it }

        // 3순위 — 유튜브 뮤직 전체 검색(곡 필터 없음). 유튜브 뮤직 밖으로는 절대 나가지 않습니다.
        searchMusicRemix(trimmed, limit, params = null)
    }

    // ────────────────────────── 아티스트(가수) 검색 ──────────────────────────

    /**
     * v1.0.4 — 유튜브 뮤직 **아티스트(가수)** 검색.
     *
     * 취향 온보딩에서 '직접 입력'할 때 곡이 아니라 실제 가수 프로필(사진 + 공식 이름)을 보고 고르게 합니다.
     * 유튜브 뮤직 검색의 '아티스트' 필터(`MUSIC_ARTISTS_PARAMS`)를 써서,
     * 결과가 유튜버·커버 채널이 아닌 정식 아티스트 페이지만 나옵니다.
     */
    suspend fun searchArtists(query: String, limit: Int = 8): List<YtArtist> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val body = JSONObject().apply {
            put("context", JSONObject().put("client", JSONObject().apply {
                put("clientName", "WEB_REMIX")
                put("clientVersion", WEB_REMIX_VERSION)
                put("hl", "ko")
                put("gl", "KR")
            }))
            put("query", trimmed)
            put("params", MUSIC_ARTISTS_PARAMS)
        }

        val request = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/search?prettyPrint=false")
            .header("Content-Type", "application/json")
            .header("User-Agent", WEB_UA)
            .header("X-YouTube-Client-Name", WEB_REMIX_CLIENT_ID)
            .header("X-YouTube-Client-Version", WEB_REMIX_VERSION)
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .post(body.toString().toRequestBody(JSON))
            .build()

        runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "artist search HTTP ${response.code} for $trimmed")
                    return@use emptyList()
                }
                val text = response.body?.string().orEmpty().trim()
                if (!text.startsWith("{")) return@use emptyList()
                parseArtists(JSONObject(text), limit)
            }
        }.getOrElse {
            Log.w(TAG, "artist search failed for $trimmed: ${it.message}")
            emptyList()
        }
    }

    /** 아티스트 검색 응답 → 가수 목록(같은 이름의 다른 채널은 browseId 로 구분합니다). */
    internal fun parseArtists(root: JSONObject, limit: Int): List<YtArtist> {
        val rows = ArrayList<JSONObject>()
        collectMusicRenderers(root, rows)
        val out = ArrayList<YtArtist>()
        val seen = HashSet<String>()
        for (r in rows) {
            val artist = parseArtistRow(r) ?: continue
            if (!seen.add(artist.browseId)) continue
            out.add(artist)
            if (out.size >= limit) break
        }
        return out
    }

    private fun collectMusicRenderers(node: Any?, out: MutableList<JSONObject>) {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("musicResponsiveListItemRenderer")?.let { out.add(it) }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val child = node.opt(keys.next())
                    if (child is JSONObject || child is JSONArray) collectMusicRenderers(child, out)
                }
            }
            is JSONArray -> for (i in 0 until node.length()) collectMusicRenderers(node.opt(i), out)
        }
    }

    /**
     * 아티스트 한 줄 → [YtArtist].
     *  · 이름: flexColumns[0]
     *  · 라벨: flexColumns[1] ("아티스트 • 월간 시청자 536만명")
     *  · 프로필 사진: thumbnail.musicThumbnailRenderer (원형)
     *  · 주소: navigationEndpoint.browseEndpoint.browseId + pageType(MUSIC_PAGE_TYPE_ARTIST)
     */
    private fun parseArtistRow(r: JSONObject): YtArtist? {
        val browse = r.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")
        val pageType = browse
            ?.optJSONObject("browseEndpointContextSupportedConfigs")
            ?.optJSONObject("browseEndpointContextMusicConfig")
            ?.optString("pageType")
            .orEmpty()
        // 아티스트 페이지만 받습니다(곡·앨범·재생목록 행 제외)
        if (pageType != "MUSIC_PAGE_TYPE_ARTIST") return null
        val browseId = browse?.optString("browseId").orEmpty()
        if (browseId.isBlank()) return null

        val flex = r.optJSONArray("flexColumns") ?: return null
        val name = flex.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
            ?.let { runsText(it) }
            .orEmpty()
            .trim()
        if (name.isBlank()) return null

        val rawSubtitle = if (flex.length() > 1) {
            flex.optJSONObject(1)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")
                ?.let { runsText(it) }
                .orEmpty()
        } else ""

        val thumb = r.optJSONObject("thumbnail")
            ?.optJSONObject("musicThumbnailRenderer")
            ?.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")
            ?.let { arr -> if (arr.length() > 0) arr.optJSONObject(arr.length() - 1)?.optString("url") else null }
            .orEmpty()

        return YtArtist(
            browseId = browseId,
            name = name,
            thumbnailUrl = upscaleMusicThumb(thumb),
            subtitle = artistSubtitle(rawSubtitle)
        )
    }

    /** "아티스트 • 월간 시청자 536만명" → "월간 시청자 536만명" */
    private fun artistSubtitle(raw: String): String {
        val parts = raw.split('•').map { it.trim() }.filter { it.isNotEmpty() }
        val rest = parts.filterNot { it.equals("아티스트", true) || it.equals("artist", true) }
        return rest.joinToString(" · ").ifBlank { "아티스트" }
    }

    // ── YouTube Music 'Up Next'(RDAMVM) 연관 라디오 ─────────────

    /**
     * v1.0.4 — 유튜브 뮤직이 직접 고른 '연관 라디오' 트랙.
     *
     * `music.youtube.com/youtubei/v1/next` 에 `videoId` 와 `playlistId = "RDAMVM" + videoId` 를 보내면
     * 유튜브 뮤직이 그 곡과 결이 맞는 다음 곡 목록(`playlistPanelVideoRenderer`)을 돌려줍니다.
     * 검색어 추측보다 결이 훨씬 고르기 때문에(인디·시티팝·칠 R&B 등) 이 목록을 라디오 1순위로 씁니다.
     *
     * · 12분 초과·합본은 [TrackFilters] 로 걸러 내고, 시드 곡 자신은 뺍니다.
     */
    suspend fun upNextRadio(seedVideoId: String, limit: Int = 30): List<YtTrack> = withContext(Dispatchers.IO) {
        if (seedVideoId.length != 11) return@withContext emptyList()

        val cached = radioCache[seedVideoId]
        if (cached != null && System.currentTimeMillis() - cached.first < RADIO_CACHE_MS) {
            return@withContext cached.second.take(limit)
        }

        val body = JSONObject().apply {
            put("context", JSONObject().put("client", JSONObject().apply {
                put("clientName", "WEB_REMIX")
                put("clientVersion", WEB_REMIX_VERSION)
                put("hl", "ko")
                put("gl", "KR")
            }))
            put("videoId", seedVideoId)
            // RDAMVM = 그 곡에서 시작하는 유튜브 뮤직 자동 라디오
            put("playlistId", RADIO_PLAYLIST_PREFIX + seedVideoId)
            put("enablePersistentPlaylistPanel", true)
        }

        val request = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/next?prettyPrint=false")
            .header("Content-Type", "application/json")
            .header("User-Agent", WEB_UA)
            .header("X-YouTube-Client-Name", WEB_REMIX_CLIENT_ID)
            .header("X-YouTube-Client-Version", WEB_REMIX_VERSION)
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .post(body.toString().toRequestBody(JSON))
            .build()

        val found = runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "radio HTTP ${response.code} for $seedVideoId")
                    return@use emptyList()
                }
                val text = response.body?.string().orEmpty().trim()
                if (!text.startsWith("{")) return@use emptyList()
                parseRadio(JSONObject(text), seedVideoId, limit)
            }
        }.getOrElse {
            Log.w(TAG, "radio failed for $seedVideoId: ${it.message}")
            emptyList()
        }

        if (found.isNotEmpty()) {
            radioCache[seedVideoId] = System.currentTimeMillis() to found
        }
        found
    }

    /** `playlistPanelVideoRenderer` 목록 → 곡. 응답 구조가 바뀌어도 같은 방식으로 견디게 합니다. */
    internal fun parseRadio(root: JSONObject, seedVideoId: String, limit: Int): List<YtTrack> {
        val rows = ArrayList<RawTrack>()
        collectRadioRows(root, rows)
        return rows.asSequence()
            .filter { it.videoId != seedVideoId }
            .mapNotNull { normalize(it) }
            .distinctBy { it.videoId }
            .take(limit)
            .toList()
    }

    private fun collectRadioRows(node: Any?, out: MutableList<RawTrack>) {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("playlistPanelVideoRenderer")?.let { renderer ->
                    parseRadioRow(renderer)?.let { out.add(it) }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val child = node.opt(keys.next())
                    if (child is JSONObject || child is JSONArray) collectRadioRows(child, out)
                }
            }
            is JSONArray -> for (i in 0 until node.length()) collectRadioRows(node.opt(i), out)
        }
    }

    /**
     * 라디오 한 줄 → 곡.
     * 제목은 `title`, 가수는 `shortBylineText`(없으면 `longBylineText` 의 첫 항목),
     * 길이는 `lengthText`, 앨범아트는 `thumbnail.thumbnails` 마지막 칸입니다.
     */
    private fun parseRadioRow(r: JSONObject): RawTrack? {
        val videoId = r.optString("videoId")
        if (videoId.length != 11) return null

        val title = runsText(r.optJSONObject("title") ?: return null)
        if (title.isBlank()) return null

        var artist = runsText(r.optJSONObject("shortBylineText")).trim()
        if (artist.isBlank()) {
            val long = r.optJSONObject("longBylineText")?.optJSONArray("runs")
            if (long != null) {
                for (i in 0 until long.length()) {
                    val run = long.optJSONObject(i)
                    val text = run?.optString("text").orEmpty().trim()
                    if (text.isBlank() || text.contains("•")) continue
                    // 가수 링크(아티스트 페이지)가 붙은 첫 항목이 가수 이름입니다.
                    if (run.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint") != null) {
                        artist = text
                        break
                    }
                }
            }
        }

        val durationMs = parseClock(runsText(r.optJSONObject("lengthText")))

        val thumb = r.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")
            ?.let { arr -> if (arr.length() > 0) arr.optJSONObject(arr.length() - 1)?.optString("url") else null }
            .orEmpty()

        return RawTrack(
            videoId = videoId,
            title = title,
            artist = artist,
            durationMs = durationMs,
            thumbnailUrl = upscaleMusicThumb(thumb)
        )
    }

    // ── 2순위: YouTube Music '곡' 검색 (NewPipe) ─────────────────

    private fun searchMusicSongs(query: String, limit: Int): List<YtTrack> {
        if (System.currentTimeMillis() < musicSongsCooldownUntil) return emptyList()
        val found = runCatching { extractor.searchMusicSongs(query, limit) }.getOrElse {
            // 한 번 막히면 5분 동안은 건너뛰고 3순위(유튜브 뮤직 전체 검색)로 넘어갑니다.
            Log.w(TAG, "music songs search failed: ${it.message}")
            musicSongsCooldownUntil = System.currentTimeMillis() + MUSIC_COOLDOWN_MS
            null
        } ?: return emptyList()

        return found.asSequence()
            .mapNotNull { normalize(rawOf(it)) }
            .distinctBy { it.videoId }
            .take(limit)
            .toList()
    }

    // ── 1·3순위: YouTube Music InnerTube(WEB_REMIX) 직접 검색 ────────

    /**
     * @param params [MUSIC_SONGS_PARAMS] 면 '곡' 필터, null 이면 유튜브 뮤직 전체 검색입니다.
     */
    private fun searchMusicRemix(query: String, limit: Int, params: String?): List<YtTrack> {
        val body = JSONObject().apply {
            put("context", JSONObject().put("client", JSONObject().apply {
                put("clientName", "WEB_REMIX")
                put("clientVersion", WEB_REMIX_VERSION)
                put("hl", "ko")
                put("gl", "KR")
            }))
            put("query", query)
            // YouTube Music '곡' 필터 (null 이면 필터 없이 = 유튜브 뮤직 전체 검색)
            if (params != null) put("params", params)
        }

        val request = Request.Builder()
            .url("https://music.youtube.com/youtubei/v1/search?prettyPrint=false")
            .header("Content-Type", "application/json")
            .header("User-Agent", WEB_UA)
            .header("X-YouTube-Client-Name", WEB_REMIX_CLIENT_ID)
            .header("X-YouTube-Client-Version", WEB_REMIX_VERSION)
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .post(body.toString().toRequestBody(JSON))
            .build()

        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "music search HTTP ${response.code} for $query")
                    return@use emptyList()
                }
                val text = response.body?.string().orEmpty().trim()
                if (!text.startsWith("{")) return@use emptyList()
                parseMusicSearch(JSONObject(text), limit)
            }
        }.getOrElse {
            Log.w(TAG, "music search failed for $query: ${it.message}")
            emptyList()
        }
    }

    private fun parseMusicSearch(root: JSONObject, limit: Int): List<YtTrack> {
        val rows = ArrayList<RawTrack>()
        collectMusicRows(root, rows)
        return rows.asSequence()
            .mapNotNull { normalize(it) }
            .distinctBy { it.videoId }
            .take(limit)
            .toList()
    }

    private fun collectMusicRows(node: Any?, out: MutableList<RawTrack>) {
        when (node) {
            is JSONObject -> {
                node.optJSONObject("musicResponsiveListItemRenderer")?.let { renderer ->
                    parseMusicRow(renderer)?.let { out.add(it) }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val child = node.opt(keys.next())
                    if (child is JSONObject || child is JSONArray) collectMusicRows(child, out)
                }
            }
            is JSONArray -> for (i in 0 until node.length()) collectMusicRows(node.opt(i), out)
        }
    }

    /**
     * YouTube Music 검색 한 줄 → 곡.
     *
     * 곡 제목은 flexColumns[0], "가수 • 앨범 • 3:34" 는 flexColumns[1] 에 들어옵니다.
     * 영상 ID 는 playlistItemData 또는 썸네일의 재생 버튼(watchEndpoint)에 있습니다.
     */
    private fun parseMusicRow(r: JSONObject): RawTrack? {
        val flex = r.optJSONArray("flexColumns") ?: return null
        val title = flex.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")
            ?.let { runsText(it) }
            .orEmpty()
        if (title.isBlank()) return null

        val subtitle = if (flex.length() > 1) {
            flex.optJSONObject(1)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")
                ?.let { runsText(it) }
                .orEmpty()
        } else ""

        val videoId = r.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
            .ifBlank { findWatchVideoId(r) }
        if (videoId.length != 11) return null

        val parts = subtitle.split('•', '·', '|').map { it.trim() }.filter { it.isNotEmpty() }
        val durationMs = parts.lastOrNull()?.let { parseClock(it) } ?: 0L
        val artist = parts.firstOrNull().orEmpty()

        val thumb = r.optJSONObject("thumbnail")
            ?.optJSONObject("musicThumbnailRenderer")
            ?.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")
            ?.let { arr -> if (arr.length() > 0) arr.optJSONObject(arr.length() - 1)?.optString("url") else null }
            .orEmpty()

        return RawTrack(
            videoId = videoId,
            title = title,
            artist = artist,
            durationMs = durationMs,
            thumbnailUrl = upscaleMusicThumb(thumb)
        )
    }

    private fun findWatchVideoId(node: Any?): String {
        when (node) {
            is JSONObject -> {
                val direct = node.optJSONObject("watchEndpoint")?.optString("videoId").orEmpty()
                if (direct.length == 11) return direct
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findWatchVideoId(node.opt(keys.next()))
                    if (found.length == 11) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findWatchVideoId(node.opt(i))
                    if (found.length == 11) return found
                }
            }
        }
        return ""
    }

    /** 뮤직 앨범아트(정사각형)를 큰 사이즈로. `=w120-h120-l90-rj` → `=w544-h544-l90-rj` */
    private fun upscaleMusicThumb(url: String): String {
        if (url.isBlank()) return url
        return url.replace(Regex("=w\\d+-h\\d+"), "=w544-h544")
    }

    // ── 공통: 다듬기 ───────────────────────────────────────────

    /**
     * 검색 소스의 생짜 값을 앱이 쓰는 [YtTrack] 으로 다듬습니다.
     *
     * v1.0.4 부터 검색 결과는 모두 유튜브 뮤직(단일 '곡')이므로,
     * 곡명·가수명은 채널식 이름을 걷어 내기만 하고 제목에서 가수를 나누지 않습니다.
     */
    private fun normalize(raw: RawTrack): YtTrack? {
        if (raw.videoId.length != 11) return null

        val title = TrackFilters.cleanTitle(raw.title)
        val artist = TrackFilters.cleanArtist(raw.artist)
        if (title.isBlank()) return null
        if (!TrackFilters.accept(title, raw.durationMs, fromMusic = true)) return null

        return YtTrack(
            videoId = raw.videoId,
            title = title,
            artist = artist.ifBlank { "YouTube" },
            durationMs = raw.durationMs,
            thumbnailUrl = raw.thumbnailUrl.ifBlank { "https://i.ytimg.com/vi/${raw.videoId}/hqdefault.jpg" }
        )
    }

    private fun rawOf(track: YtTrack) = RawTrack(
        videoId = track.videoId,
        title = track.title,
        artist = track.artist,
        durationMs = track.durationMs,
        thumbnailUrl = track.thumbnailUrl
    )

    private fun runsText(obj: JSONObject?): String {
        if (obj == null) return ""
        obj.optJSONArray("runs")?.let { runs ->
            val sb = StringBuilder()
            for (i in 0 until runs.length()) sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
            if (sb.isNotBlank()) return sb.toString()
        }
        return obj.optString("simpleText", "")
    }

    /** "3:34", "1:02:05" → ms */
    private fun parseClock(text: String): Long {
        val t = text.trim()
        if (t.isEmpty() || !t.contains(":")) return 0L
        val parts = t.split(":")
        if (parts.any { p -> p.trim().isEmpty() || p.trim().any { !it.isDigit() } }) return 0L
        return runCatching {
            var ms = 0L
            for (p in parts) ms = ms * 60 + p.trim().toLong()
            ms * 1000
        }.getOrDefault(0L)
    }

    private data class RawTrack(
        val videoId: String,
        val title: String,
        val artist: String,
        val durationMs: Long,
        val thumbnailUrl: String
    )

    // ────────────────────────── 오디오 스트림 추출 ──────────────────────────

    suspend fun resolveAudio(videoId: String, forceRefresh: Boolean = false): ResolvedStream =
        withContext(Dispatchers.IO) {
            val cached = resolved[videoId]
            if (!forceRefresh && cached != null && cached.expiresAt > System.currentTimeMillis() + 60_000) {
                return@withContext cached
            }

            val failures = ArrayList<String>()

            // ── 1순위: NewPipeExtractor ─────────────────────────────
            runCatching { extractor.extract(videoId) }.fold(
                onSuccess = { audio ->
                    val stream = ResolvedStream(
                        videoId = videoId,
                        url = audio.url,
                        expiresAt = System.currentTimeMillis() + 20 * 60_000,
                        mimeType = audio.mimeType,
                        client = audio.source
                    )
                    resolved[videoId] = stream
                    Log.i(TAG, "$videoId → ${audio.source} itag=${audio.itag} ${audio.bitrate}kbps")
                    return@withContext stream
                },
                onFailure = {
                    NewPipeBridge.log(it)
                    failures.add("추출기: " + ExtractionErrors.reasonFor(it))
                }
            )

            // ── 2순위: InnerTube 직접 호출(클라이언트 폴백) ─────────────
            var lastError = "스트림 주소를 찾지 못했습니다"
            var sawLoginRequired = false
            for (variant in VARIANTS) {
                var attempts = 0
                while (attempts < 2) {
                    attempts++
                    val outcome = tryPlayer(videoId, variant)
                    when {
                        outcome.stream != null -> {
                            resolved[videoId] = outcome.stream
                            return@withContext outcome.stream
                        }
                        outcome.loginRequired && attempts == 1 -> {
                            // 봇 확인 응답 → 방문자 토큰을 새로 받아 한 번 더
                            sawLoginRequired = true
                            refreshVisitor(force = true)
                            lastError = "로그인 확인 요구(토큰 갱신 후 재시도)"
                        }
                        else -> {
                            if (outcome.loginRequired) sawLoginRequired = true
                            lastError = outcome.error ?: lastError
                            break
                        }
                    }
                }
            }
            if (failures.isNotEmpty()) failures.add("InnerTube: $lastError")
            if (sawLoginRequired) {
                throw StreamException(
                    "유튜브가 이 네트워크에서 봇 확인(로그인)을 요구했습니다. 잠시 후 다시 시도하거나 Wi-Fi/데이터를 바꿔 보세요.",
                    failures
                )
            }
            throw StreamException(
                failures.firstOrNull() ?: lastError,
                failures
            )
        }

    // ────────────────────────── 진단 ──────────────────────────

    /**
     * 폰에서 무엇이 막히는지 한 번에 보여 주는 진단.
     * ① 검색 ② 추출(NewPipe) ③ 추출(InnerTube) ④ 실제 스트림 주소 접속
     */
    suspend fun diagnose(videoId: String): List<String> = withContext(Dispatchers.IO) {
        val lines = ArrayList<String>()

        val found = runCatching { search("아이유 밤편지", 3) }
        lines.add(
            if (found.getOrDefault(emptyList()).isNotEmpty()) "① 검색 · 정상(${found.getOrNull()?.size}건)"
            else "① 검색 · 실패(${ExtractionErrors.reasonFor(found.exceptionOrNull() ?: Exception("결과 없음"))})"
        )

        val direct = runCatching { extractor.extract(videoId) }
        lines.add(
            direct.fold(
                onSuccess = { "② 추출(NewPipe) · 정상(${it.source}, ${it.bitrate}kbps)" },
                onFailure = { "② 추출(NewPipe) · 실패: ${ExtractionErrors.reasonFor(it)}" }
            )
        )

        if (direct.isSuccess) {
            val url = direct.getOrThrow().url
            val inner = runCatching { resolveFromInnerTubeOnly(videoId) }
            lines.add(
                inner.fold(
                    onSuccess = { "③ 추출(InnerTube) · 정상(${it.client})" },
                    onFailure = { "③ 추출(InnerTube) · 실패: ${ExtractionErrors.reasonFor(it)}" }
                )
            )

            val probe = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", ANDROID_UA)
                    .header("Range", "bytes=0-65535")
                    .build()
                http.newCall(req).execute().use { r -> r.code to (r.body?.bytes()?.size ?: 0) }
            }
            lines.add(
                probe.fold(
                    onSuccess = { (code, bytes) ->
                        if (code in 200..299) "④ 스트림 접속 · 정상(HTTP $code, ${bytes / 1024}KB 수신)"
                        else "④ 스트림 접속 · HTTP $code (재생 차단)"
                    },
                    onFailure = { "④ 스트림 접속 · 실패: ${ExtractionErrors.reasonFor(it)}" }
                )
            )
        }

        lines
    }

    /** 진단용 — NewPipe 를 건너뛰고 InnerTube 클라이언트 사슬만 시도합니다. */
    private suspend fun resolveFromInnerTubeOnly(videoId: String): ResolvedStream {
        var lastError = "InnerTube 응답 없음"
        for (variant in VARIANTS) {
            val outcome = tryPlayer(videoId, variant)
            outcome.stream?.let { return it }
            lastError = outcome.error ?: lastError
        }
        throw StreamException(lastError)
    }

    private class PlayerOutcome(
        val stream: ResolvedStream?,
        val loginRequired: Boolean = false,
        val error: String? = null
    )

    private suspend fun tryPlayer(videoId: String, variant: ClientVariant): PlayerOutcome {
        if (variant.needsVisitor && visitorData.isEmpty()) refreshVisitor(force = false)

        val clientJson = JSONObject().apply {
            put("clientName", variant.name)
            put("clientVersion", variant.version)
            put("hl", "ko")
            put("gl", "KR")
            variant.extra.forEach { (k, v) -> put(k, v) }
            if (visitorData.isNotEmpty()) put("visitorData", visitorData)
        }
        val body = JSONObject().apply {
            put("context", JSONObject().put("client", clientJson))
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }

        val request = Request.Builder()
            .url("https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false")
            .header("Content-Type", "application/json")
            .header("User-Agent", variant.userAgent)
            .header("X-YouTube-Client-Name", variant.nameId)
            .header("X-YouTube-Client-Version", variant.version)
            .header("Origin", "https://www.youtube.com")
            .post(body.toString().toRequestBody(JSON))
            .build()

        return try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return PlayerOutcome(null, error = "HTTP ${response.code}")
                }
                val text = response.body?.string().orEmpty()
                if (!text.startsWith("{")) {
                    return PlayerOutcome(null, error = "응답 형식 오류")
                }
                val root = JSONObject(text)
                val status = root.optJSONObject("playabilityStatus")
                val statusName = status?.optString("status").orEmpty()
                if (statusName == "LOGIN_REQUIRED") {
                    return PlayerOutcome(null, loginRequired = true, error = status?.optString("reason"))
                }
                if (statusName.isNotEmpty() && statusName != "OK") {
                    return PlayerOutcome(
                        null,
                        error = status?.optString("reason").takeUnless { it.isNullOrBlank() } ?: statusName
                    )
                }

                val streaming = root.optJSONObject("streamingData")
                    ?: return PlayerOutcome(null, error = "스트리밍 정보 없음")

                val expires = streaming.optString("expiresInSeconds").toLongOrNull() ?: 0L
                val expiresAt = if (expires > 120) {
                    System.currentTimeMillis() + (expires - 60) * 1000
                } else {
                    System.currentTimeMillis() + 30 * 60_000
                }

                pickAudio(streaming)?.let { fmt ->
                    PlayerOutcome(
                        ResolvedStream(
                            videoId = videoId,
                            url = fmt.first,
                            expiresAt = expiresAt,
                            mimeType = fmt.second,
                            client = variant.name
                        )
                    )
                } ?: PlayerOutcome(null, error = "오디오 포맷 없음(${variant.name})")
            }
        } catch (e: Exception) {
            PlayerOutcome(null, error = e.message ?: e.javaClass.simpleName)
        }
    }

    /** adaptiveFormats 에서 가장 좋은 오디오를, 없으면 muxed 포맷이라도 고릅니다. */
    private fun pickAudio(streaming: JSONObject): Pair<String, String>? {
        val adaptive = ArrayList<Triple<Int, String, String>>() // itag, mime, url
        val formats = streaming.optJSONArray("adaptiveFormats")
        if (formats != null) {
            for (i in 0 until formats.length()) {
                val f = formats.optJSONObject(i) ?: continue
                val url = f.optString("url")
                if (url.isBlank()) continue
                val mime = f.optString("mimeType")
                if (!mime.startsWith("audio/")) continue
                adaptive.add(Triple(f.optInt("itag", 0), mime, url))
            }
        }
        val preferred = adaptive.firstOrNull { it.first == 140 }
        if (preferred != null) return preferred.second to preferred.third
        if (adaptive.isNotEmpty()) {
            val any = adaptive.firstOrNull { it.second.startsWith("audio/mp4") } ?: adaptive.first()
            return any.second to any.third
        }

        val muxed = streaming.optJSONArray("formats")
        if (muxed != null) {
            for (i in 0 until muxed.length()) {
                val f = muxed.optJSONObject(i) ?: continue
                val url = f.optString("url")
                if (url.isBlank()) continue
                val mime = f.optString("mimeType")
                if (mime.startsWith("audio/") || mime.contains("mp4")) return mime to url
            }
        }
        return null
    }

    private suspend fun refreshVisitor(force: Boolean) {
        visitorMutex.withLock {
            if (!force && visitorData.isNotEmpty()) return
            val body = JSONObject().apply {
                put("context", JSONObject().put("client", JSONObject().apply {
                    put("clientName", "ANDROID_VR")
                    put("clientVersion", VR_VERSION)
                }))
            }
            val request = Request.Builder()
                .url("https://youtubei.googleapis.com/youtubei/v1/visitor_id?prettyPrint=false")
                .header("Content-Type", "application/json")
                .header("User-Agent", VR_UA)
                .post(body.toString().toRequestBody(JSON))
                .build()
            runCatching {
                http.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (text.startsWith("{")) {
                        val token = JSONObject(text)
                            .optJSONObject("responseContext")
                            ?.optString("visitorData")
                            .orEmpty()
                        if (token.isNotEmpty()) visitorData = token
                    }
                }
            }.onFailure { Log.w(TAG, "visitor refresh failed: ${it.message}") }
        }
    }

    private data class ClientVariant(
        val name: String,
        val version: String,
        val userAgent: String,
        val nameId: String,
        val extra: Map<String, Any> = emptyMap(),
        val needsVisitor: Boolean = false
    )

    companion object {
        private const val TAG = "SideB/YouTube"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        /** YouTube Music 웹 클라이언트 (music.youtube.com) */
        private const val WEB_REMIX_VERSION = "1.20260101.01.00"
        private const val WEB_REMIX_CLIENT_ID = "67"

        /** YouTube Music 검색 '곡(songs)' 필터 파라미터 */
        private const val MUSIC_SONGS_PARAMS = "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"

        /** YouTube Music 검색 '아티스트(Artists)' 필터 파라미터 — 취향 온보딩 프로필 검색 */
        private const val MUSIC_ARTISTS_PARAMS = "EgWKAQIgAWoKEAMQBBAJEAoQBQ%3D%3D"

        /** 곡 검색이 실패한 뒤 이만큼은 1순위를 건너뜁니다. */
        private const val MUSIC_COOLDOWN_MS = 5 * 60_000L

        /** 라디오(RDAMVM) 플레이리스트 접두사 */
        private const val RADIO_PLAYLIST_PREFIX = "RDAMVM"

        /** 같은 시드의 라디오 목록을 다시 받기까지 */
        private const val RADIO_CACHE_MS = 10 * 60_000L

        private const val WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/131.0.0.0 Safari/537.36"

        // ANDROID_VR 1.65.x 가 마지막으로 바로 재생 가능한 주소를 주는 버전대입니다.
        private const val VR_VERSION = "1.65.10"
        const val VR_UA =
            "com.google.android.apps.youtube.vr.oculus/1.65.10 " +
                "(Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
        const val ANDROID_UA =
            "com.google.android.youtube/19.44.38 (Linux; U; Android 14; ko_KR) gzip"
        const val IOS_UA =
            "com.google.ios.youtube/20.10.3 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

        /** 스트림을 뽑아낸 클라이언트와 같은 계열의 User-Agent — 주소를 받을 때와 재생 요청이 어긋나지 않게. */
        fun userAgentFor(client: String): String = when {
            client.startsWith("NewPipe") || client.contains("ANDROID") && !client.contains("VR") -> ANDROID_UA
            client.contains("IOS") -> IOS_UA
            else -> VR_UA
        }

        private val VARIANTS = listOf(
            ClientVariant(
                name = "ANDROID_VR", version = VR_VERSION, userAgent = VR_UA, nameId = "28",
                extra = mapOf(
                    "deviceMake" to "Oculus",
                    "deviceModel" to "Quest 3",
                    "osName" to "Android",
                    "osVersion" to "12L",
                    "androidSdkVersion" to 32
                ),
                needsVisitor = true
            ),
            ClientVariant(
                name = "IOS", version = "20.10.3", nameId = "5",
                userAgent = IOS_UA,
                extra = mapOf("deviceMake" to "Apple", "deviceModel" to "iPhone16,2", "osName" to "iPhone", "osVersion" to "18.3.2.22D82")
            ),
            ClientVariant(
                name = "ANDROID", version = "19.44.38", nameId = "3",
                userAgent = ANDROID_UA,
                extra = mapOf("androidSdkVersion" to 34, "osName" to "Android", "osVersion" to "14")
            )
        )

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /** UI 에서 곡 길이 표시용 */
    fun formatDuration(ms: Long): String {
        val total = max(0, ms / 1000)
        return "%d:%02d".format(total / 60, total % 60)
    }
}
