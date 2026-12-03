@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.maxygame.scratchcode.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.maxygame.scratchcode.engine.SpriteModel
import kotlinx.coroutines.delay

val Violet = Color(0xFF7C5CFF)
val Fond = Color(0xFFF1EEFB)
val Encre = Color(0xFF2B2D42)
val Vert = Color(0xFF2FB344)

@Composable
fun Pill(text: String, color: Color = Violet, filled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(50))
            .background(if (filled) color else Color.White)
            .border(1.5.dp, color, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) { Text(text, color = if (filled) Color.White else color, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1) }
}

private fun readUri(ctx: android.content.Context, uri: Uri): Pair<ByteArray, String>? = try {
    val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
    var name = "image"
    ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (i >= 0 && c.moveToFirst()) name = c.getString(i) ?: name
    }
    if (bytes == null) null else bytes to name.substringBeforeLast('.').take(40)
} catch (_: Throwable) { null }

@Composable
fun EditorScreen(state: EditorState, onBack: () -> Unit, onPlay: () -> Unit, onShare: () -> Unit) {
    var tab by remember { mutableStateOf(0) }
    val ime = WindowInsets.isImeVisible
    var stageHidden by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(Fond)) {
        // --- barre du haut
        Row(
            Modifier.fillMaxWidth().background(Violet).padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("‹", color = Color.White, fontSize = 30.sp, modifier = Modifier.clickable(onClick = onBack).padding(horizontal = 8.dp))
            Column(Modifier.weight(1f)) {
                Text(state.project.name, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (state.saved) "Enregistré" else "Modifié", color = Color.White.copy(alpha = .75f), fontSize = 11.sp)
            }
            Pill("Enregistrer", Color.White, filled = false) { state.save() }
            Pill("⋯", Color.White, filled = false, onClick = onShare)
        }
        // --- scène
        if (!ime && !stageHidden) {
            Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                StageView(state, Modifier.widthIn(max = 520.dp).fillMaxWidth())
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Pill("▶  Drapeau", Vert) { state.greenFlag() }
            Pill("■  Stop", Color(0xFFE5484D)) { state.stop() }
            Pill("Plein écran", Violet, filled = false, onClick = onPlay)
            Spacer(Modifier.weight(1f))
            if (!ime) Text(if (stageHidden) "Afficher la scène" else "Masquer", color = Violet, fontSize = 12.sp,
                modifier = Modifier.clickable { stageHidden = !stageHidden }.padding(6.dp))
        }
        state.message?.let {
            Text(it, color = Color(0xFFB3261E), fontSize = 12.sp, modifier = Modifier.fillMaxWidth()
                .clickable { state.message = null }.padding(horizontal = 12.dp, vertical = 4.dp))
        }
        SpriteBar(state)
        TabRow(selectedTabIndex = tab, containerColor = Fond, contentColor = Violet) {
            listOf("Code", if (state.sprite.isStage) "Arrière-plans" else "Costumes", "Sons").forEachIndexed { i, t ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t, fontWeight = FontWeight.Bold) })
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                0 -> CodeTab(state)
                1 -> CostumesTab(state)
                else -> SoundsTab(state)
            }
        }
    }
}

