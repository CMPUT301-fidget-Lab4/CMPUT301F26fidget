package com.example.myapplication.frontEnd.viewcontroller

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.myapplication.features.profile.AuthState
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.data.firebase.NotificationRepository
import com.example.myapplication.data.firebase.ReservationRepository
import com.example.myapplication.data.firebase.UserRepository
import com.example.myapplication.data.firebase.MessageRepository
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.NotificationViews.NOTIFICATIONS_ROUTE
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.ADMIN_BOOKING_PERIODS_ROUTE
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.ADMIN_RESERVATIONS_ROUTE
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.RESERVATIONS_ROUTE
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.AdminReservationAccessDenied
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.ManageBookingPeriodsScreen
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.ReservationCategory
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.ReservationMenuScreen
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.ReservationScreen
import com.example.myapplication.frontEnd.screens.mainViews.HomeScreen
import com.example.myapplication.frontEnd.screens.mainViews.MainScreen
import com.example.myapplication.frontEnd.screens.mainViews.Signup
import com.example.myapplication.frontEnd.screens.profileViews.AdminImageView
import com.example.myapplication.frontEnd.screens.profileViews.AdminProfilesView
import com.example.myapplication.frontEnd.screens.profileViews.ProfileScreen
import com.example.myapplication.frontEnd.screens.MessageViews.ConversationListScreen
import com.example.myapplication.frontEnd.screens.MessageViews.ConversationScreen
import com.example.myapplication.frontEnd.screens.MessageViews.MessageLogScreen
import com.example.myapplication.data.firebase.FeedbackRepository
import com.example.myapplication.frontEnd.screens.campsiteViews.AdminCampsiteImageView
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.ReservedDatesScreen
import com.example.myapplication.frontEnd.screens.NotificationViews.NotificationLogScreen
import com.example.myapplication.frontEnd.screens.profileViews.AppPolicyScreen
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.flow.StateFlow

internal const val WELCOME_ROUTE = "HomeScreen"
internal const val DASHBOARD_ROUTE = "MainScreen"
internal const val CAMPSITE_DETAILS_ROUTE = "CampsiteDetails"
private const val SCREEN_TRANSITION_DURATION_MILLIS = 160
private const val CAMPSITE_REVIEW_ROUTE = "CampsiteReview"

/**
 * Creates the app's navigation controller and registers the destinations in its [NavHost].
 *
 * The dashboard's Search and View my campsites buttons both open [CampsiteRoute].
 * The flow handles navigation within the feature and calls the app's Back action from its list.
 *
 * @param findUser Looks up a loaded profile by device ID for the messaging screens.
 */
