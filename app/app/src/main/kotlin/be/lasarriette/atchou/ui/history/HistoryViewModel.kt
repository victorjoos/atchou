package be.lasarriette.atchou.ui.history

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import be.lasarriette.atchou.AtchouApp
import be.lasarriette.atchou.data.FrameStatus
import be.lasarriette.atchou.data.Post
import be.lasarriette.atchou.data.Schedule
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FramePage(val posts: List<Post> = emptyList(), val schedule: Schedule = Schedule())

data class HistoryState(
  val posts: List<Post> = emptyList(),
  val schedule: Schedule = Schedule(),
  /** Posts and schedule of every frame, so neighbouring pages can show while swiping. */
  val pages: Map<Int, FramePage> = emptyMap(),
  val frames: List<FrameStatus> = emptyList(),
  /** Frame whose posts, schedule and status are shown; null only while loading or with no frame. */
  val selectedFrame: Int? = null,
  val loading: Boolean = false,
  val error: String? = null,
) {
  /** This state as seen by one frame's page. */
  fun forFrame(id: Int?): HistoryState {
    val page = pages[id] ?: return copy(posts = emptyList(), schedule = Schedule(), selectedFrame = id)
    return copy(posts = page.posts, schedule = page.schedule, selectedFrame = id)
  }
}

class HistoryViewModel(app: Application) : AndroidViewModel(app) {
  private val atchou = app as AtchouApp
  private val _state = MutableStateFlow(HistoryState())
  val state: StateFlow<HistoryState> = _state

  var serverUrl: String
    get() = atchou.settings.serverUrl
    set(value) {
      atchou.settings.serverUrl = value
      refresh()
    }

  val pending = atchou.outbox.pending

  private val _admin = MutableStateFlow(false)
  /** Whether to offer the admin page; stays false until the server confirms. */
  val admin: StateFlow<Boolean> = _admin

  fun checkAdmin() {
    viewModelScope.launch { _admin.value = atchou.api.isAdmin() }
  }

  fun url(path: String) = atchou.api.url(path)

  fun authHeader() = atchou.api.authHeader()

  fun selectFrame(id: Int) {
    atchou.settings.historyFrame = id
    _state.update { it.copy(selectedFrame = id) }
  }

  fun refresh() {
    viewModelScope.launch {
      _state.update { it.copy(loading = true, error = null) }
      try {
        val frames = runCatching { atchou.api.frameStatus() }.getOrDefault(emptyList())
        // A remembered frame that is gone falls back to the first one.
        val chosen = atchou.settings.historyFrame.takeIf { id -> frames.any { it.id == id } } ?: frames.firstOrNull()?.id
        // With a single frame the server needs no filter.
        val pages = (frames.map { it.id }.ifEmpty { listOf(null) }).associate { id ->
          val filter = id.takeIf { frames.size > 1 }
          (id ?: 0) to FramePage(atchou.api.listPosts(filter), runCatching { atchou.api.schedule(frame = filter) }.getOrDefault(Schedule()))
        }
        _state.update { it.copy(pages = pages, frames = frames, selectedFrame = chosen, loading = false) }
      } catch (e: Exception) {
        _state.update { it.copy(loading = false, error = e.message ?: e.javaClass.simpleName) }
      }
    }
  }

  fun delete(post: Post) {
    viewModelScope.launch {
      try {
        atchou.api.deletePost(post.id)
        refresh()
      } catch (e: Exception) {
        _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
      }
    }
  }
}
