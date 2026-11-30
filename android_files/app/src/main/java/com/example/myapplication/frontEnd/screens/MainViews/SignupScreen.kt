
package com.example.myapplication.frontEnd.screens.mainViews

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import android.net.Uri
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import coil3.compose.AsyncImage
import com.example.myapplication.backEnd.featureModels.Image
import com.example.myapplication.backEnd.userModels.User
import com.google.android.gms.tasks.Task


/**
 * Signup screen where new users enter their account type, name, email address, and phone number.
 * User's Android ID is fetched automatically.
 *
 * When a user has entered all fields, and presses Create Account, their already fetched Android ID
 * and input information is compiled into a [User] object and added to the Firestore collection.
 * The user is directed to the main page.
 *
 * @param navController
 * @param onAddUser Function to add a [User] object to the Firestore "users" collection.
 * @param getAndroidId Function to fetch a user's Android ID.
 */
@Composable
fun Signup(
    navController: NavController,
    onAddUser: (User, Uri?) -> Task<Void>,
    getAndroidId: (Context) -> String
) {
    var userName by remember { mutableStateOf("") }
    var userPhoneNumber by remember { mutableStateOf("") }
    var userEmail by remember { mutableStateOf("") }
    var userType by remember { mutableStateOf("") }
    var incompleteEntry by remember { mutableStateOf(false) }
    var isCampsiteOwnerClicked by remember { mutableStateOf(false) }
    var isEntrantClicked by remember { mutableStateOf(false) }
    var isAdminClicked by remember { mutableStateOf(false) }
    var showNullImageSignUp by remember { mutableStateOf(false) }
    var acceptedNullImage by remember { mutableStateOf<Boolean?>(null) }
    var deletionError by remember { mutableStateOf<String?>(null) }

    var selectedImageUri by remember { mutableStateOf<Uri?>(null) }
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri -> selectedImageUri = uri }
    )

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        val userContext: Context = LocalContext.current

        val userDeviceID: String = getAndroidId(userContext)

        Text("Sign Up")

        Row(modifier = Modifier.fillMaxWidth().padding(16.dp)){

            Button(
                onClick = {
                    userType = "entrant"
                    isCampsiteOwnerClicked = false
                    isEntrantClicked = true
                    isAdminClicked = false
                },
                colors = ButtonDefaults.buttonColors(containerColor = if (isEntrantClicked) Color.DarkGray else Color.Unspecified),
                modifier = Modifier.testTag("entrantButton") // for testing
            ) {
                Text("Entrant")
            }


            Spacer(modifier = Modifier.width(7.dp))

            Button(
                onClick = {
                    userType = "campsite owner"
                    isCampsiteOwnerClicked = true
                    isEntrantClicked = false
                    isAdminClicked = false
                },
                colors = ButtonDefaults.buttonColors(containerColor = if (isCampsiteOwnerClicked) Color.DarkGray else Color.Unspecified),
                modifier = Modifier.testTag("campsiteOwnerButton") // for testing
            ) {
                Text("Campsite Owner")
            }

            Spacer(modifier = Modifier.width(7.dp))

            Button(
                onClick = {
                    userType = "admin"
                    isCampsiteOwnerClicked = false
                    isEntrantClicked = false
                    isAdminClicked = true
                },
                colors = ButtonDefaults.buttonColors(containerColor = if (isAdminClicked) Color.DarkGray else Color.Unspecified),
                modifier = Modifier.testTag("adminButton") // for testing
            ) {
                Text("Admin")
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = userName,
            onValueChange = { userName = it },
            label = { Text("Enter Name") },
            modifier = Modifier.testTag("nameTextField") // for testing
        )


        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = userEmail,
            onValueChange = { userEmail = it },
            label = { Text("Enter Email") },
            modifier = Modifier.testTag("emailTextField") // for testing
        )


        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = userPhoneNumber,
            onValueChange = { userPhoneNumber = it },
            label = { Text("Enter Phone Number") },
            modifier = Modifier.testTag("phoneNumberTextField") // for testing
        )


        Spacer(modifier = Modifier.height(16.dp))

        if (userType == "entrant"){
            Button(onClick = {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
                modifier = Modifier.testTag("EntrantSelectPhoto")
            ){
                Text("Pick Profile Image")
            }

            Spacer(modifier = Modifier.height(16.dp))

            selectedImageUri?.let { uri ->
                AsyncImage(
                    model = uri,
                    contentDescription = "Picked photo",
                    modifier = Modifier.size(150.dp).testTag("EntrantImagePreview")
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = {
                if (userName.isNotEmpty() && userType.isNotEmpty() && userPhoneNumber.isNotEmpty() && userEmail.isNotEmpty()){

                    if (selectedImageUri == null) {
                        showNullImageSignUp = true
                    }

                    if (acceptedNullImage == null || acceptedNullImage == true){

                        val newUser = User(
                            userType,
                            userName,
                            userEmail,
                            userPhoneNumber,
                            userDeviceID
                        )

                        onAddUser(newUser, selectedImageUri).addOnCompleteListener { task ->
                            if (task.isSuccessful) {
                                navController.navigate("MainScreen") {
                                    // Completed signup must not remain reachable with Back.
                                    popUpTo("HomeScreen") { inclusive = false }
                                    launchSingleTop = true
                                }
                            } else {
                                deletionError = task.exception?.message ?: "Could not create profile. Try again."
                            }
                        }
                    }
                }

                else {
                    incompleteEntry = true
                }
            },
            modifier = Modifier.testTag("createAccountButton") // for testing
        ) {
            Text(deletionError ?: "Create Account")
        }


        if (incompleteEntry){
            Spacer(modifier = Modifier.height(16.dp))

            Text("Complete all fields to sign up")
        }

        if (showNullImageSignUp) {

            AlertDialog(
                onDismissRequest = { showNullImageSignUp = false },
                title = { Text("Continue without profile image?") },
                text = { Text("A profile image can be added later") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showNullImageSignUp = false
                            acceptedNullImage = true
                        },
                        modifier = Modifier.testTag("confirmEntrantImage")
                    ) {
                        Text("Confirm")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { showNullImageSignUp = false },
                        modifier = Modifier.testTag("cancelEntrantImage")
                    ) {
                        Text("Cancel")
                    }
                }
            )
        }

    }
}
