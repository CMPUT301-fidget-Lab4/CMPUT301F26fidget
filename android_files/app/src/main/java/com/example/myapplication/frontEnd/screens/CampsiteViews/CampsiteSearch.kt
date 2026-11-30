/*
 * Implements campsite browsing by name, tag, capacity, address, and stay dates. The list and
 * map share the same query and applied filters. Approximate device location can sort the list
 * by distance or center the map.
 *
 * Date matches are provisional before an availability catalog loads. Campsites with missing
 * or invalid coordinates remain in list results, and missing map tiles fall back to a grid.
 */

/*
 * OpenAI Codex generated most of the campsite search and map implementation.
 * https://openai.com/codex/
 */

package com.example.myapplication.frontEnd.screens.campsiteViews

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.location.LocationManager
import android.net.http.HttpResponseCache
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.features.booking.BookingSchedule
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.campsite.Coordinates
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AdaptiveDatePickerDialog
import com.example.myapplication.frontEnd.theme.AppLayout
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.tan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** A campsite paired with the repository document [id] used for selection and details navigation. */
internal data class SearchCampsite(val id: String, val campsite: Campsite)

/**
 * The text in the search field and the optional campsite selected from its suggestions.
 *
 * @property text The text shown in the field, including the campsite name after selection.
 * @property selectedId The chosen campsite's document ID. A null ID enables free-text matching.
 */
internal data class CampsiteSearchQuery(val text: String = "", val selectedId: String? = null) {
    /** Replaces the field text and clears the previous suggestion selection. An empty string resets the query. */
    fun edit(text: String) = CampsiteSearchQuery(text)

    /** Shows the suggestion's name and matches only its document ID, even when names are shared. */
    fun select(result: SearchCampsite) = CampsiteSearchQuery(result.campsite.name, result.id)
}

/**
 * Optional filters shared by the list, map, and filter editor.
 *
 * @property tags Tag labels the campsite must all have.
 * @property minimum Inclusive lower capacity bound as entered in the editor. Blank leaves it open.
 * @property maximum Inclusive upper capacity bound as entered in the editor. Blank leaves it open.
 * @property firstNight The first night of a requested stay. Null leaves dates unrestricted.
 * @property lastNight The inclusive last night of the stay. Null uses [firstNight] for a one-night stay.
 * @property location An optional address query.
 */
internal data class CampsiteSearchFilters(
    val tags: Set<String> = emptySet(),
    val minimum: String = "",
    val maximum: String = "",
    val firstNight: LocalDate? = null,
    val lastNight: LocalDate? = null,
    val location: String = ""
) {
    /** Parses the lower bound. Blank and malformed input return null. */
    val minimumCapacity get() = minimum.trim().toIntOrNull()

    /** Parses the upper bound. Blank and malformed input return null. */
    val maximumCapacity get() = maximum.trim().toIntOrNull()

    /** The first capacity or date error to show in the editor, or null when the filters can be applied. */
    val validationMessage: String?
        get() {
            val min = minimumCapacity
            val max = maximumCapacity
            return when {
                minimum.isNotBlank() && (min == null || min < 0) ->
                    "Enter a whole number of 0 or more for minimum capacity."
                maximum.isNotBlank() && (max == null || max < 0) ->
                    "Enter a whole number of 0 or more for maximum capacity."
                min != null && max != null && min > max ->
                    "Minimum capacity cannot exceed maximum capacity."
                lastNight != null && firstNight == null -> "Choose the first night of your stay."
                firstNight != null && lastNight != null && lastNight < firstNight ->
                    "The last night must be on or after the first night."
                (lastNight ?: firstNight) == LocalDate.MAX -> "Choose an earlier last night."
                else -> null
            }
        }
}

/** Matches runs of whitespace, including Unicode separators pasted into the search field. */
private val searchWhitespace = Regex("[\\s\\p{Z}]+")

/**
 * Normalizes case and spacing for name and tag comparisons.
 *
 * @receiver The raw query, campsite name, or tag label.
 */
private fun String.searchKey() = trim().replace(searchWhitespace, " ").lowercase()

/**
 * Applies the name query or selected ID together with every active filter. Prefix name matches
 * come before other substring matches, and ties keep the order of [campsites].
 *
 * @param campsites The browse catalog keyed by campsite document ID.
 * @param query Free-text input or a selected campsite ID.
 * @param filters Applied criteria. Invalid criteria yield an empty result.
 * @param schedules Availability grouped by campsite ID. A null catalog leaves date availability
 * unverified and preserves matches for the remaining criteria.
 */
internal fun searchCampsites(
    campsites: Map<String, Campsite>,
    query: CampsiteSearchQuery,
    filters: CampsiteSearchFilters = CampsiteSearchFilters(),
    schedules: Map<String, List<BookingSchedule<Lottery>>>? = null
): List<SearchCampsite> {
    if (filters.validationMessage != null) return emptyList()
    val text = query.text.searchKey()
    val tags = filters.tags.map(String::searchKey)
    val minimum = filters.minimumCapacity
    val maximum = filters.maximumCapacity
    val firstNight = filters.firstNight
    val lastNight = filters.lastNight ?: firstNight
    val start = firstNight?.atStartOfDay()
    val checkout = lastNight?.plusDays(1)?.atStartOfDay()
    return campsites.asSequence()
        .filter { (id, campsite) ->
            val matchesName = if (query.selectedId != null) id == query.selectedId
                else text.isEmpty() || campsite.name.searchKey().contains(text)
            matchesName &&
                (minimum == null || campsite.occupancy >= minimum) &&
                (maximum == null || campsite.occupancy <= maximum) &&
                matchesLocation(campsite, filters.location) &&
                (tags.isEmpty() || campsite.tags.map(String::searchKey).containsAll(tags)) &&
                (start == null || checkout == null || schedules == null ||
                    schedules[id].orEmpty().hasSearchAvailability(id, start, checkout, campsite.occupancy))
        }
        .map { (id, campsite) -> SearchCampsite(id, campsite) }
        .toList()
        .let { matches ->
            if (text.isEmpty() || query.selectedId != null) matches
            else matches.sortedByDescending { it.campsite.name.searchKey().startsWith(text) }
        }
}

