package com.donsik.sideb.net

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * 유튜브 검색 + 오디오 스트림 추출.
 *
 * 재생은 웹 플레이어를 띄우지 않고, 오디오 스트림 주소만 받아
 * Media3 ExoPlayer 로 재생합니다(광고·영상 UI 없음).
 *
 * 스트림 주소 추출 순서:
 *  1) NewPipeExtractor — 서명(signatureCipher)·n-param 해독과 클라이언트 폴백 내장 (1순위)
 *  2) InnerTube 직접 호출 — ANDROID_VR → IOS → ANDROID
 * 모두 실패하면 실패 사유를 모아 [StreamException] 으로 던져 화면에 그대로 보여 줍니다.
 */
class YouTubeClient(
    private val http: OkHttpClient = defaultClient(),
    extractor: AudioExtractor? = null
) {

    /** 1순위 추출기 — 기본값은 NewPipeExtractor(서명·n-param 해독 내장). 테스트에서는 가짜 구현을 넣습니다. */
    private val extractor: AudioExtractor = extractor ?: NewPipeBridge(http)

    data class YtTrack(
        val videoId: String,
        val title: String,
        val artist: String,
        val durationMs: Long,
        val thumbnailUrl: String
    )

    data class ResolvedStream(
        val videoId: String,
        val url: String,
        val expiresAt: Long,
        val mimeType: String,
        val client: String
    )

    class StreamException(
        message: String,
        val details: List<String> = emptyList()
    ) : Exception(message) {
        val detailText: String get() = details.joinToString(" · ")
    }

    private val resolved = ConcurrentHashMap<String, ResolvedStream>()
    private val visitorMutex = Mutex()

    @Volatile
    private var visitorData: String = ""

    // ────────────────────────── 검색 ──────────────────────────

    suspend fun search(query: String, limit: Int = 15): List<YtTrack> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val body = JSONObject().apply {
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "WEB")
                    put("clientVersion", WEB_VERSION)
                    put("hl", "ko")
                    put("gl", "KR")
                })
            })
            put("query", trimmed)
            // "동영상" 필터 — 재생 가능한 곡만
            put("params", "EgIQAQ%3D%3D")
        }

        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
            .header("Content-Type", "application/json")
            .header("User-Agent", WEB_UA)
            .header("X-YouTube-Client-Name", "1")
            .header("X-YouTube-Client-Version", WEB_VERSION)
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .post(body.toString().toRequestBody(JSON))
            .build()

        val primary = runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "search HTTP ${response.code} for $trimmed")
                    return@use emptyList()
                }
                val text = response.body?.string().orEmpty()
                if (text.isBlank()) return@use emptyList()
                parseSearch(JSONObject(text), limit)
            }
        }.getOrElse {
            Log.w(TAG, "search failed for $trimmed: ${it.message}")
            emptyList()
        }
        if (primary.isNotEmpty()) return@withContext primary

        // InnerTube 검색이 막힐 때(봇 확인 등)는 NewPipe 검색으로 한 번 더
        runCatching { extractor.search(trimmed, limit) }
            .onFailure { Log.w(TAG, "NewPipe search failed: ${it.message}") }
            .getOrDefault(emptyList())
    }

    private fun parseSearch(root: JSONObject, limit: Int): List<YtTrack> {
        val out = ArrayList<YtTrack>()
        val seen = HashSet<String>()
        collectVideos(root, out, seen)
        return out.asSequence()
            .filter { it.videoId.length == 11 }
            .filter { it.durationMs == 0L || it.durationMs <= 90L * 60_000 }
            .take(limit)
            .toList()
    }

    private fun collectVideos(node: Any?, out: MutableList<YtTrack>, seen: MutableSet<String>) {
        when (node) {
            is JSONObject -> {
                for (key in VIDEO_RENDERER_KEYS) {
                    val renderer = node.optJSONObject(key) ?: continue
                    parseVideoRenderer(renderer)?.let { if (seen.add(it.videoId)) out.add(it) }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val child = node.opt(keys.next())
                    if (child is JSONObject || child is JSONArray) collectVideos(child, out, seen)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) collectVideos(node.opt(i), out, seen)
            }
        }
    }

    private fun parseVideoRenderer(v: JSONObject): YtTrack? {
        val id = v.optString("videoId")
        if (id.length != 11) return null

        val title = v.optJSONObject("title")?.let { runsText(it) }
            ?: v.optString("headline", "")
        if (title.isBlank()) return null

        val artist = v.optJSONObject("ownerText")?.let { runsText(it) }
            ?: v.optJSONObject("longBylineText")?.let { runsText(it) }
            ?: v.optJSONObject("shortBylineText")?.let { runsText(it) }
            ?: "YouTube"

        val durationMs = parseLength(v.optJSONObject("lengthText")?.optString("simpleText"))

        val thumb = v.optJSONObject("thumbnail")
            ?.optJSONArray("thumbnails")
            ?.let { arr -> if (arr.length() > 0) arr.optJSONObject(arr.length() - 1)?.optString("url") else null }
            ?: ""

        return YtTrack(
            videoId = id,
            title = title.replace(Regex("\\s+"), " ").trim(),
            artist = artist.replace(Regex("\\s+"), " ").trim(),
            durationMs = durationMs,
            thumbnailUrl = thumb.ifBlank { "https://i.ytimg.com/vi/$id/hqdefault.jpg" }
        )
    }

    private fun runsText(obj: JSONObject): String {
        obj.optJSONArray("runs")?.let { runs ->
            val sb = StringBuilder()
            for (i in 0 until runs.length()) sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
            if (sb.isNotBlank()) return sb.toString()
        }
        return obj.optString("simpleText", "")
    }

    private fun parseLength(text: String?): Long {
        if (text.isNullOrBlank()) return 0L
        val parts = text.split(":")
        return runCatching {
            var ms = 0L
            for (p in parts) ms = ms * 60 + p.trim().toLong()
            ms * 1000
        }.getOrDefault(0L)
    }

    // ────────────────────────── 오디오 스트림 추출 ──────────────────────────

    suspend fun resolveAudio(videoId: String, forceRefresh: Boolean = false): ResolvedStream =
        withContext(Dispatchers.IO) {
            val cached = resolved[videoId]
            if (!forceRefresh && cached != null && cached.expiresAt > System.currentTimeMillis() + 60_000) {
                return@withContext cached
            }

            val failures = ArrayList<String>()

            // ── 1순위: NewPipeExtractor ─────────────────────────────
            runCatching { extractor.extract(videoId) }.fold(
                onSuccess = { audio ->
                    val stream = ResolvedStream(
                        videoId = videoId,
                        url = audio.url,
                        expiresAt = System.currentTimeMillis() + 20 * 60_000,
                        mimeType = audio.mimeType,
                        client = audio.source
                    )
                    resolved[videoId] = stream
                    Log.i(TAG, "$videoId → ${audio.source} itag=${audio.itag} ${audio.bitrate}kbps")
                    return@withContext stream
                },
                onFailure = {
                    NewPipeBridge.log(it)
                    failures.add("추출기: " + ExtractionErrors.reasonFor(it))
                }
            )

            // ── 2순위: InnerTube 직접 호출(클라이언트 폴백) ─────────────
            var lastError = "스트림 주소를 찾지 못했습니다"
            var sawLoginRequired = false
            for (variant in VARIANTS) {
                var attempts = 0
                while (attempts < 2) {
                    attempts++
                    val outcome = tryPlayer(videoId, variant)
                    when {
                        outcome.stream != null -> {
                            resolved[videoId] = outcome.stream
                            return@withContext outcome.stream
                        }
                        outcome.loginRequired && attempts == 1 -> {
                            // 봇 확인 응답 → 방문자 토큰을 새로 받아 한 번 더
                            sawLoginRequired = true
                            refreshVisitor(force = true)
                            lastError = "로그인 확인 요구(토큰 갱신 후 재시도)"
                        }
                        else -> {
                            if (outcome.loginRequired) sawLoginRequired = true
                            lastError = outcome.error ?: lastError
                            break
                        }
                    }
                }
            }
            if (failures.isNotEmpty()) failures.add("InnerTube: $lastError")
            if (sawLoginRequired) {
                throw StreamException(
                    "유튜브가 이 네트워크에서 봇 확인(로그인)을 요구했습니다. 잠시 후 다시 시도하거나 Wi-Fi/데이터를 바꿔 보세요.",
                    failures
                )
            }
            throw StreamException(
                failures.firstOrNull() ?: lastError,
                failures
            )
        }

    // ────────────────────────── 진단 ──────────────────────────

    /**
     * 폰에서 무엇이 막히는지 한 번에 보여 주는 진단.
     * ① 검색 ② 추출(NewPipe) ③ 추출(InnerTube) ④ 실제 스트림 주소 접속
     */
    suspend fun diagnose(videoId: String): List<String> = withContext(Dispatchers.IO) {
        val lines = ArrayList<String>()

        val found = runCatching { search("아이유 밤편지", 3) }
        lines.add(
            if (found.getOrDefault(emptyList()).isNotEmpty()) "① 검색 · 정상(${found.getOrNull()?.size}건)"
            else "① 검색 · 실패(${ExtractionErrors.reasonFor(found.exceptionOrNull() ?: Exception("결과 없음"))})"
        )

        val direct = runCatching { extractor.extract(videoId) }
        lines.add(
            direct.fold(
                onSuccess = { "② 추출(NewPipe) · 정상(${it.source}, ${it.bitrate}kbps)" },
                onFailure = { "② 추출(NewPipe) · 실패: ${ExtractionErrors.reasonFor(it)}" }
            )
        )

        if (direct.isSuccess) {
            val url = direct.getOrThrow().url
            val inner = runCatching { resolveFromInnerTubeOnly(videoId) }
            lines.add(
                inner.fold(
                    onSuccess = { "③ 추출(InnerTube) · 정상(${it.client})" },
                    onFailure = { "③ 추출(InnerTube) · 실패: ${ExtractionErrors.reasonFor(it)}" }
                )
            )

            val probe = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", ANDROID_UA)
                    .header("Range", "bytes=0-65535")
                    .build()
                http.newCall(req).execute().use { r -> r.code to (r.body?.bytes()?.size ?: 0) }
            }
            lines.add(
                probe.fold(
                    onSuccess = { (code, bytes) ->
                        if (code in 200..299) "④ 스트림 접속 · 정상(HTTP $code, ${bytes / 1024}KB 수신)"
                        else "④ 스트림 접속 · HTTP $code (재생 차단)"
                    },
                    onFailure = { "④ 스트림 접속 · 실패: ${ExtractionErrors.reasonFor(it)}" }
                )
            )
        }

        lines
    }

    /** 진단용 — NewPipe 를 건너뛰고 InnerTube 클라이언트 사슬만 시도합니다. */
    private suspend fun resolveFromInnerTubeOnly(videoId: String): ResolvedStream {
        var lastError = "InnerTube 응답 없음"
        for (variant in VARIANTS) {
            val outcome = tryPlayer(videoId, variant)
            outcome.stream?.let { return it }
            lastError = outcome.error ?: lastError
        }
        throw StreamException(lastError)
    }

    private class PlayerOutcome(
        val stream: ResolvedStream?,
        val loginRequired: Boolean = false,
        val error: String? = null
    )

    private suspend fun tryPlayer(videoId: String, variant: ClientVariant): PlayerOutcome {
        if (variant.needsVisitor && visitorData.isEmpty()) refreshVisitor(force = false)

        val clientJson = JSONObject().apply {
            put("clientName", variant.name)
            put("clientVersion", variant.version)
            put("hl", "ko")
            put("gl", "KR")
            variant.extra.forEach { (k, v) -> put(k, v) }
            if (visitorData.isNotEmpty()) put("visitorData", visitorData)
        }
        val body = JSONObject().apply {
            put("context", JSONObject().put("client", clientJson))
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }

        val request = Request.Builder()
            .url("https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false")
            .header("Content-Type", "application/json")
            .header("User-Agent", variant.userAgent)
            .header("X-YouTube-Client-Name", variant.nameId)
            .header("X-YouTube-Client-Version", variant.version)
            .header("Origin", "https://www.youtube.com")
            .post(body.toString().toRequestBody(JSON))
            .build()

        return try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return PlayerOutcome(null, error = "HTTP ${response.code}")
                }
                val text = response.body?.string().orEmpty()
                if (!text.startsWith("{")) {
                    return PlayerOutcome(null, error = "응답 형식 오류")
                }
                val root = JSONObject(text)
                val status = root.optJSONObject("playabilityStatus")
                val statusName = status?.optString("status").orEmpty()
                if (statusName == "LOGIN_REQUIRED") {
                    return PlayerOutcome(null, loginRequired = true, error = status?.optString("reason"))
                }
                if (statusName.isNotEmpty() && statusName != "OK") {
                    return PlayerOutcome(
                        null,
                        error = status?.optString("reason").takeUnless { it.isNullOrBlank() } ?: statusName
                    )
                }

                val streaming = root.optJSONObject("streamingData")
                    ?: return PlayerOutcome(null, error = "스트리밍 정보 없음")

                val expires = streaming.optString("expiresInSeconds").toLongOrNull() ?: 0L
                val expiresAt = if (expires > 120) {
                    System.currentTimeMillis() + (expires - 60) * 1000
                } else {
                    System.currentTimeMillis() + 30 * 60_000
                }

                pickAudio(streaming)?.let { fmt ->
                    PlayerOutcome(
                        ResolvedStream(
                            videoId = videoId,
                            url = fmt.first,
                            expiresAt = expiresAt,
                            mimeType = fmt.second,
                            client = variant.name
                        )
                    )
                } ?: PlayerOutcome(null, error = "오디오 포맷 없음(${variant.name})")
            }
        } catch (e: Exception) {
            PlayerOutcome(null, error = e.message ?: e.javaClass.simpleName)
        }
    }

    /** adaptiveFormats 에서 가장 좋은 오디오를, 없으면 muxed 포맷이라도 고릅니다. */
    private fun pickAudio(streaming: JSONObject): Pair<String, String>? {
        val adaptive = ArrayList<Triple<Int, String, String>>() // itag, mime, url
        val formats = streaming.optJSONArray("adaptiveFormats")
        if (formats != null) {
            for (i in 0 until formats.length()) {
                val f = formats.optJSONObject(i) ?: continue
                val url = f.optString("url")
                if (url.isBlank()) continue
                val mime = f.optString("mimeType")
                if (!mime.startsWith("audio/")) continue
                adaptive.add(Triple(f.optInt("itag", 0), mime, url))
            }
        }
        val preferred = adaptive.firstOrNull { it.first == 140 }
        if (preferred != null) return preferred.second to preferred.third
        if (adaptive.isNotEmpty()) {
            val any = adaptive.firstOrNull { it.second.startsWith("audio/mp4") } ?: adaptive.first()
            return any.second to any.third
        }

        val muxed = streaming.optJSONArray("formats")
        if (muxed != null) {
            for (i in 0 until muxed.length()) {
                val f = muxed.optJSONObject(i) ?: continue
                val url = f.optString("url")
                if (url.isBlank()) continue
                val mime = f.optString("mimeType")
                if (mime.startsWith("audio/") || mime.contains("mp4")) return mime to url
            }
        }
        return null
    }

    private suspend fun refreshVisitor(force: Boolean) {
        visitorMutex.withLock {
            if (!force && visitorData.isNotEmpty()) return
            val body = JSONObject().apply {
                put("context", JSONObject().put("client", JSONObject().apply {
                    put("clientName", "ANDROID_VR")
                    put("clientVersion", VR_VERSION)
                }))
            }
            val request = Request.Builder()
                .url("https://youtubei.googleapis.com/youtubei/v1/visitor_id?prettyPrint=false")
                .header("Content-Type", "application/json")
                .header("User-Agent", VR_UA)
                .post(body.toString().toRequestBody(JSON))
                .build()
            runCatching {
                http.newCall(request).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (text.startsWith("{")) {
                        val token = JSONObject(text)
                            .optJSONObject("responseContext")
                            ?.optString("visitorData")
                            .orEmpty()
                        if (token.isNotEmpty()) visitorData = token
                    }
                }
            }.onFailure { Log.w(TAG, "visitor refresh failed: ${it.message}") }
        }
    }

    private data class ClientVariant(
        val name: String,
        val version: String,
        val userAgent: String,
        val nameId: String,
        val extra: Map<String, Any> = emptyMap(),
        val needsVisitor: Boolean = false
    )

    companion object {
        private const val TAG = "SideB/YouTube"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        const val WEB_VERSION = "2.20260101.00.00"
        private const val WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/131.0.0.0 Safari/537.36"

        // ANDROID_VR 1.65.x 가 마지막으로 바로 재생 가능한 주소를 주는 버전대입니다.
        private const val VR_VERSION = "1.65.10"
        const val VR_UA =
            "com.google.android.apps.youtube.vr.oculus/1.65.10 " +
                "(Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
        const val ANDROID_UA =
            "com.google.android.youtube/19.44.38 (Linux; U; Android 14; ko_KR) gzip"
        const val IOS_UA =
            "com.google.ios.youtube/20.10.3 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

        /** 스트림을 뽑아낸 클라이언트와 같은 계열의 User-Agent — 주소를 받을 때와 재생 요청이 어긋나지 않게. */
        fun userAgentFor(client: String): String = when {
            client.startsWith("NewPipe") || client.contains("ANDROID") && !client.contains("VR") -> ANDROID_UA
            client.contains("IOS") -> IOS_UA
            else -> VR_UA
        }

        private val VARIANTS = listOf(
            ClientVariant(
                name = "ANDROID_VR", version = VR_VERSION, userAgent = VR_UA, nameId = "28",
                extra = mapOf(
                    "deviceMake" to "Oculus",
                    "deviceModel" to "Quest 3",
                    "osName" to "Android",
                    "osVersion" to "12L",
                    "androidSdkVersion" to 32
                ),
                needsVisitor = true
            ),
            ClientVariant(
                name = "IOS", version = "20.10.3", nameId = "5",
                userAgent = IOS_UA,
                extra = mapOf("deviceMake" to "Apple", "deviceModel" to "iPhone16,2", "osName" to "iPhone", "osVersion" to "18.3.2.22D82")
            ),
            ClientVariant(
                name = "ANDROID", version = "19.44.38", nameId = "3",
                userAgent = ANDROID_UA,
                extra = mapOf("androidSdkVersion" to 34, "osName" to "Android", "osVersion" to "14")
            )
        )

        private val VIDEO_RENDERER_KEYS = listOf(
            "videoRenderer", "compactVideoRenderer", "videoWithContextRenderer", "gridVideoRenderer"
        )

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /** UI 에서 곡 길이 표시용 */
    fun formatDuration(ms: Long): String {
        val total = max(0, ms / 1000)
        return "%d:%02d".format(total / 60, total % 60)
    }
}
