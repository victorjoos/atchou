package be.lasarriette.atchou.ui.admin

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import be.lasarriette.atchou.R
import be.lasarriette.atchou.data.AdminDevice
import be.lasarriette.atchou.data.AdminOverview
import be.lasarriette.atchou.ui.appViewModel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private val dateTime = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(Locale.getDefault())

private fun parseInstant(iso: String): Instant? =
  runCatching { Instant.parse(if (iso.endsWith("Z") || "+" in iso) iso else iso + "Z") }.getOrNull()

private fun formatInstant(i: Instant): String = dateTime.format(i.atZone(ZoneId.systemDefault()))

private val sections = listOf(
  R.string.admin_section_frames, R.string.admin_section_notifs, R.string.admin_section_access,
  R.string.admin_section_schedule, R.string.admin_section_server, R.string.admin_section_log,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminScreen(onBack: () -> Unit, viewModel: AdminViewModel = appViewModel { AdminViewModel(it) }) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val list = rememberLazyListState()
  val scope = rememberCoroutineScope()
  val o = state.overview

  Scaffold(
    topBar = {
      CenterAlignedTopAppBar(
        title = { Text(stringResource(R.string.admin_title)) },
        navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.admin_back)) } },
      )
    },
  ) { padding ->
    PullToRefreshBox(isRefreshing = state.loading, onRefresh = viewModel::refresh, modifier = Modifier.padding(padding)) {
      Column {
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          rowItems(sections.indices.toList()) { i ->
            AssistChip(onClick = { scope.launch { list.animateScrollToItem(i + 1) } }, label = { Text(stringResource(sections[i])) })
          }
        }
        LazyColumn(
          state = list,
          modifier = Modifier.weight(1f),
          contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp),
          verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
          item(key = "error") {
            state.error?.let {
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.admin_error, it), color = MaterialTheme.colorScheme.error)
                if (o == null) TextButton(onClick = viewModel::refresh) { Text(stringResource(R.string.admin_retry)) }
              }
            }
          }
          if (o != null) {
            item(key = "frames") { FramesSection(o, viewModel) }
            item(key = "notifs") { NotificationsSection(o, state.notifications, state.notificationResult, viewModel) }
            item(key = "access") { AccessSection(o, viewModel) }
            item(key = "schedule") { ScheduleSection(o, viewModel) }
            item(key = "server") { ServerSection(o) }
            item(key = "log") { LogSection(o, state, viewModel) }
          }
        }
      }
    }
  }

  state.newDevice?.let { d ->
    val clipboard = LocalClipboardManager.current
    AlertDialog(
      onDismissRequest = viewModel::dismissToken,
      title = { Text(stringResource(R.string.admin_token_title, d.name)) },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(stringResource(R.string.admin_token_text))
          Text(d.token, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
        }
      },
      confirmButton = { TextButton(onClick = viewModel::dismissToken) { Text(stringResource(R.string.admin_done)) } },
      dismissButton = { TextButton(onClick = { clipboard.setText(AnnotatedString(d.token)) }) { Text(stringResource(R.string.admin_copy)) } },
    )
  }
}

@Composable
private fun Section(title: Int, lead: Int?, content: @Composable () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Column {
      Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
      lead?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    content()
  }
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
  Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
  }
}

