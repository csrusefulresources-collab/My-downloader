package com.example.sdl

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.*
import org.json.JSONObject

class Media(val url: String, val title: String, val id: String, val cookie: String, val agent: String)

private const val AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36"
private const val SCRIPT = """(function(){
  try {
    var d = JSON.parse(document.getElementById('__UNIVERSAL_DATA_FOR_REHYDRATION__').textContent);
    var i = d.__DEFAULT_SCOPE__['webapp.video-detail'].itemInfo.itemStruct;
    if (i.video.playAddr) return {url: i.video.playAddr, title: i.desc, id: i.id};
  } catch (e) {}
  var v = document.querySelector('video source, video');
  if (v && v.src && v.src.indexOf('http') === 0) return {url: v.src, title: document.title, id: ''};
  return null;
})()"""

/** Opens the page in a real browser engine and reads the video address. Call on the main thread. */
@SuppressLint("SetJavaScriptEnabled")
fun resolveTikTok(context: Context, page: String, done: (Media?) -> Unit): () -> Unit {
    val handler = Handler(Looper.getMainLooper())
    val web = WebView(context)
    var finished = false
    var tries = 0
    fun stop() { if (!finished) { finished = true; handler.removeCallbacksAndMessages(null); web.destroy() } }
    web.settings.javaScriptEnabled = true
    web.settings.domStorageEnabled = true
    web.settings.userAgentString = AGENT
    web.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.url.scheme?.startsWith("http") != true
    }
    web.loadUrl(page)
    fun poll() {
        web.evaluateJavascript(SCRIPT) { result ->
            if (finished) return@evaluateJavascript
            if (result != null && result.startsWith("{")) {
                val j = JSONObject(result)
                val address = j.getString("url")
                val manager = CookieManager.getInstance()
                val cookie = listOfNotNull(manager.getCookie("https://www.tiktok.com"), manager.getCookie(address)).joinToString("; ")
                stop()
                done(Media(address, j.optString("title"), j.optString("id"), cookie, AGENT))
            } else if (++tries > 25) { stop(); done(null) }
            else handler.postDelayed({ poll() }, 1000)
        }
    }
    handler.postDelayed({ poll() }, 1500)
    return { stop() }
}
