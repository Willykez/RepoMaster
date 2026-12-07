@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.graft.app.ai

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.graft.app.App
import dev.graft.app.data.repository.TokenCrypto
import dev.graft.app.ui.components.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

// Phase 1 of the AI agent: providers, thinking levels, streaming chat, saved history, and read-only repo tools.
// The agent logic follows Nexus Forge (stream, tool loop, thinking-level fallback, Gemini signatures).

private data class Provider(val id: String, val name: String, val baseUrl: String, val keyEnc: String, val model: String)

private object Store {
    private fun p(c: Context) = c.getSharedPreferences("ai_agent", Context.MODE_PRIVATE)
    fun providers(c: Context): List<Provider> = runCatching {
        val a = JSONArray(p(c).getString("providers", "[]"))
        (0 until a.length()).map { a.getJSONObject(it) }.map { Provider(it.getString("id"), it.getString("name"), it.getString("url"), it.getString("key"), it.getString("model")) }
    }.getOrDefault(emptyList())
    fun save(c: Context, list: List<Provider>) = p(c).edit().putString("providers", JSONArray(list.map {
        JSONObject().put("id", it.id).put("name", it.name).put("url", it.baseUrl).put("key", it.keyEnc).put("model", it.model)
    }).toString()).apply()
    var active: (Context) -> String? = { p(it).getString("active", null) }
    fun setActive(c: Context, id: String) = p(c).edit().putString("active", id).apply()
    fun think(c: Context) = p(c).getString("think", "auto") ?: "auto"
    fun setThink(c: Context, v: String) = p(c).edit().putString("think", v).apply()
    private fun file(c: Context, repo: Long) = File(c.filesDir, "ai/chat-$repo.json").also { it.parentFile?.mkdirs() }
    fun load(c: Context, repo: Long): List<JSONObject> = runCatching {
        val a = JSONArray(file(c, repo).readText()); (0 until a.length()).map { a.getJSONObject(it) }
    }.getOrDefault(emptyList())
    fun saveChat(c: Context, repo: Long, m: List<JSONObject>) = runCatching { file(c, repo).writeText(JSONArray(m).toString()) }
}

/** Only models that understand it get a thinking level; "auto" sends nothing (levels differ per model). */
private fun effort(baseUrl: String, model: String, level: String): String? {
    val m = model.trim().lowercase().removePrefix("models/")
    val ok = (baseUrl.contains("generativelanguage.googleapis.com") && (m.startsWith("gemini-3") || m.startsWith("gemini-4"))) ||
        (baseUrl.contains("api.openai.com") && (m.startsWith("o1") || m.startsWith("o3") || m.startsWith("o4") || m.startsWith("gpt-5")))
    return if (ok && level in setOf("low", "medium", "high")) level else null
}

private val blocked = Regex("(^|/)(\\.env(\\..*)?|id_rsa|id_ed25519|.*\\.(pem|p12|jks|keystore))$")
private fun safe(root: File, rel: String): File? {
    val f = File(root, rel.trim().trimStart('/')).canonicalFile
    val base = root.canonicalFile
    val path = f.path.removePrefix(base.path).trimStart('/')
    return if (f.path.startsWith(base.path) && ".git" !in path.split('/') && !blocked.containsMatchIn(path)) f else null
}

private fun fn(name: String, desc: String, props: JSONObject, req: List<String>) = JSONObject().put("type", "function").put(
    "function", JSONObject().put("name", name).put("description", desc)
        .put("parameters", JSONObject().put("type", "object").put("properties", props).put("required", JSONArray(req))),
)
private fun str(d: String) = JSONObject().put("type", "string").put("description", d)

private val tools = JSONArray(listOf(
    fn("list_files", "List files and folders in a folder of the repository (empty path = root).", JSONObject().put("path", str("Folder path")), emptyList()),
    fn("read_file", "Read a text file (first 60 KB).", JSONObject().put("path", str("File path")), listOf("path")),
    fn("search_files", "Find text in files; returns matching lines with file and line number.", JSONObject().put("query", str("Text to find")), listOf("query")),
))

private fun runTool(root: File, name: String, args: JSONObject): String = try {
    when (name) {
        "list_files" -> {
            val d = safe(root, args.optString("path", "")) ?: return "Not allowed"
            val names = (d.listFiles() ?: emptyArray()).filter { it.name != ".git" }.sortedBy { it.name }.take(300).joinToString("\n") { if (it.isDirectory) it.name + "/" else "${it.name} (${it.length()} B)" }
            names.ifEmpty { "(empty or not a folder)" }
        }
        "read_file" -> {
            val f = safe(root, args.getString("path")) ?: return "Not allowed: that file may hold secrets or is inside .git"
            if (!f.isFile) "No such file" else f.readText().let { if (it.length > 60_000) it.take(60_000) + "\n[cut at 60 KB]" else it }
        }
        "search_files" -> {
            val q = args.getString("query"); val out = StringBuilder()
            root.walkTopDown().onEnter { it.name != ".git" && it.name != "node_modules" && it.name != "build" }.filter { it.isFile && it.length() < 400_000 && safe(root, it.relativeTo(root).path) != null }.forEach { f ->
                if (out.length < 8000) runCatching { f.readLines().forEachIndexed { i, l -> if (q in l && out.length < 8000) out.append("${f.relativeTo(root).path}:${i + 1}: ${l.trim().take(160)}\n") } }
            }
            out.toString().ifEmpty { "No matches" }
        }
        else -> "Unknown tool $name"
    }
} catch (e: Exception) { "Error: ${e.message}" }

