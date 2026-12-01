package com.donsik.sideb.net

import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NpRequest
import org.schabi.newpipe.extractor.downloader.Response as NpResponse
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory

/**
 * NewPipeExtractor 로 유튜브를 직접 다룹니다.
 *
 * InnerTube 를 손으로 호출하던 방식과 달리, 이 라이브러리는
 *  · 서명(signatureCipher) 해독
 *  · n-parameter 해독 (재생 속도 제한 회피)
 *  · 여러 클라이언트(ANDROID/iOS/WEB…) 자동 폴백
 * 을 내장하고 있어, 폰에서 오디오 주소를 가장 안정적으로 얻습니다.
 * 서버 없이 기기 안에서만 동작합니다.
 */
class NewPipeBridge(private val http: OkHttpClient) : AudioExtractor {

    @Volatile
    private var ready = false

    private fun ensureInit(): StreamingService {
        if (!ready) {
            synchronized(this) {
                if (!ready) {
                    NewPipe.init(
                        HttpDownloader(http),
                        Localization("ko", "KR"),
                        ContentCountry("KR")
                    )
                    ready = true
                }
            }
        }
        return ServiceList.YouTube
    }

    @Throws(Exception::class)
    override fun extract(videoId: String): ExtractedAudio {
        val service = ensureInit()
        val info = StreamInfo.getInfo(service, "https://www.youtube.com/watch?v=$videoId")

        val candidates = info.audioStreams
            .filter { it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP || it.deliveryMethod == DeliveryMethod.DASH }
            .filter { it.content.isNotBlank() }
        val best = pickBest(candidates)
            ?: throw IllegalStateException("오디오 스트림 없음(영상일 수 있음)")

        return ExtractedAudio(
            url = best.content,
            mimeType = best.format?.mimeType ?: "audio/mp4",
            itag = best.itag,
            bitrate = best.averageBitrate,
            durationMs = if (info.duration > 0) info.duration * 1000 else 0L,
            title = info.name.orEmpty(),
            uploader = info.uploaderName.orEmpty(),
            source = "NewPipe/${best.itag}"
        )
    }

    /** aac(m4a) 를 우선하고, 같은 종류에서는 평균 비트레이트가 높은 것을 고릅니다. */
    private fun pickBest(streams: List<AudioStream>): AudioStream? {
        if (streams.isEmpty()) return null
        val aac = streams.filter { stream ->
            val mime = stream.format?.mimeType.orEmpty()
            mime.contains("mp4") || mime.contains("m4a")
        }
        val pool = if (aac.isNotEmpty()) aac else streams
        return pool.maxByOrNull { it.averageBitrate.coerceAtLeast(it.bitrate) }
    }

    /** 라이브러리가 이 기기에서 정상 초기화되는지 확인합니다(네트워크 요청 없음). */
    fun warmUp(): Boolean = runCatching { ensureInit(); true }.getOrDefault(false)

    /** 일반 동영상 검색 — 합본·모음은 [TrackFilters] 가 걸러 냅니다. */
    override fun search(query: String, limit: Int): List<YouTubeClient.YtTrack> {
        val service = ensureInit()
        val extractor = service.getSearchExtractor(query)
        extractor.fetchPage()
        return mapItems(extractor.initialPage?.items.orEmpty(), youtubeMusic = false, limit = limit)
    }

    /**
     * YouTube Music '곡(songs)' 검색 (v1.0.3).
     *
     * `music_songs` 필터를 쓰면 결과가 단일 트랙(공식 음원)이고,
     * 아티스트 칸에도 유튜버 채널이 아니라 가수 이름이 들어옵니다.
     */
    override fun searchMusicSongs(query: String, limit: Int): List<YouTubeClient.YtTrack> {
        val service = ensureInit()
        val extractor = service.getSearchExtractor(
            query,
            listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS),
            ""
        )
        extractor.fetchPage()
        return mapItems(extractor.initialPage?.items.orEmpty(), youtubeMusic = true, limit = limit)
    }

    private fun mapItems(
        items: List<org.schabi.newpipe.extractor.InfoItem>,
        youtubeMusic: Boolean,
        limit: Int
    ): List<YouTubeClient.YtTrack> = items.asSequence()
        .filterIsInstance<StreamInfoItem>()
        .mapNotNull { toTrack(it, youtubeMusic) }
        .distinctBy { it.videoId }
        .take(limit)
        .toList()

    private fun toTrack(item: StreamInfoItem, youtubeMusic: Boolean): YouTubeClient.YtTrack? {
        val id = videoIdOf(item.url) ?: return null
        if (id.length != 11) return null

        val rawTitle = item.name.orEmpty()
        val seconds = item.duration
        val durationMs = if (seconds > 0) seconds * 1000 else 0L

        var title = TrackFilters.cleanTitle(rawTitle)
        var artist = TrackFilters.cleanArtist(item.uploaderName.orEmpty())
        if (!youtubeMusic) {
            // 일반 검색은 "IU - 밤편지" 처럼 제목 앞에 가수가 붙어 오기도 합니다.
            TrackFilters.splitArtistFromTitle(rawTitle)?.let { (a, t) ->
                artist = a
                title = t
            }
        }
        if (title.isBlank()) return null
        if (!TrackFilters.accept(title, durationMs, fromMusic = youtubeMusic)) return null

        val thumb = item.thumbnails
            .maxByOrNull { it.height }
            ?.url
            ?: "https://i.ytimg.com/vi/$id/hqdefault.jpg"

        return YouTubeClient.YtTrack(
            videoId = id,
            title = title,
            artist = artist.ifBlank { "YouTube" },
            durationMs = durationMs,
            thumbnailUrl = thumb
        )
    }

    private fun videoIdOf(url: String): String? {
        val id = Regex("[?&]v=([A-Za-z0-9_-]{11})").find(url)?.groupValues?.get(1)
        if (id != null) return id
        return Regex("(?:youtu\\.be|/shorts/)/([A-Za-z0-9_-]{11})").find(url)?.groupValues?.get(1)
    }

    /** NewPipeExtractor 가 쓰는 HTTP 다운로더 (OkHttp 기반). */
    private class HttpDownloader(private val client: OkHttpClient) : Downloader() {

        override fun execute(request: NpRequest): NpResponse {
            val method = request.httpMethod().uppercase()
            val data = request.dataToSend()
            val body = when {
                data != null -> data.toRequestBody(null)
                method == "POST" || method == "PUT" -> ByteArray(0).toRequestBody(null)
                else -> null
            }
            val builder = Request.Builder().url(request.url()).method(method, body)
            request.headers()?.forEach { (name, values) ->
                values?.forEach { value -> builder.addHeader(name, value) }
            }
            client.newCall(builder.build()).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (response.code == 429) {
                    throw ReCaptchaException("rate limited by YouTube", request.url())
                }
                return NpResponse(
                    response.code,
                    response.message,
                    response.headers.toMultimap(),
                    text,
                    request.url()
                )
            }
        }
    }

    companion object {
        private const val TAG = "SideB/NewPipe"

        fun log(error: Throwable) {
            android.util.Log.w(TAG, "추출 실패: ${error.javaClass.simpleName}: ${error.message}")
        }
    }
}
