package io.github.amandhakar.reelix.instagram

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * The ids Instagram's web app sends with its requests. Instagram changes them now and then, so
 * Reelix reads them from config/instagram.json in its GitHub repo: a fix there needs no new release.
 * The built-in values match yt-dlp 2026.12.12.
 */
data class InstagramConfig(
    val docId: String,
    val appId: String,
    val asbdId: String,
    /** The query Instagram's signed-in website uses; asked only for a photo post's song. */
    val shortcodeDocId: String = DEFAULT_SHORTCODE_DOC_ID,
) {

    companion object {
        const val DEFAULT_SHORTCODE_DOC_ID = "29484480264496033"
        val BUILT_IN = InstagramConfig(
            docId = "27130156389949648",
            appId = "936619743392459",
            asbdId = "359341",
        )
        private const val REMOTE =
            "https://raw.githubusercontent.com/aman-dhakar-191/Reelix/main/config/instagram.json"
        private const val PREFS = "instagram_config"
        private const val MAX_AGE_MS = 6 * 60 * 60 * 1000L

        suspend fun load(context: Context): InstagramConfig = withContext(Dispatchers.IO) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val cached = prefs.getString("json", null)?.let { parse(it) }
            val fresh = System.currentTimeMillis() - prefs.getLong("at", 0) < MAX_AGE_MS
            if (cached != null && fresh) return@withContext cached
            val remote = runCatching {
                val conn = URL(REMOTE).openConnection() as HttpURLConnection
                conn.connectTimeout = 3000
                conn.readTimeout = 3000
                try {
                    if (conn.responseCode != 200) null
                    else conn.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
            val parsed = remote?.let { parse(it) }
            if (parsed != null) {
                prefs.edit().putString("json", remote).putLong("at", System.currentTimeMillis()).apply()
                parsed
            } else {
                cached ?: BUILT_IN
            }
        }

        fun parse(json: String): InstagramConfig? = runCatching {
            val o = JSONObject(json)
            InstagramConfig(
                docId = o.getString("docId").filter { it.isDigit() }.ifEmpty { return null },
                appId = o.getString("appId").filter { it.isDigit() }.ifEmpty { return null },
                asbdId = o.optString("asbdId", BUILT_IN.asbdId).filter { it.isDigit() }.ifEmpty { BUILT_IN.asbdId },
                shortcodeDocId = o.optString("shortcodeDocId").filter { it.isDigit() }.ifEmpty { DEFAULT_SHORTCODE_DOC_ID },
            )
        }.getOrNull()
    }
}
