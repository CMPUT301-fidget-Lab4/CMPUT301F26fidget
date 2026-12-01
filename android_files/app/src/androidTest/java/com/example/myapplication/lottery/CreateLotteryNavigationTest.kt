package com.example.myapplication.lottery

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.theme.MyApplicationTheme
import com.example.myapplication.frontEnd.viewcontroller.CreateLotteryController
import com.example.myapplication.frontEnd.viewcontroller.CreateLotteryFlow
import com.google.android.gms.tasks.Tasks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CreateLotteryNavigationTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun androidBackReturnsFromBookingDatesToTheFormBeforeLeavingTheWizard() {
        val owner = User(deviceID = "owner", userType = "campsite owner")
        val campsites = mapOf("Pine" to Campsite(name = "Pine"))
        val repository = mockk<LotteryRepository>()
        every { repository.availableCampsiteNames(owner, campsites) } returns listOf("Pine")
        every {
            repository.validateLotteryOptions(
                owner, campsites, any(), any(), any(), any(), any(), any(), any(), any(), false
            )
        } returns null
        val controller = CreateLotteryController(repository)

        compose.setContent {
            MyApplicationTheme(dynamicColor = false) {
                val nav = rememberNavController()
                NavHost(nav, startDestination = "MainScreen") {
                    composable("MainScreen") {
                        Button(onClick = { nav.navigate("CreateLottery") }) { Text("New lottery") }
                    }
                    composable("CreateLottery") {
                        CreateLotteryFlow(
                            controller, owner, campsites,
                            onBack = { nav.popBackStack() },
                            initialCampsiteName = "Pine"
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("New lottery").performClick()
        compose.onNodeWithTag("createLotteryNextButton").performScrollTo().performClick()
        compose.onNodeWithTag("pickBookingPeriodsTitle").assertIsDisplayed()
        compose.onNodeWithTag("customCoHostBookingPeriods").assertDoesNotExist()

        pressBack()
        compose.onNodeWithTag("createLotteryCampsiteDropdown").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Pine").assertExists()
        pressBack()
        compose.onNodeWithText("New lottery").assertIsDisplayed()
    }

    @Test
    fun coHostingInvitesAppearAfterChoosingAnOwnedSiteAndAreSubmittedSeparately() {
        val owner = User(deviceID = "owner", userType = "campsite owner")
        val campsites = mapOf(
            "Pine" to Campsite(name = "Pine", ownerID = "owner"),
            "Oak" to Campsite(name = "Oak", ownerID = "another-owner")
        )
        val repository = mockk<LotteryRepository>()
        every { repository.availableCampsiteNames(owner, campsites) } returns listOf("Pine")
        every { repository.availableCoHostInviteCampsites(owner, campsites, 1) } returns listOf("Oak")
        every {
            repository.validateLotteryOptions(
                owner, campsites, "Pine", emptyList(), any(), any(), any(), any(), any(), any(), true, listOf("Oak")
            )
        } returns null
        every {
            repository.validateCreationInputs(
                user = owner,
                campsites = campsites,
                campsiteName = "Pine",
                additionalCampsiteIds = emptyList(),
                numWinnersInput = "1",
                waitlistCapacityInput = "5",
                registrationStartInput = any(),
                registrationEndInput = any(),
                bookingStartInput = any(),
                bookingEndInput = any(),
                lotteryId = any(),
                campsiteBookingStarts = emptyMap(),
                campsiteBookingEnds = emptyMap(),
                now = any(),
                acceptsCoHosts = true,
                invitedCampsiteIds = listOf("Oak")
            )
        } returns null
        every {
            repository.createLottery(
                owner, any(), listOf("Pine"), any(), 1, 5, any(), any(), emptyMap(), true, listOf("Oak"),
                allowsCustomCoHostPeriods = true
            )
        } returns Tasks.forResult(null)
        val controller = CreateLotteryController(repository)
        val finished = mutableStateOf(false)

        compose.setContent {
            MyApplicationTheme(dynamicColor = false) {
                if (finished.value) {
                    Text("Lottery created")
                } else {
                    CreateLotteryFlow(
                        controller, owner, campsites,
                        onBack = { finished.value = true }
                    )
                }
            }
        }
        val coHostOption = compose.onNodeWithTag("createLotteryAcceptsCoHosts")
        val nextButton = compose.onNodeWithTag("createLotteryNextButton")
        val picker = compose.onNodeWithTag("createLotteryCampsiteDropdown")
        val inviteOak = compose.onNodeWithTag("createLotteryCoHostChoice_Oak")
        val customCoHostPeriods = compose.onNodeWithTag("customCoHostBookingPeriods")
        coHostOption.performScrollTo().assertIsOff().performClick()
        coHostOption.assertIsOn()
        picker.performScrollTo().performClick()
        inviteOak.assertDoesNotExist()
        compose.onNodeWithTag("createLotteryPrimaryOption_Pine").performClick()
        picker.performClick()
        inviteOak.assertIsDisplayed().performClick()
        pressBack()
        compose.onNodeWithTag("createLotteryInvitationSummary").performScrollTo().assertIsDisplayed()
        nextButton.performScrollTo().performClick()
        compose.onNodeWithTag("pickBookingPeriodsTitle").assertIsDisplayed()
        customCoHostPeriods.performScrollTo().assertIsOff().performClick()
        customCoHostPeriods.assertIsOn()
        compose.onNodeWithTag("bookingInvitationSummary").performScrollTo().assertIsDisplayed()

        pressBack()
        coHostOption.performScrollTo().assertIsOn()
        compose.onNodeWithTag("createLotteryInvitationSummary").assertIsDisplayed()
        nextButton.performScrollTo().performClick()
        customCoHostPeriods.performScrollTo().assertIsOn()
        compose.onNodeWithTag("pickBookingPeriodsCreateButton").performScrollTo().performClick()
        compose.onNodeWithText("Lottery created").assertIsDisplayed()
        verify(exactly = 1) {
            repository.createLottery(
                owner, any(), listOf("Pine"), any(), 1, 5, any(), any(), emptyMap(), true, listOf("Oak"),
                allowsCustomCoHostPeriods = true
            )
        }
    }
}