@Composable
private fun Muted(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

// ---------- frames ----------

@Composable
private fun FramesSection(o: AdminOverview, vm: AdminViewModel) {
  Section(R.string.admin_section_frames, R.string.admin_frames_lead) {
    if (o.devices.isEmpty()) Muted(stringResource(R.string.admin_no_frames))
    o.devices.forEach { DeviceCard(it, o, vm) }
    var name by remember { mutableStateOf("") }
    Panel {
      Text(stringResource(R.string.admin_new_frame), style = MaterialTheme.typography.titleMedium)
      OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(stringResource(R.string.admin_frame_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
      Button(enabled = name.isNotBlank(), onClick = { vm.addDevice(name); name = "" }) { Text(stringResource(R.string.admin_add_frame)) }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceCard(d: AdminDevice, o: AdminOverview, vm: AdminViewModel) {
  var confirm by remember { mutableStateOf(false) }
  val seen = d.lastSeen?.let(::parseInstant)
  val recent = seen != null && System.currentTimeMillis() - seen.toEpochMilli() < DateUtils.DAY_IN_MILLIS
  val people = (o.settings.allowedEmails + d.users).distinct()
  Panel {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Box(
        Modifier.size(10.dp).clip(CircleShape).background(
          when {
            recent -> MaterialTheme.colorScheme.secondary
            seen != null -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.outline
          },
        ),
      )
      Text(d.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
      TextButton(onClick = { confirm = true }) { Text(stringResource(R.string.admin_revoke), color = MaterialTheme.colorScheme.error) }
    }
    Column {
      Muted(
        seen?.let { DateUtils.getRelativeTimeSpanString(it.toEpochMilli(), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() }
          ?: stringResource(R.string.admin_never_seen),
      )
      d.batteryPct?.let { Muted(stringResource(R.string.admin_battery, it.toInt(), d.batteryMv ?: 0)) }
      d.expectedWake?.let(::parseInstant)?.let { Muted(stringResource(R.string.admin_wake, formatInstant(it))) }
    }
    Text(stringResource(R.string.admin_who_sees), style = MaterialTheme.typography.titleSmall)
    if (people.isEmpty()) {
      Muted(stringResource(R.string.admin_who_none_allowed))
    } else {
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        people.forEach { email ->
          FilterChip(selected = email in d.users, onClick = { vm.setDeviceUsers(d.id, toggled(d.users, email)) }, label = { Text(email) })
        }
      }
      Muted(stringResource(if (d.users.isEmpty()) R.string.admin_who_all else R.string.admin_who_some))
    }
  }
  if (confirm) {
    AlertDialog(
      onDismissRequest = { confirm = false },
      title = { Text(stringResource(R.string.admin_revoke_title, d.name)) },
      text = { Text(stringResource(R.string.admin_revoke_text)) },
      confirmButton = { TextButton(onClick = { confirm = false; vm.revokeDevice(d.id) }) { Text(stringResource(R.string.admin_revoke)) } },
      dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.history_cancel)) } },
    )
  }
}

// ---------- notifications ----------

@Composable
private fun NotificationsSection(
  o: AdminOverview,
  history: List<be.lasarriette.atchou.data.AdminNotification>,
  result: NotificationOutcome?,
  vm: AdminViewModel,
) {
  Section(R.string.admin_section_notifs, R.string.admin_notifs_lead) {
    if (!o.pushEnabled) {
      Muted(stringResource(R.string.admin_notifs_off))
      return@Section
    }
    var to by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    val everyone = stringResource(R.string.admin_everyone)
    Panel {
      Box {
        OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
          Text(to?.let { stringResource(R.string.admin_recipient_devices, it, o.pushUsers[it] ?: 0) } ?: everyone, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
          DropdownMenuItem(text = { Text(everyone) }, onClick = { to = null; menu = false })
          (o.settings.allowedEmails + o.adminEmails).distinct().forEach { e ->
            DropdownMenuItem(
              text = { Text(stringResource(R.string.admin_recipient_devices, e, o.pushUsers[e] ?: 0)) },
              onClick = { to = e; menu = false },
            )
          }
        }
      }
      OutlinedTextField(
        value = title, onValueChange = { title = it.take(100) }, label = { Text(stringResource(R.string.admin_notif_title)) },
        supportingText = { Text("${title.length} / 100") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
      )
      OutlinedTextField(
        value = body, onValueChange = { body = it.take(500) }, label = { Text(stringResource(R.string.admin_notif_message)) },
        supportingText = { Text("${body.length} / 500") }, minLines = 3, modifier = Modifier.fillMaxWidth(),
      )
      Button(enabled = title.isNotBlank() && body.isNotBlank(), onClick = { vm.send(title, body, to); title = ""; body = "" }) {
        Text(stringResource(R.string.admin_send))
      }
      result?.let {
        Text(
          if (it.sent > 0) stringResource(R.string.admin_sent, it.sent, it.failed) else stringResource(R.string.admin_sent_none),
          style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary,
        )
      }
      if (history.isNotEmpty()) {
        Text(stringResource(R.string.admin_last_sends), style = MaterialTheme.typography.titleSmall)
        history.take(5).forEach { n ->
          Column {
            Text(n.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Muted(
              listOfNotNull(
                parseInstant(n.createdAt)?.let(::formatInstant),
                stringResource(R.string.admin_notif_result, n.targetEmail ?: everyone, n.sent),
              ).joinToString(" · "),
            )
          }
        }
      }
    }
  }
}

// ---------- access ----------

@Composable
private fun AccessSection(o: AdminOverview, vm: AdminViewModel) {
  Section(R.string.admin_section_access, R.string.admin_access_lead) {
    ChipListEditor(R.string.admin_allowed_emails, o.settings.allowedEmails, o.adminEmails, R.string.admin_email_hint, confirmRemoval = true) {
      vm.saveList("allowed_emails", it)
    }
    ChipListEditor(R.string.admin_children, o.settings.children, emptyList(), R.string.admin_name_hint) { vm.saveList("children", it) }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipListEditor(
  title: Int,
  items: List<String>,
  fixed: List<String>,
  hint: Int,
  confirmRemoval: Boolean = false,
  onChange: (List<String>) -> Unit,
) {
  var input by remember { mutableStateOf("") }
  var removing by remember { mutableStateOf<String?>(null) }
  Panel {
    Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      fixed.forEach { AssistChip(onClick = {}, enabled = false, label = { Text(it) }, trailingIcon = { Text(stringResource(R.string.admin_admin_badge), style = MaterialTheme.typography.labelSmall) }) }
      items.filter { it !in fixed }.forEach { v ->
        val remove = stringResource(R.string.admin_remove_cd, v)
        AssistChip(
          onClick = { if (confirmRemoval) removing = v else onChange(items - v) },
          label = { Text(v) },
          trailingIcon = { Text("✕", modifier = Modifier.padding(end = 4.dp)) },
          modifier = Modifier.semantics { contentDescription = remove },
        )
      }
    }
    if (items.isEmpty() && fixed.isEmpty()) Muted(stringResource(R.string.admin_none_yet))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
      OutlinedTextField(value = input, onValueChange = { input = it }, placeholder = { Text(stringResource(hint)) }, singleLine = true, modifier = Modifier.weight(1f))
      TextButton(enabled = added(items, input) != items, onClick = { onChange(added(items, input)); input = "" }) { Text(stringResource(R.string.admin_add)) }
    }
  }
  removing?.let { v ->
    AlertDialog(
      onDismissRequest = { removing = null },
      title = { Text(stringResource(R.string.admin_remove_title, v)) },
      text = { Text(stringResource(R.string.admin_remove_text)) },
      confirmButton = { TextButton(onClick = { removing = null; onChange(items - v) }) { Text(stringResource(R.string.history_delete)) } },
      dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.history_cancel)) } },
    )
  }
}

