package be.lasarriette.atchou.ui.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import be.lasarriette.atchou.AtchouApp
import be.lasarriette.atchou.R
import be.lasarriette.atchou.data.AppRelease
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Checks the server for a newer APK on start and offers to download and install it. */
@Composable
fun UpdatePrompt() {
  val context = LocalContext.current
  val app = context.applicationContext as AtchouApp
  val scope = rememberCoroutineScope()
  var release by remember { mutableStateOf<AppRelease?>(null) }
  var busy by remember { mutableStateOf(false) }

  LaunchedEffect(Unit) {
    release = runCatching { app.api.latestApp() }.getOrNull()
      ?.takeIf { it.versionCode > installedVersionCode(context) }
  }

  val r = release ?: return
  AlertDialog(
    onDismissRequest = { if (!busy) release = null },
    title = { Text(stringResource(R.string.update_title)) },
    text = { Text(if (busy) stringResource(R.string.update_downloading) else stringResource(R.string.update_text, r.versionName)) },
    confirmButton = {
      TextButton(enabled = !busy, onClick = {
        if (!context.packageManager.canRequestPackageInstalls()) {
          Toast.makeText(context, R.string.update_allow, Toast.LENGTH_LONG).show()
          context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
          )
          return@TextButton
        }
        busy = true
        scope.launch {
          val ok = runCatching { downloadAndInstall(context, app, r) }.isSuccess
          busy = false
          if (ok) release = null else Toast.makeText(context, R.string.update_failed, Toast.LENGTH_LONG).show()
        }
      }) { Text(stringResource(R.string.update_install)) }
    },
    dismissButton = { TextButton(enabled = !busy, onClick = { release = null }) { Text(stringResource(R.string.update_later)) } },
  )
}

private fun installedVersionCode(context: Context): Long =
  context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

private suspend fun downloadAndInstall(context: Context, app: AtchouApp, r: AppRelease) {
  val file = File(context.cacheDir, "updates").apply { mkdirs() }.resolve("atchou.apk")
  app.api.download(r.url, file)
  val sha = withContext(Dispatchers.IO) {
    val md = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { s -> val buf = ByteArray(8192); while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
    md.digest().joinToString("") { "%02x".format(it) }
  }
  if (!sha.equals(r.sha256, ignoreCase = true)) {
    file.delete()
    error("sha256 mismatch")
  }
  val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
  context.startActivity(
    Intent(Intent.ACTION_VIEW)
      .setDataAndType(uri, "application/vnd.android.package-archive")
      .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
  )
}
