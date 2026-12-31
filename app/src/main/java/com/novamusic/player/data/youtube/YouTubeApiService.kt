package com.novamusic.player.data.youtube

import com.novamusic.player.data.discover.DiscoverException
import com.novamusic.player.data.discover.DiscoverHttpClient
import com.novamusic.player.data.discover.DiscoverHttpResponse
import org.json.JSONObject
import java.io.IOException

/**
 * Lightweight YouTube Data API v3 client built on NOVA MUSIC's existing [DiscoverHttpClient].
 *
 * Quota notes:
 * - `videos.list` (`chart=mostPopular` or batched `id=...`) costs 1 quota unit per call.
 * - `search.list` costs 100 quota units per call, so callers should debounce, cache, and paginate manually.
 */
class YouTubeApiService(
    private val httpClient: DiscoverHttpClient,
    private val configProvider: () -> YouTubeConfig
) {
    val config: YouTubeConfig
        get() = configProvider()

    val isConfigured: Boolean
        get() = configProvider().isConfigured

    suspend fun fetchTrendingMusic(
        regionCode: String = configProvider().normalizedRegionCode,
        maxResults: Int = 15,
        pageToken: String? = null
    ): YouTubeSearchPage {
        val cfg = requireConfig()
        val safeMax = maxResults.coerceIn(1, 25)
        val params = linkedMapOf(
            "part" to "snippet,contentDetails,statistics",
            "chart" to "mostPopular",
            "videoCategoryId" to MUSIC_CATEGORY_ID,
            "regionCode" to regionCode.trim().uppercase().ifBlank { cfg.normalizedRegionCode },
            "maxResults" to safeMax.toString(),
            "key" to cfg.apiKey.trim()
        )
        if (!pageToken.isNullOrBlank()) {
            params["pageToken"] = pageToken.trim()
        }
        val response = executeGet("$BASE_URL/videos", params, cfg)
        return parseVideosListResponse(response.body)
    }

    suspend fun searchMusicVideos(
        query: String,
        maxResults: Int = 15,
        pageToken: String? = null,
        order: YouTubeSearchOrder = YouTubeSearchOrder.RELEVANCE,
        regionCode: String? = configProvider().effectiveSearchRegionCode,
        publishedAfterIso: String? = null,
        videoCategoryId: String? = null,
        videoEmbeddableOnly: Boolean = false
    ): YouTubeSearchPage {
        val cfg = requireConfig()
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            return YouTubeSearchPage(items = emptyList(), nextPageToken = null, totalResults = 0)
        }
        val safeMax = maxResults.coerceIn(1, 25)
        val params = linkedMapOf(
            "part" to "snippet",
            "type" to "video",
            "safeSearch" to "none",
            "order" to order.apiValue,
            "maxResults" to safeMax.toString(),
            "q" to cleanQuery,
            "key" to cfg.apiKey.trim()
        )
        if (!videoCategoryId.isNullOrBlank()) {
            params["videoCategoryId"] = videoCategoryId.trim()
        }
        if (videoEmbeddableOnly) {
            params["videoEmbeddable"] = "true"
        }
        if (!pageToken.isNullOrBlank()) {
            params["pageToken"] = pageToken.trim()
        }
        if (!regionCode.isNullOrBlank()) {
            params["regionCode"] = regionCode.trim().uppercase()
        }
        if (!publishedAfterIso.isNullOrBlank()) {
            params["publishedAfter"] = publishedAfterIso.trim()
        }

        val response = executeGet("$BASE_URL/search", params, cfg)
        val page = parseSearchResponse(response.body)
        return enrichPageWithDetails(page)
    }

    /** Resolves a channel's canonical uploads playlist ID via `channels.list` (1 quota unit). */
    suspend fun fetchUploadsPlaylistId(channelId: String): String? {
        val cleanChannelId = channelId.trim()
        if (!YouTubeUrlBuilder.isValidChannelId(cleanChannelId)) return null
        val cfg = requireConfig()
        val params = linkedMapOf(
            "part" to "contentDetails",
            "id" to cleanChannelId,
            "key" to cfg.apiKey.trim()
        )
        val response = executeGet("$BASE_URL/channels", params, cfg)
        return parseUploadsPlaylistId(response.body)
            ?: YouTubeUrlBuilder.uploadsPlaylistIdFromChannelId(cleanChannelId)
    }

    /** Fetches chronological uploads from a channel's uploads playlist via `playlistItems.list` (1 quota unit). */
    suspend fun fetchChannelUploads(
        channelId: String,
        maxResults: Int = 15,
        pageToken: String? = null
    ): YouTubeSearchPage {
        val cleanChannelId = channelId.trim()
        if (!YouTubeUrlBuilder.isValidChannelId(cleanChannelId)) {
            throw YouTubeException.BadRequest("Invalid YouTube channel ID.")
        }
        val cfg = requireConfig()
        val uploadsPlaylistId = fetchUploadsPlaylistId(cleanChannelId)
            ?: YouTubeUrlBuilder.uploadsPlaylistIdFromChannelId(cleanChannelId)
            ?: return YouTubeSearchPage(items = emptyList())
        val safeMax = maxResults.coerceIn(1, 50)
        val params = linkedMapOf(
            "part" to "snippet,contentDetails",
            "playlistId" to uploadsPlaylistId,
            "maxResults" to safeMax.toString(),
            "key" to cfg.apiKey.trim()
        )
        if (!pageToken.isNullOrBlank()) {
            params["pageToken"] = pageToken.trim()
        }
        val response = executeGet("$BASE_URL/playlistItems", params, cfg)
        val page = parsePlaylistItemsResponse(response.body)
        return enrichPageWithDetails(page)
    }

    private suspend fun enrichPageWithDetails(page: YouTubeSearchPage): YouTubeSearchPage {
        // Enrich durations, view counts, category, and publishedAt with a single batched videos.list call (1 quota unit).
        val ids = page.items.map { it.videoId }.distinct()
        if (ids.isEmpty()) return page
        val detailsMap = runCatching { fetchVideoDetails(ids) }.getOrDefault(emptyMap())
        if (detailsMap.isEmpty()) return page

        val enriched = page.items.map { item ->
            val details = detailsMap[item.videoId]
            if (details != null) {
                item.copy(
                    durationMs = details.durationMs.takeIf { it > 0L } ?: item.durationMs,
                    viewCount = details.viewCount.takeIf { it > 0L } ?: item.viewCount,
                    thumbnailUrl = item.thumbnailUrl ?: details.thumbnailUrl,
                    publishedAt = details.publishedAt?.takeIf { it.isNotBlank() } ?: item.publishedAt,
                    categoryId = details.categoryId.ifBlank { item.categoryId },
                    liveBroadcastContent = details.liveBroadcastContent.takeIf { it.isNotBlank() } ?: item.liveBroadcastContent,
                    description = item.description.ifBlank { details.description.orEmpty() },
                    embeddable = details.embeddable ?: item.embeddable,
                    privacyStatus = details.privacyStatus.ifBlank { item.privacyStatus }
                )
            } else {
                item
            }
        }
        return page.copy(items = enriched)
    }

    suspend fun fetchVideoDetails(videoIds: List<String>): Map<String, VideoMetadataEnrichment> {
        val cleanIds = videoIds.map { it.trim() }.filter { YouTubeUrlBuilder.isValidVideoId(it) }.distinct()
        if (cleanIds.isEmpty()) return emptyMap()
        val cfg = requireConfig()
        val result = LinkedHashMap<String, VideoMetadataEnrichment>()
        cleanIds.chunked(50).forEach { batch ->
            val params = linkedMapOf(
                "part" to "contentDetails,statistics,snippet,status",
                "id" to batch.joinToString(","),
                "key" to cfg.apiKey.trim()
            )
            val response = executeGet("$BASE_URL/videos", params, cfg)
            result.putAll(parseVideoDetailsResponse(response.body))
        }
        return result
    }

    private fun requireConfig(): YouTubeConfig {
        val cfg = configProvider()
        if (!cfg.isConfigured) {
            throw YouTubeException.MissingApiKey()
        }
        return cfg
    }

    private suspend fun executeGet(
        endpoint: String,
        params: Map<String, String>,
        cfg: YouTubeConfig
    ): DiscoverHttpResponse {
        val query = params.entries.joinToString("&") { (k, v) ->
            "${YouTubeUrlBuilder.encodeParam(k)}=${YouTubeUrlBuilder.encodeParam(v)}"
        }
        val headers = buildMap {
            val pkg = cfg.androidPackageName?.trim()
            val cert = cfg.androidCertSha1?.trim()
            if (!pkg.isNullOrBlank()) {
                put("X-Android-Package", pkg)
            }
            if (!cert.isNullOrBlank()) {
                put("X-Android-Cert", cert)
            }
        }
        val response = try {
            httpClient.getResponse("$endpoint?$query", headers)
        } catch (e: DiscoverException.NoInternet) {
            throw YouTubeException.NetworkError("No internet connection. Connect to search YouTube music.", e)
        } catch (e: DiscoverException.RateLimited) {
            throw YouTubeException.QuotaExceeded()
        } catch (e: IOException) {
            throw YouTubeException.NetworkError("Network error while contacting YouTube. Please retry.", e)
        } catch (e: SecurityException) {
            throw YouTubeException.NetworkError("Blocked insecure connection to YouTube API.", e)
        }

        if (response.code !in 200..299) {
            throw parseErrorResponse(response.code, response.body)
        }
        return response
    }

    data class VideoMetadataEnrichment(
        val durationMs: Long,
        val viewCount: Long,
        val thumbnailUrl: String?,
        val categoryId: String = "",
        val liveBroadcastContent: String = "none",
        val description: String? = null,
        val publishedAt: String? = null,
        val embeddable: Boolean? = null,
        val privacyStatus: String = ""
    )

    companion object {
        const val BASE_URL = "https://www.googleapis.com/youtube/v3"
        const val MUSIC_CATEGORY_ID = "10"

        fun parseSearchResponse(rawJson: String): YouTubeSearchPage {
            val root = JSONObject(rawJson)
            val nextPageToken = root.safeOptString("nextPageToken").takeIf { it.isNotBlank() }
            val pageInfo = root.optJSONObject("pageInfo")
            val totalResults = pageInfo?.optInt("totalResults", 0) ?: 0
            val itemsArray = root.optJSONArray("items")
            val items = mutableListOf<YouTubeVideoItem>()
            if (itemsArray != null) {
                for (i in 0 until itemsArray.length()) {
                    val obj = itemsArray.optJSONObject(i) ?: continue
                    val idObj = obj.optJSONObject("id") ?: continue
                    val kind = idObj.safeOptString("kind").trim()
                    if (kind.isNotEmpty() && !kind.equals("youtube#video", ignoreCase = true)) continue
                    val videoId = idObj.safeOptString("videoId").trim()
                    if (!YouTubeUrlBuilder.isValidVideoId(videoId)) continue
                    val snippet = obj.optJSONObject("snippet") ?: continue
                    val rawTitle = snippet.safeOptString("title").trim()
                    val channelTitle = snippet.safeOptString("channelTitle").trim()
                    val channelId = snippet.safeOptString("channelId").trim()
                    val publishedAt = snippet.safeOptString("publishedAt").takeIf { it.isNotBlank() }
                    val description = snippet.safeOptString("description").trim()
                    val liveBroadcastContent = snippet.safeOptString("liveBroadcastContent", "none").trim().ifBlank { "none" }
                    val thumb = extractBestThumbnail(snippet.optJSONObject("thumbnails"), videoId)
                    items.add(
                        YouTubeVideoItem(
                            videoId = videoId,
                            title = YouTubeUrlBuilder.decodeHtmlEntities(rawTitle.ifBlank { "Untitled Video" }),
                            channelTitle = YouTubeUrlBuilder.decodeHtmlEntities(channelTitle.ifBlank { "YouTube" }),
                            channelId = channelId,
                            thumbnailUrl = thumb,
                            publishedAt = publishedAt,
                            description = YouTubeUrlBuilder.decodeHtmlEntities(description),
                            kind = kind.ifBlank { "youtube#video" },
                            liveBroadcastContent = liveBroadcastContent
                        )
                    )
                }
            }
            return YouTubeSearchPage(
                items = items.distinctBy { it.videoId },
                nextPageToken = nextPageToken,
                totalResults = totalResults
            )
        }

        fun parseVideosListResponse(rawJson: String): YouTubeSearchPage {
            val root = JSONObject(rawJson)
            val nextPageToken = root.safeOptString("nextPageToken").takeIf { it.isNotBlank() }
            val pageInfo = root.optJSONObject("pageInfo")
            val totalResults = pageInfo?.optInt("totalResults", 0) ?: 0
            val itemsArray = root.optJSONArray("items")
            val items = mutableListOf<YouTubeVideoItem>()
            if (itemsArray != null) {
                for (i in 0 until itemsArray.length()) {
                    val obj = itemsArray.optJSONObject(i) ?: continue
                    val kind = obj.safeOptString("kind").trim()
                    if (kind.isNotEmpty() && !kind.equals("youtube#video", ignoreCase = true)) continue
                    val videoId = obj.safeOptString("id").trim()
                    if (!YouTubeUrlBuilder.isValidVideoId(videoId)) continue
                    val snippet = obj.optJSONObject("snippet") ?: continue
                    val contentDetails = obj.optJSONObject("contentDetails")
                    val statistics = obj.optJSONObject("statistics")
                    val rawTitle = snippet.safeOptString("title").trim()
                    val channelTitle = snippet.safeOptString("channelTitle").trim()
                    val channelId = snippet.safeOptString("channelId").trim()
                    val publishedAt = snippet.safeOptString("publishedAt").takeIf { it.isNotBlank() }
                    val description = snippet.safeOptString("description").trim()
                    val categoryId = snippet.safeOptString("categoryId").trim()
                    val liveBroadcastContent = snippet.safeOptString("liveBroadcastContent", "none").trim().ifBlank { "none" }
                    val durationMs = YouTubeDurationParser.parseIso8601ToMillis(contentDetails?.safeOptString("duration"))
                    val viewCount = statistics?.safeOptString("viewCount")?.toLongOrNull() ?: 0L
                    val thumb = extractBestThumbnail(snippet.optJSONObject("thumbnails"), videoId)
                    val statusObj = obj.optJSONObject("status")
                    val embeddable = if (statusObj != null && statusObj.has("embeddable") && !statusObj.isNull("embeddable")) {
                        statusObj.optBoolean("embeddable")
                    } else null
                    val privacyStatus = statusObj?.safeOptString("privacyStatus")?.trim().orEmpty()
                    items.add(
                        YouTubeVideoItem(
                            videoId = videoId,
                            title = YouTubeUrlBuilder.decodeHtmlEntities(rawTitle.ifBlank { "Untitled Video" }),
                            channelTitle = YouTubeUrlBuilder.decodeHtmlEntities(channelTitle.ifBlank { "YouTube" }),
                            channelId = channelId,
                            thumbnailUrl = thumb,
                            publishedAt = publishedAt,
                            durationMs = durationMs,
                            viewCount = viewCount,
                            description = YouTubeUrlBuilder.decodeHtmlEntities(description),
                            categoryId = categoryId,
                            kind = kind.ifBlank { "youtube#video" },
                            liveBroadcastContent = liveBroadcastContent,
                            embeddable = embeddable,
                            privacyStatus = privacyStatus
                        )
                    )
                }
            }
            return YouTubeSearchPage(
                items = items.distinctBy { it.videoId },
                nextPageToken = nextPageToken,
                totalResults = totalResults
            )
        }

        fun parseVideoDetailsResponse(rawJson: String): Map<String, VideoMetadataEnrichment> {
            val root = JSONObject(rawJson)
            val itemsArray = root.optJSONArray("items") ?: return emptyMap()
            val map = LinkedHashMap<String, VideoMetadataEnrichment>()
            for (i in 0 until itemsArray.length()) {
                val obj = itemsArray.optJSONObject(i) ?: continue
                val videoId = obj.safeOptString("id").trim()
                if (!YouTubeUrlBuilder.isValidVideoId(videoId)) continue
                val contentDetails = obj.optJSONObject("contentDetails")
                val statistics = obj.optJSONObject("statistics")
                val snippet = obj.optJSONObject("snippet")
                val durationMs = YouTubeDurationParser.parseIso8601ToMillis(contentDetails?.safeOptString("duration"))
                val viewCount = statistics?.safeOptString("viewCount")?.toLongOrNull() ?: 0L
                val thumb = extractBestThumbnail(snippet?.optJSONObject("thumbnails"), videoId)
                val categoryId = snippet?.safeOptString("categoryId")?.trim().orEmpty()
                val liveBroadcastContent = snippet?.safeOptString("liveBroadcastContent", "none")?.trim()?.ifBlank { "none" } ?: "none"
                val publishedAt = snippet?.safeOptString("publishedAt")?.trim()?.takeIf { it.isNotBlank() }
                val description = snippet?.safeOptString("description")?.trim()?.takeIf { it.isNotBlank() }
                    ?.let { YouTubeUrlBuilder.decodeHtmlEntities(it) }
                val statusObj = obj.optJSONObject("status")
                val embeddable = if (statusObj != null && statusObj.has("embeddable") && !statusObj.isNull("embeddable")) {
                    statusObj.optBoolean("embeddable")
                } else null
                val privacyStatus = statusObj?.safeOptString("privacyStatus")?.trim().orEmpty()
                map[videoId] = VideoMetadataEnrichment(
                    durationMs = durationMs,
                    viewCount = viewCount,
                    thumbnailUrl = thumb,
                    categoryId = categoryId,
                    liveBroadcastContent = liveBroadcastContent,
                    description = description,
                    publishedAt = publishedAt,
                    embeddable = embeddable,
                    privacyStatus = privacyStatus
                )
            }
            return map
        }

        fun parseUploadsPlaylistId(rawJson: String): String? {
            val root = JSONObject(rawJson)
            val itemsArray = root.optJSONArray("items") ?: return null
            if (itemsArray.length() == 0) return null
            val first = itemsArray.optJSONObject(0) ?: return null
            return first.optJSONObject("contentDetails")
                ?.optJSONObject("relatedPlaylists")
                ?.safeOptString("uploads")
                ?.trim()
                ?.takeIf { it.isNotBlank() }
        }

        fun parsePlaylistItemsResponse(rawJson: String): YouTubeSearchPage {
            val root = JSONObject(rawJson)
            val nextPageToken = root.safeOptString("nextPageToken").takeIf { it.isNotBlank() }
            val pageInfo = root.optJSONObject("pageInfo")
            val totalResults = pageInfo?.optInt("totalResults", 0) ?: 0
            val itemsArray = root.optJSONArray("items")
            val items = mutableListOf<YouTubeVideoItem>()
            if (itemsArray != null) {
                for (i in 0 until itemsArray.length()) {
                    val obj = itemsArray.optJSONObject(i) ?: continue
                    val snippet = obj.optJSONObject("snippet") ?: continue
                    val contentDetails = obj.optJSONObject("contentDetails")
                    val rawTitle = snippet.safeOptString("title").trim()
                    if (rawTitle.equals("Deleted video", ignoreCase = true) ||
                        rawTitle.equals("Private video", ignoreCase = true)
                    ) {
                        continue
                    }
                    val videoId = contentDetails?.safeOptString("videoId")?.trim().orEmpty()
                        .ifBlank { snippet.optJSONObject("resourceId")?.safeOptString("videoId")?.trim().orEmpty() }
                    if (!YouTubeUrlBuilder.isValidVideoId(videoId)) continue
                    val channelTitle = snippet.safeOptString("videoOwnerChannelTitle").trim()
                        .ifBlank { snippet.safeOptString("channelTitle").trim() }
                    val channelId = snippet.safeOptString("videoOwnerChannelId").trim()
                        .ifBlank { snippet.safeOptString("channelId").trim() }
                    val publishedAt = contentDetails?.safeOptString("videoPublishedAt")?.trim()?.takeIf { it.isNotBlank() }
                        ?: snippet.safeOptString("publishedAt").trim().takeIf { it.isNotBlank() }
                    val description = snippet.safeOptString("description").trim()
                    val thumb = extractBestThumbnail(snippet.optJSONObject("thumbnails"), videoId)
                    items.add(
                        YouTubeVideoItem(
                            videoId = videoId,
                            title = YouTubeUrlBuilder.decodeHtmlEntities(rawTitle.ifBlank { "Untitled Video" }),
                            channelTitle = YouTubeUrlBuilder.decodeHtmlEntities(channelTitle.ifBlank { "YouTube" }),
                            channelId = channelId,
                            thumbnailUrl = thumb,
                            publishedAt = publishedAt,
                            description = YouTubeUrlBuilder.decodeHtmlEntities(description)
                        )
                    )
                }
            }
            return YouTubeSearchPage(
                items = items.distinctBy { it.videoId },
                nextPageToken = nextPageToken,
                totalResults = totalResults
            )
        }

        fun parseErrorResponse(httpCode: Int, rawBody: String): YouTubeException {
            var reason: String? = null
            var apiMessage: String? = null
            runCatching {
                val root = JSONObject(rawBody)
                val errorObj = root.optJSONObject("error")
                apiMessage = errorObj?.safeOptString("message")?.takeIf { it.isNotBlank() }
                val errorsArr = errorObj?.optJSONArray("errors")
                if (errorsArr != null && errorsArr.length() > 0) {
                    reason = errorsArr.optJSONObject(0)?.safeOptString("reason")?.takeIf { it.isNotBlank() }
                }
                if (reason.isNullOrBlank()) {
                    val detailsArr = errorObj?.optJSONArray("details")
                    if (detailsArr != null) {
                        for (i in 0 until detailsArr.length()) {
                            val detailReason = detailsArr.optJSONObject(i)?.safeOptString("reason")
                            if (!detailReason.isNullOrBlank()) {
                                reason = detailReason
                                break
                            }
                        }
                    }
                }
            }
            val cleanMessage = apiMessage?.let { YouTubeUrlBuilder.decodeHtmlEntities(it) }
            val normalizedReason = reason?.trim()?.lowercase().orEmpty()

            if (normalizedReason in setOf(
                    "quotaexceeded",
                    "quota_exceeded",
                    "dailylimitexceeded",
                    "dailylimitexceededunreg",
                    "ratelimitexceeded",
                    "rate_limit_exceeded"
                )
            ) {
                return YouTubeException.QuotaExceeded()
            }
            if (normalizedReason in setOf(
                    "keyinvalid",
                    "api_key_invalid",
                    "badrequestkeyinvalid",
                    "iprefererblocked",
                    "androidclientnotfound"
                )
            ) {
                return YouTubeException.InvalidApiKey()
            }
            if (normalizedReason in setOf(
                    "accessnotconfigured",
                    "access_not_configured",
                    "servicedisabled",
                    "service_disabled"
                )
            ) {
                return YouTubeException.AccessNotConfigured()
            }

            return when (httpCode) {
                400 -> YouTubeException.BadRequest(
                    cleanMessage ?: "Invalid YouTube API request (HTTP 400). Check your query or API key configuration."
                )
                401 -> YouTubeException.Unauthorized(
                    cleanMessage ?: "YouTube API authorization failed (HTTP 401). Verify your API key."
                )
                403 -> YouTubeException.Forbidden(
                    cleanMessage ?: "YouTube API access denied (HTTP 403). Verify API key restrictions and quota."
                )
                429 -> YouTubeException.QuotaExceeded()
                else -> YouTubeException.ApiError(
                    httpCode = httpCode,
                    reason = reason,
                    message = cleanMessage ?: "YouTube API error (HTTP $httpCode)."
                )
            }
        }

        private fun extractBestThumbnail(thumbs: JSONObject?, videoId: String): String {
            if (thumbs != null) {
                for (key in listOf("maxres", "standard", "high", "medium", "default")) {
                    val url = thumbs.optJSONObject(key)?.safeOptString("url")?.trim()
                    if (!url.isNullOrBlank() && url.startsWith("https://", ignoreCase = true)) {
                        return url
                    }
                }
            }
            return YouTubeUrlBuilder.fallbackThumbnailUrl(videoId)
        }

        private fun JSONObject.safeOptString(key: String, fallback: String = ""): String {
            if (isNull(key)) return fallback
            return optString(key, fallback) ?: fallback
        }
    }
}
