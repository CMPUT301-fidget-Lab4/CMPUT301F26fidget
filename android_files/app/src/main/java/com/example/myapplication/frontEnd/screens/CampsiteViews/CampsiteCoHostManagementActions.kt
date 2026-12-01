package com.example.myapplication.frontEnd.screens.campsiteViews

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.myapplication.features.booking.BookingSchedule.Booking
import com.example.myapplication.frontEnd.screens.LotteryViews.LotteryDateTimeFields
import com.example.myapplication.frontEnd.screens.LotteryViews.lotteryInfoDateFormat
import com.example.myapplication.frontEnd.theme.AppLayout
import com.example.myapplication.frontEnd.viewcontroller.CampsiteCoHostManagement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDateTime

/** Shows the contributor's date editor and withdrawal confirmation while registration is pending. */
@Composable
internal fun CampsiteCoHostManagementActions(
    management: CampsiteCoHostManagement?,
    onSave: suspend (CampsiteCoHostManagement, Booking?) -> Unit
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by rememberSaveable { mutableStateOf<String?>(null) }
    val coroutine = rememberCoroutineScope()

    result?.let { Text(it, modifier = Modifier.testTag("coHostManagementResult")) }
    if (management == null) return

    fun submit(period: Booking?) {
        saving = true
        error = null
        result = null
        coroutine.launch {
            try {
                onSave(management, period)
                editing = false
                leaving = false
                result = if (period == null) "Your campsite left the lottery." else "Booking times updated."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = (failure as? IllegalStateException)?.message
                    ?: (failure.cause as? IllegalStateException)?.message
                    ?: "Could not save your changes. Try again."
            } finally {
                saving = false
            }
        }
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(AppLayout.Small)) {
        if (management.editablePeriod != null) {
            OutlinedButton(
                onClick = { error = null; editing = true },
                modifier = Modifier.testTag("editCoHostBookingTimes")
            ) { Text("Edit my booking times") }
        }
        TextButton(
            onClick = { error = null; leaving = true },
            modifier = Modifier.testTag("leaveCoHostedLottery")
        ) { Text("Leave co-host lottery") }
    }

    val period = management.editablePeriod
    if (editing && period != null) {
        var start by rememberSaveable(period.startDate) { mutableStateOf(period.startDate.toString()) }
        var end by rememberSaveable(period.endDate) { mutableStateOf(period.endDate.toString()) }
        AlertDialog(
            onDismissRequest = { if (!saving) editing = false },
            title = { Text("Edit booking times") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
                ) {
                    Text("Registration closes ${management.registrationEnd.format(lotteryInfoDateFormat)} (Alberta time).")
                    LotteryDateTimeFields("Booking starts", start, { start = it; error = null }, "coHostEditStart", !saving)
                    LotteryDateTimeFields("Booking ends", end, { end = it; error = null }, "coHostEditEnd", !saving)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val from = LocalDateTime.parse(start)
                    val to = LocalDateTime.parse(end)
                    val validation = Booking.validationError(from, to, management.registrationEnd)
                    if (validation == null) submit(Booking(campsiteId = management.campsiteId, startDate = from, endDate = to))
                    else error = validation
                }, enabled = !saving, modifier = Modifier.testTag("saveCoHostBookingTimes")) {
                    Text(if (saving) "Saving…" else "Save")
                }
            },
            dismissButton = { TextButton(onClick = { editing = false }, enabled = !saving) { Text("Cancel") } }
        )
    }
    if (leaving) {
        AlertDialog(
            onDismissRequest = { if (!saving) leaving = false },
            title = { Text("Leave co-host lottery?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(AppLayout.Small)) {
                    Text("Your campsite will be removed from this lottery.")
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { submit(null) }, enabled = !saving,
                    modifier = Modifier.testTag("confirmLeaveCoHostedLottery")
                ) { Text(if (saving) "Leaving…" else "Leave lottery") }
            },
            dismissButton = { TextButton(onClick = { leaving = false }, enabled = !saving) { Text("Cancel") } }
        )
    }
}
