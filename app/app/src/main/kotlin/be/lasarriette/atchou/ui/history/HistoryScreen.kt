package be.lasarriette.atchou.ui.history

import be.lasarriette.atchou.R
import androidx.compose.ui.platform.LocalContext
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import be.lasarriette.atchou.data.FrameStatus
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import be.lasarriette.atchou.ui.appViewModel
import coil3.compose.AsyncImage
import be.lasarriette.atchou.data.Post

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(onNewPost: () -> Unit, onOpen: (Int) -> Unit, viewModel: HistoryViewModel = appViewModel { HistoryViewModel(it) }) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  var showSettings by remember { mutableStateOf(false) }

  val pending by viewModel.pending.collectAsStateWithLifecycle()

  // Also refreshes when a queued post has just been uploaded.
  LaunchedEffect(pending) { viewModel.refresh() }

  Scaffold(
    topBar = {
      CenterAlignedTopAppBar(
        title = {
          Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.mipmap.ic_launcher_foreground), contentDescription = null, modifier = Modifier.size(48.dp))
            Text(stringResource(R.string.app_name))
          }
        },
        actions = { TextButton(onClick = { showSettings = true }) { Text(stringResource(R.string.history_server)) } },
      )
    },
    floatingActionButton = { ExtendedFloatingActionButton(onClick = onNewPost) { Text(stringResource(R.string.history_new_post)) } },
  ) { padding ->
    PullToRefreshBox(
      isRefreshing = state.loading,
      onRefresh = viewModel::refresh,
      modifier = Modifier.padding(padding).fillMaxSize(),
    ) {
      Column {
        if (pending > 0) {
          Text(
            pluralStringResource(R.plurals.history_pending, pending, pending),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(16.dp),
          )
        }
        FrameSelector(state, viewModel::selectFrame)
        state.error?.let {
          Text(stringResource(R.string.history_error, it), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
        }
        if (state.posts.isEmpty() && !state.loading && state.error == null) {
          Column(modifier = Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.history_empty_title), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Text(stringResource(R.string.history_empty_text), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
          }
        }
        LazyVerticalGrid(
          columns = GridCells.Adaptive(minSize = 160.dp),
          contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
          modifier = Modifier.fillMaxSize(),
        ) {
          if (state.schedule.items.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "upcoming") {
              Upcoming(state, viewModel, onOpen)
            }
          }
          items(state.posts, key = { it.id }) { post ->
            val planned = state.schedule.items.firstOrNull { it.postId == post.id }?.at
            PostCard(post, planned, viewModel.url(post.imageUrl), viewModel.authHeader(), onOpen = { onOpen(post.id) })
          }
        }
      }
    }
  }

  if (showSettings) {
    var url by remember { mutableStateOf(viewModel.serverUrl) }
    AlertDialog(
      onDismissRequest = { showSettings = false },
      title = { Text(stringResource(R.string.history_server_url)) },
      text = { OutlinedTextField(value = url, onValueChange = { url = it }, singleLine = true) },
      confirmButton = {
        TextButton(onClick = { viewModel.serverUrl = url; showSettings = false }) { Text(stringResource(R.string.history_save)) }
      },
      dismissButton = { TextButton(onClick = { showSettings = false }) { Text(stringResource(R.string.history_cancel)) } },
    )
  }
}

private val dateTime = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(Locale.getDefault())
private val dateOnly = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault())

private fun localTime(iso: String): ZonedDateTime? =
  runCatching { Instant.parse(if (iso.endsWith("Z") || "+" in iso) iso else iso + "Z").atZone(ZoneId.systemDefault()) }.getOrNull()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FrameSelector(state: HistoryState, onSelect: (Int?) -> Unit) {
  if (state.frames.size > 1) {
    LazyRow(
      contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      item(key = "all") {
        FilterChip(selected = state.selectedFrame == null, onClick = { onSelect(null) }, label = { Text(stringResource(R.string.history_all_frames)) })
      }
      rowItems(state.frames, key = { it.id }) { f ->
        FilterChip(selected = state.selectedFrame == f.id, onClick = { onSelect(f.id) }, label = { Text(f.name) })
      }
    }
  }
  // The status of the chosen frame, or of every frame when none is chosen.
  state.frames.filter { state.selectedFrame == null || it.id == state.selectedFrame }.forEach { FrameTicker(it) }
}

