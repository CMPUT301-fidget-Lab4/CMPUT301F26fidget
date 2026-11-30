package com.example.myapplication.profile

import android.graphics.Bitmap
import android.graphics.Color
import android.util.Base64
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.profileViews.AdminImageView
import com.example.myapplication.frontEnd.screens.profileViews.AdminProfilesView
import com.google.android.gms.tasks.Tasks
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumentation tests for the admin profile image browser.
 *
 * Uses a small navigation graph starting at the admin profiles list and a Compose state list
 * so clearing an image recomposes the screen the way the Firestore listener would.
 */
@RunWith(AndroidJUnit4::class)
class AdminImageViewTests {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val image = encodedPhoto()
    private val entrant = User("entrant", "Entrant One", "e@example.test", "1", "entrant-id", profileImage = image)
    private val owner = User("campsite owner", "Owner Two", "o@example.test", "2", "owner-id", profileImage = image)
    private val noImage = User("entrant", "No Image", "n@example.test", "3", "no-image-id")

    private val users = mutableStateListOf<User>()
    private val clearedIds = mutableListOf<String>()

    @Before
    fun setUp() {
        users.clear()
        users.addAll(listOf(entrant, owner, noImage))
        clearedIds.clear()

        composeTestRule.setContent {
            val navController = rememberNavController()
            NavHost(navController = navController, startDestination = "AdminProfilesView") {
                composable("AdminProfilesView") {
                    AdminProfilesView(navController, users) { Tasks.forResult(null) }
                }
                composable("AdminImageView") {
                    AdminImageView(navController, users) { user ->
                        clearedIds += user.deviceID
                        users[users.indexOf(user)] = user.copy(profileImage = "")
                        Tasks.forResult(null)
                    }
                }
            }
        }

        composeTestRule.onNodeWithTag("adminImageViewNav").performClick()
        composeTestRule.onNodeWithTag("adminImagesList").assertExists()
    }

    @Test
    fun listsOnlyProfilesWithImages() {
        awaitTag("entrant-id image")
        awaitTag("owner-id image")
        composeTestRule.onNodeWithText("No Image").assertDoesNotExist()
    }

    @Test
    fun confirmingDeleteClearsOnlyThatImage() {
        composeTestRule.onNodeWithTag("entrant-id deleteImage").performClick()
        composeTestRule.onNodeWithTag("confirmImageDelete").performClick()

        composeTestRule.runOnIdle {
            assertEquals(listOf("entrant-id"), clearedIds)
            // The profile itself is kept; only its image is removed.
            assertTrue(users.any { it.deviceID == "entrant-id" && it.profileImage.isEmpty() })
        }
        composeTestRule.onNodeWithText("Entrant One").assertDoesNotExist()
        awaitTag("owner-id image")
    }

    @Test
    fun cancellingDeleteKeepsImage() {
        composeTestRule.onNodeWithTag("entrant-id deleteImage").performClick()
        composeTestRule.onNodeWithTag("cancelImageDelete").performClick()

        composeTestRule.runOnIdle { assertTrue(clearedIds.isEmpty()) }
        awaitTag("entrant-id image")
    }

    @Test
    fun showsEmptyMessageWhenNoImagesRemain() {
        composeTestRule.onNodeWithTag("entrant-id deleteImage").performClick()
        composeTestRule.onNodeWithTag("confirmImageDelete").performClick()
        composeTestRule.onNodeWithTag("owner-id deleteImage").performClick()
        composeTestRule.onNodeWithTag("confirmImageDelete").performClick()

        composeTestRule.onNodeWithTag("adminImagesEmpty").assertExists()
    }

    @Test
    fun backReturnsToProfiles() {
        composeTestRule.onNodeWithTag("imagesViewBack").performClick()
        composeTestRule.onNodeWithTag("adminProfilesList").assertExists()
    }

    /** Images decode off the main thread, so wait for the node instead of asserting immediately. */
    private fun awaitTag(tag: String) {
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** A small JPEG encoded the same way PhotoCodec stores profile images. */
    private fun encodedPhoto(): String {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
