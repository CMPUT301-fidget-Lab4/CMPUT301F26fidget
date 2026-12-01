package com.example.myapplication.frontEnd.screens.campsiteViews

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.LotteryViews.lotteryInfoDateFormat
import com.example.myapplication.frontEnd.screens.LotteryViews.lotteryRegistrationStatus
import com.example.myapplication.frontEnd.screens.LotteryViews.waitlistSummary
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AdaptiveDatePickerDialog
import com.example.myapplication.frontEnd.theme.AppLayout
import com.example.myapplication.frontEnd.viewcontroller.isCoHostOpportunityFor
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Displays the [campsites] supplied by either Search for campsites or View my campsites.
 * Tapping a row calls [onOpenCampsite] with the campsite's document ID.
 *
 * @param onRegisterCampsite Shows the registration button when the route supplies this action.
 * @param currentLottery Supplies each row's lottery summary.
 * @param bookingSchedules Loaded stay windows and the status of the latest availability check.
 * @param onRetrySchedules Requests another availability check after a schedule load failure.
 * @param onBack Returns to the dashboard.
 * @param enableSearch Enables the shared name search, filters, and map for the supplied campsites.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CampsiteListScreen(
    campsites: Map<String, Campsite>,
    onOpenCampsite: (String) -> Unit,
    onBack: () -> Unit,
    currentLottery: (Campsite) -> Lottery?,
    onRegisterCampsite: (() -> Unit)? = null,
    bookingSchedules: BookingScheduleRepository.Catalog = BookingScheduleRepository.Catalog(),
    onRetrySchedules: () -> Unit = {},
    enableSearch: Boolean = false,
    onAdminImageView: () -> Unit,
    currentUser: User?
) {
    val coHostLotteries = if (currentUser?.userType?.trim().equals("campsite owner", ignoreCase = true)) {
        campsites.mapNotNull { (id, campsite) ->
            currentLottery(campsite)?.takeIf {
                it.acceptsCoHosts && it.campsiteIds.size < LotteryRepository.MAX_CO_HOSTED_LOTTERY_CAMPSITES
            }?.let { id to it }
        }
    } else emptyList()
    val now = coHostAvailabilityTime(coHostLotteries.map { it.second.period.registrationStart }.distinct())
    val coHostOpportunities = coHostLotteries.filter { (_, lottery) ->
        lottery.isCoHostOpportunityFor(currentUser, now)
    }.map { it.first }.toSet()
    if (enableSearch) {
        CampsiteSearch(
            campsites, bookingSchedules, onRetrySchedules, currentLottery,
            onOpenCampsite, onRegisterCampsite, onBack, currentUser = currentUser,
            onAdminImageView = onAdminImageView, coHostOpportunities = coHostOpportunities
        )
        return
    }
    var filter by rememberSaveable(stateSaver = CampsiteFilterSaver) { mutableStateOf(CampsiteFilter()) }
    var draft by rememberSaveable(stateSaver = CampsiteFilterSaver) { mutableStateOf(CampsiteFilter()) }
    var showDatePicker by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val shownCampsites = campsites.entries.filter { (id, campsite) ->
        matchesLocation(campsite, filter.location) &&
            matchesCapacity(campsite, filter.capacity) &&
            matchesDate(id, campsite, filter.date, bookingSchedules.byCampsite)
    }
    AdaptiveContent {
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("campsiteListScroll"),
            contentPadding = PaddingValues(AppLayout.Medium),
            verticalArrangement = Arrangement.spacedBy(AppLayout.Medium),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            item("availability") {
                val availability = if (filter.date != null) bookingSchedules.availabilityMessage() else null
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(availability ?: "Displaying ${shownCampsites.size} campsites")
                    if (filter.date != null && bookingSchedules.error != null) {
                        TextButton(onClick = onRetrySchedules) { Text("Retry date availability") }
                    }
                }
            }
            item("filters") {
                FilterBar(
                    draft = draft,
                    onDraftChange = { draft = it },
                    onChooseDate = {
                        focusManager.clearFocus()
                        showDatePicker = true
                    },
                    onApply = {
                        filter = draft
                        focusManager.clearFocus()
                    },
                    onReset = {
                        val emptyFilter = CampsiteFilter()
                        draft = emptyFilter
                        filter = emptyFilter
                        focusManager.clearFocus()
                    }
                )
            }
            item("actions") {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(AppLayout.Small, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
                ) {
                    if (onRegisterCampsite != null) {
                        Button(
                            onClick = onRegisterCampsite,
                            modifier = Modifier.testTag("registerNewCampsite")
                        ) { Text("Register a new campsite") }
                    }
                    Button(
                        onClick = onBack,
                        modifier = Modifier.testTag("returnFromCampsiteList")
                    ) { Text("Back To Main Screen") }
                }
            }
            items(shownCampsites, key = { "campsite:${it.key}" }) { (id, campsite) ->
                CampsiteListRow(
                    name = campsite.name,
                    occupancy = campsite.occupancy,
                    lottery = currentLottery(campsite),
                    onOpenCampsite = onOpenCampsite,
                    id = id,
                    acceptingCoHosts = id in coHostOpportunities
                )
            }
        }
    }
    if (showDatePicker) {
        AdaptiveDatePickerDialog(
            selectedDate = draft.date,
            onConfirm = {
                draft = draft.copy(date = it)
                showDatePicker = false
            },
            onDismiss = { showDatePicker = false }
        )
    }
}

