package com.donsik.sideb.data

import android.util.Log
import com.donsik.sideb.net.TrackFilters
import com.donsik.sideb.net.YouTubeClient

/**
 * v1.0.4 — 유튜브 뮤직 100% 전환에 맞춰 **기존 기록을 한 번 정리**합니다.
 *
 * v1.0.1~v1.0.3 에는 일반 유튜브 동영상 검색 결과도 DB(`tracks`·`history`)에 들어갔습니다.
 * 그래서 홈의 '이어 듣기'·'최근 들은 음악 기반 추천'·'비슷한 아티스트'가
 * 유튜버 이름(예: `웅키`)을 기준으로 돌아갔습니다.
 *
 * 정리 방식:
 *  1. 최근 들은 곡·좋아요 곡 중 [TrackFilters.isLegacyGeneralVideo] 에 걸리는 것만 골라
 *  2. 유튜브 뮤직에서 같은 곡을 다시 찾아 정식 `title`·`artist`·정사각형 `thumbnailUrl` 로 **그 자리에서 갱신**
 *     (videoId·좋아요·재생 수·플레이리스트는 그대로 남습니다)
 *  3. 유튜브 뮤직에 없는 순수 유튜버 영상은 **재생 기록에서 지우고**(추천 시드에서 빠짐),
 *     좋아요·플레이리스트에 든 곡이 아니면 곡 행까지 지웁니다.
 *
 * 네트워크 때문에 판단하지 못한 곡은 지우지 않고 `aborted` 로 보고합니다.
 * 부르는 쪽은 `aborted` 일 때 마이그레이션 완료 표시를 하지 않고 다음 실행에서 다시 시도합니다.
 */
