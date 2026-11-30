package com.example.myapplication.frontEnd.screens.ProfileViews

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.example.myapplication.backEnd.userModels.User
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.example.myapplication.backEnd.featureModels.Image
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks

/**
 * ProfileScreen allows the user to view and update their profile.
 *
 * Profile screen displays the user's user type, name, email, and phone number. A user can
 * edit or delete their profile which updates Firestore. Deleting your profile redirects
 * you to the home screen where you have to sign up for a new profile.
 * If the passed [User] object is null, the screen displays an error message and prompts the user
 * to return to the Main Screen
 *
 * @param navController
 * @param userProfile The current user's [User] object
 * @param onUpdateUser [UserRepository] method to update a user's profile in Firestore
 * @param onDeleteUser [UserRepository] method to delete a user's profile from Firestore
 */
@Composable
fun ProfileScreen(
    navController: NavController,
    userProfile: User?,
    onUpdateUser: (User, User) -> Unit,
    onDeleteUser: (User) -> Task<Void>,
    onDeleteImage: (User) -> Task<Void>,
    updateImage: (User, Uri) -> Task<User>
) {

    if (userProfile == null){
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Profile Display Error")

            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = {
                    navController.navigate("MainScreen")
                },
                modifier = Modifier.testTag("profileErrorReturn") // for testing
            ) {
                Text("Return to Main Screen")
            }
        }
    }

    else {

        var isViewing by remember { mutableStateOf(true) }
        var userProfileState by remember { mutableStateOf(userProfile) }
        var displayUserName by remember { mutableStateOf(userProfileState.name)}
        var displayUserEmail by remember { mutableStateOf(userProfileState.email)}
        var displayUserPhone by remember { mutableStateOf(userProfileState.phoneNumber)}
        var showDeleteDialog by remember { mutableStateOf(false) }
        var deleting by remember { mutableStateOf(false) }
        var deletionError by remember { mutableStateOf<String?>(null) }
        var incompleteChanges by remember { mutableStateOf(false) }

        var imageBusy by remember { mutableStateOf(false) }

        var imageError by remember { mutableStateOf<String?>(null) }

        var pendingImageUri by remember { mutableStateOf<Uri?>(null) }   // new photo picked, not saved
        var pendingImageRemoval by remember { mutableStateOf(false) }     // Remove pressed, not saved
        var saving by remember { mutableStateOf(false) }

        val photoPickerLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia(),
            onResult = { uri ->
                if (uri != null) {
                    pendingImageUri = uri
                    pendingImageRemoval = false
                }
            }
        )


        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("User Profile")

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = userProfile.userType,
                onValueChange = {},
                readOnly = true,
                label = { Text("Account Type") },
                modifier = Modifier.testTag("profileUserType")
            )

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = displayUserName,
                onValueChange = { displayUserName = it },
                label = { Text("Name") },
                readOnly = isViewing,
                modifier = Modifier.testTag("profileName")
            )

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = displayUserEmail,
                onValueChange = { displayUserEmail = it },
                label = { Text("Email") },
                readOnly = isViewing,
                modifier = Modifier.testTag("profileEmail")
            )

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = displayUserPhone,
                onValueChange = { displayUserPhone = it },
                label = { Text("Phone Number") },
                readOnly = isViewing,
                modifier = Modifier.testTag("profilePhoneNumber")
            )

            Spacer(modifier = Modifier.height(16.dp))

            if (userProfile.userType == "entrant") {
                val image = userProfileState.image
                val removeImage = { pendingImageRemoval = true; pendingImageUri = null }
                when {
                    pendingImageRemoval -> {}                       // removed, not yet saved
                    pendingImageUri != null -> ImageRow(
                        image = image ?: Image(),
                        localPreview = pendingImageUri,
                        onDeleteClick = if (isViewing) null else removeImage
                    )
                    image != null -> ImageRow(
                        image = image,
                        onDeleteClick = if (isViewing) null else removeImage
                    )
                }
                imageError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }

            if (isViewing) {
                Button(
                    onClick = {
                        isViewing = !isViewing
                    },
                    modifier = Modifier.testTag("editProfile")
                ) {
                    Text("Edit Profile")
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        showDeleteDialog = true
                    },
                    modifier = Modifier.testTag("deleteProfile")
                ) {
                    Text("Delete Profile")
                }
            }

            else {

                if (incompleteChanges) {
                    Spacer(modifier = Modifier.height(16.dp))

                    Text("Fill all fields to save changes")

                    Spacer(modifier = Modifier.height(16.dp))
                }

                if (pendingImageRemoval || (pendingImageUri == null && userProfileState.image == null)) {
                    Button(
                        onClick = {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        enabled = !imageBusy,
                        modifier = Modifier.testTag("EntrantSelectPhoto")
                    ) { Text("Upload Profile Image") }

                    Spacer(modifier = Modifier.height(16.dp))
                }

                Button(
                    onClick = {
                        if (displayUserName.isNotEmpty() && displayUserEmail.isNotEmpty() && displayUserPhone.isNotEmpty()) {

                            saving = true
                            val imageTask: Task<User> = when {
                                pendingImageRemoval -> onDeleteImage(userProfileState)
                                    .onSuccessTask { Tasks.forResult(userProfileState.copy(image = null)) }
                                pendingImageUri != null -> updateImage(userProfileState, pendingImageUri!!)
                                else -> Tasks.forResult(userProfileState)
                            }
                            imageTask
                                .addOnSuccessListener { userWithImage ->
                                    val updatedUser = userWithImage.copy(
                                        name = displayUserName,
                                        email = displayUserEmail,
                                        phoneNumber = displayUserPhone
                                    )
                                    onUpdateUser(updatedUser, userProfileState)
                                    userProfileState = updatedUser
                                    pendingImageUri = null
                                    pendingImageRemoval = false
                                    isViewing = !isViewing
                                }
                                .addOnFailureListener { e -> imageError = e.message ?: "Could not save image." }
                                .addOnCompleteListener { saving = false }
                        }

                        else {
                           incompleteChanges = true
                        }
                    },
                    modifier = Modifier.testTag("saveProfileEdits")
                ) {
                    Text("Save Changes")
                }

                Spacer(modifier = Modifier.height(16.dp))

                Button(
                    onClick = {
                        isViewing = !isViewing

                        displayUserName = userProfileState.name
                        displayUserEmail = userProfileState.email
                        displayUserPhone = userProfileState.phoneNumber

                        pendingImageUri = null
                        pendingImageRemoval = false

                        incompleteChanges = false
                    },
                    modifier = Modifier.testTag("cancelProfileChanges")
                ) {
                    Text("Cancel Changes")
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = {
                    //TODO Implement app guidelines
                },
                modifier = Modifier.testTag("appGuidelines")
            ) {
                Text("App Policy & Guidelines")
            }

            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = {
                    navController.popBackStack()
                },
                modifier = Modifier.testTag("returnMainScreen")
            ) {
                Text("Back To Main Screen")
            }

            if (showDeleteDialog){

                AlertDialog(
                    onDismissRequest = { showDeleteDialog = false },
                    title = { Text("Delete Profile?") },
                    text = { Text(deletionError ?: "This action cannot be undone.") },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                deleting = true
                                deletionError = null
                                onDeleteUser(userProfile).addOnCompleteListener { task ->
                                    deleting = false
                                    if (task.isSuccessful) navController.navigate("HomeScreen")
                                    else deletionError = task.exception?.message ?: "Could not delete profile. Try again."
                                }
                            },
                            enabled = !deleting,
                            modifier = Modifier.testTag("confirmDeleteProfile")
                            ) {
                            Text("Confirm")
                        }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = { showDeleteDialog = false },
                            modifier = Modifier.testTag("cancelDeleteProfile")
                            ) {
                            Text("Cancel")
                        }
                    }
                )
            }
        }
    }
}

@Composable
fun ImageRow(
    image: Image,
    onDeleteClick: (() -> Unit)?,
    localPreview: Uri? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ImagePreview(localPreview ?: image.imageURIString)

        if (onDeleteClick != null) {
            TextButton(
                onClick = onDeleteClick,
                modifier = Modifier.testTag("${image.imageURIString} delete")
            ) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.width(4.dp))
                Text("Delete image", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
fun ImagePreview(model: Any?) {
    AsyncImage(
        model = model,
        contentDescription = "Profile image",
        modifier = Modifier
            .size(200.dp)
            .clip(RoundedCornerShape(12.dp)),
        contentScale = ContentScale.Crop
    )
}