private fun stream(p: Provider, key: String, msgs: List<JSONObject>, eff: String?, onText: (String) -> Unit): JSONObject {
    val body = JSONObject().put("model", p.model).put("stream", true).put("messages", JSONArray(msgs)).put("tools", tools)
    if (eff != null) body.put("reasoning_effort", eff)
    val c = URL(p.baseUrl.trimEnd('/') + "/chat/completions").openConnection() as HttpURLConnection
    c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 20_000; c.readTimeout = 120_000
    c.setRequestProperty("Authorization", "Bearer $key"); c.setRequestProperty("Content-Type", "application/json")
    c.outputStream.use { it.write(body.toString().toByteArray()) }
    if (c.responseCode !in 200..299) throw IOException("Provider error ${c.responseCode}: " + (c.errorStream?.bufferedReader()?.readText() ?: "").take(500))
    val text = StringBuilder(); val calls = sortedMapOf<Int, JSONObject>()
    c.inputStream.bufferedReader().useLines { lines ->
        for (l in lines) {
            if (!l.startsWith("data:")) continue
            val d = l.removePrefix("data:").trim(); if (d == "[DONE]") break
            val delta = JSONObject(d).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: continue
            if (!delta.isNull("content") && delta.optString("content").isNotEmpty()) { text.append(delta.getString("content")); onText(text.toString()) }
            delta.optJSONArray("tool_calls")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val t = arr.getJSONObject(i)
                    val cur = calls.getOrPut(t.optInt("index", i)) { JSONObject().put("id", "").put("type", "function").put("function", JSONObject().put("name", "").put("arguments", "")) }
                    t.optString("id").takeIf { it.isNotEmpty() }?.let { cur.put("id", it) }
                    t.optJSONObject("extra_content")?.let { cur.put("extra_content", it) } // Gemini needs this echoed back
                    t.optJSONObject("function")?.let { f ->
                        val o = cur.getJSONObject("function")
                        o.put("name", o.getString("name") + f.optString("name")); o.put("arguments", o.getString("arguments") + f.optString("arguments"))
                    }
                }
            }
        }
    }
    return JSONObject().put("role", "assistant").put("content", text.toString()).also { if (calls.isNotEmpty()) it.put("tool_calls", JSONArray(calls.values.toList())) }
}

