package com.example.sdl

import android.Manifest
import android.app.Activity
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.*
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.WindowManager
import android.webkit.MimeTypeMap
import android.widget.*
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.io.File

class Choice(val label: String, val key: String, val height: Int, val args: List<Pair<String, String?>>) {
    override fun toString() = label
}

class MainActivity : Activity() {
    private lateinit var link: EditText
    private lateinit var info: TextView
    private lateinit var type: Spinner
    private lateinit var format: Spinner
    private lateinit var fetch: Button
    private lateinit var download: Button
    private lateinit var cancel: Button
    private lateinit var update: Button
    private lateinit var bar: ProgressBar
    private lateinit var status: TextView
    private var videos = listOf<Choice>()
    private var audios = listOf<Choice>()
    private var fetchedUrl = ""
    private var busy = false
    @Volatile private var cancelled = false
    private val prefs by lazy { getSharedPreferences("choice", MODE_PRIVATE) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 40) }
        fun add(v: View) { v.minimumHeight = 140; box.addView(v) }
        fun label(t: String, target: View) {
            target.id = View.generateViewId()
            box.addView(TextView(this).apply { text = t; labelFor = target.id })
        }
        fun button(t: String, action: () -> Unit) = Button(this).apply { text = t; setOnClickListener { action() } }

        link = EditText(this).apply { hint = "https://"; setSingleLine() }
        info = TextView(this).apply { textSize = 18f; isFocusable = true }
        type = Spinner(this)
        type.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("Video", "Audio"))
        format = Spinner(this)
        fetch = button("Maloomat aur formats dekhein") { load() }
        download = button("Download") { start() }
        cancel = button("Cancel") { cancelled = true; YoutubeDL.getInstance().destroyProcessById("job") }
        update = button("Download engine update karein") {
            work("Engine update ho raha hai.") {
                YoutubeDL.getInstance().updateYoutubeDL(applicationContext)
                say("Engine update check mukammal.")
            }
        }
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { contentDescription = "Progress" }
        status = TextView(this).apply {
            textSize = 18f; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }

        label("Video ka link", link); add(link)
        add(button("Clipboard se paste karein") { paste() })
        add(fetch); add(info)
        label("Qisam: Video ya Audio", type); add(type)
        label("Format aur size", format); add(format)
        listOf(download, cancel, bar, status, update).forEach { add(it) }
        setContentView(ScrollView(this).apply { addView(box); fitsSystemWindows = true })

        type.setSelection(prefs.getInt("type", 0))
        type.onItemSelectedListener = onPick { prefs.edit().putInt("type", it).apply(); showFormats() }
        format.onItemSelectedListener = onPick { position ->
            val list = current()
            // Save only a real change by the user, not the automatic fallback.
            val auto = preferred(list)
            if (position != auto && position in list.indices) {
                prefs.edit().putString("key${type.selectedItemPosition}", list[position].key)
                    .putInt("height", list[position].height).apply()
            }
        }
        link.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (fetchedUrl.isNotEmpty() && findUrl(s.toString()) != fetchedUrl) reset()
            }
        })
        idle()
        say("Link paste karein ya share karein.")
        readShare(intent)
        if (Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
    }

    private fun onPick(action: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: View?, position: Int, id: Long) = action(position)
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); readShare(intent) }

    private fun readShare(i: Intent) {
        val url = findUrl(i.getStringExtra(Intent.EXTRA_TEXT) ?: return) ?: return say("Share mein link nahi mila.")
        if (busy) return say("Pehla kaam jari hai. Baad mein dobara share karein.")
        link.setText(url)
        load()
    }

    private fun paste() {
        val clip = (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
        val url = findUrl(clip?.getItemAt(0)?.coerceToText(this)?.toString() ?: "")
        if (url == null) say("Clipboard mein link nahi hai.") else { link.setText(url); say("Link paste ho gaya.") }
    }

    private fun findUrl(text: String) = Regex("https?://\\S+").find(text)?.value
    private fun say(message: String) = runOnUiThread { status.text = message }
    private fun current() = if (type.selectedItemPosition == 0) videos else audios

    private fun preferred(list: List<Choice>): Int {
        val key = prefs.getString("key${type.selectedItemPosition}", null) ?: return 0
        val exact = list.indexOfFirst { it.key == key }
        if (exact >= 0) return exact
        if (type.selectedItemPosition != 0) return 0
        val wanted = prefs.getInt("height", 0)
        val near = list.indexOfFirst { it.height in 1..wanted }
        return if (near >= 0) near else 0
    }

    private fun showFormats() {
        val list = current()
        format.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, list)
        if (list.isNotEmpty()) format.setSelection(preferred(list))
    }

    private fun reset() {
        fetchedUrl = ""; videos = emptyList(); audios = emptyList(); info.text = ""
        showFormats(); download.isEnabled = false
    }

    private fun idle() {
        busy = false; fetch.isEnabled = true; update.isEnabled = true; cancel.isEnabled = false
        download.isEnabled = fetchedUrl.isNotEmpty()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun work(message: String, job: () -> Unit) {
        busy = true; cancelled = false
        listOf(fetch, download, update).forEach { it.isEnabled = false }
        cancel.isEnabled = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        say(message)
        Thread {
            try {
                YoutubeDL.getInstance().init(applicationContext)
                FFmpeg.getInstance().init(applicationContext)
                job()
            } catch (e: Throwable) {
                say(if (cancelled) "Cancel ho gaya." else "Masla hua: ${e.message?.takeLast(500)}")
            }
            runOnUiThread { idle() }
        }.start()
    }

    private fun load() {
        val url = findUrl(link.text.toString()) ?: return say("Sahi link daalein.")
        reset()
        work("Maloomat li ja rahi hain.") {
            val request = YoutubeDLRequest(url)
            request.addOption("-J")
            request.addOption("--no-playlist")
            request.addOption("--no-warnings")
            val json = JSONObject(YoutubeDL.getInstance().execute(request, "job").out)
            if (cancelled) error("cancel")
            parse(json, url)
        }
    }

    private fun JSONObject.str(name: String) = if (isNull(name)) "" else optString(name)

    private fun size(bytes: Double) =
        if (bytes <= 0) "size maloom nahi" else "taqreeban %.1f MB".format(bytes / 1048576)

    private fun parse(json: JSONObject, url: String) {
        val seconds = json.optDouble("duration", 0.0)
        val array = json.optJSONArray("formats")
        val all = if (array == null) listOf(json) else (0 until array.length()).map { array.getJSONObject(it) }
        fun bytes(f: JSONObject): Double {
            val exact = f.optDouble("filesize", 0.0)
            val approx = f.optDouble("filesize_approx", 0.0)
            return if (exact > 0) exact else if (approx > 0) approx else f.optDouble("tbr", 0.0) * 125 * seconds
        }
        val audioOnly = all.filter { it.str("vcodec") == "none" && it.str("acodec") != "none" }
        val bestAudio = audioOnly.maxByOrNull { it.optDouble("abr", it.optDouble("tbr", 0.0)) }
        val audioBytes = if (bestAudio == null) 0.0 else bytes(bestAudio)

        val video = mutableListOf(Choice("Behtareen video (auto)", "best", 100000,
            listOf("-S" to "res,vcodec:h264,acodec:m4a", "--merge-output-format" to "mp4/mkv")))
        all.filter { it.str("vcodec") != "none" && it.str("ext") != "mhtml" && it.str("format_id") != "" }
            .sortedWith(compareByDescending<JSONObject> { it.optInt("height") }.thenByDescending { it.optDouble("tbr", 0.0) })
            .forEach { f ->
                val id = f.str("format_id")
                val height = f.optInt("height")
                val ext = f.str("ext")
                val codec = f.str("vcodec").substringBefore('.')
                val fps = f.optInt("fps")
                val needsAudio = f.str("acodec") == "none"
                var total = bytes(f)
                if (needsAudio && total > 0) total += audioBytes
                val name = if (height > 0) "${height}p" else id
                video.add(Choice(
                    "$name $ext $codec ${if (fps > 0) "$fps fps" else ""}, ${size(total)}",
                    "$height $ext $codec $fps", height,
                    listOf("-f" to (if (needsAudio) "$id+bestaudio/$id" else id), "--merge-output-format" to "mp4/mkv")))
            }

        val audio = mutableListOf<Choice>()
        fun convert(name: String, codec: String, quality: String, estimate: Double) {
            audio.add(Choice("$name, ${size(estimate)}", name, 0,
                listOf("-f" to "bestaudio/best", "-x" to null, "--audio-format" to codec, "--audio-quality" to quality)))
        }
        listOf(320, 256, 192, 128, 96, 64).forEach { convert("MP3 $it kbps", "mp3", "${it}K", it * 125 * seconds) }
        convert("Opus", "opus", "0", audioBytes)
        convert("M4A", "m4a", "0", audioBytes)
        convert("AAC", "aac", "0", audioBytes)
        convert("OGG Vorbis", "vorbis", "5", 160 * 125 * seconds)
        convert("FLAC", "flac", "0", 100000 * seconds)
        convert("WAV", "wav", "0", 192000 * seconds)
        audioOnly.sortedByDescending { it.optDouble("abr", 0.0) }.forEach { f ->
            val id = f.str("format_id")
            val ext = f.str("ext")
            val codec = f.str("acodec").substringBefore('.')
            val rate = f.optDouble("abr", 0.0).toInt()
            audio.add(Choice("Asal $ext $codec ${if (rate > 0) "$rate kbps" else ""} $id, ${size(bytes(f))}",
                "original $ext $codec $rate", 0, listOf("-f" to id)))
        }

        val time = "%d minute %d second".format(seconds.toInt() / 60, seconds.toInt() % 60)
        val details = "Title: ${json.str("title")}\nChannel: ${json.str("uploader")}\nDuration: $time"
        runOnUiThread {
            if (findUrl(link.text.toString()) != url) return@runOnUiThread
            videos = video; audios = audio; fetchedUrl = url
            info.text = details
            showFormats()
            say("Title: ${json.str("title")}. Format chunein aur Download dabayein.")
        }
    }

    private fun start() {
        val choice = current().getOrNull(format.selectedItemPosition) ?: return say("Pehle formats dekhein.")
        val url = fetchedUrl
        bar.progress = 0
        work("Download shuru ho raha hai.") {
            val dir = File(cacheDir, "job").apply { deleteRecursively(); mkdirs() }
            val request = YoutubeDLRequest(url)
            request.addOption("--no-playlist")
            request.addOption("--concurrent-fragments", "4")
            request.addOption("-o", "${dir.absolutePath}/%(title).60B [%(id)s].%(ext)s")
            choice.args.forEach { (name, value) ->
                if (value == null) request.addOption(name) else request.addOption(name, value)
            }
            var last = 0
            YoutubeDL.getInstance().execute(request, "job") { percent, _, _ ->
                val now = percent.toInt()
                runOnUiThread { bar.progress = now }
                val step = now / 25 * 25
                if (step > last) { last = step; say("$step feesad.") }
            }
            if (cancelled) error("cancel")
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
