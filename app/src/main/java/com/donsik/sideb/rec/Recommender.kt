package com.donsik.sideb.rec

import com.donsik.sideb.data.MusicRepository
import com.donsik.sideb.data.SettingsStore
import com.donsik.sideb.data.TrackEntity
import com.donsik.sideb.net.AppleMusicFeed
import com.donsik.sideb.net.GeminiClient
import com.donsik.sideb.net.YouTubeClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class RecMode { AI, STATS }

data class Pick(
    val track: YouTubeClient.YtTrack,
    val why: String = ""
)

/**
 * 추천 엔진.
 *
 * ✨ AI DJ  : Gemini 가 최근 재생·좋아요를 읽고 검색어를 만들어 곡을 고름
 * 📊 통계   : 키가 없거나 한도/오류일 때, 온디바이스 기록(아티스트 빈도·좋아요)만으로 고름
 * 어느 쪽이든 실제 재생은 같은 유튜브 검색 결과를 쓰므로 앱이 멈추지 않습니다.
 */
class Recommender(
    private val youtube: YouTubeClient,
    private val gemini: GeminiClient,
    private val repo: MusicRepository,
    private val settings: SettingsStore,
    private val apple: AppleMusicFeed
) {

    private val _mode = MutableStateFlow(initialMode())
    val mode: StateFlow<RecMode> = _mode

    private val _lastWhy = MutableStateFlow<String?>(null)
    val lastWhy: StateFlow<String?> = _lastWhy

    fun refreshMode() {
        _mode.value = initialMode()
    }

    private fun initialMode(): RecMode =
        if (settings.hasGeminiKey() && settings.aiDjEnabled.value && !settings.blockedNow()) {
            RecMode.AI
        } else {
            RecMode.STATS
        }

    private fun useAi(): Boolean = _mode.value == RecMode.AI

    // ────────────────────────── 공개 API ──────────────────────────

    /** 재생 화면의 '오늘의 추천' — 최근 들은 음악 기반 큐 */
    suspend fun dailyMix(count: Int = 12): List<Pick> {
        val seed = seedTracks()
        val picks = if (useAi()) {
            aiPicks(seed, count, "사용자의 최근 재생 취향에 맞는, 아직 듣지 않은 곡")
        } else {
            emptyList()
        }
        if (picks.isNotEmpty()) return picks
        val stats = statsPicks(seed, count)
        if (stats.isNotEmpty()) return stats
        return chartPicks(count)
    }

    /** 이번 주 취향 신곡 — 취향 기반으로 '새로 나왔거나 아직 안 들어본' 곡 */
    suspend fun tasteMix(count: Int = 10): List<Pick> {
        val seed = seedTracks()
        val picks = if (useAi()) {
            aiPicks(seed, count, "최근 취향과 비슷하지만 아직 듣지 않은 신곡·숨은 곡")
        } else {
            emptyList()
        }
        if (picks.isNotEmpty()) return picks

        val artists = topArtists(seed, 3)
        val out = LinkedHashMap<String, Pick>()
        for (artist in artists) {
            for (result in youtube.search("$artist 신곡", 4)) {
                if (out.size >= count) break
                if (seed.any { it.videoId == result.videoId }) continue
                out.putIfAbsent(result.videoId, Pick(result, "$artist 팬이라면"))
            }
        }
        if (out.isNotEmpty()) return out.values.toList()
        return chartPicks(count)
    }

    /** 음악 파고들기(무드/장르) */
    suspend fun moodMix(mood: Mood, count: Int = 10): List<Pick> {
        val queries = ArrayList(mood.queries)
        if (useAi()) {
            val reply = gemini.generate(
                prompt = "유튜브에서 검색할 음악 검색어 3개를 추천해줘. 무드: ${mood.label}. " +
                    "반드시 JSON 배열만: [{\"query\":\"검색어\"}]",
                json = true,
                maxOutputTokens = 200,
                temperature = 1.0
            )
            if (reply.ok) {
                GeminiClient.extractJsonArray(reply.text.orEmpty())?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val q = arr.optJSONObject(i)?.optString("query").orEmpty()
                        if (q.isNotBlank()) queries.add(q)
                    }
                }
            }
        }
        return mixFromQueries(queries, count, mood.label)
    }

    /** 검색어 목록 → 실제 곡 */
    suspend fun mixFromQueries(queries: List<String>, count: Int, why: String = ""): List<Pick> {
        val out = LinkedHashMap<String, Pick>()
        for (query in queries) {
            if (out.size >= count) break
            val results = youtube.search(query, 4)
            for (result in results) {
                if (out.size >= count) break
                out.putIfAbsent(result.videoId, Pick(result, why))
            }
        }
        return out.values.toList()
    }

    /** 비슷한 아티스트 찾기 */
    suspend fun similarArtists(count: Int = 5): Pair<String?, List<String>> {
        val artist = topArtists(seedTracks(), 1).firstOrNull() ?: return null to emptyList()

        if (useAi()) {
            val reply = gemini.generate(
                prompt = "$artist 와(과) 비슷한 아티스트 $count 명을 알려줘. " +
                    "반드시 JSON 배열만: [{\"artist\":\"이름\"}]",
                json = true,
                maxOutputTokens = 300
            )
            if (reply.ok) {
                val names = ArrayList<String>()
                GeminiClient.extractJsonArray(reply.text.orEmpty())?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val name = arr.optJSONObject(i)?.optString("artist").orEmpty().trim()
                        if (name.isNotBlank() && !name.equals(artist, true)) names.add(name)
                    }
                }
                if (names.isNotEmpty()) return artist to names.take(count)
            }
        }

        // 통계 폴백: 검색 결과의 채널명(아티스트)에서 골라냅니다.
        val names = LinkedHashSet<String>()
        for (q in listOf("$artist 비슷한 노래", "$artist 믹스", "$artist playlist")) {
            for (r in youtube.search(q, 6)) {
                val name = r.artist.replace(" - Topic", "").trim()
                if (name.isBlank()) continue
                if (name.equals(artist, true)) continue
                if (name.contains("Records", true) || name.contains("Music", true)) continue
                names.add(name)
            }
            if (names.size >= count) break
        }
        return artist to names.take(count)
    }

    // ────────────────────────── 내부 ──────────────────────────

    private suspend fun seedTracks(): List<TrackEntity> {
        val recent = repo.recentTracksNow(30)
        val liked = repo.likedTracksNow(20)
        val merged = LinkedHashMap<String, TrackEntity>()
        for (t in liked + recent) merged.putIfAbsent(t.videoId, t)
        return merged.values.toList()
    }

    private fun topArtists(seed: List<TrackEntity>, count: Int): List<String> =
        seed.groupingBy { it.artist.trim() }
            .eachCount()
            .entries
            .filter { it.key.isNotBlank() }
            .sortedByDescending { it.value }
            .take(count)
            .map { it.key }

    private suspend fun aiPicks(seed: List<TrackEntity>, count: Int, purpose: String): List<Pick> {
        if (!useAi()) return emptyList()
        val taste = if (seed.isEmpty()) {
            "아직 재생 기록이 거의 없음"
        } else {
            seed.take(18).joinToString("\n") { "- ${it.title} — ${it.artist}" }
        }
        val prompt = buildString {
            appendLine("너는 음악 큐레이터야. 아래는 사용자가 최근 들은 곡이야.")
            appendLine(taste)
            appendLine()
            appendLine("요청: $purpose 를 ${count}곡 이내로 추천.")
            appendLine("반드시 아래 형식의 JSON 배열만 출력해(설명 금지):")
            appendLine("[{\"query\":\"유튜브 검색어\",\"title\":\"곡명\",\"artist\":\"아티스트\",\"why\":\"한 줄 이유(한국어 14자 이내)\"}]")
            appendLine("규칙: 이미 들은 곡 제외, 검색어는 '곡명 + 아티스트'처럼 유튜브에서 바로 결과가 나올 만큼 구체적으로.")
        }
        val reply = gemini.generate(prompt = prompt, json = true, maxOutputTokens = 1400, temperature = 1.0)
        if (!reply.ok) {
            if (reply.rateLimited || !settings.hasGeminiKey() || !settings.aiDjEnabled.value) {
                _mode.value = RecMode.STATS
            }
            return emptyList()
        }

        val arr = GeminiClient.extractJsonArray(reply.text.orEmpty()) ?: return emptyList()
        _mode.value = RecMode.AI

        val seedIds = seed.map { it.videoId }.toSet()
        val out = LinkedHashMap<String, Pick>()
        for (i in 0 until arr.length()) {
            if (out.size >= count) break
            val item = arr.optJSONObject(i) ?: continue
            val query = item.optString("query").ifBlank {
                listOf(item.optString("title"), item.optString("artist"))
                    .filter { it.isNotBlank() }.joinToString(" ")
            }
            if (query.isBlank()) continue
            val why = item.optString("why").take(24)
            val results = youtube.search(query, 3)
            val wanted = item.optString("title").lowercase()
            val best = results.firstOrNull { wanted.isNotBlank() && it.title.lowercase().contains(wanted) }
                ?: results.firstOrNull()
                ?: continue
            if (best.videoId in seedIds) continue
            out.putIfAbsent(best.videoId, Pick(best, why))
        }
        if (out.isNotEmpty()) {
            _lastWhy.value = "AI DJ · ${if (seed.isEmpty()) "첫 큐레이션" else topArtists(seed, 1).firstOrNull() ?: "취향"} 기반"
        }
        return out.values.toList()
    }

    private suspend fun statsPicks(seed: List<TrackEntity>, count: Int): List<Pick> {
        val artists = topArtists(seed, 4)
        if (artists.isEmpty()) return emptyList()
        _lastWhy.value = "통계 추천 · ${artists.first()} 중심"

        val perArtist = ArrayList<List<YouTubeClient.YtTrack>>()
        val seedIds = seed.map { it.videoId }.toSet()
        for (artist in artists) {
            val results = youtube.search("$artist 대표곡", 6)
                .filter { it.videoId !in seedIds }
            perArtist.add(results)
        }

        val out = LinkedHashMap<String, Pick>()
        var round = 0
        while (out.size < count && perArtist.any { round < it.size }) {
            for (list in perArtist) {
                if (out.size >= count) break
                val track = list.getOrNull(round) ?: continue
                out.putIfAbsent(track.videoId, Pick(track, "자주 듣는 아티스트"))
            }
            round += 1
        }
        return out.values.toList()
    }

    private suspend fun chartPicks(count: Int): List<Pick> {
        _lastWhy.value = "통계 추천 · 이번 주 인기곡"
        val releases = apple.mostPlayed(10).ifEmpty { apple.newReleases(10) }
        val out = LinkedHashMap<String, Pick>()
        for (release in releases) {
            if (out.size >= count) break
            val query = listOf(release.artist, release.title).filter { it.isNotBlank() }.joinToString(" ")
            val result = youtube.search(query, 2).firstOrNull() ?: continue
            out.putIfAbsent(result.videoId, Pick(result, "이번 주 인기"))
        }
        return out.values.toList()
    }
}

data class Mood(
    val key: String,
    val emoji: String,
    val label: String,
    val queries: List<String>
)

object Moods {
    val all = listOf(
        Mood("dawn", "🌙", "새벽 감성", listOf("새벽 감성 플레이리스트", "late night playlist")),
        Mood("drive", "🚗", "드라이브", listOf("드라이브 팝송", "city pop drive")),
        Mood("cafe", "☕", "카페", listOf("카페 재즈 플레이리스트", "cafe jazz bossa nova")),
        Mood("workout", "🏃", "운동", listOf("운동할 때 듣는 음악", "workout hip hop")),
        Mood("rain", "🌧", "비 오는 날", listOf("비 오는 날 노래", "rainy day lofi")),
        Mood("focus", "🎯", "집중", listOf("공부 집중 lofi", "deep focus instrumental")),
        Mood("rock", "🎸", "록", listOf("록 명곡 모음", "classic rock hits")),
        Mood("rnb", "💜", "R&B", listOf("R&B 추천", "k r&b playlist"))
    )

    fun byKey(key: String): Mood? = all.firstOrNull { it.key == key }
}
