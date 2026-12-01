package com.donsik.sideb

import com.donsik.sideb.data.ArtistTaste
import com.donsik.sideb.data.TasteScoring
import com.donsik.sideb.data.TrackEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.0.4 — 스킵 / 완청 / 좋아요로 만드는 가수별 취향 점수. */
class TasteScoringTest {

    private fun track(
        id: String,
        artist: String,
        play: Int = 0,
        skip: Int = 0,
        complete: Int = 0
    ) = TrackEntity(
        videoId = id,
        title = "곡$id",
        artist = artist,
        durationMs = 200_000,
        playCount = play,
        skipCount = skip,
        completeCount = complete
    )

    @Test
    fun countersAreSummedPerArtist() {
        val map = TasteScoring.fromTracks(
            listOf(
                track("a1", "HYBS", play = 2, skip = 1, complete = 1),
                track("a2", "HYBS - Topic", play = 1, complete = 1),
                track("b1", "WIM", play = 1, skip = 2)
            ),
            likedIds = setOf("a2")
        )

        val hybs = map.getValue(TasteScoring.key("HYBS"))
        assertEquals("'HYBS - Topic' 도 같은 가수", 3, hybs.plays)
        assertEquals(1, hybs.skips)
        assertEquals(2, hybs.completes)
        assertEquals(1, hybs.likes)

        val wim = map.getValue(TasteScoring.key("WIM"))
        assertEquals(2, wim.skips)
        assertEquals(0, wim.completes)
    }

    @Test
    fun repeatedSkipsWithoutCompletesAreAvoided() {
        val hated = ArtistTaste(artist = "넘긴가수", plays = 3, skips = 3, completes = 0)
        val okay = ArtistTaste(artist = "보통가수", plays = 3, skips = 2, completes = 1)
        val loved = ArtistTaste(artist = "좋아가수", plays = 3, skips = 0, completes = 2)

        assertTrue(TasteScoring.avoid(hated))
        assertFalse("완청이 있으면 피하지 않습니다", TasteScoring.avoid(okay))
        assertFalse(TasteScoring.avoid(loved))
        assertEquals("스킵은 감점", -3, TasteScoring.boost(hated))
        assertTrue("완청·좋아요는 가점", TasteScoring.boost(loved) > 0)
        assertEquals("좋아요는 완청보다 큰 가점", 3, TasteScoring.boost(ArtistTaste(likes = 1)))
        assertEquals("기록이 없으면 0", 0, TasteScoring.boost(null))
    }

    @Test
    fun blankOrYoutubeArtistsAreIgnored() {
        val map = TasteScoring.fromTracks(
            listOf(
                track("x1", ""),
                track("x2", "YouTube"),
                track("x3", "IU")
            )
        )
        assertEquals(1, map.size)
        assertTrue(map.containsKey("iu"))
    }
}
