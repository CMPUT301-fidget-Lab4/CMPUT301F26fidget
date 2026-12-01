package com.example.myapplication.frontEnd.screens.LotteryViews

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.myapplication.frontEnd.theme.AppLayout

/**
 * Collects a default booking period and optional overrides for [campsiteIds]. Overrides start from
 * [bookingStart] and [bookingEnd] until the user chooses dates for that individual campsite.
 */
@Composable
fun BookingPeriodFields(
    campsiteIds: List<String>,
    bookingStart: String,
    bookingEnd: String,
    customPeriods: Boolean,
    starts: Map<String, String>,
    ends: Map<String, String>,
    enabled: Boolean,
    onStartChange: (String) -> Unit,
    onEndChange: (String) -> Unit,
    onCustomChange: (Boolean) -> Unit,
    onCampsiteStartChange: (String, String) -> Unit,
    onCampsiteEndChange: (String, String) -> Unit,
    compact: Boolean = false,
    dateTimeField: @Composable (String, String, (String) -> Unit, String, Boolean) -> Unit =
        { label, value, onChange, tag, fieldEnabled ->
            LotteryDateTimeFields(label, value, onChange, tag, fieldEnabled)
        }
) {
    Column(verticalArrangement = Arrangement.spacedBy(AppLayout.Small)) {
        val startLabel = if (compact) "Starts" else "Booking Starts"
        val endLabel = if (compact) "Ends" else "Booking Ends"
        if (!compact || customPeriods) {
            Text(
                "Default booking period",
                style = if (compact) MaterialTheme.typography.titleSmall else LocalTextStyle.current
            )
        }
        dateTimeField(startLabel, bookingStart, onStartChange, "pickBookingStart", enabled)
        dateTimeField(endLabel, bookingEnd, onEndChange, "pickBookingEnd", enabled)
        if (compact) HorizontalDivider()
        Row(
            modifier = Modifier.fillMaxWidth()
                .then(if (compact) Modifier.heightIn(min = 48.dp) else Modifier)
                .toggleable(
                    customPeriods, enabled = enabled,
                    role = if (compact) Role.Switch else Role.Checkbox,
                    onValueChange = onCustomChange
                )
                .testTag("customBookingPeriods"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (compact) {
                Text(
                    "Set dates per campsite",
                    modifier = Modifier.weight(1f).padding(end = AppLayout.Small),
                    style = MaterialTheme.typography.titleSmall
                )
                Switch(customPeriods, onCheckedChange = null, enabled = enabled)
            } else {
                Checkbox(customPeriods, onCheckedChange = null, enabled = enabled)
                Text("Choose separate periods for each campsite", modifier = Modifier.weight(1f))
            }
        }
        if (customPeriods) campsiteIds.forEach { id ->
            if (compact) HorizontalDivider()
            Text(id, style = if (compact) MaterialTheme.typography.titleSmall else LocalTextStyle.current)
            dateTimeField(startLabel, starts[id] ?: bookingStart,
                { onCampsiteStartChange(id, it) }, "campsiteBookingStart_$id", enabled)
            dateTimeField(endLabel, ends[id] ?: bookingEnd,
                { onCampsiteEndChange(id, it) }, "campsiteBookingEnd_$id", enabled)
        }
    }
}
