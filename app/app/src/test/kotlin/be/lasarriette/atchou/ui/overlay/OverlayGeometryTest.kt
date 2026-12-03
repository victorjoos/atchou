package be.lasarriette.atchou.ui.overlay

import be.lasarriette.atchou.data.Sticker
import be.lasarriette.atchou.data.Text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OverlayGeometryTest {
  private val width = { t: Text -> t.text.length * 10f }
  private val text = Text("red", "hello", 100f, 100f, 20f)
  private val sticker = Sticker("red", "star", 300f, 300f, 40f)

  @Test fun textBoundsUseMeasuredWidth() {
    assertEquals(Bounds(100f, 90f, 150f, 110f), text.bounds(width))
  }

  @Test fun hitTestEnforcesMinimumTouchTarget() {
    // 20 high text: a touch 20 below the baseline center misses without the minimum, hits with 48.
    assertNull(hitTest(listOf(text), Tool.TEXT, 120f, 120f, 0f, width))
    assertEquals(0, hitTest(listOf(text), Tool.TEXT, 120f, 120f, 48f, width))
  }

  @Test fun hitTestIsTopmostAndFilteredByTool() {
    val items = listOf(text, sticker, text.copy(text = "top"))
    assertEquals(2, hitTest(items, Tool.TEXT, 105f, 100f, 0f, width))
    assertNull(hitTest(items, Tool.STICKER, 105f, 100f, 0f, width))
    assertEquals(1, hitTest(items, Tool.STICKER, 310f, 290f, 0f, width))
  }

  @Test fun moveShiftsPosition() {
    assertEquals(text.copy(x = 110f, y = 95f), text.moved(10f, -5f))
    assertEquals(sticker.copy(x = 290f), sticker.moved(-10f, 0f))
  }

  @Test fun scaleIsClamped() {
    assertEquals(40f, (text.scaled(2f, 5f, 100f) as Text).size, 0f)
    assertEquals(100f, (text.scaled(50f, 5f, 100f) as Text).size, 0f)
    assertEquals(5f, (sticker.scaled(0.01f, 5f, 100f) as Sticker).size, 0f)
  }

  @Test fun handleScaleIsDistanceRatioAroundAnchor() {
    assertEquals(2f, handleScale(text, 150f, 100f, 200f, 100f), 1e-4f)
    assertEquals(1f, handleScale(text, 100f, 100f, 200f, 100f), 0f)
  }
}
