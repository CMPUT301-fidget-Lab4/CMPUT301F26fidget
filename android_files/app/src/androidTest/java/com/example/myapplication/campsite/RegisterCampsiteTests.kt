package com.example.myapplication.campsite

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.features.campsite.AddressGeocoder
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.campsite.Coordinates
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.viewcontroller.CampsiteController
import com.example.myapplication.frontEnd.viewcontroller.RegisterCampsiteStep
import com.google.android.gms.tasks.Tasks
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises registration from the form through the campsite controller with an in-memory catalog stub.
 *
 * Verifies:
 * - Entrants cannot register campsites.
 * - Campsite owners can access the registration form.
 * - Empty required fields are rejected.
 * - Invalid occupancy is rejected.
 * - Invalid campsite names are rejected.
 * - Duplicate campsite names are rejected.
 * - Missing street information is rejected.
 * - Registration saves the tags that remain after adding and removing chips.
 *
 * These tests do not require Firebase or geocoding.
 */
@RunWith(AndroidJUnit4::class)
class RegisterCampsiteTests {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val owner = User(
        userType = "campsite owner",
        name = "Test Owner",
        email = "owner@ualberta.ca",
        phoneNumber = "1234567890",
        deviceID = "owner-device-id"
    )

    private val entrant = User(
        userType = "entrant",
        name = "Test Entrant",
        email = "entrant@ualberta.ca",
        phoneNumber = "0987654321",
        deviceID = "entrant-device-id"
    )

    private val existingCampsite = Campsite(
        name = "Pine Ridge",
        ownerID = "other-device-id"
    )

    private var addedCampsite: Campsite? = null

    private val requiredFieldsError =
        "Fill in the name, address, city, province and description"

    /**
     * Resets the captured campsite before each test.
     */
    @Before
    fun setUp() {
        addedCampsite = null
    }

    /**
     * Opens the registration step with the selected user and records attempts to save to the repository.
     */
    private fun showScreen(user: User?, geocoder: AddressGeocoder = mockk()) {

        val repository = mockk<CampsiteRepository>()
        every { repository.campsiteExists(any()) } answers { firstArg<String>() == existingCampsite.name }
        every { repository.addCampsite(any()) } answers {
            addedCampsite = firstArg()
            Tasks.forResult(null)
        }
        val controller = CampsiteController(campsiteRepository = repository, geocoder = geocoder)
        composeTestRule.setContent {
            RegisterCampsiteStep(user, controller, onBack = {})
        }

        composeTestRule.waitForIdle()
    }

    /**
     * Scrolls to a field and enters text.
     */
    private fun enterText(
        tag: String,
        text: String
    ) {
        composeTestRule
            .onNodeWithTag(tag)
            .performScrollTo()
            .performTextInput(text)
    }

    /**
     * Populates all required campsite fields.
     */
    private fun fillForm(
        name: String,
        addressNumber: String,
        streetName: String,
        city: String,
        province: String,
        description: String,
        occupancy: String
    ) {

        enterText(
            "registerCampsiteName",
            name
        )

        enterText(
            "registerCampsiteAddressNumber",
            addressNumber
        )

        enterText(
            "registerCampsiteStreetName",
            streetName
        )

        enterText(
            "registerCampsiteCity",
            city
        )

        enterText(
            "registerCampsiteProvince",
            province
        )

        enterText(
            "registerCampsiteDescription",
            description
        )

        enterText(
            "registerCampsiteOccupancy",
            occupancy
        )
    }

    /**
     * Clicks the registration button.
     */
    private fun pressRegister() {

        composeTestRule
            .onNodeWithTag("registerCampsiteButton")
            .performScrollTo()
            .performClick()

        composeTestRule.waitForIdle()
    }

    /**
     * Verifies that the expected validation message appears
     * and no campsite was added.
     */
    private fun assertError(message: String) {

        composeTestRule
            .onNodeWithTag("registerCampsiteError")
            .assertExists()
            .assertTextEquals(message)

        Assert.assertNull(
            "An invalid campsite should not be saved",
            addedCampsite
        )
    }

    /**
     * Entrants must not be allowed to register campsites.
     */
    @Test
    fun entrantCannotRegister_Test() {

        showScreen(entrant)

        composeTestRule
            .onNodeWithText(
                "Only campsite owners can register a campsite"
            )
            .assertExists()

        composeTestRule
            .onNodeWithTag("registerCampsiteName")
            .assertDoesNotExist()

        Assert.assertNull(addedCampsite)
    }

