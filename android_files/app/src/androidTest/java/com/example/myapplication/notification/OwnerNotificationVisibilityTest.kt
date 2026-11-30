package com.example.myapplication.frontEnd.screens.NotificationViews

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.example.myapplication.features.notification.AppNotification
import com.example.myapplication.features.notification.LotteryNotificationInbox
import com.example.myapplication.features.notification.RESERVATION_CONFIRMED_NOTIFICATION_TYPE
import com.example.myapplication.features.notification.WAITLIST_NOTIFICATION_TYPE
import org.junit.Rule
import org.junit.Test

/** Checks recipient inbox visibility for owner messages and administrator-only access to the combined log. */
class OwnerNotificationVisibilityTest {

    @get:Rule val composeRule = createComposeRule()

    // What a campsite owner sends to everyone on a waitlist
    private val waitlistMessage = AppNotification(
        id = "w1", userId = "entrant1", lotteryId = "L1",
        type = WAITLIST_NOTIFICATION_TYPE,
        message = "The lottery draw for Lakeside will happen in 3 days.",
        createdAt = 3_000L
    )
    private val waitlistMessageForSecondEntrant = waitlistMessage.copy(id = "w2", userId = "entrant2")

    // What the app sends automatically
    private val confirmation = AppNotification(
        id = "c1", userId = "entrant1", lotteryId = "L1",
        type = RESERVATION_CONFIRMED_NOTIFICATION_TYPE,
        message = "Your reservation at Lakeside is booked.", createdAt = 2_000L
    )

    private fun showInbox(vararg notifications: AppNotification) {
        composeRule.setContent {
            MaterialTheme {
                NotificationsScreen(
                    inbox = LotteryNotificationInbox(
                        userId = "entrant1", notifications = notifications.toList(), loading = false
                    ),
                    onBack = {}
                )
            }
        }
    }

    private fun showAdminLog(isAdmin: Boolean, vararg logs: AppNotification) {
        composeRule.setContent {
            MaterialTheme {
                NotificationLogContent(
                    isAdmin = isAdmin, logs = logs.toList(), loading = false,
                    loadError = null, users = emptyList(), onRetry = {}, onBack = {}
                )
            }
        }
    }

    // ---- the entrant receives what the owner sent ----

    @Test fun entrant_seesOwnerWaitlistMessageInInbox() {
        showInbox(waitlistMessage)
        composeRule.onNodeWithText("Waitlist update").assertExists()
        composeRule.onNodeWithText("The lottery draw for Lakeside will happen in 3 days.").assertExists()
    }

    @Test fun entrant_seesOwnerMessageAndSystemNotificationTogether() {
        showInbox(waitlistMessage, confirmation)
        composeRule.onNodeWithText("Waitlist update").assertExists()
        composeRule.onNodeWithText("Reservation confirmed").assertExists()
    }

    // ---- the admin can view them ----

    @Test fun admin_seesOwnerWaitlistMessageInLog() {
        showAdminLog(true, waitlistMessage)
        composeRule.onNodeWithTag("notificationLogList").assertExists()
        composeRule.onNodeWithText("Waitlist update").assertExists()
        composeRule.onNodeWithText("The lottery draw for Lakeside will happen in 3 days.").assertExists()
        composeRule.onNodeWithText("To: entrant1").assertExists()
    }

    @Test fun admin_seesOwnerAndSystemNotificationsTogether() {
        showAdminLog(true, waitlistMessage, confirmation)
        composeRule.onNodeWithText("Waitlist update").assertExists()
        composeRule.onNodeWithText("Reservation confirmed").assertExists()
    }

    /** Separate recipient records remain individually visible in the administrative log. */
    @Test fun admin_seesEachRecipientOfAWaitlistMessage() {
        showAdminLog(true, waitlistMessage, waitlistMessageForSecondEntrant)
        composeRule.onNodeWithText("To: entrant1").assertExists()
        composeRule.onNodeWithText("To: entrant2").assertExists()
    }

    @Test fun nonAdmin_cannotSeeOwnerMessagesInLog() {
        showAdminLog(false, waitlistMessage)
        composeRule.onNodeWithTag("notificationLogDenied").assertExists()
        composeRule.onNodeWithText("The lottery draw for Lakeside will happen in 3 days.").assertDoesNotExist()
    }
}