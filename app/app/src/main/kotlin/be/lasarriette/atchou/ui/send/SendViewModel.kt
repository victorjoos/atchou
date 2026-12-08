package be.lasarriette.atchou.ui.send

import be.lasarriette.atchou.R
import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import be.lasarriette.atchou.AtchouApp
import be.lasarriette.atchou.CropResult
import be.lasarriette.atchou.data.Frame
import be.lasarriette.atchou.data.HttpException
import be.lasarriette.atchou.data.PostOptions
import be.lasarriette.atchou.data.loadForUpload
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

data class SendState(
  val hasImage: Boolean = false,
  val preview: ByteArray? = null,
  val previewLoading: Boolean = false,
  val authors: List<String> = emptyList(),
  val author: String = "",
  val showAuthor: Boolean = true,
  val mode: String = "dither",
  val rotate: Int = 0,
  val zoom: Float = 1f,
  val showOn: String? = null,
  val pinned: Boolean = false,
  val excludeFromRotation: Boolean = false,
  val frames: List<Frame> = emptyList(),
  val selectedFrames: Set<Int> = emptySet(),
  val sending: Boolean = false,
  val done: Boolean = false,
  val error: String? = null,
)

class SendViewModel(app: Application) : AndroidViewModel(app) {
  private val atchou = app as AtchouApp
  private val _state = MutableStateFlow(SendState(author = atchou.settings.lastAuthor))
  val state: StateFlow<SendState> = _state

  private var isDrawing = false
  private var overlay = "[]"
  private var image: ByteArray? = null
  private var extras: List<CropResult> = emptyList()
  private var previewJob: Job? = null
  private var imageWidth = 1
  private var imageHeight = 1
  private var centerX = 0.5f
  private var centerY = 0.5f

  init {
    viewModelScope.launch {
      runCatching { atchou.api.frames() }.onSuccess { f -> _state.update { it.copy(frames = f, selectedFrames = f.map { x -> x.id }.toSet()) } }
    }
    viewModelScope.launch {
      runCatching { atchou.api.authors() }.onSuccess { a -> _state.update { it.copy(authors = a) } }
    }
  }

  fun onPicked(uri: Uri, drawing: Boolean = false, rotate: Int = 0, crop: String? = null, overlay: String = "[]", more: List<CropResult> = emptyList()) {
    extras = more
    this.overlay = overlay
    // Drawings use the exact palette: dithering would add noise to flat colors.
    isDrawing = drawing
    if (drawing) _state.update { it.copy(mode = "drawing") }
    viewModelScope.launch {
      try {
        val bytes = loadForUpload(getApplication(), uri)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        imageWidth = bounds.outWidth
        imageHeight = bounds.outHeight
        image = bytes
        applyInitialCrop(rotate, crop)
        _state.update { it.copy(hasImage = true, error = null) }
        refreshPreview(immediately = true)
      } catch (e: Exception) {
        _state.update { it.copy(error = getApplication<Application>().getString(R.string.send_error_read, e.message)) }
      }
    }
  }

  fun setAuthor(value: String) {
    _state.update { it.copy(author = value) }
    refreshPreview()
  }

  fun setShowAuthor(value: Boolean) {
    _state.update { it.copy(showAuthor = value) }
    refreshPreview(immediately = true)
  }

  fun setDither(on: Boolean) = setMode(if (on) "dither" else if (isDrawing) "drawing" else "exact")

  private fun setMode(value: String) {
    _state.update { it.copy(mode = value) }
    refreshPreview(immediately = true)
  }

  private fun applyInitialCrop(rotate: Int, crop: String?) {
    _state.update { it.copy(rotate = rotate) }
    val (x, y, w, h) = crop?.split(",")?.map { it.toFloat() } ?: return
    val zoom = (cropSize(1f).first / w).coerceIn(1f, 6f)
    val (cw, ch) = cropSize(zoom)
    centerX = (x + w / 2).coerceIn(cw / 2, 1 - cw / 2)
    centerY = (y + h / 2).coerceIn(ch / 2, 1 - ch / 2)
    _state.update { it.copy(zoom = zoom) }
  }

