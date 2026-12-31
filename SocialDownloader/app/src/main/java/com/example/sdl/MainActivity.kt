package com.example.sdl

import android.Manifest
import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.os.*
import android.view.View
import android.widget.*
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var link: EditText
    private lateinit var info: TextView
    private lateinit var type: Spinner
    private lateinit var format: Spinner
    private lateinit var download: Button
    private lateinit var cancel: Button
    private lateinit var bar: ProgressBar
    private lateinit var status: TextView
    private val audioCodes = listOf("mp3-128K", "mp3-320K", "m4a-0", "opus-0")
    private val audioNames = listOf("MP3 128 kbps", "MP3 320 kbps", "M4A", "Opus")
    private val heights = listOf(144, 240, 360, 480, 720)
    private var videoCodes = heights.map { it.toString() }
    private var videoLabels = heights.map { "${it}p" }
    private var audioLabels = audioNames
    private var seen = ""
    private var request = 0
    private val prefs by lazy { getSharedPreferences("choice", MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val running = DownloadService.running
            bar.visibility = if (running) View.VISIBLE else View.GONE
            cancel.visibility = bar.visibility
            download.isEnabled = !running
            bar.progress = DownloadService.percent
            if (DownloadService.message != seen) { seen = DownloadService.message; status.text = seen }
            handler.postDelayed(this, 500)
        }
    }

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
        info = TextView(this).apply { textSize = 18f }
        type = Spinner(this)
        type.adapter = adapter(listOf("Video", "Audio"))
        format = Spinner(this)
        download = button("Download") { start() }
        cancel = button("Cancel") { DownloadService.cancelled = true; YoutubeDL.getInstance().destroyProcessById("job") }
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { contentDescription = "Download progress" }
        status = TextView(this).apply { textSize = 18f; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        label("Video ka link", link); add(link)
        add(button("Paste karein") {
            val clip = (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
            link.setText(clip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()); load()
        })
        add(button("Title aur size dekhein") { load() })
        add(info)
        add(button("Download engine update karein") {
            status.text = "Engine update ho raha hai. Intezar karein."
            Thread {
                val result = try { "Engine version: " + DownloadService.update(applicationContext) }
                    catch (e: Throwable) { "Update nahi hua: ${e.message?.takeLast(300)}" }
                runOnUiThread { status.text = result }
            }.start()
        })
        label("Video ya Audio", type); add(type)
        label("Format", format); add(format)
        listOf(download, cancel, bar, status).forEach { add(it) }
        setContentView(ScrollView(this).apply { addView(box); fitsSystemWindows = true })
        type.setSelection(prefs.getInt("type", 0))
        show()
        type.onItemSelectedListener = onPick { prefs.edit().putInt("type", it).apply(); show() }
        format.onItemSelectedListener = onPick {
            val codes = codes()
            if (it != preferred() && it in codes.indices) prefs.edit().putString(key(), codes[it]).apply()
        }
        val wanted = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33) wanted.add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT < 29) wanted.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        if (wanted.isNotEmpty()) requestPermissions(wanted.toTypedArray(), 1)
        readShare(intent)
    }

    override fun onResume() { super.onResume(); handler.post(tick) }
    override fun onPause() { handler.removeCallbacks(tick); super.onPause() }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); readShare(intent) }

    private fun readShare(i: Intent) {
        val text = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
        link.setText(findUrl(text) ?: text); load()
    }

    private fun onPick(action: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: View?, position: Int, id: Long) = action(position)
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }

    private fun adapter(items: List<String>) = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
    private fun findUrl(text: String) = Regex("https?://\\S+").find(text)?.value
    private fun isVideo() = type.selectedItemPosition == 0
    private fun codes() = if (isVideo()) videoCodes else audioCodes
    private fun key() = if (isVideo()) "video" else "audio"

    private fun preferred(): Int {
        val saved = prefs.getString(key(), if (isVideo()) "480" else "mp3-128K")!!
        val exact = codes().indexOf(saved)
        if (exact >= 0) return exact
        return if (isVideo()) videoCodes.indexOfLast { it.toInt() <= saved.toInt() }.coerceAtLeast(0) else 0
    }

    private fun show() {
        format.adapter = adapter(if (isVideo()) videoLabels else audioLabels)
        format.setSelection(preferred())
    }

    private fun load() {
        val url = findUrl(link.text.toString()) ?: run { status.text = "Sahi link daalein."; return }
        val mine = ++request
        videoCodes = heights.map { it.toString() }; videoLabels = heights.map { "${it}p" }; audioLabels = audioNames
        show()
        info.text = "Maloomat li ja rahi hain. Aap chahein to abhi Download daba sakte hain."
        Thread {
            try {
                DownloadService.prepare(applicationContext)
                val r = YoutubeDLRequest(url)
                r.addOption("-J"); r.addOption("--no-playlist"); r.addOption("--no-warnings")
                val json = JSONObject(YoutubeDL.getInstance().execute(r).out)
                runOnUiThread { if (mine == request) fill(json) }
            } catch (e: Throwable) {
                runOnUiThread { if (mine == request) info.text = "Maloomat nahi milin. Phir bhi Download try kar sakte hain. ${e.message?.takeLast(200)}" }
            }
        }.start()
    }

    private fun fill(json: JSONObject) {
        val seconds = json.optDouble("duration", 0.0)
        val array = json.optJSONArray("formats")
        val all = if (array == null) listOf(json) else (0 until array.length()).map { array.getJSONObject(it) }
        fun bytes(f: JSONObject): Double {
            val exact = f.optDouble("filesize", 0.0)
            val approx = f.optDouble("filesize_approx", 0.0)
            return if (exact > 0) exact else if (approx > 0) approx else f.optDouble("tbr", 0.0) * 125 * seconds
        }
        fun size(b: Double) = if (b <= 0) "size maloom nahi" else "taqreeban %.1f MB".format(b / 1048576)
        fun side(f: JSONObject) = minOf(f.optInt("width", f.optInt("height")), f.optInt("height"))
        val sound = all.filter { it.optString("vcodec") == "none" }.maxOfOrNull { bytes(it) } ?: 0.0
        val pictures = all.filter { it.optString("vcodec") != "none" && side(it) > 0 }
        val top = pictures.maxOfOrNull { side(it) } ?: 720
        val usable = heights.filter { it <= top }.ifEmpty { listOf(144) }
        videoCodes = usable.map { it.toString() }
        videoLabels = usable.map { h ->
            val best = pictures.filter { side(it) <= h }.maxByOrNull { side(it) }
            var total = if (best == null) 0.0 else bytes(best)
            if (total > 0 && best?.optString("acodec") == "none") total += sound
            "${h}p, ${size(total)}"
        }
        audioLabels = audioNames.mapIndexed { i, name ->
            "$name, ${size(if (i == 0) 16000 * seconds else if (i == 1) 40000 * seconds else sound)}"
        }
        info.text = "Title: ${json.optString("title")}\nChannel: ${json.optString("uploader")}\nDuration: ${seconds.toInt() / 60} minute ${seconds.toInt() % 60} second"
        show()
        status.text = "Maloomat mil gayin."
    }

    private fun start() {
        val url = findUrl(link.text.toString()) ?: run { status.text = "Sahi link daalein."; return }
        val code = codes().getOrNull(format.selectedItemPosition) ?: return
        val intent = Intent(this, DownloadService::class.java).putExtra("url", url).putExtra("code", code)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
        download.isEnabled = false
    }
}
