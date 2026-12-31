package com.example.sdl

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Free public service: the TikTok link is sent to tikwm.com. Call on a background thread. */
fun tikwm(page: String): Media {
    val address = "https://www.tikwm.com/api/?hd=1&url=" + URLEncoder.encode(page, "UTF-8")
    val connection = URL(address).openConnection() as HttpURLConnection
    connection.connectTimeout = 20000
    connection.readTimeout = 30000
    connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Android)")
    try {
        val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        val data = json.optJSONObject("data") ?: error("TikWM: " + json.optString("msg"))
        var video = data.optString("hdplay").ifEmpty { data.optString("play") }
        if (video.isEmpty()) error("TikWM: video nahi mili")
        if (video.startsWith("/")) video = "https://www.tikwm.com" + video
        return Media(video, data.optString("title"), data.optString("id"), "", "Mozilla/5.0 (Android)")
    } finally { connection.disconnect() }
}

/** Runs the in-app browser on the main thread and waits. Call on a background thread. */
fun browser(context: Context, page: String): Media {
    val latch = CountDownLatch(1)
    var found: Media? = null
    var stop: (() -> Unit)? = null
    val main = Handler(Looper.getMainLooper())
    main.post {
        try { stop = resolveTikTok(context, page) { found = it; latch.countDown() } }
        catch (e: Exception) { latch.countDown() }
    }
    latch.await(45, TimeUnit.SECONDS)
    main.post { stop?.invoke() }
    return found ?: error("Browser: video detect nahi hui")
}
