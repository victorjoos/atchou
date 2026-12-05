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

data class HistoryState(
  val posts: List<Post> = emptyList(),
  val schedule: Schedule = Schedule(),
  val frames: List<FrameStatus> = emptyList(),
  /** Frame whose posts and schedule are shown; null means every frame. */
  val selectedFrame: Int? = null,
  val loading: Boolean = false,
  val error: String? = null,
)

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

  fun url(path: String) = atchou.api.url(path)

  fun authHeader() = atchou.api.authHeader()

  fun selectFrame(id: Int?) {
    atchou.settings.historyFrame = id ?: -1
    _state.update { it.copy(selectedFrame = id) }
    refresh()
  }

  fun refresh() {
    viewModelScope.launch {
      _state.update { it.copy(loading = true, error = null) }
      try {
        val frames = runCatching { atchou.api.frameStatus() }.getOrDefault(emptyList())
        // A remembered frame that is gone, or a single frame, means no filter.
        val saved = atchou.settings.historyFrame.takeIf { id -> frames.size > 1 && frames.any { it.id == id } }
        val posts = atchou.api.listPosts(saved)
        val schedule = runCatching { atchou.api.schedule(frame = saved) }.getOrDefault(Schedule())
        _state.update { it.copy(posts = posts, schedule = schedule, frames = frames, selectedFrame = saved, loading = false) }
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
