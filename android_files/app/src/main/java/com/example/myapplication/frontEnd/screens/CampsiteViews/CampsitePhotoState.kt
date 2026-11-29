package com.example.myapplication.frontEnd.screens.campsiteViews

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import com.example.myapplication.features.campsite.CampsitePhotoCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Display state shared by the details photo and the registration photo preview. */
internal sealed interface CampsitePhotoState {
    /** The stored photo is being decoded. */
    data object Loading : CampsitePhotoState
    /** The photo is blank or could not be decoded. */
    data object Unavailable : CampsitePhotoState
    /** The decoded [bitmap] can be displayed. */
    data class Ready(val bitmap: Bitmap) : CampsitePhotoState
}

/** Decodes the Base64 [photo] off the UI thread. A change to the photo starts a new decode. */
@Composable
internal fun rememberCampsitePhoto(photo: String): CampsitePhotoState {
    if (photo.isBlank()) return CampsitePhotoState.Unavailable

    return key(photo) {
        produceState<CampsitePhotoState>(initialValue = CampsitePhotoState.Loading) {
            val bitmap = withContext(Dispatchers.Default) { CampsitePhotoCodec.decode(photo) }
            value = if (bitmap != null) CampsitePhotoState.Ready(bitmap) else CampsitePhotoState.Unavailable
        }.value
    }
}
