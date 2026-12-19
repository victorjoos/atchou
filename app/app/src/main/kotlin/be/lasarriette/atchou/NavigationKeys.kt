package be.lasarriette.atchou

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object Camera : NavKey

@Serializable data object History : NavKey

@Serializable data object Admin : NavKey

@Serializable data class PostDetail(val id: Int) : NavKey

@Serializable data class OverlayEdit(val id: Int) : NavKey

/** One gallery image once cropped, waiting for the shared send screen. */
@Serializable data class CropResult(val uri: String, val rotate: Int, val crop: String, val overlay: String)

/** [rest] are further gallery images still to crop; [done] the ones already cropped. */
@Serializable data class Crop(val uri: String, val rest: List<String> = emptyList(), val done: List<CropResult> = emptyList(), val drawing: Boolean = false) : NavKey

/** [more] are the other cropped gallery images sent with the same options. [overlay] is the drawing JSON in panel pixels. [crop] is a normalized "x,y,w,h" box in the image once rotated by [rotate] degrees. */
@Serializable data class Send(val uri: String, val drawing: Boolean = false, val rotate: Int = 0, val crop: String? = null, val overlay: String = "[]", val more: List<CropResult> = emptyList()) : NavKey
