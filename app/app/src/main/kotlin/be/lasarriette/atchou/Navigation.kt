package be.lasarriette.atchou

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import be.lasarriette.atchou.ui.camera.CameraScreen
import be.lasarriette.atchou.ui.crop.CropScreen
import be.lasarriette.atchou.ui.detail.OverlayEditScreen
import be.lasarriette.atchou.ui.detail.PostDetailScreen
import be.lasarriette.atchou.ui.history.HistoryScreen
import be.lasarriette.atchou.ui.send.SendScreen

@Composable
fun MainNavigation() {
  val backStack = rememberNavBackStack(Camera)

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    // Per-entry ViewModels so every new post starts with a fresh send state.
    entryDecorators = listOf(
      rememberSaveableStateHolderNavEntryDecorator(),
      rememberViewModelStoreNavEntryDecorator(),
    ),
    entryProvider =
      entryProvider {
        entry<Camera> {
          CameraScreen(
            onImage = { uri, drawing -> backStack.add(if (drawing) Send(uri, true) else Crop(uri)) },
            onHistory = { backStack.add(History) },
          )
        }
        entry<History> {
          HistoryScreen(onNewPost = { backStack.removeLastOrNull() }, onOpen = { backStack.add(PostDetail(it)) })
        }
        entry<PostDetail> { key ->
          PostDetailScreen(id = key.id, onBack = { backStack.removeLastOrNull() }, onEditDrawing = { backStack.add(OverlayEdit(key.id)) })
        }
        entry<OverlayEdit> { key -> OverlayEditScreen(id = key.id, onBack = { backStack.removeLastOrNull() }) }
        entry<Crop> { key ->
          CropScreen(
            uri = key.uri,
            onBack = { backStack.removeLastOrNull() },
            onNext = { rotate, crop, overlay -> backStack.add(Send(key.uri, false, rotate, crop, overlay)) },
          )
        }
        entry<Send> { key ->
          SendScreen(
            uri = key.uri,
            drawing = key.drawing,
            rotate = key.rotate,
            crop = key.crop,
            overlay = key.overlay,
            onBack = { backStack.removeLastOrNull() },
            onDone = {
              // Back to the camera (dropping the crop and send screens), then show the history above it.
              while (backStack.size > 1) backStack.removeLastOrNull()
              backStack.add(History)
            },
          )
        }
      },
  )
}