/**
 * Checks whether a single schedule covers the stay, counting confirmed stays from the other schedules.
 *
 * @receiver Schedules indexed for the requested campsite, including any bookings that affect capacity.
 * @param start Check-in at the start of the first requested night.
 * @param checkout Exclusive end at the start of the day after the last requested night.
 * @param occupancy Maximum number of overlapping bookings the campsite can hold.
 */
internal fun List<BookingSchedule<Lottery>>.hasSearchAvailability(
    campsiteId: String,
    start: LocalDateTime,
    checkout: LocalDateTime,
    occupancy: Int
): Boolean = any { schedule ->
    val otherBookings = filter { it !== schedule }.flatMap { it.getBookings() }
    schedule.isStayAvailable(campsiteId, start, checkout, occupancy, otherBookings)
}

/**
 * Sorts by great-circle distance from [nearby] and places entries without valid coordinates last.
 *
 * @receiver Search matches in their original ranking.
 * @return The original order when the origin is missing or invalid, otherwise nearest first.
 */
internal fun List<SearchCampsite>.nearestFirst(nearby: Coordinates?): List<SearchCampsite> {
    if (nearby == null || !nearby.isValid()) return this
    val latitude = Math.toRadians(nearby.latitude)
    return sortedBy { result ->
        val point = result.searchCoordinates() ?: return@sortedBy Double.POSITIVE_INFINITY
        val otherLatitude = Math.toRadians(point.latitude)
        val halfLatitude = sin((otherLatitude - latitude) / 2)
        val halfLongitude = sin(Math.toRadians(point.longitude - nearby.longitude) / 2)
        // The haversine term is monotonic with great-circle distance.
        halfLatitude * halfLatitude + cos(latitude) * cos(otherLatitude) * halfLongitude * halfLongitude
    }
}

/** Saves the field text and selected ID in a form Compose can restore. */
private val QuerySaver = listSaver<CampsiteSearchQuery, String>(
    save = { listOf(it.text, it.selectedId.orEmpty()) },
    restore = { CampsiteSearchQuery(it[0], it[1].ifEmpty { null }) }
)

/** Saves draft or applied filters across screen recreation, including incomplete field input. */
private val FiltersSaver = listSaver<CampsiteSearchFilters, String>(
    save = {
        listOf(it.minimum, it.maximum, it.firstNight?.toString().orEmpty(), it.lastNight?.toString().orEmpty(),
            it.location) + it.tags
    },
    restore = {
        CampsiteSearchFilters(
            minimum = it[0],
            maximum = it[1],
            firstNight = it[2].takeIf(String::isNotEmpty)?.let(LocalDate::parse),
            lastNight = it[3].takeIf(String::isNotEmpty)?.let(LocalDate::parse),
            location = it[4],
            tags = it.drop(5).toSet()
        )
    }
)

/** Restores the approximate origin selected for nearby browsing. */
private val NearbySaver = listSaver<Coordinates?, Double>(
    save = { if (it == null) emptyList() else listOf(it.latitude, it.longitude) },
    restore = { Coordinates(it[0], it[1]) }
)

/**
 * Displays the public campsite browser. List and map share the same query and filters.
 *
 * @param campsites The current catalog keyed by campsite document ID.
 * @param bookingSchedules The latest availability catalog and its loading or refresh status.
 * @param onRetrySchedules Requests another availability check after a load failure.
 * @param currentLottery Supplies the existing lottery summary for a campsite row.
 * @param onOpenCampsite Opens the details for a campsite document ID.
 * @param onRegisterCampsite Opens campsite registration when supplied.
 * @param onBack Returns to the dashboard.
 */
