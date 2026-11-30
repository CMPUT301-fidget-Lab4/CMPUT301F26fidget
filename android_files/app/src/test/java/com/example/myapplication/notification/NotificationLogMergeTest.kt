package com.example.myapplication.features.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks aggregate notification-log ordering, limits, and titles across system and owner notices. */
class NotificationLogMergeTest {

    private fun n(id: String, at: Long, type: String = "LOSE") =
        AppNotification(id = id, createdAt = at, type = type)

    @Test fun combinesSystemAndOwnerMessagesNewestFirst() {
        val system = listOf(n("s1", 1_000), n("s2", 3_000))
        val ownerMessages = listOf(n("w1", 2_000, WAITLIST_NOTIFICATION_TYPE))
        assertEquals(listOf("s2", "w1", "s1"), mergeNotificationLogs(system, ownerMessages).map { it.id })
    }

    @Test fun keepsOnlyTheNewestWhenOverTheLimit() {
        val many = (1..5).map { n("n$it", it * 1_000L) }
        assertEquals(listOf("n5", "n4"), mergeNotificationLogs(many, limit = 2).map { it.id })
    }

    @Test fun emptySourcesGiveAnEmptyLog() {
        assertTrue(mergeNotificationLogs(emptyList(), emptyList()).isEmpty())
    }

    @Test fun titlesCoverEveryTypeTheLogCanShow() {
        assertEquals("Waitlist update", AppNotification(type = WAITLIST_NOTIFICATION_TYPE).displayTitle())
        assertEquals("New message", AppNotification(type = MESSAGE_NOTIFICATION_TYPE).displayTitle())
        assertEquals("Reservation confirmed", AppNotification(type = RESERVATION_CONFIRMED_NOTIFICATION_TYPE).displayTitle())
        assertEquals("Reservation cancelled", AppNotification(type = RESERVATION_CANCELLED_NOTIFICATION_TYPE).displayTitle())
    }
}