package com.example.myapplication.frontEnd.screens.campsiteViews

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.myapplication.backEnd.featureModels.CampsitePhotoCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lets the user pick a photo from their gallery, shrinks it, and reports it as a Base64 string.
 *
 * @param photo The current photo (Base64), or empty if none.
 * @param onPhotoChosen Called with the new Base64 photo once it has been processed.
 * @param showPreview Whether to show the current photo above the button.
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
    val preview = remember(photo) { CampsitePhotoCodec.decode(photo) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            processing = true
            error = null
            scope.launch {
                val encoded = withContext(Dispatchers.IO) { CampsitePhotoCodec.encode(context, uri) }
                processing = false
                if (encoded == null) error = "Could not use that photo. Try a different image."
                else onPhotoChosen(encoded)
            }
        }
    }

    Column {
        if (showPreview && preview != null) {
            Image(
                bitmap = preview.asImageBitmap(),
                contentDescription = "Selected campsite photo",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(160.dp).testTag("photoPreview")
            )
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