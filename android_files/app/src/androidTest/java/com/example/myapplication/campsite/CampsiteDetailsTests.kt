package com.example.myapplication.campsite

import android.graphics.Bitmap
import android.util.Base64
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.data.firebase.FeedbackRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.campsite.CampsiteLocation
import com.example.myapplication.features.lottery.JoinWaitlistResult
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.lottery.Registration
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.viewcontroller.CampsiteController
import com.example.myapplication.frontEnd.viewcontroller.CampsiteDetailsStep
import com.google.firebase.firestore.ListenerRegistration
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime

/**
 * Test class to verify the campsite details screen.
 *
 * Tests that every detail of a campsite is shown, that optional details (tags and rules) are only
 * shown when filled in, that the rating and lottery status read correctly, that a photo is shown
 * when there is one, and that a missing campsite shows an error message.
 */
@RunWith(AndroidJUnit4::class)
class CampsiteDetailsTests {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun makeCampsite(
        photo: String = "",
        tags: List<String> = listOf("hiking", "lake"),
        rating: Double = 0.0,
        termsAndConditions: String = "",
        inLottery: Boolean = false
    ): Campsite {
        val campsite = Campsite(
            name = "Pine Ridge",
            location = CampsiteLocation("Banff Avenue, Banff, AB"),
            description = "Fire pit and bear box",
            occupancy = 6,
            photo = photo,
            tags = tags,
            ownerID = "owner-device-id",
            rating = rating,
            termsAndConditions = termsAndConditions
        )
        campsite.inLottery = inLottery

        return campsite
    }

    private fun controllerFor(
        sites: Map<String, Campsite>,
        feedbackRepository: FeedbackRepository? = null,
        lotteryRepository: LotteryRepository? = null
    ): CampsiteController {
        val repository = mockk<CampsiteRepository>()
        every { repository.findCampsite(any()) } answers { sites[firstArg<String>()] }
        return CampsiteController(
            repository,
            geocoder = mockk(),
            lotteryRepository = lotteryRepository,
            feedbackRepository = feedbackRepository
        )
    }

    private fun showScreen(campsite: Campsite?, user: User? = null) {
        val sites = listOfNotNull(campsite).associateBy { it.name }
        val controller = controllerFor(sites)
        composeTestRule.setContent {
            CampsiteDetailsStep("Pine Ridge", user, controller, onBack = {})
        }
    }

    @Test
    fun eligibleEntrantCanRateAndFeedbackListenersCloseOnExit() {
        val campsite = makeCampsite()
        val entrant = User(userType = "entrant", deviceID = "entrant")
        val repository = mockk<FeedbackRepository>()
        val reviewListener = mockk<ListenerRegistration>(relaxed = true)
        val ratingListener = mockk<ListenerRegistration>(relaxed = true)
        every { repository.listenToReviews(campsite.name, any()) } returns reviewListener
        every { repository.listenToRatings(campsite.name, any()) } returns ratingListener
        every { repository.canGiveFeedback(entrant, campsite.name, any()) } answers { thirdArg<(Boolean) -> Unit>()(true) }
        every { repository.submitRating(entrant, campsite.name, 4, any()) } answers { arg<(String?) -> Unit>(3)(null) }
        val showDetails = mutableStateOf(true)
        val controller = controllerFor(mapOf(campsite.name to campsite), repository)

        composeTestRule.setContent {
            if (showDetails.value) {
                CampsiteDetailsStep(
                    campsiteName = campsite.name,
                    user = entrant,
                    controller = controller,
                    onBack = { showDetails.value = false }
                )
            }
        }

        composeTestRule.onNodeWithTag("star_4").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("submitRatingButton").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("feedbackMessage").assertTextEquals("Thanks! Your rating was saved.")
        composeTestRule.onNodeWithTag("returnFromCampsiteDetails").performScrollTo().performClick()
        composeTestRule.runOnIdle {
            verify(exactly = 1) { repository.submitRating(entrant, campsite.name, 4, any()) }
            verify(exactly = 1) { reviewListener.remove() }
            verify(exactly = 1) { ratingListener.remove() }
        }
    }

    @Test
    fun matchingUndrawnLotteryShowsJoinEvenWhenCampsiteFlagIsFalse() {
        val campsite = makeCampsite(inLottery = false)
        campsite.lotteryCollection = listOf(waitlistLottery(campsite.name))

        showScreen(campsite, User(userType = "entrant", deviceID = "entrant"))

        composeTestRule.onNodeWithTag("joinWaitlistButton").assertExists()
    }

    @Test
    fun drawnLotteryBlocksJoiningEvenWhenCampsiteFlagIsTrue() {
        val campsite = makeCampsite(inLottery = true)
        campsite.lotteryCollection = listOf(waitlistLottery(campsite.name).copy(drawn = true))

        showScreen(campsite, User(userType = "entrant", deviceID = "entrant"))

        composeTestRule.onNodeWithTag("joinWaitlistButton").assertDoesNotExist()
        composeTestRule.onNodeWithTag("waitlistStatus")
            .assertTextEquals("The lottery has already been drawn.")
    }

