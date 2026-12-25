package io.github.amandhakar.reelix.save

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import io.github.amandhakar.reelix.instagram.PostMedia
import io.github.amandhakar.reelix.instagram.ReelInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A photo, video or song Reelix saved to the phone. */
data class SavedReel(val uri: Uri, val name: String, val dateAdded: Long, val isVideo: Boolean, val isSong: Boolean = false) {
    val folder: String
        get() = when {
            isSong -> ReelSaver.AUDIO_FOLDER
            isVideo -> ReelSaver.VIDEO_FOLDER
            else -> ReelSaver.PHOTO_FOLDER
        }
}

/**
 * Downloads a post's photos and videos into the gallery (videos in Movies/Reelix, photos in Pictures/Reelix) and a
 * photo post's song into Music/Reelix, and records each file's caption and song in [SavedPosts].
 */
class ReelSaver(private val context: Context) {

    private val resolver get() = context.contentResolver
    private val videos: Uri get() = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val images: Uri get() = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    private val audios: Uri get() = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val posts by lazy { SavedPosts(context) }

    /** File name for one item of a post: reelix_<username>_<shortcode>[_<n>].mp4 or .jpg */
    fun fileName(info: ReelInfo, index: Int, extension: String = if (info.media[index].isVideo) "mp4" else "jpg"): String {
        val suffix = if (info.media.size > 1) "_${index + 1}" else ""
        return baseName(info) + suffix + "." + extension
    }

    /** File name for a photo post's song: reelix_<username>_<shortcode>_song.m4a */
    fun songFileName(info: ReelInfo, extension: String = "m4a"): String = baseName(info) + "_song." + extension

    private fun baseName(info: ReelInfo): String {
        val user = info.username?.filter { it.isLetterOrDigit() || it == '_' || it == '.' }?.take(30)
        return listOfNotNull("reelix", user, info.shortcode).joinToString("_")
    }

    /** The song Reelix saved for this post, if it did. */
    fun existingSongFor(shortcode: String): Uri? = existingIn(audios, AUDIO_FOLDER, shortcode).firstOrNull()?.second

    /** Photos and videos of this post that Reelix saved before (any username, any carousel index). */
    fun existingFor(shortcode: String): List<Uri> =
        (existingIn(videos, VIDEO_FOLDER, shortcode) + existingIn(images, PHOTO_FOLDER, shortcode))
            .sortedBy { it.first }.map { it.second }

