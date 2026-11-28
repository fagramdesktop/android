package desu.inugram.core.lastfm

import java.net.URLEncoder

data class LastFmTrackData(
    val title: String,
    val artist: String,
    val album: String,
    val trackUrl: String,
    val coverUrl: String?,
    val isNowPlaying: Boolean,
)

sealed class LastFmParseResult {
    data class Ok(val track: LastFmTrackData) : LastFmParseResult()
    data class ApiError(val code: Int, val message: String) : LastFmParseResult()
    object Empty : LastFmParseResult()
    data class Invalid(val reason: String) : LastFmParseResult()
}

object LastFmCore {
    const val BASE_URL = "https://ws.audioscrobbler.com/2.0/"

    // Matches #np:<username> at start or after whitespace, ending at whitespace or end-of-string.
    private val BIO_TAG_PARSE_REGEX = Regex("""(?:^|\s)#np:([a-zA-Z0-9_\-]+)(?=\s|$)""")
    private val BIO_TAG_STRIP_REGEX = Regex("""(?:^|\s+)#np:[a-zA-Z0-9_\-]+(?=\s|$)""")
    private val API_KEY_PARAM_REGEX = Regex("""([?&]api_key=)[^&]*""")

    fun parseBioTag(about: String?): String? {
        if (about.isNullOrEmpty()) return null
        return BIO_TAG_PARSE_REGEX.find(about)?.groupValues?.getOrNull(1)
    }

