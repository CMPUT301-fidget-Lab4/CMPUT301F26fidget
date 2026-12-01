package com.example.myapplication.campsite

import android.graphics.Bitmap
import android.util.Base64
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplication.core.datetime.AlbertaTime
import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.data.firebase.FeedbackRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.features.booking.Reservation
import com.example.myapplication.features.booking.ReservationStatus
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.campsite.CampsiteLocation
import com.example.myapplication.features.feedback.Rating
import com.example.myapplication.features.feedback.Review
import com.example.myapplication.features.feedback.ReviewReply
import com.example.myapplication.features.lottery.JoinWaitlistResult
import com.example.myapplication.features.lottery.Lottery
import com.example.myapplication.features.lottery.Registration
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.viewcontroller.CampsiteController
import com.example.myapplication.frontEnd.viewcontroller.CampsiteDetailsStep
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MemoryCacheSettings
import com.google.firebase.firestore.Source
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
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

    private val adminTestUser = User(userType = "admin", deviceID = "admin")

    private var deleted: Campsite? = null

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
        every { repository.snapshots } returns MutableStateFlow(CampsiteRepository.Snapshot(campsitesMap = sites))
        every { repository.findCampsite(any()) } answers { sites[firstArg<String>()] }
        every { repository.deleteCampsite(any()) } answers { deleted = firstArg()
            Tasks.forResult(null)
        }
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
    fun emptyFeedbackShowsOneRatingsAndReviewsMessage() {
        val campsite = makeCampsite()
        val entrant = User(userType = "entrant", deviceID = "entrant")
        val repository = mockk<FeedbackRepository>()
        val listener = mockk<ListenerRegistration>(relaxed = true)
        every { repository.listenToReviews(campsite.name, any()) } answers {
            secondArg<(List<Review>) -> Unit>()(emptyList())
            listener
        }
        every { repository.listenToRatings(campsite.name, any()) } answers {
            secondArg<(List<Rating>) -> Unit>()(emptyList())
            listener
        }
        every { repository.listenForCheckIn(entrant, campsite.name, any()) } answers {
            thirdArg<(Result<LocalDateTime?>) -> Unit>()(Result.success(null))
            listener
        }
        val controller = controllerFor(mapOf(campsite.name to campsite), repository)
        composeTestRule.setContent {
            CampsiteDetailsStep(campsite.name, entrant, controller, onBack = {})
        }

        composeTestRule.onAllNodesWithText("Ratings and reviews").assertCountEquals(1)
        composeTestRule.onAllNodesWithText("No ratings or reviews yet.").assertCountEquals(1)
        composeTestRule.onNodeWithText("No ratings yet").assertDoesNotExist()
        composeTestRule.onNodeWithText("No reviews yet.").assertDoesNotExist()
        composeTestRule.onNodeWithText("Reviews").assertDoesNotExist()
    }

    @Test
    fun feedbackOpensWhenCheckInMovesToAnActiveStayAndListenersCloseOnExit() {
        val campsite = makeCampsite()
        val entrant = User(userType = "entrant", deviceID = "entrant")
        val repository = mockk<FeedbackRepository>()
        val reviewListener = mockk<ListenerRegistration>(relaxed = true)
        val ratingListener = mockk<ListenerRegistration>(relaxed = true)
        val checkInListener = mockk<ListenerRegistration>(relaxed = true)
        val now = LocalDateTime.now(AlbertaTime.zone)
        val reviewText = "Quiet campsite and easy check-in."
        lateinit var publishReviews: (List<Review>) -> Unit
        lateinit var publishRatings: (List<Rating>) -> Unit
        lateinit var publishCheckIn: (Result<LocalDateTime?>) -> Unit
        every { repository.listenToReviews(campsite.name, any()) } answers {
            publishReviews = secondArg()
            reviewListener
        }
        every { repository.listenToRatings(campsite.name, any()) } answers {
            publishRatings = secondArg()
            ratingListener
        }
        every { repository.listenForCheckIn(entrant, campsite.name, any()) } answers {
            publishCheckIn = thirdArg()
            publishCheckIn(Result.success(now.plusHours(1)))
            checkInListener
        }
        every { repository.submitFeedback(entrant, campsite.name, any(), any(), any()) } answers {
            publishRatings(listOf(checkNotNull(Rating.create(campsite.name, entrant, thirdArg()))))
            publishReviews(listOfNotNull(Review.create(campsite.name, entrant, arg(3))))
            arg<(String?) -> Unit>(4)(null)
        }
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

        composeTestRule.onNodeWithTag("feedbackNotEligible").assertExists()
        composeTestRule.onNodeWithTag("reviewInput").assertDoesNotExist()
        composeTestRule.runOnIdle { publishCheckIn(Result.success(now.minusHours(1))) }
        composeTestRule.onNodeWithTag("reviewInput").assertExists()
        val submit = composeTestRule.onNodeWithTag("submitFeedbackButton")
        submit.assertTextEquals("Post review").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("star_4").performScrollTo().performClick()
        submit.performScrollTo().performClick()
        composeTestRule.onNodeWithTag("feedbackMessage").assertTextEquals("Thanks! Your feedback was saved.")
        composeTestRule.onNodeWithTag("ratingSummary").assertTextEquals("4.0 / 5.0 from 1 rating · No reviews yet.")
        composeTestRule.onNodeWithTag("reviewCard").assertDoesNotExist()
        submit.assertTextEquals("Update review").assertIsNotEnabled()

        composeTestRule.onNodeWithTag("star_5").performScrollTo().performClick()
        val input = composeTestRule.onNodeWithTag("reviewInput")
        input.performScrollTo().performTextReplacement(reviewText)
        submit.performScrollTo().performClick()
        composeTestRule.onNodeWithTag("ratingSummary").assertTextEquals("5.0 / 5.0 from 1 rating")
        composeTestRule.onNodeWithTag("reviewCard").assertExists()

        input.performScrollTo().performTextReplacement("")
        submit.performScrollTo().performClick()
        composeTestRule.onNodeWithTag("ratingSummary").assertTextEquals("5.0 / 5.0 from 1 rating · No reviews yet.")
        composeTestRule.onNodeWithTag("reviewCard").assertDoesNotExist()
        composeTestRule.onNodeWithTag("returnFromCampsiteDetails").performScrollTo().performClick()
        composeTestRule.runOnIdle {
            verify(exactly = 1) { repository.submitFeedback(entrant, campsite.name, 4, "", any()) }
            verify(exactly = 1) { repository.submitFeedback(entrant, campsite.name, 5, reviewText, any()) }
            verify(exactly = 1) { repository.submitFeedback(entrant, campsite.name, 5, "", any()) }
            verify(exactly = 1) { reviewListener.remove() }
            verify(exactly = 1) { ratingListener.remove() }
            verify(exactly = 1) { checkInListener.remove() }
        }
    }

    @Test
    fun campsiteOwnerCanLikeAndReplyOnTheReviewCard() {
        val campsite = makeCampsite()
        val owner = User("campsite owner", deviceID = campsite.ownerID)
        val repository = mockk<FeedbackRepository>()
        val listener = mockk<ListenerRegistration>(relaxed = true)
        var review = Review(id = "review", campsiteId = campsite.name, entrantId = "guest", text = "Loved the site.")
        lateinit var publishReviews: (List<Review>) -> Unit
        every { repository.listenToReviews(campsite.name, any()) } answers {
            publishReviews = secondArg()
            publishReviews(listOf(review))
            listener
        }
        every { repository.listenToRatings(campsite.name, any()) } returns listener
        every { repository.listenForCheckIn(owner, campsite.name, any()) } returns listener
        every { repository.setReviewLike(owner, review.id, any(), any()) } answers {
            review = review.copy(likes = if (thirdArg<Boolean>()) mapOf(owner.deviceID to true) else emptyMap())
            publishReviews(listOf(review))
            arg<(String?) -> Unit>(3)(null)
        }
        every { repository.saveReviewReply(owner, review.id, "Thanks for staying!", any()) } answers {
            review = review.copy(replies = mapOf(owner.deviceID to ReviewReply(thirdArg(), owner.userType)))
            publishReviews(listOf(review))
            arg<(String?) -> Unit>(3)(null)
        }

        val controller = controllerFor(mapOf(campsite.name to campsite), repository)
        composeTestRule.setContent {
            CampsiteDetailsStep(campsite.name, owner, controller, onBack = {})
        }

        val like = composeTestRule.onNodeWithTag("likeReview_review")
        like.assertTextEquals("Like · 0").performScrollTo().performClick()
        like.assertTextEquals("Liked · 1").performClick()
        like.assertTextEquals("Like · 0")
        val reply = composeTestRule.onNodeWithTag("replyToReview_review")
        reply.performScrollTo().performClick()
        composeTestRule.onNodeWithTag("reviewReplyInput").performTextReplacement("Thanks for staying!")
        composeTestRule.onNodeWithTag("saveReviewReply").performClick()
        composeTestRule.onNodeWithTag("reviewReply").assertTextEquals("Thanks for staying!")
        reply.assertTextEquals("Edit reply")
    }

    @Test
    fun adminCanEditTextAndStarsFromTheSameFeedbackList() {
        val campsite = makeCampsite()
        val admin = User(userType = "admin", deviceID = "admin")
        val review = Review(id = "review", campsiteId = campsite.name, entrantId = "guest", text = "Original review.")
        val rating = Rating(id = "rating", campsiteId = campsite.name, entrantId = "guest", stars = 2)
        val starsOnly = rating.copy(id = "stars-only", entrantId = "other", stars = 5)
        val updatedRating = rating.copy(stars = 4)
        val repository = mockk<FeedbackRepository>()
        val listener = mockk<ListenerRegistration>(relaxed = true)
        lateinit var showReviews: (List<Review>) -> Unit
        lateinit var showRatings: (List<Rating>) -> Unit
        every { repository.listenToReviews(campsite.name, any()) } answers {
            showReviews = secondArg()
            showReviews(listOf(review))
            listener
        }
        every { repository.listenToRatings(campsite.name, any()) } answers {
            showRatings = secondArg()
            showRatings(listOf(rating, starsOnly))
            listener
        }
        every { repository.listenForCheckIn(admin, campsite.name, any()) } returns listener
        every { repository.editFeedback(admin, rating, review, 4, "Updated review.", any()) } answers {
            showReviews(listOf(review.copy(text = "Updated review.")))
            showRatings(listOf(updatedRating, starsOnly))
            arg<(String?) -> Unit>(5)(null)
        }
        every { repository.editFeedback(admin, starsOnly, null, null, "", any()) } answers {
            showRatings(listOf(updatedRating))
            arg<(String?) -> Unit>(5)(null)
        }

        val controller = controllerFor(mapOf(campsite.name to campsite), repository)
        composeTestRule.setContent {
            CampsiteDetailsStep(campsite.name, admin, controller, onBack = {})
        }

        composeTestRule.onNodeWithText("All ratings").assertDoesNotExist()
        val editButtons = composeTestRule.onAllNodesWithTag("editReviewButton")
        editButtons.assertCountEquals(2)
        editButtons[0].performScrollTo().performClick()
        composeTestRule.onNodeWithTag("adminRatingStar_4").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("adminReviewInput").performScrollTo().performTextReplacement("Updated review.")
        composeTestRule.onNodeWithTag("saveReviewEdit").performClick()
        composeTestRule.onNodeWithTag("feedbackMessage").assertTextEquals("Feedback updated.")
        composeTestRule.onNodeWithText("Updated review.").assertExists()
        composeTestRule.onNodeWithTag("ratingSummary").assertTextEquals("4.5 / 5.0 from 2 ratings")

        editButtons[1].performScrollTo().performClick()
        composeTestRule.onNodeWithTag("adminReviewInput").assertDoesNotExist()
        composeTestRule.onNodeWithText("Remove rating").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("saveReviewEdit").performClick()
        editButtons.assertCountEquals(1)
        composeTestRule.onNodeWithTag("ratingSummary").assertTextEquals("4.0 / 5.0 from 1 rating")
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
     * Verifies that the score and maximum are shown with one decimal place.
     */
    @Test
    fun rating_Test() {
        showScreen(makeCampsite(rating = 4.5))

        composeTestRule
            .onNodeWithTag("campsiteDetailsRating")
            .assertTextEquals("4.5 / 5.0")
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
        every { lotteries.snapshots } returns MutableStateFlow(LotteryRepository.Snapshot(lotteriesLoaded = true))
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

    @Test
    fun delete_Campsite() {
        showScreen(makeCampsite(), adminTestUser)

        composeTestRule.onNodeWithTag("deleteCampsiteButton").performScrollTo().performClick()

        composeTestRule.onNodeWithTag("confirmDeleteCampsite").performClick()

        composeTestRule.runOnIdle { assertEquals("Pine Ridge", deleted?.name) }

        composeTestRule.onNodeWithTag("confirmDeleteCampsite").assertDoesNotExist()
    }

    @Test
    fun cancel_campsite_delete(){

        showScreen(makeCampsite(), adminTestUser)

        composeTestRule.onNodeWithTag("deleteCampsiteButton").performScrollTo().performClick()

        composeTestRule.onNodeWithTag("cancelCampsiteDelete").performClick()

        composeTestRule.onNodeWithTag("campsiteDetailsName").assertExists()

        composeTestRule.onNodeWithTag("confirmDeleteCampsite").assertDoesNotExist()
    }
}

@RunWith(AndroidJUnit4::class)
class FeedbackRepositoryFirebaseTest {
    @Test
    fun entrantsAndAdminsCanSaveStarsAndTextTogether() = runBlocking {
        withEmulator { emulator, suffix, auth, db ->
            withTimeout(30_000) {
                val campsiteId = "camp-$suffix"
                val campsite = db.collection("campsites").document(campsiteId)
                val owner = checkNotNull(auth.signInAnonymously().await().user).uid
                db.collection("users").document(owner).set(mapOf("userType" to "campsite owner")).await()
                campsite.set(mapOf("name" to campsiteId, "ownerID" to owner)).await()
                auth.signOut()
                val entrantId = checkNotNull(auth.signInAnonymously().await().user).uid
                db.collection("users").document(entrantId).set(mapOf("userType" to "entrant")).await()
                val entrant = User("entrant", deviceID = entrantId)
                val now = LocalDateTime.now(AlbertaTime.zone)
                db.collection("reservations").document(suffix).set(
                    Reservation(id = suffix, entrantId = entrantId, ownerId = owner, campsiteId = campsiteId,
                        status = ReservationStatus.RESERVED, bookingStart = now.minusHours(1).toString(),
                        bookingEnd = now.plusHours(1).toString())
                ).await()

                val repository = FeedbackRepository(db)
                val rating = db.collection("ratings").document(Rating.idFor(campsiteId, entrantId))
                val review = db.collection("reviews").document(Review.idFor(campsiteId, entrantId))
                suspend fun save(stars: Int, text: String) {
                    val result = CompletableDeferred<String?>()
                    repository.submitFeedback(entrant, campsiteId, stars, text) { result.complete(it) }
                    assertNull(result.await())
                }
                save(4, "")
                assertEquals(4L, rating.get(Source.SERVER).await().getLong("stars"))
                assertFalse(review.get(Source.SERVER).await().exists())

                save(5, " A quiet campsite. ")
                assertEquals(5L, rating.get(Source.SERVER).await().getLong("stars"))
                assertEquals("A quiet campsite.", review.get(Source.SERVER).await().getString("text"))

                save(5, " ")
                assertFalse(review.get(Source.SERVER).await().exists())
                val totals = campsite.get(Source.SERVER).await()
                assertEquals(1L, totals.getLong("ratingCount"))
                assertEquals(5L, totals.getLong("ratingTotal"))

                save(5, "Before moderation.")
                val originalRating = checkNotNull(rating.get(Source.SERVER).await().toObject(Rating::class.java))
                val originalReview = checkNotNull(review.get(Source.SERVER).await().toObject(Review::class.java))
                auth.signOut()
                val adminId = checkNotNull(auth.signInAnonymously().await().user).uid
                seedAdminProfile(emulator, adminId)
                val admin = User("admin", deviceID = adminId)

                suspend fun moderate(rating: Rating?, review: Review?, stars: Int?, text: String): String? {
                    val result = CompletableDeferred<String?>()
                    repository.editFeedback(admin, rating, review, stars, text) { result.complete(it) }
                    return result.await()
                }
                assertNull(moderate(originalRating, originalReview, 3, "After moderation."))
                val editedRating = checkNotNull(rating.get(Source.SERVER).await().toObject(Rating::class.java))
                val editedReview = checkNotNull(review.get(Source.SERVER).await().toObject(Review::class.java))
                assertEquals(3, editedRating.stars)
                assertEquals("After moderation.", editedReview.text)
                assertEquals(originalReview.createdAt, editedReview.createdAt)
                val editedAverage = checkNotNull(campsite.get(Source.SERVER).await().getDouble("rating"))
                assertEquals(3.0, editedAverage, 0.0)

                assertNotNull(moderate(originalRating, editedReview, 2, "Stale edit."))
                assertEquals("After moderation.", review.get(Source.SERVER).await().getString("text"))
                assertNull(moderate(editedRating, editedReview, null, editedReview.text))
                assertFalse(rating.get(Source.SERVER).await().exists())
                assertEquals(0L, campsite.get(Source.SERVER).await().getLong("ratingCount"))
                assertEquals("After moderation.", review.get(Source.SERVER).await().getString("text"))
            }
        }
    }

    @Test
    fun likesRankLegacyReviewsAndOnlyTheOwnerOrAnAdminCanReply() = runBlocking {
        withEmulator { emulator, suffix, auth, db ->
            withTimeout(30_000) {
                val campsiteId = "review-camp-$suffix"
                val repo = FeedbackRepository(db)
                suspend fun newAccount(role: String, withProfile: Boolean = true): User {
                    auth.signOut()
                    val id = checkNotNull(auth.signInAnonymously().await().user).uid
                    if (withProfile) db.collection("users").document(id).set(mapOf("userType" to role)).await()
                    return User(role, deviceID = id)
                }
                val owner = newAccount("campsite owner")
                db.collection("campsites").document(campsiteId)
                    .set(mapOf("name" to campsiteId, "ownerID" to owner.deviceID)).await()

                suspend fun seedReview(authorId: String, date: Long): String {
                    val id = Review.idFor(campsiteId, authorId)
                    seedDocument(emulator, "reviews", id, """
                        {"fields":{
                            "id":{"stringValue":"$id"},"campsiteId":{"stringValue":"$campsiteId"},
                            "entrantId":{"stringValue":"$authorId"},"text":{"stringValue":"A lovely campsite."},
                            "createdAt":{"integerValue":"$date"},"updatedAt":{"integerValue":"$date"}
                        }}
                    """.trimIndent())
                    return id
                }
                val older = seedReview("older", 1L)
                val newer = seedReview("newer", 2L)
                suspend fun like(user: User, id: String, liked: Boolean): String? {
                    val result = CompletableDeferred<String?>()
                    repo.setReviewLike(user, id, liked) { result.complete(it) }
                    return result.await()
                }
                suspend fun reply(user: User, text: String): String? {
                    val result = CompletableDeferred<String?>()
                    repo.saveReviewReply(user, older, text) { result.complete(it) }
                    return result.await()
                }
                suspend fun read(id: String): Review = checkNotNull(
                    db.collection("reviews").document(id).get(Source.SERVER).await().toObject(Review::class.java)
                )
                suspend fun assertOrder(first: String, second: String) {
                    val order = CompletableDeferred<List<String>>()
                    val listener = repo.listenToReviews(campsiteId) { reviews ->
                        if (reviews.size == 2) order.complete(reviews.map { it.id })
                    }
                    try {
                        assertEquals(listOf(first, second), order.await())
                    } finally {
                        listener.remove()
                    }
                }

                assertOrder(newer, older)
                assertNull(like(owner, older, true))
                assertNull(like(owner, older, true))
                assertOrder(older, newer)
                assertEquals(mapOf(owner.deviceID to true), read(older).likes)
                assertNull(reply(owner, "Thanks for visiting."))
                assertNull(reply(owner, "Thanks for staying with us."))

                val entrant = newAccount("entrant", withProfile = false)
                assertNotNull(like(entrant, newer, true))
                db.collection("users").document(entrant.deviceID).set(mapOf("userType" to "entrant")).await()
                assertNull(like(entrant, newer, true))
                assertOrder(newer, older)
                assertNull(like(entrant, newer, false))
                assertOrder(older, newer)
                assertNotNull(reply(entrant, "Entrant reply"))

                val otherOwner = newAccount("campsite owner")
                assertNotNull(reply(otherOwner, "Different campsite owner"))
                assertNull(like(otherOwner, older, true))

                val admin = newAccount("admin", withProfile = false)
                seedAdminProfile(emulator, admin.deviceID)
                assertNull(like(admin, older, true))
                assertNull(reply(admin, "Glad you enjoyed your visit."))
                val review = read(older)
                assertEquals(setOf(owner.deviceID, otherOwner.deviceID, admin.deviceID), review.likes.keys)
                assertEquals(setOf(owner.deviceID, admin.deviceID), review.replies.keys)
                assertEquals("Thanks for staying with us.", review.replies[owner.deviceID]?.text)
                assertEquals("admin", review.replies[admin.deviceID]?.authorRole)
            }
        }
    }

    private suspend fun withEmulator(
        block: suspend (String, String, FirebaseAuth, FirebaseFirestore) -> Unit
    ) {
        val host = InstrumentationRegistry.getArguments().getString("firebaseEmulatorHost")
        assumeTrue(host == "10.0.2.2" || host == "127.0.0.1")
        val emulator = checkNotNull(host)
        val suffix = UUID.randomUUID().toString()
        val app = FirebaseApp.initializeApp(
            InstrumentationRegistry.getInstrumentation().targetContext,
            FirebaseOptions.Builder().setProjectId("demo-feedback")
                .setApplicationId("1:1234567890:android:1234567890").setApiKey("local-feedback-$suffix").build(),
            "feedback-$suffix"
        )
        val auth = FirebaseAuth.getInstance(app).apply { useEmulator(emulator, 9109) }
        val db = FirebaseFirestore.getInstance(app).apply {
            firestoreSettings = FirebaseFirestoreSettings.Builder()
                .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build()).build()
            useEmulator(emulator, 8190)
        }
        try {
            block(emulator, suffix, auth, db)
        } finally {
            db.terminate().await()
            app.delete()
        }
    }

    private suspend fun seedAdminProfile(host: String, adminId: String) =
        seedDocument(host, "users", adminId, """{"fields":{"userType":{"stringValue":"admin"}}}""")

    private suspend fun seedDocument(host: String, collection: String, id: String, json: String) = withContext(Dispatchers.IO) {
        val documents = "http://$host:8190/v1/projects/demo-feedback/databases/(default)/documents"
        val connection = URL("$documents/$collection?documentId=$id").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.setRequestProperty("Authorization", "Bearer owner")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.doOutput = true
            connection.outputStream.use { it.write(json.toByteArray()) }
            assertEquals(HttpURLConnection.HTTP_OK, connection.responseCode)
        } finally {
            connection.disconnect()
        }
    }
}
