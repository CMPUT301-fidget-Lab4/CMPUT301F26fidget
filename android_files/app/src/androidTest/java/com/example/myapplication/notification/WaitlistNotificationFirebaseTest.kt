package com.example.myapplication.notification

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplication.data.firebase.NotificationRepository
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.notification.LotteryNotificationInbox
import com.example.myapplication.features.notification.WAITLIST_NOTIFICATIONS
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.LotteryViews.LotteryWaitlistScreen
import com.example.myapplication.frontEnd.screens.NotificationViews.NotificationsScreen
import com.example.myapplication.frontEnd.theme.MyApplicationTheme
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import com.google.firebase.firestore.Source
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Exercises the Android composer, repository, Firestore rules and reopened inbox together. */
@RunWith(AndroidJUnit4::class)
class WaitlistNotificationFirebaseTest {
    @get:Rule
    val compose = createComposeRule()

    /** A cancelled draft leaves no recipient record, while a committed send persists unread metadata and sender history across sessions. */
    @Test
    fun cancellingWritesNothingAndSendingReachesAReopenedRecipientInbox() {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("localWaitlistFirebase") == "true")
        val host = arguments.getString("localWaitlistHost") ?: "10.0.2.2"
        require(host == "10.0.2.2" || host == "127.0.0.1")
        val owner = LocalClient(host)
        val entrant = LocalClient(host)
        val reopened = LocalClient(host)
        val email = "${UUID.randomUUID()}@example.test"
        val ownerEmail = "owner-${UUID.randomUUID()}@example.test"
        val password = "local-test-password"
        val campsiteId = "Pine River ${UUID.randomUUID()}"
        val lotteryId = UUID.randomUUID().toString()
        val message = "The south gate opens at noon."
        val recipientInbox = mutableStateOf<LotteryNotificationInbox?>(null)