    private fun existingIn(collection: Uri, folder: String, shortcode: String): List<Pair<String, Uri>> {
        val out = mutableListOf<Pair<String, Uri>>()
        resolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
            arrayOf("$folder%", "%$shortcode%"),
            null,
        )?.use { c ->
            while (c.moveToNext()) {
                // LIKE also treats '_' as a wildcard, so check the name exactly.
                val name = c.getString(1)
                if (isNameFor(name, shortcode)) out += name to ContentUris.withAppendedId(collection, c.getLong(0))
            }
        }
        return out
    }

    /**
     * Downloads item [index] of [info] into the gallery and records its details. [onProgress] gets 0..1, or -1
     * when the size is unknown. A half-written file is removed if anything fails.
     */
    suspend fun save(
        info: ReelInfo,
        index: Int,
        userAgent: String,
        onProgress: (Float) -> Unit,
    ): Uri {
        val item = info.media[index]
        return download(
            url = item.url,
            userAgent = userAgent,
            collection = if (item.isVideo) videos else images,
            folder = if (item.isVideo) VIDEO_FOLDER else PHOTO_FOLDER,
            type = { typeOf(item, it) },
            name = { extension -> fileName(info, index, extension) },
            isVideo = item.isVideo,
            itemIndex = index + 1,
            info = info,
            onProgress = onProgress,
        )
    }

    /**
     * Downloads a photo post's song into Music/Reelix. Returns the file already there, or null when the post has no
     * photo or song file, or the download fails: a missing song never fails the save.
     */
    suspend fun saveSong(info: ReelInfo, userAgent: String, onProgress: (Float) -> Unit = {}): Uri? {
        val url = info.song?.audioUrl?.takeIf { info.hasPhoto } ?: return null
        withContext(Dispatchers.IO) { existingSongFor(info.shortcode) }?.let { return it }
        return try {
            download(
                url = url,
                userAgent = userAgent,
                collection = audios,
                folder = AUDIO_FOLDER,
                type = { audioTypeOf(it) },
                name = { extension -> songFileName(info, extension) },
                isVideo = false,
                itemIndex = 0,
                info = info,
                onProgress = onProgress,
            )
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            android.util.Log.w("Reelix", "song of ${info.shortcode} not saved", e)
            null
        }
    }

    private suspend fun download(
        url: String,
        userAgent: String,
        collection: Uri,
        folder: String,
        type: (String?) -> Pair<String, String>,
        name: (String) -> String,
        isVideo: Boolean,
        itemIndex: Int,
        info: ReelInfo,
        onProgress: (Float) -> Unit,
    ): Uri = withContext(Dispatchers.IO) {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("User-Agent", userAgent)
        conn.setRequestProperty("Referer", "https://www.instagram.com/")
        conn.setRequestProperty("Accept", "*/*")
        var uri: Uri? = null
        try {
            if (conn.responseCode !in 200..299) throw IOException("Instagram's media server answered ${conn.responseCode}.")
            val (mime, extension) = type(conn.contentType)
            val fileName = name(extension)
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val created = resolver.insert(collection, values)
                ?: throw IOException("Android didn't let Reelix save to the phone.")
            uri = created
            val total = conn.contentLengthLong
            val out = resolver.openOutputStream(created) ?: throw IOException("Couldn't open the new file.")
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
            resolver.update(created, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            runCatching { record(info, created, fileName, folder, mime, isVideo, itemIndex) }
            onProgress(1f)
            created
        } catch (t: Throwable) {
            uri?.let { runCatching { resolver.delete(it, null, null) } }
            throw t
        } finally {
            conn.disconnect()
        }
    }

    private fun record(
        info: ReelInfo,
        uri: Uri,
        name: String,
        folder: String,
        mime: String,
        isVideo: Boolean,
        itemIndex: Int,
    ) {
        posts.record(
            ContentValues().apply {
                put(SavedPosts.C.MEDIA_URI, uri.toString())
                put(SavedPosts.C.FILE_NAME, name)
                put(SavedPosts.C.RELATIVE_PATH, folder)
                put(SavedPosts.C.MIME_TYPE, mime)
                put(SavedPosts.C.IS_VIDEO, if (isVideo) 1 else 0)
                put(SavedPosts.C.SHORTCODE, info.shortcode)
                put(SavedPosts.C.POST_URL, "https://www.instagram.com/p/${info.shortcode}/")
                put(SavedPosts.C.USERNAME, info.username)
                put(SavedPosts.C.CAPTION, info.caption)
                put(SavedPosts.C.SONG_TITLE, info.song?.title)
                put(SavedPosts.C.SONG_ARTIST, info.song?.artist)
                put(SavedPosts.C.ITEM_INDEX, itemIndex)
                put(SavedPosts.C.ITEM_COUNT, info.media.size)
                put(SavedPosts.C.SAVED_AT, System.currentTimeMillis())
            },
        )
    }

    /** The file name of a photo or video Reelix saved, or null if it's gone. */
    fun nameOf(uri: Uri): String? =
        resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    /** The photos and videos Reelix saved, newest first. */
    fun savedReels(): List<SavedReel> {
        val out = mutableListOf<SavedReel>()
        for ((collection, folder, isVideo) in listOf(Triple(videos, VIDEO_FOLDER, true), Triple(images, PHOTO_FOLDER, false))) {
            resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED),
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf("$folder%"),
                null,
            )?.use { c ->
                while (c.moveToNext()) {
                    out += SavedReel(ContentUris.withAppendedId(collection, c.getLong(0)), c.getString(1), c.getLong(2), isVideo)
                }
            }
        }
        return out.sortedWith(compareByDescending<SavedReel> { it.dateAdded }.thenBy { it.name })
    }

    /** The songs Reelix saved. */
    fun savedSongs(): List<SavedReel> {
        val out = mutableListOf<SavedReel>()
        resolver.query(
            audios,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED),
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
            arrayOf("$AUDIO_FOLDER%"),
            null,
        )?.use { c ->
            while (c.moveToNext()) {
                val uri = ContentUris.withAppendedId(audios, c.getLong(0))
                out += SavedReel(uri, c.getString(1), c.getLong(2), isVideo = false, isSong = true)
            }
        }
        return out
    }

    companion object {
        const val VIDEO_FOLDER = "Movies/Reelix/"
        const val PHOTO_FOLDER = "Pictures/Reelix/"
        const val AUDIO_FOLDER = "Music/Reelix/"

        /** MIME type and file extension of a song file. Instagram serves AAC audio in an mp4 file. */
        fun audioTypeOf(contentType: String?): Pair<String, String> =
            if (contentType?.substringBefore(';')?.trim()?.lowercase() == "audio/mpeg") "audio/mpeg" to "mp3"
            else "audio/mp4" to "m4a"

        /** MIME type and file extension, from the server's answer when it gives one. */
        fun typeOf(item: PostMedia, contentType: String?): Pair<String, String> {
            val type = contentType?.substringBefore(';')?.trim()?.lowercase()
            return when {
                item.isVideo -> "video/mp4" to "mp4"
                type == "image/webp" -> "image/webp" to "webp"
                type == "image/heic" -> "image/heic" to "heic"
                type == "image/png" -> "image/png" to "png"
                else -> "image/jpeg" to "jpg"
            }
        }

        /** True for reelix_<user>_<shortcode>[_<n>|_song].<ext> and reelix_<shortcode>[_<n>|_song].<ext>. */
        fun isNameFor(name: String, shortcode: String): Boolean =
            Regex("""^reelix_.*_${Regex.escape(shortcode)}(_\d+|_song)?\.(mp4|jpg|webp|heic|png|m4a|mp3)$""").matches(name) ||
                Regex("""^reelix_${Regex.escape(shortcode)}(_\d+|_song)?\.(mp4|jpg|webp|heic|png|m4a|mp3)$""").matches(name)
    }
}
