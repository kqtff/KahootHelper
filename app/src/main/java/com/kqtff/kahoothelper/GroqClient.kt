package com.kqtff.kahoothelper

import android.graphics.Rect
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** One piece of text found on screen by OCR, with where it is. */
data class TextBlock(val id: Int, val text: String, val box: Rect)

data class AiAnswer(
    val question: String,
    val answerId: Int,
    val answerText: String,
    val explanation: String,
)

class GroqException(val code: Int, message: String) : Exception(message)

/** Sends the OCR'd screen to Groq's OpenAI-compatible chat API and asks which block is the right answer. */
class GroqClient(private val apiKey: String, model: String) {

    /** The model that actually answered. Can differ from the one asked for if that one is gone. */
    var usedModel: String = model
        private set

    /** Rate-limit info from the most recent response that carried it. */
    var lastLimits: RateLimits? = null
        private set

    fun answer(blocks: List<TextBlock>, screenW: Int, screenH: Int): AiAnswer {
        val screenText = buildString {
            for (b in blocks) {
                val cx = b.box.centerX() * 100 / screenW.coerceAtLeast(1)
                val cy = b.box.centerY() * 100 / screenH.coerceAtLeast(1)
                append("[").append(b.id).append("] (x=").append(cx).append("%, y=").append(cy).append("%) ")
                append(b.text.replace('\n', ' ')).append('\n')
            }
        }
        val userMsg = "Text blocks on screen:\n$screenText"
        return withModelFallback { m -> parse(completion(m, SYSTEM_PROMPT, userMsg, jsonMode = true, maxTokens = null)) }
    }

    /** A tiny request to check the key and model work, and to read the current limits. */
    fun ping() {
        withModelFallback { m -> completion(m, "Reply with OK.", "OK?", jsonMode = false, maxTokens = 16) }
    }

    /** Runs [call] with the current model; if Groq says that model is gone, picks another and retries once. */
    private fun <T> withModelFallback(call: (String) -> T): T {
        return try {
            call(usedModel)
        } catch (e: GroqException) {
            if (!isModelUnavailable(e)) throw e
            val replacement = pickAvailableModel(exclude = usedModel)
                ?: throw GroqException(e.code, "${e.message}\nNo other chat model found for your key.")
            usedModel = replacement
            call(replacement)
        }
    }

    private fun isModelUnavailable(e: GroqException): Boolean {
        val m = e.message.orEmpty().lowercase()
        return e.code == 404 || "model" in m && (
            "does not exist" in m || "not have access" in m || "decommissioned" in m ||
                "deprecated" in m || "not found" in m || "not supported" in m)
    }

    /** Returns the reply text. */
    private fun completion(
        model: String, system: String, user: String, jsonMode: Boolean, maxTokens: Int?,
    ): String {
        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0)
            .put(
                "messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", user))
            )
        if (jsonMode) body.put("response_format", JSONObject().put("type", "json_object"))
        if (maxTokens != null) body.put("max_tokens", maxTokens)
        // Reasoning models answer faster with little reasoning; this is plenty for quiz questions.
        if (model.startsWith("openai/gpt-oss")) body.put("reasoning_effort", "low")

        return try {
            val text = request("POST", "chat/completions", body.toString())
            JSONObject(text).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").optString("content")
        } catch (e: GroqException) {
            // Some models don't support JSON mode; the prompt already asks for JSON, so retry without it.
            val m = e.message.orEmpty().lowercase()
            if (jsonMode && e.code == 400 && ("response_format" in m || "json" in m)) {
                completion(model, system, user, false, maxTokens)
            } else throw e
        }
    }

    /** Asks Groq which models this key can use and picks the best text chat model. */
    private fun pickAvailableModel(exclude: String): String? {
        val text = runCatching { request("GET", "models", null) }.getOrNull() ?: return null
        val data = JSONObject(text).optJSONArray("data") ?: return null
        val ids = (0 until data.length())
            .mapNotNull { data.optJSONObject(it) }
            .filter { it.optBoolean("active", true) }
            .map { it.optString("id") }
            .filter { it.isNotBlank() && it != exclude }
            .filterNot { id -> NOT_CHAT.any { it in id.lowercase() } }
        for (pref in PREFERRED) ids.firstOrNull { pref in it.lowercase() }?.let { return it }
        return ids.firstOrNull()
    }

    private fun request(method: String, path: String, body: String?): String {
        val conn = (URL(BASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 45_000
            setRequestProperty("Authorization", "Bearer $apiKey")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            RateLimits.fromHeaders { conn.getHeaderField(it) }?.let { lastLimits = it }
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                if (code == 429) {
                    val wait = conn.getHeaderField("retry-after")?.let { "Try again in ${it}s." } ?: "Wait a bit and try again."
                    throw GroqException(429, "Groq usage limit reached. $wait")
                }
                if (code == 401) throw GroqException(401, "Groq says the API key is wrong. Check it in the app.")
                val msg = runCatching { JSONObject(text).getJSONObject("error").getString("message") }
                    .getOrDefault(text.take(200))
                throw GroqException(code, "Groq error $code: $msg")
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(content: String): AiAnswer {
        val cleaned = content.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) throw GroqException(0, "AI reply was not JSON: ${content.take(120)}")
        val o = JSONObject(cleaned.substring(start, end + 1))
        return AiAnswer(
            question = o.optString("question"),
            answerId = o.optInt("answer_id", -1),
            answerText = o.optString("answer_text"),
            explanation = o.optString("explanation"),
        )
    }

    companion object {
        private const val BASE_URL = "https://api.groq.com/openai/v1/"

        /** Best first. Matched as substrings of model ids. */
        private val PREFERRED = listOf("gpt-oss-120b", "qwen", "llama-4", "kimi", "gpt-oss-20b", "llama")

        /** Models that aren't general text chat models. */
        private val NOT_CHAT = listOf("whisper", "tts", "guard", "prompt-guard", "orpheus", "playai", "distil", "compound")

        private val SYSTEM_PROMPT = """
            You answer Kahoot quiz questions. You get the text that OCR found on a phone screenshot,
            as numbered blocks with their position (x and y as a percentage of the screen, y=0 is the top).

            The screen shows a question (usually near the top) and 2 to 4 answer options, usually as tiles
            in the lower half (a 2x2 grid, or two tiles for true/false). Ignore other text such as the
            player's nickname, score, timer, "Question 3 of 10", the Kahoot logo or system status bar text.
            OCR can make small spelling mistakes; read past them.
            The quiz can be in any language (for example Japanese). Answer the question in its own language,
            and copy the option's text into "answer_text" exactly as it appears in the block.

            Work out the question and the options, then choose the correct option.
            Reply with only a JSON object:
            {"question": "<the question>", "answer_id": <id number of the block that holds the correct option's text>,
             "answer_text": "<the correct option>", "explanation": "<one short sentence>"}
            If the answer options are not visible, use "answer_id": -1 and say so in "explanation".
        """.trimIndent()
    }
}
