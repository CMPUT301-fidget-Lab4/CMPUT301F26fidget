package com.example.myapplication.frontEnd.screens.mainViews

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.navigation.NavController
import com.example.myapplication.features.notification.AppNotification
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.NotificationViews.NOTIFICATIONS_ROUTE
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.ADMIN_RESERVATIONS_ROUTE
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.RESERVATIONS_ROUTE
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout
import android.net.Uri
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.frontEnd.screens.campsiteViews.ScanCampsiteButton
import com.example.myapplication.frontEnd.viewcontroller.CAMPSITE_DETAILS_ROUTE

/** Associates a dashboard button's label with its navigation destination and Compose test tag. */
private data class MainDestination(val label: String, val route: String, val testTag: String)

/**
 * Builds the role-dependent dashboard and previews the profile's latest incoming notification.
 *
 * Search opens the public catalog. Owners and admins can also open their own catalog.
 * The QR action routes directly to the scanned campsite's details.
 *
 * @param userProfile Profile used to select actions. A null profile leaves the destination empty.
 * @param notifications Incoming preview candidates in display order.
 * @param findCampsite Optional catalog lookup used to verify scanned campsite names before opening details.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainScreen(
    navController: NavController,
    userProfile: User?,
    notifications: List<AppNotification> = emptyList(),
    findCampsite: ((String) -> Campsite?)? = null
) {
    if (userProfile == null) return

    val destinations = buildList {
        add(MainDestination("Search for campsites", "CampsiteList", "campsiteSearch"))

        if (userProfile.userType == "admin" || userProfile.userType == "campsite owner") {
            add(MainDestination("Create Lottery", "CreateLotteryScreen", "createLotteryButton"))
        }
        if (userProfile.userType == "admin") {
            add(MainDestination("View Profiles", "AdminProfilesView", "adminProfileBrowse"))
            add(MainDestination("Review notification logs", "NotificationLogs", "reviewNotificationLogs"))
        }

        add(MainDestination("My joined lotteries", "LotteryInformation", "viewLotteryInformation"))
        if (userProfile.userType.trim().equals("campsite owner", true)) {
            add(MainDestination("My campsite lotteries", "MyCampsiteLotteries", "viewOwnedLotteries"))
        }
        if (userProfile.userType.trim().equals("admin", true)) {
            add(MainDestination("All active lotteries", "AllActiveLotteries", "viewAllActiveLotteries"))
        }

        add(MainDestination("My Reservations", RESERVATIONS_ROUTE, "viewReservations"))
        if (userProfile.userType.trim().equals("admin", true)) {
            add(MainDestination("Manage all reservations", ADMIN_RESERVATIONS_ROUTE, "manageAllReservations"))
        }
        add(MainDestination("View Messages", "Messages", "viewMessages"))
        if (userProfile.userType == "campsite owner" || userProfile.userType == "admin") {
            add(MainDestination("View my campsites", "MyCampsiteList", "viewMyCampsites"))
        }
        add(MainDestination("Profile", "ProfileScreen", "ProfileScreen"))
    }

    Column(Modifier.fillMaxSize()) {
        IconButton(
            onClick = {
                navController.navigate(NOTIFICATIONS_ROUTE) { launchSingleTop = true }
            },
            modifier = Modifier
                .align(Alignment.End)
                .padding(end = AppLayout.Small)
                .testTag("viewNotifications")
        ) {
            Icon(Icons.Outlined.Notifications, contentDescription = "Notifications")
        }

        AdaptiveContent(modifier = Modifier.weight(1f)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(AppLayout.Medium),
                verticalArrangement = Arrangement.spacedBy(AppLayout.Medium, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Welcome ${userProfile.name}!",
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center
                )

                notifications.firstOrNull { it.userId == userProfile.deviceID }?.let { notification ->
                    val title = notification.displayTitle()
                    val source = notification.campsiteName?.let { "$title · $it" } ?: title
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(source, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                        Text(
                            text = notification.message,
                            modifier = Modifier.testTag("latestReceivedNotification"),
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        maxItemsInEachRow = if (maxWidth >= AppLayout.TwoColumnWidth) 2 else 1,
                        horizontalArrangement = Arrangement.spacedBy(AppLayout.Small),
                        verticalArrangement = Arrangement.spacedBy(AppLayout.Small)
                    ) {
                        ScanCampsiteButton(
                            onCampsiteFound = { name ->
                                navController.navigate("$CAMPSITE_DETAILS_ROUTE/${Uri.encode(name)}") {
                                    launchSingleTop = true
                                }
                            },
                            campsiteExists = findCampsite?.let { find -> { name: String -> find(name) != null } },
                            modifier = Modifier.weight(1f)
                        )
                        destinations.forEach { destination ->
                            Button(
                                onClick = {
                                    navController.navigate(destination.route) { launchSingleTop = true }
                                },
                                modifier = Modifier.weight(1f).testTag(destination.testTag)
                            ) {
                                Text(destination.label, textAlign = TextAlign.Center)
                            }
                        }

                    }
                }
            }
        }
    }
}
