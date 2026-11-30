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
 * ✨ AI DJ  : Gemini 가 최근 재생·좋아요·좋아하는 가수를 읽고 검색어를 만들어 곡을 고름
 * 📊 통계   : 키가 없거나 한도/오류일 때, 온디바이스 기록(아티스트 빈도·좋아하는 가수)만으로 고름
 * 어느 쪽이든 실제 재생은 같은 유튜브 검색 결과를 쓰므로 앱이 멈추지 않습니다.
 *
 * [searchFn]·[askFn] 은 테스트에서 네트워크 없이 검색·AI 응답을 바꿔 끼우기 위한 구멍이며,
 * 기본값은 실제 유튜브 검색과 Gemini 호출입니다.
 */
class Recommender(
    private val youtube: YouTubeClient,
    private val gemini: GeminiClient,
    private val repo: MusicRepository,
    private val settings: SettingsStore,
    private val apple: AppleMusicFeed,
    private val searchFn: suspend (String, Int) -> List<YouTubeClient.YtTrack> = { query, limit ->
        youtube.search(query, limit)
    },
    private val askFn: suspend (String, Int) -> GeminiClient.Reply = { prompt, maxTokens ->
        gemini.generate(prompt = prompt, json = true, maxOutputTokens = maxTokens, temperature = 1.0)
    }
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

    private suspend fun find(query: String, limit: Int): List<YouTubeClient.YtTrack> =
        runCatching { searchFn(query, limit) }.getOrDefault(emptyList())

    // ────────────────────────── 공개 API ──────────────────────────

    /** 재생 화면의 '오늘의 추천' — 최근 들은 음악 + 좋아하는 가수 기반 큐 */
    suspend fun dailyMix(count: Int = 12): List<Pick> {
        val seed = seedTracks()
        val picks = if (useAi()) {
            aiPicks(seed, count, "사용자의 최근 재생 취향과 좋아하는 가수에 맞는, 아직 듣지 않은 곡")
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
            for (result in find("$artist 신곡", 4)) {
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
            val reply = askFn(
                "유튜브에서 검색할 음악 검색어 3개를 추천해줘. 무드: ${mood.label}. " +
                    "반드시 JSON 배열만: [{\"query\":\"검색어\"}]",
                200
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
            val results = find(query, 4)
            for (result in results) {
                if (out.size >= count) break
                out.putIfAbsent(result.videoId, Pick(result, why))
            }
        }
        return out.values.toList()
    }

    /**
     * 지금 곡 바로 뒤에 이어 붙일 다음 곡.
     *
     * 검색에서 1곡만 눌러 재생했을 때의 자동 큐(count = 8)와
     * 큐 끝에 닿았을 때의 무한 라디오(count = 5)가 함께 씁니다.
     * AI DJ 가 켜져 있고 키가 살아 있으면 지금 곡 분위기에 맞는 다음 곡을 AI 가 고르고,
     * 한도 초과·키 없음이면 같은 아티스트·취향 가수·연관 검색으로 폴백합니다.
     */
    suspend fun nextUpFor(
        seedTrack: TrackEntity?,
        excludeIds: Set<String> = emptySet(),
        count: Int = 8
    ): List<Pick> {
        if (count <= 0) return emptyList()
        val blocked = LinkedHashSet<String>()
        blocked.addAll(excludeIds.filter { it.isNotBlank() })
        seedTrack?.videoId?.takeIf { it.isNotBlank() }?.let { blocked.add(it) }

        val out = LinkedHashMap<String, Pick>()

        if (seedTrack != null && useAi()) {
            aiNextPicks(seedTrack, count, blocked).forEach { out.putIfAbsent(it.track.videoId, it) }
            if (out.size >= count) return out.values.toList()
        }

        // 📊 통계·연관 폴백 — 같은 아티스트 → 취향 가수 → 현재 곡과 비슷한 곡
        val artist = seedTrack?.artist.orEmpty().trim().removeSuffix(" - Topic")
        val queries = LinkedHashSet<String>()
        if (seedTrack != null) {
            if (artist.isNotBlank()) {
                queries.add("$artist 대표곡")
                queries.add("$artist 인기곡")
            }
            if (seedTrack.title.isNotBlank()) queries.add("${seedTrack.title} 비슷한 노래")
        }
        for (fav in settings.favoriteArtists.value.take(4)) queries.add("$fav 인기곡")

        val why = when {
            artist.isNotBlank() -> "$artist 결"
            seedTrack != null -> "지금 곡과 비슷한 결"
            else -> "취향 가수"
        }
        for (query in queries) {
            if (out.size >= count) break
            for (track in find(query, 6)) {
                if (out.size >= count) break
                if (track.videoId in blocked) continue
                out.putIfAbsent(track.videoId, Pick(track, why))
            }
        }

        if (out.size < count) {
            for (pick in chartPicks(count)) {
                if (out.size >= count) break
                if (pick.track.videoId in blocked) continue
                out.putIfAbsent(pick.track.videoId, pick)
            }
        }

        if (out.isNotEmpty()) {
            _lastWhy.value = if (artist.isNotBlank()) {
                "통계 추천 · $artist 이어 듣기"
            } else {
                "통계 추천 · 취향 가수 이어 듣기"
            }
        }
        return out.values.toList()
    }

    /** 비슷한 아티스트 찾기 */
    suspend fun similarArtists(count: Int = 5): Pair<String?, List<String>> {
        val artist = topArtists(seedTracks(), 1).firstOrNull() ?: return null to emptyList()

        if (useAi()) {
            val reply = askFn(
                "$artist 와(과) 비슷한 아티스트 $count 명을 알려줘. " +
                    "반드시 JSON 배열만: [{\"artist\":\"이름\"}]",
                300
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
            for (r in find(q, 6)) {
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
        val recent = runCatching { repo.recentTracksNow(30) }.getOrDefault(emptyList())
        val liked = runCatching { repo.likedTracksNow(20) }.getOrDefault(emptyList())
        val merged = LinkedHashMap<String, TrackEntity>()
        for (t in liked + recent) merged.putIfAbsent(t.videoId, t)
        return merged.values.toList()
    }

    /**
     * 시드 아티스트 목록.
     *
     * 재생 기록이 적을수록 좋아하는 가수를 앞세워, 기록이 거의 없는 첫 사용자도
     * dailyMix·tasteMix·similarArtists·statsPicks 가 취향 가수로 돌아가게 합니다.
     */
    internal fun artistsForSeeds(
        seed: List<TrackEntity>,
        favorites: List<String>,
        count: Int
    ): List<String> {
        val played = seed.groupingBy { it.artist.trim().removeSuffix(" - Topic") }
            .eachCount()
            .entries
            .filter { it.key.isNotBlank() }
            .sortedByDescending { it.value }
            .map { it.key }
        val favs = favorites.map { it.trim() }.filter { it.isNotBlank() }

        val merged = LinkedHashSet<String>()
        if (seed.size < THIN_HISTORY) {
            merged.addAll(favs)
            merged.addAll(played)
        } else {
            merged.addAll(played)
            merged.addAll(favs)
        }
        return merged.take(count)
    }

    private fun topArtists(seed: List<TrackEntity>, count: Int): List<String> =
        artistsForSeeds(seed, settings.favoriteArtists.value, count)

    private fun favoritesLine(): String {
        val favorites = settings.favoriteArtists.value
        return if (favorites.isEmpty()) "사용자가 좋아하는 가수: (아직 없음)" else
            "사용자가 좋아하는 가수: ${favorites.joinToString(", ")}"
    }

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
            appendLine(favoritesLine())
            appendLine()
            appendLine("요청: $purpose 를 ${count}곡 이내로 추천.")
            appendLine("반드시 아래 형식의 JSON 배열만 출력해(설명 금지):")
            appendLine("[{\"query\":\"유튜브 검색어\",\"title\":\"곡명\",\"artist\":\"아티스트\",\"why\":\"한 줄 이유(한국어 14자 이내)\"}]")
            appendLine("규칙: 이미 들은 곡 제외, 검색어는 '곡명 + 아티스트'처럼 유튜브에서 바로 결과가 나올 만큼 구체적으로.")
            appendLine("규칙: 좋아하는 가수나 그와 결이 비슷한 아티스트의 곡을 우선 포함해.")
        }
        val reply = askFn(prompt, 1400)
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
            val results = find(query, 3)
            val wanted = item.optString("title").lowercase()
            val best = results.firstOrNull { wanted.isNotBlank() && it.title.lowercase().contains(wanted) }
                ?: results.firstOrNull()
                ?: continue
            if (best.videoId in seedIds) continue
            out.putIfAbsent(best.videoId, Pick(best, why))
        }
        if (out.isNotEmpty()) {
            _lastWhy.value = "AI DJ · ${if (seed.isEmpty()) topArtists(seed, 1).firstOrNull() ?: "첫 큐레이션" else topArtists(seed, 1).firstOrNull() ?: "취향"} 기반"
        }
        return out.values.toList()
    }

    /** AI DJ 가 지금 곡 분위기에 맞춰 고른 '다음 곡'들. 실패하면 빈 목록(호출부가 통계로 폴백). */
    private suspend fun aiNextPicks(seed: TrackEntity, count: Int, blocked: Set<String>): List<Pick> {
        if (!useAi()) return emptyList()
        val prompt = buildString {
            appendLine("너는 라디오 DJ야. 지금 재생 중인 곡에 자연스럽게 이어질 다음 곡을 골라줘.")
            appendLine("지금 곡: ${seed.title} — ${seed.artist}")
            appendLine(favoritesLine())
            appendLine()
            appendLine("요청: 지금 곡의 분위기·장르에 이어지는 곡을 ${count}곡 이내로 추천.")
            appendLine("반드시 아래 형식의 JSON 배열만 출력해(설명 금지):")
            appendLine("[{\"query\":\"유튜브 검색어\",\"title\":\"곡명\",\"artist\":\"아티스트\",\"why\":\"한 줄 이유(한국어 14자 이내)\"}]")
            appendLine("규칙: 지금 곡과 이미 큐에 있는 곡은 넣지 말 것. 검색어는 '곡명 + 아티스트'로 구체적으로.")
        }
        val reply = askFn(prompt, 1400)
        if (!reply.ok) {
            if (reply.rateLimited || !settings.hasGeminiKey() || !settings.aiDjEnabled.value) {
                _mode.value = RecMode.STATS
            }
            return emptyList()
        }
        val arr = GeminiClient.extractJsonArray(reply.text.orEmpty()) ?: return emptyList()
        _mode.value = RecMode.AI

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
            val results = find(query, 3)
            val wanted = item.optString("title").lowercase()
            val best = results.firstOrNull { wanted.isNotBlank() && it.title.lowercase().contains(wanted) }
                ?: results.firstOrNull()
                ?: continue
            if (best.videoId in blocked) continue
            out.putIfAbsent(best.videoId, Pick(best, why))
        }
        if (out.isNotEmpty()) _lastWhy.value = "AI DJ · ${seed.title} 이어 듣기"
        return out.values.toList()
    }

    private suspend fun statsPicks(seed: List<TrackEntity>, count: Int): List<Pick> {
        val artists = topArtists(seed, 4)
        if (artists.isEmpty()) return emptyList()
        _lastWhy.value = "통계 추천 · ${artists.first()} 중심"

        val perArtist = ArrayList<List<YouTubeClient.YtTrack>>()
        val seedIds = seed.map { it.videoId }.toSet()
        for (artist in artists) {
            val results = find("$artist 대표곡", 6)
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
        val releases = runCatching { apple.mostPlayed(10) }.getOrDefault(emptyList())
            .ifEmpty { runCatching { apple.newReleases(10) }.getOrDefault(emptyList()) }
        val out = LinkedHashMap<String, Pick>()
        for (release in releases) {
            if (out.size >= count) break
            val query = listOf(release.artist, release.title).filter { it.isNotBlank() }.joinToString(" ")
            val result = find(query, 2).firstOrNull() ?: continue
            out.putIfAbsent(result.videoId, Pick(result, "이번 주 인기"))
        }
        return out.values.toList()
    }

    companion object {
        /** 재생 기록이 이보다 적으면 좋아하는 가수를 시드 앞에 둡니다. */
        internal const val THIN_HISTORY = 5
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
