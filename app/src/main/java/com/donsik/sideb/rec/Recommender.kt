package com.donsik.sideb.rec

import com.donsik.sideb.data.ArtistTaste
import com.donsik.sideb.data.MusicRepository
import com.donsik.sideb.data.SettingsStore
import com.donsik.sideb.data.TasteScoring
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
    /** v1.0.4 — 유튜브 뮤직 연관 라디오(RDAMVM). 테스트에서는 가짜 목록을 끼웁니다. */
    private val radioFn: suspend (String, Int) -> List<YouTubeClient.YtTrack> = { videoId, limit ->
        youtube.upNextRadio(videoId, limit)
    },
    private val askFn: suspend (String, Int) -> GeminiClient.Reply = { prompt, maxTokens ->
        gemini.generate(prompt = prompt, json = true, maxOutputTokens = maxTokens, temperature = 1.0)
    }
) {

    private val _mode = MutableStateFlow(initialMode())
    val mode: StateFlow<RecMode> = _mode

    private val _lastWhy = MutableStateFlow<String?>(null)
    val lastWhy: StateFlow<String?> = _lastWhy

    /** 가수별 취향 점수 캐시 — 짧게만 들고 있어 방금 넘긴 곡도 다음 라디오에 반영됩니다. */
    @Volatile
    private var tasteCache: Pair<Long, Map<String, ArtistTaste>>? = null

    private suspend fun taste(): Map<String, ArtistTaste> {
        val now = System.currentTimeMillis()
        tasteCache?.let { (at, value) -> if (now - at < TASTE_TTL_MS) return value }
        val loaded = runCatching { repo.artistTaste() }.getOrDefault(emptyMap())
        tasteCache = now to loaded
        return loaded
    }

    fun refreshMode() {
        _mode.value = initialMode()
    }

    /** 스킵·완청이 기록되면 다음 라디오부터 바로 반영되도록 취향 캐시를 버립니다. */
    fun invalidateTaste() {
        tasteCache = null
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
        val taste = taste()
        val picks = if (useAi()) {
            aiPicks(seed, count, "사용자의 최근 재생 취향과 좋아하는 가수에 맞는, 아직 듣지 않은 곡", taste)
        } else {
            emptyList()
        }
        if (picks.isNotEmpty()) return picks
        val stats = statsPicks(seed, count, taste)
        if (stats.isNotEmpty()) return stats
        return chartPicks(count)
    }

    /** 이번 주 취향 신곡 — 취향 기반으로 '새로 나왔거나 아직 안 들어본' 곡 */
    suspend fun tasteMix(count: Int = 10): List<Pick> {
        val seed = seedTracks()
        val taste = taste()
        val picks = if (useAi()) {
            aiPicks(seed, count, "최근 취향과 비슷하지만 아직 듣지 않은 신곡·숨은 곡", taste)
        } else {
            emptyList()
        }
        if (picks.isNotEmpty()) return picks

        val artists = topArtists(seed, 3, taste)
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
                "유튜브 뮤직에서 검색할 음악 검색어 3개를 추천해줘. 무드: ${mood.label}. " +
                    "유튜브 뮤직 정식 음원 기준이라 유튜버·커버 채널 이름은 넣지 마. " +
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
     * 지금 곡 바로 뒤에 이어 붙일 다음 곡 (v1.0.4).
     *
     * 1순위 — **유튜브 뮤직 연관 라디오**(RDAMVM): 유튜브 뮤직이 그 곡에 대해 직접 고른 20~30곡.
     *   검색어 추측이 아니라서 HYBS - Rockstar 뒤에 뉴진스 Hype Boy 같은 튀는 곡 대신
     *   같은 결의 인디·시티팝·칠 R&B 가 이어집니다. 스킵이 잦은 가수는 걸러 내고,
     *   완청·좋아요가 많은 가수는 앞으로 당깁니다.
     *   ✨ AI DJ 가 켜져 있고 키가 살아 있으면 이 후보 목록에서만 고르게 해 이유(why)까지 붙입니다.
     *   AI 한도 초과·오류면 같은 후보를 순위대로 그대로 쓴다 — AI 없이도 라디오 품질은 유지됩니다.
     * 2순위 — 라디오가 비었을 때만 기존 통계·검색 폴백(같은 아티스트 → 취향 가수 → 인기곡).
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

        val seedArtist = seedTrack?.artist.orEmpty().trim().removeSuffix(" - Topic")
        val taste = taste()

        // ── 1순위: 유튜브 뮤직 연관 라디오 ──
        if (seedTrack != null && seedTrack.videoId.isNotBlank()) {
            val radio = runCatching { radioFn(seedTrack.videoId, RADIO_POOL) }
                .getOrDefault(emptyList())
                .filter { it.videoId !in blocked }
            if (radio.isNotEmpty()) {
                val candidates = filterByTaste(radio, taste)
                if (candidates.isNotEmpty()) {
                    if (useAi()) {
                        val fromAi = aiPickFromRadio(seedTrack, candidates, count, taste)
                        if (fromAi.isNotEmpty()) return fromAi
                    }
                    val ranked = rankRadio(candidates, count, seedArtist, taste)
                    if (ranked.isNotEmpty()) return ranked
                }
            }
        }

        // ── 2순위: 라디오가 비었을 때의 통계·검색 폴백 ──
        val out = LinkedHashMap<String, Pick>()

        if (seedTrack != null && useAi()) {
            aiNextPicks(seedTrack, count, blocked).forEach { out.putIfAbsent(it.track.videoId, it) }
            if (out.size >= count) return out.values.toList()
        }

        val queries = LinkedHashSet<String>()
        if (seedTrack != null) {
            if (seedArtist.isNotBlank()) {
                queries.add("$seedArtist 대표곡")
                queries.add("$seedArtist 인기곡")
            }
            if (seedTrack.title.isNotBlank()) queries.add("${seedTrack.title} 비슷한 노래")
        }
        for (fav in settings.favoriteArtists.value.take(4)) queries.add("$fav 인기곡")

        val why = when {
            seedArtist.isNotBlank() -> "$seedArtist 결"
            seedTrack != null -> "지금 곡과 비슷한 결"
            else -> "취향 가수"
        }
        for (query in queries) {
            if (out.size >= count) break
            for (track in find(query, 6)) {
                if (out.size >= count) break
                if (track.videoId in blocked) continue
                if (TasteScoring.avoid(taste[TasteScoring.key(track.artist)])) continue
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
            _lastWhy.value = if (seedArtist.isNotBlank()) {
                "통계 추천 · $seedArtist 이어 듣기"
            } else {
                "통계 추천 · 취향 가수 이어 듣기"
            }
        }
        return out.values.toList()
    }

    // ────────────────────────── 라디오 후보 다루기 ──────────────────────────

    /** 스킵을 계속 넘긴 가수의 곡은 후보에서 빼냅니다. */
    internal fun filterByTaste(
        candidates: List<YouTubeClient.YtTrack>,
        taste: Map<String, ArtistTaste>
    ): List<YouTubeClient.YtTrack> =
        candidates.filter { !TasteScoring.avoid(taste[TasteScoring.key(it.artist)]) }

    /**
     * 라디오 순위 그대로 쓰되, 완청·좋아요가 많은 가수는 앞으로(최대 3슬롯), 스킵이 많은 가수는 뒤로.
     * 점수가 같은 곡끼리는 유튜브 뮤직이 준 순서를 그대로 지킵니다.
     */
    internal fun rankRadio(
        candidates: List<YouTubeClient.YtTrack>,
        count: Int,
        seedArtist: String,
        taste: Map<String, ArtistTaste>
    ): List<Pick> {
        if (candidates.isEmpty() || count <= 0) return emptyList()
        val favorites = settings.favoriteArtists.value

        val scored = ArrayList<Pair<YouTubeClient.YtTrack, Int>>()
        candidates.forEachIndexed { index, track ->
            val t = taste[TasteScoring.key(track.artist)]
            if (TasteScoring.avoid(t)) return@forEachIndexed
            val boost = TasteScoring.boost(t)
            scored.add(track to (index - boost * RADIO_BOOST_STEP))
        }

        val ranked = scored
            .sortedBy { it.second }
            .take(count)
            .map { (track, _) -> Pick(track, radioWhy(track, seedArtist, favorites)) }

        if (ranked.isNotEmpty()) {
            _lastWhy.value = when {
                seedArtist.isNotBlank() -> "유튜브 뮤직 라디오 · $seedArtist 결"
                else -> "유튜브 뮤직 라디오"
            }
        }
        return ranked
    }

    /** 재생 화면에 그대로 띄우는 한 줄 이유. */
    internal fun radioWhy(track: YouTubeClient.YtTrack, seedArtist: String, favorites: List<String>): String {
        val artist = track.artist.trim()
        return when {
            favorites.any { it.equals(artist, true) } -> "$artist · 취향 가수"
            seedArtist.isNotBlank() -> "${seedArtist}와 결이 맞는 다음 곡"
            artist.isNotBlank() -> "$artist 연관 라디오"
            else -> "유튜브 뮤직 연관 라디오"
        }
    }

    /**
     * ✨ AI DJ — 백지에서 찍지 않고, 라디오 후보 목록에서만 고르게 합니다.
     * 후보 번호(n)로만 답하게 해서 없는 곡을 지어내지 못하게 하고, 스킵이 잦은 가수는 프롬프트에서도 빼라고 일러 둡니다.
     */
    private suspend fun aiPickFromRadio(
        seed: TrackEntity,
        candidates: List<YouTubeClient.YtTrack>,
        count: Int,
        taste: Map<String, ArtistTaste>
    ): List<Pick> {
        if (!useAi() || candidates.isEmpty()) return emptyList()
        val pool = candidates.take(AI_RADIO_POOL)
        val list = pool.mapIndexed { i, t -> "${i + 1}. ${t.title} — ${t.artist}" }.joinToString("\n")
        val prompt = buildString {
            appendLine("너는 라디오 DJ야. 지금 곡과, 유튜브 뮤직이 그 곡에 대해 고른 연관 라디오 후보가 있어.")
            appendLine("지금 곡: ${seed.title} — ${seed.artist}")
            appendLine(favoritesLine())
            appendLine(skipLine(taste))
            appendLine()
            appendLine("후보:")
            appendLine(list)
            appendLine()
            appendLine("요청: 위 후보 중에서 지금 곡의 분위기·장르에 이어지고 사용자 취향에 맞는 곡을 ${count}곡 이내로, 들을 순서대로 골라.")
            appendLine("반드시 아래 형식의 JSON 배열만 출력해(설명 금지):")
            appendLine("[{\"n\":1,\"why\":\"한 줄 이유(한국어 14자 이내)\"}]")
            appendLine("규칙: 후보 목록의 번호(n)만 써. 목록에 없는 곡은 절대 만들지 마.")
            appendLine("규칙: 스킵이 잦은 아티스트는 빼고, 취향 가수나 끝까지 들은 가수가 있으면 앞에 둬.")
            appendLine("규칙: why 는 왜 이 곡이 어울리는지 짧게(예: '잔잔한 인디 R&B 결').")
        }
        val reply = askFn(prompt, 700)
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
            val track = pool.getOrNull(item.optInt("n", -1) - 1) ?: continue
            val why = item.optString("why").take(24)
            out.putIfAbsent(track.videoId, Pick(track, why.ifBlank { radioWhy(track, seed.artist, emptyList()) }))
        }
        if (out.isNotEmpty()) _lastWhy.value = "AI DJ · ${seed.artist} 결에서 골랐어요"
        return out.values.toList()
    }

    /** 프롬프트에 넘길 '스킵이 잦은 가수' 한 줄. */
    private fun skipLine(taste: Map<String, ArtistTaste>): String {
        val avoided = taste.values.filter { it.avoid }.map { it.artist }.distinct().take(6)
        val loved = taste.values.filter { it.completes >= 2 || it.likes >= 1 }
            .sortedByDescending { it.score }.map { it.artist }.distinct().take(6)
        return buildString {
            append("스킵이 잦은 가수(빼기): ")
            appendLine(if (avoided.isEmpty()) "(없음)" else avoided.joinToString(", "))
            append("끝까지 자주 듣는 가수(앞에 두기): ")
            append(if (loved.isEmpty()) "(없음)" else loved.joinToString(", "))
        }
    }

    /** 비슷한 아티스트 찾기 */
    suspend fun similarArtists(count: Int = 5): Pair<String?, List<String>> {
        val seed = seedTracks()
        val taste = taste()
        val artist = topArtists(seed, 1, taste).firstOrNull() ?: return null to emptyList()

        if (useAi()) {
            val reply = askFn(
                "$artist 와(과) 비슷한 아티스트 $count 명을 알려줘. " +
                    "유튜버·커버 채널·팬 채널이 아닌 실제 활동 가수만 고르고, " +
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
        for (q in listOf("$artist 비슷한 노래", "$artist 대표곡", "$artist 같은 결")) {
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
     * 시드 아티스트 목록 (v1.0.4 — 스킵·완청 반영).
     *
     * 재생 기록이 적을수록 좋아하는 가수를 앞세워, 기록이 거의 없는 첫 사용자도
     * dailyMix·tasteMix·similarArtists·statsPicks 가 취향 가수로 돌아가게 합니다.
     * 같은 결 안에서도 '끝까지 들은' 가수는 위로, '계속 넘긴' 가수는 아래로(거의 다 넘겼으면 제외) 갑니다.
     */
    internal fun artistsForSeeds(
        seed: List<TrackEntity>,
        favorites: List<String>,
        count: Int,
        taste: Map<String, ArtistTaste> = emptyMap()
    ): List<String> {
        val weights = LinkedHashMap<String, Int>()
        for (t in seed) {
            val name = t.artist.trim().removeSuffix(" - Topic").trim()
            if (name.isBlank() || name.equals("YouTube", true)) continue
            if (TasteScoring.avoid(taste[TasteScoring.key(name)])) continue
            // 재생 1회 = 1, 끝까지 들은 곡 = +2, 30초 안에 넘긴 곡 = -2
            weights[name] = (weights[name] ?: 0) + 1 + t.completeCount * 2 - t.skipCount * 2
        }
        val played = weights.entries
            .filter { it.value > 0 }
            .sortedByDescending { it.value }
            .map { it.key }
            .ifEmpty { weights.keys.toList() }

        val favs = favorites.map { it.trim() }
            .filter { it.isNotBlank() && !TasteScoring.avoid(taste[TasteScoring.key(it)]) }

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

    private fun topArtists(
        seed: List<TrackEntity>,
        count: Int,
        taste: Map<String, ArtistTaste> = emptyMap()
    ): List<String> = artistsForSeeds(seed, settings.favoriteArtists.value, count, taste)

    private fun favoritesLine(): String {
        val favorites = settings.favoriteArtists.value
        return if (favorites.isEmpty()) "사용자가 좋아하는 가수: (아직 없음)" else
            "사용자가 좋아하는 가수: ${favorites.joinToString(", ")}"
    }

    private suspend fun aiPicks(
        seed: List<TrackEntity>,
        count: Int,
        purpose: String,
        taste: Map<String, ArtistTaste> = emptyMap()
    ): List<Pick> {
        if (!useAi()) return emptyList()
        val historyText = if (seed.isEmpty()) {
            "아직 재생 기록이 거의 없음"
        } else {
            seed.take(18).joinToString("\n") { "- ${it.title} — ${it.artist}" }
        }
        val prompt = buildString {
            appendLine("너는 음악 큐레이터야. 아래는 사용자가 최근 들은 곡이야.")
            appendLine(historyText)
            appendLine(favoritesLine())
            appendLine()
            appendLine("요청: $purpose 를 ${count}곡 이내로 추천.")
            appendLine("반드시 아래 형식의 JSON 배열만 출력해(설명 금지):")
            appendLine("[{\"query\":\"유튜브 검색어\",\"title\":\"곡명\",\"artist\":\"아티스트\",\"why\":\"한 줄 이유(한국어 14자 이내)\"}]")
            appendLine("규칙: 이미 들은 곡 제외, 검색어는 '곡명 + 아티스트'처럼 유튜브 뮤직에서 바로 결과가 나올 만큼 구체적으로.")
            appendLine("규칙: 좋아하는 가수나 그와 결이 비슷한 아티스트의 곡을 우선 포함해.")
            appendLine("규칙: 이 앱은 유튜브 뮤직 정식 음원으로만 재생해. 유튜버·커버 채널·팬 채널·가사 영상 이름(예: '웅키', '○○ 커버')을 아티스트로 쓰지 말고 실제 원곡 가수 이름과 공식 곡명만 써.")
            appendLine("규칙: query 에도 유튜버 채널명이나 커버·모음 영상 제목을 넣지 마. 공식 발매된 곡만 추천해.")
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
            _lastWhy.value = "AI DJ · ${topArtists(seed, 1, taste).firstOrNull() ?: "취향"} 기반"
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
            appendLine("규칙: 유튜브 뮤직 정식 음원 기준이야. 유튜버·커버 채널·가사 영상이 아니라 실제 원곡 가수와 공식 곡명만 써.")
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

    private suspend fun statsPicks(
        seed: List<TrackEntity>,
        count: Int,
        taste: Map<String, ArtistTaste> = emptyMap()
    ): List<Pick> {
        val artists = topArtists(seed, 4, taste)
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

        /** 유튜브 뮤직 라디오(RDAMVM)에서 받아 두는 후보 수 */
        internal const val RADIO_POOL = 30

        /** AI 에게 보여 주는 후보 수(프롬프트 길이 제한) */
        internal const val AI_RADIO_POOL = 25

        /** 취향 보정 한 칸이 라디오 순위 몇 칸에 해당하는지 */
        internal const val RADIO_BOOST_STEP = 3

        /** 취향 점수 캐시 유효 시간 */
        private const val TASTE_TTL_MS = 30_000L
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
        Mood("dawn", "🌙", "새벽 감성", listOf("새벽 감성 노래", "late night songs")),
        Mood("drive", "🚗", "드라이브", listOf("드라이브 팝송", "city pop drive")),
        Mood("cafe", "☕", "카페", listOf("카페 재즈", "cafe jazz bossa nova")),
        Mood("workout", "🏃", "운동", listOf("운동할 때 듣는 음악", "workout hip hop")),
        Mood("rain", "🌧", "비 오는 날", listOf("비 오는 날 노래", "rainy day songs")),
        Mood("focus", "🎯", "집중", listOf("공부 집중 음악", "deep focus instrumental")),
        Mood("rock", "🎸", "록", listOf("록 명곡", "classic rock hits")),
        Mood("rnb", "💜", "R&B", listOf("R&B 추천", "k r&b"))
    )

    fun byKey(key: String): Mood? = all.firstOrNull { it.key == key }
}
