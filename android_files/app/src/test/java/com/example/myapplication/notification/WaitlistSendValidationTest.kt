package com.example.myapplication.data.firebase

import com.example.myapplication.features.notification.MAX_WAITLIST_NOTIFICATION_LENGTH
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Test

/** Exercises input validation for waitlist notification drafts before repository writes. */
class WaitlistSendValidationTest {

    private val repository = NotificationRepository(mockk(relaxed = true))
    private val validId = "123e4567-e89b-12d3-a456-426614174000"

    private fun send(
        sender: String = "owner1",
        recipient: String = "entrant1",
        campsite: String = "Lakeside",
        lottery: String = "L1",
        message: String = "The draw happens in 3 days.",
        submissionId: String = validId
    ) = runBlocking {
        repository.sendWaitlistNotification(sender, recipient, campsite, lottery, message, submissionId)
    }

    private fun assertRejected(block: () -> Unit) {
        assertThrows(IllegalArgumentException::class.java) { block() }
    }

    @Test fun blankMessageIsRejected() = assertRejected { send(message = "   ") }

    @Test fun overlongMessageIsRejected() =
        assertRejected { send(message = "x".repeat(MAX_WAITLIST_NOTIFICATION_LENGTH + 1)) }

    @Test fun sendingToYourselfIsRejected() = assertRejected { send(sender = "owner1", recipient = "owner1") }

    @Test fun blankRecipientIsRejected() = assertRejected { send(recipient = "") }

    /** Campsite and lottery IDs must each identify a single Firestore document. */
    @Test fun idsContainingASlashAreRejected() {
        assertRejected { send(campsite = "Lake/side") }
        assertRejected { send(lottery = "L/1") }
    }

    @Test fun malformedSubmissionIdIsRejected() = assertRejected { send(submissionId = "not-a-uuid") }
}