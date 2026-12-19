package be.lasarriette.atchou

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import be.lasarriette.atchou.ui.admin.AdminScreen
import be.lasarriette.atchou.ui.camera.CameraScreen
import be.lasarriette.atchou.ui.crop.CropScreen
import be.lasarriette.atchou.ui.detail.OverlayEditScreen
import be.lasarriette.atchou.ui.detail.PostDetailScreen
import be.lasarriette.atchou.ui.history.HistoryScreen
import be.lasarriette.atchou.ui.send.SendScreen

@Composable
fun MainNavigation(shared: List<Uri> = emptyList(), onSharedHandled: () -> Unit = {}) {
  val backStack = rememberNavBackStack(Camera)
  val context = LocalContext.current

  // Shared images are copied first: the sender's read permission only lasts while this activity is alive.
  LaunchedEffect(shared) {
    if (shared.isEmpty()) return@LaunchedEffect
    val copies = withContext(Dispatchers.IO) {
      val dir = File(context.cacheDir, "shared").apply { mkdirs() }
      shared.take(10).mapIndexedNotNull { i, uri ->
        runCatching {
          val file = File(dir, "${System.nanoTime()}_$i.img")
          context.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
          file.toUri().toString()
        }.getOrNull()
      }
    }
    onSharedHandled()
    if (copies.isNotEmpty()) {
      while (backStack.size > 1) backStack.removeLastOrNull()
      backStack.add(Crop(copies.first(), copies.drop(1)))
    }
  }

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
            onImage = { uri, drawing -> backStack.add(Crop(uri, drawing = drawing)) },
            onGallery = { uris -> backStack.add(Crop(uris.first(), uris.drop(1))) },
            onHistory = { backStack.add(History) },
          )
        }
        entry<History> {
          HistoryScreen(onNewPost = { backStack.removeLastOrNull() }, onOpen = { backStack.add(PostDetail(it)) }, onAdmin = { backStack.add(Admin) })
        }
        entry<Admin> { AdminScreen(onBack = { backStack.removeLastOrNull() }) }
        entry<PostDetail> { key ->
          PostDetailScreen(id = key.id, onBack = { backStack.removeLastOrNull() }, onEditDrawing = { backStack.add(OverlayEdit(key.id)) })
        }
        entry<OverlayEdit> { key -> OverlayEditScreen(id = key.id, onBack = { backStack.removeLastOrNull() }) }
        entry<Crop> { key ->
          CropScreen(
            uri = key.uri,
            onBack = { backStack.removeLastOrNull() },
            onNext = { rotate, crop, overlay ->
              val all = key.done + CropResult(key.uri, rotate, crop, overlay)
              backStack.add(
                if (key.rest.isEmpty()) Send(all[0].uri, key.drawing, all[0].rotate, all[0].crop, all[0].overlay, all.drop(1))
                else Crop(key.rest.first(), key.rest.drop(1), all, key.drawing),
              )
            },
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
            more = key.more,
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
