package com.example.myapplication.frontEnd.screens.mainViews

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.notification.AppNotification
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.NotificationViews.NOTIFICATIONS_ROUTE
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.ADMIN_RESERVATIONS_ROUTE
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.RESERVATIONS_ROUTE
import com.example.myapplication.frontEnd.screens.campsiteViews.ScanCampsiteButton
import com.example.myapplication.frontEnd.theme.AdaptiveContent
import com.example.myapplication.frontEnd.theme.AppLayout
import com.example.myapplication.frontEnd.viewcontroller.CAMPSITE_DETAILS_ROUTE

/** A dashboard item: its label, icon, navigation destination and Compose test tag. */
private data class MainDestination(
    val label: String,
    val icon: ImageVector,
    val route: String,
    val testTag: String
)

/**
 * A group of related destinations shown as one dropdown button.
 * A group with a single destination is shown as a plain button instead.
 */
private data class MainGroup(
    val label: String,
    val icon: ImageVector,
    val testTag: String,
    val items: List<MainDestination>
)

/**
 * Builds the dashboard for [userProfile] and previews their latest received notification.
 *
 * Related destinations are grouped into dropdown menus (Campsites, Lotteries, Reservations,
 * Admin) so the screen shows a few buttons instead of one per destination. Which items a
 * group contains depends on the user's role; empty groups are hidden, and a group with one
 * item becomes a plain button. Scanning a campsite QR code stays a direct action.
 * Every button and menu option has an icon in front of its label.
 *
 * Menu items keep the test tags the old buttons had, so UI tests only need to open the
 * group first (its tag ends in "Menu", e.g. "lotteriesMenu").
 *
 * Citation: grouped into dropdowns and given icons with help from Claude (Anthropic),
 * November 2026.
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

    val role = userProfile.userType.trim().lowercase()
    val isAdmin = role == "admin"
    val isOwner = role == "campsite owner"

    val groups = listOf(
        MainGroup("Campsites", Icons.Filled.Place, "campsitesMenu", buildList {
            add(MainDestination("Search for campsites", Icons.Filled.Search, "CampsiteList", "campsiteSearch"))
            if (isOwner || isAdmin) {
                add(MainDestination("View my campsites", Icons.Filled.Home, "MyCampsiteList", "viewMyCampsites"))
            }
        }),
        MainGroup("Lotteries", Icons.Filled.Star, "lotteriesMenu", buildList {
            add(MainDestination("My joined lotteries", Icons.Filled.Star, "LotteryInformation", "viewLotteryInformation"))
            if (isOwner || isAdmin) {
                add(MainDestination("Create Lottery", Icons.Filled.Add, "CreateLotteryScreen", "createLotteryButton"))
            }
            if (isOwner) {
                add(MainDestination("My campsite lotteries", Icons.AutoMirrored.Filled.List, "MyCampsiteLotteries", "viewOwnedLotteries"))
            }
            if (isAdmin) {
                add(MainDestination("All active lotteries", Icons.AutoMirrored.Filled.List, "AllActiveLotteries", "viewAllActiveLotteries"))
            }
        }),
        MainGroup("Reservations", Icons.Filled.DateRange, "reservationsMenu", buildList {
            add(MainDestination("My Reservations", Icons.Filled.DateRange, RESERVATIONS_ROUTE, "viewReservations"))
            if (isAdmin) {
                add(MainDestination("Manage all reservations", Icons.Filled.Edit, ADMIN_RESERVATIONS_ROUTE, "manageAllReservations"))
            }
        }),
        MainGroup("Messages", Icons.Filled.Email, "messagesMenu", listOf(
            MainDestination("View Messages", Icons.Filled.Email, "Messages", "viewMessages")
        )),
        MainGroup("Admin", Icons.Filled.Settings, "adminMenu", buildList {
            if (isAdmin) {
                add(MainDestination("View Profiles", Icons.Filled.AccountCircle, "AdminProfilesView", "adminProfileBrowse"))
                add(MainDestination("Review notification logs", Icons.Filled.Info, "NotificationLogs", "reviewNotificationLogs"))
            }
        }),
        MainGroup("Profile", Icons.Filled.Person, "profileMenu", listOf(
            MainDestination("Profile", Icons.Filled.Person, "ProfileScreen", "ProfileScreen")
        ))
    ).filter { it.items.isNotEmpty() }

    val navigate: (String) -> Unit = { route ->
        navController.navigate(route) { launchSingleTop = true }
    }

    Column(Modifier.fillMaxSize()) {
        IconButton(
            onClick = { navigate(NOTIFICATIONS_ROUTE) },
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
                                navigate("$CAMPSITE_DETAILS_ROUTE/${Uri.encode(name)}")
                            },
                            campsiteExists = findCampsite?.let { find -> { name: String -> find(name) != null } },
                            modifier = Modifier.weight(1f)
                        )

                        groups.forEach { group ->
                            val single = group.items.singleOrNull()
                            if (single != null) {
                                // One item: a plain button, no menu
                                Button(
                                    onClick = { navigate(single.route) },
                                    modifier = Modifier.weight(1f).testTag(single.testTag)
                                ) {
                                    IconLabel(single.icon, single.label)
                                }
                            } else {
                                DestinationMenu(
                                    group = group,
                                    onSelect = navigate,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** An icon followed by a label, spaced the way Material buttons expect. */
@Composable
private fun RowScope.IconLabel(icon: ImageVector, label: String) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
    Text(label, textAlign = TextAlign.Center)
}

/**
 * A button that opens a dropdown of related destinations.
 *
 * The opened menu is as wide as the button and lists each destination as a regular
 * button, so it looks like the rest of the main screen.
 *
 * @param group The destinations to list.
 * @param onSelect Called with the chosen destination's route.
 */
@Composable
private fun DestinationMenu(
    group: MainGroup,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    // Width of the button, so the menu can match it
    var buttonWidth by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current

    Box(
        modifier = modifier.onSizeChanged { size ->
            buttonWidth = with(density) { size.width.toDp() }
        }
    ) {
        Button(
            onClick = { expanded = !expanded },
            modifier = Modifier
                .fillMaxWidth()
                .testTag(group.testTag)
        ) {
            IconLabel(group.icon, group.label)
            Icon(
                Icons.Filled.ArrowDropDown,
                contentDescription = null,
                // Points up while the menu is open
                modifier = Modifier.rotate(if (expanded) 180f else 0f)
            )
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.width(buttonWidth),
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            group.items.forEach { destination ->
                Button(
                    onClick = {
                        expanded = false
                        onSelect(destination.route)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AppLayout.Small, vertical = AppLayout.Small / 2)
                        .testTag(destination.testTag)
                ) {
                    IconLabel(destination.icon, destination.label)
                }
            }
        }
    }
}