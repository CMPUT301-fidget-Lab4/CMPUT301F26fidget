package com.example.myapplication.frontEnd.screens.LotteryViews

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Final creation step. The controller validates and saves when [onCreate] is invoked. */
@Composable
fun PickBookingPeriodsScreen(
    campsiteName: String,
    additionalCampsiteIds: List<String>,
    numWinners: String,
    registrationEnd: String,
    bookingStart: String,
    bookingEnd: String,
    errorMessage: String?,
    isCreating: Boolean,
    onBookingStartChange: (String) -> Unit,
    onBookingEndChange: (String) -> Unit,
    onCreate: () -> Unit,
    onBack: () -> Unit,
    customPeriods: Boolean,
    campsiteStarts: Map<String, String>,
    campsiteEnds: Map<String, String>,
    onCustomPeriodsChange: (Boolean) -> Unit,
    onCampsiteStartChange: (String, String) -> Unit,
    onCampsiteEndChange: (String, String) -> Unit,
    invitedCampsiteNames: List<String> = emptyList(),
    acceptsCoHosts: Boolean = false,
    allowsCustomCoHostPeriods: Boolean = false,
    onAllowsCustomCoHostPeriodsChange: (Boolean) -> Unit = {}
) {
    // A pending save must finish before leaving; pressing back never submits a second request.
    BackHandler { if (!isCreating) onBack() }
    val campsiteIds = listOf(campsiteName) + additionalCampsiteIds

    AdaptiveContent(maxWidth = AppLayout.FormWidth) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(AppLayout.Medium).testTag("pickBookingPeriodsScreen"),
            verticalArrangement = Arrangement.spacedBy(AppLayout.Medium)
        ) {
            TextButton(
                onClick = onBack,
                enabled = !isCreating,
                modifier = Modifier.heightIn(min = 48.dp).testTag("pickBookingPeriodsBackButton")
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                Text("Back", modifier = Modifier.padding(start = AppLayout.Small))
            }
            Text(
                "Pick Booking Periods",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.testTag("pickBookingPeriodsTitle")
            )

            LotteryFormSection("Stay dates") {
                Text(
                    "Alberta time (UTC${AlbertaTime.zone.id}). Use midnight to make every night bookable.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                BookingPeriodFields(
                    campsiteIds, bookingStart, bookingEnd, customPeriods, campsiteStarts, campsiteEnds,
                    !isCreating, onBookingStartChange, onBookingEndChange, onCustomPeriodsChange,
                    onCampsiteStartChange, onCampsiteEndChange, compact = true
                )
            }

            if (acceptsCoHosts) {
                LotteryFormSection("Co-host booking periods") {
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(
                                value = allowsCustomCoHostPeriods,
                                enabled = !isCreating,
                                role = Role.Switch,
                                onValueChange = onAllowsCustomCoHostPeriodsChange
                            )
                            .testTag("customCoHostBookingPeriods"),
                        horizontalArrangement = Arrangement.spacedBy(AppLayout.Medium),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Let co-hosts set their own dates", style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (allowsCustomCoHostPeriods) "Co-hosts can set their campsite’s dates before registration opens."
                                else "Co-hosted campsites use the default stay dates.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = allowsCustomCoHostPeriods, onCheckedChange = null, enabled = !isCreating)
                    }
                }
            }

            LotteryFormSection("Lottery summary") {
                Text(campsiteIds.joinToString(), style = MaterialTheme.typography.titleSmall)
                val winners = if (numWinners == "1") "1 winner" else "$numWinners winners"
                val closes = formatRegistrationClose(registrationEnd)
                Text(
                    if (closes == null) winners else "$winners · Registration closes $closes",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (invitedCampsiteNames.isNotEmpty()) {
                    Text(
                        "Invitations to send · ${invitedCampsiteNames.joinToString()}",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("bookingInvitationSummary")
                    )
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("pickBookingPeriodsError")
                        .semantics { liveRegion = LiveRegionMode.Polite }
                )
            }

            Button(
                onClick = onCreate,
                enabled = !isCreating,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pickBookingPeriodsCreateButton")
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(AppLayout.Small),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isCreating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    }
                    Text(if (isCreating) "Creating lottery…" else "Create Lottery")
                }
            }
        }
    }
}

private fun formatRegistrationClose(value: String): String? = runCatching {
    LocalDateTime.parse(value).format(DateTimeFormatter.ofPattern("MMM d, yyyy, h:mm a", Locale.CANADA))
}.getOrNull()
