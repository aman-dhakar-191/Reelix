package io.github.amandhakar.reelix.instagram

import java.math.BigInteger

/** A post on Instagram, named by the shortcode in its link (instagram.com/reel/<shortcode>/). */
data class ReelLink(val shortcode: String) {

    /** Instagram's numeric media id for this post, as its web API wants it. */
    val mediaId: String get() = shortcodeToMediaId(shortcode)

    val pageUrl: String get() = "https://www.instagram.com/reel/$shortcode/"
    val embedUrl: String get() = "https://www.instagram.com/p/$shortcode/embed/captioned/"

    companion object {
        private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        // instagram.com/reel/X, /reels/X, /p/X, /tv/X, also with a username in front
        // (instagram.com/name/reel/X) and the old instagr.am host.
        private val LINK = Regex(
            """(?i)(?:https?://)?(?:[a-z0-9-]+\.)?(?:instagram\.com|instagr\.am)/(?:[A-Za-z0-9._]+/)?(?:reels?|p|tv)/([A-Za-z0-9_-]{5,})""",
        )

        /** Finds the first Instagram post link in [text], such as what Instagram's Share sheet sends. */
        fun find(text: String?): ReelLink? {
            if (text.isNullOrBlank()) return null
            val match = LINK.find(text) ?: return null
            return ReelLink(match.groupValues[1])
        }

        /**
         * Same as yt-dlp's _id_to_pk: the shortcode is the media id written in a base-64 alphabet.
         * Private posts carry 28 extra characters after the real shortcode.
         */
        fun shortcodeToMediaId(shortcode: String): String {
            val code = if (shortcode.length > 28) shortcode.dropLast(28) else shortcode
            var value = BigInteger.ZERO
            val base = BigInteger.valueOf(64)
            for (ch in code) {
                val digit = ALPHABET.indexOf(ch)
                require(digit >= 0) { "Not a shortcode character: $ch" }
                value = value.multiply(base).add(BigInteger.valueOf(digit.toLong()))
            }
            return value.toString()
        }
    }
}
