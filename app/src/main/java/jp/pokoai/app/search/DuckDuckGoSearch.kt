package jp.pokoai.app.search

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import java.io.IOException
import java.net.URLDecoder

data class SearchResult(val title: String, val url: String, val snippet: String)

/** DuckDuckGo Instant Answer first, then the unofficial HTML/Lite endpoints. */
class DuckDuckGoSearch {
    private val client = OkHttpClient.Builder().followRedirects(true).build()

    suspend fun search(query: String): List<SearchResult> = withContext(Dispatchers.IO) {
        require(query.isNotBlank()) { "検索語を入力してください" }
        try {
            val instantResults = searchInstantAnswer(query)
            if (instantResults.isNotEmpty()) return@withContext instantResults
        } catch (_: Exception) {
            // The HTML/Lite fallback below is intentionally used when the official API has no general results.
        }

        val htmlErrors = mutableListOf<String>()
        for (endpoint in listOf("https://html.duckduckgo.com/html/", "https://lite.duckduckgo.com/lite/")) {
            try {
                val results = searchHtml(endpoint, query)
                if (results.isNotEmpty()) return@withContext results
            } catch (e: Exception) {
                htmlErrors += e.message ?: endpoint
            }
        }
        throw IOException("DuckDuckGoから検索結果を取得できませんでした: ${htmlErrors.joinToString(" / ")}")
    }

    private fun searchInstantAnswer(query: String): List<SearchResult> {
        val url = "https://api.duckduckgo.com/".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("format", "json")
            .addQueryParameter("no_html", "1")
            .addQueryParameter("skip_disambig", "1")
            .build()
        val root = JSONObject(get(url.toString()))
        val results = mutableListOf<SearchResult>()
        val abstract = root.optString("AbstractText")
        if (abstract.isNotBlank()) {
            results += SearchResult(root.optString("Heading", query), root.optString("AbstractURL"), abstract)
        }
        collectTopics(root.optJSONArray("RelatedTopics"), results)
        return results.distinctBy { it.url }.take(5)
    }

    private fun collectTopics(topics: JSONArray?, results: MutableList<SearchResult>) {
        if (topics == null) return
        for (index in 0 until topics.length()) {
            val topic = topics.getJSONObject(index)
            val text = topic.optString("Text")
            val url = topic.optString("FirstURL")
            if (text.isNotBlank() && url.isNotBlank()) {
                results += SearchResult(text, url, text)
            }
            collectTopics(topic.optJSONArray("Topics"), results)
        }
    }

    private fun searchHtml(endpoint: String, query: String): List<SearchResult> {
        val url = endpoint.toHttpUrl().newBuilder().addQueryParameter("q", query).build()
        val document = Jsoup.parse(get(url.toString()))
        val results = mutableListOf<SearchResult>()
        document.select("div.result").forEach { result ->
            val link = result.selectFirst("a.result__a")
            if (link != null) {
                results += SearchResult(
                    title = link.text(),
                    url = decodeDuckDuckGoUrl(link.attr("href")),
                    snippet = result.selectFirst("a.result__snippet")?.text().orEmpty(),
                )
            }
        }
        if (results.isEmpty()) {
            document.select("a.result-link").forEach { link ->
                results += SearchResult(
                    title = link.text(),
                    url = decodeDuckDuckGoUrl(link.attr("href")),
                    snippet = link.parent()?.parent()?.text().orEmpty(),
                )
            }
        }
        return results.filter { it.url.isNotBlank() }.distinctBy { it.url }.take(5)
    }

    private fun decodeDuckDuckGoUrl(value: String): String {
        if (value.startsWith("//")) return "https:$value"
        val uddg = value.substringAfter("uddg=", "").substringBefore('&')
        return if (uddg.isNotBlank()) {
            URLDecoder.decode(uddg, "UTF-8")
        } else {
            value
        }
    }

    private fun get(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36")
            .header("Accept", "text/html,application/json")
            .get()
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("DuckDuckGo HTTP ${response.code}")
            response.body?.string().orEmpty()
        }
    }
}