  fun setShowOn(value: String?) = _state.update { it.copy(showOn = value) }
  fun setPinned(value: Boolean) = _state.update { it.copy(pinned = value) }
  fun setExclude(value: Boolean) = _state.update { it.copy(excludeFromRotation = value) }

  fun toggleFrame(id: Int) = _state.update {
    val next = if (id in it.selectedFrames) it.selectedFrames - id else it.selectedFrames + id
    // At least one frame stays selected.
    if (next.isEmpty()) it else it.copy(selectedFrames = next)
  }

  /** Size of the crop box in the rotated image, normalized, for a given zoom (a 5:3 pixel box). */
  private fun cropSize(zoom: Float): Pair<Float, Float> {
    val quarter = _state.value.rotate % 180 != 0
    val w = (if (quarter) imageHeight else imageWidth).toFloat()
    val h = (if (quarter) imageWidth else imageHeight).toFloat()
    val (cw, ch) = if (w / h > 5f / 3f) (h * 5f / 3f / w) to 1f else 1f to (w * 3f / 5f / h)
    return cw / zoom to ch / zoom
  }

  private fun options(): PostOptions {
    val s = _state.value
    val (cw, ch) = cropSize(s.zoom)
    val x = (centerX - cw / 2).coerceIn(0f, 1 - cw)
    val y = (centerY - ch / 2).coerceIn(0f, 1 - ch)
    return PostOptions(
      author = if (s.mode == "drawing") s.author.trim() else "", showAuthor = s.showAuthor && s.mode == "drawing", mode = s.mode, sender = atchou.settings.senderName,
      rotate = s.rotate,
      crop = "$x,$y,$cw,$ch", overlay = overlay,
      showOn = s.showOn, pinned = s.pinned, excludeFromRotation = s.excludeFromRotation,
      frames = if (s.frames.size > 1) s.selectedFrames.sorted() else null,
    )
  }

  private fun refreshPreview(immediately: Boolean = false) {
    val img = image ?: return
    previewJob?.cancel()
    previewJob = viewModelScope.launch {
      if (!immediately) delay(500)
      _state.update { it.copy(previewLoading = true) }
      try {
        val png = atchou.api.preview(img, options())
        _state.update { it.copy(preview = png, previewLoading = false, error = null) }
      } catch (e: kotlin.coroutines.cancellation.CancellationException) {
        throw e
      } catch (e: Exception) {
        _state.update { it.copy(previewLoading = false, error = getApplication<Application>().getString(R.string.send_error_preview, e.message)) }
      }
    }
  }

  fun send() {
    val img = image ?: return
    viewModelScope.launch {
      _state.update { it.copy(sending = true, error = null) }
      try {
        val base = options()
        submit(img, base)
        // Gallery batch: the other images keep their own framing but share every other option.
        for (x in extras) {
          submit(loadForUpload(getApplication(), x.uri.toUri()), base.copy(rotate = x.rotate, crop = x.crop, overlay = x.overlay))
        }
        atchou.settings.lastAuthor = _state.value.author.trim()
        _state.update { it.copy(sending = false, done = true) }
      } catch (e: Exception) {
        _state.update { it.copy(sending = false, error = getApplication<Application>().getString(R.string.send_error_send, e.message)) }
      }
    }
  }

  /** Uploads one post; offline or server down keeps it on the phone for the outbox to retry. */
  private suspend fun submit(bytes: ByteArray, options: PostOptions) {
    try {
      atchou.api.createPost(bytes, options)
    } catch (e: IOException) {
      if (e is HttpException && e.permanent) throw e
      atchou.outbox.enqueue(bytes, options)
    }
  }
}
