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
 * 유튜브 검색 + 오디오 스트림 추출(InnerTube).
 *
 * 재생은 웹 플레이어를 띄우지 않고, 유튜브 내부 API(player)에서 순수 오디오 스트림 주소만 받아
 * Media3 ExoPlayer 로 재생합니다(광고·영상 UI 없음).
 *
 * 스트림 주소 추출은 클라이언트 폴백 사슬을 씁니다.
 *  1) ANDROID_VR  — 서명 변환(signatureCipher) 없이 바로 재생 가능한 주소를 주는 경우가 많음
 *  2) IOS
 *  3) ANDROID
 * 모두 실패하면 오류를 돌려주고, 재생기는 다음 곡으로 넘어갑니다.
 */
class YouTubeClient(
    private val http: OkHttpClient = defaultClient()
) {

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

    class StreamException(message: String) : Exception(message)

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

        runCatching {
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
            if (sawLoginRequired) {
                throw StreamException(
                    "유튜브가 이 네트워크에서 봇 확인을 요구했습니다. 잠시 후 다시 시도해 주세요."
                )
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
        private const val VR_UA =
            "com.google.android.apps.youtube.vr.oculus/1.65.10 " +
                "(Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"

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
                userAgent = "com.google.ios.youtube/20.10.3 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
                extra = mapOf("deviceMake" to "Apple", "deviceModel" to "iPhone16,2", "osName" to "iPhone", "osVersion" to "18.3.2.22D82")
            ),
            ClientVariant(
                name = "ANDROID", version = "19.44.38", nameId = "3",
                userAgent = "com.google.android.youtube/19.44.38 (Linux; U; Android 14; ko_KR) gzip",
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
