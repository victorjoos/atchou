package be.lasarriette.atchou.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import be.lasarriette.atchou.AtchouApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Posts that could not be sent (no connection): kept on the phone and uploaded by WorkManager once online. */
class Outbox(private val context: Context) {
  private val dir = File(context.filesDir, "outbox").apply { mkdirs() }
  private val _pending = MutableStateFlow(count())
  val pending: StateFlow<Int> = _pending

  private fun count() = dir.listFiles { f -> f.extension == "json" }?.size ?: 0

  fun enqueue(image: ByteArray, options: PostOptions) {
    val id = UUID.randomUUID().toString()
    File(dir, "$id.jpg").writeBytes(image)
    File(dir, "$id.json").writeText(Json.encodeToString(options))
    _pending.value = count()
    val request = OneTimeWorkRequestBuilder<UploadWorker>()
      .setInputData(workDataOf("id" to id))
      .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
      .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
      .build()
    WorkManager.getInstance(context).enqueueUniqueWork("outbox-$id", ExistingWorkPolicy.KEEP, request)
  }

  fun load(id: String): Pair<ByteArray, PostOptions>? = runCatching {
    File(dir, "$id.jpg").readBytes() to Json.decodeFromString<PostOptions>(File(dir, "$id.json").readText())
  }.getOrNull()

  fun remove(id: String) {
    File(dir, "$id.jpg").delete()
    File(dir, "$id.json").delete()
    _pending.value = count()
  }
}

class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  override suspend fun doWork(): Result {
    val app = applicationContext as AtchouApp
    val id = inputData.getString("id") ?: return Result.failure()
    val (image, options) = app.outbox.load(id) ?: return Result.success().also { app.outbox.remove(id) }
    return try {
      app.api.createPost(image, options)
      app.outbox.remove(id)
      Result.success()
    } catch (e: HttpException) {
      if (e.permanent) { app.outbox.remove(id); Result.failure() } else Result.retry()
    } catch (e: IOException) {
      Result.retry()
    }
  }
}