@Composable
internal fun CampsiteSearch(
    campsites: Map<String, Campsite>,
    bookingSchedules: BookingScheduleRepository.Catalog,
    onRetrySchedules: () -> Unit,
    currentLottery: (Campsite) -> Lottery?,
    onOpenCampsite: (String) -> Unit,
    onRegisterCampsite: (() -> Unit)?,
    onBack: () -> Unit
) {
    var query by rememberSaveable(stateSaver = QuerySaver) { mutableStateOf(CampsiteSearchQuery()) }
    var filters by rememberSaveable(stateSaver = FiltersSaver) { mutableStateOf(CampsiteSearchFilters()) }
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var showMap by rememberSaveable { mutableStateOf(false) }
    var nearby by rememberSaveable(stateSaver = NearbySaver) { mutableStateOf<Coordinates?>(null) }
    var locationRequest by rememberSaveable { mutableStateOf(0) }
    val viewState = rememberSaveableStateHolder()
    val listState = rememberLazyListState()
    val focus = LocalFocusManager.current
    val location = rememberCampsiteLocation { point ->
        nearby = point
        locationRequest++
        listState.requestScrollToItem(0)
    }
    val tags = remember(campsites) {
        campsites.values.flatMap { it.tags }.map(String::trim).filter(String::isNotEmpty)
            .distinctBy(String::searchKey).sortedBy(String::searchKey)
    }
    val duplicateNames = remember(campsites) {
        campsites.values.groupingBy { it.name.searchKey() }.eachCount().filterValues { it > 1 }.keys
    }
    val schedules = bookingSchedules.byCampsite.takeUnless { bookingSchedules.fromCache && it.isNullOrEmpty() }
    val matches = remember(campsites, query, filters, schedules) {
        searchCampsites(campsites, query, filters, schedules)
    }
    val listMatches = remember(matches, nearby) { matches.nearestFirst(nearby) }
    val availability = if (filters.firstNight == null) null else if (schedules == null && bookingSchedules.fromCache) {
        "Date availability couldn’t be verified from saved schedules. Showing matches without date filtering."
    } else {
        bookingSchedules.availabilityMessage()
    }

    val header: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(AppLayout.Small)) {
            CampsiteNameField(query, matches, duplicateNames, onChange = {
                query = it
                listState.requestScrollToItem(0)
            })
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(AppLayout.Small),
                verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
            ) {
                OutlinedButton(
                    onClick = {
                        focus.clearFocus()
                        showFilters = true
                    },
                    modifier = Modifier.testTag("searchFilters")
                ) { Text("Filters") }
                SearchViewToggle(showMap) {
                    focus.clearFocus()
                    showMap = it
                }
            }
            ActiveSearchFilters(filters) {
                filters = it
                listState.requestScrollToItem(0)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(AppLayout.Small)) {
                TextButton(
                    onClick = {
                        focus.clearFocus()
                        location.request()
                    },
                    enabled = !location.locating,
                    modifier = Modifier.testTag("useCampsiteLocation")
                ) { Text(if (location.locating) "Finding location…" else "Use my location") }
                if (nearby != null) {
                    ClearFilterChip("Nearest first") {
                        nearby = null
                        listState.requestScrollToItem(0)
                    }
                }
                if (onRegisterCampsite != null) {
                    TextButton(onRegisterCampsite, Modifier.testTag("registerNewCampsite")) {
                        Text("Register a new campsite")
                    }
                }
                TextButton(onBack, Modifier.testTag("returnFromCampsiteList")) { Text("Back To Main Screen") }
            }
            location.status?.let {
                Text(it, Modifier.testTag("campsiteLocationStatus"), style = MaterialTheme.typography.bodySmall)
            }
            if (availability != null) {
                Text(availability, style = MaterialTheme.typography.bodySmall)
                if (bookingSchedules.error != null) {
                    TextButton(onRetrySchedules) { Text("Retry date availability") }
                }
            }
        }
    }

    AdaptiveContent {
        if (showMap) {
            viewState.SaveableStateProvider("map") {
                BoxWithConstraints(Modifier.fillMaxSize().padding(AppLayout.Medium)) {
                    val headerHeight = maxHeight * 0.5f
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(AppLayout.Small)) {
                        Column(Modifier.heightIn(max = headerHeight).verticalScroll(rememberScrollState())) {
                            header()
                            if (matches.isEmpty()) {
                                SearchEmptyState(campsites.isEmpty(), schedules != null && filters.firstNight != null)
                            }
                        }
                        CampsiteSearchMap(
                            results = matches,
                            selectedId = query.selectedId,
                            nearby = nearby,
                            locationRequest = locationRequest,
                            onOpenCampsite = onOpenCampsite,
                            modifier = Modifier.fillMaxWidth().weight(1f)
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("campsiteListScroll"),
                state = listState,
                contentPadding = PaddingValues(AppLayout.Medium),
                verticalArrangement = Arrangement.spacedBy(AppLayout.Medium)
            ) {
                item("search") { header() }
                item("summary") {
                    if (matches.isEmpty()) SearchEmptyState(campsites.isEmpty(), schedules != null && filters.firstNight != null)
                    else Text(
                        if (matches.size == 1) "Displaying 1 campsite" else "Displaying ${matches.size} campsites",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                items(listMatches, key = { "campsite:${it.id}" }) { result ->
                    CampsiteListRow(
                        name = result.campsite.name,
                        occupancy = result.campsite.occupancy,
                        lottery = currentLottery(result.campsite),
                        onOpenCampsite = onOpenCampsite,
                        id = result.id,
                        address = result.campsite.location?.address?.takeIf {
                            result.campsite.name.searchKey() in duplicateNames
                        }
                    )
                }
            }
        }
    }
    if (showFilters) {
        CampsiteSearchFilterDialog(filters, tags, onDismiss = { showFilters = false }) {
            filters = it
            showFilters = false
            listState.requestScrollToItem(0)
        }
    }
}

/** Shows why results are empty based on the catalog and the applied date filter. */
@Composable
private fun SearchEmptyState(emptyCatalog: Boolean, datesApplied: Boolean) {
    Text(
        when {
            emptyCatalog -> "No campsites are available to browse."
            datesApplied -> "No campsites with availability for these dates match your search."
            else -> "No campsites match your search."
        },
        style = MaterialTheme.typography.bodyMedium
    )
}

/**
 * Displays the search field and suggestions from the current filtered [matches].
 * Duplicate names include the campsite address when available.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CampsiteNameField(
    query: CampsiteSearchQuery,
    matches: List<SearchCampsite>,
    duplicateNames: Set<String>,
    onChange: (CampsiteSearchQuery) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    var suggestionsRequested by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val canSuggest = focused && query.text.isNotBlank() && query.selectedId == null && matches.isNotEmpty()
    val expanded = canSuggest && suggestionsRequested
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { suggestionsRequested = it }) {
        OutlinedTextField(
            value = query.text,
            onValueChange = {
                suggestionsRequested = true
                onChange(query.edit(it))
            },
            label = { Text("Search campsites") },
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = if (query.text.isNotEmpty() || query.selectedId != null) {
                {
                    IconButton(
                        onClick = {
                            suggestionsRequested = false
                            onChange(query.edit(""))
                        },
                        modifier = Modifier.testTag("clearCampsiteSearch")
                    ) { Icon(Icons.Default.Close, contentDescription = "Clear search") }
                }
            } else null,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                suggestionsRequested = false
                focus.clearFocus()
            }),
            modifier = Modifier.fillMaxWidth()
                .testTag("campsiteSearchQuery")
                .onFocusChanged {
                    focused = it.isFocused
                    if (focused) suggestionsRequested = true
                }
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable)
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { suggestionsRequested = false },
            modifier = Modifier.heightIn(max = 280.dp)
        ) {
            matches.take(12).forEach { result ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(result.campsite.name)
                            if (result.campsite.name.searchKey() in duplicateNames) {
                                val address = result.campsite.location?.address?.takeIf(String::isNotBlank)
                                Text(address ?: result.id, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    },
                    onClick = {
                        suggestionsRequested = false
                        onChange(query.select(result))
                        focus.clearFocus()
                    },
                    modifier = Modifier.testTag("campsiteSuggestion_${result.id}")
                )
            }
        }
    }
}

/** Selects List or Map without changing the applied search criteria. */
@Composable
private fun SearchViewToggle(showMap: Boolean, onChange: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow {
        SegmentedButton(
            selected = !showMap,
            onClick = { onChange(false) },
            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            modifier = Modifier.testTag("campsiteSearchList")
        ) { Text("List") }
        SegmentedButton(
            selected = showMap,
            onClick = { onChange(true) },
            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            modifier = Modifier.testTag("campsiteSearchMap")
        ) { Text("Map") }
    }
}

/** Shows applied tags, capacity bounds, dates, and address as individually removable chips. */
@Composable
private fun ActiveSearchFilters(filters: CampsiteSearchFilters, onChange: (CampsiteSearchFilters) -> Unit) {
    if (filters == CampsiteSearchFilters()) return
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(AppLayout.Small)
    ) {
        filters.tags.forEach { tag ->
            ClearFilterChip(tag) { onChange(filters.copy(tags = filters.tags - tag)) }
        }
        filters.minimumCapacity?.let {
            ClearFilterChip("Min $it people") { onChange(filters.copy(minimum = "")) }
        }
        filters.maximumCapacity?.let {
            ClearFilterChip("Max $it people") { onChange(filters.copy(maximum = "")) }
        }
        filters.firstNight?.let { first ->
            val last = filters.lastNight
            val label = if (last == null || first == last) first.searchDateLabel()
                else "${first.searchDateLabel()} – ${last.searchDateLabel()}"
            ClearFilterChip(label) { onChange(filters.copy(firstNight = null, lastNight = null)) }
        }
        if (filters.location.isNotBlank()) {
            ClearFilterChip(filters.location.trim()) { onChange(filters.copy(location = "")) }
        }
    }
}

/** Provides a removable chip with an accessible label that describes the clear action. */
@Composable
private fun ClearFilterChip(label: String, onClear: () -> Unit) {
    InputChip(
        selected = true,
        onClick = onClear,
        label = { Text(label) },
        trailingIcon = { Icon(Icons.Default.Close, contentDescription = null) },
        modifier = Modifier.semantics { contentDescription = "Clear $label" }
    )
}

/** Identifies which night the shared date picker is editing. */
private enum class SearchDateField { FIRST, LAST }

/**
 * Formats a night for display in the current locale.
 *
 * @receiver The date of a requested stay night.
 */
private fun LocalDate.searchDateLabel(): String = format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

/** Edits a separate filter draft and applies it only after validation and confirmation. */
@Composable
private fun CampsiteSearchFilterDialog(
    filters: CampsiteSearchFilters,
    tags: List<String>,
    onDismiss: () -> Unit,
    onApply: (CampsiteSearchFilters) -> Unit
) {
    var draft by rememberSaveable(stateSaver = FiltersSaver) { mutableStateOf(filters) }
    var dateField by rememberSaveable { mutableStateOf<SearchDateField?>(null) }
    val focus = LocalFocusManager.current
    val error = draft.validationMessage
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Campsite filters")
                if (error != null) {
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
            ) {
                val availableTags = (tags + draft.tags).distinctBy(String::searchKey)
                if (availableTags.isNotEmpty()) {
                    Text("Tags", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(AppLayout.Small)) {
                        for (tag in availableTags) {
                            val active = draft.tags.firstOrNull { it.searchKey() == tag.searchKey() }
                            FilterChip(
                                selected = active != null,
                                onClick = {
                                    draft = draft.copy(tags = if (active == null) draft.tags + tag else draft.tags - active)
                                },
                                label = { Text(tag) }
                            )
                        }
                    }
                }
                SearchCapacityField("Minimum capacity", draft.minimum, "searchMinimumCapacity") {
                    draft = draft.copy(minimum = it)
                }
                SearchCapacityField("Maximum capacity", draft.maximum, "searchMaximumCapacity") {
                    draft = draft.copy(maximum = it)
                }
                Text("Dates", style = MaterialTheme.typography.titleSmall)
                OutlinedButton(onClick = {
                    focus.clearFocus()
                    dateField = SearchDateField.FIRST
                }, modifier = Modifier.testTag("searchFirstNight")) {
                    Text(draft.firstNight?.let { "First night · ${it.searchDateLabel()}" } ?: "Choose first night")
                }
                OutlinedButton(onClick = {
                    focus.clearFocus()
                    dateField = SearchDateField.LAST
                }, modifier = Modifier.testTag("searchLastNight"), enabled = draft.firstNight != null) {
                    Text(draft.lastNight?.let { "Last night · ${it.searchDateLabel()}" } ?: "Choose last night (optional)")
                }
                if (draft.firstNight != null) {
                    TextButton(onClick = { draft = draft.copy(firstNight = null, lastNight = null) }) {
                        Text("Clear dates")
                    }
                }
                if (draft.lastNight != null) {
                    TextButton(onClick = { draft = draft.copy(lastNight = null) }) { Text("Clear last night") }
                }
                OutlinedTextField(
                    value = draft.location,
                    onValueChange = { draft = draft.copy(location = it) },
                    label = { Text("Location") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("searchLocationFilter")
                )
                if (draft != CampsiteSearchFilters()) {
                    TextButton(onClick = { draft = CampsiteSearchFilters() }) { Text("Clear all") }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onApply(draft.copy(minimum = draft.minimum.trim(), maximum = draft.maximum.trim(), location = draft.location.trim()))
            }, enabled = error == null, modifier = Modifier.testTag("applySearchFilters")) {
                Text("Apply filters")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
    dateField?.let { field ->
        AdaptiveDatePickerDialog(
            selectedDate = if (field == SearchDateField.FIRST) draft.firstNight else draft.lastNight ?: draft.firstNight,
            onConfirm = {
                draft = if (field == SearchDateField.FIRST) draft.copy(firstNight = it) else draft.copy(lastNight = it)
            },
            onDismiss = { dateField = null }
        )
    }
}

/** Offers a numeric keyboard and preserves the raw input for validation. */
@Composable
private fun SearchCapacityField(label: String, value: String, tag: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag(tag)
    )
}

/**
 * Connects the optional location action to Android's permission request and one location lookup.
 * Permission denial or a failed lookup leaves browsing usable and supplies a status message.
 */
@Composable
private fun rememberCampsiteLocation(onLocation: (Coordinates) -> Unit): CampsiteLocationAction {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var locating by remember { mutableStateOf(false) }
    var status by rememberSaveable { mutableStateOf<String?>(null) }
    val locate = {
        locating = true
        status = null
        scope.launch {
            val point = approximateCampsiteLocation(context)
            locating = false
            if (point != null) onLocation(point)
            else status = "Your approximate location is unavailable. You can still browse the map."
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) locate()
        else status = "Location permission wasn’t granted. You can still browse the map."
    }
    return CampsiteLocationAction(locating, status) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            locate()
        } else {
            permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }
}

/** The current location request status and the callback invoked by the browse controls. */
private data class CampsiteLocationAction(val locating: Boolean, val status: String?, val request: () -> Unit)

/**
 * Tries the fused then network provider where supported, using coarse location permission.
 * Returns the first valid fix within the provider timeouts, or null when no fix is available.
 */
@SuppressLint("MissingPermission")
private suspend fun approximateCampsiteLocation(context: Context): Coordinates? {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) !=
        PackageManager.PERMISSION_GRANTED
    ) return null
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    val providers = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
    }
    for (provider in providers) {
        if (provider !in manager.allProviders || !manager.isProviderEnabled(provider)) continue
        val point = withTimeoutOrNull(5_000L) {
            suspendCancellableCoroutine { continuation ->
                val cancellation = CancellationSignal()
                continuation.invokeOnCancellation { cancellation.cancel() }
                try {
                    LocationManagerCompat.getCurrentLocation(
                        manager, provider, cancellation, ContextCompat.getMainExecutor(context)
                    ) { location ->
                        continuation.resume(location?.let { Coordinates(it.latitude, it.longitude) })
                    }
                } catch (_: SecurityException) {
                    continuation.resume(null)
                } catch (_: IllegalArgumentException) {
                    continuation.resume(null)
                }
            }
        }
        if (point != null && point.isValid()) return point
    }
    return null
}

