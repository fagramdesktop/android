package desu.inugram.helpers.lastfm

import android.util.Log
import desu.inugram.core.lastfm.LastFmCore
import desu.inugram.core.lastfm.LastFmParseResult
import org.telegram.messenger.BuildVars
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

data class LastFmTrack(
    val title: String,
    val artist: String,
    val album: String,
    val trackUrl: String,
    val coverUrl: String?,
    val isNowPlaying: Boolean
)

object LastFmApiClient {
    private const val TAG = "FAgramLastFm"
    private const val CACHE_TTL_MS = 15_000L

    private data class CacheEntry(
        val timestamp: Long,
        val track: LastFmTrack
    )

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    interface Callback {
        fun onResult(track: LastFmTrack?)
    }

    @JvmStatic
    fun clearCache() {
        cache.clear()
        Log.d(TAG, "API cache cleared")
    }

    /**
     * Fetches current/recent track for [username].
     * Uses in-memory cache if queried within 15s TTL unless [forceRefresh] is true.
     */
    @JvmStatic
    fun fetchRecentTrack(account: Int, username: String, isSelf: Boolean, forceRefresh: Boolean, callback: Callback) {
        val trimmedUser = username.trim()
        if (trimmedUser.isEmpty()) {
            Log.d(TAG, "fetchRecentTrack skipped: empty username")
            callback.onResult(null)
            return
        }

        val cacheKey = trimmedUser.lowercase()
        if (!forceRefresh) {
            val cached = cache[cacheKey]
            val now = System.currentTimeMillis()
            if (cached != null && (now - cached.timestamp) < CACHE_TTL_MS) {
                Log.d(TAG, "fetchRecentTrack cache hit user=$trimmedUser ageMs=${now - cached.timestamp}")
                callback.onResult(cached.track)
                return
            }
        }

        val (apiKey, keySource) = LastFmStorage.resolveApiKeyWithSource(account, isSelf)
        if (apiKey.isEmpty()) {
            Log.w(TAG, "fetchRecentTrack aborted: no Last.fm API key (account=$account, isSelf=$isSelf, source=$keySource)")
            callback.onResult(null)
            return
        }

        Log.d(TAG, "fetchRecentTrack dispatch account=$account user=$trimmedUser isSelf=$isSelf force=$forceRefresh keySource=$keySource keyLen=${apiKey.length}")
        Utilities.globalQueue.postRunnable {
            val track = performFetch(trimmedUser, apiKey)
            if (track != null) {
                cache[cacheKey] = CacheEntry(System.currentTimeMillis(), track)
            } else {
                cache.remove(cacheKey)
            }
            callback.onResult(track)
        }
    }

    @JvmStatic
    fun fetchRecentTrack(account: Int, username: String, isSelf: Boolean, callback: Callback) {
        fetchRecentTrack(account, username, isSelf, false, callback)
    }

    @JvmStatic
    fun fetchRecentTrack(username: String, isSelf: Boolean, callback: Callback) {
        fetchRecentTrack(UserConfig.selectedAccount, username, isSelf, false, callback)
    }

    private fun performFetch(username: String, apiKey: String): LastFmTrack? {
        var conn: HttpURLConnection? = null
        try {
            val urlString = LastFmCore.buildRecentTracksUrl(username, apiKey)
            val userAgent = LastFmCore.buildUserAgent(BuildVars.BUILD_VERSION_STRING)
            Log.d(TAG, "HTTP GET ${LastFmCore.redactApiKey(urlString)} ua=$userAgent")
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("User-Agent", userAgent)
                connectTimeout = 10_000
                readTimeout = 10_000
            }

            val code = conn.responseCode
            if (code !in 200..299) {
                val errSnippet = runCatching {
                    conn.errorStream?.bufferedReader()?.use { it.readText() }?.take(200)
                }.getOrNull()
                Log.w(TAG, "HTTP error status=$code user=$username body=$errSnippet")
                return null
            }

            val bodyString = conn.inputStream.bufferedReader().use { it.readText() }
            return when (val parsed = LastFmCore.parseRecentTracksResponse(bodyString, username)) {
                is LastFmParseResult.Ok -> {
                    val t = parsed.track
                    Log.d(TAG, "HTTP OK user=$username title=${t.title} artist=${t.artist} nowPlaying=${t.isNowPlaying} hasCover=${!t.coverUrl.isNullOrEmpty()}")
                    LastFmTrack(
                        title = t.title,
                        artist = t.artist,
                        album = t.album,
                        trackUrl = t.trackUrl,
                        coverUrl = t.coverUrl,
                        isNowPlaying = t.isNowPlaying
                    )
                }
                is LastFmParseResult.ApiError -> {
                    Log.w(TAG, "Last.fm API error code=${parsed.code} msg=${parsed.message}")
                    null
                }
                LastFmParseResult.Empty -> {
                    Log.d(TAG, "Last.fm empty recenttracks for user=$username")
                    null
                }
                is LastFmParseResult.Invalid -> {
                    Log.w(TAG, "Last.fm invalid JSON for user=$username reason=${parsed.reason}")
                    null
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "HTTP request failed for user=$username: ${e.javaClass.simpleName}: ${e.message}")
            return null
        } finally {
            conn?.disconnect()
        }
    }
}
