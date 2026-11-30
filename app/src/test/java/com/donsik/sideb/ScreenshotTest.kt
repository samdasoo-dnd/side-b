package com.donsik.sideb

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.donsik.sideb.data.GeminiUsage
import com.donsik.sideb.data.TrackEntity
import com.donsik.sideb.net.YouTubeClient
import com.donsik.sideb.player.NowPlaying
import com.donsik.sideb.player.PlaybackFailure
import com.donsik.sideb.rec.HomeSection
import com.donsik.sideb.rec.Pick
import com.donsik.sideb.rec.RecMode
import com.donsik.sideb.rec.SimilarArtist
import com.donsik.sideb.ui.ArtistPickerContent
import com.donsik.sideb.ui.HomeScreenContent
import com.donsik.sideb.ui.HomeUiState
import com.donsik.sideb.ui.Palette
import com.donsik.sideb.ui.PlayerScreenContent
import com.donsik.sideb.ui.SectionUi
import com.donsik.sideb.ui.SideBTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * 실제 Compose 화면을 JVM(Robolectric, 네이티브 그래픽)에서 그려 PNG 로 남깁니다.
 * 에뮬레이터 없이 재생 화면/홈 화면의 레이아웃·폰트·색이 깨지지 않는지 확인하는 용도.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi", application = Application::class)
class ScreenshotTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun art(): ImageBitmap {
        val stream = javaClass.classLoader!!.getResourceAsStream("art.png")
            ?: error("art.png 없음")
        return BitmapFactory.decodeStream(stream).asImageBitmap()
    }

    private fun capture(name: String) {
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val w = if (view.width > 0) view.width else 1233
        val h = if (view.height > 0) view.height else 2673
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        view.draw(canvas)
        val dir = File("build/screenshots")
        dir.mkdirs()
        val file = File(dir, "$name.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SCREENSHOT ${file.absolutePath} ${bitmap.width}x${bitmap.height}")
    }

    private fun yt(id: String, title: String, artist: String) = YouTubeClient.YtTrack(
        videoId = id,
        title = title,
        artist = artist,
        durationMs = 214_000,
        thumbnailUrl = ""
    )

    @Test
    fun playerScreen() {
        val art = art()
        rule.setContent {
            SideBTheme {
                Box(Modifier.fillMaxSize().background(Palette.BgDeep)) {
                    PlayerScreenContent(
                        now = NowPlaying(
                            videoId = "dQw4w9WgXcQ",
                            title = "Neon Highway",
                            artist = "The Midnight Riders",
                            artwork = "",
                            durationMs = 252_000,
                            positionMs = 94_000,
                            isPlaying = true,
                            index = 2,
                            queueSize = 12
                        ),
                        liked = true,
                        mode = RecMode.AI,
                        usage = GeminiUsage(minuteCount = 3, dayCount = 126),
                        why = "AI DJ · 새벽 드라이브 감성으로 골랐어요",
                        hasKey = true,
                        previewArtwork = art
                    )
                }
            }
        }
        capture("player")
    }

    @Test
    fun playerScreenStatsMode() {
        val art = art()
        rule.setContent {
            SideBTheme {
                Box(Modifier.fillMaxSize().background(Palette.BgDeep)) {
                    PlayerScreenContent(
                        now = NowPlaying(
                            videoId = "abc12345678",
                            title = "퇴근길 카세트",
                            artist = "Various Artists",
                            durationMs = 198_000,
                            positionMs = 12_000,
                            isPlaying = false,
                            index = 0,
                            queueSize = 8
                        ),
                        liked = false,
                        mode = RecMode.STATS,
                        usage = GeminiUsage(dayCount = 1500),
                        why = null,
                        hasKey = false,
                        previewArtwork = art
                    )
                }
            }
        }
        capture("player-stats")
    }

    @Test
    fun playerScreenError() {
        val art = art()
        rule.setContent {
            SideBTheme {
                Box(Modifier.fillMaxSize().background(Palette.BgDeep)) {
                    PlayerScreenContent(
                        now = NowPlaying(
                            videoId = "EjMTw4xLcBI",
                            title = "밤편지",
                            artist = "아이유",
                            durationMs = 254_000,
                            positionMs = 0,
                            isPlaying = false,
                            index = 0,
                            queueSize = 5
                        ),
                        liked = false,
                        mode = RecMode.STATS,
                        usage = GeminiUsage(),
                        why = null,
                        hasKey = false,
                        previewArtwork = art,
                        playbackError = PlaybackFailure(
                            title = "밤편지",
                            videoId = "EjMTw4xLcBI",
                            reason = "유튜브가 이 네트워크에서 봇 확인(로그인)을 요구했습니다",
                            details = listOf("IO_BAD_HTTP_STATUS", "추출기: 봇 확인 요구")
                        )
                    )
                }
            }
        }
        capture("player-error")
    }

    @Test
    fun tapeSwapAnimation() {
        // 곡이 바뀔 때 테이프가 빠지고(1) → 아래에서 올라와(−0.62) → 장착(0) 되는 세 장면
        val art = art()
        val slideState = androidx.compose.runtime.mutableStateOf(1.0f)
        rule.setContent {
            SideBTheme {
                Box(Modifier.fillMaxSize().background(Palette.BgDeep)) {
                    PlayerScreenContent(
                        now = NowPlaying(
                            videoId = "tapeSwapDemo",
                            title = "Neon Highway",
                            artist = "The Midnight Riders",
                            durationMs = 252_000,
                            positionMs = 94_000,
                            isPlaying = true,
                            index = 2,
                            queueSize = 12
                        ),
                        liked = true,
                        mode = RecMode.AI,
                        usage = GeminiUsage(minuteCount = 3, dayCount = 126),
                        why = "AI DJ · 새벽 드라이브 감성으로 골랐어요",
                        hasKey = true,
                        previewArtwork = art,
                        previewSlide = slideState.value
                    )
                }
            }
        }
        capture("anim-eject")
        slideState.value = -0.62f
        capture("anim-insert")
        slideState.value = 0f
        capture("anim-seated")
    }

    @Test
    fun artistOnboardingEmpty() {
        rule.setContent {
            SideBTheme {
                Box(Modifier.fillMaxSize().background(Palette.BgDeep)) {
                    ArtistPickerContent(selected = emptyList(), input = "", afterKey = false)
                }
            }
        }
        capture("onboarding-empty")
    }

    @Test
    fun artistOnboardingSelected() {
        rule.setContent {
            SideBTheme {
                Box(Modifier.fillMaxSize().background(Palette.BgDeep)) {
                    ArtistPickerContent(
                        selected = listOf("아이유", "데이식스", "검정치마", "윤하"),
                        input = "",
                        afterKey = true
                    )
                }
            }
        }
        capture("onboarding-selected")
    }

    @Test
    fun homeScreen() {
        val art = art()
        val picks = listOf(
            Pick(yt("aaaaaaaaaaa", "Midnight City Lights", "Neon Coast"), "새벽 감성"),
            Pick(yt("bbbbbbbbbbb", "테이프 사이드 B", "도니"), "자주 듣는 아티스트"),
            Pick(yt("ccccccccccc", "Sunset Boulevard", "Kaze no Ongaku"), "AI DJ"),
            Pick(yt("ddddddddddd", "198X", "Retro Wave"), "이번 주 인기"),
            Pick(yt("eeeeeeeeeee", "카세트 데크", "Side B Trio"), "")
        )
        val recent = listOf(
            TrackEntity("f1f1f1f1f1f", "Night Drive", "The Midnight Riders", 214_000, "", addedAt = 1L),
            TrackEntity("f2f2f2f2f2f", "퇴근길 카세트", "Various Artists", 198_000, "", addedAt = 2L),
            TrackEntity("f3f3f3f3f3f", "Sunset Melody", "Kaze no Ongaku", 240_000, "", addedAt = 3L)
        )
        val state = HomeUiState(
            recent = recent,
            mode = RecMode.AI,
            currentVideoId = "f1f1f1f1f1f",
            favorites = listOf("아이유", "데이식스"),
            daily = SectionUi(section = HomeSection("daily", "최근 들은 음악 기반 추천", "AI DJ · 새벽 감성", picks)),
            taste = SectionUi(section = HomeSection("taste", "이번 주 취향 신곡", "취향은 그대로, 곡은 새로", picks.take(4))),
            newReleases = SectionUi(section = HomeSection("new", "이번 주 신곡", "애플 뮤직 공개 피드 · 5곡", picks.take(3))),
            similarSeed = "The Midnight Riders",
            similar = listOf(
                SimilarArtist("Neon Coast", picks.take(2)),
                SimilarArtist("Kaze no Ongaku", picks.take(3)),
                SimilarArtist("Retro Wave", picks.take(1))
            ),
            selectedMood = null
        )
        rule.setContent {
            SideBTheme {
                Box(Modifier.fillMaxSize().background(Palette.BgDeep)) {
                    HomeScreenContent(state = state, previewArtwork = art)
                }
            }
        }
        capture("home")
    }
}
