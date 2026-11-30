package com.example.myapplication.frontEnd.screens.ReservationBookingViews

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.features.booking.BookingSchedule.Booking
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.LotteryViews.BookingPeriodFields
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * Loads and edits default and per-campsite booking periods for a selected lottery.
 *
 * Administrators can edit any listed lottery and may save a window that starts before
 * registration closes. Owners must own every participating campsite, preserve existing stays,
 * and start booking at or after registration closes.
 *
 * @param onSaved Optional action after the schedule saves. If absent, the form returns to selection.
 * @param onBack Leaves the editor when the selection is closed.
 */
@Composable
internal fun ManageBookingPeriodsScreen(
    user: User,
    campsites: Map<String, Campsite>,
    repository: LotteryRepository,
    scheduleRepository: BookingScheduleRepository,
    onSaved: (() -> Unit)? = null,
    onBack: () -> Unit
) {
    val role = user.userType.trim().lowercase()
    if (role !in setOf("admin", "campsite owner")) return
    val admin = role == "admin"
    val lotterySnapshot by repository.snapshots.collectAsState()
    val lotteries = lotterySnapshot.allLotteries.values
        .filter { lottery ->
            lottery.campsiteIds.isNotEmpty() && lottery.campsiteIds.all { id -> admin || campsites[id]?.ownerID == user.deviceID }
        }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var savedMessage by remember { mutableStateOf<String?>(null) }
    val lottery = lotteries.firstOrNull { it.id == selectedId }
    var retry by remember(selectedId) { mutableIntStateOf(0) }
    var loading by remember(selectedId, retry) { mutableStateOf(lottery != null) }
    var schedule by remember(selectedId, retry) { mutableStateOf<BookingSchedule<Lottery>?>(null) }
    if (lottery != null) {
        DisposableEffect(lottery.id, retry, scheduleRepository) {
            var active = true
            scheduleRepository.getSchedule(lottery.id) { result ->
                if (active) {
                    schedule = result
                    loading = false
                }
            }
            onDispose { active = false }
        }
    }
    var start by remember(selectedId, schedule != null) { mutableStateOf(schedule?.bookingStart?.toString().orEmpty()) }
    var end by remember(selectedId, schedule != null) { mutableStateOf(schedule?.bookingEnd?.toString().orEmpty()) }
    var custom by remember(selectedId, schedule != null) { mutableStateOf(schedule?.campsitePeriods?.isNotEmpty() == true) }
    var starts by remember(selectedId, schedule != null) { mutableStateOf(schedule?.campsitePeriods.orEmpty().mapValues { it.value.startDate.toString() }) }
    var ends by remember(selectedId, schedule != null) { mutableStateOf(schedule?.campsitePeriods.orEmpty().mapValues { it.value.endDate.toString() }) }

    val goBack = {
        if (selectedId != null) {
            selectedId = null
            error = null
        } else onBack()
    }
    BackHandler { if (!saving) goBack() }
    val focusManager = LocalFocusManager.current
    val scrollState = key(selectedId) { rememberScrollState() }
    AdaptiveContent(maxWidth = AppLayout.FormWidth) {
        Column(
            modifier = Modifier.fillMaxSize().padding(AppLayout.Medium).testTag("bookingPeriodsScreen"),
            verticalArrangement = Arrangement.spacedBy(AppLayout.Medium)
        ) {
            Text("Manage booking periods", style = MaterialTheme.typography.headlineSmall)
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
            ) {
                if (lottery == null) {
                    savedMessage?.let { Text(it, modifier = Modifier.testTag("bookingPeriodsSaved")) }
                    when {
                        lotteries.isNotEmpty() -> Text("Choose a lottery to edit its booking window.")
                        lotterySnapshot.listenerError != null -> {
                            Text("Couldn't load lotteries.")
                            TextButton(onClick = { repository.startListening() }) { Text("Retry") }
                        }
                        !lotterySnapshot.lotteriesLoaded -> Text("Loading lotteries…")
                        else -> Text("No lotteries available to edit.")
                    }
                    lotteries.forEach { item ->
                        OutlinedButton(
                            onClick = {
                                selectedId = item.id
                                error = null
                                savedMessage = null
                            },
                            modifier = Modifier.fillMaxWidth().testTag("manageLottery_${item.id}")
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(item.campsiteIds.joinToString(), style = MaterialTheme.typography.titleMedium)
                                Text("${if (item.drawn) "Drawn" else "Registration"}: ${item.period.registrationStart.toLocalDate()} to ${item.period.registrationEnd.toLocalDate()}")
                            }
                        }
                    }
                } else if (loading) {
                    Text("Loading booking periods for ${lottery.campsiteIds.joinToString()}…")
                } else if (schedule == null) {
                    Text("Couldn't load the selected booking schedule.")
                    TextButton(onClick = { retry++ }) { Text("Retry") }
                } else {
                    Text(lottery.campsiteIds.joinToString())
                    val registrationEnd = lottery.period.registrationEnd
                    val registrationCloses = registrationEnd.format(registrationEndFormat)
                    if (admin) {
                        Text("Registration closes on $registrationCloses Alberta time.")
                        val bookingStarts = listOf(start) + if (custom) lottery.campsiteIds.map { starts[it] ?: start } else emptyList()
                        if (bookingStarts.any { value ->
                                runCatching { LocalDateTime.parse(value) }.getOrNull()?.isBefore(registrationEnd) == true
                            }
                        ) {
                            Text(
                                "A booking period starts before registration closes. You can still save.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("earlyBookingPeriodNotice")
                            )
                        }
                    } else {
                        Text("Booking can start at or after registration closes on $registrationCloses Alberta time.")
                        Text("Existing reservations must remain inside their campsite's booking period.")
                    }
                    BookingPeriodFields(lottery.campsiteIds, start, end, custom, starts, ends, !saving,
                        { start = it; error = null }, { end = it; error = null }, { custom = it; error = null },
                        { id, value -> starts = starts + (id to value); error = null },
                        { id, value -> ends = ends + (id to value); error = null },
                        dateTimeField = { label, value, onChange, tag, enabled ->
                            BookingDateTimeInputs(label, value, onChange, tag, enabled)
                        })
                }
            }
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("bookingPeriodEditError"))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(AppLayout.Small)) {
                TextButton(onClick = goBack, enabled = !saving, modifier = Modifier.testTag("bookingPeriodsBack")) {
                    Text("Back")
                }
                if (lottery != null && schedule != null) {
                    Button(
                        enabled = !saving,
                        modifier = Modifier.testTag("saveBookingPeriods"),
                        onClick = {
                            focusManager.clearFocus()
                            val parsed = runCatching {
                                val requiredRegistrationEnd = lottery.period.registrationEnd.takeUnless { admin }
                                val default = parseBookingPeriod(start, end, requiredRegistrationEnd)
                                val overrides = if (custom) lottery.campsiteIds.associateWith { id ->
                                    parseBookingPeriod(starts[id] ?: start, ends[id] ?: end, requiredRegistrationEnd, id)
                                } else emptyMap()
                                default to overrides
                            }
                            parsed.onFailure { error = it.message ?: "Select valid dates." }
                                .onSuccess { (default, overrides) ->
                                    saving = true
                                    repository.updateBookingPeriods(
                                        user, lottery.campsiteIds.first(), default.startDate, default.endDate, overrides,
                                        lotteryId = lottery.id
                                    ).addOnSuccessListener {
                                        // CampsiteRepository's Firestore listener loads the saved schedule.
                                        // TODO(notifications): Notify affected owners and entrants after booking periods change.
                                        saving = false
                                        if (onSaved != null) onSaved()
                                        else {
                                            selectedId = null
                                            savedMessage = "Booking periods updated."
                                        }
                                    }.addOnFailureListener {
                                        saving = false
                                        error = it.message ?: "Could not save booking periods."
                                    }
                                }
                        }
                    ) { Text(if (saving) "Saving…" else "Save booking periods") }
                }
            }
        }
    }
}

