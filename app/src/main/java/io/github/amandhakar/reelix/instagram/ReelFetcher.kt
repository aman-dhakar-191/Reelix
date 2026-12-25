package io.github.amandhakar.reelix.instagram

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class ReelFetchException(message: String) : Exception(message)

/**
 * Asks Instagram about a post the way its own website does, from inside a hidden WebView.
 *
 * The WebView is the phone's real Chrome engine, so Instagram sees an ordinary mobile browser:
 * same TLS fingerprint, same cookies, the phone's own internet address. The calls themselves follow
 * yt-dlp's Instagram extractor (2026.12.12):
 *  1. signed in (a sessionid cookie): GET /api/v1/media/<id>/info/
 *  2. signed out: GET /api/v1/web/get_ruling_for_content/, then POST /api/graphql
 *     (PolarisLoggedOutDesktopWWWPostRootContentQuery) with the page's LSD token
 *  3. the media JSON that the reel's own page embeds
 *  4. the embed page's video_url
 *
 * A photo post's song is often missing from the signed-out answer, so for those Reelix also asks
 * /api/v1/media/<id>/info/, the website's by-shortcode query and the page's own JSON.
 *
 * Every call must be made on the main thread.
 */
class ReelFetcher(private val webView: WebView) {

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var pageFinished: CompletableDeferred<String>? = null
    @Volatile private var result: CompletableDeferred<Pair<String, String>>? = null
    @Volatile private var token: String = ""
    @Volatile private var currentHost: String? = null

