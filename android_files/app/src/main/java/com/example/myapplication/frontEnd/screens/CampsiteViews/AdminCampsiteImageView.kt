package com.example.myapplication.frontEnd.screens.campsiteViews

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.frontEnd.screens.profileViews.rememberProfileBitmap
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout
import com.google.android.gms.tasks.Task

/**
 * Lets an admin browse every uploaded campsite promo photo. Campsites without a promo photo are not
 * listed. Choosing a row's delete action opens a confirmation; confirming calls [onDeleteImage] with that
 * campsites and displays an error if its task fails. The campsite itself is kept.
 */
@Composable
fun AdminCampsiteImageView(
    navController: NavController,
    campsites: Map<String, Campsite>,
    onDeleteImage: (String, String) -> Task<Void>
) {
    val campsitesWithImages = campsites.values.filter { it.photo.isNotBlank() }

    var campsiteToClear by remember { mutableStateOf<Campsite?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var deletionError by remember { mutableStateOf<String?>(null) }

    AdaptiveContent {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(AppLayout.Medium),
            verticalArrangement = Arrangement.spacedBy(AppLayout.Small),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Campsite Images", style = MaterialTheme.typography.headlineSmall)

            if (campsitesWithImages.isEmpty()) {
                Text(
                    "No campsite images have been uploaded.",
                    modifier = Modifier.weight(1f).testTag("adminCampsiteImagesEmpty")
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("adminCampsiteImagesList")
                ) {
                    itemsIndexed(campsitesWithImages, key = { _, campsite -> campsite.name }) { index, campsite ->
                        CampsiteImageRow(campsite = campsite, onDeleteClick = {
                            deletionError = null
                            campsiteToClear = campsite
                        })

                        if (index < campsitesWithImages.lastIndex) {
                            HorizontalDivider()
                        }
                    }
                }
            }

            Button(
                onClick = { navController.popBackStack() },
                modifier = Modifier.testTag("campsiteImagesViewBack")
            ) {
                Text("Back to Campsites")
            }
        }
    }

    campsiteToClear?.let { campsite ->
        AlertDialog(
            onDismissRequest = { if (!deleting) campsiteToClear = null },
            title = { Text("Delete Image?") },
            text = { Text(deletionError ?: "${campsite.name}'s promo photo will be removed. This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = true
                        deletionError = null
                        onDeleteImage(campsite.name, "").addOnCompleteListener { task ->
                            deleting = false
                            if (task.isSuccessful) campsiteToClear = null
                            else deletionError = task.exception?.message ?: "Could not delete image. Try again."
                        }
                    },
                    enabled = !deleting,
                    modifier = Modifier.testTag("confirmCampsiteImageDelete")
                ) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { campsiteToClear = null },
                    enabled = !deleting,
                    modifier = Modifier.testTag("cancelCampsiteImageDelete")
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

/** Shows one campsite's promo image with its name. The delete button calls [onDeleteClick]. */
@Composable
private fun CampsiteImageRow(
    campsite: Campsite,
    onDeleteClick: () -> Unit
) {
    val bitmap by rememberProfileBitmap(campsite.photo)

    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = AppLayout.Small),
        horizontalArrangement = Arrangement.spacedBy(AppLayout.Medium),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            bitmap?.let {
                Image(
                    bitmap = it,
                    contentDescription = "${campsite.name}'s profile image",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize().testTag("${campsite.name} image")
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(campsite.name)
        }

        IconButton(
            onClick = onDeleteClick,
            modifier = Modifier.testTag("${campsite.name} deleteImage")
        ) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = "Delete image",
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}
