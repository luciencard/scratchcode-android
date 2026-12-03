package app.maxygame.scratchcode

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.maxygame.scratchcode.io.Sb3
import app.maxygame.scratchcode.ui.EditorScreen
import app.maxygame.scratchcode.ui.EditorState
import app.maxygame.scratchcode.ui.Encre
import app.maxygame.scratchcode.ui.Fond
import app.maxygame.scratchcode.ui.Pill
import app.maxygame.scratchcode.ui.PlayScreen
import app.maxygame.scratchcode.ui.Violet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    private val incoming = mutableStateOf<Uri?>(null)
    private val editor = mutableStateOf<EditorState?>(null)
    private lateinit var store: ProjectStore

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ProjectStore(this)
        if (savedInstanceState == null) incoming.value = intent?.data
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Violet, secondary = Violet, background = Fond, surface = Color.White)) {
                App(store, incoming, editor)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.data?.let { incoming.value = it }
    }

    override fun onStop() {
        super.onStop()
        // Enregistrement automatique quand on quitte l'app.
        editor.value?.let { e -> runCatching { if (!e.saved) e.save() } }
    }
}

private fun displayName(ctx: android.content.Context, uri: Uri): String {
    var name = "Projet"
    runCatching {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) name = c.getString(i) ?: name
        }
    }
    return name.removeSuffix(".sb3")
}

@Composable
private fun App(store: ProjectStore, incoming: MutableState<Uri?>, editor: MutableState<EditorState?>) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var playing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var alert by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }

    fun open(name: String) {
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { store.load(name) } }
            busy = false
            r.onSuccess { editor.value = EditorState(it, store) }
                .onFailure { alert = "Impossible d'ouvrir « $name » : ${it.message}" }
        }
    }

    fun importUri(uri: Uri) {
        busy = true
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IllegalStateException("Fichier illisible")
                    store.importBytes(bytes, displayName(ctx, uri))
                }
            }
            busy = false
            r.onSuccess { refresh++; open(it) }.onFailure { alert = "Ce fichier n'a pas pu être ouvert : ${it.message}" }
        }
    }

    LaunchedEffect(incoming.value) {
        incoming.value?.let { incoming.value = null; editor.value?.let { e -> if (!e.saved) e.save(); e.release() }; editor.value = null; importUri(it) }
    }

    val exportTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x.scratch.sb3")) { uri ->
        val e = editor.value ?: return@rememberLauncherForActivityResult
        if (uri != null) runCatching {
            e.save()
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(store.file(e.project.name).readBytes()) }
        }.onFailure { alert = "Enregistrement impossible : ${it.message}" }
    }

    fun share(name: String) {
        runCatching {
            val dir = File(ctx.cacheDir, "partage").apply { mkdirs() }
            val f = File(dir, store.safe(name) + ".sb3")
            store.file(name).copyTo(f, overwrite = true)
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fichiers", f)
            val send = Intent(Intent.ACTION_SEND).setType("application/x.scratch.sb3")
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            ctx.startActivity(Intent.createChooser(send, "Partager « $name »"))
        }.onFailure { alert = "Partage impossible : ${it.message}" }
    }

    val e = editor.value
    Box(Modifier.fillMaxSize().background(Fond)) {
        if (e == null) {
            ProjectsScreen(store, refresh, onOpen = ::open, onImport = ::importUri, onShare = ::share, onChanged = { refresh++ })
        } else if (playing) {
            BackHandler { playing = false }
            PlayScreen(e, onClose = { playing = false })
        } else {
            var menu by remember { mutableStateOf(false) }
            fun close() { runCatching { if (!e.saved) e.save() }; e.release(); editor.value = null; refresh++ }
            BackHandler { close() }
            EditorScreen(e, onBack = { close() }, onPlay = { playing = true }, onShare = { menu = true })
            Box(Modifier.align(Alignment.TopEnd).padding(top = 48.dp, end = 8.dp)) {
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Partager le .sb3") }, onClick = { menu = false; runCatching { e.save() }; share(e.project.name) })
                    DropdownMenuItem(text = { Text("Enregistrer dans Fichiers…") }, onClick = { menu = false; exportTo.launch(e.project.name + ".sb3") })
                }
            }
        }
        if (busy) Box(Modifier.fillMaxSize().background(Color(0x55000000)), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color.White) }
        alert?.let {
            AlertDialog(onDismissRequest = { alert = null }, confirmButton = { TextButton(onClick = { alert = null }) { Text("OK") } },
                title = { Text("Oups") }, text = { Text(it) })
        }
    }
}

@Composable
private fun ProjectsScreen(
    store: ProjectStore, refresh: Int,
    onOpen: (String) -> Unit, onImport: (Uri) -> Unit, onShare: (String) -> Unit, onChanged: () -> Unit,
) {
    val list = remember(refresh) { store.list() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(onImport) }
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    val fmt = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().background(Violet).padding(20.dp)) {
            Text("ScratchCode", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Black)
            Text("Les blocs Scratch, écrits en texte.", color = Color.White.copy(alpha = .8f), fontSize = 14.sp)
            Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill("+  Nouveau projet", Color.White, filled = false) { creating = true }
                Pill("Ouvrir un .sb3", Color.White, filled = false) { pick.launch(arrayOf("*/*")) }
            }
        }
        if (list.isEmpty()) {
            Text(
                "Aucun projet pour l'instant. Crée-en un, ou ouvre un fichier .sb3 fait avec Scratch ou ScratchCode.",
                color = Color(0xFF6B6F85), modifier = Modifier.padding(24.dp),
            )
        }
        LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.name }) { p ->
                Box {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White)
                            .clickable { onOpen(p.name) }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, fontWeight = FontWeight.Bold, color = Encre, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${fmt.format(Date(p.modified))} · ${p.size / 1024} Ko", fontSize = 12.sp, color = Color(0xFF8A8FA3))
                        }
                        Text("⋯", fontSize = 22.sp, color = Violet, modifier = Modifier.clickable { menuFor = p.name }.padding(horizontal = 10.dp))
                    }
                    DropdownMenu(expanded = menuFor == p.name, onDismissRequest = { menuFor = null }) {
                        DropdownMenuItem(text = { Text("Renommer") }, onClick = { renaming = p.name; menuFor = null })
                        DropdownMenuItem(text = { Text("Partager") }, onClick = { onShare(p.name); menuFor = null })
                        DropdownMenuItem(text = { Text("Supprimer") }, onClick = { deleting = p.name; menuFor = null })
                    }
                }
            }
        }
    }

    if (creating) {
        var name by remember { mutableStateOf(store.freeName("Mon projet")) }
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text("Nouveau projet") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Nom") }) },
            confirmButton = {
                TextButton(onClick = {
                    val n = store.freeName(name)
                    store.save(Sb3.newProject(n))
                    creating = false
                    onChanged()
                    onOpen(n)
                }) { Text("Créer") }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text("Annuler") } },
        )
    }
    renaming?.let { old ->
        var name by remember(old) { mutableStateOf(old) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Renommer") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    if (name.isNotBlank() && name != old) runCatching {
                        val p = store.load(old)
                        val n = store.freeName(name)
                        p.name = n
                        store.save(p)
                        store.delete(old)
                    }
                    renaming = null; onChanged()
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Annuler") } },
        )
    }
    deleting?.let { n ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Supprimer « $n » ?") },
            text = { Text("Le projet sera effacé de ce téléphone. Cette action est définitive.") },
            confirmButton = { TextButton(onClick = { store.delete(n); deleting = null; onChanged() }) { Text("Supprimer", color = Color(0xFFB3261E)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Annuler") } },
        )
    }
}