private val registrationEndFormat = DateTimeFormatter.ofPattern("MMM d, yyyy 'at' HH:mm")

/**
 * Parses a booking period and applies the shared booking date rules.
 *
 * @param registrationEnd Earliest permitted start for owner edits, or null for admin edits.
 * @param campsiteId Campsite whose override is being parsed, or empty for the default period.
 * @throws IllegalArgumentException If either input cannot be parsed or the resulting period is invalid.
 */
private fun parseBookingPeriod(
    start: String,
    end: String,
    registrationEnd: LocalDateTime?,
    campsiteId: String = ""
): Booking {
    val label = campsiteId.ifBlank { "Default booking period" }
    val dates = try {
        LocalDateTime.parse(start) to LocalDateTime.parse(end)
    } catch (_: DateTimeParseException) {
        throw IllegalArgumentException("$label. Enter dates as YYYY-MM-DD and times as HH:mm in 24-hour format.")
    }
    Booking.validationError(dates.first, dates.second, registrationEnd)
        ?.let { throw IllegalArgumentException("$label. $it") }
    return Booking(campsiteId = campsiteId, startDate = dates.first, endDate = dates.second)
}

/**
 * Edits date and time separately while retaining a combined draft for save-time validation.
 *
 * @param onChange Receives an ISO-shaped draft, including incomplete input.
 */
@Composable
private fun BookingDateTimeInputs(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    tag: String,
    enabled: Boolean
) {
    val date = value.substringBefore('T')
    val time = value.substringAfter('T', "")
    Text(label, style = MaterialTheme.typography.titleSmall)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(AppLayout.Small)) {
        OutlinedTextField(
            value = date,
            onValueChange = { onChange("${it}T$time") },
            label = { Text("Date (YYYY-MM-DD)") },
            enabled = enabled,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.weight(1.3f).testTag("${tag}DateInput")
        )
        OutlinedTextField(
            value = time,
            onValueChange = { onChange("${date}T$it") },
            label = { Text("Time (HH:mm)") },
            enabled = enabled,
            singleLine = true,
            modifier = Modifier.weight(1f).testTag("${tag}TimeInput")
        )
    }
}
