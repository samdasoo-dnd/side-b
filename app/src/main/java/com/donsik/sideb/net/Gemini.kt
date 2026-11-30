package com.donsik.sideb.net

import android.util.Log
import com.donsik.sideb.data.GeminiUsage
import com.donsik.sideb.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Gemini 무료 키 클라이언트.
 *
 * 모델 폴백 사슬: gemini-3.5-flash-lite → gemini-flash-lite-latest → gemini-3.5-flash
 *  - 429(무료 한도 초과) · 404(모델 없음) · 기타 오류면 다음 모델로 넘어갑니다.
 *  - 모든 모델이 막히면 호출부(추천기)가 온디바이스 통계 추천으로 자동 전환합니다.
 */
class GeminiClient(
    private val settings: SettingsStore,
    private val http: OkHttpClient = defaultClient()
) {

    data class Reply(
        val ok: Boolean,
        val text: String?,
        val model: String?,
        val error: String? = null,
        val rateLimited: Boolean = false
    )

    val usage: kotlinx.coroutines.flow.StateFlow<GeminiUsage> get() = settings.usage

    suspend fun generate(
        prompt: String,
        system: String? = null,
        json: Boolean = false,
        maxOutputTokens: Int = 1200,
        temperature: Double = 0.9
    ): Reply = withContext(Dispatchers.IO) {
        val key = settings.geminiKey.value
        if (key.length < 12) {
            return@withContext Reply(false, null, null, "Gemini API 키가 없습니다")
        }
        if (!settings.aiDjEnabled.value) {
            return@withContext Reply(false, null, null, "AI DJ 꺼짐(설정)")
        }
        if (settings.blockedNow()) {
            return@withContext Reply(false, null, null, "무료 한도 초과 대기 중", rateLimited = true)
        }

        var lastError = "Gemini 호출 실패"
        for (model in MODELS) {
            val body = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                }))
                put("generationConfig", JSONObject().apply {
                    put("temperature", temperature)
                    put("maxOutputTokens", maxOutputTokens)
                    if (json) put("responseMimeType", "application/json")
                })
                if (!system.isNullOrBlank()) {
                    put("systemInstruction", JSONObject().put(
                        "parts", JSONArray().put(JSONObject().put("text", system))
                    ))
                }
            }

            val request = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", key)
                .post(body.toString().toRequestBody(JSON))
                .build()

            try {
                http.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        val text = extractText(raw)
                        settings.recordGeminiCall()
                        if (text.isNullOrBlank()) {
                            lastError = "빈 응답"
                        } else {
                            return@withContext Reply(true, text, model)
                        }
                    } else {
                        val message = parseError(raw)
                        Log.w(TAG, "$model HTTP ${response.code}: $message")
                        when (response.code) {
                            429 -> {
                                val daily = message.contains("day", true) ||
                                    message.contains("PerDay", true)
                                settings.block(if (daily) minutesUntilMidnight() else 1, "무료 한도(${model})")
                                lastError = "무료 한도 초과"
                            }
                            404 -> lastError = "모델 사용 불가($model)"
                            400, 403 -> {
                                settings.noteError(message.take(120))
                                lastError = message.take(120)
                            }
                            else -> lastError = "HTTP ${response.code}"
                        }
                    }
                }
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
        }
        Reply(false, null, null, lastError, rateLimited = settings.blockedNow())
    }

    /** 키가 실제로 동작하는지 한 번 확인합니다(설정 화면 '키 테스트'). */
    suspend fun testKey(): Reply = generate(
        prompt = "한국어로 '연결됨'이라고만 답해줘.",
        maxOutputTokens = 16,
        temperature = 0.0
    )

    private fun extractText(raw: String): String? {
        return runCatching {
            val root = JSONObject(raw)
            val candidates = root.optJSONArray("candidates") ?: return null
            val first = candidates.optJSONObject(0) ?: return null
            val parts = first.optJSONObject("content")?.optJSONArray("parts") ?: return null
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                sb.append(parts.optJSONObject(i)?.optString("text").orEmpty())
            }
            sb.toString().trim().ifBlank { null }
        }.getOrNull()
    }

    private fun parseError(raw: String): String = runCatching {
        JSONObject(raw).optJSONObject("error")?.optString("message").orEmpty()
    }.getOrDefault("")

    private fun minutesUntilMidnight(): Int {
        val cal = java.util.Calendar.getInstance()
        val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        return (24 * 60 - nowMin).coerceAtLeast(5)
    }

    companion object {
        private const val TAG = "SideB/Gemini"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        /** 폐기된 2.5 계열은 쓰지 않습니다. */
        val MODELS = listOf(
            "gemini-3.5-flash-lite",
            "gemini-flash-lite-latest",
            "gemini-3.5-flash"
        )

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()

        /** 모델이 코드블록이나 설명을 붙여도 JSON 배열/객체만 뽑아냅니다. */
        fun extractJsonArray(text: String): JSONArray? {
            val cleaned = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```")
            val start = cleaned.indexOf('[')
            val end = cleaned.lastIndexOf(']')
            if (start < 0 || end <= start) return null
            return runCatching { JSONArray(cleaned.substring(start, end + 1)) }.getOrNull()
        }
    }
}
