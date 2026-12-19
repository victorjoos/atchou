package be.lasarriette.atchou.ui.admin

import java.time.LocalTime

/** [items] with [value] added, or removed when already present. */
fun toggled(items: List<String>, value: String): List<String> = if (value in items) items - value else items + value

/** [items] with [raw] (trimmed) appended unless blank or already there. */
fun added(items: List<String>, raw: String): List<String> {
  val v = raw.trim()
  return if (v.isEmpty() || v in items) items else items + v
}

fun validTime(s: String): Boolean = runCatching { LocalTime.parse(s.trim().padStart(5, '0')) }.isSuccess

fun formatBytes(bytes: Long): String = when {
  bytes >= 1_000_000 -> "%.1f Mo".format(bytes / 1e6)
  bytes >= 1_000 -> "%.0f ko".format(bytes / 1e3)
  else -> "$bytes o"
}
