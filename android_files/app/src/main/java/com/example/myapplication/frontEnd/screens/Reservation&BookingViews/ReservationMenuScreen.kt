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

internal const val RESERVATIONS_ROUTE = "Reservations"
internal const val ADMIN_RESERVATIONS_ROUTE = "AdminReservations"
internal const val ADMIN_BOOKING_PERIODS_ROUTE = "AdminBookingPeriods"

/** Named reservation groups shared by the menu, its navigation arguments, and the reservation list. */
enum class ReservationCategory(val route: String, val title: String) {
    CURRENT("current", "Current reservations"),
    PAST("past", "Past reservations"),
    CANCELLED("cancelled", "Cancelled reservations");

    /** Tests whether a reservation belongs in this group at [now]. The cancelled group includes rejected and declined reservations. */
    fun includes(reservation: Reservation, now: LocalDateTime): Boolean = when (this) {
        CURRENT -> reservation.isActive(now)
        PAST -> reservation.isPast(now)
        CANCELLED -> reservation.status in setOf(ReservationStatus.CANCELLED, ReservationStatus.REJECTED, ReservationStatus.DECLINED)
    }
}

/** Opens the reservation list for the current, past, or cancelled category selected on the menu. */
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
                Button(onClick = { navController.navigate("Reservations/Dates"){ launchSingleTop = true } }, modifier = Modifier.testTag("reservedDatesButton")) {
                    Text("View Reserved Dates")
                }
                Button(onClick = { navController.popBackStack() }, modifier = Modifier.testTag("reservationMenuBack")) {
                    Text("Back")
                }
            }
        }
    }
}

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
