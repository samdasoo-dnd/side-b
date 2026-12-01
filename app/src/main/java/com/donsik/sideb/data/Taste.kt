package com.donsik.sideb.data

/**
 * v1.0.4 — 스킵·완청 기록으로 만드는 가수별 취향 점수.
 *
 * 왜 필요한가:
 *  · 재생 횟수만 보면 '넘긴 곡'도 취향으로 세어져서, 홈·라디오가 같은 결의 곡을 계속 물고 늘어집니다.
 *  · 30초 안에 넘긴 횟수([TrackEntity.skipCount])는 감점, 끝까지 들은 횟수([TrackEntity.completeCount])와
 *    좋아요는 가점으로 잡아 같은 결 안에서도 '진짜 좋아하는 쪽'이 앞에 오게 합니다.
 *
 * 안드로이드 의존이 없어 JVM 단위 테스트로 그대로 검증합니다.
 */
data class ArtistTaste(
    val artist: String = "",
    val plays: Int = 0,
    val skips: Int = 0,
    val completes: Int = 0,
    val likes: Int = 0
) {
    /** +면 가점, -면 감점. */
    val score: Int get() = completes * 2 + likes * 3 - skips * 2

    /** 계속 넘겼고 끝까지 들은 적도 좋아요도 없는 가수 — 추천 후보에서 뺍니다. */
    val avoid: Boolean get() = skips >= 3 && completes == 0 && likes == 0
}

object TasteScoring {

    /** 가수 이름 비교용 키. */
    fun key(artist: String): String = artist.trim().removeSuffix(" - Topic").trim().lowercase()

    /**
     * 곡 기록 → 가수별 취향.
     *
     * @param likedIds 좋아요한 곡의 videoId (좋아요 가점용)
     */
    fun fromTracks(
        tracks: List<TrackEntity>,
        likedIds: Set<String> = emptySet()
    ): Map<String, ArtistTaste> {
        val out = LinkedHashMap<String, ArtistTaste>()
        for (t in tracks) {
            val k = key(t.artist)
            if (k.isEmpty() || k == "youtube") continue
            val cur = out[k] ?: ArtistTaste(artist = t.artist.trim().removeSuffix(" - Topic").trim())
            out[k] = cur.copy(
                plays = cur.plays + t.playCount,
                skips = cur.skips + t.skipCount,
                completes = cur.completes + t.completeCount,
                likes = cur.likes + if (t.videoId in likedIds) 1 else 0
            )
        }
        return out
    }

    /** 라디오 순위 보정 — 완청·좋아요는 올리고 스킵은 내립니다(-3 ~ +3). */
    fun boost(taste: ArtistTaste?): Int = taste?.score?.coerceIn(-3, 3) ?: 0

    /** 후보에서 아예 뺄 가수인지. */
    fun avoid(taste: ArtistTaste?): Boolean = taste?.avoid == true
}
