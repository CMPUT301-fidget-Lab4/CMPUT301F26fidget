package com.example.myapplication.notification

import com.example.myapplication.data.firebase.NotificationRepository
import com.example.myapplication.features.notification.MAX_WAITLIST_NOTIFICATION_LENGTH
import com.example.myapplication.features.notification.PENDING_NOTIFICATION_DRAWS
import com.example.myapplication.features.notification.SYSTEM_NOTIFICATIONS
import com.example.myapplication.features.notification.WAITLIST_NOTIFICATIONS
import com.example.myapplication.features.notification.WAITLIST_NOTIFICATION_TYPE
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Transaction
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyMap
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.io.IOException

/** Exercises waitlist sends around commit, replay, validation, and original-error delivery with fake Firestore writes. */
class WaitlistNotificationRepositoryTest {
    /** The send completes after its document write and uses server-populated timestamps. */
    @Test
    fun successWaitsForCommitAndWritesExactRecipientAndServerMetadata() = runBlocking {
        val commit = TaskCompletionSource<Unit>()
        val fixture = Fixture(commit.task)
        val sending = async(start = CoroutineStart.UNDISPATCHED) { fixture.send() }

        assertFalse(sending.isCompleted)
        val write = fixture.creates.single()
        assertEquals(
            expectedDraft + mapOf(
                "recipientName" to "Alex Chen",
                "read" to false,
                "sentAt" to FieldValue.serverTimestamp()
            ),
            write
        )
        verify(fixture.waitlistNotifications).document(submissionId)
        assertTrue(fixture.replays.isEmpty())

        commit.setResult(Unit)
        withTimeout(5_000) { sending.await() }
    }

    @Test
    fun rejectsEmptyWhitespaceAndOversizedMessagesBeforeFirestore() = runBlocking<Unit> {
        val fixture = Fixture()
        for (message in listOf("", " \t\r\n\u00A0\u2003", "a".repeat(MAX_WAITLIST_NOTIFICATION_LENGTH + 1))) {
            assertTrue(runCatching { fixture.send(message = message) }.exceptionOrNull() is IllegalArgumentException)
        }
        verify(fixture.db, never()).collection(WAITLIST_NOTIFICATIONS)
    }

