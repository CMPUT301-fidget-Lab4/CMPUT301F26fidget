package com.example.myapplication.notification

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplication.data.firebase.MessageRepository
import com.example.myapplication.data.firebase.NotificationRepository
import com.example.myapplication.features.booking.Reservation
import com.example.myapplication.features.booking.ReservationStatus
import com.example.myapplication.features.notification.AppNotification
import com.example.myapplication.features.notification.MESSAGE_NOTIFICATIONS
import com.example.myapplication.features.notification.MESSAGE_NOTIFICATION_TYPE
import com.example.myapplication.features.profile.User
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Exercises reservation-message persistence and recipient alerts through the opted-in local Firebase emulators. */
@RunWith(AndroidJUnit4::class)
class MessageNotificationFirebaseTest {
    /** Each participant can send a message, and the other receives a generic inbox alert linked to the reservation. */
    @Test
    fun bothReservationParticipantsReceiveAnAlertWhenTheOtherSendsAMessage() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("localWaitlistFirebase") == "true")
        val host = arguments.getString("localWaitlistHost") ?: "10.0.2.2"
        require(host == "10.0.2.2" || host == "127.0.0.1")
        val owner = LocalClient(host)
        val entrant = LocalClient(host)

        try {
            withTimeout(30_000) {
                val ownerProfile = owner.createProfile("campsite owner")
                val entrantProfile = entrant.createProfile("entrant")
                val reservation = Reservation(
                    id = UUID.randomUUID().toString(), ownerId = ownerProfile.deviceID,
                    entrantId = entrantProfile.deviceID, status = ReservationStatus.INVITED
                )
                val document = owner.db.collection("reservations").document(reservation.id)
                document.set(reservation).await()

                assertMessageDelivery(owner, ownerProfile, entrant, entrantProfile, reservation.id, "The gate code is 3210.")
                assertMessageDelivery(entrant, entrantProfile, owner, ownerProfile, reservation.id, "Thanks for the information.")
            }
        } finally {
            withTimeout(10_000) {
                owner.close()
                entrant.close()
            }
        }
    }

    /** Sends a chat message, observes the recipient’s alert, and checks the two persisted records. */
    private suspend fun assertMessageDelivery(
        sender: LocalClient, senderProfile: User, recipient: LocalClient, recipientProfile: User,
        reservationId: String, text: String
    ) = coroutineScope {
        val sent = CompletableDeferred<Boolean>()
        sender.messages.sendMessage(reservationId, senderProfile, text) { sent.complete(it) }
        assertTrue(sent.await())

        val posts = mutableListOf<AppNotification>()
        val observation = launch {
            recipient.notifications.observeInbox(recipientProfile.deviceID, post = null) { _, notification ->
                posts.add(notification)
                true
            }
        }
        try {
            val inbox = recipient.notifications.inbox.first { state ->
                state.notifications.any { it.type == MESSAGE_NOTIFICATION_TYPE && it.read }
            }
            val alert = inbox.notifications.single()
            assertEquals(recipientProfile.deviceID, alert.userId)
            assertEquals(reservationId, alert.reservationId)
            assertEquals("New message", alert.displayTitle())
            assertEquals("You received a reservation message.", alert.message)
            assertEquals(listOf(alert.id), posts.map { it.id })

            val chatMessage = recipient.db.collection("messages").whereEqualTo("reservationId", reservationId)
                .get(Source.SERVER).await().documents.single { it.getString("senderId") == senderProfile.deviceID }
            assertEquals(text, chatMessage.getString("text"))
            assertFalse(chatMessage.getBoolean("read") ?: true)
            val storedAlert = recipient.db.collection(MESSAGE_NOTIFICATIONS).document(chatMessage.id)
                .get(Source.SERVER).await()
            assertEquals(recipientProfile.deviceID, storedAlert.getString("userId"))
            assertEquals(reservationId, storedAlert.getString("reservationId"))
        } finally {
            observation.cancelAndJoin()
        }
    }

    /** Owns a named Firebase app and a separate emulator session for one conversation participant. */
    private class LocalClient(host: String) {
        private val app = FirebaseApp.initializeApp(
            InstrumentationRegistry.getInstrumentation().targetContext,
            FirebaseOptions.Builder().setProjectId("demo-waitlist-notifications")
                .setApplicationId("1:1234567890:android:1234567890").setApiKey("local-message-test-api-key").build(),
            "message-notification-${UUID.randomUUID()}"
        )
        private val auth = FirebaseAuth.getInstance(app).apply { useEmulator(host, 9109) }
        val db = FirebaseFirestore.getInstance(app).apply {
            firestoreSettings = FirebaseFirestoreSettings.Builder()
                .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build()).build()
            useEmulator(host, 8190)
        }
        val messages = MessageRepository(db)
        val notifications = NotificationRepository(db)

        /** Signs in anonymously, then saves a profile whose ID matches that Firebase identity. */
        suspend fun createProfile(role: String): User {
            val id = checkNotNull(auth.signInAnonymously().await().user).uid
            return User(role, deviceID = id).also { db.collection("users").document(id).set(it).await() }
        }

        suspend fun close() {
            db.terminate().await()
            app.delete()
        }
    }
}
