package com.example.myapplication.frontEnd.screens.campsiteViews

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.frontEnd.screens.LotteryViews.lotteryInfoDateFormat
import com.example.myapplication.frontEnd.theme.AppLayout
import com.example.myapplication.frontEnd.viewcontroller.CampsiteCoHostingOptions
import com.example.myapplication.frontEnd.viewcontroller.CoHostCampsiteChoice
import java.time.Duration
import java.time.LocalDateTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Updates the visible co-host opportunity when its deadline passes while the screen is open. */
@Composable
internal fun coHostAvailabilityTime(deadlines: List<LocalDateTime>): LocalDateTime {
    var now by remember(deadlines) { mutableStateOf(LocalDateTime.now(AlbertaTime.zone)) }
    val nextDeadline = deadlines.filter { it.isAfter(now) }.minOrNull()
    LaunchedEffect(nextDeadline) {
        if (nextDeadline == null) return@LaunchedEffect
        while (true) {
            val remaining = Duration.between(LocalDateTime.now(AlbertaTime.zone), nextDeadline)
            if (remaining <= Duration.ZERO) break
            delay(remaining.toMillis().coerceIn(1L, 60_000L))
        }
        now = LocalDateTime.now(AlbertaTime.zone)
    }
    return now
}

@Composable
internal fun CoHostOpportunityBadge(campsiteId: String) {
    Surface(
        modifier = Modifier.testTag("coHostOpportunity_$campsiteId"),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Text(
            "Accepting co-hosts",
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium
        )
    }
}

private enum class CoHostChange { ADD, REMOVE }

/** Lets a campsite owner confirm one or several contributions to the displayed lottery. */
@Composable
internal fun CampsiteCoHostSection(
    options: CampsiteCoHostingOptions?,
    onChange: suspend (CampsiteCoHostingOptions, List<CoHostCampsiteChoice>, Boolean) -> String
) {
    var change by rememberSaveable(options?.lotteryId) { mutableStateOf<CoHostChange?>(null) }
    var selectedIds by rememberSaveable(options?.lotteryId) { mutableStateOf(arrayListOf<String>()) }
    var saving by remember { mutableStateOf(false) }
    var result by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    if (options == null && result == null) return
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AppLayout.Small),
        horizontalAlignment = Alignment.Start
    ) {
        if (options != null) {
            HorizontalDivider()
            Text("Co-host this lottery", style = MaterialTheme.typography.titleSmall)
            when {
                options.stayWindow == null -> Text("Booking times for added campsites are unavailable.")
                options.remainingSlots == 0 -> Text("This lottery has reached its campsite limit.")
                options.available.isEmpty() -> Text("You have no campsites available for these dates.")
            }
            Button(
                onClick = { change = CoHostChange.ADD; selectedIds = arrayListOf() },
                enabled = !saving && options.available.isNotEmpty(),
                modifier = Modifier.testTag("addMyCampsites")
            ) { Text("Add my campsites") }
            if (options.contributed.isNotEmpty()) {
                OutlinedButton(
                    onClick = { change = CoHostChange.REMOVE; selectedIds = arrayListOf() },
                    enabled = !saving,
                    modifier = Modifier.testTag("removeMyCampsites")
                ) { Text("Remove my campsites") }
            }
        }
        result?.let { Text(it, modifier = Modifier.testTag("coHostChangeResult")) }
    }

    val currentChange = change ?: return
    if (options == null) return
    val add = currentChange == CoHostChange.ADD
    val choices = if (add) options.available else options.contributed
    val selected = choices.filter { it.id in selectedIds }
    val selectionLimit = if (add) minOf(options.remainingSlots, choices.size) else choices.size
    val dismiss: () -> Unit = { if (!saving) change = null }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(if (add) "Add my campsites" else "Remove my campsites") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
            ) {
                if (add) {
                    options.stayWindow?.let { stay ->
                        Text("Booking times for selected campsites", style = MaterialTheme.typography.titleSmall)
                        Text("${stay.startDate.format(lotteryInfoDateFormat)} to " +
                            "${stay.endDate.format(lotteryInfoDateFormat)} (Alberta time)")
                    }
                    Text("You can add up to $selectionLimit campsites.")
                } else {
                    Text("Choose the campsites you want to withdraw before registration opens.")
                }
                for (choice in choices) {
                    val checked = choice.id in selectedIds
                    val enabled = !saving && (checked || selected.size < selectionLimit)
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .testTag("coHostChoice_${choice.id}")
                            .toggleable(checked, enabled = enabled, role = Role.Checkbox) { select ->
                                selectedIds = ArrayList(if (select) selectedIds + choice.id else selectedIds - choice.id)
                            },
                        horizontalArrangement = Arrangement.spacedBy(AppLayout.Small),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked, onCheckedChange = null, enabled = enabled)
                        Text(choice.name)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    saving = true
                    result = null
                    scope.launch {
                        try {
                            result = onChange(options, selected, add)
                            change = null
                        } finally {
                            saving = false
                        }
                    }
                },
                enabled = !saving && selected.isNotEmpty() && selected.size <= selectionLimit,
                modifier = Modifier.testTag("confirmCoHostChange")
            ) {
                Text(when {
                    saving -> "Saving…"
                    add -> "Add campsites"
                    else -> "Remove campsites"
                })
            }
        },
        dismissButton = { TextButton(onClick = dismiss, enabled = !saving) { Text("Cancel") } }
    )
}