/**
 * Checks geographic bounds, including either representation of the antimeridian.
 *
 * @receiver The latitude and longitude in degrees to validate.
 */
private fun Coordinates.isValid(): Boolean = latitude in -90.0..90.0 && longitude in -180.0..180.0

/**
 * Returns the stored coordinates when they can be used for map pins or distance sorting.
 *
 * @receiver A campsite search result that may lack a stored location.
 */
internal fun SearchCampsite.searchCoordinates(): Coordinates? = campsite.location?.geoPoint
    ?.let { Coordinates(it.latitude, it.longitude) }
    ?.takeIf(Coordinates::isValid)

/** Inclusive geographic bounds in degrees. A west bound greater than east crosses the antimeridian. */
internal data class CampsiteMapViewport(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double
) {
    /** Checks whether a valid [point] lies in view, treating both representations of 180° longitude alike. */
    fun contains(point: Coordinates): Boolean {
        if (!point.isValid() || point.latitude !in south..north) return false
        return if (west > east) {
            point.longitude >= west || point.longitude <= east
        } else {
            point.longitude in west..east ||
                (west == -180.0 && point.longitude == 180.0) ||
                (east == 180.0 && point.longitude == -180.0)
        }
    }
}

/** Returns matching campsites whose valid coordinates fall inside [viewport], in result order. */
internal fun visibleCampsitePins(
    results: List<SearchCampsite>,
    viewport: CampsiteMapViewport
): List<SearchCampsite> = results.filter { it.searchCoordinates()?.let(viewport::contains) == true }

