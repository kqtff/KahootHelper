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

    companion object {
        const val DEFAULT_MODEL = "openai/gpt-oss-120b"
        private const val KEY_API = "groq_api_key"
        private const val KEY_MODEL = "groq_model"
        private const val KEY_AUTOTAP = "auto_tap"
    }
}
