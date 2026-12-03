package be.lasarriette.atchou.ui.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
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
/** Text being typed inline; [index] is null for a new text. Position and size are in picture space. */
data class TextEdit(val index: Int?, val x: Float, val y: Float, val text: String, val color: String, val size: Float)

class DrawingState(initial: List<OverlayItem> = emptyList(), startTool: Tool = Tool.BRUSH) {
  var tool by mutableStateOf(startTool)
  var color by mutableStateOf("red")
  var strength by mutableFloatStateOf(0.4f)
  var shape by mutableStateOf("heart")
  var items by mutableStateOf(initial)
  var live by mutableStateOf<List<List<Float>>?>(null)
  var selected by mutableStateOf<Int?>(null)
  var editing by mutableStateOf<TextEdit?>(null)
  val undoStack = mutableStateListOf<List<OverlayItem>>()

  fun commit(next: List<OverlayItem>) {
    undoStack.add(items)
    items = next
  }

  fun undo() {
    editing = null
    selected = null
    if (undoStack.isNotEmpty()) items = undoStack.removeAt(undoStack.lastIndex)
  }

  fun replace(next: List<OverlayItem>) {
    items = next
    selected = null
    editing = null
    undoStack.clear()
  }

  /** The selected text or sticker, if it belongs to the current tool. */
  val selectedItem: OverlayItem? get() = selected?.let { items.getOrNull(it) }?.takeIf { it.isEditableFor(tool) }

  fun selectTool(next: Tool) {
    commitEdit()
    selected = null
    tool = next
  }

  fun startNewText(x: Float, y: Float, unit: Float) {
    selected = null
    editing = TextEdit(null, x, y, "", color, strength * 0.2f * unit)
  }

  fun startEdit(index: Int) {
    val t = items.getOrNull(index) as? OverlayText ?: return
    selected = index
    editing = TextEdit(index, t.x, t.y, t.text, t.color, t.size)
  }

  /** Applies the inline edit: adds a new text, changes an existing one, or drops an empty new one. */
  fun commitEdit() {
    val e = editing ?: return
    editing = null
    val text = e.text.trim()
    if (text.isEmpty()) return
    if (e.index == null) {
      commit(items + OverlayText(e.color, text, e.x, e.y, e.size))
      selected = items.lastIndex
    } else {
      val old = items.getOrNull(e.index) as? OverlayText ?: return
      if (old.text != text) commit(items.mapIndexed { i, it -> if (i == e.index) old.copy(text = text) else it })
    }
  }

  fun deleteSelected() {
    val i = selected ?: return
    commit(items.filterIndexed { n, _ -> n != i })
    selected = null
  }

  fun recolorSelected(name: String) {
    val i = selected ?: return
    if (items.getOrNull(i)?.color == name) return
    commit(items.mapIndexed { n, it -> if (n == i) it.withColor(name) else it })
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
    Tool.TEXT, Tool.STICKER -> itemGestures(state, unit, toImage)
  }
}

/** Select, move, resize (handle or pinch), double-tap to edit, tap on empty space to add. One undo entry per gesture. */
private suspend fun PointerInputScope.itemGestures(state: DrawingState, unit: Float, toImage: (Offset) -> Pair<Float, Float>) {
  var lastTapTime = 0L
  var lastTapIndex: Int? = null
  awaitEachGesture {
    val down = awaitFirstDown()
    if (state.editing != null) {
      waitForUpOrCancellation()
      state.commitEdit()
      return@awaitEachGesture
    }
    val unitsPerPx = toImage(Offset(1f, 0f)).first - toImage(Offset.Zero).first
    val minTouch = MIN_TOUCH_DP.dp.toPx() * unitsPerPx
    val handleRadius = HANDLE_TOUCH_DP.dp.toPx() * unitsPerPx
    val (px, py) = toImage(down.position)
    val selectedBounds = state.selectedItem?.bounds(::measureTextWidth)
    val onHandle = selectedBounds != null && isNear(px, py, selectedBounds.right, selectedBounds.bottom, handleRadius)
    val hit = if (onHandle) state.selected else hitTest(state.items, state.tool, px, py, minTouch, ::measureTextWidth)
    val wasSelected = state.selected
    val before = state.items
    hit?.let { state.selected = it }

    fun update(f: (OverlayItem) -> OverlayItem) {
      val i = hit ?: return
      state.items = state.items.mapIndexed { n, it -> if (n == i) f(it) else it }
    }
    val minSize = unit * 0.03f
    val maxSize = unit
    var moved = false
    var pinching = false
    do {
      val event = awaitPointerEvent()
      val pressed = event.changes.filter { it.pressed }
      if (hit != null && pressed.size >= 2) {
        pinching = true
        val (a, b) = pressed
        val prev = (a.previousPosition - b.previousPosition).getDistance()
        if (prev > 0f) update { it.scaled((a.position - b.position).getDistance() / prev, minSize, maxSize) }
        event.changes.forEach { it.consume() }
      } else if (!pinching) {
        val c = event.changes.first()
        if (!moved && (c.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
        if (moved && hit != null && c.pressed) {
          val (cx, cy) = toImage(c.position)
          val (lx, ly) = toImage(c.previousPosition)
          if (onHandle) {
            state.selectedItem?.let { item -> update { it.scaled(handleScale(item, lx, ly, cx, cy), minSize, maxSize) } }
          } else {
            update { it.moved(cx - lx, cy - ly) }
          }
          c.consume()
        }
      }
    } while (event.changes.any { it.pressed })

    if (state.items != before) {
      state.undoStack.add(before)
    } else if (!moved && !pinching) {
      if (hit == null) {
        if (state.tool == Tool.TEXT) {
          state.startNewText(px, py, unit)
        } else {
          state.commit(state.items + Sticker(state.color, state.shape, px, py, state.strength * 0.4f * unit))
          state.selected = state.items.lastIndex
        }
      } else if (state.tool == Tool.TEXT && !onHandle && wasSelected == hit && lastTapIndex == hit &&
        down.uptimeMillis - lastTapTime < viewConfiguration.doubleTapTimeoutMillis
      ) {
        state.startEdit(hit)
        lastTapIndex = null
      } else {
        lastTapIndex = hit
        lastTapTime = down.uptimeMillis
      }
    }
  }
}

private const val MIN_TOUCH_DP = 48
private const val HANDLE_TOUCH_DP = 28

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
    ).forEach { (t, label) -> FilterChip(selected = state.tool == t, onClick = { state.selectTool(t) }, label = { Text(stringResource(label)) }) }
  }
}
