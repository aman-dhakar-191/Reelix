package io.github.amandhakar.reelix.save

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import io.github.amandhakar.reelix.instagram.ReelInfo
import io.github.amandhakar.reelix.instagram.ReelVideo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A reel already in the gallery. */
data class SavedReel(val uri: Uri, val name: String, val dateAdded: Long)

/** Downloads videos and saves them to Movies/Reelix, where every gallery app finds them. */
class ReelSaver(private val context: Context) {

    private val resolver get() = context.contentResolver
    private val collection: Uri get() = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    /** File name for one video of a post: reelix_<username>_<shortcode>[_<n>].mp4 */
    fun fileName(info: ReelInfo, index: Int): String {
        val user = info.username?.filter { it.isLetterOrDigit() || it == '_' || it == '.' }?.take(30)
        val suffix = if (info.videos.size > 1) "_${index + 1}" else ""
        return listOfNotNull("reelix", user, info.shortcode).joinToString("_") + suffix + ".mp4"
    }

    /** Videos of this post that Reelix saved before (any username, any carousel index). */
    fun existingFor(shortcode: String): List<Uri> {
        val out = mutableListOf<Uri>()
        resolver.query(
            collection,
            arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME),
            "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?",
            arrayOf("$FOLDER%", "%$shortcode%.mp4"),
            "${MediaStore.Video.Media.DISPLAY_NAME} ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                // LIKE also treats '_' as a wildcard, so check the name exactly.
                if (isNameFor(c.getString(1), shortcode)) out += ContentUris.withAppendedId(collection, c.getLong(0))
            }
        }
        return out
    }

    /**
     * Downloads [video] into the gallery as [name]. [onProgress] gets 0..1, or -1 when the size is unknown.
     * A half-written file is removed if anything fails.
     */
    suspend fun save(
        video: ReelVideo,
        name: String,
        userAgent: String,
        onProgress: (Float) -> Unit,
    ): Uri = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, FOLDER)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("Android didn't let Reelix save to the gallery.")
        try {
            val conn = URL(video.url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", userAgent)
            conn.setRequestProperty("Referer", "https://www.instagram.com/")
            conn.setRequestProperty("Accept", "*/*")
            try {
                if (conn.responseCode !in 200..299) throw IOException("Instagram's video server answered ${conn.responseCode}.")
                val total = conn.contentLengthLong
                val out = resolver.openOutputStream(uri) ?: throw IOException("Couldn't open the new gallery file.")
                conn.inputStream.use { input ->
                    out.use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        var lastReport = 0L
                        while (true) {
                            ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            if (done - lastReport > 128 * 1024) {
                                lastReport = done
                                onProgress(if (total > 0) done.toFloat() / total else -1f)
                            }
                        }
                        if (total > 0 && done < total) throw IOException("The download stopped early.")
                    }
                }
            } finally {
                conn.disconnect()
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            onProgress(1f)
            uri
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    /** Reels saved by Reelix, newest first. */
    /** The file name of a video Reelix saved, or null if it's gone. */
    fun nameOf(uri: Uri): String? =
        resolver.query(uri, arrayOf(MediaStore.Video.Media.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    fun savedReels(): List<SavedReel> {
        val out = mutableListOf<SavedReel>()
        resolver.query(
            collection,
            arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DATE_ADDED),
            "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?",
            arrayOf("$FOLDER%"),
            "${MediaStore.Video.Media.DATE_ADDED} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                out += SavedReel(ContentUris.withAppendedId(collection, c.getLong(0)), c.getString(1), c.getLong(2))
            }
        }
        return out
    }

    companion object {
        const val FOLDER = "Movies/Reelix/"

        /** True for reelix_<user>_<shortcode>.mp4 and reelix_<user>_<shortcode>_<n>.mp4. */
        fun isNameFor(name: String, shortcode: String): Boolean =
            Regex("""^reelix_.*_${Regex.escape(shortcode)}(_\d+)?\.mp4$""").matches(name) ||
                Regex("""^reelix_${Regex.escape(shortcode)}(_\d+)?\.mp4$""").matches(name)
    }
}
