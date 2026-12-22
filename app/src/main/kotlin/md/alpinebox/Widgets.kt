package md.alpinebox

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The same look as the web page: glass panels, white buttons with a thin border.
val Sky = Color(0xFF1766B0)
val Ink = Color(0xFF06143A)
private val shadow = Shadow(Color(0x88000000), Offset(0f, 2f), 6f)
val Plain = TextStyle(color = Color.White, fontSize = 16.sp, shadow = shadow)
private val Round = RoundedCornerShape(10.dp)

@Composable
fun Txt(text: String, modifier: Modifier = Modifier, size: Int = 16, bold: Boolean = false, center: Boolean = false, color: Color = Color.White) =
    Text(text, modifier, style = Plain.copy(fontSize = size.sp, color = color,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        textAlign = if (center) TextAlign.Center else TextAlign.Start))

@Composable
fun Win(modifier: Modifier = Modifier, fill: Color = Color(0x660A2A5C), content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.padding(vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(fill)
        .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)

@Composable
fun Title(text: String) = Text(text, Modifier.fillMaxWidth(),
    style = Plain.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, letterSpacing = 1.sp))

@Composable
fun Buttons(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content)

@Composable
fun Btn(text: String, modifier: Modifier = Modifier, on: Boolean = false, onClick: () -> Unit) =
    Box(modifier.heightIn(min = 44.dp).clip(Round).background(if (on) Color(0x80FFFFFF) else Color(0x2EFFFFFF))
        .border(1.dp, Color(0x66FFFFFF), Round).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 8.dp),
        Alignment.Center) {
        Text(text, style = TextStyle(color = if (on) Ink else Color.White, fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center))
    }

/** A key that stays pressed as long as the finger is down. */
@Composable
fun Hold(text: String, modifier: Modifier, onPress: (Boolean) -> Unit) {
    var down by remember { mutableStateOf(false) }
    Box(modifier.clip(Round).background(if (down) Color(0x80FFFFFF) else Color(0x33FFFFFF))
        .border(1.dp, Color(0x66FFFFFF), Round)
        .pointerInput(text) {
            awaitEachGesture {
                awaitFirstDown(); down = true; onPress(true)
                try { waitForUpOrCancellation() } finally { down = false; onPress(false) }
            }
        }, Alignment.Center) { Txt(text, bold = true, color = if (down) Ink else Color.White) }
}

@Composable
fun Field(value: String, hint: String, modifier: Modifier = Modifier, lines: Int = 1, onDone: () -> Unit = {}, onChange: (String) -> Unit) =
    BasicTextField(value, onChange, modifier.heightIn(min = 44.dp).clip(Round).background(Color(0x2EFFFFFF))
        .border(1.dp, Color(0x66FFFFFF), Round).padding(10.dp),
        textStyle = Plain, singleLine = lines == 1, minLines = lines, cursorBrush = SolidColor(Color.White),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = if (lines == 1) ImeAction.Done else ImeAction.Default),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Txt(hint, color = Color(0xBBFFFFFF)); inner()
        } })

@Composable
fun <T> Select(label: String, options: List<Pair<T, String>>, value: T, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Buttons {
        Txt(label)
        Box(Modifier.weight(1f)) {
            Btn((options.firstOrNull { it.first == value }?.second ?: "$value") + "  ▾", Modifier.fillMaxWidth()) { open = true }
            DropdownMenu(open, { open = false }) {
                options.forEach { (v, t) -> DropdownMenuItem({ Text(t) }, { onPick(v); open = false }) }
            }
        }
    }
}

@Composable
fun Check(label: String, value: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.clickable { onChange(!value) }.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(value, onChange); Txt(label)
    }