/** Native width and height of an OpenStreetMap raster tile in pixels. */
private const val MAP_TILE_SIZE = 256

/** Zoom level where one tile covers the world map. */
private const val MAP_MIN_ZOOM = 0.0

/** Highest OpenStreetMap tile zoom level the camera can request. */
private const val MAP_MAX_ZOOM = 19.0

/** Neighborhood zoom for focusing the map and the upper limit for its initial fit. */
private const val MAP_LOCAL_ZOOM = 12.0

/** Maximum absolute latitude in the square Web Mercator tile grid. */
private const val MAP_LATITUDE_LIMIT = 85.05112878

/** Web Mercator location expressed as fractions of the world map from its top-left corner. */
private data class CampsiteMapPoint(val x: Double, val y: Double)

/**
 * Projects a geographic point into Web Mercator world fractions.
 *
 * @receiver Coordinates in degrees. Longitude wraps horizontally and latitude is clamped to the map limits.
 */
private fun Coordinates.projectOnMap(): CampsiteMapPoint {
    val latitudeRadians = latitude.coerceIn(-MAP_LATITUDE_LIMIT, MAP_LATITUDE_LIMIT) * PI / 180
    return CampsiteMapPoint(
        wrapMapFraction((longitude + 180) / 360),
        ((1 - ln(tan(PI / 4 + latitudeRadians / 2)) / PI) / 2).coerceIn(0.0, 1.0)
    )
}

