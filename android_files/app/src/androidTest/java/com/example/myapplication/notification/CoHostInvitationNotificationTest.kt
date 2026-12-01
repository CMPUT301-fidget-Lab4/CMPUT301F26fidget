package com.example.myapplication.notification

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.myapplication.features.booking.BookingSchedule.Booking
import com.example.myapplication.features.notification.AppNotification
import com.example.myapplication.features.notification.CO_HOST_INVITATION_NOTIFICATION_TYPE
import com.example.myapplication.features.notification.CoHostInvitation
import com.example.myapplication.features.notification.CoHostInvitationStatus
import com.example.myapplication.features.notification.LotteryNotificationInbox
import com.example.myapplication.frontEnd.screens.NotificationViews.NotificationsScreen
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class CoHostInvitationNotificationTest {
    @get:Rule val compose = createComposeRule()

    private val invitation = AppNotification(
        id = "invite-1",
        userId = "campsite-owner",
        lotteryId = "lottery-1",
        type = CO_HOST_INVITATION_NOTIFICATION_TYPE,
        message = "Riverside invited your Pine campsite to co-host a lottery.",
        coHostInvitation = CoHostInvitation(
            campsiteId = "Pine",
            primaryCampsiteId = "Riverside",
            bookingStart = LocalDateTime.of(2032, 7, 3, 14, 0),
            bookingEnd = LocalDateTime.of(2032, 7, 6, 10, 0),
            status = CoHostInvitationStatus.PENDING,
            registrationStart = LocalDateTime.of(2032, 6, 26, 9, 0),
            registrationEnd = LocalDateTime.of(2032, 7, 2, 14, 0)
        )
    )
    private val acceptTag = "acceptCoHostInvitation_invite-1"
    private val declineTag = "declineCoHostInvitation_invite-1"

    private fun showInbox(
        document: AppNotification = invitation,
        onRespond: suspend (AppNotification, Boolean, Booking?) -> Unit
    ) {
        compose.setContent {
            MaterialTheme {
                NotificationsScreen(
                    inbox = LotteryNotificationInbox(
                        userId = document.userId, notifications = listOf(document), loading = false
                    ),
                    onBack = {},
                    onRespondToCoHostInvitation = onRespond
                )
            }
        }
    }

    @Test fun acceptingRequiresConfirmingTheStayDates() {
        val responses = mutableListOf<Pair<AppNotification, Boolean>>()
        showInbox { notification, accept, override ->
            assertEquals(null, override)
            responses.add(notification to accept)
        }

        compose.onNodeWithText("Co-host invitation").assertExists()
        compose.onNodeWithText("Registration opens", substring = true).assertExists()
        compose.onNodeWithText("Registration closes", substring = true).assertExists()
        compose.onNodeWithText("Booking times:", substring = true).assertExists()
        compose.onNodeWithText("Fixed booking times.").assertExists()
        compose.onNodeWithTag(acceptTag).performClick()
        compose.onNodeWithText("Accept co-host invitation?").assertExists()
        compose.onNodeWithTag("customCoHostInvitationBooking").assertDoesNotExist()
        compose.runOnIdle { assertEquals(emptyList<Pair<AppNotification, Boolean>>(), responses) }
        compose.onNodeWithTag("confirmCoHostInvitation").performClick()

        compose.onNodeWithText("Invitation accepted").assertExists()
        compose.onNodeWithTag(acceptTag).assertDoesNotExist()
        compose.onNodeWithTag(declineTag).assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(invitation to true), responses) }
    }

    @Test fun decliningSavesTheResponseAndRemovesBothActions() {
        val responses = mutableListOf<Pair<AppNotification, Boolean>>()
        showInbox { notification, accept, override ->
            assertEquals(null, override)
            responses.add(notification to accept)
        }

        compose.onNodeWithTag(declineTag).performClick()
        compose.onNodeWithText("Invitation declined").assertExists()
        compose.onNodeWithTag(acceptTag).assertDoesNotExist()
        compose.onNodeWithTag(declineTag).assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(invitation to false), responses) }
    }

    @Test fun aFailedResponseKeepsTheInvitationAvailable() {
        showInbox { _, _, _ -> error("The stay dates changed. Review the invitation and try again.") }

        compose.onNodeWithTag(acceptTag).performClick()
        compose.onNodeWithTag("confirmCoHostInvitation").performClick()
        compose.onNodeWithText("The stay dates changed. Review the invitation and try again.").assertExists()
        compose.onNodeWithTag(acceptTag).assertExists()
        compose.onNodeWithTag(declineTag).assertExists()
    }

    @Test fun flexibleInvitationOffersAWindowForOnlyTheInvitedCampsite() {
        val details = requireNotNull(invitation.coHostInvitation).copy(allowsCustomCoHostPeriods = true)
        val responses = mutableListOf<Booking?>()
        showInbox(invitation.copy(coHostInvitation = details)) { _, accept, override ->
            assertEquals(true, accept)
            responses.add(override)
        }

        compose.onNodeWithText("You can choose booking times for your campsite.").assertExists()
        compose.onNodeWithTag(acceptTag).performClick()
        compose.onNodeWithTag("customCoHostInvitationBooking").performScrollTo().performClick()
        compose.onNodeWithTag("coHostInvitationBookingStartDateButton").assertExists()
        compose.onNodeWithTag("coHostInvitationBookingEndTimeButton").assertExists()
        compose.onNodeWithTag("confirmCoHostInvitation").performClick()

        compose.runOnIdle {
            assertEquals(
                listOf(Booking(campsiteId = details.campsiteId, startDate = details.bookingStart, endDate = details.bookingEnd)),
                responses
            )
        }
    }
}
