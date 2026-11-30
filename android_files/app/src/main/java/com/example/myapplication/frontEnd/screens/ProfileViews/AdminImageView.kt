package com.example.myapplication.frontEnd.screens.profileViews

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
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout
import com.google.android.gms.tasks.Task

/**
 * Lets an admin browse every uploaded profile image. Profiles without an image are not listed.
 * Choosing a row's delete action opens a confirmation; confirming calls [onDeleteImage] with that
 * profile and displays an error if its task fails. The profile itself is kept.
 */
@Composable
fun AdminImageView(
    navController: NavController,
    users: List<User>,
    onDeleteImage: (User) -> Task<Void>
) {
    val usersWithImages = users.filter { it.profileImage.isNotEmpty() }

    var userToClear by remember { mutableStateOf<User?>(null) }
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
            Text("Profile Images", style = MaterialTheme.typography.headlineSmall)

            if (usersWithImages.isEmpty()) {
                Text(
                    "No profile images have been uploaded.",
                    modifier = Modifier.weight(1f).testTag("adminImagesEmpty")
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("adminImagesList")
                ) {
                    itemsIndexed(usersWithImages, key = { _, user -> user.deviceID }) { index, user ->
                        ProfileImageRow(user = user, onDeleteClick = {
                            deletionError = null
                            userToClear = user
                        })

                        if (index < usersWithImages.lastIndex) {
                            HorizontalDivider()
                        }
                    }
                }
            }

            Button(
                onClick = { navController.popBackStack() },
                modifier = Modifier.testTag("imagesViewBack")
            ) {
                Text("Back to Profiles")
            }
        }
    }

    userToClear?.let { user ->
        AlertDialog(
            onDismissRequest = { if (!deleting) userToClear = null },
            title = { Text("Delete Image?") },
            text = { Text(deletionError ?: "${user.name}'s profile image will be removed. This cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = true
                        deletionError = null
                        onDeleteImage(user).addOnCompleteListener { task ->
                            deleting = false
                            if (task.isSuccessful) userToClear = null
                            else deletionError = task.exception?.message ?: "Could not delete image. Try again."
                        }
                    },
                    enabled = !deleting,
                    modifier = Modifier.testTag("confirmImageDelete")
                ) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { userToClear = null },
                    enabled = !deleting,
                    modifier = Modifier.testTag("cancelImageDelete")
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

/** Shows one profile's image with its owner's name and role. The delete button calls [onDeleteClick]. */
@Composable
private fun ProfileImageRow(
    user: User,
    onDeleteClick: () -> Unit
) {
    val bitmap by rememberProfileBitmap(user.profileImage)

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
                    contentDescription = "${user.name}'s profile image",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize().testTag("${user.deviceID} image")
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(user.name)
            Text(user.userType, style = MaterialTheme.typography.bodySmall)
        }

        IconButton(
            onClick = onDeleteClick,
            modifier = Modifier.testTag("${user.deviceID} deleteImage")
        ) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = "Delete image",
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}