/** Wraps a horizontal world coordinate into the interval `[0, 1)`. */
private fun wrapMapFraction(value: Double): Double = value - floor(value)

/** Converts a normalized Web Mercator Y coordinate to latitude in degrees. */
private fun mapLatitude(y: Double): Double = atan(sinh(PI * (1 - 2 * y))) * 180 / PI

/** Map center in Web Mercator world fractions and continuous tile zoom level. */
private data class CampsiteMapCamera(val centerX: Double, val centerY: Double, val zoom: Double) {
    /** Returns the displayed world width in pixels for the given base [tileSize]. */
    fun scale(tileSize: Float): Double = tileSize * 2.0.pow(zoom)

    /** Converts the screen bounds to geographic bounds, accounting for longitude wrap. */
    fun viewport(size: IntSize, tileSize: Float): CampsiteMapViewport {
        val scale = scale(tileSize)
        val halfWidth = size.width / (2 * scale)
        val halfHeight = size.height / (2 * scale)
        val bottom = centerY + halfHeight
        val top = centerY - halfHeight
        return CampsiteMapViewport(
            south = if (bottom >= 1) -90.0 else mapLatitude(bottom),
            west = if (halfWidth >= 0.5) -180.0 else wrapMapFraction(centerX - halfWidth) * 360 - 180,
            north = if (top <= 0) 90.0 else mapLatitude(top),
            east = if (halfWidth >= 0.5) 180.0 else wrapMapFraction(centerX + halfWidth) * 360 - 180
        )
    }

    /** Returns the screen position of the wrapped copy of [coordinates] closest to the camera. */
    fun screenPosition(coordinates: Coordinates, size: IntSize, tileSize: Float): Offset {
        val point = coordinates.projectOnMap()
        val scale = scale(tileSize)
        val x = wrapMapFraction(point.x - centerX + 0.5) - 0.5
        return Offset(
            (size.width / 2.0 + x * scale).toFloat(),
            (size.height / 2.0 + (point.y - centerY) * scale).toFloat()
        )
    }

    /** Applies pan and zoom around the gesture [anchor], measured relative to the screen center. */
    fun transform(pan: Offset, anchor: Offset, zoomBy: Double, tileSize: Float): CampsiteMapCamera {
        val nextZoom = (zoom + zoomBy).coerceIn(MAP_MIN_ZOOM, MAP_MAX_ZOOM)
        val oldScale = scale(tileSize)
        val newScale = tileSize * 2.0.pow(nextZoom)
        return CampsiteMapCamera(
            wrapMapFraction(centerX + anchor.x / oldScale - (anchor.x + pan.x) / newScale),
            (centerY + anchor.y / oldScale - (anchor.y + pan.y) / newScale).coerceIn(0.0, 1.0),
            nextZoom
        )
    }
}

/** Saves the map center and zoom so the viewport can be restored across view switches and recreation. */
private val CampsiteMapCameraSaver = listSaver<CampsiteMapCamera, Double>(
    save = { listOf(it.centerX, it.centerY, it.zoom) },
    restore = { CampsiteMapCamera(it[0], it[1], it[2]) }
)

/**
 * Creates a camera focused on a geographic point at the requested [zoom].
 *
 * @receiver The coordinates to center in the tile grid.
 */
private fun Coordinates.centerMapAt(zoom: Double): CampsiteMapCamera {
    val point = projectOnMap()
    return CampsiteMapCamera(point.x, point.y, zoom)
}

/** Frames the nonempty [points] with screen-pixel [padding] within the supported initial zoom range. */
private fun fitCampsiteMap(
    points: List<Coordinates>,
    size: IntSize,
    tileSize: Float,
    padding: Float
): CampsiteMapCamera {
    val projected = points.map { it.projectOnMap() }.sortedBy { it.x }
    // Find the shortest longitude span, including points on both sides of the date line.
    var gap = projected.first().x + 1 - projected.last().x
    var start = projected.first().x
    projected.zipWithNext().forEach { (left, right) ->
        if (right.x - left.x > gap) {
            gap = right.x - left.x
            start = right.x
        }
    }
    val spanX = (1 - gap).coerceAtLeast(0.0)
    val top = projected.minOf { it.y }
    val bottom = projected.maxOf { it.y }
    val width = (size.width - 2 * padding).coerceAtLeast(1f)
    val height = (size.height - 2 * padding).coerceAtLeast(1f)
    val horizontalZoom = log2(width / (spanX * tileSize))
    val verticalZoom = log2(height / ((bottom - top) * tileSize))
    return CampsiteMapCamera(
        wrapMapFraction(start + spanX / 2),
        (top + bottom) / 2,
        min(horizontalZoom, verticalZoom).coerceIn(MAP_MIN_ZOOM, MAP_LOCAL_ZOOM)
    )
}

/** OpenStreetMap raster tile identified by integer zoom, column, and row. */
private data class CampsiteMapTile(val zoom: Int, val x: Int, val y: Int)

/** A raster tile with its destination rectangle in screen pixels. */
private data class PositionedCampsiteTile(
    val tile: CampsiteMapTile,
    val topLeft: IntOffset,
    val size: IntSize
)

/**
 * Finds and positions the raster tiles intersecting the screen at the current fractional zoom.
 *
 * @receiver Camera for the current viewport. Tile columns wrap horizontally at the antimeridian.
 */