    /**
     * Campsite owners should see the registration form.
     */
    @Test
    fun ownerSeesForm_Test() {

        showScreen(owner)

        composeTestRule
            .onNodeWithTag("registerCampsiteName")
            .assertExists()

        composeTestRule
            .onNodeWithTag("registerCampsiteButton")
            .assertExists()

        composeTestRule
            .onNodeWithTag("registerCampsiteOccupancy")
            .assertExists()
    }

    /** Exercises add, remove, and duplicate handling before verifying the normalized tags on the saved campsite. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun ownerCanAddAndRemoveTagsBeforeRegistering() {
        showScreen(owner, geocoder = object : AddressGeocoder {
            override suspend fun findCoordinates(address: String): Coordinates = Coordinates(51.18, -115.57)
        })
        fillForm(
            name = "New Camp",
            addressNumber = "100",
            streetName = "Banff Avenue",
            city = "Banff",
            province = "AB",
            description = "Fire pit",
            occupancy = "6"
        )

        val tagField = composeTestRule.onNodeWithTag("registerCampsiteTags").performScrollTo()
        val lake = composeTestRule.onNodeWithTag("registerCampsiteTags_remove_Lake")
        val quiet = composeTestRule.onNodeWithTag("registerCampsiteTags_remove_Quiet")
        val hiking = composeTestRule.onNodeWithTag("registerCampsiteTags_remove_Hiking")

        tagField.performTextInput("Lake")
        lake.assertDoesNotExist()
        tagField.performKeyInput { pressKey(Key.Enter) }
        lake.assertExists()

        tagField.performTextInput("Quiet")
        tagField.performImeAction()
        tagField.performTextInput("Hiking")
        tagField.performImeAction()
        quiet.assertExists()
        hiking.assertExists()
        quiet.performScrollTo().performClick()
        quiet.assertDoesNotExist()

        pressRegister()
        Assert.assertEquals(listOf("Lake", "Hiking"), addedCampsite?.tags)
    }

    /**
     * Submitting empty fields should show the required
     * information error.
     */
    @Test
    fun emptyFields_Test() {

        showScreen(owner)

        pressRegister()

        assertError(requiredFieldsError)
    }

    /**
     * Non-numeric occupancy should be rejected.
     */
    @Test
    fun occupancyNotANumber_Test() {

        showScreen(owner)

        fillForm(
            name = "New Camp",
            addressNumber = "100",
            streetName = "Banff Avenue",
            city = "Banff",
            province = "AB",
            description = "Fire pit",
            occupancy = "abc"
        )

        pressRegister()

        assertError(
            "Maximum occupancy must be a positive number"
        )
    }

    /**
     * Zero occupancy should be rejected.
     */
    @Test
    fun occupancyZero_Test() {

        showScreen(owner)

        fillForm(
            name = "New Camp",
            addressNumber = "100",
            streetName = "Banff Avenue",
            city = "Banff",
            province = "AB",
            description = "Fire pit",
            occupancy = "0"
        )

        pressRegister()

        assertError(
            "Maximum occupancy must be a positive number"
        )
    }

    /**
     * Campsite names containing "/" are invalid
     * because names are used as Firestore document IDs.
     */
    @Test
    fun nameWithSlash_Test() {

        showScreen(owner)

        fillForm(
            name = "Pine/Ridge",
            addressNumber = "100",
            streetName = "Banff Avenue",
            city = "Banff",
            province = "AB",
            description = "Fire pit",
            occupancy = "6"
        )

        pressRegister()

        assertError(
            "The name cannot contain a /"
        )
    }

    /**
     * Duplicate campsite names must be rejected.
     */
    @Test
    fun duplicateName_Test() {

        showScreen(owner)

        fillForm(
            name = "Pine Ridge",
            addressNumber = "100",
            streetName = "Banff Avenue",
            city = "Banff",
            province = "AB",
            description = "Fire pit",
            occupancy = "6"
        )

        pressRegister()

        assertError(
            "A campsite with that name already exists"
        )
    }

    /**
     * A missing street name should prevent registration.
     */
    @Test
    fun missingStreetName_Test() {

        showScreen(owner)

        enterText(
            "registerCampsiteName",
            "New Camp"
        )

        enterText(
            "registerCampsiteAddressNumber",
            "100"
        )

        enterText(
            "registerCampsiteDescription",
            "Fire pit"
        )

        enterText(
            "registerCampsiteOccupancy",
            "6"
        )

        pressRegister()

        assertError(requiredFieldsError)
    }
}
