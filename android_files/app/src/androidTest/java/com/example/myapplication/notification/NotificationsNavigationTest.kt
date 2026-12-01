package com.example.myapplication.notification

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.features.notification.AppNotification
import com.example.myapplication.features.profile.AuthState
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.features.notification.CO_HOST_INVITATION_NOTIFICATION_TYPE
import com.example.myapplication.features.notification.CoHostInvitation
import com.example.myapplication.features.notification.CoHostInvitationStatus
import com.example.myapplication.features.notification.LotteryNotificationInbox
import com.example.myapplication.features.notification.MESSAGE_NOTIFICATION_TYPE
import com.example.myapplication.features.notification.SentNotificationHistory
import com.example.myapplication.features.notification.SentWaitlistNotification
import com.example.myapplication.features.notification.WAITLIST_NOTIFICATION_TYPE
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.data.firebase.MessageRepository
import com.example.myapplication.data.firebase.NotificationRepository
import com.example.myapplication.data.firebase.ReservationRepository
import com.example.myapplication.data.firebase.UserRepository
import com.example.myapplication.data.firebase.UserSnapshot
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.theme.MyApplicationTheme
import com.example.myapplication.frontEnd.viewcontroller.CampsiteApp
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class NotificationsNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun useAppWindowPolicy() {
        compose.activityRule.scenario.onActivity { it.enableEdgeToEdge() }
    }

    @Test
    fun touchBackIsBelowTheStatusBarAndReturnsToTheExistingDashboard() {
        var rootBacks = 0
        compose.setContent { notificationApp(onRootBack = { rootBacks++ }) }
        openInbox()
        compose.onNodeWithTag("notificationsSentTab").assertDoesNotExist()
        compose.onNodeWithTag("notificationsSend").assertDoesNotExist()

        val statusBarPx = compose.runOnIdle {
            val root = compose.activity.window.decorView
            requireNotNull(ViewCompat.getRootWindowInsets(root))
                .getInsets(WindowInsetsCompat.Type.statusBars()).top
        }
        val back = compose.onNodeWithTag("notificationsBack")
        val topPx = back.getUnclippedBoundsInRoot().top.value * compose.density.density
        assertTrue("The touch target must begin below the status bar.", topPx >= statusBarPx)
        back.performTouchInput { click() }
        compose.onNodeWithTag("viewNotifications").assertIsDisplayed()

        openInbox()
        pressBack()
        compose.onNodeWithTag("viewNotifications").assertIsDisplayed()
        pressBack()
        compose.runOnIdle { assertEquals("Dashboard must be the only authenticated root.", 1, rootBacks) }
    }

    @Test
    fun androidBackReturnsToTheRoleSpecificDashboard() {
        val owner = profile.copy(userType = "campsite owner")
        compose.setContent { notificationApp(owner) }
        openInbox()
        pressBack()

        // Owner lottery actions are grouped in the Lotteries dropdown on the dashboard.
        compose.onNodeWithTag("lotteriesMenu").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("createLotteryButton").assertExists()
        compose.onNodeWithTag("viewOwnedLotteries").assertExists()
        compose.onNodeWithTag("adminMenu").assertDoesNotExist()
        compose.onNodeWithTag("adminProfileBrowse").assertDoesNotExist()
    }

    @Test
    fun ownerCanSwitchToSentMessagesGroupedByRecipientName() {
        val owner = profile.copy(userType = "campsite owner")
        val incoming = AppNotification(
            id = UUID.randomUUID().toString(),
            userId = owner.deviceID,
            type = WAITLIST_NOTIFICATION_TYPE,
            message = "Welcome to the River waitlist.",
            campsiteName = "Pine River"
        )
        val lotteryResult = results.first().copy(id = UUID.randomUUID().toString())
        val history = SentNotificationHistory(
            notifications = listOf(
                SentWaitlistNotification("z2", "zoe", "Zoe at send time", "Pine", "Pack a lantern.", 3000L),
                SentWaitlistNotification("z1", "zoe", null, "Pine", "Check-in starts at noon.", 2000L),
                SentWaitlistNotification("a1", "ada", "Ada", "Pine", "The south gate is open.", 1000L)
            ),
            loading = false
        )
        compose.setContent {
            notificationApp(
                owner,
                sentHistory = history,
                recipients = listOf(User(deviceID = "zoe", name = "Zoe")),
                received = listOf(incoming, lotteryResult)
            )
        }
        compose.onNodeWithText("Waitlist update · Pine River").assertIsDisplayed()
        compose.onNodeWithText(incoming.message).assertIsDisplayed()
        compose.onNodeWithText("Pack a lantern.").assertDoesNotExist()
        openInbox()
        compose.onNodeWithText(incoming.message).assertIsDisplayed()
        compose.onNodeWithText(lotteryResult.message).assertIsDisplayed()
        compose.onNodeWithText("Pack a lantern.").assertDoesNotExist()
        compose.onNodeWithTag("notificationsSentTab").performClick()

        compose.onNodeWithTag("notificationsClearAll").assertDoesNotExist()
        val ada = compose.onNodeWithTag("sentRecipient_ada")
        val zoe = compose.onNodeWithTag("sentRecipient_zoe")
        assertTrue(ada.getUnclippedBoundsInRoot().top < zoe.getUnclippedBoundsInRoot().top)
        compose.onNodeWithText("Ada").assertIsDisplayed()
        compose.onAllNodesWithText("Zoe").assertCountEquals(1)
        compose.onNodeWithText("Pack a lantern.").assertIsDisplayed()
        compose.onNodeWithText("Check-in starts at noon.").assertIsDisplayed()
        compose.onNodeWithText("The south gate is open.").assertIsDisplayed()
        compose.onNodeWithText(incoming.message).assertDoesNotExist()
        compose.onNodeWithTag("notificationsReceivedTab").performClick()
        compose.onNodeWithText(incoming.message).assertIsDisplayed()
        compose.onNodeWithText("Pack a lantern.").assertDoesNotExist()
        compose.onNodeWithTag("notificationsClearAll").assertIsDisplayed().performClick()
        compose.onNodeWithText("No notifications yet.").assertIsDisplayed()
        compose.onNodeWithText(incoming.message).assertDoesNotExist()
        compose.onNodeWithText(lotteryResult.message).assertDoesNotExist()

        compose.onNodeWithTag("notificationsSentTab").performClick()
        compose.onNodeWithText("Pack a lantern.").assertIsDisplayed()
        compose.onNodeWithText("Check-in starts at noon.").assertIsDisplayed()
        compose.onNodeWithText("The south gate is open.").assertIsDisplayed()
    }

    @Test
    fun ownerCanClearOtherNotificationsAndStillRespondToPendingCoHostInvitation() {
        val owner = profile.copy(userType = "campsite owner")
        val standard = results.first().copy(id = UUID.randomUUID().toString())
        val invitation = CoHostInvitation(
            campsiteId = "Pine",
            primaryCampsiteId = "Riverside",
            bookingStart = LocalDateTime.of(2032, 7, 3, 14, 0),
            bookingEnd = LocalDateTime.of(2032, 7, 6, 10, 0),
            status = CoHostInvitationStatus.PENDING
        )
        val pending = AppNotification(
            id = UUID.randomUUID().toString(),
            userId = owner.deviceID,
            lotteryId = "riverside-lottery",
            type = CO_HOST_INVITATION_NOTIFICATION_TYPE,
            message = "Riverside invited Pine to co-host a lottery.",
            coHostInvitation = invitation
        )
        val declined = pending.copy(
            id = UUID.randomUUID().toString(),
            lotteryId = "oak-lottery",
            message = "Oak invited Pine to co-host a lottery.",
            coHostInvitation = invitation.copy(primaryCampsiteId = "Oak", status = CoHostInvitationStatus.DECLINED)
        )
        compose.setContent { notificationApp(owner, received = listOf(standard, declined, pending)) }

        openInbox()
        val list = compose.onNodeWithTag("notificationsList")
        compose.onNodeWithText(standard.message).assertIsDisplayed()
        list.performScrollToKey(declined.id)
        compose.onNodeWithText("Invitation declined").assertIsDisplayed()
        compose.onNodeWithText("Clear other notifications").assertIsDisplayed()
        compose.onNodeWithTag("notificationsClearAll").performClick()

        list.performScrollToKey(pending.id)
        compose.onNodeWithText(pending.message).assertIsDisplayed()
        compose.onNodeWithTag("acceptCoHostInvitation_${pending.id}").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithTag("declineCoHostInvitation_${pending.id}").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText(standard.message).assertDoesNotExist()
        compose.onNodeWithText(declined.message).assertDoesNotExist()
        compose.onNodeWithTag("notificationsClearAll").assertDoesNotExist()

        compose.onNodeWithTag("acceptCoHostInvitation_${pending.id}").performClick()
        compose.onNodeWithText("Accept co-host invitation?").assertIsDisplayed()
    }

    @Test
    fun adminCanViewSentHistoryAndOpenTheSendingFlow() {
        val admin = profile.copy(userType = "admin")
        val sent = SentWaitlistNotification("admin-sent", "sam", "Sam", "Pine", "Bring a map.", 3000L)
        val incoming = results.first().copy(id = UUID.randomUUID().toString())
        compose.setContent {
            notificationApp(
                admin,
                sentHistory = SentNotificationHistory(listOf(sent), loading = false),
                received = listOf(incoming)
            )
        }
        openInbox()
        compose.onNodeWithText(incoming.message).assertIsDisplayed()
        compose.onNodeWithText(sent.message).assertDoesNotExist()
        compose.onNodeWithTag("notificationsClearAll").assertIsDisplayed().performClick()
        compose.onNodeWithText("No notifications yet.").assertIsDisplayed()
        compose.onNodeWithTag("notificationsSentTab").performClick()
        compose.onNodeWithTag("notificationsClearAll").assertDoesNotExist()
        compose.onNodeWithText(sent.message).assertIsDisplayed()
        compose.onNodeWithText(incoming.message).assertDoesNotExist()
        compose.onNodeWithTag("notificationsSend").performClick()
        compose.onNodeWithText("All active lotteries").assertIsDisplayed()

        pressBack()
        compose.onNodeWithText(sent.message).assertIsDisplayed()
    }

    @Test
    fun messageAlertOpensTheReservationConversationAndReturnsToNotifications() {
        val notification = AppNotification(
            id = "new-message",
            userId = profile.deviceID,
            type = MESSAGE_NOTIFICATION_TYPE,
            message = "You received a reservation message.",
            reservationId = "pine river-reservation"
        )
        compose.setContent { notificationApp(received = listOf(notification)) }
        openInbox()
        compose.onNodeWithText("New message").assertIsDisplayed()
        compose.onNodeWithText("Open conversation").performClick()

        compose.onNodeWithTag("conversationTitle").assertIsDisplayed()
        pressBack()
        compose.onNodeWithText("New message").assertIsDisplayed()
    }

    @Test
    fun viewingReceivedClearsTheWelcomePreviewUntilAnotherAlertArrives() {
        val first = results.first().copy(id = UUID.randomUUID().toString())
        val inbox = MutableStateFlow(LotteryNotificationInbox(profile.deviceID, listOf(first), loading = false))
        compose.setContent { notificationApp(receivedUpdates = inbox) }

        compose.onNodeWithTag("latestReceivedNotification").assertIsDisplayed()
        openInbox()
        compose.onNodeWithText(first.message).assertIsDisplayed()
        pressBack()
        compose.onNodeWithTag("latestReceivedNotification").assertDoesNotExist()

        val next = first.copy(id = UUID.randomUUID().toString(), message = "A new lottery update.")
        compose.runOnIdle { inbox.value = inbox.value.copy(notifications = listOf(next, first)) }
        compose.onNodeWithText(next.message).assertIsDisplayed()
        openInbox()
        compose.onNodeWithText(first.message).assertIsDisplayed()
        compose.onNodeWithText(next.message).assertIsDisplayed()
    }

    @Test
    fun entrantCanClearAllReceivedAlertsAndStillSeeNewArrivals() {
        val lotteryResult = results.first().copy(id = UUID.randomUUID().toString())
        val waitlist = AppNotification(
            id = UUID.randomUUID().toString(),
            userId = profile.deviceID,
            type = WAITLIST_NOTIFICATION_TYPE,
            message = "Check-in opens at noon."
        )
        val message = AppNotification(
            id = UUID.randomUUID().toString(),
            userId = profile.deviceID,
            type = MESSAGE_NOTIFICATION_TYPE,
            message = "You received a reservation message."
        )
        val received = listOf(lotteryResult, waitlist, message)
        val inbox = MutableStateFlow(LotteryNotificationInbox(profile.deviceID, listOf(lotteryResult)))
        val appInstance = mutableStateOf(0)
        compose.setContent {
            key(appInstance.value) { notificationApp(receivedUpdates = inbox) }
        }

        openInbox()
        compose.onNodeWithTag("notificationsClearAll").assertDoesNotExist()
        compose.runOnIdle { inbox.value = inbox.value.copy(notifications = received, loading = false) }
        received.forEach { compose.onNodeWithText(it.message).assertIsDisplayed() }
        compose.onNodeWithTag("notificationsClearAll").assertIsDisplayed().performClick()
        compose.onNodeWithText("No notifications yet.").assertIsDisplayed()
        compose.onNodeWithTag("notificationsClearAll").assertDoesNotExist()
        received.forEach { compose.onNodeWithText(it.message).assertDoesNotExist() }

        compose.runOnIdle { appInstance.value++ }
        compose.onNodeWithTag("latestReceivedNotification").assertDoesNotExist()
        openInbox()
        compose.onNodeWithText("No notifications yet.").assertIsDisplayed()
        received.forEach { compose.onNodeWithText(it.message).assertDoesNotExist() }

        val newResult = lotteryResult.copy(id = UUID.randomUUID().toString(), message = "A new lottery update.")
        compose.runOnIdle { inbox.value = inbox.value.copy(notifications = listOf(newResult) + received) }
        compose.onNodeWithText(newResult.message).assertIsDisplayed()
        received.forEach { compose.onNodeWithText(it.message).assertDoesNotExist() }
        compose.onNodeWithTag("notificationsClearAll").assertIsDisplayed()
    }

    @Test
    fun nativeBackReturnsToWelcomeWhenTheProfileIsRemoved() {
        val currentUser = mutableStateOf<User?>(profile)
        val auth = MutableStateFlow<AuthState>(AuthState.LoggedIn(profile))
        compose.setContent { notificationApp(currentUser.value, auth) }
        openInbox()
        compose.runOnIdle {
            currentUser.value = null
            auth.value = AuthState.NotRegistered
        }

        compose.onNodeWithTag("notificationsBack").assertIsDisplayed()
        pressBack()
        compose.onNodeWithTag("welcomeSignUpButton").assertIsDisplayed()
    }

    @Test
    fun compactPhoneAtMaximumFontScaleCanScrollAndGoBack() {
        assertScrollableInbox(DpSize(320.dp, 480.dp), fontScale = 2f)
    }

    @Test
    fun expandedTabletViewportCanScrollAndGoBack() {
        assertScrollableInbox(DpSize(840.dp, 720.dp), fontScale = 1.3f)
    }

    @Test
    fun landscapeWindowAtLargeFontScaleCanScrollAndGoBack() {
        // Android can ignore app-requested orientation on large screens.
        if (compose.activity.resources.configuration.smallestScreenWidthDp < 600) {
            compose.activityRule.scenario.onActivity {
                it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
            compose.waitUntil(10_000) {
                compose.activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            }
        }
        assertScrollableInbox(DpSize(680.dp, 320.dp), fontScale = 1.5f)
    }

    private fun assertScrollableInbox(viewport: DpSize, fontScale: Float) {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(viewport)) {
                DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(fontScale)) {
                    notificationApp()
                }
            }
        }
        openInbox()
        compose.onNodeWithTag("notificationsList").performScrollToIndex(results.lastIndex)
        compose.onNodeWithText(results.last().message).assertIsDisplayed()
        compose.onNodeWithTag("notificationsBack").performClick()
        compose.onNodeWithTag("viewNotifications").assertIsDisplayed()
    }

    private fun openInbox() {
        compose.onNodeWithTag("viewNotifications").assertIsDisplayed().performClick()
        compose.onNodeWithTag("notificationsBack").assertIsDisplayed()
    }

    @Composable
    private fun notificationApp(
        user: User? = profile,
        auth: MutableStateFlow<AuthState> = remember { MutableStateFlow<AuthState>(AuthState.LoggedIn(profile)) },
        onRootBack: (() -> Unit)? = null,
        sentHistory: SentNotificationHistory? = null,
        recipients: List<User> = emptyList(),
        received: List<AppNotification> = results,
        receivedUpdates: MutableStateFlow<LotteryNotificationInbox>? = null
    ) {
        BackHandler(enabled = onRootBack != null) { onRootBack?.invoke() }
        val notificationRepository = remember {
            mockk<NotificationRepository>().also { repository ->
                every { repository.inbox } returns (receivedUpdates ?: MutableStateFlow(
                    LotteryNotificationInbox(profile.deviceID, received, loading = false)
                ))
                sentHistory?.let { history ->
                    every { repository.observeSentNotifications(profile.deviceID) } returns MutableStateFlow(history)
                }
            }
        }
        val users = listOfNotNull(user) + recipients
        MyApplicationTheme(dynamicColor = false) {
            CampsiteApp(
                user = user,
                users = users,
                onAddUser = {},
                onDeleteUser = { error("No profile writes in this fixture") },
                onUpdateUser = { _, _ -> error("No profile writes in this fixture") },
                findUser = { id -> user?.takeIf { it.deviceID == id } },
                userRepository = remember(users) {
                    mockk<UserRepository>(relaxed = true).also { repository ->
                        every { repository.userSnapshots } returns MutableStateFlow(
                            UserSnapshot(users.associateBy { it.deviceID }, profile.deviceID)
                        )
                        every { repository.getAllActiveLotteryWaitlists(any(), any()) } returns emptyList()
                    }
                },
                getAndroidId = { profile.deviceID },
                authState = auth,
                campsiteRepository = remember {
                    mockk<CampsiteRepository>().also { repository ->
                        every { repository.snapshots } returns MutableStateFlow(CampsiteRepository.Snapshot())
                    }
                },
                reservationRepository = remember { mockk<ReservationRepository>(relaxed = true) },
                scheduleRepository = remember { mockk<BookingScheduleRepository>(relaxed = true) },
                lotteryRepository = remember {
                    mockk<LotteryRepository>(relaxed = true).also { repository ->
                        every { repository.snapshots } returns MutableStateFlow(LotteryRepository.Snapshot())
                    }
                },
                notificationRepository = notificationRepository,
                messageRepository = remember { mockk<MessageRepository>(relaxed = true) }
            )
        }
    }

    private val profile = User(deviceID = "notification-test", name = "Alex", userType = "entrant")
    private val results = List(18) { index ->
        AppNotification(
            id = "outcome-$index",
            userId = profile.deviceID,
            type = "WIN",
            message = "Result ${index + 1}. Your invitation for the lakeside campsite is ready in Reservations."
        )
    }
}
