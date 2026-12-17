package io.github.amandhakar.reelix.save

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * What Reelix knows about each file it saved: the post's link, who posted it, its caption and its song.
 * Other apps read it through [SavedPostsProvider]; the columns are its public contract, so only add to them.
 */
class SavedPosts(context: Context) : SQLiteOpenHelper(context.applicationContext, "saved_posts.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE ${C.TABLE} (
                ${C.ID} INTEGER PRIMARY KEY AUTOINCREMENT,
                ${C.MEDIA_URI} TEXT NOT NULL UNIQUE,
                ${C.FILE_NAME} TEXT NOT NULL,
                ${C.RELATIVE_PATH} TEXT NOT NULL,
                ${C.MIME_TYPE} TEXT NOT NULL,
                ${C.IS_VIDEO} INTEGER NOT NULL,
                ${C.SHORTCODE} TEXT NOT NULL,
                ${C.POST_URL} TEXT NOT NULL,
                ${C.USERNAME} TEXT,
                ${C.CAPTION} TEXT,
                ${C.SONG_TITLE} TEXT,
                ${C.SONG_ARTIST} TEXT,
                ${C.ITEM_INDEX} INTEGER NOT NULL,
                ${C.ITEM_COUNT} INTEGER NOT NULL,
                ${C.SAVED_AT} INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX posts_shortcode ON ${C.TABLE}(${C.SHORTCODE})")
        db.execSQL("CREATE INDEX posts_file ON ${C.TABLE}(${C.FILE_NAME})")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun record(row: ContentValues) {
        writableDatabase.insertWithOnConflict(C.TABLE, null, row, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** caption, song title, song artist for each saved file's MediaStore uri. */
    fun detailsByUri(): Map<String, Details> {
        val out = HashMap<String, Details>()
        readableDatabase.query(
            C.TABLE, arrayOf(C.MEDIA_URI, C.CAPTION, C.SONG_TITLE, C.SONG_ARTIST, C.POST_URL), null, null, null, null, null,
        ).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = Details(c.getString(1), c.getString(2), c.getString(3), c.getString(4))
        }
        return out
    }

    data class Details(val caption: String?, val songTitle: String?, val songArtist: String?, val postUrl: String)

    /** Column names. Shared with other apps through the provider, so never rename them. */
    object C {
        const val TABLE = "media"
        const val ID = "_id"
        const val MEDIA_URI = "media_uri"
        const val FILE_NAME = "file_name"
        const val RELATIVE_PATH = "relative_path"
        const val MIME_TYPE = "mime_type"
        const val IS_VIDEO = "is_video"
        const val SHORTCODE = "shortcode"
        const val POST_URL = "post_url"
        const val USERNAME = "username"
        const val CAPTION = "caption"
        const val SONG_TITLE = "song_title"
        const val SONG_ARTIST = "song_artist"
        const val ITEM_INDEX = "item_index"
        const val ITEM_COUNT = "item_count"
        const val SAVED_AT = "saved_at"

        val ALL = listOf(
            ID, MEDIA_URI, FILE_NAME, RELATIVE_PATH, MIME_TYPE, IS_VIDEO, SHORTCODE, POST_URL, USERNAME, CAPTION,
            SONG_TITLE, SONG_ARTIST, ITEM_INDEX, ITEM_COUNT, SAVED_AT,
        )
    }
}
