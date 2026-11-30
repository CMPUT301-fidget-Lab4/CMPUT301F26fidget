package com.example.myapplication.frontEnd.screens.NotificationViews

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.myapplication.features.notification.AppNotification
import com.example.myapplication.features.notification.LotteryNotificationInbox
import com.example.myapplication.features.notification.RESERVATION_CANCELLED_NOTIFICATION_TYPE
import com.example.myapplication.features.notification.RESERVATION_CONFIRMED_NOTIFICATION_TYPE
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.test.onAllNodesWithText

/** Exercises inbox and administrative log rendering and callback handling using local fixtures. */
class NotificationScreensTest {

    @get:Rule val composeRule = createComposeRule()

    private val confirmed = AppNotification(
        id = "n1", userId = "entrant1", lotteryId = "L1",
        type = RESERVATION_CONFIRMED_NOTIFICATION_TYPE,
        message = "Your reservation at Lakeside is booked.", createdAt = 2_000L
    )
    private val cancelled = AppNotification(
        id = "n2", userId = "entrant1", lotteryId = "L1",
        type = RESERVATION_CANCELLED_NOTIFICATION_TYPE,
        message = "Your reservation at Lakeside was cancelled.", read = true, createdAt = 1_000L
    )

    // ---- entrant inbox (NotificationsScreen) ----

    private fun showInbox(notifications: List<AppNotification>) {
        composeRule.setContent {
            MaterialTheme {
                NotificationsScreen(
                    inbox = LotteryNotificationInbox(userId = "entrant1", notifications = notifications, loading = false),
                    onBack = {}
                )
            }
        }
    }

    @Test fun inbox_showsReservationConfirmationWithItsTitle() {
        showInbox(listOf(confirmed))
        composeRule.onNodeWithText("Reservation confirmed").assertExists()
        composeRule.onNodeWithText("Your reservation at Lakeside is booked.").assertExists()
    }

    @Test fun inbox_showsCancellationWithItsTitle() {
        showInbox(listOf(cancelled))
        composeRule.onNodeWithText("Reservation cancelled").assertExists()
        composeRule.onNodeWithText("Your reservation at Lakeside was cancelled.").assertExists()
    }

    @Test fun inbox_showsBothMessagesTogether() {
        showInbox(listOf(confirmed, cancelled))
        composeRule.onNodeWithText("Reservation confirmed").assertExists()
        composeRule.onNodeWithText("Reservation cancelled").assertExists()
    }

    // ---- admin log (NotificationLogContent) ----

    private fun showLog(
        isAdmin: Boolean = true,
        logs: List<AppNotification> = emptyList(),
        loading: Boolean = false,
        loadError: String? = null,
        onRetry: () -> Unit = {},
        onBack: () -> Unit = {}
    ) {
        composeRule.setContent {
            MaterialTheme {
                NotificationLogContent(isAdmin, logs, loading, loadError, emptyList(), onRetry, onBack)
            }
        }
    }

    @Test fun log_nonAdminIsToldAccessIsDenied() {
        showLog(isAdmin = false, logs = listOf(confirmed))
        composeRule.onNodeWithTag("notificationLogDenied").assertExists()
        composeRule.onNodeWithTag("notificationLogList").assertDoesNotExist()
    }

    @Test fun log_showsLoadingIndicatorWhileLoading() {
        showLog(loading = true)
        composeRule.onNodeWithTag("notificationLogLoading").assertExists()
    }

    @Test fun log_showsEmptyMessageWhenThereAreNoNotifications() {
        showLog(logs = emptyList())
        composeRule.onNodeWithTag("noNotificationLogs").assertExists()
    }

    /** The admin sees a notification’s title, body, and recipient context. */
    @Test fun log_showsEntriesWithTitleMessageAndRecipient() {
        showLog(logs = listOf(confirmed, cancelled))
        composeRule.onNodeWithTag("notificationLogList").assertExists()
        composeRule.onNodeWithText("Reservation confirmed").assertExists()
        composeRule.onNodeWithText("Your reservation at Lakeside is booked.").assertExists()
        composeRule.onNodeWithText("Reservation cancelled").assertExists()
        // with no loaded profile, the recipient falls back to the device ID
        composeRule.onAllNodesWithTextCount("To: entrant1", expected = 2)
    }

    @Test fun log_marksReadAndUnreadEntries() {
        showLog(logs = listOf(confirmed, cancelled))
        composeRule.onNodeWithText("Unread", substring = true).assertExists()
        composeRule.onNodeWithText("· Read", substring = true).assertExists()
    }

    /** An error exposes a Retry action that invokes the supplied reloading callback once. */
    @Test fun log_showsErrorAndRetryCallsBack() {
        var retries = 0
        showLog(loadError = "Your account cannot read the notification log.", onRetry = { retries++ })
        composeRule.onNodeWithTag("notificationLogError").assertExists()
        composeRule.onNodeWithTag("notificationLogRetry").performClick()
        assertEquals(1, retries)
    }

    @Test fun log_backButtonCallsBack() {
        var backs = 0
        showLog(onBack = { backs++ })
        composeRule.onNodeWithTag("notificationLogBack").performClick()
        assertEquals(1, backs)
    }
}

private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(
    text: String, expected: Int
) {
    val count = onAllNodesWithText(text).fetchSemanticsNodes().size
    assertEquals(expected, count)
}