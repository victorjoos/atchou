package be.lasarriette.atchou.ui.admin

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import be.lasarriette.atchou.AtchouApp
import be.lasarriette.atchou.data.AdminNotification
import be.lasarriette.atchou.data.AdminOverview
import be.lasarriette.atchou.data.HttpException
import be.lasarriette.atchou.data.LogEntry
import be.lasarriette.atchou.data.NewDeviceResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

data class AdminState(
  val overview: AdminOverview? = null,
  val notifications: List<AdminNotification> = emptyList(),
  val log: List<LogEntry>? = null,
  val logOnlyFrame: Boolean = true,
  val loading: Boolean = true,
  val error: String? = null,
  /** Shown once after a frame is created; the token is never available again. */
  val newDevice: NewDeviceResult? = null,
  val notificationResult: NotificationOutcome? = null,
)

data class NotificationOutcome(val sent: Int, val failed: Int)

class AdminViewModel(app: Application) : AndroidViewModel(app) {
  private val atchou = app as AtchouApp
  private val _state = MutableStateFlow(AdminState())
  val state: StateFlow<AdminState> = _state

  init { refresh() }

  private fun message(e: Exception) = when {
    e is HttpException && e.code == 403 -> "Réservé aux administrateurs."
    e is HttpException && e.code == 422 -> "Valeur refusée par le serveur."
    else -> e.message ?: e.javaClass.simpleName
  }

  /** Runs [block], reporting failures in [AdminState.error] and reloading the overview on success. */
  private fun act(reload: Boolean = true, block: suspend () -> Unit) {
    viewModelScope.launch {
      _state.update { it.copy(error = null) }
      try {
        block()
        if (reload) load()
      } catch (e: Exception) {
        _state.update { it.copy(error = message(e), loading = false) }
      }
    }
  }

  private suspend fun load() {
    val overview = atchou.api.adminOverview()
    val notifications = if (overview.pushEnabled) runCatching { atchou.api.adminNotifications() }.getOrDefault(emptyList()) else emptyList()
    _state.update { it.copy(overview = overview, notifications = notifications, loading = false) }
  }

  fun refresh() {
    _state.update { it.copy(loading = true) }
    act { load() }
    if (_state.value.log != null) loadLog(_state.value.logOnlyFrame)
  }

  fun saveSettings(patch: JsonObject) = act { atchou.api.updateAdminSettings(patch) }

  fun saveList(key: String, items: List<String>) =
    saveSettings(buildJsonObject { put(key, JsonArray(items.map(::JsonPrimitive))) })

  fun addDevice(name: String) = act {
    val device = atchou.api.addDevice(name.trim())
    _state.update { it.copy(newDevice = device) }
  }

  fun dismissToken() = _state.update { it.copy(newDevice = null) }

  fun revokeDevice(id: Int) = act { atchou.api.revokeDevice(id) }

  /** Optimistic: the chips already show the new selection, so a failure just reloads the truth. */
  fun setDeviceUsers(id: Int, emails: List<String>) {
    _state.update { s ->
      s.copy(overview = s.overview?.copy(devices = s.overview.devices.map { if (it.id == id) it.copy(users = emails) else it }))
    }
    viewModelScope.launch {
      try {
        atchou.api.setDeviceUsers(id, emails)
      } catch (e: Exception) {
        _state.update { it.copy(error = message(e)) }
        runCatching { load() }
      }
    }
  }

  fun send(title: String, text: String, email: String?) = act {
    val r = atchou.api.sendNotification(title.trim(), text.trim(), email)
    _state.update { it.copy(notificationResult = NotificationOutcome(r.sent, r.failed)) }
  }

  fun clearNotificationResult() = _state.update { it.copy(notificationResult = null) }

  fun loadLog(onlyFrame: Boolean = _state.value.logOnlyFrame) {
    _state.update { it.copy(logOnlyFrame = onlyFrame, log = null) }
    act(reload = false) {
      val rows = atchou.api.adminLog(only = if (onlyFrame) "/frame" else "")
      _state.update { it.copy(log = rows) }
    }
  }
}