class LibraryCleaner(
    private val repo: MusicRepository,
    private val search: suspend (String, Int) -> List<YouTubeClient.YtTrack>
) {

    data class Result(
        /** 검사를 위해 훑은 곡 수(정리 대상이었던 곡) */
        val scanned: Int = 0,
        /** 유튜브 뮤직 정식 곡으로 갱신한 곡 수 */
        val refreshed: Int = 0,
        /** 기록에서 지운(또는 곡 행까지 지운) 곡 수 */
        val removed: Int = 0,
        /** 지울 수 없어 남겨 둔 좋아요·플레이리스트 곡 수 */
        val kept: Int = 0,
        /** 네트워크 실패로 판단하지 못한 곡 수 */
        val unknown: Int = 0
    ) {
        /** 검색이 막혀 일부 곡을 판단하지 못했습니다 — 다음 실행에서 다시 시도해야 합니다. */
        val aborted: Boolean get() = unknown > 0

        val changed: Boolean get() = refreshed > 0 || removed > 0
    }

    private class Lookup(val match: YouTubeClient.YtTrack?, val failed: Boolean)

    suspend fun run(limit: Int = 60): Result {
        val liked = runCatching { repo.likedTracksNow(limit) }.getOrDefault(emptyList())
        val recent = runCatching { repo.recentTracksNow(limit) }.getOrDefault(emptyList())
        val likedIds = liked.map { it.videoId }.toSet()
        val candidates = (liked + recent)
            .distinctBy { it.videoId }
            .filter { TrackFilters.isLegacyGeneralVideo(it.title, it.artist, it.thumbnailUrl) }

        if (candidates.isEmpty()) return Result()

        var refreshed = 0
        var removed = 0
        var kept = 0
        var unknown = 0

        for (track in candidates) {
            val lookup = findOfficial(track)
            val match = lookup.match
            if (match != null) {
                runCatching {
                    repo.rememberTracks(
                        listOf(
                            track.copy(
                                title = match.title,
                                artist = match.artist,
                                durationMs = if (match.durationMs > 0) match.durationMs else track.durationMs,
                                thumbnailUrl = match.thumbnailUrl.ifBlank { track.thumbnailUrl }
                            )
                        )
                    )
                }.onFailure { Log.w(TAG, "refresh failed for ${track.videoId}: ${it.message}") }
                    .onSuccess { refreshed++ }
                continue
            }
            if (lookup.failed) {
                // 검색이 막혀 '유튜브 뮤직에 없다'고 단정할 수 없습니다 — 기록을 건드리지 않습니다.
                unknown++
                continue
            }

            // 유튜브 뮤직에 정식 곡이 없습니다 → 추천 시드·이어 듣기에서만 걷어 냅니다.
            runCatching { repo.forgetFromRecent(track.videoId) }
                .onFailure { Log.w(TAG, "forget history failed for ${track.videoId}: ${it.message}") }
            removed++
            val keep = track.videoId in likedIds || runCatching { repo.isInAnyPlaylist(track.videoId) }
                .getOrDefault(false)
            if (keep) {
                kept++
            } else {
                runCatching { repo.forgetTrack(track.videoId) }
                    .onFailure { Log.w(TAG, "delete failed for ${track.videoId}: ${it.message}") }
            }
        }

        if (refreshed > 0 || removed > 0) {
            runCatching { repo.clearCache() }
        }
        return Result(
            scanned = candidates.size,
            refreshed = refreshed,
            removed = removed,
            kept = kept,
            unknown = unknown
        )
    }

    // ────────────────────────── 매칭 ──────────────────────────

    private suspend fun findOfficial(track: TrackEntity): Lookup {
        var failed = false
        for (query in queriesFor(track)) {
            val results = runCatching { search(query, 5) }.getOrElse {
                Log.w(TAG, "search failed for '$query': ${it.message}")
                failed = true
                emptyList()
            }
            if (results.isEmpty()) continue
            bestMatch(track, results)?.let { return Lookup(it, failed) }
        }
        return Lookup(null, failed)
    }

    /** 유튜브 뮤직에서 다시 찾을 검색어 — '가수 + 곡명' → '곡명' 순서. */
    internal fun queriesFor(track: TrackEntity): List<String> {
        val stripped = TrackFilters.stripLeadingTags(TrackFilters.cleanTitle(track.title))
        val artist = TrackFilters.cleanArtist(track.artist)
        val out = LinkedHashSet<String>()
        if (artist.isNotBlank() && !artist.equals("YouTube", true)) out.add("$artist $stripped")
        if (stripped.isNotBlank()) out.add(stripped)
        // "Oasis - Live Forever" 처럼 제목 안에 가수가 붙은 경우
        TrackFilters.splitArtistFromTitle(stripped)?.let { (a, t) ->
            if (a.isNotBlank() && t.isNotBlank()) {
                out.add("$a $t")
                out.add(t)
            }
        }
        return out.map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotBlank() }
            .take(4)
    }

    /** 제목이 겹치는 결과 중 가수까지 맞는 것을 고릅니다. 제목이 안 겹치면 쓰지 않습니다. */
    internal fun bestMatch(
        track: TrackEntity,
        results: List<YouTubeClient.YtTrack>
    ): YouTubeClient.YtTrack? {
        // 앞의 대괄호 태그("[굿 윌 헌팅]")를 빼고 비교합니다.
        val wantTitle = norm(TrackFilters.stripLeadingTags(TrackFilters.cleanTitle(track.title)))
        if (wantTitle.isEmpty()) return null
        val wantArtist = norm(TrackFilters.cleanArtist(track.artist))

        var best: YouTubeClient.YtTrack? = null
        var bestScore = 0
        for (r in results) {
            val title = norm(r.title)
            if (title.isEmpty()) continue
            var score = when {
                title == wantTitle -> 3
                minOf(title.length, wantTitle.length) >= 2 &&
                    (title.contains(wantTitle) || wantTitle.contains(title)) -> 2
                else -> 0
            }
            if (score == 0) continue
            val artist = norm(r.artist)
            if (wantArtist.isNotEmpty() && artist.contains(wantArtist)) score += 2
            if (score > bestScore) {
                bestScore = score
                best = r
            }
        }
        return best
    }

    private fun norm(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }

    companion object {
        private const val TAG = "SideB/LibraryCleaner"
    }
}