    @Test
    fun rejectsSenderAsRecipientAndMalformedIdentifiersBeforeFirestore() = runBlocking<Unit> {
        val fixture = Fixture()
        assertTrue(runCatching { fixture.send(recipient = "owner") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { fixture.send(campsite = "other/camp") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { fixture.send(id = "not-a-uuid") }.exceptionOrNull() is IllegalArgumentException)
        verify(fixture.db, never()).collection(WAITLIST_NOTIFICATIONS)
    }

    /** An unsuccessful confirmation retains the original write exception. */
    @Test
    fun unavailableFirebaseWriteReturnsOriginalFailureWhenConfirmationAlsoFails() = runBlocking {
        val unavailable = IOException("Firestore unavailable")
        val fixture = Fixture(Tasks.forException(unavailable), Tasks.forException(IOException("Still unavailable")))

        assertSame(unavailable, runCatching { fixture.send() }.exceptionOrNull())
        assertEquals(1, fixture.creates.size)
        assertEquals(expectedDraft, fixture.replays.single())
    }

    /** Retries reuse the submission document even when the recipient display name supplied by the caller changes. */
    @Test
    fun retryUsesTheSameDocumentAndPreservesHistoryAfterRecipientRename() = runBlocking {
        val fixture = Fixture(
            Tasks.forResult(Unit),
            Tasks.forException(SecurityException("Creation denied for existing notification")),
            Tasks.forResult(Unit)
        )

        fixture.send()
        fixture.recipientName = "Alex Hernandez"
        fixture.send()

        assertEquals(2, fixture.creates.size)
        assertEquals("Alex Chen", fixture.creates[0]["recipientName"])
        assertEquals("Alex Hernandez", fixture.creates[1]["recipientName"])
        assertEquals(expectedDraft, fixture.replays.single())
    }

    /** A valid recipient ID can be addressed without a historical display label. */
    @Test
    fun missingRecipientNameDoesNotPreventSending() = runBlocking {
        val fixture = Fixture(Tasks.forResult(Unit), recipientName = null)

        fixture.send()

        assertFalse(fixture.creates.single().containsKey("recipientName"))
    }

    /** The original failure remains primary, with the replay error attached for diagnosis. */
    @Test
    fun rejectedAuthorizationOrMembershipIsReportedWhenNoReplayCanCommit() = runBlocking {
        val denied = SecurityException("Send was not authorized")
        val replayFailure = IllegalStateException("No existing notification")
        val fixture = Fixture(Tasks.forException(denied), Tasks.forException(replayFailure))

        val failure = runCatching { fixture.send() }.exceptionOrNull()

        assertSame(denied, failure)
        assertSame(replayFailure, failure?.suppressed?.single())
        assertEquals(expectedDraft, fixture.replays.single())
    }

    /** Captures create and replay writes while controlling each simulated transaction result and the recipient profile name. */
    private class Fixture(vararg results: Task<Unit>, var recipientName: String? = "Alex Chen") {
        val db: FirebaseFirestore = mock(FirebaseFirestore::class.java)
        val waitlistNotifications: CollectionReference = mock(CollectionReference::class.java)
        val creates = mutableListOf<Map<String, Any>>()
        val replays = mutableListOf<Map<String, Any>>()
        private val repository: NotificationRepository

        init {
            for (collection in listOf(SYSTEM_NOTIFICATIONS, PENDING_NOTIFICATION_DRAWS)) {
                `when`(db.collection(collection)).thenReturn(mock(CollectionReference::class.java))
            }
            val reference = mock(DocumentReference::class.java)
            `when`(db.collection(WAITLIST_NOTIFICATIONS)).thenReturn(waitlistNotifications)
            `when`(waitlistNotifications.document(submissionId)).thenReturn(reference)
            val transaction = mock(Transaction::class.java)
            val users = mock(CollectionReference::class.java)
            val recipient = mock(DocumentReference::class.java)
            val profile = mock(DocumentSnapshot::class.java)
            `when`(db.collection("users")).thenReturn(users)
            `when`(users.document("entrant")).thenReturn(recipient)
            `when`(transaction.get(recipient)).thenReturn(profile)
            `when`(profile.get("name")).thenAnswer { recipientName }
            `when`(transaction.set(eq(reference), anyMap<String, Any>())).thenAnswer { call ->
                creates.add(call.getArgument(1))
                transaction
            }
            `when`(transaction.update(eq(reference), anyMap<String, Any>())).thenAnswer { call ->
                replays.add(call.getArgument(1))
                transaction
            }
            val attempts = results.iterator()
            `when`(db.runTransaction(any<Transaction.Function<Unit>>())).thenAnswer { call ->
                call.getArgument<Transaction.Function<Unit>>(0).apply(transaction)
                attempts.next()
            }
            repository = NotificationRepository(db)
        }

        suspend fun send(
            message: String = " \nThe south gate opens at noon. ",
            recipient: String = "entrant",
            campsite: String = "River Camp",
            id: String = submissionId
        ) = repository.sendWaitlistNotification("owner", recipient, campsite, "lottery", message, id)
    }

    /** Known draft data shared by send and replay assertions. */
    private companion object {
        const val submissionId = "5ae6ff40-5d01-4c35-a913-04a4757ad5d9"
        val expectedDraft = mapOf(
            "id" to submissionId,
            "userId" to "entrant",
            "senderId" to "owner",
            "campsiteId" to "River Camp",
            "lotteryId" to "lottery",
            "type" to WAITLIST_NOTIFICATION_TYPE,
            "message" to "The south gate opens at noon."
        )

    }
}
