package com.example.sdl

import android.app.*
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.os.*
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File

class DownloadService : Service() {
    companion object {
        @Volatile var running = false
        @Volatile var percent = 0
        @Volatile var message = ""
        @Volatile var cancelled = false

        @Synchronized fun prepare(context: Context) {
            YoutubeDL.getInstance().init(context)
            FFmpeg.getInstance().init(context)
            val prefs = context.getSharedPreferences("engine", Context.MODE_PRIVATE)
            if (System.currentTimeMillis() - prefs.getLong("nightly", 0) > 86400000L) {
                try { update(context) } catch (e: Exception) { }
            }
        }

        @Synchronized fun update(context: Context): String {
            YoutubeDL.getInstance().init(context)
            YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.NIGHTLY)
            context.getSharedPreferences("engine", Context.MODE_PRIVATE)
                .edit().putLong("nightly", System.currentTimeMillis()).apply()
            return YoutubeDL.getInstance().version(context) ?: "maloom nahi"
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notice(text: String, ongoing: Boolean): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel("dl", "Downloads", NotificationManager.IMPORTANCE_LOW))
            Notification.Builder(this, "dl")
        } else Notification.Builder(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        builder.setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("Social Downloader")
            .setContentText(text).setContentIntent(open).setOngoing(ongoing).setOnlyAlertOnce(true)
        if (ongoing) builder.setProgress(100, percent, false)
        return builder.build()
    }

    private fun show(id: Int, text: String, ongoing: Boolean) =
        getSystemService(NotificationManager::class.java).notify(id, notice(text, ongoing))

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val url = intent?.getStringExtra("url")
        val code = intent?.getStringExtra("code")
        if (url == null || code == null) { stopSelf(); return START_NOT_STICKY }
        if (running) return START_REDELIVER_INTENT
        running = true; cancelled = false; percent = 0; message = "Download shuru ho raha hai."
        startForeground(1, notice(message, true))
        val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sdl:dl")
        lock.acquire(6 * 60 * 60 * 1000L)
        Thread {
            var result = ""
            try {
                prepare(applicationContext)
                val source = intent?.getStringExtra("source") ?: "auto"
                val list = if (source != "auto") listOf(source)
                    else if ("tiktok.com" in url) listOf("tikwm", "browser", "engine") else listOf("engine", "update")
                val errors = mutableListOf<String>()
                for (s in list) {
                    try {
                        val media = when (s) {
                            "tikwm" -> tikwm(url)
                            "browser" -> browser(applicationContext, url)
                            else -> { if (s == "update") update(applicationContext); null }
                        }
                        download(url, code, s, media)
                        break
                    } catch (e: Exception) {
                        errors.add("$s: ${e.message?.takeLast(150)}")
                        if (cancelled || s == list.last()) error(errors.joinToString(". "))
                        percent = 0
                        message = "Yeh source fail hua. Doosra try ho raha hai."
                        show(1, message, true)
                    }
                }
                result = "Download mukammal. Social Media Downloads folder dekhein."
            } catch (e: Throwable) {
                result = if (cancelled) "Cancel ho gaya." else "Download nahi hua: ${e.message?.takeLast(300)}"
            }
            message = result; running = false
            if (lock.isHeld) lock.release()
            stopForeground(true)
            show(2, result, false)
            stopSelf()
        }.start()
        return START_REDELIVER_INTENT
    }

    private fun download(url: String, code: String, source: String, media: Media?) {
        val audio = !code.first().isDigit()
        // Folder stays after a failure so that partial files can continue.
        val dir = File(filesDir, "jobs/${(url + code + source).hashCode()}").apply { mkdirs() }
        var attempt = 0
        var refreshed = false
        while (true) {
            if (cancelled) error("cancel")
            val request = YoutubeDLRequest(media?.url ?: url)
            val name = media?.let { "TikTok " + it.id.ifEmpty { url.hashCode().toString() } }
            if (media != null) {
                request.addOption("--add-header", "User-Agent:" + media.agent)
                if (media.cookie.isNotEmpty()) {
                    request.addOption("--add-header", "Referer:https://www.tiktok.com/")
                    request.addOption("--add-header", "Cookie:" + media.cookie)
                }
            }
            request.addOption("--no-playlist")
            request.addOption("--continue")
            request.addOption("--retries", "10")
            request.addOption("--fragment-retries", "10")
            request.addOption("--socket-timeout", "30")
            request.addOption("--concurrent-fragments", "8")
            request.addOption("-o", "${dir.absolutePath}/" + (name ?: "%(title).60B [%(id)s]") + ".%(ext)s")
            if (audio) {
                request.addOption("-f", "ba/b")
                request.addOption("-x")
                request.addOption("--audio-format", code.substringBefore('-'))
                request.addOption("--audio-quality", code.substringAfter('-'))
            } else {
                request.addOption("-f", "bv*+ba/b")
                request.addOption("-S", "res:$code,vcodec:h264,acodec:m4a")
                request.addOption("--merge-output-format", "mp4/mkv")
            }
            try {
                var previous = 0f
                var second = false
                YoutubeDL.getInstance().execute(request, "job") { p, _, _ ->
                    if (p >= 0) {
                        if (p < previous - 30) second = true
                        previous = p
                        val now = if (second) 90 + (p * 0.09f).toInt() else (p * 0.9f).toInt()
                        if (now > percent) {
                            percent = now
                            message = "Download ho raha hai, ${now / 10 * 10} feesad."
                            show(1, "$now feesad", true)
                        }
                    }
                }
                break
            } catch (e: Exception) {
                val text = e.message.orEmpty().lowercase()
                if (!cancelled && !refreshed && "403" in text) {
                    refreshed = true
                    try { update(applicationContext) } catch (u: Exception) { }
                    dir.listFiles()?.forEach { it.delete() }
                    percent = 0
                    continue
                }
                val network = listOf("timed out", "network", "connection", "resolve", "urlopen").any { it in text }
                if (cancelled || !network || ++attempt > 60) throw e
                message = "Internet ka masla. Dobara koshish ho rahi hai."
                show(1, message, true)
                Thread.sleep(10000)
            }
        }
        if (cancelled) error("cancel")
        val files = dir.listFiles()?.filter { it.isFile && it.extension != "part" && it.extension != "ytdl" }.orEmpty()
        if (files.isEmpty()) error("Koi file nahi bani.")
        files.forEach { save(it, if (audio) "Audios" else "Videos") }
        dir.deleteRecursively()
        percent = 100
    }

    private fun save(file: File, folder: String) {
        val path = "Social Media Downloads/$folder"
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
            ?: "application/octet-stream"
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$path")
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("File save nahi hui.")
            contentResolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        } else {
            val root = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val target = File(File(root, path).apply { mkdirs() }, file.name)
            file.copyTo(target, overwrite = true)
            MediaScannerConnection.scanFile(this, arrayOf(target.path), null, null)
        }
    }
}
