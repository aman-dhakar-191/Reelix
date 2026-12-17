package io.github.amandhakar.reelix.instagram

import org.json.JSONArray
import org.json.JSONObject

/** One video in a post. A carousel post can hold several. */
data class ReelVideo(
    val url: String,
    val width: Int,
    val height: Int,
    val thumbnailUrl: String?,
)

/** What Reelix knows about a post once Instagram has described it. */
data class ReelInfo(
    val shortcode: String,
    val username: String?,
    val caption: String?,
    val videos: List<ReelVideo>,
)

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
        val videos = items.mapNotNull { bestVideo(it) }
        return ReelInfo(shortcode, username, caption, videos)
    }

    /** The largest of a media item's video_versions, or null for a photo. */
    fun bestVideo(media: JSONObject): ReelVideo? {
        val versions = media.optJSONArray("video_versions") ?: return null
        val best = versions.objects()
            .filter { it.optString("url").startsWith("https://") }
            .maxByOrNull { it.optInt("width") * it.optInt("height") }
            ?: return null
        val thumb = media.optJSONObject("image_versions2")?.optJSONArray("candidates")
            ?.objects()?.firstOrNull()?.optString("url")?.takeIf { it.startsWith("https://") }
        return ReelVideo(best.getString("url"), best.optInt("width"), best.optInt("height"), thumb)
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
                if (info.videos.isNotEmpty()) return info
            }
        }
        return null
    }

    /**
     * Last resort: the embed page (instagram.com/p/<code>/embed/captioned/). Its HTML carries
     * "video_url" inside escaped JSON, and sometimes a plain <video src>.
     */
    fun parseFromEmbedHtml(html: String, shortcode: String): ReelInfo? {
        val urls = linkedSetOf<String>()
        Regex("""video_url\\*"\s*:\s*\\*"(https?:.+?)\\*"""").findAll(html).forEach {
            urls += cleanEscapedUrl(it.groupValues[1])
        }
        Regex("""<video[^>]+src="(https://[^"]+)"""").findAll(html).forEach {
            urls += cleanEscapedUrl(it.groupValues[1])
        }
        val videos = urls.filter { it.startsWith("https://") && !it.startsWith("https://www.instagram.com/") }
            .map { ReelVideo(it, 0, 0, null) }
        if (videos.isEmpty()) return null
        val username = Regex("""class="UsernameText"[^>]*>([^<]+)<""").find(html)?.groupValues?.get(1)?.trim()
        return ReelInfo(shortcode, username, null, videos.take(1))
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