    fun cleanBio(bio: String?): String {
        if (bio.isNullOrEmpty()) return ""
        return bio.replace(BIO_TAG_STRIP_REGEX, " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    fun codePointCount(text: String): Int = Character.codePointCount(text, 0, text.length)

    fun truncateToCodePoints(text: String, maxCodePoints: Int): String {
        if (maxCodePoints <= 0) return ""
        var codePoints = 0
        var offset = 0
        while (offset < text.length) {
            val cp = text.codePointAt(offset)
            codePoints++
            if (codePoints > maxCodePoints) {
                return text.substring(0, offset)
            }
            offset += Character.charCount(cp)
        }
        return text
    }

    fun computeTargetBio(currentBio: String, username: String, showOnProfile: Boolean, limit: Int): String {
        val cleaned = cleanBio(currentBio)
        val trimmedUser = username.trim()

        if (!showOnProfile || trimmedUser.isEmpty()) {
            return cleaned
        }

        val tag = "#np:$trimmedUser"
        if (cleaned.isEmpty()) {
            return if (codePointCount(tag) <= limit) tag else truncateToCodePoints(tag, limit)
        }

        val candidate = "$cleaned $tag"
        if (codePointCount(candidate) <= limit) {
            return candidate
        }

        val tagLen = codePointCount(tag)
        val availableForBio = limit - 1 - tagLen // 1 for space
        if (availableForBio > 0) {
            val truncatedBio = truncateToCodePoints(cleaned, availableForBio).trimEnd()
            if (truncatedBio.isNotEmpty()) {
                return "$truncatedBio $tag"
            }
        }
        return truncateToCodePoints(tag, limit)
    }

    fun buildUserAgent(buildVersion: String): String = "FAgramAndroid/$buildVersion"

    fun encodeUrlParam(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")

    fun buildRecentTracksUrl(username: String, apiKey: String): String {
        val u = encodeUrlParam(username.trim())
        val k = encodeUrlParam(apiKey.trim())
        return "${BASE_URL}?method=user.getrecenttracks&user=$u&api_key=$k&format=json&limit=1"
    }

    fun redactApiKey(url: String): String = API_KEY_PARAM_REGEX.replace(url, "$1<redacted>")

    fun resolveApiKey(
        sharedKey: String?,
        personalKey: String?,
        useOwnKey: Boolean,
        isSelf: Boolean,
    ): Pair<String, String> {
        val personal = personalKey?.trim().orEmpty()
        val shared = sharedKey?.trim().orEmpty()
        if (isSelf && useOwnKey && personal.isNotEmpty()) {
            return personal to "personal"
        }
        if (shared.isNotEmpty()) {
            return shared to "shared"
        }
        if (useOwnKey && personal.isNotEmpty()) {
            return personal to "personal_fallback"
        }
        return "" to "none"
    }

    fun parseRecentTracksResponse(json: String, username: String): LastFmParseResult {
        val root = try {
            MiniJson.parse(json) as? Map<*, *> ?: return LastFmParseResult.Invalid("root is not JSON object")
        } catch (e: Exception) {
            return LastFmParseResult.Invalid(e.message ?: "malformed JSON")
        }

        val errorCode = (root["error"] as? Number)?.toInt()
        if (errorCode != null) {
            val message = (root["message"] as? String)?.trim().orEmpty()
            return LastFmParseResult.ApiError(errorCode, message)
        }

        val recentTracks = root["recenttracks"] as? Map<*, *> ?: return LastFmParseResult.Empty
        val trackField = recentTracks["track"] ?: return LastFmParseResult.Empty

        val trackObj = when (trackField) {
            is List<*> -> trackField.firstOrNull() as? Map<*, *>
            is Map<*, *> -> trackField
            else -> null
        } ?: return LastFmParseResult.Empty

        val attr = trackObj["@attr"] as? Map<*, *>
        val isNowPlaying = attr?.get("nowplaying")?.toString() == "true"

        val rawTitle = (trackObj["name"] as? String)?.trim().orEmpty()
        val title = if (rawTitle.isNotEmpty()) rawTitle else "Unknown Track"

        val rawArtist = parseTextOrObject(trackObj["artist"])
        val artist = if (rawArtist.isNotEmpty()) rawArtist else "Unknown Artist"

        val album = parseTextOrObject(trackObj["album"])

        val rawUrl = (trackObj["url"] as? String)?.trim().orEmpty()
        val trackUrl = if (rawUrl.isNotEmpty()) rawUrl else "https://www.last.fm/user/${encodeUrlParam(username.trim())}"

        val coverUrl = selectCoverUrl(trackObj["image"] as? List<*>)

        return LastFmParseResult.Ok(
            LastFmTrackData(
                title = title,
                artist = artist,
                album = album,
                trackUrl = trackUrl,
                coverUrl = coverUrl,
                isNowPlaying = isNowPlaying,
            )
        )
    }

    private fun parseTextOrObject(obj: Any?): String = when (obj) {
        is Map<*, *> -> (obj["#text"] as? String)?.trim().orEmpty()
        is String -> obj.trim()
        else -> ""
    }

    private fun selectCoverUrl(images: List<*>?): String? {
        if (images == null) return null
        var largeUrl: String? = null
        var mediumUrl: String? = null
        var firstNonEmptyUrl: String? = null

        for (entry in images) {
            val img = entry as? Map<*, *> ?: continue
            val size = (img["size"] as? String)?.trim().orEmpty()
            val text = (img["#text"] as? String)?.trim().orEmpty()
            if (text.isNotEmpty()) {
                if (firstNonEmptyUrl == null) firstNonEmptyUrl = text
                if (size == "large" && largeUrl == null) largeUrl = text
                if (size == "medium" && mediumUrl == null) mediumUrl = text
            }
        }
        return largeUrl ?: mediumUrl ?: firstNonEmptyUrl
    }
}

private class MiniJson private constructor(private val src: String) {
    private var pos = 0

    companion object {
        fun parse(src: String): Any? {
            val parser = MiniJson(src)
            parser.skipWs()
            val value = parser.readValue()
            parser.skipWs()
            if (parser.pos != src.length) {
                throw IllegalArgumentException("trailing characters at ${parser.pos}")
            }
            return value
        }
    }

    private fun skipWs() {
        while (pos < src.length && src[pos].isWhitespace()) pos++
    }

    private fun readValue(): Any? {
        skipWs()
        if (pos >= src.length) throw IllegalArgumentException("unexpected end of JSON")
        return when (val c = src[pos]) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> readString()
            't' -> { expect("true"); true }
            'f' -> { expect("false"); false }
            'n' -> { expect("null"); null }
            '-', in '0'..'9' -> readNumber()
            else -> throw IllegalArgumentException("unexpected char '$c' at $pos")
        }
    }

    private fun expect(literal: String) {
        if (!src.startsWith(literal, pos)) {
            throw IllegalArgumentException("expected $literal at $pos")
        }
        pos += literal.length
    }

    private fun readObject(): Map<String, Any?> {
        pos++ // '{'
        val map = LinkedHashMap<String, Any?>()
        skipWs()
        if (pos < src.length && src[pos] == '}') {
            pos++
            return map
        }
        while (true) {
            skipWs()
            if (pos >= src.length || src[pos] != '"') throw IllegalArgumentException("expected key at $pos")
            val key = readString()
            skipWs()
            if (pos >= src.length || src[pos] != ':') throw IllegalArgumentException("expected ':' at $pos")
            pos++
            map[key] = readValue()
            skipWs()
            if (pos >= src.length) throw IllegalArgumentException("unterminated object")
            when (src[pos++]) {
                ',' -> continue
                '}' -> return map
                else -> throw IllegalArgumentException("expected ',' or '}' at ${pos - 1}")
            }
        }
    }

    private fun readArray(): List<Any?> {
        pos++ // '['
        val list = ArrayList<Any?>()
        skipWs()
        if (pos < src.length && src[pos] == ']') {
            pos++
            return list
        }
        while (true) {
            list.add(readValue())
            skipWs()
            if (pos >= src.length) throw IllegalArgumentException("unterminated array")
            when (src[pos++]) {
                ',' -> continue
                ']' -> return list
                else -> throw IllegalArgumentException("expected ',' or ']' at ${pos - 1}")
            }
        }
    }

    private fun readString(): String {
        pos++ // '"'
        val sb = StringBuilder()
        while (pos < src.length) {
            val c = src[pos++]
            when (c) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= src.length) throw IllegalArgumentException("unterminated escape")
                    when (val esc = src[pos++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > src.length) throw IllegalArgumentException("short unicode escape")
                            sb.append(src.substring(pos, pos + 4).toInt(16).toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("bad escape '\\$esc'")
                    }
                }
                else -> sb.append(c)
            }
        }
        throw IllegalArgumentException("unterminated string")
    }

    private fun readNumber(): Number {
        val start = pos
        if (src[pos] == '-') pos++
        while (pos < src.length && src[pos].isDigit()) pos++
        var isFloat = false
        if (pos < src.length && src[pos] == '.') {
            isFloat = true
            pos++
            while (pos < src.length && src[pos].isDigit()) pos++
        }
        if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
            isFloat = true
            pos++
            if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
            while (pos < src.length && src[pos].isDigit()) pos++
        }
        val raw = src.substring(start, pos)
        return if (isFloat) raw.toDouble() else raw.toLong()
    }
}
