package com.example.myapplication.frontEnd.screens.LotteryViews

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.myapplication.frontEnd.screens.campsiteViews.CampsiteFieldPair
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout

/** A campsite shown in the invitation group of the campsite picker. */
data class CoHostPickerOption(
    val campsiteId: String,
    val name: String,
    val supportingText: String? = null,
    val selected: Boolean = false,
    val enabled: Boolean = true
)

/** Collects campsites, invitations, and registration options before the booking step. */
@Composable
fun CreateLotteryScreen(
    campsiteName: String,
    additionalCampsiteIds: List<String>,
    numWinners: String,
    waitlistCapacity: String,
    acceptsCoHosts: Boolean,
    maxCoHostedCampsites: Int,
    registrationStart: String,
    registrationEnd: String,
    campsiteNames: List<String>,
    errorMessage: String?,
    onCampsiteChange: (String) -> Unit,
    onAdditionalCampsitesChange: (List<String>) -> Unit,
    onNumWinnersChange: (String) -> Unit,
    onWaitlistCapacityChange: (String) -> Unit,
    onAcceptsCoHostsChange: (Boolean) -> Unit,
    onRegistrationStartChange: (String) -> Unit,
    onRegistrationEndChange: (String) -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
    coHostChoices: List<CoHostPickerOption> = emptyList(),
    onCoHostChoice: (CoHostPickerOption) -> Unit = {}
) {
    val owned = campsiteNames.distinct().sorted()
    val hasPrimary = campsiteName in owned
    val showInvitations = acceptsCoHosts && hasPrimary
    val invitations = coHostChoices.filter { it.selected }
    val atCapacity = acceptsCoHosts &&
        1 + additionalCampsiteIds.size + invitations.size >= maxCoHostedCampsites

    AdaptiveContent(maxWidth = AppLayout.FormWidth) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(AppLayout.Medium).testTag("createLotteryScreen"),
            verticalArrangement = Arrangement.spacedBy(AppLayout.Medium)
        ) {
            TextButton(
                onClick = onBack,
                modifier = Modifier.heightIn(min = 48.dp).testTag("createLotteryBackButton")
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                Text("Back", modifier = Modifier.padding(start = AppLayout.Small))
            }
            Text(
                "Create Lottery",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.testTag("createLotteryTitle")
            )

            LotteryFormSection("Campsites") {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(
                            value = acceptsCoHosts,
                            enabled = owned.isNotEmpty(),
                            role = Role.Switch,
                            onValueChange = onAcceptsCoHostsChange
                        )
                        .testTag("createLotteryAcceptsCoHosts"),
                    horizontalArrangement = Arrangement.spacedBy(AppLayout.Medium),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Allow other owners to add campsites", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Up to $maxCoHostedCampsites campsites total. Invited owners confirm the stay dates before joining.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Switch(checked = acceptsCoHosts, onCheckedChange = null, enabled = owned.isNotEmpty())
                }

                PrimaryCampsitePicker(
                    selectedName = campsiteName.takeIf { hasPrimary }.orEmpty(),
                    owned = owned,
                    showInvitations = showInvitations,
                    invitations = coHostChoices,
                    onCampsiteChange = onCampsiteChange,
                    onCoHostChoice = onCoHostChoice
                )

                if (owned.isEmpty()) {
                    Text(
                        "Register a campsite or choose one you own without an active lottery.",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("createLotteryNoCampsites")
                    )
                } else if (acceptsCoHosts && !hasPrimary) {
                    Text(
                        "Choose a campsite you own to see available co-hosts.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                if (hasPrimary && owned.size > 1) {
                    Text("Other campsites you own", style = MaterialTheme.typography.titleSmall)
                    owned.filterNot { it == campsiteName }.forEach { name ->
                        val selected = name in additionalCampsiteIds
                        val enabled = selected || !atCapacity
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(
                                    value = selected,
                                    enabled = enabled,
                                    role = Role.Checkbox,
                                    onValueChange = { checked ->
                                        onAdditionalCampsitesChange(
                                            if (checked) additionalCampsiteIds + name
                                            else additionalCampsiteIds - name
                                        )
                                    }
                                )
                                .testTag("createLotteryAdditionalOption_$name"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = selected,
                                onCheckedChange = null,
                                enabled = enabled,
                                modifier = Modifier.testTag("createLotteryAdditionalCheckbox_$name")
                            )
                            Text(name, modifier = Modifier.weight(1f))
                        }
                    }
                }

                if (showInvitations && invitations.isNotEmpty()) {
                    Text(
                        "Invitations to send: ${invitations.joinToString { it.name }}",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("createLotteryInvitationSummary")
                    )
                }
            }

            LotteryFormSection("Lottery settings") {
                CampsiteFieldPair(
                    first = { field ->
                        OutlinedTextField(
                            value = numWinners,
                            onValueChange = onNumWinnersChange,
                            label = { Text("Number of winners") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = field.testTag("createLotteryNumWinnersField")
                        )
                    },
                    second = { field ->
                        OutlinedTextField(
                            value = waitlistCapacity,
                            onValueChange = onWaitlistCapacityChange,
                            label = { Text("Waitlist capacity") },
                            supportingText = { Text("Use 0 for no limit.") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = field.testTag("createLotteryWaitlistCapacityField")
                        )
                    }
                )
            }

            LotteryFormSection("Registration period") {
                Text(
                    if (acceptsCoHosts) "Choose a future start so co-hosts can confirm before registration opens."
                    else "Choose when visitors can register.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                Text("Dates and times use Alberta time (UTC-06:00).", style = MaterialTheme.typography.bodySmall)
                LotteryDateTimeFields(
                    label = "Registration starts",
                    value = registrationStart,
                    onValueChange = onRegistrationStartChange,
                    testTagPrefix = "createLotteryStart"
                )
                LotteryDateTimeFields(
                    label = "Registration ends",
                    value = registrationEnd,
                    onValueChange = onRegistrationEndChange,
                    testTagPrefix = "createLotteryEnd"
                )
            }

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("createLotteryResult")
                        .semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
            Button(
                onClick = onNext,
                enabled = hasPrimary,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("createLotteryNextButton")
            ) { Text("Next: Pick Booking Periods") }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PrimaryCampsitePicker(
    selectedName: String,
    owned: List<String>,
    showInvitations: Boolean,
    invitations: List<CoHostPickerOption>,
    onCampsiteChange: (String) -> Unit,
    onCoHostChoice: (CoHostPickerOption) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val enabled = owned.isNotEmpty()
    ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = selectedName,
            onValueChange = {},
            label = { Text("Primary campsite") },
            placeholder = { Text("Choose a campsite you own") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded && enabled) },
            readOnly = true,
            enabled = enabled,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = enabled)
                .testTag("createLotteryCampsiteDropdown")
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            Text(
                "Your campsites",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = AppLayout.Medium, vertical = AppLayout.Small)
            )
            owned.forEach { name ->
                DropdownMenuItem(
                    text = { Text(name) },
                    onClick = {
                        onCampsiteChange(name)
                        expanded = false
                    },
                    modifier = Modifier.testTag("createLotteryPrimaryOption_$name")
                )
            }
            if (showInvitations) {
                HorizontalDivider()
                Text(
                    "Available to invite",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = AppLayout.Medium, vertical = AppLayout.Small)
                )
                if (invitations.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text("No campsites available to invite") },
                        onClick = {},
                        enabled = false
                    )
                }
                invitations.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(option.name)
                                option.supportingText?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            }
                        },
                        enabled = option.enabled,
                        onClick = { onCoHostChoice(option) },
                        trailingIcon = {
                            Checkbox(
                                checked = option.selected,
                                onCheckedChange = null,
                                enabled = option.enabled
                            )
                        },
                        modifier = Modifier
                            .testTag("createLotteryCoHostChoice_${option.campsiteId}")
                            .semantics { selected = option.selected }
                    )
                }
            }
        }
    }
}

@Composable
internal fun LotteryFormSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(AppLayout.Medium),
            verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
