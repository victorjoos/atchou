package be.lasarriette.atchou

import android.app.Application
import be.lasarriette.atchou.data.ApiClient
import be.lasarriette.atchou.data.Outbox
import be.lasarriette.atchou.data.Settings
import be.lasarriette.atchou.push.registerPushToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class AtchouApp : Application() {
  lateinit var settings: Settings
  lateinit var api: ApiClient
  lateinit var outbox: Outbox

  private val _loginRequired = MutableStateFlow(false)
  val loginRequired: StateFlow<Boolean> = _loginRequired

  fun requireLogin() {
    settings.sessionToken = null
    _loginRequired.value = true
  }

  fun loginDone(token: String) {
    settings.sessionToken = token
    _loginRequired.value = false
    registerPushToken(this)
  }

  override fun onCreate() {
    super.onCreate()
    settings = Settings(this)
    outbox = Outbox(this)
    api = ApiClient({ settings.serverUrl }, { settings.sessionToken }, ::requireLogin)
    if (settings.sessionToken != null) registerPushToken(this)
  }
}
