package com.example.myapplication.profile

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.mainViews.MainScreen
import com.example.myapplication.frontEnd.screens.profileViews.AdminProfilesView
import org.junit.Assert
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumentation tests for the admin profiles screen.
 *
 * Uses a small navigation graph rather than starting the entire CampsiteApp.
 * Keeps a real Compose state list so deleting a profile recomposes the screen.
 * The main screen lists admin tools in an Admin dropdown ("adminMenu"), which is
 * opened before choosing View Profiles.
 */
@RunWith(AndroidJUnit4::class)
class AdminProfileScreenTests {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val testUser1 = User(
        "entrant", "Test User 1", "testuser1@ualberta.ca", "01234567890", "test1-device-id"
    )
    private val testUser2 = User(
        "campsite owner", "Test User2", "testuser2@ualberta.ca", "9876543210", "test2-device-id"
    )
    private val adminUser = User(
        "admin", "Admin User", "adminUser@ualberta.ca", "0129873456", "admin-device-id"
    )

    private val usersList = mutableStateListOf<User>()

    @Before
    fun setUp() {
        usersList.clear()
        usersList.addAll(listOf(testUser1, testUser2, adminUser))

        composeTestRule.setContent {
            val navController = rememberNavController()
            NavHost(
                navController = navController,
                startDestination = "MainScreen"
            ) {
                composable("MainScreen") {
                    MainScreen(navController, adminUser)
                }
                composable("AdminProfilesView") {
                    AdminProfilesView(
                        navController = navController,
                        users = usersList,
                        onDeleteUser = { selectedUser ->
                            usersList.remove(selectedUser); com.google.android.gms.tasks.Tasks.forResult<Void>(
                            null
                        )
                        }
                    )
                }
            }
        }
    }

    private fun openAdminProfiles() {
        composeTestRule.onNodeWithTag("adminMenu")
            .assertExists()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("adminProfileBrowse")
            .assertExists()
            .performClick()
        composeTestRule.onNodeWithTag("adminProfilesList")
            .assertExists()
    }

    /**
     * Test navigation from profiles view to main screen behaves as intended.
     */
    @Test
    fun adminProfileView_navigation() {
        openAdminProfiles()

        composeTestRule.onNodeWithTag("profilesViewBack")
            .performClick()

        composeTestRule.onNodeWithText("Welcome Admin User!")
            .assertExists()
    }

    /**
     * Verifies non-admin users are displayed as intend. Including, name, user type, email, and phone
     * number.
     */
    @Test
    fun adminProfileView_profileDisplay() {
        openAdminProfiles()

        for (user in listOf(testUser1, testUser2)) {
            // LazyColumn items may not be composed until scrolled into view.
            composeTestRule.onNodeWithTag("adminProfilesList")
                .performScrollToNode(hasText("Name: ${user.name}"))

            composeTestRule.onNodeWithText("Name: ${user.name}").assertExists()
            composeTestRule.onNodeWithText("Type: ${user.userType}").assertExists()
            composeTestRule.onNodeWithText("Email: ${user.email}").assertExists()
            composeTestRule.onNodeWithText("Phone: ${user.phoneNumber}").assertExists()
        }
    }

    /**
     * Verify deleting a user behaves as intended, the user object is no longer listed.
     */
    @Test
    fun adminProfileView_deleteUser_displayUpdate() {
        openAdminProfiles()

        composeTestRule.onNodeWithTag("adminProfilesList")
            .performScrollToNode(hasText("Name: ${testUser1.name}"))

        composeTestRule.onNodeWithTag("test1-device-id delete")
            .performClick()
        composeTestRule.onNodeWithTag("confirmUserDelete")
            .performClick()

        composeTestRule.runOnIdle {
            Assert.assertFalse(usersList.any { it.deviceID == testUser1.deviceID })
        }
        composeTestRule.onNodeWithText("Name: ${testUser1.name}")
            .assertDoesNotExist()
    }

    /**
     * Verify canceling delete works as intended. User is still displayed after delete is canceled.
     */
    @Test
    fun adminProfileView_cancelDeleteUser_displayUpdate() {
        openAdminProfiles()

        composeTestRule.onNodeWithTag("adminProfilesList")
            .performScrollToNode(hasText("Name: ${testUser1.name}"))

        composeTestRule.onNodeWithTag("test1-device-id delete")
            .performClick()
        composeTestRule.onNodeWithTag("cancelUserDelete")
            .performClick()

        composeTestRule.runOnIdle {
            Assert.assertTrue(usersList.any { it.deviceID == testUser1.deviceID })
        }
        composeTestRule.onNodeWithTag("test1-device-id delete")
            .assertExists()
    }

    /**
     * Verifies that the user type filtering works as intended. When entrant button is clicked,
     * campsite owners are displayed but not entrants.
     */
    @Test
    fun adminProfileView_filterEntrantUser() {
        openAdminProfiles()

        composeTestRule.onNodeWithTag("entrantsDisplayFilter").performClick()
        // LazyColumn items may not be composed until scrolled into view.
        composeTestRule.onNodeWithTag("adminProfilesList")
            .performScrollToNode(hasText("Name: ${testUser2.name}"))

        composeTestRule.onNodeWithText("Name: ${testUser2.name}").assertExists()
        composeTestRule.onNodeWithText("Type: ${testUser2.userType}").assertExists()
        composeTestRule.onNodeWithText("Email: ${testUser2.email}").assertExists()
        composeTestRule.onNodeWithText("Phone: ${testUser2.phoneNumber}").assertExists()

        composeTestRule.onNodeWithText("Name: ${testUser1.name}").assertDoesNotExist()
        composeTestRule.onNodeWithText("Type: ${testUser1.userType}").assertDoesNotExist()
        composeTestRule.onNodeWithText("Email: ${testUser1.email}").assertDoesNotExist()
        composeTestRule.onNodeWithText("Phone: ${testUser1.phoneNumber}").assertDoesNotExist()
    }
}
