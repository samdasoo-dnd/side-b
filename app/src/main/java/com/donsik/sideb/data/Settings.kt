package com.donsik.sideb.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 앱 설정 + Gemini 사용량 계기판.
 * - API 키, AI DJ 사용 여부, 오프라인 캐시 사용 여부를 SharedPreferences 에 보관합니다.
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
