package be.lasarriette.atchou.ui.history

import be.lasarriette.atchou.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.itemsIndexed
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import be.lasarriette.atchou.ui.appViewModel
import coil3.compose.AsyncImage
import be.lasarriette.atchou.data.Post

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(onNewPost: () -> Unit, onOpen: (Int) -> Unit, onAdmin: () -> Unit, viewModel: HistoryViewModel = appViewModel { HistoryViewModel(it) }) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  var showSettings by remember { mutableStateOf(false) }

  val pending by viewModel.pending.collectAsStateWithLifecycle()

  // Also refreshes when a queued post has just been uploaded.
  LaunchedEffect(pending) { viewModel.refresh() }
  LaunchedEffect(Unit) { viewModel.checkAdmin() }
  val admin by viewModel.admin.collectAsStateWithLifecycle()

  Scaffold(
    topBar = {
      CenterAlignedTopAppBar(
        title = {
          // The server address (a development override) is reached by long-pressing the title.
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.combinedClickable(onClick = {}, onLongClick = { showSettings = true })) {
            Image(painterResource(R.mipmap.ic_launcher_foreground), contentDescription = null, modifier = Modifier.size(48.dp))
            Text(stringResource(R.string.app_name))
          }
        },
        actions = { if (admin) TextButton(onClick = onAdmin) { Text(stringResource(R.string.history_admin)) } },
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
        val index = state.frames.indexOfFirst { it.id == state.selectedFrame }.coerceAtLeast(0)
        val pager = rememberPagerState(initialPage = index) { state.frames.size.coerceAtLeast(1) }
        LaunchedEffect(index, state.frames.size) { if (pager.currentPage != index) pager.animateScrollToPage(index) }
        LaunchedEffect(pager) {
          snapshotFlow { pager.settledPage }.collect { page ->
            val id = state.frames.getOrNull(page)?.id
            if (id != null && id != state.selectedFrame) viewModel.selectFrame(id)
          }
        }
        HorizontalPager(pager, modifier = Modifier.fillMaxSize()) { page ->
          val frameId = state.frames.getOrNull(page)?.id
          val state = state.forFrame(frameId ?: 0).copy(selectedFrame = frameId)
          run {
            Column {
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
              if (state.schedule.items.isNotEmpty() || state.schedule.current != null) {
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

@Composable
private fun FrameSelector(state: HistoryState, onSelect: (Int) -> Unit) {
  if (state.frames.size > 1) {
    LazyRow(
      contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      rowItems(state.frames, key = { it.id }) { f ->
        FilterChip(selected = state.selectedFrame == f.id, onClick = { onSelect(f.id) }, label = { Text(f.name) })
      }
    }
  }
}

@Composable
private fun FrameStatusLine(frame: FrameStatus, modifier: Modifier = Modifier) {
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
  Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
    Box(Modifier.size(10.dp).clip(CircleShape).background(if (frame.online) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error))
    Text(
      ago?.let { stringResource(R.string.frame_last_seen, it) } ?: stringResource(R.string.frame_never_seen),
      style = MaterialTheme.typography.labelSmall,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f).padding(start = 6.dp),
    )
    frame.batteryPct?.let {
      Text(stringResource(R.string.frame_battery_pct, it.roundToInt()), style = MaterialTheme.typography.labelSmall)
      BatteryIcon(it, Modifier.padding(start = 4.dp))
    }
  }
}

@Composable
private fun BatteryIcon(pct: Double, modifier: Modifier = Modifier) {
  val level = (pct / 100).toFloat().coerceIn(0f, 1f)
  val color = if (pct < 20) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
  val description = stringResource(R.string.frame_battery, pct.roundToInt())
  Canvas(modifier.size(width = 18.dp, height = 9.dp).semantics { contentDescription = description }) {
    val stroke = 1.dp.toPx()
    val tip = 1.5.dp.toPx()
    val bodyW = size.width - tip
    drawRoundRect(color, size = Size(bodyW, size.height), cornerRadius = CornerRadius(2.dp.toPx()), style = Stroke(stroke))
    drawRect(color, topLeft = Offset(bodyW, size.height * 0.3f), size = Size(tip, size.height * 0.4f))
    val pad = stroke + 0.75.dp.toPx()
    drawRoundRect(
      color,
      topLeft = Offset(pad, pad),
      size = Size((bodyW - 2 * pad) * level, size.height - 2 * pad),
      cornerRadius = CornerRadius(0.75.dp.toPx()),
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
  // Tiles grow with the system font size so the status line keeps fitting on one row.
  val tileWidth = 170.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
  val byId = state.posts.associateBy { it.id }
  val current = state.schedule.current?.let { byId[it] }
  val frame = state.frames.firstOrNull { it.id == state.selectedFrame }
  val upcoming = state.schedule.items.filter { it.postId in byId }
  Column {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
      if (current != null || frame != null) {
        item(key = "current") {
          Column(modifier = Modifier.width(tileWidth)) {
            Text(stringResource(R.string.history_now), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
            if (current != null) {
              AsyncImage(
                model = imageModel(viewModel.url(current.imageUrl) + "?v=${current.imageVersion}", viewModel.authHeader()),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(5f / 3f).clip(MaterialTheme.shapes.medium).clickable { onOpen(current.id) },
              )
            }
            if (frame != null) {
              FrameStatusLine(frame, Modifier.fillMaxWidth().padding(top = 4.dp))
            }
          }
        }
      }
      itemsIndexed(upcoming) { i, item ->
        val post = byId.getValue(item.postId)
        Column(modifier = Modifier.width(tileWidth)) {
          Text(if (i == 0) stringResource(R.string.history_upcoming) else "", style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.padding(bottom = 8.dp))
          AsyncImage(
            model = imageModel(viewModel.url(post.imageUrl) + "?v=${post.imageVersion}", viewModel.authHeader()),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxWidth().aspectRatio(5f / 3f).clip(MaterialTheme.shapes.small).clickable { onOpen(post.id) },
          )
          Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text(localTime(item.at)?.format(dateTime) ?: item.at, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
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
