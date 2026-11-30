package dev.graft.app.ui.screens.online

import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.graft.app.data.github.GitHubApi
import dev.graft.app.data.github.GitHubResult
import dev.graft.app.ui.screens.editor.MarkdownPreview
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private data class Entry(val name: String, val path: String, val isDir: Boolean, val size: Long)
private data class Release(val title: String, val notes: String, val url: String)

private sealed interface Page {
    data object Loading : Page
    data class Failed(val message: String) : Page
    data class Folder(val entries: List<Entry>) : Page
    data class Document(val text: String, val markdown: Boolean) : Page
    data class Releases(val list: List<Release>) : Page
}

private fun decodeText(json: String): Page {
    val o = JSONObject(json)
    if (o.optString("encoding") != "base64") return Page.Failed("This file is too large to preview.")
    val text = String(Base64.decode(o.getString("content"), Base64.DEFAULT), Charsets.UTF_8)
    if (text.contains('\u0000')) return Page.Failed("Binary files can't be previewed.")
    return Page.Document(text, o.optString("name").endsWith(".md", ignoreCase = true))
}

private fun parseFolder(json: String): Page {
    val a = JSONArray(json)
    val list = (0 until a.length()).map { a.getJSONObject(it) }
        .map { Entry(it.getString("name"), it.getString("path"), it.getString("type") == "dir", it.optLong("size")) }
    return Page.Folder(list.sortedWith(compareBy<Entry> { !it.isDir }.thenBy { it.name.lowercase() }))
}

private fun parseReleases(json: String): Page {
    val a = JSONArray(json)
    return Page.Releases((0 until a.length()).map { a.getJSONObject(it) }.map {
        Release(it.optString("tag_name"), if (it.isNull("body")) "" else it.optString("body"), it.optString("html_url"))
    })
}

/** OctoGit-style browser: read a GitHub repository without cloning it. */
@Composable
fun OnlineBrowser(fullName: String, token: String?, onClose: () -> Unit) {
    var tab by remember { mutableStateOf("Code") }
    var path by remember { mutableStateOf("") }
    var file by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableStateOf<Page>(Page.Loading) }
    var starred by remember { mutableStateOf<Boolean?>(null) }
    var starBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val links = LocalUriHandler.current
    val base = "https://api.github.com/repos/$fullName"
    val starUrl = "https://api.github.com/user/starred/$fullName"

    LaunchedEffect(Unit) {
        if (!token.isNullOrBlank()) {
            starred = when (val r = GitHubApi.http(starUrl, "GET", token)) {
                is GitHubResult.Success -> true
                is GitHubResult.Error -> if (r.message == "Not Found") false else null
            }
        }
    }
    LaunchedEffect(tab, path, file) {
        page = Page.Loading
        val url = when {
            tab == "README" -> "$base/readme"
            tab == "Releases" -> "$base/releases?per_page=20"
            else -> "$base/contents/${Uri.encode(file ?: path, "/")}"
        }
        page = when (val r = GitHubApi.http(url, "GET", token)) {
            is GitHubResult.Error -> Page.Failed(r.message)
            is GitHubResult.Success -> runCatching {
                when {
                    tab == "Releases" -> parseReleases(r.data)
                    tab == "README" || file != null -> decodeText(r.data)
                    else -> parseFolder(r.data)
                }
            }.getOrElse { Page.Failed("Couldn't read GitHub's response.") }
        }
    }

    fun back() {
        when {
            file != null -> file = null
            tab == "Code" && path.isNotEmpty() -> path = path.substringBeforeLast('/', "")
            else -> onClose()
        }
    }

    Dialog(onDismissRequest = { back() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalIconButton(onClick = { back() }) { Icon(Icons.Filled.ArrowBack, "Back") }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(fullName.substringBefore('/'), style = MaterialTheme.typography.labelMedium)
                        Text(fullName.substringAfter('/'), style = MaterialTheme.typography.titleLarge,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    starred?.let { on ->
                        FilledTonalIconButton(enabled = !starBusy, onClick = {
                            starBusy = true
                            scope.launch {
                                val r = GitHubApi.http(starUrl, if (on) "DELETE" else "PUT", token, if (on) null else "")
                                if (r is GitHubResult.Success) starred = !on
                                starBusy = false
                            }
                        }) { Icon(if (on) Icons.Filled.Star else Icons.Filled.StarBorder, if (on) "Unstar" else "Star") }
                    }
                    FilledTonalIconButton(onClick = { links.openUri("https://github.com/$fullName") }) {
                        Icon(Icons.Filled.OpenInNew, "Open on GitHub")
                    }
                }
                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Code", "README", "Releases").forEach {
                        FilterChip(selected = tab == it, onClick = { tab = it; file = null }, label = { Text(it) })
                    }
                }
                if (tab == "Code") Text("/" + (file ?: path), Modifier.padding(16.dp, 4.dp), fontFamily = FontFamily.Monospace)
                when (val p = page) {
                    Page.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
                    is Page.Failed -> Text(p.message, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                    is Page.Folder -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(p.entries, key = { it.path }) { e ->
                            Card(Modifier.fillMaxWidth().clickable { if (e.isDir) path = e.path else file = e.path }) {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(if (e.isDir) Icons.Filled.Folder else Icons.Filled.Description, null)
                                    Text(e.name, Modifier.weight(1f).padding(horizontal = 12.dp))
                                    if (!e.isDir) Text("${e.size} B", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                    is Page.Document -> if (p.markdown) MarkdownPreview(p.text) else {
                        val lines = remember(p.text) { p.text.split('\n') }
                        LazyColumn(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).width(1600.dp),
                            contentPadding = PaddingValues(12.dp)) {
                            itemsIndexed(lines) { i, line ->
                                Text("${(i + 1).toString().padStart(4)}  $line", fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp, softWrap = false)
                            }
                        }
                    }
                    is Page.Releases -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (p.list.isEmpty()) item { Text("No releases yet.") }
                        items(p.list) { r ->
                            Card(Modifier.fillMaxWidth().clickable { links.openUri(r.url) }) {
                                Column(Modifier.padding(16.dp)) {
                                    Text(r.title, style = MaterialTheme.typography.titleMedium)
                                    Text(r.notes, maxLines = 8, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
