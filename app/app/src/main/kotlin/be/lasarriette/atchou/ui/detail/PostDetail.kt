package be.lasarriette.atchou.ui.detail

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import be.lasarriette.atchou.AtchouApp
import be.lasarriette.atchou.R
import be.lasarriette.atchou.data.OverlayItem
import be.lasarriette.atchou.data.Post
import be.lasarriette.atchou.data.PostEdit
import be.lasarriette.atchou.ui.appViewModel
import be.lasarriette.atchou.ui.overlay.DrawingState
import be.lasarriette.atchou.ui.overlay.TextDialog
import be.lasarriette.atchou.ui.overlay.ToolOptions
import be.lasarriette.atchou.ui.overlay.drawOverlay
import be.lasarriette.atchou.ui.overlay.drawingGestures
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min

private const val PANEL_WIDTH = 800f

data class DetailState(
  val post: Post? = null,
  val base: Bitmap? = null,
  val busy: Boolean = false,
  val error: String? = null,
  val saved: Boolean = false,
)

class PostDetailViewModel(app: Application) : AndroidViewModel(app) {
  private val atchou = app as AtchouApp
  private val _state = MutableStateFlow(DetailState())
  val state: StateFlow<DetailState> = _state

  fun url(path: String) = atchou.api.url(path)

  fun authHeader() = atchou.api.authHeader()

  fun load(id: Int) {
    viewModelScope.launch {
      try {
        _state.update { it.copy(post = atchou.api.getPost(id), error = null) }
      } catch (e: Exception) {
        _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
      }
    }
  }

  /** The picture without its drawing, so the drawing can be edited. */
  fun loadBase(id: Int) {
    viewModelScope.launch {
      try {
        val post = atchou.api.getPost(id)
        val file = java.io.File(getApplication<Application>().cacheDir, "base-$id.png")
        atchou.api.download("/posts/$id/image?overlay=false", file)
        val bitmap = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path) }
        _state.update { it.copy(post = post, base = bitmap, error = null) }
      } catch (e: Exception) {
        _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
      }
    }
  }

  fun save(id: Int, edit: PostEdit) {
    viewModelScope.launch {
      _state.update { it.copy(busy = true, error = null) }
      try {
        val post = atchou.api.updatePost(id, edit)
        _state.update { it.copy(post = post, busy = false, saved = true) }
      } catch (e: Exception) {
        _state.update { it.copy(busy = false, error = e.message ?: e.javaClass.simpleName) }
      }
    }
  }
}

@Composable
fun PostDetailScreen(
  id: Int,
  onBack: () -> Unit,
  onEditDrawing: () -> Unit,
  viewModel: PostDetailViewModel = appViewModel { PostDetailViewModel(it) },
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  // Reloads when coming back from the drawing editor.
  LaunchedEffect(Unit) { viewModel.load(id) }
  LaunchedEffect(state.saved) { if (state.saved) onBack() }

  val post = state.post
  Column(modifier = Modifier.fillMaxSize().navigationBarsPadding().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    if (post == null) {
      Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    } else {
      var author by remember(post.id) { mutableStateOf(post.author) }
      var showAuthor by remember(post.id) { mutableStateOf(post.showAuthor) }
      var pinned by remember(post.id) { mutableStateOf(post.pinned) }
      var excluded by remember(post.id) { mutableStateOf(post.excludeFromRotation) }
      var showOn by remember(post.id) { mutableStateOf(post.showOn.orEmpty()) }
      val dateOk = showOn.isEmpty() || runCatching { LocalDate.parse(showOn) }.isSuccess

      AsyncImage(
        model = ImageRequest.Builder(LocalContext.current).data(viewModel.url(post.imageUrl) + "?v=${post.imageVersion}").apply {
          viewModel.authHeader()?.let { httpHeaders(NetworkHeaders.Builder().add("Authorization", it).build()) }
        }.build(),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxWidth().aspectRatio(5f / 3f),
      )
      OutlinedButton(onClick = onEditDrawing, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.detail_edit_drawing)) }
      OutlinedTextField(
        value = author,
        onValueChange = { author = it },
        label = { Text(stringResource(R.string.send_author)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
      SwitchRow(stringResource(R.string.detail_show_author), showAuthor) { showAuthor = it }
      SwitchRow(stringResource(R.string.detail_pinned), pinned) { pinned = it }
      SwitchRow(stringResource(R.string.detail_excluded), excluded) { excluded = it }
      OutlinedTextField(
        value = showOn,
        onValueChange = { showOn = it },
        label = { Text(stringResource(R.string.detail_show_on)) },
        placeholder = { Text("AAAA-MM-JJ") },
        isError = !dateOk,
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
      state.error?.let { Text(stringResource(R.string.history_error, it), color = MaterialTheme.colorScheme.error) }
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.history_cancel)) }
        Button(
          enabled = dateOk && !state.busy,
          onClick = {
            viewModel.save(
              post.id,
              PostEdit(author = author.trim(), showAuthor = showAuthor, pinned = pinned, excludeFromRotation = excluded, showOn = showOn),
            )
          },
        ) { Text(stringResource(R.string.history_save)) }
      }
    }
  }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
    Text(label, modifier = Modifier.weight(1f))
    Switch(checked = checked, onCheckedChange = onChange)
  }
}

