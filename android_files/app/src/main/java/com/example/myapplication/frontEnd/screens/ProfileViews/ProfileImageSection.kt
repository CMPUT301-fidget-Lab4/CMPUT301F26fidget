package com.example.myapplication.frontEnd.screens.profileViews

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.myapplication.features.media.PhotoCodec
import com.example.myapplication.frontEnd.theme.AppLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Displays the saved or draft profile image and provides add, replace, and remove controls in edit mode.
 * The section prepares selected images off the UI thread with a maximum dimension of 256 pixels.
 * An empty or unreadable image falls back to a profile icon.
 *
 * @param image Base64 image to preview. An empty string represents no image.
 * @param editing Whether to show the image controls.
 * @param saving Whether the parent is saving the profile.
 * @param processing Whether a selected image is being prepared.
 * @param onImageChanged Updates the parent's draft with the encoded image or an empty string on removal.
 * @param onProcessingChanged Reports preparation state so the parent can coordinate saving.
 */
@Composable
internal fun ProfileImageSection(
    image: String,
    editing: Boolean,
    saving: Boolean,
    processing: Boolean,
    onImageChanged: (String) -> Unit,
    onProcessingChanged: (Boolean) -> Unit
) {
    val bitmap by key(image) {
        produceState<ImageBitmap?>(null) {
            if (image.isNotEmpty()) {
                value = withContext(Dispatchers.Default) { PhotoCodec.decode(image)?.asImageBitmap() }
            }
        }
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember(editing) { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && editing && !saving && !processing) {
            onProcessingChanged(true)
            error = null
            scope.launch {
                try {
                    val encoded = withContext(Dispatchers.IO) {
                        PhotoCodec.encode(context, uri, maxSide = 256)
                    }
                    if (encoded == null) error = "Could not use that image. Try a different one."
                    else onImageChanged(encoded)
                } finally {
                    onProcessingChanged(false)
                }
            }
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
    ) {
        Box(
            modifier = Modifier.size(80.dp).clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            val decoded = bitmap
            if (decoded == null) {
                Icon(
                    imageVector = Icons.Filled.Person,
                    contentDescription = "No profile image",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(36.dp).testTag("profileImagePlaceholder")
                )
            } else {
                Image(
                    bitmap = decoded,
                    contentDescription = "Profile image",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize().testTag("profileImage")
                )
            }
        }

        if (editing) {
            val enabled = !saving && !processing
            OutlinedButton(
                onClick = {
                    launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                enabled = enabled,
                modifier = Modifier.testTag("chooseProfileImage")
            ) {
                Text(if (image.isEmpty()) "Add Image" else "Change Image")
            }
            if (image.isNotEmpty()) {
                TextButton(
                    onClick = {
                        error = null
                        onImageChanged("")
                    },
                    enabled = enabled,
                    modifier = Modifier.testTag("removeProfileImage")
                ) {
                    Text("Remove Image")
                }
            }
            if (processing) Text("Preparing image…")
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
