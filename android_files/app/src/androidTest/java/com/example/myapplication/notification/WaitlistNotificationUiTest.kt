package com.example.myapplication.notification

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.data.firebase.MessageRepository
import com.example.myapplication.data.firebase.NotificationRepository
import com.example.myapplication.data.firebase.ReservationRepository
import com.example.myapplication.data.firebase.UserRepository
import com.example.myapplication.data.firebase.UserSnapshot
import com.example.myapplication.features.booking.Reservation
import com.example.myapplication.features.booking.ReservationStatus
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.lottery.Registration
import com.example.myapplication.features.notification.AppNotification
import com.example.myapplication.features.notification.LotteryNotificationInbox
import com.example.myapplication.features.notification.WAITLIST_NOTIFICATION_TYPE
import com.example.myapplication.features.profile.AuthState
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.LotteryViews.LotteryWaitlistScreen
import com.example.myapplication.frontEnd.theme.MyApplicationTheme
import com.example.myapplication.frontEnd.viewcontroller.CampsiteApp
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.time.LocalDateTime
import java.util.UUID

/** Exercises the production Compose screens and routes with a fake Firebase boundary. */
@RunWith(AndroidJUnit4::class)
class WaitlistNotificationUiTest {
    @get:Rule val compose = createComposeRule()

    private val owner = User(userType = "campsite owner", deviceID = "owner")
    private val alex = User(userType = "entrant", name = "Alex Entrant", deviceID = "alex")
    private val sam = User(userType = "entrant", name = "Sam Entrant", deviceID = "sam")
    private val campsites = mapOf(
        "River" to Campsite(name = "River", ownerID = "other-owner"),
        "Pine" to Campsite(name = "Pine", ownerID = owner.deviceID)
    )
    private val lottery = Lottery(
        id = "shared-lottery",
        ownerId = "other-owner",
        campsites = campsites,
        period = Registration(LocalDateTime.of(2035, 1, 1, 0, 0), LocalDateTime.of(2035, 1, 3, 0, 0)),
        waitlist = mapOf(alex.deviceID to alex, sam.deviceID to sam)
    )

    /** The selected roster entry supplies the message recipient. */
    @Test
    fun ownerSendsToTheSelectedEntrantFromTheLotteryWaitlist() {
        val notifications = repository(owner)
        val delivery = CompletableDeferred<Unit>()
        coEvery { notifications.sendWaitlistNotification(any(), any(), any(), any(), any(), any()) } coAnswers {
            UUID.fromString(arg<String>(5))
            delivery.await()
        }
        compose.setContent { app(owner, notifications) }

        node("viewOwnedLotteries").performClick()
        node("viewWaitlist_${lottery.id}").performScrollTo().performClick()
        node("waitlistTitle").assertIsDisplayed()
        node("waitlistEntrantName_alex").assertTextEquals("Alex Entrant")
        node("waitlistEntrantName_sam").assertTextEquals("Sam Entrant")
        node("waitlistSendNotification").assertDoesNotExist()
        openComposer("sam")
        compose.onNodeWithText("To Sam Entrant").assertIsDisplayed()
        node("waitlistNotificationMessage").performTextInput("  Check-in opens at noon.  ")
        node("waitlistNotificationSend").performClick()

        node("waitlistNotificationSend").assertIsNotEnabled()
        node("waitlistNotificationCancel").assertIsNotEnabled()
        node("waitlistNotificationSend").performTouchInput { repeat(3) { click() } }
        coVerify(exactly = 1) { notifications.sendWaitlistNotification(any(), any(), any(), any(), any(), any()) }
        coVerify(exactly = 1) {
            notifications.sendWaitlistNotification(owner.deviceID, sam.deviceID, "Pine", lottery.id, "Check-in opens at noon.", any())
        }
        node("waitlistNotificationSuccess").assertDoesNotExist()
        compose.runOnIdle { delivery.complete(Unit) }

        node("waitlistNotificationDialog").assertDoesNotExist()
        node("waitlistNotificationSuccess").assertTextEquals("Notification sent to Sam Entrant.")
    }

    /** Blank drafts leave the action disabled, and cancelling discards entered text. */
    @Test
    fun emptyAndWhitespaceMessagesAreDisabledAndCancelDiscardsTheDraft() {
        val notifications = repository(owner)
        compose.setContent { app(owner, notifications) }
        node("viewOwnedLotteries").performClick()
        node("viewWaitlist_${lottery.id}").performScrollTo().performClick()
        openComposer("alex")

        node("waitlistNotificationSend").assertIsNotEnabled()
        node("waitlistNotificationMessage").performTextInput("   ")
        node("waitlistNotificationSend").assertIsNotEnabled()
        node("waitlistNotificationMessage").performTextInput("A draft to discard")
        node("waitlistNotificationCancel").performClick()

        node("waitlistNotificationDialog").assertDoesNotExist()
        node("waitlistNotificationSuccess").assertDoesNotExist()
        node("waitlistSendNotification").performClick()
        node("waitlistNotificationSend").assertIsNotEnabled()
        coVerify(exactly = 0) { notifications.sendWaitlistNotification(any(), any(), any(), any(), any(), any()) }
    }

