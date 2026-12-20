package com.novamusic.player.data.discover

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Contract for any legitimate, artist-authorized or Creative Commons online music provider
 * plugged into NOVA MUSIC's Discover feature.
 */
interface DiscoverMusicProvider {
    val info: DiscoverProviderInfo

    suspend fun fetchFeaturedTracks(limit: Int = 10): List<DiscoverTrack>
    suspend fun fetchTrendingTracks(
        category: DiscoverCategory = DiscoverCategory.ALL,
        limit: Int = 20,
        offset: Int = 0
    ): DiscoverPageResult<DiscoverTrack>

    suspend fun fetchPopularAlbums(limit: Int = 12, offset: Int = 0): DiscoverPageResult<DiscoverAlbum>
    suspend fun fetchPopularArtists(limit: Int = 12, offset: Int = 0): DiscoverPageResult<DiscoverArtist>
    suspend fun fetchNewReleases(limit: Int = 16, offset: Int = 0): DiscoverPageResult<DiscoverTrack>
    suspend fun fetchAlbumTracks(album: DiscoverAlbum): List<DiscoverTrack>
    suspend fun fetchPlaylistTracks(playlist: DiscoverPlaylist): List<DiscoverTrack> = emptyList()
    suspend fun fetchArtistTracks(artist: DiscoverArtist, limit: Int = 40, offset: Int = 0): DiscoverPageResult<DiscoverTrack>
    suspend fun fetchArtistProfile(artist: DiscoverArtist, trackLimit: Int = 40, offset: Int = 0): DiscoverArtistProfile {
        val tracksPage = fetchArtistTracks(artist, limit = trackLimit, offset = offset)
        val allAlbums = runCatching { searchAlbums(artist.name, limit = 20, offset = 0).items }.getOrDefault(emptyList())
            .filter { DiscoverSearchEngine.scoreTextMatch(it.artist, artist.name) >= 70.0 }
        val (albums, singles) = DiscoverSearchEngine.partitionReleases(tracksPage.items, allAlbums)
        val collabs = tracksPage.items.filter { DiscoverSearchEngine.isCollaboration(it, artist.name) }
        val popular = tracksPage.items.sortedByDescending { it.playCount }.take(10)
        return DiscoverArtistProfile(
            artist = artist,
            popularTracks = popular,
            allTracks = tracksPage.items,
            albumsAndEps = albums,
            singles = singles,
            collaborations = collabs,
            relatedArtists = emptyList(),
            hasMoreTracks = tracksPage.hasMore,
            nextTracksOffset = tracksPage.nextOffset
        )
    }

    suspend fun fetchRecommendations(
        preferredGenres: List<String>,
        preferredArtists: List<String>,
        limit: Int = 16
    ): List<DiscoverTrack>

    suspend fun searchTracks(
        query: String,
        category: DiscoverCategory = DiscoverCategory.ALL,
        limit: Int = 25,
        offset: Int = 0
    ): DiscoverPageResult<DiscoverTrack>

    suspend fun searchAlbums(
        query: String,
        limit: Int = 20,
        offset: Int = 0
    ): DiscoverPageResult<DiscoverAlbum>

    suspend fun searchPlaylists(
        query: String,
        limit: Int = 20,
        offset: Int = 0
    ): DiscoverPageResult<DiscoverPlaylist> = DiscoverPageResult(emptyList(), null, false)

    suspend fun searchArtists(
        query: String,
        limit: Int = 20,
        offset: Int = 0
    ): DiscoverPageResult<DiscoverArtist>
}

data class DiscoverHttpResponse(
    val code: Int,
    val body: String
)

interface DiscoverHttpClient {
    fun isNetworkAvailable(): Boolean
    suspend fun getJson(url: String, headers: Map<String, String> = emptyMap()): String
    suspend fun getResponse(url: String, headers: Map<String, String> = emptyMap()): DiscoverHttpResponse =
        try {
            DiscoverHttpResponse(code = 200, body = getJson(url, headers))
        } catch (e: DiscoverException.RateLimited) {
            DiscoverHttpResponse(code = 429, body = e.message.orEmpty())
        } catch (e: DiscoverException.ApiError) {
            DiscoverHttpResponse(code = e.httpCode, body = e.message.orEmpty())
        }
    suspend fun downloadFile(
        url: String,
        destinationFile: File,
        headers: Map<String, String> = emptyMap(),
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit
    ): DownloadedFileInfo
}

data class DownloadedFileInfo(
    val file: File,
    val sizeBytes: Long,
    val mimeType: String?
)

