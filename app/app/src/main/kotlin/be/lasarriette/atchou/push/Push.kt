package be.lasarriette.atchou.push

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import be.lasarriette.atchou.AtchouApp
import be.lasarriette.atchou.MainActivity
import be.lasarriette.atchou.R
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val CHANNEL_ID = "server"

/** Sends this device's FCM token to the server for the signed-in user. A no-op when Firebase isn't configured in this build. */
fun registerPushToken(app: AtchouApp) {
  if (FirebaseApp.getApps(app).isEmpty()) return
  FirebaseMessaging.getInstance().token.addOnSuccessListener { token -> sendPushToken(app, token) }
}

internal fun sendPushToken(app: AtchouApp, token: String) {
  CoroutineScope(Dispatchers.IO).launch { runCatching { app.api.registerPushToken(token) } }
}

class AtchouMessagingService : FirebaseMessagingService() {
  override fun onNewToken(token: String) {
    sendPushToken(application as AtchouApp, token)
  }

  /** Only reached in the foreground (or for data messages); the system shows notification messages itself otherwise. */
  override fun onMessageReceived(message: RemoteMessage) {
    val n = message.notification ?: return
    if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
    val manager = getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL_ID, getString(R.string.push_channel), NotificationManager.IMPORTANCE_DEFAULT),
    )
    val open = PendingIntent.getActivity(
      this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
      PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    manager.notify(
      System.currentTimeMillis().toInt(),
      NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(R.mipmap.ic_launcher)
        .setContentTitle(n.title)
        .setContentText(n.body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(n.body))
        .setContentIntent(open)
        .setAutoCancel(true)
        .build(),
    )
  }
}
