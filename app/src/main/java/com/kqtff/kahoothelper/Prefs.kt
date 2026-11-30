package com.kqtff.kahoothelper

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDate

/** Settings and usage stats. The API key stays on the phone and is only sent to Groq. */
class Prefs(context: Context) {
    val sp: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var apiKey: String
        get() = sp.getString(KEY_API, "") ?: ""
        set(v) = sp.edit().putString(KEY_API, v.trim()).apply()

    var model: String
        get() {
            val saved = sp.getString(KEY_MODEL, null)
            // Old default, retired by Groq in Aug 2026.
            return if (saved.isNullOrBlank() || saved == "llama-3.3-70b-versatile") DEFAULT_MODEL else saved
        }
        set(v) = sp.edit().putString(KEY_MODEL, v.trim()).apply()

    var autoTap: Boolean
        get() = sp.getBoolean(KEY_AUTOTAP, false)
        set(v) = sp.edit().putBoolean(KEY_AUTOTAP, v).apply()

    /** Watch the screen and answer each new question without tapping the button. */
    var autoDetect: Boolean
        get() = sp.getBoolean(KEY_AUTO_DETECT, false)
        set(v) = sp.edit().putBoolean(KEY_AUTO_DETECT, v).apply()

    /** Also send the screenshot to a vision model, so pictures are understood too. */
    var usePhotos: Boolean
        get() = sp.getBoolean(KEY_PHOTOS, false)
        set(v) = sp.edit().putBoolean(KEY_PHOTOS, v).apply()

    /** The vision model that last worked ("" = pick automatically). */
    var visionModel: String
        get() = sp.getString("vision_model", "") ?: ""
        set(v) = sp.edit().putString("vision_model", v.trim()).apply()

    /** Which script the on-screen text is in: "latin", "ja", "zh" or "ko". */
    var ocrLanguage: String
        get() = sp.getString(KEY_OCR, "latin") ?: "latin"
        set(v) = sp.edit().putString(KEY_OCR, v).apply()

    // ---------- Groq usage limits ----------

    fun saveLimits(l: RateLimits) {
        sp.edit()
            .putLong("rl_req_limit", l.requestsLimit ?: -1)
            .putLong("rl_req_left", l.requestsRemaining ?: -1)
            .putLong("rl_req_reset", l.requestsResetAt ?: -1)
            .putLong("rl_tok_limit", l.tokensLimit ?: -1)
            .putLong("rl_tok_left", l.tokensRemaining ?: -1)
            .putLong("rl_tok_reset", l.tokensResetAt ?: -1)
            .putLong("rl_updated", l.updatedAt)
            .apply()
    }

    fun limits(): RateLimits? {
        val updated = sp.getLong("rl_updated", -1)
        if (updated < 0) return null
        fun g(k: String) = sp.getLong(k, -1).takeIf { it >= 0 }
        return RateLimits(
            g("rl_req_limit"), g("rl_req_left"), g("rl_req_reset"),
            g("rl_tok_limit"), g("rl_tok_left"), g("rl_tok_reset"),
            updated,
        )
    }

    // ---------- Local stats ----------

    fun recordAnswer(text: String) {
        val today = LocalDate.now().toString()
        val todayCount = if (sp.getString("stat_day", "") == today) sp.getInt("stat_today", 0) else 0
        sp.edit()
            .putString("stat_day", today)
            .putInt("stat_today", todayCount + 1)
            .putInt("stat_total", sp.getInt("stat_total", 0) + 1)
            .putString("stat_last", text)
            .putLong("stat_last_at", System.currentTimeMillis())
            .apply()
    }

    val answeredToday: Int
        get() = if (sp.getString("stat_day", "") == LocalDate.now().toString()) sp.getInt("stat_today", 0) else 0

    val answeredTotal: Int get() = sp.getInt("stat_total", 0)
    val lastAnswer: String? get() = sp.getString("stat_last", null)
    val lastAnswerAt: Long get() = sp.getLong("stat_last_at", -1)

    companion object {
        /** Codes and labels shown in the app, same order. */
        val OCR_CODES = listOf("latin", "ja", "zh", "ko")
        val OCR_LABELS = listOf(
            "English / Latin letters",
            "Japanese 日本語 (+ English)",
            "Chinese 中文 (+ English)",
            "Korean 한국어 (+ English)",
        )
        const val DEFAULT_MODEL = "openai/gpt-oss-120b"
        private const val KEY_OCR = "ocr_language"
        private const val KEY_API = "groq_api_key"
        private const val KEY_MODEL = "groq_model"
        private const val KEY_AUTOTAP = "auto_tap"
        const val KEY_AUTO_DETECT = "auto_detect"
        const val KEY_PHOTOS = "use_photos"
    }
}
