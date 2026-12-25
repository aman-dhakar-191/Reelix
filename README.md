# Reelix

Save Instagram reels to your phone's gallery. Built for a private app store, for personal use.

## Use it

- In Instagram, tap **Share** on a reel, then pick **Save with Reelix** from the share sheet. A small sheet opens over Instagram, saves the video and gives you **Open** and **Share**.
- Or open Reelix, paste the reel's link and tap **Save reel**.

Videos land in **Movies/Reelix** and photos in **Pictures/Reelix**, so every gallery app shows them. A reel you saved before isn't downloaded again.

A photo post with a song also saves the song to **Music/Reelix**, when Instagram gives the file to a visitor who isn't signed in. It often doesn't name the song at all. Saving such a post again looks for the song again.

Works for public reels and video posts (all videos of a carousel). Private reels aren't supported yet.

## How it works

Reelix asks Instagram about the post the way Instagram's own website does, from a hidden WebView on the phone. The WebView is the phone's real Chrome engine, so Instagram sees an ordinary mobile browser on the phone's own connection. The calls follow [yt-dlp's Instagram extractor](https://github.com/yt-dlp/yt-dlp/blob/master/yt_dlp/extractor/instagram.py):

1. `GET /api/v1/web/get_ruling_for_content/` (sets Instagram's cookies)
2. `POST /api/graphql` with the page's LSD token and the post's media id (`PolarisLoggedOutDesktopWWWPostRootContentQuery`)
3. If that comes back empty: the media JSON embedded in the reel's own page
4. Last: the `video_url` in the embed page (`/p/<code>/embed/captioned/`)

For a photo post with no song file in that answer, Reelix also tries `/api/v1/media/<id>/info/`, the website's by-shortcode query and the page's own JSON.

The response holds direct mp4 links on Instagram's video servers; Reelix downloads the largest one.

Instagram changes the graphql `doc_id` now and then. The app reads [`config/instagram.json`](config/instagram.json) from this repo (cached for 6 hours), so updating that file fixes installed copies without a new release.

This uses Instagram's private web API, which is against Instagram's terms and can stop working at any time.

## AI agents

Turn on Settings > AI agents to let agent apps like [Agent Bridge](https://github.com/aman-dhakar-191/AgentBridge)
use Reelix. It offers two tools: `save_reel` (save a public reel or post from its link) and `list_saved_reels` (what's
saved, with each post's caption, song and song file). Each agent
app needs your OK once. The switch is off by default.

Settings > AI agents > Agent apps and activity opens the SDK's Agent access screen: the agent apps you've allowed and
what they did, with full details for each call, a CSV export and a Clear button.

## Captions and songs for other apps

Reelix saves videos to Movies/Reelix and photos to Pictures/Reelix. For each file it also keeps the post's link,
username, caption and song, which other apps can read through a read-only content provider:

- URI: `content://io.github.amandhakar.reelix.posts/media`, one row per saved file, newest first.
- Permission: the reading app declares
  `<uses-permission android:name="io.github.amandhakar.reelix.permission.READ_SAVED_POSTS" />` and, for Android 11+
  package visibility, `<queries><provider android:authorities="io.github.amandhakar.reelix.posts" /></queries>`.
- Columns: `media_uri` (the file's MediaStore uri), `file_name`, `relative_path`, `mime_type`, `is_video` (0 or 1),
  `shortcode`, `post_url`, `username`, `caption`, `song_title`, `song_artist`, `item_index` and `item_count`
  (place in a carousel, from 1; 0 for the song file), `saved_at` (milliseconds).
- A photo post's song file has a row of its own with the same `shortcode` and `post_url` and a `mime_type` starting
  `audio/`. Its `is_video` is 0, so tell it apart from photos by `mime_type`.
- Filter with a normal selection, for example `file_name = ?` or `media_uri = ?`.

Caption and song are empty when Instagram didn't include them. Files saved before 0.3.0 have no row.

## Build

CI builds with Gradle 9.9.3, AGP 9.5.3 and JDK 21 (see `.github/workflows`). Releases come from the **Release** workflow, which needs the `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD` secrets.