@Composable
private fun FrameTicker(frame: FrameStatus) {
  val seen = frame.lastSeen?.let { localTime(it) }
  val minutes = seen?.let { ((System.currentTimeMillis() - it.toInstant().toEpochMilli()) / 60_000).coerceAtLeast(0) }
  val ago = minutes?.let {
    when {
      it < 1 -> stringResource(R.string.frame_ago_now)
      it < 60 -> stringResource(R.string.frame_ago_min, it.toInt())
      it < 24 * 60 -> stringResource(R.string.frame_ago_h, (it / 60).toInt())
      else -> stringResource(R.string.frame_ago_d, (it / (24 * 60)).toInt())
    }
  }
  Row(
    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(Modifier.size(10.dp).clip(CircleShape).background(if (frame.online) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error))
    Text(
      listOfNotNull(
        frame.name.takeIf { it.isNotBlank() },
        ago?.let { stringResource(R.string.frame_last_seen, it) } ?: stringResource(R.string.frame_never_seen),
        frame.batteryPct?.let { stringResource(R.string.frame_battery, it.roundToInt()) },
      ).joinToString(" · "),
      style = MaterialTheme.typography.labelLarge,
      modifier = Modifier.padding(start = 8.dp),
    )
  }
}

@Composable
private fun imageModel(url: String, authHeader: String?) =
  ImageRequest.Builder(LocalContext.current).data(url).apply {
    authHeader?.let { httpHeaders(NetworkHeaders.Builder().add("Authorization", it).build()) }
  }.build()

@Composable
private fun Upcoming(state: HistoryState, viewModel: HistoryViewModel, onOpen: (Int) -> Unit) {
  val byId = state.posts.associateBy { it.id }
  Column {
    Text(stringResource(R.string.history_upcoming), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      rowItems(state.schedule.items.filter { it.postId in byId }) { item ->
        val post = byId.getValue(item.postId)
        Column(modifier = Modifier.width(120.dp).clickable { onOpen(post.id) }) {
          AsyncImage(
            model = imageModel(viewModel.url(post.imageUrl) + "?v=${post.imageVersion}", viewModel.authHeader()),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().aspectRatio(5f / 3f),
          )
          Text(localTime(item.at)?.format(dateTime) ?: item.at, style = MaterialTheme.typography.labelSmall)
        }
      }
    }
  }
}

@Composable
private fun PostCard(post: Post, planned: String?, imageUrl: String, authHeader: String?, onOpen: () -> Unit) {
  Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
    AsyncImage(
      model = imageModel("$imageUrl?v=${post.imageVersion}", authHeader),
      contentDescription = stringResource(R.string.history_post_by, post.sender),
      contentScale = ContentScale.Crop,
      modifier = Modifier.fillMaxWidth().aspectRatio(5f / 3f),
    )
    val badges = listOfNotNull(
      stringResource(R.string.history_pinned).takeIf { post.pinned },
      stringResource(R.string.history_excluded).takeIf { post.excludeFromRotation },
      (planned ?: post.showOn)?.let { at -> stringResource(R.string.history_planned, (localTime(at)?.format(dateOnly) ?: at.take(10))) },
    )
    if (badges.isNotEmpty()) {
      Text(badges.joinToString(" · "), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 12.dp, top = 4.dp))
    }
    Row(
      modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(post.sender.ifBlank { post.author }, style = MaterialTheme.typography.titleSmall)
        Text(
          listOfNotNull(post.createdAt.take(10), post.author.takeIf { it.isNotBlank() }?.let { stringResource(R.string.history_drawn_by, it) }).joinToString(" · "),
          style = MaterialTheme.typography.bodySmall,
        )
      }
    }
  }
}
