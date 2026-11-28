package be.lasarriette.atchou.ui.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import be.lasarriette.atchou.R
import be.lasarriette.atchou.data.Overlay
import be.lasarriette.atchou.data.OverlayItem
import be.lasarriette.atchou.data.Sticker
import be.lasarriette.atchou.data.Stroke
import be.lasarriette.atchou.data.Text as OverlayText

enum class Tool { CROP, BRUSH, ERASER, TEXT, STICKER }

/** Drawing state shared by the first-take editor and the re-edit screen. Sizes are relative to [unit] (the visible box width). */
class DrawingState(initial: List<OverlayItem> = emptyList(), startTool: Tool = Tool.BRUSH) {
  var tool by mutableStateOf(startTool)
  var color by mutableStateOf("red")
  var strength by mutableFloatStateOf(0.4f)
  var shape by mutableStateOf("heart")
  var items by mutableStateOf(initial)
  var live by mutableStateOf<List<List<Float>>?>(null)
  var textAt by mutableStateOf<Pair<Float, Float>?>(null)
  val undoStack = mutableStateListOf<List<OverlayItem>>()

  fun commit(next: List<OverlayItem>) {
    undoStack.add(items)
    items = next
  }

  fun undo() {
    if (undoStack.isNotEmpty()) items = undoStack.removeAt(undoStack.lastIndex)
  }

  fun replace(next: List<OverlayItem>) {
    items = next
    undoStack.clear()
  }

  fun strokeWidth(unit: Float) = strength * 0.06f * unit

  /** The stroke being drawn, for display. */
  fun liveStroke(unit: Float) = live?.let { listOf(Stroke(color, strokeWidth(unit), it)) }.orEmpty()
}

/** Touch handling for every tool but CROP. [toImage] converts a touch to drawing space; [unit] is the visible box width there. */
suspend fun PointerInputScope.drawingGestures(state: DrawingState, unit: Float, toImage: (Offset) -> Pair<Float, Float>) {
  fun erase(o: Offset) {
    val (x, y) = toImage(o)
    val kept = state.items.filterNot { it.hit(x, y, unit * 0.02f) }
    if (kept.size != state.items.size) state.commit(kept)
  }
  when (state.tool) {
    Tool.CROP -> Unit
    Tool.BRUSH -> detectDragGestures(
      onDragStart = { o -> toImage(o).let { state.live = listOf(listOf(it.first, it.second)) } },
      onDragEnd = {
        state.live?.let { state.commit(state.items + Stroke(state.color, state.strokeWidth(unit), it)) }
        state.live = null
      },
      onDragCancel = { state.live = null },
    ) { change, _ ->
      val (x, y) = toImage(change.position)
      state.live = state.live?.plus<List<Float>>(listOf(x, y))
    }
    Tool.ERASER -> detectDragGestures(onDragStart = { erase(it) }) { change, _ -> erase(change.position) }
    Tool.TEXT -> detectTapGestures { state.textAt = toImage(it) }
    Tool.STICKER -> detectTapGestures { o ->
      val (x, y) = toImage(o)
      state.commit(state.items + Sticker(state.color, state.shape, x, y, state.strength * 0.4f * unit))
    }
  }
}

/** Colors, size, shapes and tool chips. Fixed height so the picture does not jump when switching tools. */
@Composable
fun ToolOptions(state: DrawingState, withCrop: Boolean, cropHint: @Composable () -> Unit = {}) {
  Column(modifier = Modifier.fillMaxWidth().height(136.dp), verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
    if (state.tool == Tool.CROP) {
      Box(modifier = Modifier.align(Alignment.CenterHorizontally)) { cropHint() }
    } else {
      if (state.tool != Tool.ERASER) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.align(Alignment.CenterHorizontally)) {
          Overlay.colors.forEach { (name, _) ->
            val selected = state.color == name
            Box(
              modifier = Modifier.size(32.dp).clip(CircleShape).background(paletteColor(name))
                .border(if (selected) 3.dp else 1.dp, if (selected) Color(0xFFFFC107) else Color.Gray, CircleShape)
                .clickable { state.color = name },
            )
          }
        }
        Slider(value = state.strength, onValueChange = { state.strength = it }, valueRange = 0.15f..1f)
      }
      if (state.tool == Tool.STICKER) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.CenterHorizontally)) {
          Overlay.shapes.forEach { (name, glyph) ->
            FilterChip(selected = state.shape == name, onClick = { state.shape = name }, label = { Text(glyph) })
          }
        }
      }
    }
  }
  Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    listOfNotNull(
      (Tool.CROP to R.string.tool_crop).takeIf { withCrop }, Tool.BRUSH to R.string.tool_brush, Tool.ERASER to R.string.tool_eraser,
      Tool.TEXT to R.string.tool_text, Tool.STICKER to R.string.tool_shapes,
    ).forEach { (t, label) -> FilterChip(selected = state.tool == t, onClick = { state.tool = t }, label = { Text(stringResource(label)) }) }
  }
}

@Composable
fun TextDialog(state: DrawingState, unit: Float) {
  val at = state.textAt ?: return
  var text by remember { mutableStateOf("") }
  AlertDialog(
    onDismissRequest = { state.textAt = null },
    title = { Text(stringResource(R.string.tool_text_title)) },
    text = { OutlinedTextField(value = text, onValueChange = { text = it.take(60) }, singleLine = true) },
    confirmButton = {
      TextButton(enabled = text.isNotBlank(), onClick = {
        state.commit(state.items + OverlayText(state.color, text.trim(), at.first, at.second, state.strength * 0.2f * unit))
        state.textAt = null
      }) { Text(stringResource(R.string.tool_text_add)) }
    },
    dismissButton = { TextButton(onClick = { state.textAt = null }) { Text(stringResource(android.R.string.cancel)) } },
  )
}
