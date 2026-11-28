package desu.inugram.core.lastfm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LastFmCoreTest {

    @Test
    fun parse_bio_tag_extracts_username_at_start_middle_and_end() {
        assertEquals("alice_99", LastFmCore.parseBioTag("#np:alice_99"))
        assertEquals("alice-1", LastFmCore.parseBioTag("hello #np:alice-1 world"))
        assertEquals("bob", LastFmCore.parseBioTag("listening to music #np:bob"))
        assertEquals("carol", LastFmCore.parseBioTag("#np:carol\nsecond line"))
    }

    @Test
    fun parse_bio_tag_ignores_embedded_tokens_without_boundary() {
        assertNull(LastFmCore.parseBioTag("email#np:alice"))
        assertNull(LastFmCore.parseBioTag("#np:alice!"))
        assertNull(LastFmCore.parseBioTag(""))
        assertNull(LastFmCore.parseBioTag(null))
    }

    @Test
    fun clean_bio_strips_np_tag_without_leaving_extra_spaces() {
        assertEquals("", LastFmCore.cleanBio("#np:alice"))
        assertEquals("hello world", LastFmCore.cleanBio("hello #np:alice world"))
        assertEquals("hello world", LastFmCore.cleanBio("#np:alice hello world"))
        assertEquals("hello world", LastFmCore.cleanBio("hello world #np:alice"))
    }

    @Test
    fun compute_target_bio_appends_replaces_removes_and_truncates_surrogate_pairs() {
        assertEquals("bio #np:newuser", LastFmCore.computeTargetBio("bio #np:olduser", "newuser", true, 70))
        assertEquals("bio", LastFmCore.computeTargetBio("bio #np:olduser", "olduser", false, 70))
        assertEquals("#np:alice", LastFmCore.computeTargetBio("", "alice", true, 70))

        // Emoji surrogate pair in bio must not be split mid-codepoint
        val emojiBio = "\uD83C\uDFB5\uD83C\uDFB6\uD83C\uDFA7 hello world"
        val truncated = LastFmCore.computeTargetBio(emojiBio, "bob", true, 12)
        assertTrue(truncated.endsWith("#np:bob"))
        assertTrue(LastFmCore.codePointCount(truncated) <= 12)
        // Verify valid UTF-16 (no unpaired surrogates)
        for (i in truncated.indices) {
            if (Character.isHighSurrogate(truncated[i])) {
                assertTrue(i + 1 < truncated.length && Character.isLowSurrogate(truncated[i + 1]))
            }
        }
    }

    @Test
    fun build_recent_tracks_url_encodes_params_and_uses_expected_endpoint() {
        val url = LastFmCore.buildRecentTracksUrl("user name+1", "secret&key=1")
        assertEquals(
            "https://ws.audioscrobbler.com/2.0/?method=user.getrecenttracks&user=user%20name%2B1&api_key=secret%26key%3D1&format=json&limit=1",
            url,
        )
    }

    @Test
    fun build_user_agent_uses_fagram_android_prefix() {
        assertEquals("FAgramAndroid/13.2.2", LastFmCore.buildUserAgent("13.2.2"))
    }

    @Test
    fun redact_api_key_masks_secret_in_logs() {
        val url = LastFmCore.buildRecentTracksUrl("alice", "my_secret_key_123")
        val redacted = LastFmCore.redactApiKey(url)
        assertTrue(!redacted.contains("my_secret_key_123"))
        assertTrue(redacted.contains("api_key=<redacted>"))
    }

    @Test
    fun resolve_api_key_prefers_personal_for_self_and_falls_back_when_shared_empty() {
        assertEquals("p-key" to "personal", LastFmCore.resolveApiKey("s-key", " p-key ", useOwnKey = true, isSelf = true))
        assertEquals("s-key" to "shared", LastFmCore.resolveApiKey("s-key", "p-key", useOwnKey = true, isSelf = false))
        assertEquals("s-key" to "shared", LastFmCore.resolveApiKey("s-key", "p-key", useOwnKey = false, isSelf = true))
        assertEquals("p-key" to "personal_fallback", LastFmCore.resolveApiKey("", "p-key", useOwnKey = true, isSelf = false))
        assertEquals("" to "none", LastFmCore.resolveApiKey("", "", useOwnKey = false, isSelf = true))
    }

    @Test
    fun parse_recent_tracks_parses_now_playing_array_response() {
        val json = """
            {
              "recenttracks": {
                "track": [
                  {
                    "artist": { "#text": "Daft Punk" },
                    "name": "One More Time",
                    "album": { "#text": "Discovery" },
                    "url": "https://www.last.fm/music/Daft+Punk/_/One+More+Time",
                    "@attr": { "nowplaying": "true" },
                    "image": [
                      { "size": "small", "#text": "https://img/small.png" },
                      { "size": "medium", "#text": "https://img/med.png" },
                      { "size": "large", "#text": "https://img/large.png" }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        val result = assertIs<LastFmParseResult.Ok>(LastFmCore.parseRecentTracksResponse(json, "alice"))
        assertEquals("One More Time", result.track.title)
        assertEquals("Daft Punk", result.track.artist)
        assertEquals("Discovery", result.track.album)
        assertEquals("https://img/large.png", result.track.coverUrl)
        assertTrue(result.track.isNowPlaying)
    }

    @Test
    fun parse_recent_tracks_parses_single_object_and_string_artist() {
        val json = """
            {
              "recenttracks": {
                "track": {
                  "artist": "Boards of Canada",
                  "name": "",
                  "album": { "#text": "" },
                  "image": [
                    { "size": "small", "#text": "https://img/s.png" },
                    { "size": "medium", "#text": "https://img/m.png" }
                  ]
                }
              }
            }
        """.trimIndent()
        val result = assertIs<LastFmParseResult.Ok>(LastFmCore.parseRecentTracksResponse(json, "bob user"))
        assertEquals("Unknown Track", result.track.title)
        assertEquals("Boards of Canada", result.track.artist)
        assertEquals("https://img/m.png", result.track.coverUrl)
        assertEquals("https://www.last.fm/user/bob%20user", result.track.trackUrl)
        assertTrue(!result.track.isNowPlaying)
    }

    @Test
    fun parse_recent_tracks_selects_large_then_medium_then_first_cover() {
        val json = """
            {
              "recenttracks": {
                "track": [
                  {
                    "artist": "Artist",
                    "name": "Track",
                    "image": [
                      { "size": "extralarge", "#text": "https://img/xl.png" },
                      { "size": "large", "#text": "" }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()
        val result = assertIs<LastFmParseResult.Ok>(LastFmCore.parseRecentTracksResponse(json, "alice"))
        assertEquals("https://img/xl.png", result.track.coverUrl)
    }

    @Test
    fun parse_recent_tracks_returns_api_error_for_lastfm_error_payload() {
        val json = """{"error": 10, "message": "Invalid API key - You must be granted a valid key by last.fm"}"""
        val err = assertIs<LastFmParseResult.ApiError>(LastFmCore.parseRecentTracksResponse(json, "alice"))
        assertEquals(10, err.code)
        assertTrue(err.message.contains("Invalid API key"))
    }

    @Test
    fun parse_recent_tracks_handles_empty_and_malformed_json() {
        assertIs<LastFmParseResult.Empty>(LastFmCore.parseRecentTracksResponse("""{"recenttracks":{"track":[]}}""", "alice"))
        assertIs<LastFmParseResult.Invalid>(LastFmCore.parseRecentTracksResponse("{bad json", "alice"))
    }
}
