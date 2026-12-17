package io.github.amandhakar.reelix.agent

import android.net.Uri
import android.webkit.WebView
import io.github.amandhakar.agenttools.AgentTool
import io.github.amandhakar.agenttools.AgentToolService
import io.github.amandhakar.agenttools.ToolResult
import io.github.amandhakar.agenttools.schema
import io.github.amandhakar.reelix.instagram.InstagramConfig
import io.github.amandhakar.reelix.instagram.ReelFetchException
import io.github.amandhakar.reelix.instagram.ReelFetcher
import io.github.amandhakar.reelix.instagram.ReelLink
import io.github.amandhakar.reelix.save.ReelSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Reelix's tools for AI agents (Agent Tools SDK). Off until the user turns on Settings > AI agents, and each agent
 * app must be allowed once. Saving a reel only adds a video to the user's own gallery, which they can delete, so no
 * tool asks on the phone.
 */
class ReelixAgentTools : AgentToolService() {

    override fun isEnabled(): Boolean = AgentPrefs(this).enabled

    override fun instructions(): String =
        "Reelix saves Instagram reels and posts to the phone's gallery: videos in Movies/Reelix, photos in " +
            "Pictures/Reelix. Give save_reel the link, like https://www.instagram.com/reel/ABC123/ or " +
            "https://www.instagram.com/p/ABC123/. Only public posts can be saved. A post saved before isn't " +
            "downloaded again. list_saved_reels shows what's saved, newest first, with each post's caption and song " +
            "when Instagram gave them."

    override fun tools(): List<AgentTool> = listOf(saveReel, listSaved)

    private val saver by lazy { ReelSaver(applicationContext) }

    private val saveReel =
        AgentTool(
            name = "save_reel",
            title = "Save a reel",
            description = "Downloads a public Instagram reel or post (video, photo or carousel) to the phone's gallery " +
                "from its link. A carousel saves each photo and video. Returns the saved files, caption and song.",
            readOnly = false,
            inputSchema = schema { string("link", "The reel's Instagram link", required = true) },
        ) { args ->
            val link = ReelLink.find(args.optString("link"))
                ?: return@AgentTool ToolResult.error("That isn't a link to an Instagram post or reel.")
            val already = withContext(Dispatchers.IO) { saver.existingFor(link.shortcode) }
            if (already.isNotEmpty()) {
                return@AgentTool ToolResult.json(
                    JSONObject().put("saved", true).put("already_saved", true).put("files", files(already)),
                )
            }
            try {
                fetchLock.withLock { save(link) }
            } catch (e: ReelFetchException) {
                ToolResult.error(e.message ?: "Instagram didn't share this reel.")
            }
        }

    private val listSaved =
        AgentTool(
            name = "list_saved_reels",
            title = "List saved reels",
            description = "The reels Reelix has saved to the gallery, newest first.",
            inputSchema = schema { integer("limit", "Most files to return (default 20)", min = 1, max = 100) },
        ) { args ->
            val (all, details) = withContext(Dispatchers.IO) { saver.savedReels() to saver.posts.detailsByUri() }
            val page = all.take(args.optInt("limit", 20).coerceIn(1, 100))
            val list = JSONArray()
            page.forEach { r ->
                val folder = if (r.isVideo) ReelSaver.VIDEO_FOLDER else ReelSaver.PHOTO_FOLDER
                val d = details[r.uri.toString()]
                list.put(
                    JSONObject()
                        .put("file", folder + r.name)
                        .put("type", if (r.isVideo) "video" else "photo")
                        .put("saved_at", date(r.dateAdded))
                        .apply {
                            if (d != null) {
                                put("post", d.postUrl)
                                d.caption?.let { put("caption", it) }
                                d.songTitle?.let { put("song", listOfNotNull(it, d.songArtist).joinToString(" by ")) }
                            }
                        },
                )
            }
            ToolResult.json(JSONObject().put("total", all.size).put("files", list))
        }

    /** Asks Instagram in a hidden WebView made for this call, then saves each video. */
    private suspend fun save(link: ReelLink): ToolResult {
        val config = InstagramConfig.load(this)
        val webView = withContext(Dispatchers.Main) { WebView(applicationContext) }
        try {
            val fetcher = withContext(Dispatchers.Main) { ReelFetcher(webView) }
            val userAgent = withContext(Dispatchers.Main) { fetcher.userAgent }
            val info = fetcher.fetch(link, config)
            val uris = info.media.indices.map { index -> saver.save(info, index, userAgent) { } }
            return ToolResult.json(
                JSONObject()
                    .put("saved", true)
                    .put("already_saved", false)
                    .apply {
                        info.username?.let { put("from", "@$it") }
                        info.caption?.let { put("caption", it) }
                        info.song?.let { put("song", listOfNotNull(it.title, it.artist).joinToString(" by ")) }
                    }
                    .put("files", files(uris)),
            )
        } finally {
            withContext(Dispatchers.Main) { webView.destroy() }
        }
    }

    private suspend fun files(uris: List<Uri>): JSONArray = withContext(Dispatchers.IO) {
        JSONArray().apply {
            uris.forEach { uri ->
                val folder = if (uri.toString().contains("/images/")) ReelSaver.PHOTO_FOLDER else ReelSaver.VIDEO_FOLDER
                put(folder + (saver.nameOf(uri) ?: uri.lastPathSegment.orEmpty()))
            }
        }
    }

    private fun date(seconds: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(seconds * 1000))

    private companion object {
        /** One reel at a time: each fetch drives its own page in a WebView. */
        val fetchLock = Mutex()
    }
}
