package be.lasarriette.atchou.ui.post

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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

/** The fields shared by the new-post screen and the edit screen. [showOn] is an ISO date, null for "next free slot". */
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
) {
  var pickingDate by remember { mutableStateOf(false) }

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
  SwitchRow(stringResource(R.string.send_show_author), showAuthor, onShowAuthor)
  SwitchRow(stringResource(R.string.send_pinned), pinned, onPinned)
  SwitchRow(stringResource(R.string.send_exclude), excluded, onExcluded)
  Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(stringResource(R.string.send_show_on), modifier = Modifier.weight(1f))
    OutlinedButton(onClick = { pickingDate = true }) { Text(showOn ?: stringResource(R.string.send_show_on_today)) }
    if (showOn != null) TextButton(onClick = { onShowOn(null) }) { Text(stringResource(R.string.send_show_on_clear)) }
  }
  if (pickingDate) {
    DateDialog(showOn) { picked ->
      pickingDate = false
      if (picked != null) onShowOn(picked)
    }
  }
}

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
