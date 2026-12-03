package app.maxygame.scratchcode.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.maxygame.scratchcode.engine.Actor
import app.maxygame.scratchcode.play.StageRenderer

/** La scène qui tourne : 30 images par seconde, toucher = souris, glisser les lutins « draggable ». */
@Composable
fun StageView(state: EditorState, modifier: Modifier = Modifier) {
    var frame by remember { mutableStateOf(0) }
    LaunchedEffect(state.runtime) {
        var last = 0L
        var acc = 0.0
        while (true) {
            androidx.compose.runtime.withFrameNanos { now ->
                if (last != 0L) acc += (now - last) / 1e9
                last = now
            }
            if (acc >= 1.0 / 30) {
                acc = (acc - 1.0 / 30).coerceAtMost(1.0 / 30)
                state.runtime?.tick()
                frame++
            }
        }
    }
    Box(modifier.aspectRatio(4f / 3f).clip(RoundedCornerShape(10.dp)).background(Color.White)) {
        Canvas(
            Modifier.matchParentSize()
                .pointerInput(state.runtime) {
                    awaitEachGesture {
                        val rt = state.runtime ?: return@awaitEachGesture
                        val down = awaitFirstDown()
                        val k = size.width / 480f
                        fun sx(px: Float) = (px / k - 240).toDouble()
                        fun sy(py: Float) = (180 - py / k).toDouble()
                        rt.mouseX = sx(down.position.x); rt.mouseY = sy(down.position.y); rt.mouseDown = true
                        val grabbed: Actor? = rt.spriteAt(rt.mouseX, rt.mouseY)?.takeIf { it.draggable }
                        val ox = grabbed?.let { it.x - rt.mouseX } ?: 0.0
                        val oy = grabbed?.let { it.y - rt.mouseY } ?: 0.0
                        var moved = false
                        rt.tap(rt.mouseX, rt.mouseY)
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull() ?: break
                            rt.mouseX = sx(ch.position.x).coerceIn(-240.0, 240.0)
                            rt.mouseY = sy(ch.position.y).coerceIn(-180.0, 180.0)
                            if (ch.positionChange().getDistance() > 0) moved = true
                            if (grabbed != null && moved) { grabbed.x = rt.mouseX + ox; grabbed.y = rt.mouseY + oy; rt.redraw = true }
                            if (!ch.pressed) break
                        }
                        rt.mouseDown = false
                    }
                }
        ) {
            frame // relire l'état : redessine à chaque image
            val rt = state.runtime ?: return@Canvas
            drawIntoCanvas { StageRenderer.draw(it.nativeCanvas, rt, state.host, size.width / 480f) }
        }
        val q = state.runtime?.question
        if (q != null) Question(q, frame) { state.runtime?.submitAnswer(it) }
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.Question(q: String, @Suppress("UNUSED_PARAMETER") frame: Int, onAnswer: (String) -> Unit) {
    var text by remember(q) { mutableStateOf("") }
    Column(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp)
            .background(Color(0xF2FFFFFF), RoundedCornerShape(10.dp)).padding(8.dp)
    ) {
        if (q.isNotEmpty()) Text(q, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color(0xFF575E75))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                text, { text = it }, Modifier.weight(1f), singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onAnswer(text) }),
            )
            Button(onClick = { onAnswer(text) }, shape = CircleShape, modifier = Modifier.size(52.dp)) { Text("✓") }
        }
    }
}
