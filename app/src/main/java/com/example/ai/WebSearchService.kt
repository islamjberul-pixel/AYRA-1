package com.example.ai

import com.example.data.repository.AyraSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class WebSearchHit(
    val title: String,
    val snippet: String,
    val url: String
)

sealed interface WebSearchResult {
    data class Success(val query: String, val hits: List<WebSearchHit>) : WebSearchResult
    data class NotConfigured(val reason: String, val browserSearchUrl: String) : WebSearchResult
    data class Error(val message: String, val browserSearchUrl: String) : WebSearchResult
}

class WebSearchService {
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    suspend fun search(query: String, settings: AyraSettings): WebSearchResult = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        val encodedQuery = java.net.URLEncoder.encode(cleanQuery, "UTF-8")
        val browserUrl = "https://www.google.com/search?q=$encodedQuery"

        val hasGoogleCse = settings.searchApiKey.isNotBlank() && settings.searchEngineId.isNotBlank()
        val hasCustomEndpoint = settings.searchApiEndpoint.isNotBlank()

        if (!hasGoogleCse && !hasCustomEndpoint) {
            return@withContext WebSearchResult.NotConfigured(
                reason = "Live web search API is not configured. Add a Google Custom Search API key & Engine ID (or custom search JSON endpoint) in Settings, or open the search in your browser.",
                browserSearchUrl = browserUrl
            )
        }

        val url = if (hasGoogleCse) {
            "https://www.googleapis.com/customsearch/v1"
                .toHttpUrlOrNull()!!
                .newBuilder()
                .addQueryParameter("key", settings.searchApiKey)
                .addQueryParameter("cx", settings.searchEngineId)
                .addQueryParameter("q", cleanQuery)
                .addQueryParameter("num", "5")
                .build()
        } else {
            val base = settings.searchApiEndpoint.toHttpUrlOrNull()
                ?: return@withContext WebSearchResult.Error("Invalid custom search endpoint URL.", browserUrl)
            base.newBuilder().addQueryParameter("q", cleanQuery).build()
        }

        val requestBuilder = Request.Builder().url(url).get()
        if (hasCustomEndpoint && settings.searchApiKey.isNotBlank()) {
            requestBuilder.addHeader("X-API-KEY", settings.searchApiKey)
        }

        return@withContext try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    return@use WebSearchResult.Error(
                        "Search provider returned HTTP ${response.code}.",
                        browserUrl
                    )
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) {
                    return@use WebSearchResult.Error("Search provider returned an empty response.", browserUrl)
                }

                val json = JSONObject(body)
                val itemsArray = json.optJSONArray("items") ?: json.optJSONArray("organic") ?: json.optJSONArray("results")
                val hits = mutableListOf<WebSearchHit>()
                if (itemsArray != null) {
                    for (i in 0 until minOf(itemsArray.length(), 5)) {
                        val item = itemsArray.optJSONObject(i) ?: continue
                        val title = item.optString("title").ifBlank { "Result ${i + 1}" }
                        val snippet = item.optString("snippet").ifBlank { item.optString("description") }
                        val link = item.optString("link").ifBlank { item.optString("url") }
                        if (link.isNotBlank()) {
                            hits.add(WebSearchHit(title = title, snippet = snippet, url = link))
                        }
                    }
                }
                if (hits.isEmpty()) {
                    WebSearchResult.Error("No search results found for \"$cleanQuery\".", browserUrl)
                } else {
                    WebSearchResult.Success(query = cleanQuery, hits = hits)
                }
            }
        } catch (e: Exception) {
            WebSearchResult.Error(e.localizedMessage ?: "Web search request failed.", browserUrl)
        }
    }
}
