package com.example.myapplication.frontEnd.screens.profileViews

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.navigation.NavController
import com.example.myapplication.features.profile.User
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp


/**
 * Displays [users] for the admin dashboard. Choosing a row's delete action opens a confirmation.
 * Confirm calls [onDeleteUser] with that profile and displays an error if its task fails.
 */
@Composable
fun AdminProfilesView(
    navController: NavController,
    users: List<User>,
    onDeleteUser: (User) -> com.google.android.gms.tasks.Task<Void>
){

    var userToDelete by remember { mutableStateOf<User?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var deletionError by remember { mutableStateOf<String?>(null) }

    var displayEntrants by remember { mutableStateOf(true) }
    var displayCampsiteOwners by remember { mutableStateOf(true) }
    val displayUserTypes = listOfNotNull(
        "entrant".takeIf { displayEntrants },
        "campsite owner".takeIf { displayCampsiteOwners }
    )

    AdaptiveContent {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(AppLayout.Medium),
            verticalArrangement = Arrangement.spacedBy(AppLayout.Small),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {

            Row(modifier = Modifier.fillMaxWidth()){
                Button(
                    onClick = { displayEntrants = !displayEntrants },
                    colors = if (displayEntrants) ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ) else ButtonDefaults.buttonColors(),
                    modifier = Modifier.width(150.dp).height(35.dp).testTag("entrantsDisplayFilter")
                ) {
                    Text("Display Entrants")
                }

                Spacer(modifier = Modifier.width(5.dp))

                Button(
                    onClick = { displayCampsiteOwners = !displayCampsiteOwners },
                    colors = if (displayCampsiteOwners) ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ) else ButtonDefaults.buttonColors(),
                    modifier = Modifier.width(210.dp).height(35.dp).testTag("entrantsDisplayFilter").testTag("entrantsDisplayFilter")
                ) {
                    Text("Display Campsite Owners")
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("adminProfilesList")
            ) {
                itemsIndexed(users) { index, user ->

                    if (user.userType in displayUserTypes){
                        ProfileRow(user = user, onDeleteClick = { userToDelete = user })
                    }

                    if (index < users.lastIndex) {
                        HorizontalDivider()
                    }
                }
            }

            Button(
                onClick = { navController.navigate("AdminImageView") { launchSingleTop = true } },
                modifier = Modifier.testTag("adminImageViewNav")
            ) {
                Text("Browse Profile Images")
            }

            Button(
                onClick = { navController.popBackStack() },
                modifier = Modifier.testTag("profilesViewBack")
            ) {
                Text("Back to Main Screen")
            }
        }
    }

    if (userToDelete != null) {

        AlertDialog(
            onDismissRequest = { userToDelete = null },
            title = { Text("Delete Profile?") },
            text = {
                Text(
                    deletionError ?: "This profile and its linked records will be permanently deleted. Affected users will receive a notice.",
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = true
                        deletionError = null
                        onDeleteUser(userToDelete!!).addOnCompleteListener { task ->
                            deleting = false
                            if (task.isSuccessful) userToDelete = null
                            else deletionError = task.exception?.message ?: "Could not delete profile. Try again."
                        }
                    },
                    enabled = !deleting,
                    modifier = Modifier.testTag("confirmUserDelete")
                ) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { userToDelete = null },
                    modifier = Modifier.testTag("cancelUserDelete")
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

/** Displays one profile's role and contact details. The delete button calls [onDeleteClick] to request confirmation. */
@Composable
fun ProfileRow(
    user: User,
    onDeleteClick: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically){
        Column(modifier = Modifier.weight(1f).padding(AppLayout.Small)) {
            Text("Name: ${user.name}")
            Text("Type: ${user.userType}")
            Text("Email: ${user.email}")
            Text("Phone: ${user.phoneNumber}")
        }

        IconButton(
            onClick = { onDeleteClick() },
            modifier = Modifier.testTag("${user.deviceID} delete")
        ) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = "Delete item",
                tint = MaterialTheme.colorScheme.error
            )
        }
    }
}
