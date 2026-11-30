package com.example.myapplication.messaging

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.data.firebase.MessageRepository
import com.example.myapplication.features.messaging.Message
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.MessageViews.ConversationListScreen
import com.google.firebase.firestore.ListenerRegistration
import io.mockk.every
import io.mockk.mockk
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/** Checks that a conversation row presents the other participant consistently for sent and received messages. */
@RunWith(AndroidJUnit4::class)
class ConversationListScreenTest {
    @get:Rule
    val compose = createComposeRule()

    /** The row preserves the other person’s label and photo while the latest message direction changes. */
    @Test
    fun showsTheOtherPersonsNamePhotoAndLatestMessageInEitherDirection() {
        val viewer = User(deviceID = "viewer", name = "Alex")
        val owner = User(deviceID = "owner", name = "Morgan", profileImage = profileImage())
        val otherOwner = User(deviceID = "other-owner", name = "Sam")
        val messages = listOf(
            Message(id = "reply", reservationId = "pine", campsiteId = "Pine River",
                senderId = viewer.deviceID, recipientId = owner.deviceID, text = "I'll bring a map.", sentAt = 3),
            Message(id = "incoming", reservationId = "lake", campsiteId = "Lakeview",
                senderId = otherOwner.deviceID, recipientId = viewer.deviceID, text = "Check-in at noon.", sentAt = 2),
            Message(id = "older", reservationId = "pine", campsiteId = "Pine River",
                senderId = owner.deviceID, recipientId = viewer.deviceID, text = "Do you have directions?", sentAt = 1)
        )
        val repository = mockk<MessageRepository>()
        every { repository.listenToUserMessages(viewer.deviceID, any()) } answers {
            secondArg<(List<Message>) -> Unit>()(messages)
            mockk<ListenerRegistration>(relaxed = true)
        }
        val profiles = listOf(viewer, owner, otherOwner).associateBy(User::deviceID)
        compose.setContent {
            val nav = rememberNavController()
            NavHost(nav, startDestination = "Messages") {
                composable("Messages") { ConversationListScreen(nav, viewer, profiles::get, repository) }
                composable("Conversation/{reservationId}") { entry ->
                    Text("Opened ${entry.arguments?.getString("reservationId")}")
                }
            }
        }

        compose.onAllNodesWithTag("conversationRow").assertCountEquals(2)
        compose.onNodeWithText("Morgan").assertIsDisplayed()
        compose.onNodeWithText("I'll bring a map.").assertIsDisplayed()
        compose.onNodeWithText("Sam").assertIsDisplayed()
        compose.onNodeWithText("Check-in at noon.").assertIsDisplayed()
        compose.onNodeWithText("Do you have directions?").assertDoesNotExist()
        compose.onNodeWithText("You: I'll bring a map.").assertDoesNotExist()
        compose.onNodeWithText("Pine River").assertDoesNotExist()
        compose.onNodeWithText("Lakeview").assertDoesNotExist()
        compose.onNodeWithTag("unreadCount").assertDoesNotExist()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithTag("conversationProfileImage", useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("conversationProfileImage", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag("conversationProfileImagePlaceholder", useUnmergedTree = true).assertIsDisplayed()

        compose.onNodeWithText("Morgan").performClick()
        compose.onNodeWithText("Opened pine").assertIsDisplayed()
    }

    private fun profileImage(): String {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLUE)
        return ByteArrayOutputStream().use { bytes ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes))
            bitmap.recycle()
            Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
        }
    }
}
