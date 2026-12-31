package com.example.sdl

import android.Manifest
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.*
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private var link by mutableStateOf("")
    private var shared by mutableStateOf(0)

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        publish()
        read(intent)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        else if (Build.VERSION.SDK_INT < 29) requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        setContent {
            MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) { Screen() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); read(intent) }
    private fun read(i: Intent) { i.getStringExtra(Intent.EXTRA_TEXT)?.let { link = find(it) ?: it; shared++; i.removeExtra(Intent.EXTRA_TEXT); publish() } }

    /** Sharing shortcut so the app can appear in the top row of the share sheet. */
    private fun publish() {
        try {
            val shortcut = ShortcutInfo.Builder(this, "download").setShortLabel("Download")
                .setIcon(Icon.createWithResource(this, android.R.drawable.stat_sys_download_done))
                .setCategories(setOf("com.example.sdl.SHARE"))
                .setIntent(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_VIEW))
                .apply { if (Build.VERSION.SDK_INT >= 30) setLongLived(true) }.build()
            val manager = getSystemService(ShortcutManager::class.java)
            if (Build.VERSION.SDK_INT >= 30) manager.pushDynamicShortcut(shortcut) else manager.addDynamicShortcuts(listOf(shortcut))
        } catch (e: Exception) { }
    }
    private fun find(text: String) = Regex("https?://\\S+").find(text)?.value

    @Composable
    private fun Choice(text: String, selected: Boolean, pick: () -> Unit) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(selected, role = Role.RadioButton, onClick = pick),
            verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected, null); Spacer(Modifier.width(12.dp)); Text(text)
        }
    }

    @Composable
    private fun Screen() {
        val prefs = remember { getSharedPreferences("choice", MODE_PRIVATE) }
        var audio by remember { mutableStateOf(prefs.getBoolean("isAudio", false)) }
        var height by remember { mutableStateOf(prefs.getString("height", "480")!!) }
        var sound by remember { mutableStateOf(prefs.getString("sound", "mp3-128K")!!) }
        var title by remember { mutableStateOf("") }
        var note by remember { mutableStateOf("Link paste karein ya share karein.") }
        var sizes by remember { mutableStateOf(mapOf<String, String>()) }
        var source by remember { mutableStateOf("auto") }
        var auto by remember { mutableStateOf(prefs.getBoolean("auto", false)) }
        var running by remember { mutableStateOf(false) }
        var percent by remember { mutableStateOf(0) }
        val url = find(link)
        val tiktok = url?.contains("tiktok.com") == true

        LaunchedEffect(Unit) {
            var seen = DownloadService.message
            while (true) {
                running = DownloadService.running; percent = DownloadService.percent
                if (DownloadService.message != seen) { seen = DownloadService.message; note = seen }
                delay(500)
            }
        }

        LaunchedEffect(url) {
            title = ""; sizes = emptyMap(); source = "auto"
            if (url == null) return@LaunchedEffect
            delay(800)
            note = "Video detect ho rahi hai."
            if (tiktok) {
                try {
                    title = withContext(Dispatchers.IO) { tikwm(url).title }
                    note = "TikTok video mil gayi. Download dabayein."
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { note = "Title nahi mila. Download phir bhi try karein." }
            } else {
                try {
                    val json = withContext(Dispatchers.IO) {
                        DownloadService.prepare(applicationContext)
                        val r = YoutubeDLRequest(url)
                        r.addOption("-J"); r.addOption("--no-playlist"); r.addOption("--no-warnings")
                        JSONObject(YoutubeDL.getInstance().execute(r).out)
                    }
                    title = json.optString("title")
                    sizes = sizesOf(json)
                    note = "Video mil gayi. Format chun kar Download dabayein."
                } catch (e: CancellationException) { throw e }
                catch (e: Throwable) { note = "Maloomat nahi milin: ${e.message?.takeLast(200)}" }
            }
        }

        Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Social Downloader", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            OutlinedTextField(link, { link = it }, Modifier.fillMaxWidth(), label = { Text("Video ka link") }, singleLine = true)
            OutlinedButton({
                val clip = (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                val text = clip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString().orEmpty()
                link = find(text) ?: text
            }, Modifier.fillMaxWidth()) { Text("Paste karein") }
            if (title.isNotEmpty()) Text("Title: $title")
            Text("Qisam", Modifier.semantics { heading() })
            Choice("Video", !audio) { audio = false; prefs.edit().putBoolean("isAudio", false).apply() }
            Choice("Audio", audio) { audio = true; prefs.edit().putBoolean("isAudio", true).apply() }
            Text("Format", Modifier.semantics { heading() })
            if (audio) listOf("mp3-128K" to "MP3 128 kbps", "mp3-320K" to "MP3 320 kbps", "m4a-0" to "M4A", "opus-0" to "Opus")
                .forEach { (code, name) -> Choice(name, sound == code) { sound = code; prefs.edit().putString("sound", code).apply() } }
            else if (tiktok) Text("Behtareen dastiyaab video")
            else listOf("144", "240", "360", "480", "720").forEach { h ->
                Choice("${h}p ${sizes[h].orEmpty()}", height == h) { height = h; prefs.edit().putString("height", h).apply() }
            }
            if (tiktok) {
                Text("TikTok source", Modifier.semantics { heading() })
                listOf("auto" to "Auto: aik fail ho to doosra", "tikwm" to "TikWM server",
                    "browser" to "App ka browser", "engine" to "Download engine")
                    .forEach { (code, name) -> Choice(name, source == code) { source = code } }
            }
            fun begin() {
                startForegroundService(Intent(this@MainActivity, DownloadService::class.java)
                    .putExtra("url", url).putExtra("code", if (audio) sound else height).putExtra("source", source))
            }
            LaunchedEffect(shared) { if (shared > 0 && auto && url != null && !DownloadService.running) begin() }
            Button({ begin() }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = url != null && !running) { Text("Download") }
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(auto, role = Role.Switch) {
                auto = it; prefs.edit().putBoolean("auto", it).apply()
            }, verticalAlignment = Alignment.CenterVertically) {
                Switch(auto, null); Spacer(Modifier.width(12.dp)); Text("Share karte hi download shuru karein")
            }
            if (running) {
                LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
                OutlinedButton({ DownloadService.cancelled = true; YoutubeDL.getInstance().destroyProcessById("job") },
                    Modifier.fillMaxWidth()) { Text("Cancel") }
            }
            Text(note, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            OutlinedButton({
                note = "Engine update ho raha hai."
                CoroutineScope(Dispatchers.Main).launch {
                    note = try { "Engine version: " + withContext(Dispatchers.IO) { DownloadService.update(applicationContext) } }
                    catch (e: Throwable) { "Update nahi hua: ${e.message?.takeLast(300)}" }
                }
            }, Modifier.fillMaxWidth()) { Text("Download engine update karein") }
        }
    }

    private fun sizesOf(json: JSONObject): Map<String, String> {
        val array = json.optJSONArray("formats") ?: return emptyMap()
        val all = (0 until array.length()).map { array.getJSONObject(it) }
        val seconds = json.optDouble("duration", 0.0)
        fun bytes(f: JSONObject) = listOf(f.optDouble("filesize", 0.0), f.optDouble("filesize_approx", 0.0),
            f.optDouble("tbr", 0.0) * 125 * seconds).firstOrNull { it > 0 } ?: 0.0
        fun side(f: JSONObject) = minOf(f.optInt("width"), f.optInt("height"))
        val sound = all.filter { it.optString("vcodec") == "none" }.maxOfOrNull { bytes(it) } ?: 0.0
        return listOf(144, 240, 360, 480, 720).associate { h ->
            val best = all.filter { side(it) in 1..h }.maxByOrNull { side(it) }
            var total = if (best == null) 0.0 else bytes(best)
            if (total > 0 && best?.optString("acodec") == "none") total += sound
            h.toString() to if (total > 0) "taqreeban %.1f MB".format(total / 1048576) else ""
        }
    }
}