@Composable
private fun SpriteBar(state: EditorState) {
    val ctx = LocalContext.current
    var menuFor by remember { mutableStateOf<SpriteModel?>(null) }
    var renaming by remember { mutableStateOf<SpriteModel?>(null) }
    var adding by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { readUri(ctx, it) }?.let { (b, n) -> state.addSpriteFromImage(b, n) }
    }
    state.version
    LazyRow(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
    ) {
        itemsIndexed(state.project.all) { i, s ->
            val sel = i == state.selected
            Box {
                Column(
                    Modifier.width(72.dp).clip(RoundedCornerShape(10.dp))
                        .background(if (sel) Violet.copy(alpha = .15f) else Color.White)
                        .border(2.dp, if (sel) Violet else Color(0x22000000), RoundedCornerShape(10.dp))
                        .combinedClickable(onClick = { state.select(i) }, onLongClick = { if (!s.isStage) menuFor = s })
                        .padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val c = s.costumes.getOrNull(s.costume)
                    val bmp = c?.let { state.thumbnail(it) }
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize())
                    }
                    Text(if (s.isStage) "Scène" else s.name, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Encre)
                }
                DropdownMenu(expanded = menuFor === s, onDismissRequest = { menuFor = null }) {
                    DropdownMenuItem(text = { Text("Renommer") }, onClick = { renaming = s; menuFor = null })
                    DropdownMenuItem(text = { Text("Dupliquer") }, onClick = { state.duplicateSprite(s); menuFor = null })
                    DropdownMenuItem(text = { Text("Supprimer") }, onClick = { state.deleteSprite(s); menuFor = null })
                }
            }
        }
        item {
            Box {
                Box(
                    Modifier.size(72.dp, 62.dp).clip(RoundedCornerShape(10.dp)).background(Violet).clickable { adding = true },
                    contentAlignment = Alignment.Center,
                ) { Text("+", color = Color.White, fontSize = 28.sp) }
                DropdownMenu(expanded = adding, onDismissRequest = { adding = false }) {
                    DropdownMenuItem(text = { Text("Nouveau robot") }, onClick = { adding = false; state.addRobot() })
                    DropdownMenuItem(text = { Text("Depuis une image…") }, onClick = { adding = false; pick.launch("image/*") })
                }
            }
        }
    }
    renaming?.let { s ->
        var name by remember(s) { mutableStateOf(s.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Renommer le lutin") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { state.renameSprite(s, name); renaming = null }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Annuler") } },
        )
    }
}

@Composable
private fun CodeTab(state: EditorState) {
    var cat by remember { mutableStateOf<Category?>(null) }
    LaunchedEffect(state.code.text) { delay(350); state.reparse() }
    state.version
    Column(Modifier.fillMaxSize()) {
        if (state.sprite.unsupported && !state.sprite.codeEdited) {
            Text(
                "Ce lutin utilise des blocs que l'app ne sait pas encore écrire en texte (extensions). " +
                    "Ils restent dans le projet tant que tu ne modifies pas ce code.",
                fontSize = 12.sp, color = Color(0xFF8A5A00),
                modifier = Modifier.fillMaxWidth().background(Color(0xFFFFF3D6)).padding(8.dp),
            )
        }
        // --- palette : catégories puis blocs à insérer
        LazyRow(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
        ) {
            items(Category.entries.filter { it != Category.DATA || true }) { c ->
                Pill(c.label, c.color, filled = cat == c) { cat = if (cat == c) null else c }
            }
        }
        cat?.let { c ->
            val snippets = remember(c, state.selected, state.version) { Snippets.forCategory(state.table, c, state.project, state.sprite) }
            LazyRow(
                Modifier.fillMaxWidth().padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
            ) {
                items(snippets) { (text, def) ->
                    Box(
                        Modifier.clip(RoundedCornerShape(8.dp)).background(c.color)
                            .clickable {
                                if (def == null || !def.isExpression) state.insertLine(text, def?.isC == true)
                                else state.typeText(text)
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    ) { Text(text, color = Color.White, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1) }
                }
            }
        }
        // --- touches utiles pour écrire du code sur téléphone
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Pill("⇥", Encre, false) { state.indent(false) }
            Pill("⇤", Encre, false) { state.indent(true) }
            Pill("( )", Encre, false) { state.typeText("()", 1) }
            Pill("[ ]", Encre, false) { state.typeText("[]", 1) }
            Pill("< >", Encre, false) { state.typeText("<>", 1) }
            Pill(" v", Encre, false) { state.typeText(" v") }
            Pill("end", Encre, false) { state.typeText("end") }
            Pill("//", Encre, false) { state.typeText("// ") }
        }
        // --- éditeur
        val errLines = state.errors.map { it.line }.toSet()
        val procs = remember(state.code.text) {
            state.code.text.lines().filter { it.trim().startsWith("define") }
                .map { app.maxygame.scratchcode.lang.Lexer.tokenize(it.trim().removePrefix("define!").removePrefix("define").trim()).key }.toSet()
        }
        val colors = remember(errLines, procs) { CodeColors(state.table, errLines, procs) }
        val lineCount = state.code.text.count { it == '\n' } + 1
        val vScroll = rememberScrollState()
        Row(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(10.dp)).background(Color.White).verticalScroll(vScroll),
        ) {
            val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, lineHeight = 20.sp, color = Encre)
            Text(
                (1..lineCount).joinToString("\n"),
                style = style.copy(color = Color(0xFFB0B3C2), fontSize = 12.sp, lineHeight = 20.sp),
                modifier = Modifier.background(Color(0xFFF7F6FC)).padding(horizontal = 6.dp, vertical = 8.dp),
            )
            Box(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                BasicTextField(
                    value = state.code,
                    onValueChange = { state.edit(it) },
                    textStyle = style,
                    visualTransformation = colors,
                    cursorBrush = SolidColor(Violet),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None),
                    modifier = Modifier.widthIn(min = 600.dp).padding(8.dp),
                    decorationBox = { inner ->
                        if (state.code.text.isEmpty()) Text("when flag clicked\n    …", style = style.copy(color = Color(0xFFB0B3C2)))
                        inner()
                    },
                )
            }
        }
        if (state.errors.isNotEmpty()) {
            LazyColumn(Modifier.fillMaxWidth().height((22 * state.errors.size.coerceAtMost(4) + 8).dp).background(Color(0xFFFDECEC))) {
                items(state.errors) { e ->
                    Text("Ligne ${e.line} : ${e.message}", fontSize = 12.sp, color = Color(0xFFB3261E),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp))
                }
            }
        }
    }
}

