package io.github.amandhakar.reelix.instagram

import org.json.JSONArray
import org.json.JSONObject

/** One photo or video in a post. A carousel post can hold several. */
data class PostMedia(
    val url: String,
    val width: Int,
    val height: Int,
    val thumbnailUrl: String?,
    val isVideo: Boolean = true,
)

/** The song a post uses, as Instagram names it, and its audio file when Instagram gives one. */
data class Song(val title: String, val artist: String?, val audioUrl: String? = null)

/** What Reelix knows about a post once Instagram has described it. */
data class ReelInfo(
    val shortcode: String,
    val username: String?,
    val caption: String?,
    val media: List<PostMedia>,
    val song: Song? = null,
    /** For a photo post without a song file: what Instagram answered when Reelix asked for the song. */
    val songLookup: String? = null,
) {
    /** A photo doesn't carry the song's sound, so Reelix saves it as a file of its own. */
    val hasPhoto: Boolean get() = media.any { !it.isVideo }
}

/** Reads the media JSON that Instagram's web API and pages return. Pure Kotlin so it can be unit tested. */
object MediaParser {

    /**
     * [product] is one media item as Instagram describes it: the graphql result's
     * xig_polaris_media.if_not_gated_logged_out, or items[0] of /api/v1/media/<id>/info/.
     */
    fun parseProduct(product: JSONObject, shortcode: String): ReelInfo {
        val username = product.optJSONObject("user")?.optString("username")?.takeIf { it.isNotBlank() }
        val caption = product.optJSONObject("caption")?.optString("text")?.takeIf { it.isNotBlank() }
        val carousel = product.optJSONArray("carousel_media")
        val items = if (carousel != null && carousel.length() > 0) carousel.objects() else listOf(product)
        val media = items.mapNotNull { bestVideo(it) ?: bestImage(it) }
        return ReelInfo(shortcode, username, caption, media, song(product))
    }

    /**
     * The post's song: a reel's licensed track, a reel's original audio, or the song added to a photo post.
     * Instagram leaves these out for some posts when nobody is signed in.
     */
    fun song(product: JSONObject): Song? {
        val clips = product.optJSONObject("clips_metadata")
        val metadata = product.optJSONObject("music_metadata")
        val asset = clips?.optJSONObject("music_info")?.optJSONObject("music_asset_info")
            ?: metadata?.optJSONObject("music_info")?.optJSONObject("music_asset_info")
        if (asset != null) {
            val title = asset.optString("title").trim()
            if (title.isNotEmpty() && title != "null") {
                val artist = asset.optString("display_artist").trim().takeIf { it.isNotEmpty() && it != "null" }
                return Song(title, artist, audioUrl(asset))
            }
        }
        val original = clips?.optJSONObject("original_sound_info")
            ?: metadata?.optJSONObject("original_sound_info")
            ?: return null
        val title = original.optString("original_audio_title").trim().takeIf { it.isNotEmpty() && it != "null" } ?: return null
        val artist = original.optJSONObject("ig_artist")?.optString("username")?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
        return Song(title, artist, audioUrl(original))
    }

    private fun audioUrl(sound: JSONObject): String? =
        listOf("progressive_download_url", "fast_start_progressive_download_url")
            .map { sound.optString(it) }
            .firstOrNull { it.startsWith("https://") }

    /** The names of [product]'s fields about sound, to tell what Instagram sent when there's no song file. */
    fun soundFields(product: JSONObject): String =
        product.keys().asSequence()
            .filter { key -> listOf("music", "audio", "sound", "clips").any { it in key } }
            .sorted()
            .joinToString(", ") { if (product.isNull(it)) "$it=null" else it }
            .ifEmpty { "none" }

    /** The largest of a media item's image_versions2 candidates. Used for photos. */
    fun bestImage(media: JSONObject): PostMedia? {
        val best = media.optJSONObject("image_versions2")?.optJSONArray("candidates")?.objects()
            ?.filter { it.optString("url").startsWith("https://") }
            ?.maxByOrNull { it.optInt("width") * it.optInt("height") }
            ?: return null
        return PostMedia(best.getString("url"), best.optInt("width"), best.optInt("height"), best.getString("url"), isVideo = false)
    }