    @Test
    fun lotteryForAnotherCampsiteDoesNotAllowJoining() {
        val campsite = makeCampsite(inLottery = true)
        campsite.lotteryCollection = listOf(waitlistLottery("Another campsite"))

        showScreen(campsite, User(userType = "entrant", deviceID = "entrant"))

        composeTestRule.onNodeWithTag("joinWaitlistButton").assertDoesNotExist()
    }

    @Test
    fun undrawnLotteryIsSelectedInsteadOfHistoricalDrawnLottery() {
        val campsite = makeCampsite(inLottery = false)
        campsite.lotteryCollection = listOf(
            waitlistLottery(campsite.name).copy(id = "old-lottery", drawn = true),
            waitlistLottery(campsite.name)
        )

        showScreen(campsite, User(userType = "entrant", deviceID = "entrant"))

        composeTestRule.onNodeWithTag("joinWaitlistButton").assertExists()
    }

    private fun waitlistLottery(campsiteName: String) = Lottery(
        id = "lottery-1",
        campsiteIds = listOf(campsiteName),
        period = Registration(
            LocalDateTime.of(2000, 1, 1, 0, 0),
            LocalDateTime.of(2100, 1, 1, 0, 0)
        )
    )

    private fun makePhoto(width: Int = 10, height: Int = 10): String {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val output = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)

