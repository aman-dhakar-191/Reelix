package io.github.amandhakar.reelix

import io.github.amandhakar.reelix.instagram.MediaParser
import io.github.amandhakar.reelix.instagram.Song
import io.github.amandhakar.reelix.instagram.ReelLink
import io.github.amandhakar.reelix.save.ReelSaver
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParsingTests {

    @Test fun findsShortcodeInSharedText() {
        assertEquals("Chunk8-jurw", ReelLink.find("https://www.instagram.com/reel/Chunk8-jurw/?igsh=MWZ0dGx2")?.shortcode)
        assertEquals("Cop84x6u7CP", ReelLink.find("Check this out https://instagram.com/reels/Cop84x6u7CP/")?.shortcode)
        assertEquals("BQ0eAlwhDrw", ReelLink.find("https://www.instagram.com/p/BQ0eAlwhDrw/")?.shortcode)
        assertEquals("C_abc12345", ReelLink.find("https://www.instagram.com/someone.here/reel/C_abc12345/")?.shortcode)
        assertEquals("CDUMkliABpa", ReelLink.find("instagr.am/tv/CDUMkliABpa")?.shortcode)
        assertNull(ReelLink.find("https://www.instagram.com/someone/"))
        assertNull(ReelLink.find("https://example.com/reel/Chunk8-jurw/"))
        assertNull(ReelLink.find(null))
    }

    @Test fun shortcodeToMediaIdMatchesYtDlp() {
        // Same value as yt-dlp's _id_to_pk("BQ0eAlwhDrw").
        assertEquals("1455920561485265648", ReelLink.shortcodeToMediaId("BQ0eAlwhDrw"))
        // Private-post shortcodes carry 28 extra characters that aren't part of the id.
        assertEquals("1455920561485265648", ReelLink.shortcodeToMediaId("BQ0eAlwhDrw" + "x".repeat(28)))
    }

    @Test fun picksLargestVideo() {
        val product = JSONObject(
            """{"user":{"username":"maker"},"caption":{"text":"hi"},
               "video_versions":[{"url":"https://v.cdn/small.mp4","width":480,"height":854},
                                 {"url":"https://v.cdn/big.mp4","width":720,"height":1280}],
               "image_versions2":{"candidates":[{"url":"https://i.cdn/t.jpg"}]}}""",
        )
        val info = MediaParser.parseProduct(product, "abc")
        assertEquals("maker", info.username)
        assertEquals(1, info.media.size)
        assertEquals("https://v.cdn/big.mp4", info.media[0].url)
        assertEquals("https://i.cdn/t.jpg", info.media[0].thumbnailUrl)
    }

    @Test fun carouselKeepsPhotosAndVideosInOrder() {
        val product = JSONObject(
            """{"carousel_media":[
                 {"image_versions2":{"candidates":[{"url":"https://i.cdn/small.jpg","width":320,"height":320},
                                                   {"url":"https://i.cdn/a.jpg","width":1080,"height":1080}]}},
                 {"video_versions":[{"url":"https://v.cdn/1.mp4","width":720,"height":1280}]},
                 {"video_versions":[{"url":"https://v.cdn/2.mp4","width":720,"height":1280}]}]}""",
        )
        val media = MediaParser.parseProduct(product, "abc").media
        assertEquals(listOf("https://i.cdn/a.jpg", "https://v.cdn/1.mp4", "https://v.cdn/2.mp4"), media.map { it.url })
        assertEquals(listOf(false, true, true), media.map { it.isVideo })
    }

    @Test fun photoPostIsOnePhoto() {
        val product = JSONObject("""{"image_versions2":{"candidates":[{"url":"https://i.cdn/a.jpg"}]}}""")
        assertFalse(MediaParser.parseProduct(product, "abc").media.single().isVideo)
    }

    @Test fun readsLicensedSong() {
        val product = JSONObject(
            """{"clips_metadata":{"music_info":{"music_asset_info":{"title":"Kesariya","display_artist":"Arijit Singh"}}}}""",
        )
        assertEquals(Song("Kesariya", "Arijit Singh"), MediaParser.song(product))
    }

    @Test fun readsOriginalAudio() {
        val product = JSONObject(
            """{"clips_metadata":{"music_info":null,"original_sound_info":{"original_audio_title":"Original audio","ig_artist":{"username":"maker"}}}}""",
        )
        assertEquals(Song("Original audio", "maker"), MediaParser.song(product))
    }

    @Test fun readsPhotoPostSong() {
        val product = JSONObject("""{"music_metadata":{"music_info":{"music_asset_info":{"title":"Song","display_artist":"Band"}}}}""")
        assertEquals(Song("Song", "Band"), MediaParser.song(product))
    }

    @Test fun readsPhotoPostSongFile() {
        val product = JSONObject(
            """{"image_versions2":{"candidates":[{"url":"https://i.cdn/a.jpg"}]},
               "music_metadata":{"music_info":{"music_asset_info":{"title":"Song","display_artist":"Band",
               "progressive_download_url":"https://a.cdn/song.m4a"}}}}""",
        )
        val info = MediaParser.parseProduct(product, "abc")
        assertEquals("https://a.cdn/song.m4a", info.song?.audioUrl)
        assertTrue(info.hasPhoto)
    }

    @Test fun namesSoundFields() {
        val product = JSONObject("""{"music_metadata":null,"has_audio":false,"user":{}}""")
        assertEquals("has_audio, music_metadata=null", MediaParser.soundFields(product))
    }

    @Test fun matchesSongFileNames() {
        assertTrue(ReelSaver.isNameFor("reelix_maker_Chunk8-jurw_song.m4a", "Chunk8-jurw"))
        assertEquals("audio/mp4" to "m4a", ReelSaver.audioTypeOf("video/mp4"))
        assertEquals("audio/mpeg" to "mp3", ReelSaver.audioTypeOf("audio/mpeg"))
    }

    @Test fun noSongIsNull() {
        assertNull(MediaParser.song(JSONObject("{}")))
    }

    @Test fun readsMediaFromPageScript() {
        val script = """{"require":[["RelayPrefetchedStreamCache","next",[],["adp",{"__bbox":{"result":{"data":
            {"xig_polaris_media":{"if_not_gated_logged_out":{"user":{"username":"u1"},"caption":{"text":"a } brace \" quote"},
            "video_versions":[{"url":"https://v.cdn/p.mp4","width":720,"height":1280}]}}}}}}]]]}"""
        val info = MediaParser.parseFromPageScripts(listOf("nothing here", script), "abc")
        assertNotNull(info)
        assertEquals("https://v.cdn/p.mp4", info!!.media.single().url)
        assertEquals("u1", info.username)
    }

    @Test fun readsEscapedVideoUrlFromEmbed() {
        val html = """<script>s.handle({\"gql_data\":{\"shortcode_media\":{\"video_url\":\"https:\\/\\/scontent.cdninstagram.com\\/v\\/t50.mp4?a=1\\u0026b=2\"}}})</script>"""
        val info = MediaParser.parseFromEmbedHtml(html, "abc")
        assertEquals("https://scontent.cdninstagram.com/v/t50.mp4?a=1&b=2", info?.media?.single()?.url)
    }

    @Test fun embedWithoutMediaIsNull() {
        assertNull(MediaParser.parseFromEmbedHtml("<html><img src=\"https://x/y.jpg\"></html>", "abc"))
    }

    @Test fun readsPhotoFromEmbed() {
        val html = """<img class="EmbeddedMediaImage" alt="x" src="https://scontent.cdninstagram.com/p.jpg?a=1&amp;b=2">"""
        val info = MediaParser.parseFromEmbedHtml(html, "abc")
        assertEquals("https://scontent.cdninstagram.com/p.jpg?a=1&b=2", info?.media?.single()?.url)
        assertFalse(info!!.media.single().isVideo)
    }

    @Test fun matchesSavedFileNames() {
        assertTrue(ReelSaver.isNameFor("reelix_maker_Chunk8-jurw.mp4", "Chunk8-jurw"))
        assertTrue(ReelSaver.isNameFor("reelix_maker_Chunk8-jurw_2.mp4", "Chunk8-jurw"))
        assertTrue(ReelSaver.isNameFor("reelix_Chunk8-jurw.mp4", "Chunk8-jurw"))
        assertFalse(ReelSaver.isNameFor("reelix_maker_Chunk8Xjurw.mp4", "Chunk8-jurw"))
        assertFalse(ReelSaver.isNameFor("reelix_maker_Chunk8-jurwz.mp4", "Chunk8-jurw"))
        assertTrue(ReelSaver.isNameFor("reelix_maker_Chunk8-jurw_3.jpg", "Chunk8-jurw"))
        assertFalse(ReelSaver.isNameFor("reelix_maker_Chunk8-jurw.txt", "Chunk8-jurw"))
    }
}
