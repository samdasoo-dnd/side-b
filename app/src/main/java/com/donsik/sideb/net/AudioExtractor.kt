package com.donsik.sideb.net

/** 추출된 오디오 스트림 한 개. */
data class ExtractedAudio(
    val url: String,
    val mimeType: String,
    val itag: Int = 0,
    val bitrate: Int = 0,
    val durationMs: Long = 0L,
    val title: String = "",
    val uploader: String = "",
    val source: String = "?"
)

/**
 * 유튜브 오디오 추출기 인터페이스.
 * 실제 구현은 [NewPipeBridge] 이고, 테스트에서는 가짜 구현을 넣어 재생 흐름을 검증합니다.
 */
interface AudioExtractor {
    @Throws(Exception::class)
    fun extract(videoId: String): ExtractedAudio

    @Throws(Exception::class)
    fun search(query: String, limit: Int): List<YouTubeClient.YtTrack>

    /**
     * YouTube Music '곡(songs)' 검색 (v1.0.3).
     *
     * 아티스트(가수) 이름과 단일 트랙만 돌려주는 경로입니다.
     * 지원하지 않는 구현(테스트용 가짜 추출기 등)은 null 을 돌려주어
     * [YouTubeClient] 가 다음 폴백(WEB_REMIX → 일반 검색)으로 넘어가게 합니다.
     */
    @Throws(Exception::class)
    fun searchMusicSongs(query: String, limit: Int): List<YouTubeClient.YtTrack>? = null
}

/** 추출 실패 원인을 사용자가 읽을 수 있는 한국어 문장으로 바꿉니다. */
object ExtractionErrors {
    fun reasonFor(error: Throwable): String {
        var e: Throwable? = error
        var depth = 0
        while (e != null && depth < 10) {
            val name = e.javaClass.simpleName
            val message = e.message.orEmpty()
            when {
                name.contains("SignInConfirmNotBot") || name.contains("ReCaptcha") ||
                    message.contains("confirm you're not a bot") || message.contains("봇이 아님") ->
                    return "유튜브가 이 네트워크에서 봇 확인(로그인)을 요구했습니다"
                name.contains("AgeRestricted") -> return "연령 제한 영상이라 재생할 수 없습니다"
                name.contains("GeographicRestriction") || name.contains("UnsupportedContentInCountry") ->
                    return "이 지역에서는 재생할 수 없는 영상입니다"
                name.contains("PrivateContent") -> return "비공개 영상입니다"
                name.contains("PaidContent") || name.contains("PremiumContent") ->
                    return "유료 전용 영상이라 재생할 수 없습니다"
                name.contains("AccountTerminated") -> return "삭제된 계정의 영상입니다"
                name.contains("ContentNotAvailable") || name.contains("ContentNotSupported") ->
                    return "유튜브에서 재생할 수 없는 영상입니다"
                name.contains("HttpResponseException") || name.contains("ResponseCodeException") ||
                    name.contains("HttpDataSource") -> return "유튜브 응답 오류(${message.ifBlank { name }})"
                e is java.net.SocketTimeoutException -> return "네트워크 응답이 느립니다(시간 초과)"
                e is java.net.UnknownHostException -> return "인터넷 연결을 확인해 주세요(DNS 실패)"
                e is java.io.IOException -> return "네트워크 오류: ${message.ifBlank { name }}"
            }
            e = e.cause
            depth++
        }
        return error.message ?: error.javaClass.simpleName
    }
}

/** 추출기가 없을 때(테스트·비활성) 쓰는 빈 구현. */
object NoAudioExtractor : AudioExtractor {
    override fun extract(videoId: String): ExtractedAudio =
        throw IllegalStateException("추출기가 설정되지 않았습니다")

    override fun search(query: String, limit: Int): List<YouTubeClient.YtTrack> = emptyList()
}
