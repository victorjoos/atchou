package be.lasarriette.atchou.ui.overlay

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import be.lasarriette.atchou.R
import be.lasarriette.atchou.data.Overlay
import be.lasarriette.atchou.data.Text as OverlayText
import kotlin.math.min
import kotlin.math.roundToInt

/** Inline text field and floating action bar, laid over the picture shown with the same "fit" layout as the canvas. */
@Composable
fun SelectionOverlay(state: DrawingState, imageWidth: Int, imageHeight: Int) {
  val density = LocalDensity.current
  BoxWithConstraints(Modifier.fillMaxSize()) {
    val w = constraints.maxWidth.toFloat()
    val h = constraints.maxHeight.toFloat()
    val fit = min(w / imageWidth, h / imageHeight)
    val left = (w - imageWidth * fit) / 2
    val top = (h - imageHeight * fit) / 2

    state.editing?.let { e ->
      val focus = remember { FocusRequester() }
      LaunchedEffect(Unit) { focus.requestFocus() }
      val sizePx = e.size * fit
      BasicTextField(
        value = e.text,
        onValueChange = { state.editing = e.copy(text = it.take(60)) },
        singleLine = true,
        textStyle = TextStyle(color = paletteColor(e.color), fontSize = with(density) { sizePx.toSp() }),
        cursorBrush = SolidColor(Color.White),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { state.commitEdit() }),
        modifier = Modifier
          .offset { IntOffset((left + e.x * fit).roundToInt(), (top + e.y * fit - sizePx * 0.75f).roundToInt()) }
          .background(Color.Black.copy(alpha = 0.35f))
          .widthIn(min = 48.dp)
          .focusRequester(focus),
      )
    }

    val item = state.selectedItem
    val b = item?.takeIf { state.editing == null }?.bounds(::measureTextWidth)
    if (item != null && b != null) {
      val barHeightPx = with(density) { 56.dp.toPx() }
      val above = top + b.top * fit - barHeightPx
      val y = if (above >= 0f) above else top + b.bottom * fit + with(density) { 12.dp.toPx() }
      Row(
        modifier = Modifier
          .offset { IntOffset((left + b.left * fit).roundToInt().coerceAtLeast(0), y.roundToInt()) }
          .clip(RoundedCornerShape(24.dp))
          .background(Color.Black.copy(alpha = 0.8f))
          .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (item is OverlayText) {
          TextButton(onClick = { state.selected?.let(state::startEdit) }) { Text(stringResource(R.string.tool_edit), color = Color.White) }
        }
        TextButton(onClick = state::deleteSelected) { Text(stringResource(R.string.tool_delete), color = Color.White) }
        Overlay.colors.forEach { (name, _) ->
          val current = item.color == name
          androidx.compose.foundation.layout.Box(
            Modifier.padding(horizontal = 4.dp).size(24.dp).clip(CircleShape).background(paletteColor(name))
              .border(if (current) 3.dp else 1.dp, if (current) Color(0xFFFFC107) else Color.Gray, CircleShape)
              .clickable { state.recolorSelected(name) },
          )
        }
      }
    }
  }
}
