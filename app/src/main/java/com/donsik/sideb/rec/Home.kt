package com.donsik.sideb.rec

import com.donsik.sideb.data.MusicRepository
import com.donsik.sideb.data.TrackEntity
import com.donsik.sideb.net.AppleMusicFeed
import com.donsik.sideb.net.YouTubeClient
import org.json.JSONArray
import org.json.JSONObject

/** 홈(탐색) 섹션 한 줄. */
data class HomeSection(
    val key: String,
    val title: String,
    val subtitle: String = "",
    val picks: List<Pick> = emptyList()
)

data class SimilarArtist(
    val name: String,
    val picks: List<Pick>
)

/**
 * 스포티파이형 탐색 홈을 만드는 조합기.
 *  ① 최근 들은 음악 기반 추천   ② 비슷한 아티스트   ③ 음악 파고들기(무드)
 *  ④ 이번 주 취향 신곡          ⑤ 이번 주 신곡(애플 뮤직 무료 피드)
 * 모든 결과는 Room 에 곡으로 저장하고, 안드로이드 오토 '홈' 트리용으로 videoId 목록을 캐시합니다.
 */
class HomeRepository(
    private val repo: MusicRepository,
    private val recommender: Recommender,
    private val apple: AppleMusicFeed,
    private val youtube: YouTubeClient
) {

    suspend fun continueListening(limit: Int = 10): List<TrackEntity> =
        repo.recentTracksNow(limit)

    suspend fun daily(): HomeSection {
        val picks = recommender.dailyMix(12)
        persist("home_daily", picks)
        return HomeSection(
            key = "daily",
            title = "최근 들은 음악 기반 추천",
            subtitle = recommender.lastWhy.value.orEmpty(),
            picks = picks
        )
    }

    suspend fun taste(): HomeSection {
        val picks = recommender.tasteMix(10)
        persist("home_taste", picks)
        return HomeSection(
            key = "taste",
            title = "이번 주 취향 신곡",
            subtitle = "취향은 그대로, 곡은 새로",
            picks = picks
        )
    }

    suspend fun newReleases(): HomeSection {
        val feed = apple.weekly(10)
        if (feed.releases.isEmpty()) {
            return HomeSection("new", "이번 주 신곡", "피드를 불러오지 못했어요")
        }
        val out = LinkedHashMap<String, Pick>()
        for (release in feed.releases) {
            if (out.size >= 10) break
            val query = listOf(release.artist, release.title)
                .filter { it.isNotBlank() }
                .joinToString(" ")
            val result = youtube.search(query, 2).firstOrNull() ?: continue
            out.putIfAbsent(result.videoId, Pick(result, release.artist))
        }
        val picks = out.values.toList()
        persist("home_new", picks)
        return HomeSection(
            "new",
            if (feed.label == "신곡") "이번 주 신곡" else "이번 주 인기곡",
            "애플 뮤직 공개 피드 · ${picks.size}곡",
            picks
        )
    }

    suspend fun similars(): Pair<String?, List<SimilarArtist>> {
        val (seedArtist, names) = recommender.similarArtists(5)
        if (names.isEmpty()) return seedArtist to emptyList()

        val out = ArrayList<SimilarArtist>()
        for (name in names.take(4)) {
            val results = youtube.search("$name 대표곡", 4)
            if (results.isEmpty()) continue
            out.add(SimilarArtist(name, results.map { Pick(it, name) }))
        }
        val flat = out.flatMap { it.picks }
        persist("home_similar", flat)
        return seedArtist to out
    }

    suspend fun mood(mood: Mood): HomeSection {
        val picks = recommender.moodMix(mood, 10)
        persist("home_mood_${mood.key}", picks)
        return HomeSection(
            key = "mood_${mood.key}",
            title = "${mood.emoji} ${mood.label}",
            subtitle = "이 무드로 파고들기",
            picks = picks
        )
    }

    /** 안드로이드 오토 홈 트리에서 읽는 추천 목록(마지막 성공분). */
    suspend fun autoHomeTracks(): List<TrackEntity> {
        val ids = ArrayList<String>()
        for (key in listOf("home_daily", "home_taste", "home_new", "home_similar")) {
            ids.addAll(readIds(key))
        }
        val unique = LinkedHashSet(ids)
        if (unique.isEmpty()) return repo.recentTracksNow(20)
        val byId = repo.tracksByIds(unique.toList()).associateBy { it.videoId }
        return unique.mapNotNull { byId[it] }.ifEmpty { repo.recentTracksNow(20) }
    }

    private suspend fun persist(key: String, picks: List<Pick>) {
        if (picks.isEmpty()) return
        repo.rememberTracks(picks.map { it.track.toEntity() })
        val ids = JSONArray()
        picks.forEach { ids.put(it.track.videoId) }
        repo.putCache(key, ids.toString())
    }

    private suspend fun readIds(key: String): List<String> {
        val cache = repo.getCache(key) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(cache.value)
            (0 until arr.length()).map { arr.optString(it) }
        }.getOrDefault(emptyList())
    }
}

fun YouTubeClient.YtTrack.toEntity(): TrackEntity = TrackEntity(
    videoId = videoId,
    title = title,
    artist = artist,
    durationMs = durationMs,
    thumbnailUrl = thumbnailUrl,
    addedAt = System.currentTimeMillis()
)

fun TrackEntity.toYoutubeTrack(): YouTubeClient.YtTrack = YouTubeClient.YtTrack(
    videoId = videoId,
    title = title,
    artist = artist,
    durationMs = durationMs,
    thumbnailUrl = thumbnailUrl
)

/** 디바이스 저장값(JSON) → TrackEntity (서비스 쪽 보조) */
fun jsonToTracks(json: String?): List<TrackEntity> {
    if (json.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("videoId")
            if (id.isBlank()) null else TrackEntity(
                videoId = id,
                title = o.optString("title"),
                artist = o.optString("artist"),
                durationMs = o.optLong("durationMs"),
                thumbnailUrl = o.optString("thumbnailUrl")
            )
        }
    }.getOrDefault(emptyList())
}

fun tracksToJson(tracks: List<TrackEntity>): String {
    val arr = JSONArray()
    for (t in tracks) {
        arr.put(JSONObject().apply {
            put("videoId", t.videoId)
            put("title", t.title)
            put("artist", t.artist)
            put("durationMs", t.durationMs)
            put("thumbnailUrl", t.thumbnailUrl)
        })
    }
    return arr.toString()
}