/**
 * Shows one campsite's capacity and its current lottery summary. Tapping the row
 * sends its document [id] to [onOpenCampsite].
 */
@Composable
internal fun CampsiteListRow(
    name: String,
    occupancy: Int,
    lottery: Lottery?,
    onOpenCampsite: (String) -> Unit,
    id: String,
    address: String? = null,
    acceptingCoHosts: Boolean = false
) {
    Column(
        modifier = Modifier.fillMaxWidth()
            .clickable { onOpenCampsite(id) }
            .testTag("campsiteRow_$id")
    ) {
        Text(name)
        if (!address.isNullOrBlank()) Text(address)
        if (acceptingCoHosts) CoHostOpportunityBadge(id)
        Text("Campsite capacity: $occupancy people", modifier = Modifier.testTag("campsiteCapacity_$id"))
        if (lottery == null) {
            Text("No active lottery")
        } else {
            Text(waitlistSummary(lottery), modifier = Modifier.testTag("campsiteWaitlist_$id"))
            if (lottery.campsiteIds.size > 1) Text("Shared across ${lottery.campsiteIds.size} campsites")
            Text(lotteryRegistrationStatus(lottery, LocalDateTime.now(AlbertaTime.zone)))
            Text("Registration ends: ${lottery.period.registrationEnd.format(lotteryInfoDateFormat)} (Alberta time)")
        }
    }
}

/** Explains how loading, cached schedules or a refresh failure affect the date filter. Returns null for a current catalog. */
internal fun BookingScheduleRepository.Catalog.availabilityMessage(): String? = when {
    error != null && schedules == null -> "Couldn't verify date availability. Showing matches without date filtering."
    error != null -> "Couldn't refresh date availability. Showing previously loaded matches."
    checking && schedules == null -> "Checking date availability. Showing matches without date filtering."
    checking -> "Checking date availability. Showing previously loaded matches."
    fromCache -> "Showing saved date availability. Connect to verify these matches."
    else -> null
}

/** Search criteria shared by the draft and applied filters. A blank location or null date or capacity leaves that criterion open. */
data class CampsiteFilter(
    val location: String = "",
    val date: LocalDate? = null,
    val capacity: Int? = null
)

/** Stores both draft and applied filter values across recreation using strings that Compose can save. */
private val CampsiteFilterSaver = listSaver<CampsiteFilter, String>(
    save = { listOf(it.location, it.date?.toString().orEmpty(), it.capacity?.toString().orEmpty()) },
    restore = {
        CampsiteFilter(
            location = it[0],
            date = it[1].takeIf(String::isNotEmpty)?.let(LocalDate::parse),
            capacity = it[2].toIntOrNull()
        )
    }
)

/** Every word typed must appear somewhere in the campsite's address. */
internal fun matchesLocation(campsite: Campsite, query: String): Boolean {
    val words = query.lowercase().split(Regex("[\\s,]+")).filter { it.isNotBlank() }
    if (words.isEmpty()) return true
    val address = campsite.location?.address?.lowercase() ?: return false
    return words.all { it in address }
}

/** Campsite holds at least the requested number of people. */
internal fun matchesCapacity(campsite: Campsite, minimum: Int?): Boolean =
    minimum == null || campsite.occupancy >= minimum

/**
 * Checks whether a stay window has room for the requested night using the same booking rules as
 * public campsite search. Before schedules load, location and capacity matches remain visible.
 */
internal fun matchesDate(
    id: String,
    campsite: Campsite,
    date: LocalDate?,
    schedules: Map<String, List<BookingSchedule<Lottery>>>?
): Boolean {
    if (date == null || schedules == null) return true // no date chosen, or schedules not loaded yet
    return schedules[id].orEmpty().hasSearchAvailability(
        id, date.atStartOfDay(), date.plusDays(1).atStartOfDay(), campsite.occupancy
    )
}

/** Edits [draft] and emits separate Apply and Reset events so typing alone keeps the currently displayed results. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterBar(
    draft: CampsiteFilter,
    onDraftChange: (CampsiteFilter) -> Unit,
    onChooseDate: () -> Unit,
    onApply: () -> Unit,
    onReset: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
    ) {
        OutlinedTextField(
            value = draft.location,
            onValueChange = { onDraftChange(draft.copy(location = it)) },
            label = { Text("Location") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("filterLocation")
        )
        CampsiteFieldPair(
            first = { field ->
                OutlinedButton(onClick = onChooseDate, modifier = field.testTag("filterDate")) {
                    Text(draft.date?.let { "Date: $it" } ?: "Choose date")
                }
            },
            second = { field ->
                OutlinedTextField(
                    value = draft.capacity?.toString() ?: "",
                    onValueChange = { text ->
                        onDraftChange(draft.copy(capacity = text.filter(Char::isDigit).toIntOrNull()))
                    },
                    label = { Text("Minimum Capacity") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = field.testTag("filterCapacity")
                )
            }
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(AppLayout.Small, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
        ) {
            Button(onClick = onApply, modifier = Modifier.testTag("filterApply")) { Text("Filter") }
            TextButton(onClick = onReset, modifier = Modifier.testTag("filterReset")) { Text("Reset") }
        }
    }
}
