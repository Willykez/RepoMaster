@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.graft.app.ui.screens.importzip

import dev.graft.app.ui.components.LiquidButton
import dev.graft.app.ui.components.GlassTextField
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.graft.app.App
import dev.graft.app.ui.components.GlassSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipFile

/** A ZIP that reached the app: shared to it, opened with it, or picked in Settings. */
object IncomingFile {
    var uri by mutableStateOf<Uri?>(null)
        private set

    fun handle(intent: Intent?) {
        if (intent == null) return
        val isZip = intent.type?.contains("zip") == true
        val found = when (intent.action) {
            Intent.ACTION_SEND -> if (isZip) stream(intent) else null
            Intent.ACTION_VIEW -> if (isZip) intent.data else null
            else -> null
        }
        if (found != null) uri = found
    }

    fun set(value: Uri?) { uri = value }
    fun clear() { uri = null }

    @Suppress("DEPRECATION")
    private fun stream(i: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else i.getParcelableExtra(Intent.EXTRA_STREAM)
}

internal enum class Change { NEW, CHANGED, SAME }
internal data class ZipItem(val entry: String, val target: String, val size: Long, val change: Change)
internal class ZipPlan(val items: List<ZipItem>, val root: String?)

private const val MAX_ZIP_BYTES = 300L * 1024 * 1024
private val secretName = Regex("(^|/)(\\.env(\\..*)?|id_rsa|id_ed25519|.*\\.(pem|p12|jks|keystore))$")
private val secretText = Regex(
    "ghp_[A-Za-z0-9]{36}|github_pat_[A-Za-z0-9_]{20,}|AKIA[0-9A-Z]{16}|-----BEGIN (RSA |EC |OPENSSH |DSA )?PRIVATE KEY-----|xox[baprs]-[A-Za-z0-9-]{10,}|sk-[A-Za-z0-9]{32,}",
)
private val binary = setOf("png", "jpg", "jpeg", "gif", "webp", "zip", "jar", "so", "apk", "ttf", "otf", "woff", "woff2", "ico", "pdf", "mp3", "mp4", "aar")

private fun ignored(n: String) =
    n.startsWith("__MACOSX/") || "/__MACOSX/" in n || n.endsWith(".DS_Store") || n.startsWith(".git/") || "/.git/" in n

private fun crc(f: File): Long {
    val c = CRC32()
    f.inputStream().use { s -> val b = ByteArray(8192); while (true) { val n = s.read(b); if (n < 0) break; c.update(b, 0, n) } }
    return c.value
}

/** Copies the shared file into the app's cache so it can be read in any order. */
private fun copyToCache(context: Context, uri: Uri): File {
    val out = File(context.cacheDir, "import.zip")
    var total = 0L
    context.contentResolver.openInputStream(uri)?.use { input ->
        out.outputStream().use { o ->
            val b = ByteArray(16384)
            while (true) {
                val n = input.read(b); if (n < 0) break
                total += n; if (total > MAX_ZIP_BYTES) error("This ZIP is larger than 300 MB")
                o.write(b, 0, n)
            }
        }
    } ?: error("Couldn't open the file")
    return out
}

/** Entries that look like they hold passwords or keys, found once per ZIP. */
private fun findRisky(zip: File): Set<String> = ZipFile(zip).use { z ->
    z.entries().asSequence().filter { !it.isDirectory && !ignored(it.name) }.filter { e ->
        secretName.containsMatchIn(e.name) ||
            (e.size in 1..512_000 && e.name.substringAfterLast('.', "") !in binary &&
                runCatching { secretText.containsMatchIn(z.getInputStream(e).bufferedReader().readText()) }.getOrDefault(false))
    }.map { it.name }.toSet()
}

internal fun analyze(zip: File, repoDir: File, strip: Boolean, sub: String): ZipPlan = ZipFile(zip).use { z ->
    val usable = z.entries().asSequence().filter { !it.isDirectory }.take(20_000)
        .filter { !ignored(it.name) && !it.name.startsWith("/") && ".." !in it.name.split('/') }.toList()
    val root = usable.map { it.name.substringBefore('/', "") }.toSet().singleOrNull()
        ?.takeIf { it.isNotEmpty() && usable.all { e -> e.name.contains('/') } }
    val prefix = sub.trim().trim('/')
    val items = usable.map { e ->
        val rel = if (strip && root != null) e.name.removePrefix("$root/") else e.name
        val target = listOf(prefix, rel).filter { it.isNotEmpty() }.joinToString("/")
        val existing = File(repoDir, target)
        val change = when {
            !existing.exists() -> Change.NEW
            existing.length() == e.size && crc(existing) == e.crc -> Change.SAME
            else -> Change.CHANGED
        }
        ZipItem(e.name, target, e.size, change)
    }
    ZipPlan(items.sortedBy { it.target }, root)
}

/** Writes the chosen files into the repository folder. Returns (written, failed). */
private fun extract(zip: File, repoDir: File, items: List<ZipItem>): Pair<Int, Int> {
    var ok = 0
    var failed = 0
    val base = repoDir.canonicalFile
    ZipFile(zip).use { z ->
        for (i in items) {
            try {
                val entry = z.getEntry(i.entry) ?: continue
                if (".git" in i.target.split('/')) { failed++; continue }
                val out = File(base, i.target).canonicalFile
                require(out.path.startsWith(base.path + File.separator)) { "unsafe path" }
                out.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) error("can't create folder") }
                z.getInputStream(entry).use { input -> out.outputStream().use { input.copyTo(it) } }
                ok++
            } catch (e: Exception) {
                failed++
            }
        }
    }
    return ok to failed
}

