package be.lasarriette.atchou.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.hypot

/** Drawings on a picture. Same JSON as the server's overlay: palette color names, coordinates in the item's space. */
@Serializable
sealed interface OverlayItem {
  val color: String

  /** Maps to another coordinate space: p' = (p - origin) * scale, with sizes scaled too. */
  fun mapped(originX: Float, originY: Float, scale: Float): OverlayItem

  /** Turns the picture 90° clockwise; [height] is the picture height before the turn. */
  fun rotatedClockwise(height: Float): OverlayItem

  fun hit(x: Float, y: Float, radius: Float): Boolean
}

@Serializable
@SerialName("stroke")
data class Stroke(override val color: String, val width: Float, val points: List<List<Float>>) : OverlayItem {
  override fun mapped(originX: Float, originY: Float, scale: Float) =
    copy(width = width * scale, points = points.map { listOf((it[0] - originX) * scale, (it[1] - originY) * scale) })

  override fun rotatedClockwise(height: Float) = copy(points = points.map { listOf(height - it[1], it[0]) })

  override fun hit(x: Float, y: Float, radius: Float): Boolean {
    val r = radius + width / 2
    if (points.size == 1) return hypot(points[0][0] - x, points[0][1] - y) <= r
    return points.zipWithNext().any { (a, b) -> distanceToSegment(x, y, a[0], a[1], b[0], b[1]) <= r }
  }
}

@Serializable
@SerialName("text")
data class Text(override val color: String, val text: String, val x: Float, val y: Float, val size: Float) : OverlayItem {
  override fun mapped(originX: Float, originY: Float, scale: Float) =
    copy(x = (x - originX) * scale, y = (y - originY) * scale, size = size * scale)

  override fun rotatedClockwise(height: Float) = copy(x = height - y, y = x)

  // Rough bounding box: the text is anchored left and vertically centered.
  override fun hit(x: Float, y: Float, radius: Float) =
    x in (this.x - radius)..(this.x + size * 0.55f * text.length + radius) && kotlin.math.abs(y - this.y) <= size / 2 + radius
}

@Serializable
@SerialName("sticker")
data class Sticker(override val color: String, val shape: String, val x: Float, val y: Float, val size: Float) : OverlayItem {
  override fun mapped(originX: Float, originY: Float, scale: Float) =
    copy(x = (x - originX) * scale, y = (y - originY) * scale, size = size * scale)

  override fun rotatedClockwise(height: Float) = copy(x = height - y, y = x)

  override fun hit(x: Float, y: Float, radius: Float) = hypot(this.x - x, this.y - y) <= size / 2 + radius
}

private fun distanceToSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
  val dx = bx - ax
  val dy = by - ay
  val len2 = dx * dx + dy * dy
  val t = if (len2 == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
  return hypot(px - (ax + t * dx), py - (ay + t * dy))
}

object Overlay {
  /** Palette color names in the server's order, with their displayed RGB. */
  val colors = listOf(
    "black" to 0xFF000000,
    "white" to 0xFFFFFFFF,
    "yellow" to 0xFFFFFF00,
    "red" to 0xFFFF0000,
    "blue" to 0xFF0000FF,
    "green" to 0xFF00FF00,
  )
  val shapes = listOf("heart" to "♥", "star" to "★", "circle" to "●", "square" to "■", "triangle" to "▲")

  private val json = Json { ignoreUnknownKeys = true; classDiscriminator = "type" }

  fun encode(items: List<OverlayItem>): String = json.encodeToString(items)

  fun decode(raw: String): List<OverlayItem> = runCatching { json.decodeFromString<List<OverlayItem>>(raw) }.getOrDefault(emptyList())
}