    /** Retry preserves both the message text and submission identity after a failed send. */
    @Test
    fun failedSendKeepsDraftAndRetryUsesTheSameSubmission() {
        val submissions = mutableListOf<Pair<String, String>>()
        compose.setContent {
            LotteryWaitlistScreen(owner, lottery, campsites, onBack = {}, onSendNotification = { _, _, message, id ->
                submissions += message to id
                if (submissions.size == 1) throw IOException("Unavailable")
            })
        }
        openComposer("alex")
        node("waitlistNotificationMessage").performTextInput("Road access has reopened.")
        node("waitlistNotificationSend").performClick()

        node("waitlistNotificationError").assertIsDisplayed()
        node("waitlistNotificationSuccess").assertDoesNotExist()
        node("waitlistNotificationSend").performClick()

        node("waitlistNotificationDialog").assertDoesNotExist()
        node("waitlistNotificationSuccess").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(2, submissions.size)
            assertEquals("Road access has reopened.", submissions.first().first)
            assertEquals(submissions.first(), submissions.last())
        }
    }

    /** A live draw update dismisses an already-open waitlist draft. */
    @Test
    fun drawClosesTheOwnersOpenWaitlistComposer() {
        val record = mutableStateOf(lottery)
        compose.setContent {
            LotteryWaitlistScreen(owner, record.value, campsites, onBack = {},
                onSendNotification = { _, _, _, _ -> error("The draft should not be sent") })
        }
        openComposer("alex")

        compose.runOnIdle { record.value = lottery.copy(drawn = true, winners = listOf(sam.deviceID)) }

        node("waitlistNotificationDialog").assertDoesNotExist()
        node("waitlistSendNotification").assertDoesNotExist()
        node("waitlistEntrant_alex").assertIsDisplayed().assertHasNoClickAction()
    }

    /** After the draw, the roster links to the winner’s reservation conversation. */
    @Test
    fun ownerCanMessageTheWinnerFromTheDrawnWaitlist() {
        val drawn = lottery.copy(ownerId = owner.deviceID, drawn = true, winners = listOf(sam.deviceID))
        val winningReservation = Reservation(
            id = "${drawn.id}_${sam.deviceID}", lotteryId = drawn.id, ownerId = owner.deviceID,
            entrantId = sam.deviceID, status = ReservationStatus.INVITED
        )
        val otherReservation = winningReservation.copy(id = "other-reservation", entrantId = alex.deviceID)
        val notifications = repository(owner)
        val messages = mockk<MessageRepository>(relaxed = true)
        compose.setContent { app(owner, notifications, drawn, listOf(winningReservation, otherReservation), messages) }

        node("viewOwnedLotteries").performClick()
        node("viewWaitlist_${drawn.id}").performScrollTo().performClick()
        node("waitlistTitle").assertIsDisplayed()
        node("waitlistEntrantName_alex").assertIsDisplayed()
        node("waitlistSendNotification").assertDoesNotExist()
        node("messageWinner_alex").assertDoesNotExist()
        node("messageWinner_sam").performScrollTo().performClick()

        node("messageInput").assertIsDisplayed()
        verify(exactly = 1) { messages.listenToConversation(winningReservation.id, any()) }
        coVerify(exactly = 0) { notifications.sendWaitlistNotification(any(), any(), any(), any(), any(), any()) }
    }

    /** Persisted listing ownership alone grants no access after campsite ownership changes. */
    @Test
    fun staleLotteryOwnerCannotOpenWaitlistOrCompose() {
        val staleOwner = owner.copy(deviceID = "previous-owner")
        compose.setContent {
            LotteryWaitlistScreen(
                staleOwner, lottery.copy(ownerId = staleOwner.deviceID), campsites, onBack = {},
                onSendNotification = { _, _, _, _ -> error("The owner lost access") }
            )
        }
        node("waitlistAccessMessage").assertIsDisplayed()
        node("waitlistEntrant_alex").assertDoesNotExist()
        node("waitlistSendNotification").assertDoesNotExist()
    }

    /** The admin can send from another owner’s participating site. */
    @Test
    fun administratorCanSendThroughAnAvailableCampsiteTheyDoNotOwn() {
        val admin = User(userType = "admin", name = "Administrator", deviceID = "admin")
        val sharedLottery = lottery.copy(
            campsites = mapOf("Unavailable" to null) + lottery.campsites,
            waitlist = lottery.waitlist + (admin.deviceID to admin)
        )
        var submission = emptyList<String>()
        compose.setContent {
            LotteryWaitlistScreen(
                admin, sharedLottery, campsites, onBack = {},
                onSendNotification = { campsiteId, recipientId, message, _ ->
                    submission = listOf(campsiteId, recipientId, message)
                }
            )
        }

        node("waitlistEntrant_admin").assertIsDisplayed().assertHasNoClickAction()
        openComposer("alex")
        node("waitlistNotificationMessage").performTextInput("Road access has reopened.")
        node("waitlistNotificationSend").performClick()

        node("waitlistNotificationSuccess").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(listOf("River", alex.deviceID, "Road access has reopened."), submission)
        }
    }

    /** The admin’s own participating site is selected when it is available. */
    @Test
    fun administratorPrefersSendingThroughTheirOwnParticipatingCampsite() {
        var submittedCampsite: String? = null
        compose.setContent {
            LotteryWaitlistScreen(
                owner.copy(userType = "admin"), lottery, campsites, onBack = {},
                onSendNotification = { campsiteId, _, _, _ -> submittedCampsite = campsiteId }
            )
        }

        openComposer("sam")
        node("waitlistNotificationMessage").performTextInput("Check-in opens at noon.")
        node("waitlistNotificationSend").performClick()

        node("waitlistNotificationSuccess").assertIsDisplayed()
        compose.runOnIdle { assertEquals("Pine", submittedCampsite) }
    }

    @Test
    fun entrantCanReadTheWaitlistMessageInTheNotificationsRoute() {
        val message = "Check-in opens at noon."
        val notification = AppNotification(
            id = "waitlist-notice", userId = sam.deviceID, lotteryId = lottery.id,
            type = WAITLIST_NOTIFICATION_TYPE, message = message
        )
        val notifications = repository(sam, listOf(notification))
        compose.setContent { app(sam, notifications) }

        node("viewNotifications").performClick()
        compose.onNodeWithText("Waitlist update").assertIsDisplayed()
        compose.onNodeWithText(message).assertIsDisplayed()
    }

    private fun node(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true)

    private fun openComposer(recipientId: String) {
        node("waitlistEntrant_$recipientId").performClick().assertIsSelected()
        node("waitlistSendNotification").assertIsDisplayed().performClick()
        node("waitlistNotificationDialog").assertIsDisplayed()
    }

    private fun repository(profile: User, items: List<AppNotification> = emptyList()): NotificationRepository =
        mockk<NotificationRepository>().also { repository ->
            every { repository.inbox } returns MutableStateFlow(
                LotteryNotificationInbox(profile.deviceID, items, loading = false)
            )
        }

    @Composable
    private fun app(
        profile: User,
        notifications: NotificationRepository,
        record: Lottery = lottery,
        reservations: List<Reservation> = emptyList(),
        messages: MessageRepository? = null
    ) {
        MyApplicationTheme(dynamicColor = false) {
            CampsiteApp(
                user = profile,
                users = listOf(profile, alex, sam).distinctBy { it.deviceID },
                onAddUser = {},
                onDeleteUser = { error("Unexpected profile deletion") },
                onUpdateUser = { _, _ -> error("Unexpected profile update") },
                findUser = { id -> listOf(profile, alex, sam).firstOrNull { it.deviceID == id } },
                userRepository = remember {
                    mockk<UserRepository>().also { repository ->
                        val profiles = listOf(profile, alex, sam).associateBy { it.deviceID }
                        every { repository.userSnapshots } returns MutableStateFlow(
                            UserSnapshot(profiles, profile.deviceID)
                        )
                        every { repository.getLotteryWaitlist(record, campsites, any()) } returns record
                    }
                },
                getAndroidId = { profile.deviceID },
                authState = remember { MutableStateFlow<AuthState>(AuthState.LoggedIn(profile)) },
                campsiteRepository = remember {
                    mockk<CampsiteRepository>().also { repository ->
                        every { repository.snapshots } returns MutableStateFlow(CampsiteRepository.Snapshot(campsites))
                        every { repository.bookingSchedules } returns BookingScheduleRepository.Catalog()
                    }
                },
                reservationRepository = remember {
                    mockk<ReservationRepository>(relaxed = true).also { repository ->
                        every { repository.listenForOwner(owner.deviceID, any(), any(), any()) } answers {
                            lastArg<(List<Reservation>) -> Unit>()(reservations)
                            mockk(relaxed = true)
                        }
                    }
                },
                scheduleRepository = remember { mockk(relaxed = true) },
                lotteryRepository = remember {
                    mockk<LotteryRepository>().also { repository ->
                        every { repository.snapshots } returns MutableStateFlow(
                            LotteryRepository.Snapshot(mapOf(record.id to record), lotteriesLoaded = true)
                        )
                        every { repository.getOwnedLotteries(owner, campsites, any()) } returns listOf(record)
                    }
                },
                notificationRepository = notifications,
                messageRepository = messages ?: remember { mockk(relaxed = true) }
            )
        }
    }
}
