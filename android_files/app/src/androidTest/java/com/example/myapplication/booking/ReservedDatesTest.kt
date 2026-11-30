package com.example.myapplication.booking

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.data.firebase.ReservationRepository
import com.example.myapplication.features.booking.Reservation
import com.example.myapplication.features.booking.ReservationStatus
import com.example.myapplication.features.profile.AuthState
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.ReservationMenuScreen
import com.example.myapplication.frontEnd.screens.ReservationBookingViews.ReservedDatesScreen
import com.example.myapplication.frontEnd.screens.mainViews.HomeScreen
import com.example.myapplication.frontEnd.screens.mainViews.MainScreen
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.format.DateTimeFormatter

/**
 * UI tests for the owner's reserved dates screen: access checks, loading,
 * empty and error states, filtering, sorting, and navigation.
 *
 * The repository is mocked with MockK, so no Firebase connection is needed.
 */

private val dateFormat = DateTimeFormatter.ofPattern("MMM d, yyyy")
@RunWith(AndroidJUnit4::class)
class ReservedDatesScreenTests {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val owner = User(
        userType = "campsite owner",
        name = "Owner User",
        email = "owner@ualberta.ca",
        phoneNumber = "1234567890",
        deviceID = "owner-device-id"
    )

    private val entrantA = User(
        userType = "entrant",
        name = "Alice Entrant",
        email = "alice@ualberta.ca",
        phoneNumber = "1111111111",
        deviceID = "entrant-a"
    )

    private val entrantB = User(
        userType = "entrant",
        name = "Bob Entrant",
        email = "bob@ualberta.ca",
        phoneNumber = "2222222222",
        deviceID = "entrant-b"
    )

    // Strings sort correctly in ISO format. Use the format your app stores.
    private val earlyStart = "2030-06-01T00:00"
    private val earlyEnd   = "2030-06-03T00:00"
    private val lateStart  = "2030-08-10T00:00"
    private val lateEnd    = "2030-08-12T00:00"

    private lateinit var repository: ReservationRepository
    private lateinit var registration: ListenerRegistration
    private val reservationCalls = mutableListOf<(List<Reservation>) -> Unit>()
    private val errorCalls = mutableListOf<(Exception) -> Unit>()
    /** Adjust the named arguments to match your Reservation constructor. */
    private fun reservation(
        id: String, entrantId: String, status: ReservationStatus, start: String, end: String
    ): Reservation {
        val r = Reservation(
            id = id, lotteryId = "lottery-1", entrantId = entrantId,
            campsiteId = "Campsite $id", status = status,
            bookingStart = start, bookingEnd = end
        )
        require(r.bookingStartDate != null && r.bookingEndDate != null) {
            "Test dates didn't parse: $start / $end"
        }
        return r
    }

    private val earlyStay = reservation("early", entrantA.deviceID, ReservationStatus.RESERVED, earlyStart, earlyEnd)
    private val lateStay = reservation("late", entrantB.deviceID, ReservationStatus.RESERVED, lateStart, lateEnd)
    @Before
    fun setUp() {
        repository = mockk()
        registration = mockk(relaxed = true)
        every { repository.listenForOwner(any(), any(), any(), any()) } answers {
            errorCalls += arg<(Exception) -> Unit>(1)
            reservationCalls += arg<(List<Reservation>) -> Unit>(3)
            registration
        }

    }

    /** Opens the screen from a small home destination so Back can be tested. */
    private fun launchScreen(user: User?, users: List<User> = listOf(entrantA, entrantB)) {
        composeTestRule.setContent {
            val navController = rememberNavController()

            NavHost(navController = navController, startDestination = "Home") {
                composable("Home") {
                    Text("Home Screen")
                    Button(
                        onClick = { navController.navigate("ReservedDatesScreen") },
                        modifier = Modifier.testTag("openReservedDates")
                    ) { Text("Open") }
                }
                composable("ReservedDatesScreen") {
                    ReservedDatesScreen(
                        navController = navController,
                        user = user,
                        reservationRepository = repository,
                        users = users
                    )
                }
            }
        }
        composeTestRule.onNodeWithTag("openReservedDates").performClick()
        composeTestRule.waitForIdle()
    }



    /** Pushes a list into the screen as if Firestore delivered it. */


    private fun deliver(list: List<Reservation>) {
        composeTestRule.runOnIdle { reservationCalls.last().invoke(list) }
        composeTestRule.waitForIdle()
    }

    /** A logged-out user sees the login message. */
    @Test
    fun reservedDates_noUser_showsLoginMessage() {
        launchScreen(user = null)

        composeTestRule
            .onNodeWithText("You need to be logged in to see reservations.")
            .assertExists()
    }

    /** A non-owner is blocked and never starts listening. */
    @Test
    fun reservedDates_nonOwner_showsOwnerOnlyMessage() {
        launchScreen(user = entrantA)

        composeTestRule
            .onNodeWithText("You need to be a owner to see the reserved dates.")
            .assertExists()
        verify(exactly = 0) { repository.listenForOwner(any(), any(), any(), any()) }
    }

    /** The owner's device ID is what the screen listens with. */
    @Test
    fun reservedDates_owner_listensWithOwnerId() {
        launchScreen(owner)

        verify(atLeast = 1) { repository.listenForOwner("owner-device-id", any(), any(), any()) }
    }

    /** The spinner shows until the first data arrives. */
    @Test
    fun reservedDates_beforeData_showsLoading() {
        launchScreen(owner)

        composeTestRule.onNodeWithTag("datesLoading").assertExists()
        composeTestRule.onNodeWithText("Checking for reservations...").assertExists()
    }

