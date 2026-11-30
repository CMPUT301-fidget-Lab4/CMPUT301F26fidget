package com.example.myapplication.frontEnd.screens.campsiteViews

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.campsite.normalizeCampsiteTags

/**
 * Edits a campsite using drafts initialized from [campsite]. A null campsite shows
 * the access message. Save passes the address, description, occupancy text, tags and policies
 * to [onSave]. The route supplies [errorMessage] and [isSaving] as the request progresses.
 * The name stays fixed because it identifies the campsite in Firestore.
 */
@Composable
internal fun EditCampsiteScreen(
    campsite: Campsite?,
    isSaving: Boolean,
    errorMessage: String,
    onSave: (address: String, description: String, occupancy: String, tags: List<String>, policies: String) -> Unit,
    onBack: () -> Unit
) {
    if (campsite == null) {
        CampsiteFormLayout {
            Text("You don't have access to edit this campsite.")
            Button(
                onClick = onBack,
                modifier = Modifier.testTag("editCampsiteErrorReturn")
            ) { Text("Go Back") }
        }
        return
    }

    var address by rememberSaveable(campsite.name) { mutableStateOf(campsite.location?.address ?: "") }
    var description by rememberSaveable(campsite.name) { mutableStateOf(campsite.description) }
    var occupancy by rememberSaveable(campsite.name) { mutableStateOf(campsite.occupancy.toString()) }
    var tags by rememberSaveable(campsite.name, stateSaver = CampsiteTagSaver) { mutableStateOf(campsite.tags) }
    var tagDraft by rememberSaveable(campsite.name) { mutableStateOf("") }
    var policies by rememberSaveable(campsite.name) { mutableStateOf(campsite.termsAndConditions) }

    CampsiteFormLayout {
        Text("Edit ${campsite.name}", style = MaterialTheme.typography.headlineSmall)

        OutlinedTextField(
            value = address, onValueChange = { address = it },
            label = { Text("Address") },
            modifier = Modifier.fillMaxWidth().testTag("editCampsiteAddress")
        )
        OutlinedTextField(
            value = description, onValueChange = { description = it },
            label = { Text("Description (amenities)") },
            modifier = Modifier.fillMaxWidth().testTag("editCampsiteDescription")
        )
        OutlinedTextField(
            value = occupancy, onValueChange = { occupancy = it },
            label = { Text("Maximum Occupancy") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag("editCampsiteOccupancy")
        )
        CampsiteTagInput(
            tags = tags,
            draft = tagDraft,
            onTagsChange = { tags = it },
            onDraftChange = { tagDraft = it },
            fieldTag = "editCampsiteTags"
        )

        OutlinedTextField(
            value = policies, onValueChange = { policies = it },
            label = { Text("Rules and policies (optional)") },
            supportingText = { Text("List your rules here. You can include https:// links to policies.") },
            minLines = 3, modifier = Modifier.fillMaxWidth().testTag("editCampsitePolicies")
        )

        if (errorMessage.isNotEmpty()) {
            Text(errorMessage, modifier = Modifier.testTag("editCampsiteError"))
        }

        Button(
            enabled = !isSaving,
            onClick = {
                tags = normalizeCampsiteTags(tags + tagDraft)
                tagDraft = ""
                onSave(address, description, occupancy, tags, policies)
            },
            modifier = Modifier.testTag("saveCampsiteEdits")
        ) { Text("Save Changes") }

        Button(
            onClick = onBack,
            modifier = Modifier.testTag("cancelCampsiteEdits")
        ) { Text("Cancel") }
    }
}
