package com.example.myapplication.frontEnd.screens.campsiteViews

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.myapplication.features.campsite.normalizeCampsiteTags
import com.example.myapplication.frontEnd.viewcontroller.CampsiteController

/**
 * Displays the registration fields and sends their raw values to [onSave] when Register is tapped.
 * [CampsiteController.registerCampsite] validates the draft and records ownership.
 *
 * @param registrationUserId Identifies the profile whose draft is open. A null ID shows the access message.
 * @param isSaving Disables Register while the flow waits for the controller.
 * @param errorMessage The validation or save error to display alongside the draft.
 * @param onBack Returns to the screen that opened registration.
 */
@Composable
internal fun RegisterCampsiteScreen(
    registrationUserId: String?,
    isSaving: Boolean,
    errorMessage: String,
    onSave: (CampsiteController.RegistrationDraft) -> Unit,
    onBack: () -> Unit
) {
    if (registrationUserId == null) {
        CampsiteFormLayout {
            Text("Only campsite owners can register a campsite")

            Button(
                onClick = onBack,
                modifier = Modifier.testTag("registerCampsiteErrorReturn")
            ) {
                Text("Go Back")
            }
        }
        return
    }
    var name by rememberSaveable(registrationUserId) { mutableStateOf("") }
    var addressNumber by rememberSaveable(registrationUserId) { mutableStateOf("") }
    var streetName by rememberSaveable(registrationUserId) { mutableStateOf("") }
    var city by rememberSaveable(registrationUserId) { mutableStateOf("") }
    var province by rememberSaveable(registrationUserId) { mutableStateOf("") }
    var description by rememberSaveable(registrationUserId) { mutableStateOf("") }
    var occupancy by rememberSaveable(registrationUserId) { mutableStateOf("") }
    var tags by rememberSaveable(registrationUserId, stateSaver = CampsiteTagSaver) {
        mutableStateOf(emptyList<String>())
    }
    var tagDraft by rememberSaveable(registrationUserId) { mutableStateOf("") }
    var policies by rememberSaveable(registrationUserId) { mutableStateOf("") }
    var photo by remember(registrationUserId) { mutableStateOf("") }

    CampsiteFormLayout {
        Text("Register Campsite", style = MaterialTheme.typography.headlineSmall)

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Campsite Name") },
            modifier = Modifier.fillMaxWidth().testTag("registerCampsiteName")
        )

        CampsiteFieldPair(
            first = { field ->
                OutlinedTextField(
                    value = addressNumber,
                    onValueChange = { addressNumber = it },
                    label = { Text("Address Number") },
                    singleLine = true,
                    modifier = field.testTag("registerCampsiteAddressNumber")
                )
            },
            second = { field ->
                OutlinedTextField(
                    value = streetName,
                    onValueChange = { streetName = it },
                    label = { Text("Street Name") },
                    singleLine = true,
                    modifier = field.testTag("registerCampsiteStreetName")
                )
            }
        )

        CampsiteFieldPair(
            first = { field ->
                OutlinedTextField(
                    value = city,
                    onValueChange = { city = it },
                    label = { Text("City") },
                    singleLine = true,
                    modifier = field.testTag("registerCampsiteCity")
                )
            },
            second = { field ->
                OutlinedTextField(
                    value = province,
                    onValueChange = { province = it },
                    label = { Text("Province") },
                    singleLine = true,
                    modifier = field.testTag("registerCampsiteProvince")
                )
            }
        )

        OutlinedTextField(
            value = description,
            onValueChange = { description = it },
            label = { Text("Description (amenities)") },
            modifier = Modifier.fillMaxWidth().testTag("registerCampsiteDescription")
        )

        OutlinedTextField(
            value = occupancy,
            onValueChange = { occupancy = it },
            label = { Text("Maximum Occupancy") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag("registerCampsiteOccupancy")
        )

        CampsiteTagInput(
            tags = tags,
            draft = tagDraft,
            onTagsChange = { tags = it },
            onDraftChange = { tagDraft = it },
            fieldTag = "registerCampsiteTags"
        )

        OutlinedTextField(
            value = policies, onValueChange = { policies = it },
            label = { Text("Rules and policies (optional)") },
            supportingText = { Text("List your rules here. You can include https:// links to policies.") },
            minLines = 3, modifier = Modifier.fillMaxWidth().testTag("registerCampsitePolicies")
        )

        Spacer(modifier = Modifier.height(16.dp))

        Text("Photo (optional)", modifier = Modifier.fillMaxWidth())
        Spacer(modifier = Modifier.height(8.dp))

        CampsitePhotoPicker(photo = photo, onPhotoChosen = { photo = it })

        if (errorMessage.isNotEmpty()) {
            Text(errorMessage, modifier = Modifier.testTag("registerCampsiteError"))
        }

        Button(
            enabled = !isSaving,
            onClick = {
                tags = normalizeCampsiteTags(tags + tagDraft)
                tagDraft = ""
                onSave(CampsiteController.RegistrationDraft(
                    name = name,
                    addressNumber = addressNumber,
                    streetName = streetName,
                    city = city,
                    province = province,
                    description = description,
                    occupancy = occupancy,
                    tags = tags,
                    policies = policies,
                    photo = photo
                ))
            },
            modifier = Modifier.testTag("registerCampsiteButton")
        ) {
            Text("Register Campsite")
        }

        Button(
            onClick = onBack,
            modifier = Modifier.testTag("cancelRegisterCampsite")
        ) {
            Text("Cancel")
        }
    }
}
