package com.agydroid.app.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class WebAnswerResult(
    val summary: String,
    val sourceLabel: String
)

/**
 * Keyless In-App Direct Answer Engine.
 * Queries Wikipedia REST API and DuckDuckGo Instant Answer API for concise 1-2 sentence answers
 * without opening an external browser or requiring an LLM API key.
 */
class WebAnswerEngine {

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    suspend fun lookupAnswer(rawQuery: String): WebAnswerResult? = withContext(Dispatchers.IO) {
        val cleaned = cleanQuestionForLookup(rawQuery)
        if (cleaned.isBlank()) return@withContext null

        queryDuckDuckGo(cleaned)?.let { return@withContext it }
        queryWikipedia(cleaned)?.let { return@withContext it }
        queryWikipediaSearch(cleaned)?.let { return@withContext it }
        null
    }

    private fun queryDuckDuckGo(query: String): WebAnswerResult? {
        return runCatching {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "JarvisAndroid/1.0")
                .build()

            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string().orEmpty()
                val json = JSONObject(body)
                val abstractText = json.optString("AbstractText", "").trim()
                val answerText = json.optString("Answer", "").trim()
                val definition = json.optString("Definition", "").trim()

                val raw = listOf(answerText, abstractText, definition).firstOrNull { it.isNotBlank() }
                    ?: return@runCatching null

                val source = json.optString("AbstractSource", "").ifBlank { "DuckDuckGo" }
                WebAnswerResult(
                    summary = trimToTwoSentences(raw),
                    sourceLabel = source
                )
            }
        }.getOrNull()
    }

    private fun queryWikipedia(query: String): WebAnswerResult? {
        return runCatching {
            val slug = query.trim().replace(Regex("\\s+"), "_")
            val encodedSlug = URLEncoder.encode(slug, "UTF-8").replace("+", "_")
            val url = "https://en.wikipedia.org/api/rest_v1/page/summary/$encodedSlug"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "JarvisAndroid/1.0")
                .build()

            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string().orEmpty()
                val json = JSONObject(body)
                val type = json.optString("type", "")
                if (type == "disambiguation") return@runCatching null

                val extract = json.optString("extract", "").trim()
                if (extract.isBlank()) return@runCatching null

                val title = json.optString("title", "Wikipedia")
                WebAnswerResult(
                    summary = trimToTwoSentences(extract),
                    sourceLabel = "Wikipedia • $title"
                )
            }
        }.getOrNull()
    }

    private fun queryWikipediaSearch(query: String): WebAnswerResult? {
        return runCatching {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val searchUrl = "https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=$encoded&format=json&utf8=1&srlimit=1"
            val req = Request.Builder()
                .url(searchUrl)
                .header("User-Agent", "JarvisAndroid/1.0")
                .build()

            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val body = resp.body?.string().orEmpty()
                val arr = JSONObject(body)
                    .getJSONObject("query")
                    .getJSONArray("search")
                if (arr.length() == 0) return@runCatching null
                val title = arr.getJSONObject(0).getString("title")
                queryWikipedia(title)
            }
        }.getOrNull()
    }

    private fun cleanQuestionForLookup(raw: String): String {
        return raw.trim()
            .replace(Regex("(?i)^(hey jarvis|jarvis)[,\\s]+"), "")
            .replace(Regex("(?i)^(what is|what's|who is|who's|tell me about|define|explain|where is|when was)\\s+(a |an |the )?"), "")
            .trimEnd('?', '.', '!')
            .trim()
    }

    private fun trimToTwoSentences(text: String): String {
        val normalized = text.replace(Regex("\\s+"), " ").trim()
        val sentences = normalized.split(Regex("(?<=[.!?])\\s+"))
        return sentences.take(2).joinToString(" ").trim()
    }
}