        try {
            val (ownerProfile, recipientProfile) = awaitLocal {
                val ownerId = checkNotNull(owner.auth.createUserWithEmailAndPassword(ownerEmail, password).await().user).uid
                val entrantId = checkNotNull(entrant.auth.createUserWithEmailAndPassword(email, password).await().user).uid
                val ownerProfile = User("campsite owner", name = "Owner", deviceID = ownerId)
                val recipientProfile = User("entrant", name = "Sam", deviceID = entrantId)
                owner.db.collection("users").document(ownerId).set(ownerProfile).await()
                entrant.db.collection("users").document(entrantId).set(recipientProfile).await()
                val parent = owner.db.collection("campsites").document(campsiteId)
                parent.set(mapOf("ownerID" to ownerId, "name" to campsiteId)).await()
                val fields = mapOf(
                    "id" to lotteryId, "ownerId" to ownerId, "campsiteOwnerId" to ownerId,
                    "createdById" to ownerId, "campsiteIds" to listOf(campsiteId),
                    "waitlist" to emptyList<String>(), "winners" to emptyList<String>(), "drawn" to false
                )
                parent.collection("lottery").document("current").set(fields).await()
                entrant.db.document("${parent.path}/lottery/current")
                    .update("waitlist", listOf(entrantId)).await()
                ownerProfile to recipientProfile
            }
            val campsites = mapOf(campsiteId to Campsite(name = campsiteId, ownerID = ownerProfile.deviceID))
            val lottery = Lottery(
                id = lotteryId, ownerId = ownerProfile.deviceID, campsites = campsites,
                waitlist = mapOf(recipientProfile.deviceID to recipientProfile)
            )
            compose.setContent {
                MyApplicationTheme(dynamicColor = false) {
                    val inbox = recipientInbox.value
                    if (inbox == null) {
                        LotteryWaitlistScreen(ownerProfile, lottery, campsites, onBack = {},
                            onSendNotification = { site, recipient, input, id ->
                                owner.notifications.sendWaitlistNotification(
                                    ownerProfile.deviceID, recipient, site, lotteryId, input, id
                                )
                            }
                        )
                    } else {
                        NotificationsScreen(inbox, onBack = {})
                    }
                }
            }
            compose.onNodeWithTag("waitlistEntrant_${recipientProfile.deviceID}").performClick()
            compose.onNodeWithTag("waitlistSendNotification").performClick()
            compose.onNodeWithTag("waitlistNotificationMessage").performTextInput("This draft is cancelled")
            compose.onNodeWithTag("waitlistNotificationCancel").performClick()
            assertEquals(0, awaitLocal { entrant.inbox(recipientProfile.deviceID).size() })

            compose.onNodeWithTag("waitlistSendNotification").performClick()
            compose.onNodeWithTag("waitlistNotificationMessage").performTextInput(message)
            compose.onNodeWithTag("waitlistNotificationSend").performClick()
            compose.waitUntil(timeoutMillis = 30_000) {
                compose.onAllNodes(androidx.compose.ui.test.hasTestTag("waitlistNotificationSuccess"))
                    .fetchSemanticsNodes().isNotEmpty()
            }

            val inbox = awaitLocal {
                val stored = entrant.inbox(recipientProfile.deviceID).documents.single()
                assertEquals(message, stored.getString("message"))
                assertEquals(ownerProfile.deviceID, stored.getString("senderId"))
                assertEquals(recipientProfile.name, stored.getString("recipientName"))
                assertEquals(campsiteId, stored.getString("campsiteId"))
                assertFalse(stored.getBoolean("read") ?: true)
                assertNotNull(stored.getTimestamp("sentAt"))

                assertEquals(ownerProfile.deviceID,
                    reopened.auth.signInWithEmailAndPassword(ownerEmail, password).await().user?.uid)
                val sent = reopened.notifications.observeSentNotifications(ownerProfile.deviceID)
                    .first { !it.loading && !it.fromCache }.notifications.single()
                assertEquals(stored.id, sent.id)
                assertEquals(recipientProfile.name, sent.recipientName)
                assertEquals(message, sent.message)

                val newSession = reopened.auth.signInWithEmailAndPassword(email, password).await()
                assertEquals(recipientProfile.deviceID, newSession.user?.uid)
                val observation = launch { reopened.notifications.observeInbox(recipientProfile.deviceID, null) }
                try {
                    reopened.notifications.inbox.first { it.notifications.any { notice -> notice.id == stored.id } }
                } finally {
                    observation.cancelAndJoin()
                }
            }
            compose.runOnIdle { recipientInbox.value = inbox }
            compose.onNodeWithText("Waitlist update").assertIsDisplayed()
            compose.onNodeWithText(message).assertIsDisplayed()
        } finally {
            awaitLocal {
                reopened.close()
                entrant.close()
                owner.close()
            }
        }
    }

    /** Owns a named Firebase app with memory-only Firestore state, allowing a separate fresh recipient client. */
    private class LocalClient(host: String) {
        private val app = FirebaseApp.initializeApp(
            InstrumentationRegistry.getInstrumentation().targetContext,
            FirebaseOptions.Builder().setProjectId("demo-waitlist-notifications")
                .setApplicationId("1:1234567890:android:1234567890").setApiKey("local-test-api-key").build(),
            "waitlist-${UUID.randomUUID()}"
        )
        val auth = FirebaseAuth.getInstance(app).apply { useEmulator(host, 9109) }
        val db = FirebaseFirestore.getInstance(app).apply {
            firestoreSettings = FirebaseFirestoreSettings.Builder()
                .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build()).build()
            useEmulator(host, 8190)
        }
        val notifications = NotificationRepository(db)

        /** Reads committed waitlist notices addressed to one recipient directly from the emulator. */
        suspend fun inbox(recipientId: String) =
            db.collection(WAITLIST_NOTIFICATIONS).whereEqualTo("userId", recipientId).get(Source.SERVER).await()

        suspend fun close() {
            db.terminate().await()
            app.delete()
        }
    }

    private fun <T> awaitLocal(block: suspend kotlinx.coroutines.CoroutineScope.() -> T): T =
        runBlocking { withTimeout(30_000, block) }
}
