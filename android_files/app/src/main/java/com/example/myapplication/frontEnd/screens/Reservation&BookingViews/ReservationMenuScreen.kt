package com.example.myapplication.frontEnd.screens.ReservationBookingViews

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.navigation.NavController
import com.example.myapplication.features.booking.Reservation
import com.example.myapplication.features.booking.ReservationStatus
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout
import java.time.LocalDateTime

/** Base route for the signed-in profile's personal or hosted reservations. */
internal const val RESERVATIONS_ROUTE = "Reservations"
/** Base route for the administrator's global reservation categories. */
internal const val ADMIN_RESERVATIONS_ROUTE = "AdminReservations"
/** Administrator destination for managing default and per-campsite booking windows. */
internal const val ADMIN_BOOKING_PERIODS_ROUTE = "AdminBookingPeriods"

/**
 * Reservation groups shared by the menu, navigation graph, and list filter.
 *
 * @property route Stable path segment used to select this category in the navigation graph.
 * @property title Label shown for this category.
 */
enum class ReservationCategory(val route: String, val title: String) {
    CURRENT("current", "Current reservations"),
    PAST("past", "Past reservations"),
    CANCELLED("cancelled", "Cancelled reservations");

    /**
     * Returns whether [reservation] belongs in this group at the Alberta local time [now].
     *
     * Current includes pending invitations and reserved stays with a future or unspecified end.
     * Past includes reserved stays ending at or before [now]. Cancelled groups cancellations,
     * declines, and rejections regardless of date.
     */
    fun includes(reservation: Reservation, now: LocalDateTime): Boolean = when (this) {
        CURRENT -> reservation.isActive(now)
        PAST -> reservation.isPast(now)
        CANCELLED -> reservation.status in setOf(ReservationStatus.CANCELLED, ReservationStatus.REJECTED, ReservationStatus.DECLINED)
    }
}

/**
 * Shows the Current, Past, and Cancelled choices for My Reservations or admin management.
 *
 * Each choice opens the corresponding [ReservationScreen] with the selected category.
 * Admin management also links to booking-period management. The navigation graph and
 * reservation list enforce access to the admin destinations.
 *
 * @param navController Opens the selected destination and returns to the previous screen on Back.
 * @param adminManagement Selects the all-reservations menu and shows Manage booking periods.
 */
@Composable
fun ReservationMenuScreen(navController: NavController, adminManagement: Boolean = false) {
    val route = if (adminManagement) ADMIN_RESERVATIONS_ROUTE else RESERVATIONS_ROUTE
    AdaptiveContent(maxWidth = AppLayout.FormWidth) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(AppLayout.Large),
                verticalArrangement = Arrangement.spacedBy(AppLayout.Medium),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    if (adminManagement) "Manage all reservations" else "My Reservations",
                    style = MaterialTheme.typography.headlineMedium
                )
                ReservationCategory.entries.forEach { category ->
                    Button(
                        onClick = { navController.navigate("$route/${category.route}") { launchSingleTop = true } },
                        modifier = Modifier.fillMaxWidth().testTag("${category.route}Reservations")
                    ) { Text(category.title) }
                }
                if (adminManagement) {
                    Button(
                        onClick = { navController.navigate(ADMIN_BOOKING_PERIODS_ROUTE) { launchSingleTop = true } },
                        modifier = Modifier.fillMaxWidth().testTag("manageBookingPeriods")
                    ) { Text("Manage booking periods") }
                }
                Button(onClick = { navController.popBackStack() }, modifier = Modifier.testTag("reservationMenuBack")) {
                    Text("Back")
                }
            }
        }
    }
}

/** Explains the admin restriction and invokes [onBack] when the user chooses to leave. */
@Composable
internal fun AdminReservationAccessDenied(onBack: () -> Unit) {
    AdaptiveContent(maxWidth = AppLayout.FormWidth) {
        Column(
            Modifier.fillMaxSize().padding(AppLayout.Medium),
            verticalArrangement = Arrangement.spacedBy(AppLayout.Medium)
        ) {
            Text("Only admins can manage all reservations.")
            Button(onClick = onBack) { Text("Back") }
        }
    }
}