// ---------- schedule ----------

@Composable
private fun ScheduleSection(o: AdminOverview, vm: AdminViewModel) {
  val st = o.settings
  Section(R.string.admin_section_schedule, R.string.admin_schedule_lead) {
    ChipListEditor(R.string.admin_slots, st.slots, emptyList(), R.string.admin_slot_hint, onChange = {
      if (it.all(::validTime)) vm.saveList("slots", it)
    })
    // Keyed on the saved values so a reload (or a rejected edit) resets the fields.
    var start by remember(st) { mutableStateOf(st.windowStart) }
    var end by remember(st) { mutableStateOf(st.windowEnd) }
    var busy by remember(st) { mutableStateOf(st.busyIntervalMin.toString()) }
    var decay by remember(st) { mutableStateOf(st.decayHalfLifeDays.toString().removeSuffix(".0")) }
    val timesOk = validTime(start) && validTime(end)
    val busyN = busy.toIntOrNull()
    val decayN = decay.replace(',', '.').toDoubleOrNull()
    Panel {
      Text(stringResource(R.string.admin_window), style = MaterialTheme.typography.titleSmall)
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = start, onValueChange = { start = it }, label = { Text(stringResource(R.string.admin_window_start)) }, singleLine = true, isError = !validTime(start), modifier = Modifier.weight(1f))
        OutlinedTextField(value = end, onValueChange = { end = it }, label = { Text(stringResource(R.string.admin_window_end)) }, singleLine = true, isError = !validTime(end), modifier = Modifier.weight(1f))
      }
      if (!timesOk) Text(stringResource(R.string.admin_invalid_time), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
      OutlinedTextField(value = busy, onValueChange = { busy = it }, label = { Text(stringResource(R.string.admin_busy)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
      OutlinedTextField(
        value = decay, onValueChange = { decay = it }, label = { Text(stringResource(R.string.admin_decay)) },
        supportingText = { Text(stringResource(R.string.admin_decay_hint)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
      )
      Button(
        enabled = timesOk && busyN != null && decayN != null,
        onClick = {
          vm.saveSettings(buildJsonObject {
            put("window_start", JsonPrimitive(start.trim().padStart(5, '0')))
            put("window_end", JsonPrimitive(end.trim().padStart(5, '0')))
            put("busy_interval_min", JsonPrimitive(busyN))
            put("decay_half_life_days", JsonPrimitive(decayN))
          })
        },
      ) { Text(stringResource(R.string.admin_save_schedule)) }
    }
  }
}

// ---------- server ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServerSection(o: AdminOverview) {
  Section(R.string.admin_section_server, null) {
    Panel {
      FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(
          o.stats.posts.toString() to R.string.admin_stat_posts,
          o.stats.shown.toString() to R.string.admin_stat_shown,
          o.stats.pinned.toString() to R.string.admin_stat_pinned,
          formatBytes(o.stats.dataBytes) to R.string.admin_stat_data,
        ).forEach { (v, l) ->
          Column {
            Text(v, style = MaterialTheme.typography.headlineSmall)
            Muted(stringResource(l))
          }
        }
      }
      if (o.stats.bySender.isNotEmpty()) Muted(o.stats.bySender.joinToString(" · ") { "${it.sender} : ${it.n}" })
      parseInstant(o.stats.startedAt)?.let { Muted(stringResource(R.string.admin_started, formatInstant(it))) }
    }
  }
}

// ---------- log ----------

@Composable
private fun LogSection(o: AdminOverview, state: AdminState, vm: AdminViewModel) {
  Section(R.string.admin_section_log, R.string.admin_log_lead) {
    when {
      !o.logAvailable -> Muted(stringResource(R.string.admin_log_unavailable))
      !o.logReadable -> Text(stringResource(R.string.admin_log_unreadable), color = MaterialTheme.colorScheme.error)
      else -> Panel {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(selected = !state.logOnlyFrame, onClick = { vm.loadLog(false) }, label = { Text(stringResource(R.string.admin_log_all)) })
          FilterChip(selected = state.logOnlyFrame, onClick = { vm.loadLog(true) }, label = { Text(stringResource(R.string.admin_log_frame)) })
        }
        LaunchedEffect(Unit) { if (state.log == null) vm.loadLog() }
        val rows = state.log
        when {
          rows == null -> Muted(stringResource(R.string.admin_log_load))
          rows.isEmpty() -> Muted(stringResource(R.string.admin_log_empty))
          else -> rows.forEach { r ->
            Column {
              Text("${r.method} ${r.uri}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
              val bad = (r.status ?: 0) >= 400
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${r.status}", style = MaterialTheme.typography.labelMedium, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                Muted(
                  listOfNotNull(
                    r.ts?.let { formatInstant(Instant.ofEpochSecond(it.toLong())) },
                    "${r.ms} ms",
                    r.ua.ifBlank { r.ip },
                  ).joinToString(" · "),
                )
              }
            }
          }
        }
      }
    }
  }
}
