package bg.xtremeplayer.pro

import android.os.Bundle
import android.net.Uri
import android.view.View
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.net.HttpURLConnection
import java.net.URL

private data class Playlist(val id: String, val name: String, val url: String)
private data class Channel(val name: String, val group: String, val url: String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { XtremeHome() }
    }
}

@Composable
private fun XtremeHome() {
    val context = LocalContext.current
    val playlists = remember { mutableStateListOf<Playlist>() }
    var showAdd by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Playlist?>(null) }
    var channels by remember { mutableStateOf<List<Channel>>(emptyList()) }
    var playingChannel by remember { mutableStateOf<Channel?>(null) }
    var playbackError by remember { mutableStateOf("") }
    var isFullscreen by remember { mutableStateOf(false) }

    DisposableEffect(isFullscreen) {
        val window = (context as? android.app.Activity)?.window
        if (isFullscreen) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window?.decorView?.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                )
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window?.decorView?.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window?.decorView?.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        }
    }
    BackHandler(enabled = isFullscreen) { isFullscreen = false }
    var status by remember { mutableStateOf("Готов за добавяне на плейлиста") }
    var loading by remember { mutableStateOf(false) }

    fun savePlaylists() {
        val array = JSONArray()
        playlists.forEach { p ->
            array.put(JSONObject().put("id", p.id).put("name", p.name).put("url", p.url))
        }
        context.getSharedPreferences("xtreme_player", 0).edit()
            .putString("playlists", array.toString()).apply()
    }

    fun refresh(playlist: Playlist, openAfter: Boolean) {
        loading = true
        status = "Зареждане: ${playlist.name}…"
        Thread {
            try {
                val (text, finalUrl) = downloadM3u(playlist.url)
                val parsed = parseM3u(text, finalUrl)
                if (parsed.isEmpty()) {
                    val preview = text.take(180).replace("\n", " ")
                    throw IllegalStateException("Адресът отговори, но не намерих M3U канали. Получено: $preview")
                }
                android.os.Handler(context.mainLooper).post {
                    channels = parsed
                    loading = false
                    status = "Успешно: заредени ${parsed.size} канала"
                    if (openAfter) selected = playlist
                }
            } catch (e: Exception) {
                android.os.Handler(context.mainLooper).post {
                    loading = false
                    status = "Неуспешно зареждане: ${e.message ?: e.javaClass.simpleName}"
                }
            }
        }.start()
    }

    LaunchedEffect(Unit) {
        val raw = context.getSharedPreferences("xtreme_player", 0).getString("playlists", "[]")
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                playlists.add(Playlist(o.getString("id"), o.getString("name"), o.getString("url")))
            }
        } catch (_: Exception) { }
        playlists.toList().forEach { refresh(it, false) }
    }

    MaterialTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0B1020)) {
            Column(Modifier.padding(20.dp)) {
                Text("XTREME PLAYER PRO", style = MaterialTheme.typography.headlineSmall, color = Color.White)
                Spacer(Modifier.height(6.dp))
                Text("Вашите плейлисти — всяка отделно", color = Color(0xFFB8C2D9))
                Spacer(Modifier.height(20.dp))
                if (selected == null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Плейлисти", color = Color.White, style = MaterialTheme.typography.titleLarge)
                        Button(onClick = { showAdd = true }) { Text("＋ Добави") }
                    }
                    Spacer(Modifier.height(12.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(playlists, key = { it.id }) { playlist ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = Color(0xFF18233B)),
                                modifier = Modifier.fillMaxWidth().clickable { refresh(playlist, true) }
                            ) {
                                Column(Modifier.padding(16.dp)) {
                                    Text(playlist.name, color = Color.White, style = MaterialTheme.typography.titleMedium)
                                    Spacer(Modifier.height(4.dp))
                                    Text("M3U / M3U8 • докоснете за зареждане", color = Color(0xFFB8C2D9))
                                    TextButton(onClick = {
                                        playlists.remove(playlist)
                                        savePlaylists()
                                    }) { Text("Изтрий плейлистата") }
                                }
                            }
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(selected!!.name, color = Color.White, style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { selected = null; channels = emptyList() }) { Text("Назад") }
                    }
                    Text("${channels.size} канала", color = Color(0xFFB8C2D9))
                    playingChannel?.let { channel ->
                        val exo = remember(channel.url) { ExoPlayer.Builder(context).build() }
                        DisposableEffect(exo) {
                            exo.setMediaItem(MediaItem.fromUri(Uri.parse(channel.url)))
                            exo.addListener(object : Player.Listener {
                                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                                    playbackError = "Грешка при възпроизвеждане: ${error.errorCodeName} — ${error.message.orEmpty()}"
                                }
                                override fun onPlaybackStateChanged(state: Int) {
                                    if (state == Player.STATE_READY) playbackError = ""
                                }
                            })
                            exo.prepare()
                            exo.playWhenReady = true
                            onDispose { exo.release() }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text("Сега се възпроизвежда: ${channel.name}", color = Color.White)
                        AndroidView(
                            modifier = Modifier.fillMaxWidth().height(220.dp),
                            factory = { viewContext -> PlayerView(viewContext).apply { useController = true; player = exo } },
                            update = { it.player = exo }
                        )
                        TextButton(onClick = { isFullscreen = true }) { Text("⛶ Цял екран") }
                        if (isFullscreen) {
                            Dialog(
                                onDismissRequest = { isFullscreen = false },
                                properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
                            ) {
                                AndroidView(
                                    modifier = Modifier.fillMaxSize(),
                                    factory = { viewContext -> PlayerView(viewContext).apply { useController = true; player = exo } },
                                    update = { it.player = exo }
                                )
                            }
                        }
                        if (playbackError.isNotBlank()) Text(playbackError, color = Color(0xFFFF8A80))
                    }
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val grouped = channels.groupBy { it.group.ifBlank { "Без категория" } }
                        grouped.forEach { (group, entries) ->
                            item(key = "group_$group") {
                                Text(group, color = Color(0xFF72B7FF), style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                            }
                            items(entries) { channel ->
                                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF18233B)),
                                    modifier = Modifier.fillMaxWidth().clickable { playingChannel = channel; playbackError = "" }) {
                                    Text(channel.name, color = Color.White, modifier = Modifier.padding(12.dp))
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(if (loading) "Зареждане…" else status, color = Color(0xFF8FA3C7))
            }
        }
    }

    if (showAdd) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Добави M3U плейлиста") },
            text = {
                Column {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Име") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("M3U / M3U8 URL") })
                }
            },
            confirmButton = {
                Button(onClick = {
                    val cleanUrl = url.trim()
                    if (cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
                        val p = Playlist(java.util.UUID.randomUUID().toString(),
                            name.trim().ifBlank { "Моя плейлиста ${playlists.size + 1}" }, cleanUrl)
                        playlists.add(p)
                        savePlaylists()
                        showAdd = false
                        refresh(p, true)
                    }
                }) { Text("Добави и зареди") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Отказ") } }
        )
    }
}


