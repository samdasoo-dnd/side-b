package com.donsik.sideb.net

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 애플 뮤직 공개 피드(무료, 키 없음).
 * 이번 주 신곡·인기곡 목록을 받아 "이번 주 신곡" 섹션의 씨앗으로 씁니다(서버 비용 0원).
 */
class AppleMusicFeed(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
) {

    data class Release(
        val title: String,
        val artist: String,
        val artworkUrl: String
    )

    suspend fun newReleases(limit: Int = 12): List<Release> = withContext(Dispatchers.IO) {
        fetch("https://rss.marketingtools.apple.com/api/v2/kr/music/new-releases/$limit/albums.json")
            .ifEmpty {
                fetch("https://rss.marketingtools.apple.com/api/v2/us/music/new-releases/$limit/albums.json")
            }
            .ifEmpty { fetchLegacy("https://itunes.apple.com/kr/rss/newreleases/limit=$limit/json") }
    }

    suspend fun mostPlayed(limit: Int = 12): List<Release> = withContext(Dispatchers.IO) {
        fetch("https://rss.marketingtools.apple.com/api/v2/kr/music/most-played/$limit/songs.json")
            .ifEmpty {
                fetch("https://rss.marketingtools.apple.com/api/v2/us/music/most-played/$limit/songs.json")
            }
    }

    private fun fetch(url: String): List<Release> {
        return runCatching {
            val request = Request.Builder().url(url).header("User-Agent", UA).build()
            http.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful || !text.startsWith("{")) return emptyList()
                val results = JSONObject(text).optJSONObject("feed")?.optJSONArray("results")
                    ?: return emptyList()
                val out = ArrayList<Release>()
                for (i in 0 until results.length()) {
                    val item = results.optJSONObject(i) ?: continue
                    val name = item.optString("name")
                    val artist = item.optString("artistName")
                    if (name.isBlank()) continue
                    out.add(Release(name, artist, item.optString("artworkUrl100")))
                }
                out
            }
        }.getOrElse {
            Log.w(TAG, "feed failed $url: ${it.message}")
            emptyList()
        }
    }

    /** 옛 iTunes RSS 형식 폴백 */
    private fun fetchLegacy(url: String): List<Release> {
        return runCatching {
            val request = Request.Builder().url(url).header("User-Agent", UA).build()
            http.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful || !text.startsWith("{")) return emptyList()
                val entries = JSONObject(text).optJSONObject("feed")?.optJSONArray("entry")
                    ?: return emptyList()
                val out = ArrayList<Release>()
                for (i in 0 until entries.length()) {
                    val entry = entries.optJSONObject(i) ?: continue
                    val name = entry.optJSONObject("im:name")?.optString("label").orEmpty()
                    val artist = entry.optJSONObject("im:artist")?.optString("label").orEmpty()
                    if (name.isBlank()) continue
                    val art = entry.optJSONArray("im:image")
                        ?.optJSONObject(0)?.optString("label").orEmpty()
                    out.add(Release(name, artist, art))
                }
                out
            }
        }.getOrElse { emptyList() }
    }

    companion object {
        private const val TAG = "SideB/Apple"
        private const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) SideB/1.0"
    }
}