        return Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
    }

    /**
     * Verifies that the name, address, description, occupancy and tags are shown.
     */
    @Test
    fun campsiteDetailsAreShown_Test() {
        showScreen(makeCampsite())

        composeTestRule.onNodeWithTag("campsiteDetailsName").assertTextEquals("Pine Ridge")
        composeTestRule.onNodeWithTag("campsiteDetailsAddress").assertTextEquals("Banff Avenue, Banff, AB")
        composeTestRule.onNodeWithTag("campsiteDetailsDescription").assertTextEquals("Fire pit and bear box")
        composeTestRule.onNodeWithTag("campsiteDetailsOccupancy").assertTextEquals("6")
        composeTestRule.onNodeWithTag("campsiteDetailsTags").assertTextEquals("hiking, lake")
    }

    /**
     * Verifies that a campsite with no rating says there are no ratings yet.
     */
    @Test
    fun noRating_Test() {
        showScreen(makeCampsite(rating = 0.0))

        composeTestRule.onNodeWithTag("campsiteDetailsRating").assertTextEquals("No ratings yet")
    }

    /**
     * Verifies that a rating is shown with one decimal place out of 5.
     */
    @Test
    fun rating_Test() {
        showScreen(makeCampsite(rating = 4.5))

        composeTestRule
            .onNodeWithTag("campsiteDetailsRating")
            .assertTextEquals("%.1f / 5".format(4.5))
    }

    /**
     * Verifies that an empty tag list and blank rules are left out of the screen.
     */
    @Test
    fun blankOptionalDetailsAreHidden_Test() {
        showScreen(makeCampsite(tags = emptyList(), termsAndConditions = ""))

        composeTestRule.onNodeWithTag("campsiteDetailsTags").assertDoesNotExist()
        composeTestRule.onNodeWithTag("campsiteDetailsRules").assertDoesNotExist()
    }

    /**
     * Verifies that rules and policies are shown when the owner has set them.
     */
    @Test
    fun rulesAreShown_Test() {
        showScreen(makeCampsite(termsAndConditions = "No fires after 10 pm"))

        composeTestRule
            .onNodeWithTag("campsiteDetailsRules")
            .assertTextEquals("No fires after 10 pm")
    }

    /**
     * Verifies that the lottery line says the campsite is in a lottery when it is.
     */
    @Test
    fun inLottery_Test() {
        showScreen(makeCampsite(inLottery = true))

        composeTestRule
            .onNodeWithTag("campsiteDetailsLottery")
            .assertTextEquals("This campsite is in a lottery")
    }

    /**
     * Verifies that the lottery line says the campsite is not in a lottery when it is not.
     */
    @Test
    fun notInLottery_Test() {
        showScreen(makeCampsite(inLottery = false))

        composeTestRule
            .onNodeWithTag("campsiteDetailsLottery")
            .assertTextEquals("This campsite is not in a lottery right now")
    }

    /**
     * Verifies that a campsite without a photo shows "No photo".
     */
    @Test
    fun noPhoto_Test() {
        showScreen(makeCampsite(photo = ""))

        composeTestRule.onNodeWithTag("campsiteDetailsNoPhoto").assertExists()
        composeTestRule.onNodeWithTag("campsiteDetailsPhoto").assertDoesNotExist()
    }

    /**
     * Verifies that a campsite with a valid photo shows the photo.
     */
    @Test
    fun photo_Test() {
        showScreen(makeCampsite(photo = makePhoto()))

        waitForImageState("campsiteDetailsPhoto")
        composeTestRule.onNodeWithTag("campsiteDetailsNoPhoto").assertDoesNotExist()
    }

    @Test
    fun rectangularPhotoKeepsItsAspectRatio() {
        showScreen(makeCampsite(photo = makePhoto(width = 20, height = 10)))

        waitForImageState("campsiteDetailsPhoto")
        val bounds = composeTestRule.onNodeWithTag("campsiteDetailsPhoto").getUnclippedBoundsInRoot()
        assertEquals(2f, (bounds.right - bounds.left) / (bounds.bottom - bounds.top), 0.02f)
    }

    @Test
    fun invalidPhotoShowsNoPhoto() {
        showScreen(makeCampsite(photo = "not an image"))

        waitForImageState("campsiteDetailsNoPhoto")
        composeTestRule.onNodeWithTag("campsiteDetailsPhoto").assertDoesNotExist()
    }

    private fun waitForImageState(tag: String) {
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    /**
     * Verifies that a campsite that cannot be found shows an error message and no details.
     */
    @Test
    fun campsiteNotFound_Test() {
        showScreen(null)

        composeTestRule.onNodeWithTag("campsiteNotFound").assertExists()
        composeTestRule.onNodeWithTag("campsiteDetailsName").assertDoesNotExist()
    }

    @Test fun adminCannotJoinTheirOwnCampsiteLottery() {
        val campsite = makeCampsite()
        campsite.lotteryCollection = listOf(waitlistLottery(campsite.name))
        showScreen(campsite, User(userType = "admin", deviceID = campsite.ownerID))
        composeTestRule.onNodeWithTag("joinWaitlistButton").assertDoesNotExist()
        composeTestRule.onNodeWithTag("waitlistStatus").assertExists()
    }

    @Test fun adminCreatorCannotJoinAnotherOwnersCampsiteLottery() {
        val campsite = makeCampsite()
        campsite.lotteryCollection = listOf(waitlistLottery(campsite.name).copy(createdById = "admin-creator"))
        showScreen(campsite, User(userType = "admin", deviceID = "admin-creator"))
        composeTestRule.onNodeWithTag("joinWaitlistButton").assertDoesNotExist()
    }

    @Test fun adminCanJoinLotteryCreatedAndOwnedBySomeoneElse() {
        val campsite = makeCampsite()
        campsite.lotteryCollection = listOf(waitlistLottery(campsite.name).copy(createdById = "other"))
        showScreen(campsite, User(userType = "admin", deviceID = "unrelated-admin"))
        composeTestRule.onNodeWithTag("joinWaitlistButton").assertExists()
    }

    @Test fun unrelatedCampsiteOwnerCanJoinFromDetails() {
        val campsite = makeCampsite()
        campsite.lotteryCollection = listOf(waitlistLottery(campsite.name))
        val owner = User(userType = "campsite owner", deviceID = "unrelated-owner")
        val lotteries = mockk<LotteryRepository>()
        every { lotteries.lotteriesLoaded } returns true
        every { lotteries.listenerError } returns null
        every { lotteries.joinLotteryWaitlist(campsite.name, owner, "lottery-1", any()) } answers {
            arg<(JoinWaitlistResult) -> Unit>(3)(JoinWaitlistResult.JOINED)
        }
        val controller = controllerFor(mapOf(campsite.name to campsite), lotteryRepository = lotteries)

        composeTestRule.setContent {
            CampsiteDetailsStep(campsite.name, owner, controller, onBack = {})
        }

        composeTestRule.onNodeWithTag("joinWaitlistButton").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("alreadyOnWaitlist").assertExists()
        verify(exactly = 1) { lotteries.joinLotteryWaitlist(campsite.name, owner, "lottery-1", any()) }
    }

    @Test fun adminOwningSecondaryCampsiteCannotJoinSharedLotteryFromPrimary() {
        val campsite = makeCampsite()
        val secondary = Campsite(name = "Secondary", ownerID = "admin")
        val lottery = waitlistLottery(campsite.name).copy(campsites = mapOf(campsite.name to campsite, secondary.name to secondary))
        campsite.lotteryCollection = listOf(lottery)
        val sites = mapOf(campsite.name to campsite, secondary.name to secondary)
        val controller = controllerFor(sites)
        composeTestRule.setContent {
            CampsiteDetailsStep(
                campsiteName = campsite.name,
                user = User(userType = "admin", deviceID = "admin"),
                controller = controller,
                onBack = {}
            )
        }
        composeTestRule.onNodeWithTag("joinWaitlistButton").assertDoesNotExist()
    }
}