    /** The largest of a media item's video_versions, or null for a photo. */
    fun bestVideo(media: JSONObject): PostMedia? {
        val versions = media.optJSONArray("video_versions") ?: return null
        val best = versions.objects()
            .filter { it.optString("url").startsWith("https://") }
            .maxByOrNull { it.optInt("width") * it.optInt("height") }
            ?: return null
        val thumb = media.optJSONObject("image_versions2")?.optJSONArray("candidates")
            ?.objects()?.firstOrNull()?.optString("url")?.takeIf { it.startsWith("https://") }
        return PostMedia(best.getString("url"), best.optInt("width"), best.optInt("height"), thumb)
    }

    /**
     * The fallback that yt-dlp also uses: the reel's own page embeds the same media JSON
     * under "xig_polaris_media" in one of its script tags. [scripts] are those script texts.
     */
    fun parseFromPageScripts(scripts: List<String>, shortcode: String): ReelInfo? {
        for (text in scripts) {
            var from = 0
            while (true) {
                val key = text.indexOf("\"xig_polaris_media\"", from)
                if (key < 0) break
                from = key + 1
                val start = text.indexOf('{', key)
                if (start < 0) break
                val obj = balancedObject(text, start) ?: continue
                val media = runCatching { JSONObject(obj) }.getOrNull() ?: continue
                val product = media.optJSONObject("if_not_gated_logged_out") ?: media
                val info = parseProduct(product, shortcode)
                if (info.media.isNotEmpty()) return info
            }
        }
        return null
    }

    /**
     * Last resort: the embed page (instagram.com/p/<code>/embed/captioned/). Its HTML carries
     * "video_url" inside escaped JSON, and sometimes a plain <video src>. A photo post shows its picture as
     * an <img class="EmbeddedMediaImage">.
     */
    fun parseFromEmbedHtml(html: String, shortcode: String): ReelInfo? {
        val urls = linkedSetOf<String>()
        Regex("""video_url\\*"\s*:\s*\\*"(https?:.+?)\\*"""").findAll(html).forEach {
            urls += cleanEscapedUrl(it.groupValues[1])
        }
        Regex("""<video[^>]+src="(https://[^"]+)"""").findAll(html).forEach {
            urls += cleanEscapedUrl(it.groupValues[1])
        }
        var media = urls.filter { it.startsWith("https://") && !it.startsWith("https://www.instagram.com/") }
            .map { PostMedia(it, 0, 0, null) }
            .take(1)
        if (media.isEmpty()) {
            val img = Regex("""<img[^>]+class="EmbeddedMediaImage"[^>]+src="(https://[^"]+)"""").find(html)
                ?: Regex("""<img[^>]+src="(https://[^"]+)"[^>]+class="EmbeddedMediaImage"""").find(html)
            media = listOfNotNull(img?.let { cleanEscapedUrl(it.groupValues[1]) }?.let { PostMedia(it, 0, 0, it, isVideo = false) })
        }
        if (media.isEmpty()) return null
        val username = Regex("""class="UsernameText"[^>]*>([^<]+)<""").find(html)?.groupValues?.get(1)?.trim()
        return ReelInfo(shortcode, username, null, media)
    }

    /** Undoes JSON escaping, however many times the text was escaped. */
    fun cleanEscapedUrl(raw: String): String {
        var s = raw
        repeat(4) {
            s = s.replace("\\\\", "\\")
                .replace("\\/", "/")
                .replace("\\u0026", "&")
                .replace("\\u003d", "=")
                .replace("\\u0025", "%")
        }
        return s.replace("\\", "").replace("&amp;", "&")
    }

    /** The JSON object that starts at [start] (a '{'), found by matching braces outside strings. */
    fun balancedObject(text: String, start: Int): String? {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }

    private fun JSONArray.objects(): List<JSONObject> =
        (0 until length()).mapNotNull { optJSONObject(it) }
}
