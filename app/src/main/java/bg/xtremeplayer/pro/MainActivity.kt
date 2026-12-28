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
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import org.xmlpull.v1.XmlPullParser
import android.util.Xml

private data class Playlist(val id: String, val name: String, val url: String, val type: String = "m3u", val username: String = "", val password: String = "", val epgUrl: String = "")
private data class Channel(val name: String, val group: String, val url: String, val epgId: String = "")
private data class EpgProgram(val channelId: String, val title: String, val start: Long, val stop: Long)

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
    var showAddXtream by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Playlist?>(null) }
    var channels by remember { mutableStateOf<List<Channel>>(emptyList()) }
    var playingChannel by remember { mutableStateOf<Channel?>(null) }
    var playbackError by remember { mutableStateOf("") }
    var epgPrograms by remember { mutableStateOf<List<EpgProgram>>(emptyList()) }
    var epgStatus by remember { mutableStateOf("EPG не е заредена") }
    var isFullscreen by remember { mutableStateOf(false) }
    val favorites = remember { mutableStateListOf<String>() }
    var showFavoritesOnly by remember { mutableStateOf(false) }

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
            array.put(JSONObject().put("id", p.id).put("name", p.name).put("url", p.url).put("type", p.type).put("username", p.username).put("password", p.password).put("epgUrl", p.epgUrl))
        }
        context.getSharedPreferences("xtreme_player", 0).edit()
            .putString("playlists", array.toString()).apply()
    }

    fun refresh(playlist: Playlist, openAfter: Boolean) {
        loading = true
        status = "Зареждане: ${playlist.name}…"
        Thread {
            try {
                val parsed = if (playlist.type == "xtream") fetchXtreamChannels(playlist.url, playlist.username, playlist.password) else {
                    val (text, finalUrl) = downloadM3u(playlist.url)
                    parseM3u(text, finalUrl)
                }
                val guide = if (playlist.epgUrl.isNotBlank()) parseXmlTv(httpGetText(playlist.epgUrl)) else emptyList()
                if (parsed.isEmpty()) {
                    throw IllegalStateException("Не бяха намерени канали. Провери адреса или Xtream данните.")
                }
                android.os.Handler(context.mainLooper).post {
                    channels = parsed
                    epgPrograms = guide
                    epgStatus = if (playlist.epgUrl.isBlank()) "EPG: добави XMLTV адрес към плейлистата" else "EPG: заредени ${guide.size} предавания"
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
                playlists.add(Playlist(o.getString("id"), o.getString("name"), o.getString("url"), o.optString("type", "m3u"), o.optString("username", ""), o.optString("password", ""), o.optString("epgUrl", "")))
            }
        } catch (_: Exception) { }
        val savedFavorites = context.getSharedPreferences("xtreme_player", 0).getStringSet("favorites", emptySet()).orEmpty()
        favorites.addAll(savedFavorites)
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
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(onClick = { showAdd = true }) { Text("＋ M3U") }
                            Button(onClick = { showAddXtream = true }) { Text("＋ Xtream") }
                        }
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
                                    Text(if (playlist.type == "xtream") "Xtream Codes • докоснете за зареждане" else "M3U / M3U8 • докоснете за зареждане", color = Color(0xFFB8C2D9))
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
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column { Text("${channels.size} канала", color = Color(0xFFB8C2D9)); Text(epgStatus, color = Color(0xFF8FA3C7), style = MaterialTheme.typography.bodySmall) }
                        TextButton(onClick = { showFavoritesOnly = !showFavoritesOnly }) {
                            Text(if (showFavoritesOnly) "Всички канали" else "★ Любими")
                        }
                    }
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
                        val now = System.currentTimeMillis()
                        val guide = epgPrograms.filter { (it.channelId == channel.epgId || it.channelId.equals(channel.name, true)) && it.stop > now }.sortedBy { it.start }
                        val currentProgram = guide.firstOrNull { it.start <= now && it.stop > now }
                        val nextProgram = guide.firstOrNull { it.start > now }
                        Text("Сега: ${currentProgram?.title ?: "Няма информация"}", color = Color(0xFFB8C2D9))
                        Text("Следва: ${nextProgram?.title ?: "Няма информация"}", color = Color(0xFFB8C2D9))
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
                        val visibleChannels = if (showFavoritesOnly) channels.filter { favorites.contains(it.url) } else channels
                        val grouped = visibleChannels.groupBy { displayGroup(it.group) }
                        grouped.forEach { (group, entries) ->
                            item(key = "group_$group") {
                                Text(group, color = Color(0xFF72B7FF), style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                            }
                            items(entries) { channel ->
                                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF18233B)),
                                    modifier = Modifier.fillMaxWidth()) {
                                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(channel.name, color = Color.White, modifier = Modifier.weight(1f).clickable { playingChannel = channel; playbackError = "" }.padding(vertical = 14.dp))
                                        TextButton(onClick = {
                                            if (favorites.contains(channel.url)) favorites.remove(channel.url) else favorites.add(channel.url)
                                            context.getSharedPreferences("xtreme_player", 0).edit().putStringSet("favorites", favorites.toSet()).apply()
                                        }) { Text(if (favorites.contains(channel.url)) "★" else "☆", color = Color(0xFFFFD166)) }
                                    }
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
        var epgUrl by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Добави M3U плейлиста") },
            text = {
                Column {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Име") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("M3U / M3U8 URL") })
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = epgUrl, onValueChange = { epgUrl = it }, label = { Text("XMLTV / EPG URL (по желание)") })
                }
            },
            confirmButton = {
                Button(onClick = {
                    val cleanUrl = url.trim()
                    if (cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
                        val p = Playlist(java.util.UUID.randomUUID().toString(),
                            name.trim().ifBlank { "Моя плейлиста ${playlists.size + 1}" }, cleanUrl, epgUrl = epgUrl.trim())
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

    if (showAddXtream) {
        var name by remember { mutableStateOf("") }
        var server by remember { mutableStateOf("") }
        var username by remember { mutableStateOf("") }
        var password by remember { mutableStateOf("") }
        var epgUrl by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddXtream = false },
            title = { Text("Добави Xtream Codes") },
            text = {
                Column {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Име на плейлистата") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = server, onValueChange = { server = it }, label = { Text("Адрес на сървъра (http:// или https://)") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("Потребителско име") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Парола") }, singleLine = true)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = epgUrl, onValueChange = { epgUrl = it }, label = { Text("XMLTV / EPG URL (по желание)") })
                }
            },
            confirmButton = {
                Button(onClick = {
                    val cleanServer = server.trim().trimEnd('/')
                    if ((cleanServer.startsWith("http://") || cleanServer.startsWith("https://")) && username.isNotBlank() && password.isNotBlank()) {
                        val p = Playlist(java.util.UUID.randomUUID().toString(),
                            name.trim().ifBlank { "Xtream ${playlists.size + 1}" }, cleanServer, "xtream", username.trim(), password.trim(), epgUrl.trim())
                        playlists.add(p)
                        savePlaylists()
                        showAddXtream = false
                        refresh(p, true)
                    }
                }) { Text("Вход и зареждане") }
            },
            dismissButton = { TextButton(onClick = { showAddXtream = false }) { Text("Отказ") } }
        )
    }

}

private fun parseXmlTv(xml: String): List<EpgProgram> {
    val result = mutableListOf<EpgProgram>()
    val parser = Xml.newPullParser()
    parser.setInput(StringReader(xml))
    var channelId = ""
    var start = 0L
    var stop = 0L
    var title = ""
    var insideProgramme = false
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
        if (event == XmlPullParser.START_TAG) {
            when (parser.name) {
                "programme" -> {
                    insideProgramme = true
                    channelId = parser.getAttributeValue(null, "channel").orEmpty()
                    start = parseXmlTvDate(parser.getAttributeValue(null, "start").orEmpty())
                    stop = parseXmlTvDate(parser.getAttributeValue(null, "stop").orEmpty())
                    title = ""
                }
                "title" -> if (insideProgramme && title.isBlank()) title = parser.nextText().trim()
            }
        } else if (event == XmlPullParser.END_TAG && parser.name == "programme") {
            if (channelId.isNotBlank() && title.isNotBlank() && start > 0L && stop > start) {
                result.add(EpgProgram(channelId, title, start, stop))
            }
            insideProgramme = false
        }
        event = parser.next()
    }
    return result
}

private fun parseXmlTvDate(value: String): Long {
    if (value.isBlank()) return 0L
    for (pattern in listOf("yyyyMMddHHmmss Z", "yyyyMMddHHmmss")) {
        try {
            val format = SimpleDateFormat(pattern, Locale.US)
            format.isLenient = false
            return format.parse(value.trim())?.time ?: 0L
        } catch (_: Exception) { }
    }
    return 0L
}

private fun displayGroup(raw: String): String {
    val group = raw.trim().ifBlank { "Без категория" }
    val countries = listOf("България", "Български", "Bulgaria", "BG", "Germany", "Deutschland", "Германия", "United Kingdom", "UK", "Англия", "Italy", "Италия", "France", "Франция", "Spain", "Испания", "Turkey", "Турция", "Greece", "Гърция", "Romania", "Румъния", "Serbia", "Сърбия", "Russia", "Русия", "USA", "САЩ")
    val normalized = group.lowercase()
    val country = countries.firstOrNull { normalized == it.lowercase() || normalized.startsWith(it.lowercase() + " ") || normalized.startsWith(it.lowercase() + " |") || normalized.startsWith(it.lowercase() + " -") }
    return country ?: group
}

private fun fetchXtreamChannels(server: String, username: String, password: String): List<Channel> {
    fun enc(value: String) = java.net.URLEncoder.encode(value, "UTF-8")
    val base = server.trimEnd('/')
    val authUrl = "$base/player_api.php?username=${enc(username)}&password=${enc(password)}"
    val auth = JSONObject(httpGetText(authUrl))
    if (auth.optJSONObject("user_info")?.optString("auth") == "0") {
        throw IllegalStateException("Невалидно потребителско име или парола.")
    }
    val apiUrl = "$base/player_api.php?username=${enc(username)}&password=${enc(password)}&action=get_live_streams"
    val streams = org.json.JSONArray(httpGetText(apiUrl))
    val categoriesUrl = "$base/player_api.php?username=${enc(username)}&password=${enc(password)}&action=get_live_categories"
    val categories = org.json.JSONArray(httpGetText(categoriesUrl))
    val categoryNames = mutableMapOf<String, String>()
    for (i in 0 until categories.length()) {
        val item = categories.optJSONObject(i) ?: continue
        categoryNames[item.optString("category_id")] = item.optString("category_name", "Без категория")
    }
    val result = mutableListOf<Channel>()
    for (i in 0 until streams.length()) {
        val item = streams.optJSONObject(i) ?: continue
        val streamId = item.optString("stream_id")
        if (streamId.isBlank()) continue
        val extension = item.optString("container_extension").ifBlank { "ts" }
        val streamUrl = "$base/live/${enc(username)}/${enc(password)}/$streamId.$extension"
        val categoryId = item.optString("category_id")
        result.add(Channel(item.optString("name", "Канал $streamId"), categoryNames[categoryId] ?: "Без категория", streamUrl, item.optString("epg_channel_id", item.optString("name"))))
    }
    return result
}

private fun httpGetText(address: String): String {
    val connection = (URL(address).openConnection() as HttpURLConnection).apply {
        connectTimeout = 20000
        readTimeout = 30000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "VLC/3.0.20 LibVLC/3.0.20")
        setRequestProperty("Accept", "application/json, */*")
    }
    try {
        val code = connection.responseCode
        if (code !in 200..299) throw IllegalStateException("HTTP $code ${connection.responseMessage}")
        return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    } finally {
        connection.disconnect()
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
    var pendingEpgId = ""
    content.lineSequence().forEach { raw ->
        val line = raw.trim().removePrefix("\uFEFF")
        if (line.startsWith("#EXTINF", ignoreCase = true)) {
            val comma = line.indexOf(',')
            pendingName = if (comma >= 0) line.substring(comma + 1).trim().ifBlank { "Канал" } else "Канал"
            val groupMatch = Regex("""group-title\s*=\s*(?:"([^"]*)"|'([^']*)'|([^,\s]*))""", RegexOption.IGNORE_CASE).find(line)
            pendingGroup = groupMatch?.let { it.groups[1]?.value ?: it.groups[2]?.value ?: it.groups[3]?.value.orEmpty() }.orEmpty().trim()
            val epgMatch = Regex("""tvg-id\s*=\s*"([^"]*)"""", RegexOption.IGNORE_CASE).find(line)
            pendingEpgId = epgMatch?.groups?.get(1)?.value.orEmpty().ifBlank { pendingName }
        } else if (line.isNotEmpty() && !line.startsWith("#")) {
            val streamAddress = line.substringBefore('|').trim()
            if (streamAddress.isNotEmpty()) {
                try {
                    val resolved = URL(baseUrl, streamAddress).toString()
                    if (resolved.startsWith("http://") || resolved.startsWith("https://")) {
                        result.add(Channel(pendingName.ifBlank { streamAddress }, pendingGroup, resolved, pendingEpgId))
                        pendingName = ""
                        pendingGroup = ""
                        pendingEpgId = ""
                    }
                } catch (_: Exception) { }
            }
        }
    }
    return result
}
