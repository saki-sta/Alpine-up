package md.alpinebox

import android.graphics.Paint
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.alpinebox.core.Keys

@Composable
fun VmScreen(onHelp: () -> Unit, onErrors: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(true) }
    val activity = LocalContext.current as MainActivity
    var keys by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    val send = { Session.type(text + "\n"); text = "" }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        GuestDisplay()
        if (Session.booting) Column(Modifier.fillMaxSize().padding(8.dp), Arrangement.Bottom) {
            Session.log.takeLast(30).forEach { androidx.compose.foundation.text.BasicText(it,
                style = Plain.copy(fontSize = 12.sp, fontFamily = FontFamily.Monospace)) }
        }
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 8.dp)) {
            Txt(Session.status, Modifier.align(Alignment.TopStart).padding(end = 56.dp), size = 12)
            if (Session.booting) LinearProgressIndicator(Modifier.align(Alignment.TopCenter).padding(top = 40.dp).fillMaxWidth())
            Btn("☰", Modifier.align(Alignment.TopEnd).width(48.dp)) { menu = !menu }
            if (menu) Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Buttons {
                    Field(text, "Type here", Modifier.weight(1f), onDone = send) { text = it }
                    Btn("Enter", onClick = send)
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    Btn("Fullscreen", on = full) { full = !full; activity.immersive(full) }
                    Btn("Keys", on = keys) { keys = !keys }
                    Btn("Support", onClick = onHelp)
                    Btn("Errors", onClick = onErrors)
                    Btn("Save state") { Session.saveAndExit() }
                    Btn("Restart") { Session.restart() }
                    Btn("Power off") { Session.powerOff() }
                }
                if (keys) Pad()
            }
        }
    }
}

/** The guest screen. Tap = left click, long press = right click, drag = move with button held. */
@Composable
private fun GuestDisplay() {
    val paint = remember { Paint() } // no filtering: sharp pixels
    Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
        awaitEachGesture {
            val first = awaitFirstDown()
            val bitmap = Session.bitmap ?: return@awaitEachGesture
            fun map(x: Float, y: Float): Pair<Int, Int> {
                val scale = minOf(size.width / bitmap.width.toFloat(), size.height / bitmap.height.toFloat())
                return ((x - (size.width - bitmap.width * scale) / 2) / scale).toInt() to
                    ((y - (size.height - bitmap.height * scale) / 2) / scale).toInt()
            }
            var (x, y) = map(first.position.x, first.position.y)
            Session.pointer(x, y, 0)
            var dragging = false
            val start = first.uptimeMillis
            var end = start
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
                end = change.uptimeMillis
                if (!change.pressed) break
                if (!dragging && (change.position - first.position).getDistance() > viewConfiguration.touchSlop) {
                    dragging = true; Session.pointer(x, y, 1)
                }
                if (dragging) { val m = map(change.position.x, change.position.y); x = m.first; y = m.second; Session.pointer(x, y, 1) }
                change.consume()
            }
            if (!dragging) Session.pointer(x, y, if (end - start > viewConfiguration.longPressTimeoutMillis) 4 else 1)
            Session.pointer(x, y, 0)
        }
    }) {
        Session.frame // redraw on every new frame
        val b = Session.bitmap ?: return@Canvas
        val scale = minOf(size.width / b.width, size.height / b.height)
        val left = (size.width - b.width * scale) / 2
        val top = (size.height - b.height * scale) / 2
        drawIntoCanvas {
            it.nativeCanvas.drawBitmap(b, null, android.graphics.RectF(left, top, left + b.width * scale, top + b.height * scale), paint)
        }
    }
}

@Composable
private fun Pad() {
    @Composable fun padKey(label: String, hex: String, w: Int) =
        Hold(label, Modifier.size(w.dp, 44.dp)) { Session.key(Keys.fromHex(hex), it) }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.Bottom) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row { Spacer(Modifier.width(52.dp)); padKey("▲", "E048", 48) }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { padKey("◄", "E04B", 48); padKey("▼", "E050", 48); padKey("►", "E04D", 48) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(listOf("Ctrl" to "1D", "Alt" to "38", "Del" to "E053"), listOf("Space" to "39", "Tab" to "0F", "Esc" to "01"),
                listOf("Enter" to "1C", "⌫" to "0E", "Win" to "E05B"), listOf("Y" to "15", "N" to "31", "F10" to "44")).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { row.forEach { padKey(it.first, it.second, 60) } }
            }
        }
    }
}
