package com.example.myapplication.notification

import com.example.myapplication.data.firebase.NotificationRepository
import com.example.myapplication.features.notification.PENDING_NOTIFICATION_DRAWS
import com.example.myapplication.features.notification.SentNotificationHistory
import com.example.myapplication.features.notification.SYSTEM_NOTIFICATIONS
import com.example.myapplication.features.notification.WAITLIST_NOTIFICATIONS
import com.example.myapplication.features.notification.WAITLIST_NOTIFICATION_TYPE
import com.google.firebase.Timestamp
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SnapshotMetadata
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.eq
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.util.Date

/** Exercises sender history snapshots for legacy and current records, including cache metadata and listener failure. */
class SentNotificationHistoryTest {
    /** A committed snapshot orders messages by recency, cached data retains its provenance, and a terminal error clears history. */
    @Test
    fun observesCommittedSentMessagesAndClearsHistoryOnListenerFailure() = runBlocking {
        val db = mock(FirebaseFirestore::class.java)
        for (collection in listOf(SYSTEM_NOTIFICATIONS, PENDING_NOTIFICATION_DRAWS, "users")) {
            `when`(db.collection(collection)).thenReturn(mock(CollectionReference::class.java))
        }
        val waitlist = mock(CollectionReference::class.java)
        val query = mock(Query::class.java)
        val registration = mock(ListenerRegistration::class.java)
        val listener = CompletableDeferred<EventListener<QuerySnapshot>>()
        `when`(db.collection(WAITLIST_NOTIFICATIONS)).thenReturn(waitlist)
        `when`(waitlist.whereEqualTo("senderId", "owner")).thenReturn(query)
        `when`(query.addSnapshotListener(eq(MetadataChanges.INCLUDE), any<EventListener<QuerySnapshot>>()))
            .thenAnswer {
                listener.complete(it.getArgument(1))
                registration
            }
        val history = Channel<SentNotificationHistory>(Channel.UNLIMITED)
        val repository = NotificationRepository(db)
        val collection = launch {
            repository.observeSentNotifications("owner").collect { history.send(it) }
        }
        try {
            withTimeout(5_000) {
                assertEquals(SentNotificationHistory(), history.receive())
                val reader = listener.await()
                val recent = document("recent", 20L, "Alex Chen")
                val legacy = document("legacy", 10L, null)
                val pending = document("pending", 30L, "Alex Chen", pending = true)
                reader.onEvent(snapshot(listOf(legacy), fromCache = true), null)
                reader.onEvent(snapshot(listOf(legacy, pending, recent)), null)
                val loaded = history.receive()
                assertFalse(loaded.loading)
                assertFalse(loaded.loadFailed)
                assertFalse(loaded.fromCache)
                assertEquals(listOf("recent", "legacy"), loaded.notifications.map { it.id })
                assertEquals(listOf("Alex Chen", null), loaded.notifications.map { it.recipientName })

                reader.onEvent(snapshot(listOf(recent, legacy), fromCache = true), null)
                val cached = history.receive()
                assertTrue(cached.fromCache)
                assertEquals(loaded.notifications, cached.notifications)

                reader.onEvent(null, mock(FirebaseFirestoreException::class.java))
                assertEquals(SentNotificationHistory(loading = false, loadFailed = true), history.receive())
            }
        } finally {
            collection.cancelAndJoin()
        }
        verify(registration).remove()
    }

    private fun document(id: String, sentAt: Long, name: String?, pending: Boolean = false): DocumentSnapshot {
        val metadata = mock(SnapshotMetadata::class.java)
        val document = mock(DocumentSnapshot::class.java)
        `when`(metadata.hasPendingWrites()).thenReturn(pending)
        `when`(document.metadata).thenReturn(metadata)
        `when`(document.id).thenReturn(id)
        `when`(document.getString("type")).thenReturn(WAITLIST_NOTIFICATION_TYPE)
        `when`(document.getString("senderId")).thenReturn("owner")
        `when`(document.getString("userId")).thenReturn("entrant")
        `when`(document.get("recipientName")).thenReturn(name)
        `when`(document.getString("campsiteId")).thenReturn("River Camp")
        `when`(document.getString("message")).thenReturn("The south gate opens at noon.")
        `when`(document.getTimestamp("sentAt")).thenReturn(Timestamp(Date(sentAt)))
        return document
    }

    private fun snapshot(documents: List<DocumentSnapshot>, fromCache: Boolean = false): QuerySnapshot {
        val metadata = mock(SnapshotMetadata::class.java)
        val snapshot = mock(QuerySnapshot::class.java)
        `when`(metadata.isFromCache).thenReturn(fromCache)
        `when`(snapshot.metadata).thenReturn(metadata)
        `when`(snapshot.documents).thenReturn(documents)
        return snapshot
    }
}