private fun downloadM3u(startUrl: String): Pair<String, URL> {
    var current = URL(startUrl)
    repeat(10) { redirect ->
        val connection = (current.openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 30000
            instanceFollowRedirects = false
            requestMethod = "GET"
            setRequestProperty("User-Agent", "VLC/3.0.20 LibVLC/3.0.20")
            setRequestProperty("Accept", "*/*")
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                    ?: throw IllegalStateException("HTTP $code: липсва Location за пренасочване")
                current = URL(current, location)
                return@repeat
            }
            if (code !in 200..299) {
                val detail = connection.errorStream?.bufferedReader()?.use { it.readText() }?.take(250).orEmpty()
                throw IllegalStateException("HTTP $code ${connection.responseMessage}. ${detail}")
            }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                .removePrefix("\uFEFF")
            return body to current
        } finally {
            connection.disconnect()
        }
    }
    throw IllegalStateException("Твърде много HTTP пренасочвания (301/302). Провери краткия M3U адрес.")
}

private fun parseM3u(content: String, baseUrl: URL): List<Channel> {
    val result = mutableListOf<Channel>()
    var pendingName = ""
    var pendingGroup = ""
    content.lineSequence().forEach { raw ->
        val line = raw.trim().removePrefix("\uFEFF")
        if (line.startsWith("#EXTINF", ignoreCase = true)) {
            val comma = line.indexOf(',')
            pendingName = if (comma >= 0) line.substring(comma + 1).trim().ifBlank { "Канал" } else "Канал"
            val groupMatch = Regex("""group-title\s*=\s*(?:"([^"]*)"|'([^']*)'|([^,\s]*))""", RegexOption.IGNORE_CASE).find(line)
            pendingGroup = groupMatch?.let { it.groups[1]?.value ?: it.groups[2]?.value ?: it.groups[3]?.value.orEmpty() }.orEmpty().trim()
        } else if (line.isNotEmpty() && !line.startsWith("#")) {
            val streamAddress = line.substringBefore('|').trim()
            if (streamAddress.isNotEmpty()) {
                try {
                    val resolved = URL(baseUrl, streamAddress).toString()
                    if (resolved.startsWith("http://") || resolved.startsWith("https://")) {
                        result.add(Channel(pendingName.ifBlank { streamAddress }, pendingGroup, resolved))
                        pendingName = ""
                        pendingGroup = ""
                    }
                } catch (_: Exception) { }
            }
        }
    }
    return result
}
