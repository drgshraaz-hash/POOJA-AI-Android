package com.pooja.ai.data.repository

import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class SearchHit(
    val title: String,
    val url: String,
    val snippet: String
)

data class WebSearchResult(
    val context: String,
    val sources: List<String>,
    val error: String? = null
)

object WebSearchParser {

    private val BING_RESULT_SPLIT = Regex(
        "<li[^>]*class=\"[^\"]*b_algo[^\"]*\"[^>]*>",
        RegexOption.IGNORE_CASE
    )
    private val TITLE_LINK = Regex(
        "<h2[^>]*>\\s*<a[^>]*href=\"([^\"]+)\"[^>]*>(.*?)</a>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val SNIPPET = Regex(
        "<p[^>]*>(.*?)</p>",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val TAG = Regex("<[^>]+>")

    private val CURRENT_INFO_TRIGGERS = listOf(
        "search", "web search", "google", "खोज", "सर्च", "गूगल",
        "latest", "current", "news", "today's", "recent", "live update", "update on",
        "ताज़ा", "ताजा", "हालिया", "समाचार", "खबर", "ख़बर", "लाइव", "अपडेट",
        "weather", "मौसम", "temperature", "तापमान",
        "price", "कीमत", "किंमत", "भाव", "मूल्य", "exchange rate",
        "score", "result", "परिणाम", "स्कोर", "कौन जीता", "who won",
        "कब है", "कब होगा", "when is", "2026", "2027"
    )

    fun shouldSearch(prompt: String): Boolean {
        val lower = prompt.lowercase(Locale("hi", "IN"))
        return CURRENT_INFO_TRIGGERS.any { lower.contains(it) }
    }

    fun parseBingHtml(html: String, maxResults: Int = 5): List<SearchHit> {
        val results = mutableListOf<SearchHit>()
        val chunks = html.split(BING_RESULT_SPLIT)
        for (index in 1 until chunks.size) {
            if (results.size >= maxResults) break
            val block = chunks[index]
            val titleMatch = TITLE_LINK.find(block) ?: continue
            val url = decodeBingRedirect(unescapeHtml(titleMatch.groupValues[1]))
            val title = stripHtml(titleMatch.groupValues[2])
            val snippet = SNIPPET.find(block)?.groupValues?.get(1)?.let(::stripHtml).orEmpty()
            if (title.isBlank()) continue
            results.add(
                SearchHit(
                    title = title,
                    url = url,
                    snippet = snippet
                )
            )
        }
        return results
    }

    fun parseDdgInstant(body: String, maxResults: Int = 5): List<SearchHit> {
        return try {
            val root = JsonParser().parse(body).asJsonObject
            val results = mutableListOf<SearchHit>()
            val abstractText = root.get("AbstractText")?.asString?.trim().orEmpty()
            if (abstractText.isNotBlank()) {
                results.add(
                    SearchHit(
                        title = root.get("Heading")?.asString?.takeIf { it.isNotBlank() } ?: "Web Result",
                        url = root.get("AbstractURL")?.asString.orEmpty(),
                        snippet = abstractText
                    )
                )
            }
            val answer = root.get("Answer")?.asString?.trim().orEmpty()
            if (answer.isNotBlank() && results.size < maxResults) {
                results.add(
                    SearchHit(
                        title = "Direct Answer",
                        url = root.get("AbstractURL")?.asString.orEmpty(),
                        snippet = answer
                    )
                )
            }
            val related = root.getAsJsonArray("RelatedTopics") ?: return results
            for (element in related) {
                if (results.size >= maxResults) break
                if (!element.isJsonObject) continue
                val obj = element.asJsonObject
                val text = obj.get("Text")?.asString?.trim().orEmpty()
                val url = obj.get("FirstURL")?.asString.orEmpty()
                if (text.isNotBlank()) {
                    results.add(SearchHit(title = text.take(80), url = url, snippet = text))
                }
            }
            results
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun buildContext(query: String, hits: List<SearchHit>): String {
        if (hits.isEmpty()) return ""
        val date = SimpleDateFormat("d MMMM yyyy", Locale("hi", "IN")).format(Date())
        val builder = StringBuilder()
        builder.append("[वेब खोज परिणाम — $date — प्रश्न: $query]\n")
        hits.forEachIndexed { index, hit ->
            builder.append("${index + 1}. ${hit.title}\n")
            if (hit.snippet.isNotBlank()) builder.append("   ${hit.snippet}\n")
            if (hit.url.isNotBlank()) builder.append("   स्रोत: ${hit.url}\n")
        }
        return builder.toString().trim()
    }

    private fun stripHtml(raw: String): String =
        unescapeHtml(TAG.replace(raw, " ")).replace(Regex("\\s+"), " ").trim()

    fun unescapeHtml(raw: String): String {
        var text = raw
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
        text = Regex("&#(\\d+);").replace(text) { match ->
            match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: match.value
        }
        text = Regex("&#x([0-9a-fA-F]+);").replace(text) { match ->
            match.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: match.value
        }
        return text
    }

    private fun decodeBingRedirect(url: String): String {
        val match = Regex("[?&]u=a1([A-Za-z0-9_\\-]+)").find(url) ?: return url
        return try {
            val raw = match.groupValues[1].replace('-', '+').replace('_', '/')
            val padded = raw + "=".repeat((4 - raw.length % 4) % 4)
            String(Base64.getDecoder().decode(padded), Charsets.UTF_8)
        } catch (e: Exception) {
            url
        }
    }
}

/**
 * Real web search using Bing's HTML results with a DuckDuckGo Instant Answer
 * fallback. Results are only used as context for the AI; failures are returned
 * honestly and never replaced with fabricated sources.
 */
class WebSearchService(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .build()
) {
    private val userAgent =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    suspend fun search(query: String): WebSearchResult = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isBlank()) return@withContext WebSearchResult("", emptyList(), "खाली खोज")
        var lastError: String? = null
        try {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val request = Request.Builder()
                .url("https://www.bing.com/search?q=$encoded&count=6&setlang=hi")
                .header("User-Agent", userAgent)
                .header("Accept-Language", "hi-IN,en;q=0.8")
                .header("Accept", "text/html,application/xhtml+xml")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val html = response.body?.string().orEmpty()
                    val hits = WebSearchParser.parseBingHtml(html, 5)
                    if (hits.isNotEmpty()) {
                        return@withContext WebSearchResult(
                            context = WebSearchParser.buildContext(clean, hits),
                            sources = hits.map { it.url }.filter { it.isNotBlank() }
                        )
                    }
                    lastError = "वेब खोज से परिणाम नहीं मिले।"
                } else {
                    lastError = "Web Search HTTP ${response.code}"
                }
            }
        } catch (e: Exception) {
            lastError = "वेब खोज उपलब्ध नहीं: ${e.localizedMessage ?: "नेटवर्क त्रुटि"}"
        }

        try {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val request = Request.Builder()
                .url("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
                .header("User-Agent", userAgent)
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string().orEmpty()
                    val hits = WebSearchParser.parseDdgInstant(body, 5)
                    if (hits.isNotEmpty()) {
                        return@withContext WebSearchResult(
                            context = WebSearchParser.buildContext(clean, hits),
                            sources = hits.map { it.url }.filter { it.isNotBlank() }
                        )
                    }
                }
            }
        } catch (e: Exception) {
            if (lastError == null) {
                lastError = "वेब खोज उपलब्ध नहीं: ${e.localizedMessage ?: "नेटवर्क त्रुटि"}"
            }
        }
        WebSearchResult(
            context = "",
            sources = emptyList(),
            error = lastError ?: "वेब खोज से परिणाम नहीं मिले।"
        )
    }
}
