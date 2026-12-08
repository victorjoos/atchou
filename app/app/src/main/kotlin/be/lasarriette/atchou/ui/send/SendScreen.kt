package be.lasarriette.atchou.ui.send

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import be.lasarriette.atchou.R
import be.lasarriette.atchou.ui.appViewModel
import be.lasarriette.atchou.CropResult
import be.lasarriette.atchou.ui.post.PostFields

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SendScreen(uri: String, drawing: Boolean, rotate: Int, crop: String?, overlay: String, more: List<CropResult>, onBack: () -> Unit, onDone: () -> Unit, viewModel: SendViewModel = appViewModel { SendViewModel(it) }) {
  val state by viewModel.state.collectAsStateWithLifecycle()

  LaunchedEffect(uri) { viewModel.onPicked(uri.toUri(), drawing, rotate, crop, overlay, more) }
  LaunchedEffect(state.done) { if (state.done) onDone() }

  // Same layout as the edit screen of an existing post: the framing was already chosen on the previous screen.
  Column(
    modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(modifier = Modifier.fillMaxWidth().aspectRatio(5f / 3f), contentAlignment = Alignment.Center) {
      val bitmap = remember(state.preview) {
        state.preview?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
      }
      if (bitmap != null) {
        Image(bitmap, contentDescription = stringResource(R.string.send_preview), contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth())
      }
      if (state.previewLoading || (!state.hasImage && state.error == null)) CircularProgressIndicator()
    }
    Column(modifier = Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
      if (more.isNotEmpty()) {
        Text(pluralStringResource(R.plurals.send_more_photos, more.size, more.size), style = MaterialTheme.typography.titleSmall)
      }
      if (state.frames.size > 1) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
          Text(stringResource(R.string.send_frames), style = MaterialTheme.typography.titleSmall)
          state.frames.forEach { f ->
            FilterChip(selected = f.id in state.selectedFrames, onClick = { viewModel.toggleFrame(f.id) }, label = { Text(f.name) })
          }
        }
      }
      PostFields(
        author = state.author,
        onAuthor = viewModel::setAuthor,
        authors = state.authors,
        showAuthor = state.showAuthor,
        onShowAuthor = viewModel::setShowAuthor,
        pinned = state.pinned,
        onPinned = viewModel::setPinned,
        excluded = state.excludeFromRotation,
        onExcluded = viewModel::setExclude,
        showOn = state.showOn,
        onShowOn = viewModel::setShowOn,
        allowAuthor = state.mode == "drawing",
        extra = {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.send_dither), modifier = Modifier.weight(1f))
            Switch(checked = state.mode == "dither", onCheckedChange = { viewModel.setDither(it) })
          }
        },
      )
      state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.send_retake)) }
        Button(onClick = viewModel::send, enabled = state.hasImage && !state.sending) {
          Text(stringResource(if (state.sending) R.string.send_sending else R.string.send_submit))
        }
      }
    }
  }
}
