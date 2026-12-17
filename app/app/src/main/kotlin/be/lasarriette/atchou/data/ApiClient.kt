package be.lasarriette.atchou.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

@Serializable
data class Post(
  val id: Int,
  val author: String = "",
  val sender: String = "",
  @SerialName("created_at") val createdAt: String = "",
  @SerialName("show_on") val showOn: String? = null,
  val pinned: Boolean = false,
  @SerialName("exclude_from_rotation") val excludeFromRotation: Boolean = false,
  @SerialName("show_author") val showAuthor: Boolean = false,
  @SerialName("image_url") val imageUrl: String,
  val overlay: List<OverlayItem> = emptyList(),
  val params: PostParams = PostParams(),
  /** Frames that have this post; null means every frame. */
  val frames: List<Int>? = null,
) {
  val isDrawing get() = params.mode == "drawing"

  /** Changes when the drawing or label does, so cached thumbnails are not stale. */
  val imageVersion get() = "$overlay$author$showAuthor".hashCode()
}

@Serializable
data class PostParams(val mode: String = "dither")

/** Fields that can be edited after posting; only the non-null ones are sent. */
data class PostEdit(
  val author: String? = null,
  val showAuthor: Boolean? = null,
  val pinned: Boolean? = null,
  val excludeFromRotation: Boolean? = null,
  /** "" clears the date. */
  val showOn: String? = null,
  val overlay: List<OverlayItem>? = null,
)

@Serializable
data class FrameStatus(
  val id: Int = 0,
  val name: String = "",
  @SerialName("last_seen") val lastSeen: String? = null,
  @SerialName("battery_pct") val batteryPct: Double? = null,
  val online: Boolean = true,
)

@Serializable
data class ScheduleItem(val at: String, @SerialName("post_id") val postId: Int, val kind: String = "rotation")

@Serializable
data class Schedule(val current: Int? = null, val items: List<ScheduleItem> = emptyList())

@Serializable
data class PostOptions(
  val author: String = "",
  val sender: String = "",
  val showAuthor: Boolean = false,
  val showOn: String? = null,
  val pinned: Boolean = false,
  val excludeFromRotation: Boolean = false,
  val mode: String = "dither",
  val rotate: Int = 0,
  val brightness: Float = 1f,
  val contrast: Float = 1f,
  /** Normalized "x,y,w,h" in the rotated image, or null for the automatic centered crop. */
  val crop: String? = null,
  /** Drawing JSON (see [Overlay]) in panel pixels, drawn by the server on top of the picture. */
  val overlay: String = "[]",
  /** Frame ids to send to; null means all the frames the user may see. */
  val frames: List<Int>? = null,
)

@Serializable
data class Frame(val id: Int, val name: String)

@Serializable
data class AuthConfig(
  @SerialName("auth_required") val authRequired: Boolean = false,
  @SerialName("google_client_id") val googleClientId: String? = null,
)

@Serializable
data class LoginResult(val token: String, val email: String = "", val name: String = "")

@Serializable
data class AppRelease(val versionCode: Long, val versionName: String, val sha256: String, val url: String)

/** A non-2xx answer; 4xx errors (other than auth, timeout and rate limit) will fail again if retried. */
class HttpException(val code: Int) : IOException("HTTP $code") {
  val permanent get() = code in 400..499 && code !in listOf(401, 408, 429)
}

class LoginRejectedException : IOException("compte non autorisé")

