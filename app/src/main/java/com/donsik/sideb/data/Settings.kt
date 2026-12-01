package com.donsik.sideb.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 앱 설정 + Gemini 사용량 계기판.
 * - API 키, AI DJ 사용 여부, 오프라인 캐시 사용 여부를 SharedPreferences 에 보관합니다.
 * - 취향 온보딩에서 고른 좋아하는 가수(favoriteArtists)와 온보딩 완료 여부도 함께 보관합니다.
 * - Gemini 무료 키 한도(분당/일일)를 앱에서 세어 재생 화면 상단 게이지에 보여 줍니다.
 */
class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences("sideb_settings", Context.MODE_PRIVATE)

    private val _geminiKey = MutableStateFlow(prefs.getString(KEY_GEMINI, "").orEmpty())
    val geminiKey: StateFlow<String> = _geminiKey

    private val _aiDjEnabled = MutableStateFlow(prefs.getBoolean(KEY_AI_DJ, true))
    val aiDjEnabled: StateFlow<Boolean> = _aiDjEnabled

    private val _cacheEnabled = MutableStateFlow(prefs.getBoolean(KEY_CACHE, true))
    val cacheEnabled: StateFlow<Boolean> = _cacheEnabled

    private val _usage = MutableStateFlow(readUsage())
    val usage: StateFlow<GeminiUsage> = _usage

    /** 온보딩·설정에서 고른 좋아하는 가수. 추천 시드로 함께 쓰입니다. */
    private val _favoriteArtists = MutableStateFlow(readFavoriteArtists())
    val favoriteArtists: StateFlow<List<String>> = _favoriteArtists

    /** 취향 온보딩을 한 번이라도 마쳤는지(고르기 또는 '나중에 하기'). */
    private val _artistOnboardingDone = MutableStateFlow(prefs.getBoolean(KEY_ARTIST_ONBOARDED, false))
    val artistOnboardingDone: StateFlow<Boolean> = _artistOnboardingDone

    /** v1.0.4 — 유튜브 뮤직 100% 전환 기록 정리를 마쳤는지(한 번만 돌립니다). */
    private val _ytMusicMigrated = MutableStateFlow(prefs.getBoolean(KEY_YT_MUSIC_V104, false))
    val ytMusicMigrated: StateFlow<Boolean> = _ytMusicMigrated

    /** v1.0.4 기록 정리가 아직 필요합니까. */
    fun needsYtMusicMigration(): Boolean = !_ytMusicMigrated.value

    /** 기록 정리를 끝냈습니다 — 다음 실행부터는 건너뜁니다. */
    fun markYtMusicMigrated() {
        prefs.edit().putBoolean(KEY_YT_MUSIC_V104, true).apply()
        _ytMusicMigrated.value = true
    }

    fun setGeminiKey(raw: String) {
        val cleaned = raw.trim().filterNot { it.isWhitespace() }
        prefs.edit().putString(KEY_GEMINI, cleaned).apply()
        _geminiKey.value = cleaned
        resetBlock()
    }

    fun setAiDjEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AI_DJ, enabled).apply()
        _aiDjEnabled.value = enabled
    }

    fun setCacheEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CACHE, enabled).apply()
        _cacheEnabled.value = enabled
    }

    fun hasGeminiKey(): Boolean = _geminiKey.value.length >= 12

    // ── 취향 가수 ──────────────────────────────────────────────

    /** 목록을 정리(공백·중복 제거)해 저장하고 즉시 반영합니다. */
    fun setFavoriteArtists(artists: List<String>) {
        val cleaned = normalizeArtists(artists)
        prefs.edit().putString(KEY_FAVORITE_ARTISTS, toJson(cleaned)).apply()
        _favoriteArtists.value = cleaned
    }

    fun addFavoriteArtist(name: String) {
        val cleaned = normalizeArtists(_favoriteArtists.value + name)
        if (cleaned == _favoriteArtists.value) return
        setFavoriteArtists(cleaned)
    }

    fun removeFavoriteArtist(name: String) {
        setFavoriteArtists(_favoriteArtists.value.filterNot { it.equals(name.trim(), true) })
    }

    fun toggleFavoriteArtist(name: String) {
        if (_favoriteArtists.value.any { it.equals(name.trim(), true) }) {
            removeFavoriteArtist(name)
        } else {
            addFavoriteArtist(name)
        }
    }

    fun setArtistOnboardingDone(done: Boolean) {
        prefs.edit().putBoolean(KEY_ARTIST_ONBOARDED, done).apply()
        _artistOnboardingDone.value = done
    }

    /** 첫 진입에 취향 온보딩을 띄워야 하는지. */
    fun needsArtistOnboarding(): Boolean =
        !_artistOnboardingDone.value && _favoriteArtists.value.isEmpty()

    private fun readFavoriteArtists(): List<String> {
        val raw = prefs.getString(KEY_FAVORITE_ARTISTS, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            normalizeArtists((0 until arr.length()).map { arr.optString(it) })
        }.getOrElse { normalizeArtists(raw.split("\n")) }
    }

    private fun normalizeArtists(artists: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (artist in artists) {
            val trimmed = artist.trim().take(MAX_ARTIST_LENGTH)
            if (trimmed.isNotEmpty()) out.add(trimmed)
            if (out.size >= MAX_FAVORITE_ARTISTS) break
        }
        return out.toList()
    }

    private fun toJson(artists: List<String>): String {
        val arr = JSONArray()
        artists.forEach { arr.put(it) }
        return arr.toString()
    }

    /** 요청 1회를 기록하고 최신 사용량을 돌려줍니다. 자정이 지나면 일일 카운트를 리셋합니다. */
    fun recordGeminiCall(): GeminiUsage {
        val now = System.currentTimeMillis()
        val minuteBucket = now / 60_000L
        var minute = prefs.getLong(KEY_MINUTE_BUCKET, -1L)
        var minuteCount = prefs.getInt(KEY_MINUTE_COUNT, 0)
        if (minute != minuteBucket) {
            minute = minuteBucket
            minuteCount = 0
        }
        var dayKey = prefs.getString(KEY_DAY_KEY, "").orEmpty()
        var dayCount = prefs.getInt(KEY_DAY_COUNT, 0)
        val today = dayStamp(now)
        if (dayKey != today) {
            dayKey = today
            dayCount = 0
        }
        minuteCount += 1
        dayCount += 1
        prefs.edit()
            .putLong(KEY_MINUTE_BUCKET, minute)
            .putInt(KEY_MINUTE_COUNT, minuteCount)
            .putString(KEY_DAY_KEY, dayKey)
            .putInt(KEY_DAY_COUNT, dayCount)
            .apply()
        val u = GeminiUsage(
            minuteCount = minuteCount,
            dayCount = dayCount,
            dayKey = dayKey,
            blockedUntil = prefs.getLong(KEY_BLOCK_UNTIL, 0L),
            lastError = prefs.getString(KEY_LAST_ERROR, null)
        )
        _usage.value = u
        return u
    }

    fun block(minutes: Int, reason: String) {
        val until = System.currentTimeMillis() + minutes * 60_000L
        prefs.edit().putLong(KEY_BLOCK_UNTIL, until).putString(KEY_LAST_ERROR, reason).apply()
        _usage.value = _usage.value.copy(blockedUntil = until, lastError = reason)
    }

    fun noteError(reason: String) {
        prefs.edit().putString(KEY_LAST_ERROR, reason).apply()
        _usage.value = _usage.value.copy(lastError = reason)
    }

    fun resetBlock() {
        prefs.edit().putLong(KEY_BLOCK_UNTIL, 0L).remove(KEY_LAST_ERROR).apply()
        _usage.value = _usage.value.copy(blockedUntil = 0L, lastError = null)
    }

    fun blockedNow(): Boolean = System.currentTimeMillis() < _usage.value.blockedUntil

    private fun readUsage(): GeminiUsage {
        val now = System.currentTimeMillis()
        val minuteBucket = now / 60_000L
        val sameBucket = prefs.getLong(KEY_MINUTE_BUCKET, -1L) == minuteBucket
        val dayKey = prefs.getString(KEY_DAY_KEY, "").orEmpty()
        val today = dayStamp(now)
        return GeminiUsage(
            minuteCount = if (sameBucket) prefs.getInt(KEY_MINUTE_COUNT, 0) else 0,
            dayCount = if (dayKey == today) prefs.getInt(KEY_DAY_COUNT, 0) else 0,
            dayKey = today,
            blockedUntil = prefs.getLong(KEY_BLOCK_UNTIL, 0L),
            lastError = prefs.getString(KEY_LAST_ERROR, null)
        )
    }

    private fun dayStamp(now: Long): String =
        SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now))

    companion object {
        private const val KEY_GEMINI = "gemini_key"
        private const val KEY_FAVORITE_ARTISTS = "favorite_artists"
        private const val KEY_ARTIST_ONBOARDED = "artist_onboarding_done"
        /** v1.0.4 — 유튜브 뮤직 전환 기록 정리 완료 표시 */
        private const val KEY_YT_MUSIC_V104 = "yt_music_migrated_v104"
        private const val KEY_AI_DJ = "ai_dj_enabled"
        private const val KEY_CACHE = "cache_enabled"
        private const val KEY_MINUTE_BUCKET = "usage_minute_bucket"
        private const val KEY_MINUTE_COUNT = "usage_minute_count"
        private const val KEY_DAY_KEY = "usage_day_key"
        private const val KEY_DAY_COUNT = "usage_day_count"
        private const val KEY_BLOCK_UNTIL = "usage_block_until"
        private const val KEY_LAST_ERROR = "usage_last_error"

        /** Gemini 무료 등급의 대표적인 한도 — 화면 게이지 기준값입니다. */
        const val FREE_RPM = 15
        const val FREE_RPD = 1500

        /** 취향 가수는 저장 공간과 추천 프롬프트 길이를 위해 넉넉히 20명까지 둡니다. */
        const val MAX_FAVORITE_ARTISTS = 20
        const val MAX_ARTIST_LENGTH = 40
    }
}

data class GeminiUsage(
    val minuteCount: Int = 0,
    val dayCount: Int = 0,
    val dayKey: String = "",
    val blockedUntil: Long = 0L,
    val lastError: String? = null
) {
    fun isBlocked(now: Long = System.currentTimeMillis()): Boolean = now < blockedUntil
}