class AndroidDiscoverHttpClient(
    private val context: Context
) : DiscoverHttpClient {

    override fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    override suspend fun getResponse(url: String, headers: Map<String, String>): DiscoverHttpResponse =
        withContext(Dispatchers.IO) {
            if (!DiscoverUrlValidator.isSafeHttpsUrl(url)) {
                throw SecurityException("Discover requests must use HTTPS.")
            }
            if (!isNetworkAvailable()) {
                throw DiscoverException.NoInternet()
            }

            var currentUrl = url
            var redirects = 0
            var connection: HttpURLConnection? = null
            try {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val conn = openConnection(currentUrl, headers)
                    val code = conn.responseCode
                    if (isRedirect(code)) {
                        val location = conn.getHeaderField("Location")
                        conn.disconnect()
                        if (location.isNullOrBlank()) {
                            throw IOException("Redirect response missing Location header.")
                        }
                        redirects++
                        if (redirects > MAX_REDIRECTS) {
                            throw IOException("Too many redirects while contacting music provider.")
                        }
                        val resolved = URI(currentUrl).resolve(location).toString()
                        if (!DiscoverUrlValidator.isSafeHttpsUrl(resolved)) {
                            throw SecurityException("Blocked redirect to non-HTTPS URL.")
                        }
                        currentUrl = resolved
                    } else {
                        connection = conn
                        break
                    }
                }

                val active = connection ?: throw IOException("Unable to open connection.")
                val code = active.responseCode
                val contentLength = active.contentLengthLong
                if (contentLength > MAX_JSON_BYTES) {
                    throw IOException("Provider response exceeds allowed size limit.")
                }
                val stream = if (code in 200..299) active.inputStream else active.errorStream
                val body = if (stream != null) {
                    stream.buffered().use { input ->
                        val buffer = ByteArray(8 * 1024)
                        val out = ByteArrayOutputStream()
                        var total = 0
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > MAX_JSON_BYTES) {
                                throw IOException("Provider response exceeded allowed size limit.")
                            }
                            out.write(buffer, 0, read)
                        }
                        out.toString(Charsets.UTF_8.name())
                    }
                } else {
                    ""
                }
                DiscoverHttpResponse(code = code, body = body)
            } finally {
                connection?.disconnect()
            }
        }

    override suspend fun getJson(url: String, headers: Map<String, String>): String {
        val response = getResponse(url, headers)
        if (response.code == 429) {
            throw DiscoverException.RateLimited()
        }
        if (response.code !in 200..299) {
            throw DiscoverException.ApiError(
                httpCode = response.code,
                message = "Music provider returned HTTP ${response.code}."
            )
        }
        return response.body
    }

    override suspend fun downloadFile(
        url: String,
        destinationFile: File,
        headers: Map<String, String>,
        onProgress: (bytesDownloaded: Long, totalBytes: Long) -> Unit
    ): DownloadedFileInfo = withContext(Dispatchers.IO) {
        if (!DiscoverUrlValidator.isSafeHttpsUrl(url)) {
            throw SecurityException("Track download URL must use HTTPS.")
        }
        if (!isNetworkAvailable()) {
            throw DiscoverException.NoInternet()
        }

        val parentDir = destinationFile.parentFile
        if (parentDir != null && !parentDir.exists()) {
            parentDir.mkdirs()
        }
        val partFile = File(parentDir, "${destinationFile.name}.part")

        var currentUrl = url
        var redirects = 0
        var activeConn: HttpURLConnection? = null
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                val conn = openConnection(currentUrl, headers)
                val code = conn.responseCode
                if (isRedirect(code)) {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (location.isNullOrBlank()) {
                        throw IOException("Download redirect missing Location header.")
                    }
                    redirects++
                    if (redirects > MAX_REDIRECTS) {
                        throw IOException("Too many redirects while downloading track.")
                    }
                    val resolved = URI(currentUrl).resolve(location).toString()
                    if (!DiscoverUrlValidator.isSafeHttpsUrl(resolved)) {
                        throw SecurityException("Blocked download redirect to non-HTTPS URL.")
                    }
                    currentUrl = resolved
                } else {
                    activeConn = conn
                    break
                }
            }

            val conn = activeConn ?: throw IOException("Unable to open download connection.")
            val code = conn.responseCode
            if (code == 403 || code == 404) {
                throw DiscoverException.DownloadNotPermitted(
                    "Download is unavailable or not permitted for this track (HTTP $code)."
                )
            }
            if (code == 429) {
                throw DiscoverException.RateLimited()
            }
            if (code !in 200..299) {
                throw DiscoverException.ApiError(
                    httpCode = code,
                    message = "Track download failed (HTTP $code)."
                )
            }

            val contentType = conn.contentType?.lowercase()?.substringBefore(';')?.trim()
            if (contentType != null && contentType.contains("text/html")) {
                throw IOException("Expected audio stream but received HTML response.")
            }

            val totalBytes = conn.contentLengthLong
            if (totalBytes > MAX_AUDIO_BYTES) {
                throw IOException("Track file exceeds maximum supported size (200 MB).")
            }

            var downloaded = 0L
            var lastReported = 0L
            onProgress(0L, totalBytes)

            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read == -1) break
                        downloaded += read.toLong()
                        if (downloaded > MAX_AUDIO_BYTES) {
                            throw IOException("Track file exceeded maximum supported size (200 MB).")
                        }
                        output.write(buffer, 0, read)
                        if (downloaded - lastReported >= 64 * 1024L || (totalBytes > 0L && downloaded >= totalBytes)) {
                            lastReported = downloaded
                            onProgress(downloaded, totalBytes)
                        }
                    }
                    output.flush()
                }
            }

            if (downloaded <= 0L) {
                partFile.delete()
                throw IOException("Downloaded audio file is empty.")
            }

            if (destinationFile.exists()) {
                destinationFile.delete()
            }
            if (!partFile.renameTo(destinationFile)) {
                partFile.copyTo(destinationFile, overwrite = true)
                partFile.delete()
            }
            onProgress(downloaded, totalBytes.takeIf { it > 0L } ?: downloaded)
            DownloadedFileInfo(file = destinationFile, sizeBytes = destinationFile.length(), mimeType = contentType)
        } catch (t: Throwable) {
            runCatching { partFile.delete() }
            throw t
        } finally {
            activeConn?.disconnect()
        }
    }

    private fun openConnection(url: String, headers: Map<String, String>): HttpURLConnection {
        val conn = (URL(url).openConnection() as HttpURLConnection)
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 12_000
        conn.readTimeout = 20_000
        conn.requestMethod = "GET"
        conn.setRequestProperty("Accept", "application/json, audio/*;q=0.9, */*;q=0.8")
        conn.setRequestProperty("User-Agent", "NOVA-MUSIC-Android/1.0")
        headers.forEach { (key, value) ->
            if (key.isNotBlank() && value.isNotBlank()) {
                conn.setRequestProperty(key, value)
            }
        }
        return conn
    }

    private fun isRedirect(code: Int): Boolean = code in setOf(
        HttpURLConnection.HTTP_MOVED_PERM,
        HttpURLConnection.HTTP_MOVED_TEMP,
        HttpURLConnection.HTTP_SEE_OTHER,
        307,
        308
    )

    companion object {
        private const val MAX_REDIRECTS = 5
        private const val MAX_JSON_BYTES = 4 * 1024 * 1024
        private const val MAX_AUDIO_BYTES = 200L * 1024L * 1024L
    }
}