@Composable
fun ImportZipHost() {
    val uri = IncomingFile.uri ?: return
    ImportZipSheet(uri) { IncomingFile.clear() }
}

@Composable
private fun ImportZipSheet(uri: Uri, onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    val repos by app.repoRepository.allRepos.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var repoId by rememberSaveable { mutableStateOf(-1L) }
    var sub by rememberSaveable { mutableStateOf("") }
    var strip by rememberSaveable { mutableStateOf(true) }
    var zip by remember { mutableStateOf<File?>(null) }
    var risky by remember { mutableStateOf<Set<String>>(emptySet()) }
    var plan by remember { mutableStateOf<ZipPlan?>(null) }
    var chosen by remember { mutableStateOf<Set<String>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val repo = repos.firstOrNull { it.id == repoId } ?: repos.firstOrNull()

    LaunchedEffect(uri) {
        runCatching { withContext(Dispatchers.IO) { copyToCache(context, uri).let { it to findRisky(it) } } }
            .onSuccess { zip = it.first; risky = it.second }
            .onFailure { problem = it.message ?: "Couldn't read this ZIP" }
    }
    LaunchedEffect(zip, repo?.id, strip, sub) {
        val z = zip ?: return@LaunchedEffect
        val r = repo ?: return@LaunchedEffect
        runCatching { withContext(Dispatchers.IO) { analyze(z, File(r.fullSavePath), strip, sub) } }
            .onSuccess { p ->
                plan = p
                // Files that look like secrets start unticked.
                if (chosen == null) chosen = p.items.filter { it.entry !in risky }.map { it.entry }.toSet()
            }
            .onFailure { problem = "This doesn't look like a valid ZIP." }
    }

    GlassSheet(onDismissRequest = onClose) {
        val p = plan
        val picked = chosen ?: emptySet()
        val toWrite = p?.items?.filter { it.entry in picked && it.change != Change.SAME }.orEmpty()
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Extract ZIP into a repository", style = MaterialTheme.typography.titleLarge)
            when {
                problem != null -> Text(problem!!, color = MaterialTheme.colorScheme.error)
                repos.isEmpty() -> Text("Add a repository first, then import the ZIP.")
                p == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(repos, key = { it.id }) { r ->
                            FilterChip(selected = r.id == repo?.id, onClick = { repoId = r.id }, label = { Text(r.name) })
                        }
                    }
                    GlassTextField(
                        sub, { sub = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Folder inside the repository (optional)") },
                    )
                    if (p.root != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Remove the top folder \"${p.root}/\"", Modifier.weight(1f))
                        Switch(checked = strip, onCheckedChange = { strip = it })
                    }
                    val new = p.items.count { it.change == Change.NEW }
                    val changed = p.items.count { it.change == Change.CHANGED }
                    val same = p.items.count { it.change == Change.SAME }
                    Text(
                        "$new new  ·  $changed overwrite  ·  $same identical" + if (risky.isNotEmpty()) "  ·  ${risky.size} need attention" else "",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { chosen = p.items.filter { it.entry !in risky }.map { it.entry }.toSet() }) { Text("Select all safe") }
                        TextButton(onClick = { chosen = emptySet() }) { Text("Select none") }
                    }
                    LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        items(p.items.take(400), key = { it.entry }) { item ->
                            val danger = item.entry in risky
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    chosen = if (item.entry in picked) picked - item.entry else picked + item.entry
                                },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(item.entry in picked, { chosen = if (it) picked + item.entry else picked - item.entry })
                                Column(Modifier.weight(1f)) {
                                    Text(item.target, fontFamily = FontFamily.Monospace, fontSize = 12.sp, maxLines = 2)
                                    Text(
                                        when (item.change) {
                                            Change.NEW -> "New file"
                                            Change.CHANGED -> "Overwrites the existing file"
                                            Change.SAME -> "Identical, will be skipped"
                                        } + (if (danger) "  ·  may contain a secret" else "") + "  ·  ${item.size} B",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = when {
                                            danger -> MaterialTheme.colorScheme.error
                                            item.change == Change.CHANGED -> MaterialTheme.colorScheme.tertiary
                                            item.change == Change.NEW -> MaterialTheme.colorScheme.primary
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                            }
                        }
                    }
                    if (p.items.size > 400) Text("Showing 400 of ${p.items.size}. All ticked files are extracted.", style = MaterialTheme.typography.labelSmall)
                    LiquidButton(
                        enabled = !busy && repo != null && toWrite.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            val z = zip ?: return@LiquidButton
                            val r = repo ?: return@LiquidButton
                            busy = true
                            scope.launch {
                                val (written, failed) = withContext(Dispatchers.IO) { extract(z, File(r.fullSavePath), toWrite) }
                                busy = false
                                Toast.makeText(
                                    context,
                                    "Extracted $written file(s) into ${r.name}" + (if (failed > 0) ", $failed failed" else ". Review them in Changes."),
                                    Toast.LENGTH_LONG,
                                ).show()
                                if (failed == 0) onClose()
                            }
                        },
                    ) { Text(if (busy) "Extracting…" else "Extract ${toWrite.size} file(s) into ${repo?.name ?: "…"}") }
                }
            }
        }
    }
}
