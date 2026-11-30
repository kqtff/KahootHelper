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

class GroqException(message: String) : Exception(message)

/** Sends the OCR'd screen to Groq's OpenAI-compatible chat API and asks which block is the right answer. */
class GroqClient(private val apiKey: String, private val model: String) {

    fun answer(blocks: List<TextBlock>, screenW: Int, screenH: Int): AiAnswer {
        val screenText = buildString {
            for (b in blocks) {
                val cx = b.box.centerX() * 100 / screenW.coerceAtLeast(1)
                val cy = b.box.centerY() * 100 / screenH.coerceAtLeast(1)
                append("[").append(b.id).append("] (x=").append(cx).append("%, y=").append(cy).append("%) ")
                append(b.text.replace('\n', ' ')).append('\n')
            }
        }

        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0)
            .put("response_format", JSONObject().put("type", "json_object"))
            .put(
                "messages", JSONArray()
                    .put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
                    .put(JSONObject().put("role", "user").put("content", "Text blocks on screen:\n$screenText"))
            )

        val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 30_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).getJSONObject("error").getString("message") }
                    .getOrDefault(text.take(200))
                throw GroqException("Groq error $code: $msg")
            }
            val content = JSONObject(text)
                .getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")
            return parse(content)
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(content: String): AiAnswer {
        val cleaned = content.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) throw GroqException("AI reply was not JSON: ${content.take(120)}")
        val o = JSONObject(cleaned.substring(start, end + 1))
        return AiAnswer(
            question = o.optString("question"),
            answerId = o.optInt("answer_id", -1),
            answerText = o.optString("answer_text"),
            explanation = o.optString("explanation"),
        )
    }

    companion object {
        private const val ENDPOINT = "https://api.groq.com/openai/v1/chat/completions"

        private val SYSTEM_PROMPT = """
            You answer Kahoot quiz questions. You get the text that OCR found on a phone screenshot,
            as numbered blocks with their position (x and y as a percentage of the screen, y=0 is the top).

            The screen shows a question (usually near the top) and 2 to 4 answer options, usually as tiles
            in the lower half (a 2x2 grid, or two tiles for true/false). Ignore other text such as the
            player's nickname, score, timer, "Question 3 of 10", the Kahoot logo or system status bar text.
            OCR can make small spelling mistakes; read past them.

            Work out the question and the options, then choose the correct option.
            Reply with only a JSON object:
            {"question": "<the question>", "answer_id": <id number of the block that holds the correct option's text>,
             "answer_text": "<the correct option>", "explanation": "<one short sentence>"}
            If the answer options are not visible, use "answer_id": -1 and say so in "explanation".
        """.trimIndent()
    }
}