@Composable
private fun CostumesTab(state: EditorState) {
    val ctx = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { readUri(ctx, it) }?.let { (b, n) -> state.addCostume(b, n) }
    }
    state.version
    val s = state.sprite
    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Pill(if (s.isStage) "Ajouter un arrière-plan (image)" else "Ajouter un costume (image)") { pick.launch("image/*") }
        Spacer(Modifier.height(8.dp))
        LazyVerticalGrid(GridCells.Adaptive(104.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(s.costumes) { i, c ->
                val sel = i == s.costume
                Column(
                    Modifier.clip(RoundedCornerShape(10.dp)).background(Color.White)
                        .border(2.dp, if (sel) Violet else Color(0x22000000), RoundedCornerShape(10.dp))
                        .clickable { state.chooseCostume(i) }.padding(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val bmp = state.thumbnail(c)
                    Box(Modifier.size(80.dp), contentAlignment = Alignment.Center) {
                        if (bmp != null) Image(bmp.asImageBitmap(), c.name, Modifier.fillMaxSize())
                    }
                    Text("${i + 1}. ${c.name}", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Supprimer", fontSize = 11.sp, color = Color(0xFFB3261E), modifier = Modifier.clickable { state.deleteCostume(i) }.padding(2.dp))
                }
            }
        }
    }
}

@Composable
private fun SoundsTab(state: EditorState) {
    val ctx = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { readUri(ctx, it) }?.let { (b, n) -> state.addSound(b, n) }
    }
    state.version
    val s = state.sprite
    Column(Modifier.fillMaxSize().padding(8.dp)) {
        Pill("Ajouter un son (WAV ou MP3)") { pick.launch("audio/*") }
        Spacer(Modifier.height(8.dp))
        if (s.sounds.isEmpty()) Text("Aucun son pour l'instant.", color = Color(0xFF8A8FA3), fontSize = 13.sp)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(s.sounds) { i, so ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color.White).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(Category.SOUND.color).clickable { state.playSound(so) }, contentAlignment = Alignment.Center) {
                        Text("▶", color = Color.White)
                    }
                    Text(so.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(so.format.uppercase(), fontSize = 11.sp, color = Color(0xFF8A8FA3))
                    Text("Supprimer", fontSize = 12.sp, color = Color(0xFFB3261E), modifier = Modifier.clickable { state.deleteSound(i) })
                }
            }
        }
    }
}
