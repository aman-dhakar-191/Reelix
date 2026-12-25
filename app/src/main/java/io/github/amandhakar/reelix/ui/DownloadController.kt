package io.github.amandhakar.reelix.ui

import android.content.Context
import android.net.Uri
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.amandhakar.reelix.instagram.InstagramConfig
import io.github.amandhakar.reelix.instagram.ReelFetchException
import io.github.amandhakar.reelix.instagram.ReelFetcher
import io.github.amandhakar.reelix.instagram.ReelLink
import io.github.amandhakar.reelix.save.ReelSaver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface DownloadState {
    data object Idle : DownloadState
    data class Working(val step: String, val progress: Float?) : DownloadState
    data class Saved(
        val username: String?,
        val uris: List<Uri>,
        val alreadyHad: Boolean,
        /** The photo post's song file, when Reelix has one. */
        val song: Uri? = null,
        /** True when Instagram named a song but gave no file for it. */
        val songMissing: Boolean = false,
        /** True when this run added the song to a post saved earlier. */
        val songAdded: Boolean = false,
    ) : DownloadState
    data class Failed(val message: String, val text: String?) : DownloadState
}

/** Runs one download at a time: find the link, ask Instagram, save each video. */
class DownloadController(
    private val context: Context,
    webView: WebView,
    private val scope: CoroutineScope,
) {
    var state by mutableStateOf<DownloadState>(DownloadState.Idle)
        private set

    /** Goes up by one after every save, so the saved list knows to reload. */
    var savedVersion by mutableStateOf(0)
        private set

    private val fetcher = ReelFetcher(webView)
    private val saver = ReelSaver(context)
    private var job: Job? = null

    val isBusy: Boolean get() = state is DownloadState.Working

    fun start(text: String?) {
        val link = ReelLink.find(text)
        if (link == null) {
            state = DownloadState.Failed("That isn't a link to an Instagram post or reel.", null)
            return
        }
        job?.cancel()
        job = scope.launch { run(link, text) }
    }

    fun reset() {
        job?.cancel()
        fetcher.stop()
        state = DownloadState.Idle
    }

    private suspend fun run(link: ReelLink, text: String?) {
        try {
            val already = withContext(Dispatchers.IO) { saver.existingFor(link.shortcode) }
            if (already.isNotEmpty()) {
                var song = withContext(Dispatchers.IO) { saver.existingSongFor(link.shortcode) }
                var added = false
                // A photo post saved without its song: look for it again.
                if (song == null && already.any { it.toString().contains("/images/") }) {
                    state = DownloadState.Working("Looking for the song", null)
                    song = addSong(link)
                    added = song != null
                    if (added) savedVersion++
                }
                state = DownloadState.Saved(null, already, alreadyHad = true, song = song, songAdded = added)
                return
            }
            state = DownloadState.Working("Asking Instagram for the post", null)
            val config = InstagramConfig.load(context)
            val info = fetcher.fetch(link, config)
            val uris = mutableListOf<Uri>()
            val count = info.media.size
            info.media.forEachIndexed { index, item ->
                val step = when {
                    count > 1 -> "Saving ${index + 1} of $count"
                    item.isVideo -> "Saving the video"
                    else -> "Saving the photo"
                }
                state = DownloadState.Working(step, 0f)
                uris += saver.save(info, index, fetcher.userAgent) { p ->
                    state = DownloadState.Working(step, p.takeIf { it >= 0f })
                }
            }
            if (info.hasPhoto && info.song?.audioUrl != null) state = DownloadState.Working("Saving the song", null)
            val song = saver.saveSong(info, fetcher.userAgent)
            savedVersion++
            state = DownloadState.Saved(
                info.username,
                uris,
                alreadyHad = false,
                song = song,
                songMissing = info.hasPhoto && info.song != null && song == null,
            )
        } catch (c: CancellationException) {
            throw c
        } catch (e: ReelFetchException) {
            state = DownloadState.Failed(e.message ?: "Instagram didn't share this post.", text)
        } catch (e: Exception) {
            state = DownloadState.Failed("Couldn't save it. ${e.message.orEmpty()}".trim(), text)
        }
    }

    private suspend fun addSong(link: ReelLink): Uri? = try {
        val info = fetcher.fetch(link, InstagramConfig.load(context))
        saver.saveSong(info, fetcher.userAgent)
    } catch (c: CancellationException) {
        throw c
    } catch (e: Exception) {
        null
    }
}
