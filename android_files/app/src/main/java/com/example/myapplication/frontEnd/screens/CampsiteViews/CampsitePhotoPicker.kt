package com.example.myapplication.frontEnd.screens.campsiteViews

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.myapplication.features.media.PhotoCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Prepares a photo chosen with Android's visual media picker for a campsite draft or update.
 *
 * Encoding runs off the UI thread, with a maximum image dimension of 800 pixels.
 *
 * @param photo Current Base64 photo, or an empty string for no photo.
 * @param onPhotoChosen Receives the Base64 image after successful encoding.
 * @param showPreview Whether to show the current photo above the picker button.
 */
@Composable
fun CampsitePhotoPicker(
    photo: String,
    onPhotoChosen: (String) -> Unit,
    showPreview: Boolean = true
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var processing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val preview = if (showPreview) rememberCampsitePhoto(photo) else CampsitePhotoState.Unavailable

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            processing = true
            error = null
            scope.launch {
                val encoded = withContext(Dispatchers.IO) { PhotoCodec.encode(context, uri, maxSide = 800) }
                processing = false
                if (encoded == null) error = "Could not use that photo. Try a different image."
                else onPhotoChosen(encoded)
            }
        }
    }

    Column {
        if (preview != CampsitePhotoState.Unavailable) {
            Box(
                modifier = Modifier.fillMaxWidth().height(160.dp),
                contentAlignment = Alignment.Center
            ) {
                if (preview is CampsitePhotoState.Ready) {
                    Image(
                        bitmap = preview.bitmap.asImageBitmap(),
                        contentDescription = "Selected campsite photo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize().testTag("photoPreview")
                    )
                } else {
                    Text("Loading photo...")
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
        Button(
            onClick = {
                launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            enabled = !processing,
            modifier = Modifier.testTag("choosePhoto")
        ) { Text(if (photo.isBlank()) "Choose photo" else "Change photo") }

        if (processing) Text("Processing photo...")
        error?.let { Text(it, modifier = Modifier.testTag("photoError")) }
    }
}
