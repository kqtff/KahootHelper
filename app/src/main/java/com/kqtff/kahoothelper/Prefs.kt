package com.kqtff.kahoothelper

import android.content.Context

/** Simple settings storage. The API key stays on the phone and is only sent to Groq. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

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

    /** Which script the on-screen text is in: "latin", "ja", "zh" or "ko". */
    var ocrLanguage: String
        get() = sp.getString(KEY_OCR, "latin") ?: "latin"
        set(v) = sp.edit().putString(KEY_OCR, v).apply()

    companion object {
        /** Codes and labels shown in the app, same order. */
        val OCR_CODES = listOf("latin", "ja", "zh", "ko")
        val OCR_LABELS = listOf(
            "English / Latin letters",
            "Japanese (日本語, also reads English)",
            "Chinese (中文, also reads English)",
            "Korean (한국어, also reads English)",
        )
        private const val KEY_OCR = "ocr_language"
        const val DEFAULT_MODEL = "openai/gpt-oss-120b"
        private const val KEY_API = "groq_api_key"
        private const val KEY_MODEL = "groq_model"
        private const val KEY_AUTOTAP = "auto_tap"
    }
}
