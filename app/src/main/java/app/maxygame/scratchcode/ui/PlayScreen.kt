package app.maxygame.scratchcode.ui

import android.view.KeyEvent as AKey
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp

/** Nom Scratch d'une touche du clavier physique (« space », « up arrow », « a »…). */
fun scratchKey(code: Int, unicode: Int): String? = when (code) {
    AKey.KEYCODE_SPACE -> "space"
    AKey.KEYCODE_DPAD_UP -> "up arrow"
    AKey.KEYCODE_DPAD_DOWN -> "down arrow"
    AKey.KEYCODE_DPAD_LEFT -> "left arrow"
    AKey.KEYCODE_DPAD_RIGHT -> "right arrow"
    AKey.KEYCODE_ENTER -> "enter"
    else -> if (unicode > 32) unicode.toChar().lowercaseChar().toString() else null
}

/** Une touche de la manette à l'écran : appuyée tant que le doigt reste dessus. */
@Composable
private fun PadKey(label: String, key: String, state: EditorState, w: Int = 64) {
    Box(
        Modifier.size(w.dp, 56.dp).clip(RoundedCornerShape(14.dp)).background(Color(0x33FFFFFF))
            .pointerInput(key) {
                awaitEachGesture {
                    awaitFirstDown()
                    state.runtime?.keyDown(key)
                    do {
                        val ev = awaitPointerEvent()
                    } while (ev.changes.any { it.pressed })
                    state.runtime?.keyUp(key)
                }
            },
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun PlayScreen(state: EditorState, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(
        Modifier.fillMaxSize().background(Color(0xFF16131F))
            .focusRequester(focus).focusable()
            .onKeyEvent { e ->
                val k = scratchKey(e.nativeKeyEvent.keyCode, e.nativeKeyEvent.unicodeChar) ?: return@onKeyEvent false
                when (e.type) {
                    KeyEventType.KeyDown -> state.runtime?.keyDown(k)
                    KeyEventType.KeyUp -> state.runtime?.keyUp(k)
                }
                true
            },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Pill("▶", Vert) { state.greenFlag() }
            Pill("■", Color(0xFFE5484D)) { state.stop() }
            Text(state.project.name, color = Color.White, modifier = Modifier.weight(1f), maxLines = 1, fontWeight = FontWeight.Bold)
            Pill("Fermer", Color.White, filled = false, onClick = onClose)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val w = min(maxWidth, maxHeight * 4f / 3f)
            StageView(state, Modifier.width(w))
        }
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PadKey("▲", "up arrow", state)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PadKey("◀", "left arrow", state)
                    PadKey("▼", "down arrow", state)
                    PadKey("▶", "right arrow", state)
                }
            }
            Box(Modifier.weight(1f))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.End) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PadKey("x", "x", state, 56)
                    PadKey("z", "z", state, 56)
                }
                PadKey("espace", "space", state, 118)
            }
        }
    }
}
