package be.lasarriette.atchou.ui.overlay

import be.lasarriette.atchou.data.OverlayItem
import be.lasarriette.atchou.data.Sticker
import be.lasarriette.atchou.data.Text
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** Axis-aligned box in picture space. */
data class Bounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
  val width get() = right - left
  val height get() = bottom - top

  fun contains(x: Float, y: Float) = x in left..right && y in top..bottom

  /** Grows the box so that it is at least [minSize] wide and high, around its center. */
  fun atLeast(minSize: Float): Bounds {
    val dx = max(0f, (minSize - width) / 2)
    val dy = max(0f, (minSize - height) / 2)
    return Bounds(left - dx, top - dy, right + dx, bottom + dy)
  }
}

/** Selectable kind of item for a tool: text for TEXT, stickers for STICKER. */
fun OverlayItem.isEditableFor(tool: Tool) = (this is Text && tool == Tool.TEXT) || (this is Sticker && tool == Tool.STICKER)

/** Visible bounds of a text or sticker. [textWidth] measures a text at its own size. Null for other items. */
fun OverlayItem.bounds(textWidth: (Text) -> Float): Bounds? = when (this) {
  is Text -> Bounds(x, y - size / 2, x + textWidth(this), y + size / 2)
  is Sticker -> Bounds(x - size / 2, y - size / 2, x + size / 2, y + size / 2)
  else -> null
}

/** Topmost editable item under (x, y), counting each as at least [minTouch] large. */
fun hitTest(items: List<OverlayItem>, tool: Tool, x: Float, y: Float, minTouch: Float, textWidth: (Text) -> Float): Int? =
  items.indices.reversed().firstOrNull { i ->
    items[i].takeIf { it.isEditableFor(tool) }?.bounds(textWidth)?.atLeast(minTouch)?.contains(x, y) == true
  }

fun OverlayItem.moved(dx: Float, dy: Float): OverlayItem = when (this) {
  is Text -> copy(x = x + dx, y = y + dy)
  is Sticker -> copy(x = x + dx, y = y + dy)
  else -> this
}

/** Scales the item around its anchor, keeping its size within [minSize]..[maxSize]. */
fun OverlayItem.scaled(factor: Float, minSize: Float, maxSize: Float): OverlayItem = when (this) {
  is Text -> copy(size = (size * factor).coerceIn(minSize, maxSize))
  is Sticker -> copy(size = (size * factor).coerceIn(minSize, maxSize))
  else -> this
}

fun OverlayItem.anchor(): Pair<Float, Float>? = when (this) {
  is Text -> x to y
  is Sticker -> x to y
  else -> null
}

/** Scale factor implied by dragging the resize handle from [fromX],[fromY] to [toX],[toY] around the item's anchor. */
fun handleScale(item: OverlayItem, fromX: Float, fromY: Float, toX: Float, toY: Float): Float {
  val (ax, ay) = item.anchor() ?: return 1f
  val before = hypot(fromX - ax, fromY - ay)
  if (before < 1e-3f) return 1f
  return hypot(toX - ax, toY - ay) / before
}

fun isNear(x: Float, y: Float, px: Float, py: Float, radius: Float) = abs(x - px) <= radius && abs(y - py) <= radius

fun OverlayItem.withColor(name: String): OverlayItem = when (this) {
  is Text -> copy(color = name)
  is Sticker -> copy(color = name)
  else -> this
}
