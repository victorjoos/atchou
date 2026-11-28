package be.lasarriette.atchou.ui.crop

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.runtime.mutableStateListOf
import be.lasarriette.atchou.data.Overlay
import be.lasarriette.atchou.data.OverlayItem
import be.lasarriette.atchou.data.Sticker
import be.lasarriette.atchou.data.Text as OverlayText
import be.lasarriette.atchou.data.Stroke as OverlayStroke
import be.lasarriette.atchou.ui.overlay.drawOverlay
import be.lasarriette.atchou.ui.overlay.paletteColor
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import be.lasarriette.atchou.R
import be.lasarriette.atchou.data.loadForUpload
import kotlin.math.min

private const val FRAME_ASPECT = 5f / 3f // panel width / height, in pixels
private const val MAX_ZOOM = 6f
private const val PANEL_WIDTH = 800f

private enum class Tool { CROP, BRUSH, ERASER, TEXT, STICKER }

/**
 * Full-screen photo: a 5:3 box to move, pinch-resize and rotate (90° steps), plus brush, eraser, text and shapes.
 * Drawings live in pixels of the rotated photo and are converted to the 800x480 panel when continuing.
 */
@Composable
fun CropScreen(uri: String, onBack: () -> Unit, onNext: (rotate: Int, crop: String, overlay: String) -> Unit) {
  val context = LocalContext.current
  val source by produceState<Bitmap?>(null, uri) {
    value = runCatching {
      val bytes = loadForUpload(context, uri.toUri())
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()
  }
  var rotate by remember { mutableIntStateOf(0) }
  var cx by remember { mutableFloatStateOf(0.5f) }
  var cy by remember { mutableFloatStateOf(0.5f) }
  var zoom by remember { mutableFloatStateOf(1f) }

  var tool by remember { mutableStateOf(Tool.CROP) }
  var color by remember { mutableStateOf("red") }
  var strength by remember { mutableFloatStateOf(0.4f) }
  var shape by remember { mutableStateOf("heart") }
  var items by remember { mutableStateOf(emptyList<OverlayItem>()) }
  val undoStack = remember { mutableStateListOf<List<OverlayItem>>() }
  var live by remember { mutableStateOf<List<List<Float>>?>(null) }
  var textAt by remember { mutableStateOf<Pair<Float, Float>?>(null) }

  val image = remember(source, rotate) {
    source?.let { Bitmap.createBitmap(it, 0, 0, it.width, it.height, Matrix().apply { postRotate(rotate.toFloat()) }, true) }
  }

  /** The box in normalized coordinates of the rotated image: (width, height) at the current zoom. */
  fun boxSize(img: Bitmap, z: Float): Pair<Float, Float> {
    val w = img.width.toFloat()
    val h = img.height.toFloat()
    val (bw, bh) = if (w / h > FRAME_ASPECT) (h * FRAME_ASPECT / w) to 1f else 1f to (w / FRAME_ASPECT / h)
    return bw / z to bh / z
  }

  fun clampCenter(img: Bitmap) {
    val (bw, bh) = boxSize(img, zoom)
    cx = cx.coerceIn(bw / 2, 1 - bw / 2)
    cy = cy.coerceIn(bh / 2, 1 - bh / 2)
  }

  fun commit(next: List<OverlayItem>) {
    undoStack.add(items)
    items = next
  }

  /** Item sizes follow the crop box, so a drawing looks the same whatever the photo resolution. */
  fun boxPixels(img: Bitmap) = boxSize(img, zoom).first * img.width

  Column(modifier = Modifier.fillMaxSize().background(Color.Black)) {
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      if (image == null) {
        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
      } else {
        val bitmap = remember(image) { image.asImageBitmap() }
        Canvas(
          modifier = Modifier.fillMaxSize()
            .pointerInput(image, tool) {
              val fit = min(size.width.toFloat() / image.width, size.height.toFloat() / image.height)
              val left = (size.width - image.width * fit) / 2
              val top = (size.height - image.height * fit) / 2
              fun toImage(o: Offset) = ((o.x - left) / fit) to ((o.y - top) / fit)
              fun erase(o: Offset) {
                val (x, y) = toImage(o)
                val kept = items.filterNot { it.hit(x, y, boxPixels(image) * 0.02f) }
                if (kept.size != items.size) commit(kept)
              }
              when (tool) {
                Tool.CROP -> detectTransformGestures { _, pan, scale, _ ->
                  zoom = (zoom * scale).coerceIn(1f, MAX_ZOOM)
                  cx += pan.x / (image.width * fit)
                  cy += pan.y / (image.height * fit)
                  clampCenter(image)
                }
                Tool.BRUSH -> detectDragGestures(
                  onDragStart = { o -> toImage(o).let { live = listOf(listOf(it.first, it.second)) } },
                  onDragEnd = {
                    live?.let {
                      commit(items + OverlayStroke(color, strength * 0.06f * boxPixels(image), it))
                    }
                    live = null
                  },
                  onDragCancel = { live = null },
                ) { change, _ ->
                  val (x, y) = toImage(change.position)
                  live = live?.plus<List<Float>>(listOf(x, y))
                }
                Tool.ERASER -> detectDragGestures(onDragStart = { erase(it) }) { change, _ -> erase(change.position) }
                Tool.TEXT -> detectTapGestures { textAt = toImage(it) }
                Tool.STICKER -> detectTapGestures { o ->
                  val (x, y) = toImage(o)
                  commit(items + Sticker(color, shape, x, y, strength * 0.4f * boxPixels(image)))
                }
              }
            },
        ) {
          val fit = min(size.width / image.width, size.height / image.height)
          val imgW = image.width * fit
          val imgH = image.height * fit
          val left = (size.width - imgW) / 2
          val top = (size.height - imgH) / 2
          drawImage(bitmap, dstOffset = IntOffset(left.toInt(), top.toInt()), dstSize = IntSize(imgW.toInt(), imgH.toInt()))
          val (bw, bh) = boxSize(image, zoom)
          val bx = left + (cx - bw / 2) * imgW
          val by = top + (cy - bh / 2) * imgH
          val boxW = bw * imgW
          val boxH = bh * imgH
          val strokeLive = live?.let { listOf(OverlayStroke(color, strength * 0.06f * boxPixels(image), it)) }.orEmpty()
          drawOverlay(items + strokeLive, { x, y -> Offset(left + x * fit, top + y * fit) }, fit)
          val dim = Color.Black.copy(alpha = 0.6f)
          drawRect(dim, Offset(0f, 0f), Size(size.width, by))
          drawRect(dim, Offset(0f, by + boxH), Size(size.width, size.height - by - boxH))
          drawRect(dim, Offset(0f, by), Size(bx, boxH))
          drawRect(dim, Offset(bx + boxW, by), Size(size.width - bx - boxW, boxH))
          drawRect(Color.White, Offset(bx, by), Size(boxW, boxH), style = Stroke(width = 4f))
        }
      }
    }

    if (image != null) {
      Column(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        // Fixed height so the photo does not jump when switching tools.
        Column(modifier = Modifier.fillMaxWidth().height(136.dp), verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
        if (tool == Tool.CROP) {
          Text(stringResource(R.string.crop_hint), color = Color.White, modifier = Modifier.align(Alignment.CenterHorizontally))
        } else {
          if (tool != Tool.ERASER) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.align(Alignment.CenterHorizontally)) {
              Overlay.colors.forEach { (name, _) ->
                Box(
                  modifier = Modifier.size(32.dp).clip(CircleShape).background(paletteColor(name))
                    .border(if (color == name) 3.dp else 1.dp, if (color == name) Color(0xFFFFC107) else Color.Gray, CircleShape)
                    .clickable { color = name },
                )
              }
            }
            Slider(value = strength, onValueChange = { strength = it }, valueRange = 0.15f..1f)
          }
          if (tool == Tool.STICKER) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.align(Alignment.CenterHorizontally)) {
              Overlay.shapes.forEach { (name, glyph) ->
                FilterChip(selected = shape == name, onClick = { shape = name }, label = { Text(glyph) })
              }
            }
          }
        }
        }
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          listOf(
            Tool.CROP to R.string.tool_crop, Tool.BRUSH to R.string.tool_brush, Tool.ERASER to R.string.tool_eraser,
            Tool.TEXT to R.string.tool_text, Tool.STICKER to R.string.tool_shapes,
          ).forEach { (t, label) -> FilterChip(selected = tool == t, onClick = { tool = t }, label = { Text(stringResource(label)) }) }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          TextButton(onClick = onBack) { Text(stringResource(R.string.send_retake), color = Color.White) }
          TextButton(onClick = {
            val h = image.height.toFloat()
            items = items.map { it.rotatedClockwise(h) }
            undoStack.clear()
            rotate = (rotate + 90) % 360
            cx = 0.5f
            cy = 0.5f
            zoom = 1f
          }) { Text(stringResource(R.string.send_rotate), color = Color.White) }
          TextButton(enabled = undoStack.isNotEmpty(), onClick = { items = undoStack.removeAt(undoStack.lastIndex) }) {
            Text(stringResource(R.string.tool_undo), color = if (undoStack.isNotEmpty()) Color.White else Color.Gray)
          }
          Button(onClick = {
            val (bw, bh) = boxSize(image, zoom)
            val originX = (cx - bw / 2) * image.width
            val originY = (cy - bh / 2) * image.height
            val panel = items.map { it.mapped(originX, originY, PANEL_WIDTH / (bw * image.width)) }
            onNext(rotate, "${cx - bw / 2},${cy - bh / 2},$bw,$bh", Overlay.encode(panel))
          }) { Text(stringResource(R.string.crop_next)) }
        }
      }
    }
  }

  textAt?.let { (x, y) ->
    var text by remember { mutableStateOf("") }
    AlertDialog(
      onDismissRequest = { textAt = null },
      title = { Text(stringResource(R.string.tool_text_title)) },
      text = { OutlinedTextField(value = text, onValueChange = { text = it.take(60) }, singleLine = true) },
      confirmButton = {
        TextButton(enabled = text.isNotBlank(), onClick = {
          image?.let { commit(items + OverlayText(color, text.trim(), x, y, strength * 0.2f * boxPixels(it))) }
          textAt = null
        }) { Text(stringResource(R.string.tool_text_add)) }
      },
      dismissButton = { TextButton(onClick = { textAt = null }) { Text(stringResource(android.R.string.cancel)) } },
    )
  }
}
