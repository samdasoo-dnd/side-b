package com.donsik.sideb

import android.app.Application
import com.donsik.sideb.net.AudioExtractor
import com.donsik.sideb.net.ExtractedAudio
import com.donsik.sideb.net.ExtractionErrors
import com.donsik.sideb.net.YouTubeClient
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 재생이 안 될 때 "왜" 안 되는지가 화면까지 전달되는지 검증합니다.
 * 네트워크는 가짜 응답(Interceptor)으로 대신합니다.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class YouTubeResolveTest {

    private class FakeExtractor(
        private val audio: ExtractedAudio? = null,
        private val error: Throwable? = null
    ) : AudioExtractor {
        override fun extract(videoId: String): ExtractedAudio {
            if (error != null) throw error
            return audio ?: error("fake")
        }

        override fun search(query: String, limit: Int): List<YouTubeClient.YtTrack> = emptyList()
    }

    /** InnerTube 응답을 흉내 내는 HTTP 클라이언트 — 본문/코드를 그대로 돌려줍니다. */
    private fun cannedClient(code: Int, body: String): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("canned")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

    @Test
    fun extractorStreamIsUsedFirst() = runBlocking {
        val client = YouTubeClient(
            http = cannedClient(500, "{}"),
            extractor = FakeExtractor(
                ExtractedAudio(
                    url = "https://rr1---sn-example.googlevideo.com/videoplayback?itag=140",
                    mimeType = "audio/mp4",
                    itag = 140,
                    bitrate = 128,
                    source = "NewPipe/140"
                )
            )
        )
        val stream = client.resolveAudio("dQw4w9WgXcQ")
        assertEquals("NewPipe/140", stream.client)
        assertEquals("audio/mp4", stream.mimeType)
        assertTrue(stream.url.contains("itag=140"))
    }

    @Test
    fun cachedStreamIsReused() = runBlocking {
        var calls = 0
        val extractor = object : AudioExtractor {
            override fun extract(videoId: String): ExtractedAudio {
                calls++
                return ExtractedAudio("https://example.com/a.m4a", "audio/mp4", 140, 128, source = "NewPipe/140")
            }

            override fun search(query: String, limit: Int) = emptyList<YouTubeClient.YtTrack>()
        }
        val client = YouTubeClient(http = cannedClient(500, "{}"), extractor = extractor)
        client.resolveAudio("dQw4w9WgXcQ")
        client.resolveAudio("dQw4w9WgXcQ")
        assertEquals(1, calls)
    }

    @Test
    fun botCheckFailureExplainsItself() = runBlocking {
        val client = YouTubeClient(
            http = cannedClient(
                200,
                """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"로그인하여 봇이 아님을 확인하세요."}}"""
            ),
            extractor = FakeExtractor(error = SignInConfirmNotBotException())
        )
        try {
            client.resolveAudio("dQw4w9WgXcQ")
            fail("실패해야 하는데 스트림을 돌려줬습니다")
        } catch (e: YouTubeClient.StreamException) {
            assertTrue("사유: ${e.message}", e.message!!.contains("봇 확인"))
            assertTrue("상세: ${e.detailText}", e.detailText.contains("추출기"))
        }
    }

    @Test
    fun privateVideoFailureKeepsReason() = runBlocking {
        val client = YouTubeClient(
            http = cannedClient(200, """{"playabilityStatus":{"status":"ERROR","reason":"비공개 동영상입니다"}}"""),
            extractor = FakeExtractor(error = PrivateContentException())
        )
        try {
            client.resolveAudio("dQw4w9WgXcQ")
            fail("실패해야 합니다")
        } catch (e: YouTubeClient.StreamException) {
            assertTrue("사유: ${e.message}", e.message!!.contains("비공개"))
        }
    }

    @Test
    fun extractionErrorsAreTranslatedToKorean() {
        assertEquals(
            "유튜브가 이 네트워크에서 봇 확인(로그인)을 요구했습니다",
            ExtractionErrors.reasonFor(SignInConfirmNotBotException())
        )
        assertEquals("비공개 영상입니다", ExtractionErrors.reasonFor(PrivateContentException()))
        assertTrue(
            ExtractionErrors.reasonFor(java.net.UnknownHostException("api.youtube.com"))
                .contains("인터넷 연결")
        )
    }

    // 이름이 곧 분류 기준입니다(NewPipeExtractor 예외 클래스 이름과 동일).
    private class SignInConfirmNotBotException : Exception("Sign in to confirm you're not a bot")
    private class PrivateContentException : Exception("private")

    @Test
    fun newPipeLibraryLoadsOnAndroid() {
        // NewPipeExtractor 와 전이 의존성(jsoup·rhino·protobuf)이 이 환경에서 실제로 로드되는지 확인
        val ok = com.donsik.sideb.net.NewPipeBridge(okhttp3.OkHttpClient()).warmUp()
        assertTrue("NewPipeExtractor 초기화 실패", ok)
    }
}