private fun CampsiteMapCamera.tiles(size: IntSize, tileSize: Float): List<PositionedCampsiteTile> {
    if (size == IntSize.Zero) return emptyList()
    val level = floor(zoom).toInt()
    val worldTiles = 1 shl level
    val tilePixels = scale(tileSize) / worldTiles
    val left = centerX * worldTiles - size.width / (2 * tilePixels)
    val top = centerY * worldTiles - size.height / (2 * tilePixels)
    val right = left + size.width / tilePixels
    val bottom = top + size.height / tilePixels
    return buildList {
        for (y in floor(top).toInt().coerceAtLeast(0) until ceil(bottom).toInt().coerceAtMost(worldTiles)) {
            for (x in floor(left).toInt() until ceil(right).toInt()) {
                val tileLeft = ((x - left) * tilePixels).roundToInt()
                val tileTop = ((y - top) * tilePixels).roundToInt()
                val tileRight = ((x + 1 - left) * tilePixels).roundToInt()
                val tileBottom = ((y + 1 - top) * tilePixels).roundToInt()
                add(
                    PositionedCampsiteTile(
                        CampsiteMapTile(level, Math.floorMod(x, worldTiles), y),
                        IntOffset(tileLeft, tileTop),
                        IntSize(tileRight - tileLeft, tileBottom - tileTop)
                    )
                )
            }
        }
    }
}

/** Loads OpenStreetMap raster tiles through Android's HTTP response cache. */
private object CampsiteMapTiles {
    /** Limits concurrent tile requests while they fetch or decode off the UI thread. */
    private val tileIo = Dispatchers.IO.limitedParallelism(4)

    /** Returns a decoded map tile, or null if it could not be fetched or decoded. */
    suspend fun load(context: Context, tile: CampsiteMapTile): ImageBitmap? = withContext(tileIo) {
        try {
            installCache(context)
            val url = URI("https://tile.openstreetmap.org/${tile.zoom}/${tile.x}/${tile.y}.png").toURL()
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.useCaches = true
                connection.connectTimeout = 4_000
                connection.readTimeout = 4_000
                connection.setRequestProperty("User-Agent", "CampsiteSearch/1.0 (${context.packageName})")
                val bytes = connection.inputStream.use { it.readBytes() }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            } finally {
                connection.disconnect()
            }
        } catch (_: IOException) {
            null
        }
    }

    /** Installs the disk-backed HTTP cache when the process has no existing cache. */
    @Synchronized
    private fun installCache(context: Context) {
        if (HttpResponseCache.getInstalled() == null) {
            HttpResponseCache.install(File(context.cacheDir, "campsite-map-tiles"), 32L * 1024 * 1024)
        }
    }
}

/** A completed tile load. A null [image] indicates that the map should show the background grid there. */
private data class CampsiteMapTileResult(val image: ImageBitmap?)

/**
 * Displays matching campsites as map pins and updates them as the user pans or zooms.
 * Campsites at the same coordinates share a pin with a details action for each one.
 *
 * @param selectedId Selected suggestion's campsite ID, used to focus the map when it has coordinates.
 * @param nearby Approximate device location to mark and focus when available.
 * @param locationRequest Identifies a fresh location result so other state changes preserve the camera.
 * @param onOpenCampsite Opens the selected pin's campsite details by document ID.
 */
