package io.github.amandhakar.reelix.save

import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.database.Cursor
import android.database.sqlite.SQLiteQueryBuilder
import android.net.Uri

/**
 * Read-only view of [SavedPosts] for other apps (for example Lumora), guarded by the
 * io.github.amandhakar.reelix.permission.READ_SAVED_POSTS permission.
 *
 * content://io.github.amandhakar.reelix.posts/media lists one row per saved file. Filter with an ordinary
 * selection, such as "file_name = ?", "media_uri = ?" or "shortcode = ?".
 */
class SavedPostsProvider : ContentProvider() {

    private lateinit var posts: SavedPosts

    override fun onCreate(): Boolean {
        posts = SavedPosts(context!!)
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        require(matcher.match(uri) == MEDIA) { "Unknown uri $uri" }
        val builder = SQLiteQueryBuilder().apply {
            tables = SavedPosts.C.TABLE
            projectionMap = SavedPosts.C.ALL.associateWith { it }
            isStrict = true
            isStrictColumns = true
            isStrictGrammar = true
        }
        return builder.query(
            posts.readableDatabase,
            projection?.let { Array(it.size) { i -> it[i] } } ?: SavedPosts.C.ALL.toTypedArray(),
            selection,
            selectionArgs?.let { Array(it.size) { i -> it[i] } },
            null,
            null,
            sortOrder ?: "${SavedPosts.C.SAVED_AT} DESC",
        )
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.dir/vnd.$AUTHORITY.media"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("Read only")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Read only")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("Read only")

    companion object {
        const val AUTHORITY = "io.github.amandhakar.reelix.posts"
        private const val MEDIA = 1
        private val matcher = UriMatcher(UriMatcher.NO_MATCH).apply { addURI(AUTHORITY, "media", MEDIA) }
    }
}