class ApiClient(
  private val baseUrl: () -> String,
  private val token: () -> String? = { null },
  private val onUnauthorized: () -> Unit = {},
) {
  private val json = Json { ignoreUnknownKeys = true }
  private val http = OkHttpClient.Builder()
    .callTimeout(60, TimeUnit.SECONDS)
    .addInterceptor { chain ->
      val request = chain.request().newBuilder().apply { authHeader()?.let { header("Authorization", it) } }.build()
      chain.proceed(request).also { if (it.code == 401 && request.url.encodedPath != "/auth/google") onUnauthorized() }
    }
    .build()

  fun url(path: String) = baseUrl() + path

  fun authHeader(): String? = token()?.let { "Bearer $it" }

  suspend fun authConfig(): AuthConfig = withContext(Dispatchers.IO) {
    execute(Request.Builder().url(url("/auth/config")).build()).use { json.decodeFromString(it.body!!.string()) }
  }

  /** Latest published APK, or null when the server has none. */
  suspend fun latestApp(): AppRelease? = withContext(Dispatchers.IO) {
    http.newCall(Request.Builder().url(url("/api/app/latest")).build()).execute().use {
      if (it.code == 404) null
      else if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
      else json.decodeFromString<AppRelease>(it.body!!.string())
    }
  }

  suspend fun download(path: String, target: java.io.File) = withContext(Dispatchers.IO) {
    execute(Request.Builder().url(url(path)).build()).use { r ->
      target.outputStream().use { r.body!!.byteStream().copyTo(it) }
    }
  }

  suspend fun loginGoogle(idToken: String): LoginResult = withContext(Dispatchers.IO) {
    val body = """{"id_token":"$idToken"}""".toRequestBody("application/json".toMediaType())
    val response = http.newCall(Request.Builder().url(url("/auth/google")).post(body).build()).execute()
    response.use {
      if (it.code == 403) throw LoginRejectedException()
      if (!it.isSuccessful) throw HttpException(it.code)
      json.decodeFromString<LoginResult>(it.body!!.string())
    }
  }

  private fun execute(request: Request): okhttp3.Response {
    val response = http.newCall(request).execute()
    if (!response.isSuccessful) {
      val code = response.code
      response.close()
      throw HttpException(code)
    }
    return response
  }

  private fun form(image: ByteArray, o: PostOptions, withPostFields: Boolean): MultipartBody {
    val b = MultipartBody.Builder().setType(MultipartBody.FORM)
      .addFormDataPart("image", "image.jpg", image.toRequestBody("image/jpeg".toMediaType()))
      .addFormDataPart("author", o.author)
      .addFormDataPart("show_author", o.showAuthor.toString())
      .addFormDataPart("mode", o.mode)
      .addFormDataPart("rotate", o.rotate.toString())
      .addFormDataPart("brightness", o.brightness.toString())
      .addFormDataPart("contrast", o.contrast.toString())
      .addFormDataPart("overlay", o.overlay)
    o.crop?.let { b.addFormDataPart("crop", it) }
    if (withPostFields) {
      b.addFormDataPart("sender", o.sender)
        .addFormDataPart("pinned", o.pinned.toString())
        .addFormDataPart("exclude_from_rotation", o.excludeFromRotation.toString())
      o.showOn?.let { b.addFormDataPart("show_on", it) }
      o.frames?.let { b.addFormDataPart("frames", it.joinToString(",", "[", "]")) }
    }
    return b.build()
  }

  suspend fun listPosts(frame: Int? = null): List<Post> = withContext(Dispatchers.IO) {
    execute(Request.Builder().url(url(if (frame != null) "/posts?frame=$frame" else "/posts")).build()).use {
      json.decodeFromString(it.body!!.string())
    }
  }

  suspend fun getPost(id: Int): Post = withContext(Dispatchers.IO) {
    execute(Request.Builder().url(url("/posts/$id")).build()).use { json.decodeFromString(it.body!!.string()) }
  }

  suspend fun updatePost(id: Int, e: PostEdit): Post = withContext(Dispatchers.IO) {
    val body = kotlinx.serialization.json.buildJsonObject {
      e.author?.let { put("author", kotlinx.serialization.json.JsonPrimitive(it)) }
      e.showAuthor?.let { put("show_author", kotlinx.serialization.json.JsonPrimitive(it)) }
      e.pinned?.let { put("pinned", kotlinx.serialization.json.JsonPrimitive(it)) }
      e.excludeFromRotation?.let { put("exclude_from_rotation", kotlinx.serialization.json.JsonPrimitive(it)) }
      e.showOn?.let { put("show_on", if (it.isEmpty()) kotlinx.serialization.json.JsonNull else kotlinx.serialization.json.JsonPrimitive(it)) }
      e.overlay?.let { put("overlay", json.parseToJsonElement(Overlay.encode(it))) }
    }.toString().toRequestBody("application/json".toMediaType())
    execute(Request.Builder().url(url("/posts/$id")).patch(body).build()).use { json.decodeFromString(it.body!!.string()) }
  }

  suspend fun schedule(days: Int = 7, frame: Int? = null): Schedule = withContext(Dispatchers.IO) {
    execute(Request.Builder().url(url("/schedule?days=$days" + (frame?.let { "&frame=$it" } ?: ""))).build()).use { json.decodeFromString(it.body!!.string()) }
  }

  suspend fun frameStatus(): List<FrameStatus> = withContext(Dispatchers.IO) {
    execute(Request.Builder().url(url("/frame-status")).build()).use { json.decodeFromString(it.body!!.string()) }
  }

  suspend fun frames(): List<Frame> = withContext(Dispatchers.IO) {
    execute(Request.Builder().url(url("/frames")).build()).use {
      json.decodeFromString(it.body!!.string())
    }
  }

  suspend fun authors(): List<String> = withContext(Dispatchers.IO) {
    execute(Request.Builder().url(url("/authors")).build()).use {
      json.decodeFromString(it.body!!.string())
    }
  }

  suspend fun preview(image: ByteArray, o: PostOptions): ByteArray = withContext(Dispatchers.IO) {
    val req = Request.Builder().url(url("/preview")).post(form(image, o, false)).build()
    execute(req).use { it.body!!.bytes() }
  }

  suspend fun createPost(image: ByteArray, o: PostOptions): Post = withContext(Dispatchers.IO) {
    val req = Request.Builder().url(url("/posts")).post(form(image, o, true)).build()
    execute(req).use { json.decodeFromString(it.body!!.string()) }
  }

  suspend fun registerPushToken(token: String) = withContext(Dispatchers.IO) {
    val body = """{"token":"$token"}""".toRequestBody("application/json".toMediaType())
    execute(Request.Builder().url(url("/push/token")).put(body).build()).close()
  }

  /** Removes the post from [frame] only; null removes it from every frame the user sees. */
  suspend fun deletePost(id: Int, frame: Int? = null) = withContext(Dispatchers.IO) {
    execute(Request.Builder().url(url("/posts/$id" + (frame?.let { "?frame=$it" } ?: ""))).delete().build()).close()
  }
}