@Composable
internal fun CampsiteSearchMap(
    results: List<SearchCampsite>,
    selectedId: String?,
    nearby: Coordinates?,
    locationRequest: Int,
    onOpenCampsite: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current.applicationContext
    val uriHandler = LocalUriHandler.current
    val density = LocalDensity.current
    val tileSize = with(density) { MAP_TILE_SIZE.dp.toPx() }
    val pinHalfWidth = with(density) { 24.dp.toPx() }
    val fitPadding = with(density) { 76.dp.toPx() }
    val background = MaterialTheme.colorScheme.surfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val locationColor = MaterialTheme.colorScheme.tertiary
    var mapSize by remember { mutableStateOf(IntSize.Zero) }
    var camera by rememberSaveable(stateSaver = CampsiteMapCameraSaver) {
        mutableStateOf(Coordinates(54.0, -106.0).centerMapAt(2.0))
    }
    var initialFit by rememberSaveable { mutableStateOf(false) }
    var handledSelection by rememberSaveable { mutableStateOf<String?>(null) }
    var handledLocation by rememberSaveable { mutableStateOf<Int?>(null) }
    var openedPin by rememberSaveable { mutableStateOf<String?>(null) }
    val points = remember(results) { results.mapNotNull { it.searchCoordinates() } }
    val selectedPoint = remember(results, selectedId) { results.firstOrNull { it.id == selectedId }?.searchCoordinates() }
    val approximateLocation = nearby?.takeIf(Coordinates::isValid)

    LaunchedEffect(mapSize, points, selectedId, selectedPoint, approximateLocation, locationRequest, tileSize, fitPadding) {
        if (mapSize == IntSize.Zero) return@LaunchedEffect
        when {
            approximateLocation != null && locationRequest != handledLocation -> {
                camera = approximateLocation.centerMapAt(MAP_LOCAL_ZOOM)
                handledLocation = locationRequest
                initialFit = true
            }
            selectedPoint != null && selectedId != handledSelection -> {
                camera = selectedPoint.centerMapAt(MAP_LOCAL_ZOOM)
                initialFit = true
            }
            points.isNotEmpty() && !initialFit -> {
                camera = fitCampsiteMap(points, mapSize, tileSize, fitPadding)
                initialFit = true
            }
        }
        handledSelection = selectedId.takeIf { selectedPoint != null }
    }

    val positionedTiles = remember(camera, mapSize, tileSize, initialFit, points.isEmpty()) {
        if (initialFit || points.isEmpty()) camera.tiles(mapSize, tileSize) else emptyList()
    }
    val tileResults = positionedTiles.map { it.tile }.distinct().associateWith { tile ->
        key(tile) {
            val result by produceState<CampsiteMapTileResult?>(null, tile) {
                value = CampsiteMapTileResult(CampsiteMapTiles.load(context, tile))
            }
            result
        }
    }
    val viewport = remember(camera, mapSize, tileSize) { camera.viewport(mapSize, tileSize) }
    val pins = remember(results, viewport) {
        if (mapSize == IntSize.Zero) emptyList() else visibleCampsitePins(results, viewport)
    }
    val pinGroups = remember(pins) { pins.groupBy { checkNotNull(it.searchCoordinates()) } }
    val displayedPins = pinGroups.values.firstOrNull { group -> group.any { it.id == openedPin } }.orEmpty()
    val compactMap = mapSize.height < with(density) { 200.dp.toPx() }

    Box(
        modifier = modifier
            .testTag("campsiteMapViewport")
            .clipToBounds()
            .onSizeChanged { mapSize = it }
            .pointerInput(mapSize, tileSize) {
                val center = Offset(mapSize.width / 2f, mapSize.height / 2f)
                detectTransformGestures { centroid, pan, zoom, _ ->
                    initialFit = true
                    camera = camera.transform(pan, centroid - center, log2(zoom.toDouble()), tileSize)
                }
            }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(background)
            for ((tile, offset, tileBounds) in positionedTiles) {
                val image = tileResults[tile]?.image
                if (image == null) {
                    drawLine(grid, Offset(offset.x.toFloat(), 0f), Offset(offset.x.toFloat(), size.height))
                    drawLine(grid, Offset(0f, offset.y.toFloat()), Offset(size.width, offset.y.toFloat()))
                } else {
                    drawImage(image, dstOffset = offset, dstSize = tileBounds)
                }
            }
            if (approximateLocation != null && viewport.contains(approximateLocation)) {
                val position = camera.screenPosition(approximateLocation, mapSize, tileSize)
                drawCircle(locationColor.copy(alpha = 0.2f), 16.dp.toPx(), position)
                drawCircle(locationColor, 6.dp.toPx(), position)
            }
        }

        for ((coordinates, group) in pinGroups) {
            val pin = group.first()
            key(pin.id) {
                val position = camera.screenPosition(coordinates, mapSize, tileSize)
                FilledIconButton(
                    onClick = { openedPin = if (openedPin == pin.id) null else pin.id },
                    modifier = Modifier
                        .absoluteOffset {
                            IntOffset(
                                (position.x - pinHalfWidth).roundToInt(),
                                (position.y - 1.5f * pinHalfWidth).roundToInt()
                            )
                        }
                        .size(48.dp)
                        .testTag("campsiteMapPin_${pin.id}")
                ) {
                    if (group.size == 1) {
                        Icon(Icons.Default.Place, contentDescription = pin.campsite.name)
                    } else {
                        Text("${group.size}", Modifier.semantics { contentDescription = "${group.size} campsites" })
                    }
                }
            }
        }

        val zoomButtons: @Composable () -> Unit = {
            CampsiteMapZoomButton("+", "Zoom in", "campsiteMapZoomIn", camera.zoom < MAP_MAX_ZOOM) {
                initialFit = true
                camera = camera.transform(Offset.Zero, Offset.Zero, 1.0, tileSize)
            }
            CampsiteMapZoomButton("−", "Zoom out", "campsiteMapZoomOut", camera.zoom > MAP_MIN_ZOOM) {
                initialFit = true
                camera = camera.transform(Offset.Zero, Offset.Zero, -1.0, tileSize)
            }
        }
        if (compactMap) {
            Row(Modifier.align(Alignment.TopEnd).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                zoomButtons()
            }
        } else {
            Column(Modifier.align(Alignment.TopEnd).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                zoomButtons()
            }
        }

        val mapMessage = when {
            results.isNotEmpty() && points.isEmpty() -> "Matching campsites have no map coordinates."
            initialFit && results.isNotEmpty() && pins.isEmpty() -> "No campsites in this map area."
            tileResults.isNotEmpty() && tileResults.values.all { it != null && it.image == null } ->
                "Map background unavailable."
            else -> null
        }
        if (mapMessage != null) {
            Surface(
                modifier = Modifier.align(Alignment.TopStart).padding(start = 8.dp, end = 64.dp, top = 8.dp),
                shape = MaterialTheme.shapes.small
            ) {
                Text(mapMessage, Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall)
            }
        }

        if (displayedPins.isNotEmpty()) {
            Surface(
                modifier = Modifier.align(Alignment.BottomCenter).padding(start = 8.dp, end = 8.dp, bottom = 56.dp),
                shape = MaterialTheme.shapes.medium,
                tonalElevation = 4.dp
            ) {
                Column(
                    Modifier.heightIn(max = 224.dp).verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    for (pin in displayedPins) {
                        Text(pin.campsite.name, style = MaterialTheme.typography.titleMedium)
                        pin.campsite.location?.address?.takeIf(String::isNotBlank)?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall)
                        }
                        val tag = if (displayedPins.size == 1) "campsiteMapOpenDetails" else "campsiteMapOpenDetails_${pin.id}"
                        TextButton(onClick = { onOpenCampsite(pin.id) }, modifier = Modifier.testTag(tag)) {
                            Text("View campsite")
                        }
                    }
                }
            }
        }
        TextButton(
            onClick = { uriHandler.openUri("https://www.openstreetmap.org/copyright") },
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 4.dp),
            colors = ButtonDefaults.textButtonColors(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
            )
        ) { Text("© OpenStreetMap contributors", style = MaterialTheme.typography.labelSmall) }
    }
}

/** Shows a zoom control with an accessible [label] and disables it at the camera limit. */
@Composable
private fun CampsiteMapZoomButton(
    symbol: String,
    label: String,
    tag: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(shape = MaterialTheme.shapes.extraLarge) {
        OutlinedIconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.testTag(tag).semantics { contentDescription = label }
        ) { Text(symbol, style = MaterialTheme.typography.titleLarge) }
    }
}