@Composable
fun AiAgentScreen(repoId: Long, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val scope = rememberCoroutineScope()
    val msgs = remember { mutableStateListOf<JSONObject>().also { it.addAll(Store.load(context, repoId)) } }
    var providers by remember { mutableStateOf(Store.providers(context)) }
    var activeId by remember { mutableStateOf(Store.active(context)) }
    var think by remember { mutableStateOf(Store.think(context)) }
    var input by remember { mutableStateOf("") }
    var live by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var setup by remember { mutableStateOf(false) }
    val provider = providers.firstOrNull { it.id == activeId } ?: providers.firstOrNull()
    val listState = rememberLazyListState()
    LaunchedEffect(msgs.size, live) { if (msgs.isNotEmpty()) listState.animateScrollToItem(msgs.size) }

    fun send() {
        val p = provider ?: run { setup = true; return }
        val text = input.trim(); if (text.isEmpty() || job != null) return
        input = ""; msgs += JSONObject().put("role", "user").put("content", text)
        job = scope.launch {
            try {
                val repo = withContext(Dispatchers.IO) { app.repoRepository.getById(repoId) } ?: error("Repository not found")
                val root = File(repo.fullSavePath)
                val rules = listOf("AGENTS.md", "CLAUDE.md").map { File(root, it) }.firstOrNull { it.isFile }?.readText()?.take(4000).orEmpty()
                val system = JSONObject().put("role", "system").put("content",
                    "You are an AI coding assistant inside RepoMaster, working on the Git repository \"${repo.name}\". " +
                        "For now you can only read: list_files, read_file, search_files. Read the files you need before answering, be concise, " +
                        "and never ask for or repeat secrets." + if (rules.isNotEmpty()) "\n\nProject instructions:\n$rules" else "")
                val key = TokenCrypto.decrypt(p.keyEnc)
                var dropThink = false
                for (round in 1..12) {
                    live = ""; status = if (round == 1) "Thinking…" else "Working…"
                    val reply = withContext(Dispatchers.IO) {
                        var out: JSONObject? = null
                        while (out == null) {
                            try {
                                out = stream(p, key, listOf(system) + msgs, if (dropThink) null else effort(p.baseUrl, p.model, think)) { t -> live = t }
                            } catch (e: IOException) {
                                val low = e.message.orEmpty().lowercase()
                                // Models disagree on accepted thinking levels: retry without one instead of failing.
                                if (!dropThink && ("thinking level" in low || "thinking_level" in low || "reasoning_effort" in low || "reasoning effort" in low)) dropThink = true else throw e
                            }
                        }
                        out
                    }
                    live = null; msgs += reply
                    val calls = reply.optJSONArray("tool_calls") ?: break
                    for (i in 0 until calls.length()) {
                        val c = calls.getJSONObject(i); val f = c.getJSONObject("function")
                        status = "Running ${f.getString("name")}…"
                        val result = withContext(Dispatchers.IO) { runTool(root, f.getString("name"), runCatching { JSONObject(f.getString("arguments")) }.getOrDefault(JSONObject())) }
                        msgs += JSONObject().put("role", "tool").put("tool_call_id", c.getString("id")).put("content", result.take(20_000))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                msgs += JSONObject().put("role", "error").put("content", e.message ?: "Something went wrong")
            } finally {
                live = null; status = null; job = null
                Store.saveChat(context, repoId, msgs.filter { it.getString("role") != "error" })
            }
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlassIconButton(onClick = onClose) { Icon(androidx.compose.material.icons.Icons.Filled.Close, "Close") }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text("AI agent", style = MaterialTheme.typography.titleLarge)
                        Text(provider?.let { "${it.name} · ${it.model}" } ?: "No provider yet", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                    LiquidTonalButton(onClick = { setup = true }) { Text("Provider") }
                }
                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Think", style = MaterialTheme.typography.labelMedium)
                    listOf("auto", "low", "medium", "high").forEach { l ->
                        FilterChip(selected = think == l, onClick = { think = l; Store.setThink(context, l) }, label = { Text(l) })
                    }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (msgs.isEmpty() && live == null) item { Text("Ask about this repository. It can list, read and search files now; editing, git and builds come next.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    items(msgs.toList()) { m ->
                        when (m.getString("role")) {
                            "user" -> AppCard(Modifier.fillMaxWidth()) { Text(m.getString("content"), Modifier.padding(12.dp)) }
                            "assistant" -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (m.optString("content").isNotBlank()) SelectionContainerText(m.getString("content"))
                                m.optJSONArray("tool_calls")?.let { a -> for (i in 0 until a.length()) { val f = a.getJSONObject(i).getJSONObject("function"); Text("🔧 ${f.getString("name")} ${f.getString("arguments").take(80)}", fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                            }
                            "error" -> Text(m.getString("content"), color = MaterialTheme.colorScheme.error)
                            else -> Unit
                        }
                    }
                    live?.let { t -> item { if (t.isEmpty()) ModernCircularProgress(Modifier.size(20.dp), strokeWidth = 2.dp) else SelectionContainerText(t) } }
                }
                status?.let { Text(it, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text("Files you ask about are sent to your AI provider. .env files and keys are never read.", Modifier.padding(horizontal = 16.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlassTextField(input, { input = it }, Modifier.weight(1f), placeholder = { Text("Ask about the code…") }, maxLines = 4)
                    Spacer(Modifier.width(8.dp))
                    if (job != null) LiquidTonalButton(onClick = { job?.cancel() }) { Text("Stop") } else LiquidButton(onClick = { send() }, enabled = input.isNotBlank()) { Text("Send") }
                }
            }
        }
    }
    if (setup) ProviderSheet(onClose = { setup = false }) { list, id -> Store.save(context, list); Store.setActive(context, id); providers = list; activeId = id; setup = false }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }
}

@Composable private fun SelectionContainerText(t: String) = androidx.compose.foundation.text.selection.SelectionContainer { Text(t) }

@Composable
private fun ProviderSheet(onClose: () -> Unit, onSave: (List<Provider>, String) -> Unit) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }; var url by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }; var model by remember { mutableStateOf("") }
    val presets = listOf(
        Triple("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
        Triple("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-2.5-flash"),
        Triple("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
    )
    GlassSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Add an AI provider", style = MaterialTheme.typography.titleLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { (n, u, m) -> FilterChip(selected = name == n, onClick = { name = n; url = u; model = m }, label = { Text(n) }) }
            }
            GlassTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") })
            GlassTextField(url, { url = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Base URL (OpenAI-compatible)") })
            GlassTextField(model, { model = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Model") })
            GlassTextField(key, { key = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("API key (stored encrypted)") }, visualTransformation = PasswordVisualTransformation())
            LiquidButton(
                enabled = name.isNotBlank() && url.isNotBlank() && key.isNotBlank() && model.isNotBlank(), modifier = Modifier.fillMaxWidth().height(52.dp),
                onClick = {
                    val p = Provider(java.util.UUID.randomUUID().toString(), name.trim(), url.trim(), TokenCrypto.encrypt(key.trim()), model.trim())
                    onSave(Store.providers(context) + p, p.id)
                },
            ) { Text("Save provider") }
        }
    }
}
