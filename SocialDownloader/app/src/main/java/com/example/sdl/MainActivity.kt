package com.example.sdl

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.*
import android.provider.MediaStore
import android.view.View
import android.view.WindowManager
import android.webkit.MimeTypeMap
import android.widget.*
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File

class MainActivity : Activity() {
    private lateinit var link: EditText
    private lateinit var format: Spinner
    private lateinit var download: Button
    private lateinit var update: Button
    private lateinit var status: TextView
    private var busy = false

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 40) }
        link = EditText(this).apply { id = View.generateViewId(); hint = "https://"; minHeight = 140 }
        format = Spinner(this).apply { id = View.generateViewId(); minimumHeight = 140 }
        format.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            listOf("Video, best quality", "Video, 720p tak", "Audio MP3", "Audio M4A"))
        download = Button(this).apply { text = "Download"; setOnClickListener { start() } }
        update = Button(this).apply { text = "Download engine update karein"; setOnClickListener { updateEngine() } }
        status = TextView(this).apply {
            textSize = 18f; text = "Link paste karein ya share karein."
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        box.addView(TextView(this).apply { text = "Video ka link"; labelFor = link.id })
        box.addView(link)
        box.addView(TextView(this).apply { text = "Format chunein"; labelFor = format.id })
        listOf(format, download, update, status).forEach { box.addView(it) }
        setContentView(ScrollView(this).apply { addView(box); fitsSystemWindows = true })
        readShare(intent)
        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); readShare(intent) }

    private fun readShare(i: Intent) {
        val text = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
        if (busy) { say("Pehla download jari hai. Baad mein dobara share karein."); return }
        link.setText(findUrl(text) ?: text)
        say("Link mil gaya. Format chunein aur Download dabayein.")
    }

    private fun findUrl(text: String) = Regex("https?://\\S+").find(text)?.value
    private fun say(message: String) = runOnUiThread { status.text = message }

    private fun work(job: () -> Unit) {
        busy = true; download.isEnabled = false; update.isEnabled = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Thread {
            try {
                YoutubeDL.getInstance().init(applicationContext)
                FFmpeg.getInstance().init(applicationContext)
                job()
            } catch (e: Throwable) {
                say("Masla hua: ${e.message?.takeLast(500)}")
            }
            runOnUiThread {
                busy = false; download.isEnabled = true; update.isEnabled = true
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }.start()
    }

    private fun updateEngine() {
        say("Update ho raha hai.")
        work { YoutubeDL.getInstance().updateYoutubeDL(applicationContext); say("Engine update check mukammal.") }
    }

    private fun start() {
        val url = findUrl(link.text.toString()) ?: return say("Sahi link daalein.").let {}
        val choice = format.selectedItemPosition
        say("Download shuru ho raha hai.")
        work {
            val dir = File(cacheDir, "job").apply { deleteRecursively(); mkdirs() }
            val request = YoutubeDLRequest(url)
            request.addOption("--no-playlist")
            request.addOption("-o", "${dir.absolutePath}/%(title).60B [%(id)s].%(ext)s")
            if (choice < 2) {
                request.addOption("-S", if (choice == 0) "vcodec:h264,res,acodec:m4a" else "vcodec:h264,res:720,acodec:m4a")
                request.addOption("--merge-output-format", "mp4")
            } else {
                request.addOption("-x")
                request.addOption("--audio-format", if (choice == 2) "mp3" else "m4a")
            }
            var last = 0
            YoutubeDL.getInstance().execute(request) { percent, _, _ ->
                val step = percent.toInt() / 25 * 25
                if (step > last) { last = step; say("$step feesad ho gaya.") }
            }
            val files = dir.listFiles()?.filter { it.isFile && it.extension != "part" }.orEmpty()
            if (files.isEmpty()) error("Koi file nahi bani.")
            files.forEach { save(it) }
            dir.deleteRecursively()
            say("Download mukammal. File Downloads folder mein hai.")
        }
    }

    private fun save(file: File) {
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
            ?: "application/octet-stream"
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("File save nahi hui.")
            contentResolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        } else {
            val target = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), file.name)
            file.copyTo(target, overwrite = true)
            MediaScannerConnection.scanFile(this, arrayOf(target.path), null, null)
        }
    }
}