/**
 * Explicit unconfigured fallback that never invents fake tracks.
 */
class UnconfiguredDiscoverProvider(
    override val info: DiscoverProviderInfo = DiscoverProviderInfo(
        id = "unconfigured",
        displayName = "No Provider Configured",
        attributionText = "Configure a legitimate music provider to enable streaming.",
        requiresUserApiKey = true,
        isConfigured = false,
        setupInstructions = "Set NOVA_DISCOVER_BACKEND_URL (recommended), NOVA_JAMENDO_CLIENT_ID, " +
            "or NOVA_DISCOVER_PROVIDER=audius in Gradle properties or environment variables."
    )
) : DiscoverMusicProvider {

    private fun unconfigured(): Nothing =
        throw DiscoverException.ProviderNotConfigured(
            info.setupInstructions ?: "No online music provider is configured."
        )

    override suspend fun fetchFeaturedTracks(limit: Int): List<DiscoverTrack> = unconfigured()
    override suspend fun fetchTrendingTracks(category: DiscoverCategory, limit: Int, offset: Int): DiscoverPageResult<DiscoverTrack> = unconfigured()
    override suspend fun fetchPopularAlbums(limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> = unconfigured()
    override suspend fun fetchPopularArtists(limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> = unconfigured()
    override suspend fun fetchNewReleases(limit: Int, offset: Int): DiscoverPageResult<DiscoverTrack> = unconfigured()
    override suspend fun fetchAlbumTracks(album: DiscoverAlbum): List<DiscoverTrack> = unconfigured()
    override suspend fun fetchPlaylistTracks(playlist: DiscoverPlaylist): List<DiscoverTrack> = unconfigured()
    override suspend fun fetchArtistTracks(artist: DiscoverArtist, limit: Int, offset: Int): DiscoverPageResult<DiscoverTrack> = unconfigured()
    override suspend fun fetchArtistProfile(artist: DiscoverArtist, trackLimit: Int, offset: Int): DiscoverArtistProfile = unconfigured()
    override suspend fun fetchRecommendations(preferredGenres: List<String>, preferredArtists: List<String>, limit: Int): List<DiscoverTrack> = unconfigured()
    override suspend fun searchTracks(query: String, category: DiscoverCategory, limit: Int, offset: Int): DiscoverPageResult<DiscoverTrack> = unconfigured()
    override suspend fun searchAlbums(query: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverAlbum> = unconfigured()
    override suspend fun searchPlaylists(query: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverPlaylist> = unconfigured()
    override suspend fun searchArtists(query: String, limit: Int, offset: Int): DiscoverPageResult<DiscoverArtist> = unconfigured()
}
