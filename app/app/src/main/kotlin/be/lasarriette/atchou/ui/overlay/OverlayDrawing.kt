package be.lasarriette.atchou.ui.overlay

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import be.lasarriette.atchou.data.Overlay
import be.lasarriette.atchou.data.OverlayItem
import be.lasarriette.atchou.data.Sticker
import be.lasarriette.atchou.data.Stroke
import be.lasarriette.atchou.data.Text
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

fun paletteColor(name: String): Color = Color(Overlay.colors.firstOrNull { it.first == name }?.second ?: 0xFF000000)

/** Same outlines as the server, so what is drawn here matches the picture on the frame. */
fun stickerOutline(shape: String, cx: Float, cy: Float, r: Float): List<Offset> = when (shape) {
  "square" -> listOf(Offset(cx - r, cy - r), Offset(cx + r, cy - r), Offset(cx + r, cy + r), Offset(cx - r, cy + r))
  "triangle" -> listOf(Offset(cx, cy - r), Offset(cx + r, cy + r * 0.8f), Offset(cx - r, cy + r * 0.8f))
  "star" -> (0 until 10).map { i ->
    val k = if (i % 2 == 0) r else r * 0.4f
    Offset(cx + k * sin(i * PI.toFloat() / 5), cy - k * cos(i * PI.toFloat() / 5))
  }
  else -> (0 until 60).map { i ->
    val t = i * PI.toFloat() / 30
    Offset(
      cx + r * 16 * sin(t) * sin(t) * sin(t) / 17,
      cy - r * (13 * cos(t) - 5 * cos(2 * t) - 2 * cos(3 * t) - cos(4 * t)) / 17 + r * 0.1f,
    )
  }
}

/** Draws [items] (in picture space) with [toScreen] and [scale] converting picture units to pixels. */
fun DrawScope.drawOverlay(items: List<OverlayItem>, toScreen: (Float, Float) -> Offset, scale: Float) {
  for (item in items) {
    val color = paletteColor(item.color)
    when (item) {
      is Stroke -> {
        val pts = item.points.map { toScreen(it[0], it[1]) }
        val width = item.width * scale
        if (pts.size == 1) {
          drawCircle(color, width / 2, pts[0])
        } else {
          val path = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            pts.drop(1).forEach { lineTo(it.x, it.y) }
          }
          drawPath(path, color, style = DrawStroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
      }
      is Text -> drawIntoCanvas {
        val paint = android.graphics.Paint().apply {
          this.color = color.toArgb()
          textSize = item.size * scale
          isAntiAlias = true
        }
        val p = toScreen(item.x, item.y)
        it.nativeCanvas.drawText(item.text, p.x, p.y + paint.textSize * 0.35f, paint)
      }
      is Sticker -> {
        val c = toScreen(item.x, item.y)
        val r = item.size / 2 * scale
        if (item.shape == "circle") {
          drawCircle(color, r, c)
        } else {
          val pts = stickerOutline(item.shape, c.x, c.y, r)
          drawPath(Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) }; close() }, color)
        }
      }
    }
  }
}

fun measureTextWidth(text: Text): Float =
  android.graphics.Paint().apply { textSize = text.size }.measureText(text.text)

/** Everything the editor shows: items (minus the text being typed), live stroke and the dashed selection with its resize handle. */
fun DrawScope.drawEditor(state: DrawingState, unit: Float, toScreen: (Float, Float) -> Offset, scale: Float) {
  val editing = state.editing?.index
  drawOverlay(state.items.filterIndexed { i, _ -> i != editing } + state.liveStroke(unit), toScreen, scale)
  val b = state.selectedItem?.takeIf { state.editing == null }?.bounds(::measureTextWidth)?.atLeast(unit * 0.03f) ?: return
  val tl = toScreen(b.left, b.top)
  val br = toScreen(b.right, b.bottom)
  val dash = DrawStroke(width = 3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f)))
  drawRect(Color.White, tl, Size(br.x - tl.x, br.y - tl.y), style = dash)
  drawCircle(Color.White, 16f, br)
  drawCircle(Color(0xFFFFC107), 11f, br)
}