    init {
        configure()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configure() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = false
            blockNetworkImage = true
            mediaPlaybackRequiresUserGesture = true
            // Present as plain mobile Chrome rather than an in-app WebView.
            userAgentString = WebSettings.getDefaultUserAgent(webView.context).replace("; wv)", ")")
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        webView.addJavascriptInterface(Bridge(), "ReelixBridge")
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                !isInstagram(request.url)

            override fun onPageFinished(view: WebView, url: String) {
                currentHost = Uri.parse(url).host
                pageFinished?.complete(url)
            }
        }
    }

    val userAgent: String get() = webView.settings.userAgentString

    private inner class Bridge {
        @JavascriptInterface
        fun onResult(callToken: String, kind: String, payload: String) {
            // Only the script Reelix injected knows the token, and only on Instagram's pages.
            if (callToken != token || !isInstagramHost(currentHost)) return
            result?.complete(kind to payload)
        }
    }

    suspend fun fetch(link: ReelLink, config: InstagramConfig): ReelInfo {
        val notes = mutableListOf<String>()

        // Steps 1 to 3 run on the reel's own page, so cookies and the LSD token are Instagram's own.
        val landed = load(link.pageUrl)
        if (landed == null) notes += "page did not load"
        if (landed != null) {
            val (kind, payload) = runScript(apiScript(link, config)) ?: ("timeout" to "")
            when (kind) {
                "product" -> {
                    val product = runCatching { JSONObject(payload) }.getOrNull()
                    val info = product?.let { runCatching { MediaParser.parseProduct(it, link.shortcode) }.getOrNull() }
                    if (info != null && info.media.isNotEmpty()) return withSong(info, product, link, config)
                    if (info != null) throw ReelFetchException("There's no photo or video in this post to save.")
                    notes += "unreadable media"
                }
                "scripts" -> {
                    val scripts = runCatching { JSONArray(payload) }.getOrNull()
                        ?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }.orEmpty()
                    MediaParser.parseFromPageScripts(scripts, link.shortcode)?.let { return withSong(it, null, link, config) }
                    notes += "page had no media"
                }
                else -> notes += "$kind $payload".take(300)
            }
            if (landed.contains("/accounts/login")) notes += "sent to login"
        }

        // Step 4: the embed page, which Instagram serves to other websites.
        if (load(link.embedUrl) != null) {
            val (kind, payload) = runScript(EMBED_SCRIPT) ?: ("timeout" to "")
            if (kind == "html") MediaParser.parseFromEmbedHtml(payload, link.shortcode)?.let { return it }
        }

        android.util.Log.w("Reelix", "fetch failed for ${link.shortcode}: $notes")
        throw ReelFetchException(
            if (notes.any { it.contains("login") || it.contains("Restricted") })
                "Instagram wants you signed in to see this reel. It may be private, or Instagram is limiting requests for now."
            else
                "Instagram didn't share this reel. It may be private or deleted, or Instagram is limiting requests for now, so try again in a few minutes."
        )
    }

    /**
     * For a photo post whose answer had no song file, asks Instagram the other ways a signed-out visitor can.
     * The reel's page must still be loaded. Never fails the save.
     */
    private suspend fun withSong(info: ReelInfo, product: JSONObject?, link: ReelLink, config: InstagramConfig): ReelInfo {
        if (!info.hasPhoto || info.song?.audioUrl != null) return info
        var song = info.song
        val notes = mutableListOf<String>()
        product?.let { notes += "first answer had " + MediaParser.soundFields(it) }
        runCatching {
            val (kind, payload) = runScript(apiScript(link, config, songOnly = true)) ?: ("timeout" to "")
            if (kind == "song") {
                val answer = JSONObject(payload)
                val items = answer.optJSONArray("items")
                for (i in 0 until (items?.length() ?: 0)) {
                    val item = items!!.optJSONObject(i) ?: continue
                    val found = MediaParser.song(item.getJSONObject("item"))
                    notes += item.optString("source") + " had " + MediaParser.soundFields(item.getJSONObject("item"))
                    if (found != null && (song == null || found.audioUrl != null)) song = found
                }
                val scripts = answer.optJSONArray("scripts")
                    ?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }.orEmpty()
                MediaParser.parseFromPageScripts(scripts, link.shortcode)?.song?.let {
                    if (song == null || it.audioUrl != null) song = it
                }
                val errors = answer.optJSONArray("errors")
                for (i in 0 until (errors?.length() ?: 0)) notes += errors!!.optString(i)
            } else {
                notes += "song lookup $kind"
            }
        }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            notes += "song lookup failed"
        }
        val lookup = if (song?.audioUrl == null) notes.joinToString("; ").take(600) else null
        lookup?.let { android.util.Log.i("Reelix", "no song file for ${link.shortcode}: $it") }
        return info.copy(song = song, songLookup = lookup)
    }

    /** Loads [url] and waits for it to finish, returning the address it ended on. */
    private suspend fun load(url: String): String? {
        val done = CompletableDeferred<String>()
        pageFinished = done
        main.post { webView.loadUrl(url) }
        val landed = withTimeoutOrNull(PAGE_TIMEOUT_MS) { done.await() }
        pageFinished = null
        return landed
    }

    private suspend fun runScript(script: String): Pair<String, String>? {
        val callToken = UUID.randomUUID().toString()
        token = callToken
        val done = CompletableDeferred<Pair<String, String>>()
        result = done
        main.post { webView.evaluateJavascript(script.replace("__TOKEN__", callToken), null) }
        val out = withTimeoutOrNull(SCRIPT_TIMEOUT_MS) { done.await() }
        result = null
        return out
    }

    private fun apiScript(link: ReelLink, config: InstagramConfig, songOnly: Boolean = false): String {
        val signedIn = CookieManager.getInstance().getCookie("https://www.instagram.com")
            ?.contains("sessionid=") == true
        val cfg = JSONObject()
            .put("token", "__TOKEN__")
            .put("pk", link.mediaId)
            .put("docId", config.docId)
            .put("appId", config.appId)
            .put("asbdId", config.asbdId)
            .put("signedIn", signedIn)
            .put("songOnly", songOnly)
            .put("shortcode", link.shortcode.let { if (it.length > 28) it.dropLast(28) else it })
            .put("shortcodeDocId", config.shortcodeDocId)
        return API_SCRIPT.replace("__CFG__", cfg.toString())
    }

    fun stop() {
        main.post { webView.stopLoading() }
    }

    companion object {
        private const val PAGE_TIMEOUT_MS = 20_000L
        private const val SCRIPT_TIMEOUT_MS = 20_000L

        fun isInstagram(uri: Uri): Boolean = uri.scheme == "https" && isInstagramHost(uri.host)

        fun isInstagramHost(host: String?): Boolean =
            host != null && (host == "instagram.com" || host.endsWith(".instagram.com"))

        private val API_SCRIPT = """
(function(cfg){
  var B = window.ReelixBridge;
  function done(kind, data){ try { B.onResult(cfg.token, kind, typeof data === 'string' ? data : JSON.stringify(data)); } catch(e) {} }
  function lsdToken(){
    var eq = document.getElementById('__eqmc');
    if (eq) { try { var j = JSON.parse(eq.textContent); if (j && j.l) return j.l; } catch(e) {} }
    var html = document.documentElement.innerHTML;
    var m = html.match(/"LSD",\[\],\{"token":"([^"]+)"/); if (m) return m[1];
    m = html.match(/"lsd":"([^"]+)"/); if (m) return m[1];
    return null;
  }
  function cookie(name){ var m = document.cookie.match('(?:^|; )' + name + '=([^;]*)'); return m ? decodeURIComponent(m[1]) : null; }
  function pageScripts(){
    var out = [], s = document.getElementsByTagName('script');
    for (var i = 0; i < s.length; i++) { var t = s[i].textContent; if (t && t.indexOf('xig_polaris_media') >= 0) out.push(t); }
    return out;
  }
  var base = { 'X-IG-App-ID': cfg.appId, 'X-ASBD-ID': cfg.asbdId, 'X-IG-WWW-Claim': '0', 'Accept': '*/*' };
  async function graphql(name, docId, variables, lsd, csrf){
    var h = Object.assign({}, base, {
      'X-FB-Friendly-Name': name,
      'X-FB-LSD': lsd,
      'X-Requested-With': 'XMLHttpRequest',
      'Content-Type': 'application/x-www-form-urlencoded'
    });
    if (csrf) h['X-CSRFToken'] = csrf;
    var body = new URLSearchParams({
      lsd: lsd,
      fb_api_caller_class: 'RelayModern',
      fb_api_req_friendly_name: name,
      server_timestamps: 'true',
      variables: JSON.stringify(variables),
      doc_id: docId
    });
    var g = await fetch('/api/graphql', { method: 'POST', headers: h, body: body, credentials: 'include' });
    var text = await g.text();
    return { status: g.status, data: (JSON.parse(text.replace(/^for \(;;\);/, '')) || {}).data };
  }
  async function songLookup(){
    var out = { items: [], errors: [], scripts: pageScripts() };
    try {
      var r = await fetch('/api/v1/media/' + cfg.pk + '/info/', { headers: base, credentials: 'include' });
      var j = r.ok ? await r.json() : null;
      if (j && j.items && j.items.length) out.items.push({ source: 'info', item: j.items[0] });
      else out.errors.push('info ' + r.status);
    } catch(e) { out.errors.push('info failed'); }
    var lsd = lsdToken();
    if (lsd) {
      try {
        var q = await graphql('PolarisPostActionLoadPostQueryShortcodeQuery', cfg.shortcodeDocId,
          { shortcode: cfg.shortcode }, lsd, cookie('csrftoken'));
        var web = q.data && q.data.xdt_api__v1__media__shortcode__web_info;
        if (web && web.items && web.items.length) out.items.push({ source: 'web', item: web.items[0] });
        else out.errors.push('web empty ' + q.status);
      } catch(e) { out.errors.push('web failed'); }
    } else {
      out.errors.push('no lsd');
    }
    done('song', out);
  }
  (async function(){
    if (cfg.songOnly) return songLookup();
    var errors = [];
    if (cfg.signedIn) {
      try {
        var r = await fetch('/api/v1/media/' + cfg.pk + '/info/', { headers: base, credentials: 'include' });
        if (r.ok) { var j = await r.json(); if (j.items && j.items.length) return done('product', j.items[0]); }
        errors.push('info ' + r.status);
      } catch(e) { errors.push('info ' + e); }
    }
    var ruling = null;
    try {
      var rr = await fetch('/api/v1/web/get_ruling_for_content/?content_type=MEDIA&target_id=' + cfg.pk, { headers: base, credentials: 'include' });
      ruling = await rr.json();
    } catch(e) { errors.push('ruling ' + e); }
    var lsd = lsdToken();
    if (lsd) {
      try {
        var csrf = cookie('csrftoken');
        var q = await graphql('PolarisLoggedOutDesktopWWWPostRootContentQuery', cfg.docId, { media_id: cfg.pk }, lsd,
          ruling && ruling.status === 'ok' ? csrf : null);
        var media = q.data && q.data.xig_polaris_media;
        if (media && media.if_not_gated_logged_out) return done('product', media.if_not_gated_logged_out);
        errors.push('graphql empty ' + q.status);
      } catch(e) { errors.push('graphql ' + e); }
    } else {
      errors.push('no lsd');
    }
    var scripts = pageScripts();
    if (scripts.length) return done('scripts', scripts);
    if (ruling && (ruling.title || ruling.description)) errors.push((ruling.title || '') + ': ' + (ruling.description || ''));
    done('fail', errors.join(' | ') + ' @ ' + location.pathname);
  })();
})(__CFG__);
""".trimIndent()

        private val EMBED_SCRIPT = """
(function(){
  try { window.ReelixBridge.onResult('__TOKEN__', 'html', document.documentElement.outerHTML); } catch(e) {}
})();
""".trimIndent()
    }
}
