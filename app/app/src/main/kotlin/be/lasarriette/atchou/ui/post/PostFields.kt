package be.lasarriette.atchou.ui.post

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import be.lasarriette.atchou.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** The fields shared by the new-post screen and the edit screen. [showOn] is an ISO date, optionally followed by `THH:MM`; null follows the default schedule. */
@Composable
fun PostFields(
  author: String,
  onAuthor: (String) -> Unit,
  authors: List<String>,
  showAuthor: Boolean,
  onShowAuthor: (Boolean) -> Unit,
  pinned: Boolean,
  onPinned: (Boolean) -> Unit,
  excluded: Boolean,
  onExcluded: (Boolean) -> Unit,
  showOn: String?,
  onShowOn: (String?) -> Unit,
  extra: @Composable () -> Unit = {},
  allowAuthor: Boolean = true,
) {
  var pickingDate by remember { mutableStateOf(false) }
  var pickingTime by remember { mutableStateOf(false) }
  val day = showOn?.take(10)
  val time = showOn?.substringAfter('T', "")?.takeIf { it.isNotEmpty() }

  if (allowAuthor) {
    OutlinedTextField(
      value = author,
      onValueChange = onAuthor,
      label = { Text(stringResource(R.string.send_author)) },
      singleLine = true,
      modifier = Modifier.fillMaxWidth(),
    )
    if (authors.isNotEmpty()) {
      Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        authors.forEach { name -> FilterChip(selected = author == name, onClick = { onAuthor(name) }, label = { Text(name) }) }
      }
    }
    if (author.isNotBlank()) SwitchRow(stringResource(R.string.send_show_author), showAuthor, onShowAuthor)
  }

  val summary = when {
    time != null -> stringResource(R.string.send_when_time, prettyDay(day), time)
    day != null -> stringResource(R.string.send_when_day, prettyDay(day))
    else -> stringResource(R.string.send_when_default)
  }
  var open by remember { mutableStateOf(pinned || excluded || showOn != null) }
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(summary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    TextButton(onClick = { open = !open }) { Text(stringResource(if (open) R.string.send_options_hide else R.string.send_options)) }
  }
  if (open) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(stringResource(R.string.send_show_on), modifier = Modifier.weight(1f))
      OutlinedButton(onClick = { pickingDate = true }) { Text(if (day != null) prettyDay(day) else stringResource(R.string.send_show_on_today)) }
      if (showOn != null) TextButton(onClick = { onShowOn(null) }) { Text(stringResource(R.string.send_show_on_clear)) }
    }
    if (day != null) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.send_show_at), modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { pickingTime = true }) { Text(time ?: stringResource(R.string.send_show_at_split)) }
        if (time != null) TextButton(onClick = { onShowOn(day) }) { Text(stringResource(R.string.send_show_on_clear)) }
      }
    }
    SwitchRow(stringResource(R.string.send_pinned), pinned, onPinned)
    SwitchRow(stringResource(R.string.send_exclude), excluded, onExcluded)
    extra()
  }
  if (pickingTime) {
    TimeDialog(time) { picked ->
      pickingTime = false
      if (picked != null) onShowOn("${day}T$picked")
    }
  }
  if (pickingDate) {
    DateDialog(day) { picked ->
      pickingDate = false
      if (picked != null) onShowOn(if (time != null) "${picked}T$time" else picked)
    }
  }
}

@Composable
private fun prettyDay(iso: String?): String =
  runCatching { LocalDate.parse(iso).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault())) }.getOrDefault(iso.orEmpty())

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
  Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(label, modifier = Modifier.weight(1f))
    Switch(checked = checked, onCheckedChange = onChange)
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateDialog(current: String?, onPicked: (String?) -> Unit) {
  val initial = current?.let { runCatching { LocalDate.parse(it).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull() }
  val pickerState = rememberDatePickerState(initialSelectedDateMillis = initial)
  DatePickerDialog(
    onDismissRequest = { onPicked(null) },
    confirmButton = {
      TextButton(onClick = {
        onPicked(pickerState.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString() })
      }) { Text(stringResource(android.R.string.ok)) }
    },
    dismissButton = { TextButton(onClick = { onPicked(null) }) { Text(stringResource(android.R.string.cancel)) } },
  ) { DatePicker(state = pickerState) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(current: String?, onPicked: (String?) -> Unit) {
  val parts = current?.split(":")
  val state = rememberTimePickerState(parts?.getOrNull(0)?.toIntOrNull() ?: 12, parts?.getOrNull(1)?.toIntOrNull() ?: 0, true)
  AlertDialog(
    onDismissRequest = { onPicked(null) },
    text = { TimePicker(state = state) },
    confirmButton = {
      TextButton(onClick = { onPicked("%02d:%02d".format(state.hour, state.minute)) }) { Text(stringResource(android.R.string.ok)) }
    },
    dismissButton = { TextButton(onClick = { onPicked(null) }) { Text(stringResource(android.R.string.cancel)) } },
  )
}