@Composable
fun OverlayEditScreen(id: Int, onBack: () -> Unit, viewModel: PostDetailViewModel = appViewModel { PostDetailViewModel(it) }) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  LaunchedEffect(Unit) { viewModel.loadBase(id) }
  LaunchedEffect(state.saved) { if (state.saved) onBack() }

  val base = state.base
  val post = state.post
  Column(modifier = Modifier.fillMaxSize().background(Color.Black).navigationBarsPadding()) {
    if (base == null || post == null) {
      Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    } else {
      val drawing = remember(post.id) { DrawingState(post.overlay) }
      val image = remember(base) { base.asImageBitmap() }
      Box(
        modifier = Modifier.weight(1f).fillMaxWidth().pointerInput(image) {
          val fit = min(size.width.toFloat() / image.width, size.height.toFloat() / image.height)
          val left = (size.width - image.width * fit) / 2
          val top = (size.height - image.height * fit) / 2
          drawingGestures(drawing, PANEL_WIDTH) { o -> ((o.x - left) / fit) to ((o.y - top) / fit) }
        },
      ) {
        Canvas(Modifier.fillMaxSize()) {
          val fit = min(size.width / image.width, size.height / image.height)
          val left = (size.width - image.width * fit) / 2
          val top = (size.height - image.height * fit) / 2
          drawImage(image, dstOffset = IntOffset(left.toInt(), top.toInt()), dstSize = IntSize((image.width * fit).toInt(), (image.height * fit).toInt()))
          drawOverlay(drawing.items + drawing.liveStroke(PANEL_WIDTH), { x, y -> Offset(left + x * fit, top + y * fit) }, fit)
        }
      }
      Column(modifier = Modifier.padding(12.dp)) {
        ToolOptions(drawing, withCrop = false)
        state.error?.let { Text(stringResource(R.string.history_error, it), color = MaterialTheme.colorScheme.error) }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          TextButton(onClick = onBack) { Text(stringResource(R.string.history_cancel), color = Color.White) }
          TextButton(enabled = drawing.undoStack.isNotEmpty(), onClick = drawing::undo) {
            Text(stringResource(R.string.tool_undo), color = if (drawing.undoStack.isNotEmpty()) Color.White else Color.Gray)
          }
          Button(enabled = !state.busy, onClick = { viewModel.save(id, PostEdit(overlay = drawing.items)) }) { Text(stringResource(R.string.history_save)) }
        }
      }
      TextDialog(drawing, PANEL_WIDTH)
    }
  }
}