@Composable
fun CampsiteApp(
    user: User?,
    users: List<User>,
    onAddUser: (User) -> Unit,
    onDeleteUser: (User) -> Task<Void>,
    onUpdateUser: (User, User) -> Task<Void>,
    findUser: (String) -> User?,
    userRepository: UserRepository,
    getAndroidId: (Context) -> String,
    authState: StateFlow<AuthState>,
    campsiteRepository: CampsiteRepository,
    reservationRepository: ReservationRepository,
    scheduleRepository: BookingScheduleRepository,
    lotteryRepository: LotteryRepository,
    notificationRepository: NotificationRepository,
    messageRepository: MessageRepository,
    feedbackRepository: FeedbackRepository? = null
) {
    // This controller keeps the app's back stack. The NavHost below displays its current destination.
    val navController = rememberNavController()
    val currentProfileState = rememberUpdatedState(user)
    val currentProfile by currentProfileState
    val currentUsers = rememberUpdatedState(users)
    val currentFindUser by rememberUpdatedState(findUser)
    val campsiteSnapshot by campsiteRepository.snapshots.collectAsState()
    val campsites by rememberUpdatedState(campsiteSnapshot.campsitesMap)
    val notificationPreviews by rememberUpdatedState(rememberNotificationPreviews(user?.deviceID))
    val goBack: () -> Unit = { navController.popBackStack() }
    val openConversation: (String) -> Unit = { reservationId ->
        navController.navigate("Conversation/${Uri.encode(reservationId)}") { launchSingleTop = true }
    }

    NavHost(
        navController = navController,
        startDestination = WELCOME_ROUTE,
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .safeDrawingPadding()
            .imePadding(),
        enterTransition = { fadeIn(tween(SCREEN_TRANSITION_DURATION_MILLIS)) },
        exitTransition = { fadeOut(tween(SCREEN_TRANSITION_DURATION_MILLIS)) }
    ) {
        composable(WELCOME_ROUTE) { HomeScreen(navController, authState) }
        composable("Signup") { Signup(navController, onAddUser, getAndroidId) }
        composable(DASHBOARD_ROUTE) {
            val inbox by notificationRepository.inbox.collectAsState()
            MainScreen(navController, currentProfile, notificationPreviews.unseen(inbox))
        }
        composable("AdminProfilesView") { AdminProfilesView(navController, currentUsers.value, onDeleteUser) }
        composable("AdminImageView") {
            AdminImageView(navController, currentUsers.value) { user ->
                onUpdateUser(user.copy(profileImage = ""), user)
            }
        }
        composable("ProfileScreen") {
            ProfileScreen(
                navController,
                currentProfile,
                onUpdateUser,
                onDeleteUser
            )
        }

        composable("ProfileScreen/AppPolicy") {
            AppPolicyScreen(
                navController,
            )
        }
        // "Search for campsites" shows the whole catalog.
        composable("CampsiteList") {
            CampsiteRoute(
                user = currentProfile,
                ownedOnly = false,
                campsiteRepository = campsiteRepository,
                lotteryRepository = lotteryRepository,
                userRepository = userRepository,
                feedbackRepository = feedbackRepository,
                onBack = goBack,
                onAdminImageView = { navController.navigate("AdminCampsiteImageView") }
            )
        }
        // "View my campsites" shows only the campsites you own.
        composable("MyCampsiteList") {
            CampsiteRoute(
                user = currentProfile,
                ownedOnly = true,
                campsiteRepository = campsiteRepository,
                lotteryRepository = lotteryRepository,
                userRepository = userRepository,
                feedbackRepository = feedbackRepository,
                onBack = goBack,
                onAdminImageView = { navController.navigate("AdminCampsiteImageView") }
            )
        }
        composable("$CAMPSITE_DETAILS_ROUTE/{campsiteName}") { entry ->
            val campsiteName = entry.arguments?.getString("campsiteName") ?: return@composable
            CampsiteRoute(
                user = currentProfile,
                ownedOnly = false,
                campsiteRepository = campsiteRepository,
                lotteryRepository = lotteryRepository,
                userRepository = userRepository,
                feedbackRepository = feedbackRepository,
                onBack = goBack,
                initialCampsiteName = campsiteName,
                onAdminImageView = { navController.navigate("AdminCampsiteImageView") }
            )
        }
        composable("$CAMPSITE_REVIEW_ROUTE/{campsiteName}") { entry ->
            val campsiteName = entry.arguments?.getString("campsiteName") ?: return@composable
            CampsiteRoute(
                user = currentProfile,
                ownedOnly = false,
                campsiteRepository = campsiteRepository,
                lotteryRepository = lotteryRepository,
                userRepository = userRepository,
                feedbackRepository = feedbackRepository,
                onBack = goBack,
                reviewCampsiteName = campsiteName,
                onAdminImageView = { navController.navigate("AdminCampsiteImageView") }
            )
        }

        

        for (route in listOf(RESERVATIONS_ROUTE, ADMIN_RESERVATIONS_ROUTE)) {
            val adminManagement = route == ADMIN_RESERVATIONS_ROUTE
            composable(route) {
                if (adminManagement && currentProfile?.userType?.trim()?.equals("admin", ignoreCase = true) != true) {
                    AdminReservationAccessDenied(goBack)
                } else {
                    ReservationMenuScreen(navController, adminManagement)
                }
            }
            composable("$route/{category}") { entry ->
                val category = ReservationCategory.entries.firstOrNull {
                    it.route == entry.arguments?.getString("category")
                }
                if (category != null) ReservationScreen(
                    navController, currentProfile, campsites, reservationRepository, scheduleRepository,
                    users = currentUsers.value,
                    lotteryRepository = lotteryRepository.takeUnless { adminManagement },
                    category = category,
                    adminManagement = adminManagement,
                    onReviewCampsite = feedbackRepository?.let {
                        { campsiteId ->
                            navController.navigate("$CAMPSITE_REVIEW_ROUTE/${Uri.encode(campsiteId)}") {
                                launchSingleTop = true
                            }
                        }
                    }
                )
            }
        }
        composable(ADMIN_BOOKING_PERIODS_ROUTE) {
            val profile = currentProfile
            if (profile?.userType?.trim()?.equals("admin", ignoreCase = true) == true) {
                ManageBookingPeriodsScreen(profile, campsites, lotteryRepository, scheduleRepository, onBack = goBack)
            } else {
                AdminReservationAccessDenied(goBack)
            }
        }
        composable("Reservations/Dates") {
            ReservedDatesScreen(
                navController,
                user = currentProfile,
                reservationRepository = reservationRepository,
                users = users
            )
        }

        for ((destination, view) in listOf(
            "LotteryInformation" to LotteryInformationView.JOINED,
            "MyCampsiteLotteries" to LotteryInformationView.OWNED,
            "AllActiveLotteries" to LotteryInformationView.ACTIVE
        )) {
            composable(destination) {
                LotteryInformationRoute(
                    view = view,
                    user = currentProfile,
                    campsites = campsites,
                    lotteryRepository = lotteryRepository,
                    userRepository = userRepository,
                    onViewWaitlist = { id -> navController.navigate("LotteryWaitlist/${Uri.encode(id)}") },
                    onEditLottery = { id -> navController.navigate("EditLottery/${Uri.encode(id)}") },
                    onBack = goBack
                )
            }
        }
        composable("EditLottery/{lotteryId}") { entry ->
            EditLotteryRoute(
                lotteryId = entry.arguments?.getString("lotteryId"),
                user = currentProfile,
                campsites = campsites,
                lotteryRepository = lotteryRepository,
                scheduleRepository = scheduleRepository,
                onBack = goBack
            )
        }
        composable("LotteryWaitlist/{lotteryId}") { entry ->
            LotteryWaitlistRoute(
                lotteryId = entry.arguments?.getString("lotteryId"),
                user = currentProfile,
                campsites = campsites,
                lotteryRepository = lotteryRepository,
                userRepository = userRepository,
                notificationRepository = notificationRepository,
                reservationRepository = reservationRepository,
                onBack = goBack,
                onOpenConversation = openConversation
            )
        }
        composable("CreateLotteryScreen") {
            CreateLotteryRoute(
                lotteryRepository = lotteryRepository,
                user = currentProfile,
                campsites = campsites,
                onBack = goBack
            )
        }

        composable(NOTIFICATIONS_ROUTE) { entry ->
            NotificationsRoute(
                navController = navController,
                lifecycle = entry.lifecycle,
                currentProfile = currentProfileState,
                currentUsers = currentUsers,
                notificationRepository = notificationRepository,
                previews = notificationPreviews,
                onOpenConversation = openConversation
            )
        }

        composable("NotificationLogs") {
            NotificationLogScreen(
                user = currentProfile,
                users = currentUsers.value,
                notificationRepository = notificationRepository,
                onBack = goBack
            )
        }

        composable("Messages") {
            ConversationListScreen(navController, currentProfile, currentFindUser, messageRepository)
        }
        composable("Conversation/{reservationId}") { backStackEntry ->
            val reservationId = backStackEntry.arguments?.getString("reservationId") ?: ""
            val lotterySnapshot by lotteryRepository.snapshots.collectAsState()
            ConversationScreen(
                navController, reservationId, currentProfile, currentFindUser, messageRepository,
                reservationRepository, scheduleRepository,
                findLottery = { id -> lotterySnapshot.allLotteries[id] }
            )
        }
        composable("MessageLog") {
            MessageLogScreen(navController, currentProfile, currentFindUser, messageRepository)
        }

        composable("AdminCampsiteImageView") { AdminCampsiteImageView(navController, campsites, campsiteRepository::updateCampsitePhoto ) }
    }
}
