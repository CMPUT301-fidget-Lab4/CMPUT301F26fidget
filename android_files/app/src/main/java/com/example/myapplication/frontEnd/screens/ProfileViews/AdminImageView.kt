package com.example.myapplication.frontEnd.screens.ProfileViews

import androidx.compose.foundation.layout.Arrangement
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
import com.example.myapplication.backEnd.featureModels.Image
import coil3.compose.AsyncImage
import com.example.myapplication.backEnd.userModels.User
import com.google.android.gms.tasks.Task


@Composable
fun AdminImageView(
    navController: NavController,
    entrantWithImages: List<User>,
    onDeleteImage: (User) -> Task<Void>
){

    var userToRemoveImage by remember { mutableStateOf<User?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var deletionError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .testTag("adminImagesList")

        ) {
            itemsIndexed(entrantWithImages) { index, user ->
                ImageRow(image = user.image!!, onDeleteClick = { userToRemoveImage = user })

                if (index < entrantWithImages.lastIndex) {
                    HorizontalDivider()
                }
            }
        }

        Button(
            onClick = {
                navController.popBackStack()
            },
            modifier = Modifier.testTag("ImagesViewBack")
        ){
            Text("Back to Profiles Screen")
        }
    }

    if (userToRemoveImage != null) {

        AlertDialog(
            onDismissRequest = { userToRemoveImage = null },
            title = { Text("Delete Image?") },
            text = { Text(deletionError ?: "This action cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = true
                        deletionError = null
                        onDeleteImage(userToRemoveImage!!).addOnCompleteListener { task ->
                            deleting = false
                            if (task.isSuccessful) userToRemoveImage = null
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
                    onClick = { userToRemoveImage = null },
                    modifier = Modifier.testTag("cancelImageDelete")
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun ImageRow(
    image: Image,
    onDeleteClick: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically){
        Column(modifier = Modifier.weight(1f).padding(horizontal = 20.dp, vertical = 4.dp)) {
            AsyncImage(
                model = image.imageURIString,
                contentDescription = "Selected image",
                modifier = Modifier
                    .size(200.dp)
                    .clip(RoundedCornerShape(12.dp)),
                contentScale = ContentScale.Crop
            )
        }

        IconButton(
            onClick = { onDeleteClick() },
            modifier = Modifier.testTag("${image.imageURIString} delete")
        ) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = "Delete item",
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}