    /** An owner with no reservations sees the empty message. */
    @Test
    fun reservedDates_noReservations_showsEmptyState() {
        launchScreen(owner)
        deliver(emptyList())

        composeTestRule.onNodeWithTag("datesEmpty").assertExists()
        composeTestRule.onNodeWithTag("datesLoading").assertDoesNotExist()
    }

    /** A reserved stay shows its dates, entrant name, and status. */
    @Test
    fun reservedDates_reservation_displaysDetails() {
        launchScreen(owner)
        deliver(listOf(earlyStay))

        composeTestRule.onNodeWithTag("reservedDatesList").assertExists()
        composeTestRule.onNodeWithText("Check-in: ${earlyStay.bookingStartDate!!.format(dateFormat)}").assertExists()
        composeTestRule.onNodeWithText("Check-out: ${earlyStay.bookingEndDate!!.format(dateFormat)}").assertExists()
        composeTestRule.onNodeWithText("Entrant: Alice Entrant").assertExists()
        composeTestRule.onNodeWithText("Status: Reserved").assertExists()
    }

    /** Only RESERVED stays appear; invited and cancelled ones are hidden. */
    @Test
    fun reservedDates_filtersOutNonReserved() {
        val invited = reservation("invited", entrantB.deviceID, ReservationStatus.INVITED, "2030-07-01T00:00", "2030-07-02T00:00")
        val cancelled = reservation("cancelled", entrantB.deviceID, ReservationStatus.CANCELLED, "2030-09-01T00:00", "2030-09-02T00:00")

        launchScreen(owner)
        deliver(listOf(earlyStay, invited, cancelled))

        composeTestRule.onAllNodesWithText("Status: Reserved").assertCountEquals(1)
        composeTestRule.onNodeWithText("Entrant: Alice Entrant").assertExists()
        composeTestRule.onNodeWithText("Entrant: Bob Entrant").assertDoesNotExist()
    }

    /** The soonest stay is listed first, regardless of delivery order. */
    @Test
    fun reservedDates_sortedByStartDate() {
        launchScreen(owner)
        deliver(listOf(lateStay, earlyStay))   // deliberately out of order

        val aliceTop = composeTestRule.onNodeWithText("Entrant: Alice Entrant")
            .fetchSemanticsNode().boundsInRoot.top
        val bobTop = composeTestRule.onNodeWithText("Entrant: Bob Entrant")
            .fetchSemanticsNode().boundsInRoot.top

        Assert.assertTrue("Earlier stay should appear above later stay", aliceTop < bobTop)
    }

    /** An entrant with no loaded profile shows a fallback name. */
    @Test
    fun reservedDates_unknownEntrant_showsNameUnavailable() {
        launchScreen(owner, users = emptyList())
        deliver(listOf(earlyStay))

        composeTestRule.onNodeWithText("Entrant: Name unavailable").assertExists()
    }

    /** A permission error shows its message and a retry button. */
    @Test
    fun reservedDates_permissionError_showsMessage() {
        launchScreen(owner)
        composeTestRule.runOnIdle {
            errorCalls.last().invoke(
                FirebaseFirestoreException("denied", FirebaseFirestoreException.Code.PERMISSION_DENIED)
            )
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("datesLoadError").assertExists()
        composeTestRule.onNodeWithText("Your account cannot read these reservations.").assertExists()
        composeTestRule.onNodeWithTag("datesRetryButton").assertExists()
        composeTestRule.onNodeWithTag("datesLoading").assertDoesNotExist()
    }

    /** An unavailable error tells the owner to check their connection. */
    @Test
    fun reservedDates_unavailableError_showsConnectionMessage() {
        launchScreen(owner)
        composeTestRule.runOnIdle {
            errorCalls.last().invoke(
                FirebaseFirestoreException("offline", FirebaseFirestoreException.Code.UNAVAILABLE)
            )
        }
        composeTestRule.waitForIdle()

        composeTestRule
            .onNodeWithText("Unable to connect. Check your internet connection and try again.")
            .assertExists()
    }

    /** Any other error shows the generic message. */
    @Test
    fun reservedDates_otherError_showsGenericMessage() {
        launchScreen(owner)
        composeTestRule.runOnIdle { errorCalls.last().invoke(RuntimeException("boom")) }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Unable to load reservations. Please try again.").assertExists()
    }

    /** Retry listens again. Needs retryCount added to the DisposableEffect keys. */
    @Test
    fun reservedDates_retry_listensAgain() {
        launchScreen(owner)
        composeTestRule.runOnIdle { errorCalls.last().invoke(RuntimeException("boom")) }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("datesRetryButton").performClick()
        composeTestRule.waitForIdle()

        verify(exactly = 2) { repository.listenForOwner(any(), any(), any(), any()) }
    }

    /** Back returns to the previous screen. */
    @Test
    fun reservedDates_backButton_Navigation() {
        launchScreen(owner)
        deliver(emptyList())

        composeTestRule.onNodeWithTag("datesMenuBack").performClick()

        composeTestRule.onNodeWithText("Home Screen").assertExists()
    }

    /** Leaving the screen removes the Firestore listener. */
    @Test
    fun reservedDates_leavingScreen_removesListener() {
        launchScreen(owner)
        deliver(emptyList())

        composeTestRule.onNodeWithTag("datesMenuBack").performClick()
        composeTestRule.waitForIdle()

        verify(exactly = 1) { registration.remove() }
    }
}