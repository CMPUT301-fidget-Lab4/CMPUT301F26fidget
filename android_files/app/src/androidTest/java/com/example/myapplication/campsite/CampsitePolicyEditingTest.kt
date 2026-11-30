package com.example.myapplication.campsite

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.campsite.CampsiteLocation
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.viewcontroller.CampsiteController
import com.example.myapplication.frontEnd.viewcontroller.CampsiteDetailsStep
import com.example.myapplication.frontEnd.viewcontroller.EditCampsiteStep
import com.google.android.gms.tasks.Tasks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the campsite editor’s owner and admin paths using intercepted repository writes. */
@RunWith(AndroidJUnit4::class)
class CampsitePolicyEditingTest {
    @get:Rule val compose = createComposeRule()

    /** Saving updated policies retains the current location and returns to the previous step. */
    @Test fun ownerCanEditRulesAndPolicyLinksWithoutChangingTheAddress() {
        val tags = listOf("Forest", "Quiet")
        val campsite = Campsite(name = "Pine", location = CampsiteLocation("Existing address"),
            description = "Forest", occupancy = 5, tags = tags, ownerID = "owner", termsAndConditions = "Old rules")
        var backCount = 0
        val policies = "No fires.\nhttps://example.com/rules"
        val repository = mockk<CampsiteRepository>()
        every { repository.snapshots } returns MutableStateFlow(CampsiteRepository.Snapshot(mapOf(campsite.name to campsite)))
        every { repository.findCampsite("Pine") } returns campsite
        every {
            repository.updateCampsiteDetails("Pine", CampsiteLocation("Existing address"), "Forest", 5, tags, policies)
        } returns Tasks.forResult(null)
        val controller = CampsiteController(campsiteRepository = repository, geocoder = mockk())
        compose.setContent {
            EditCampsiteStep(
                campsiteName = campsite.name,
                user = User(userType = "campsite owner", deviceID = "owner"),
                controller = controller,
                onBack = { backCount++ }
            )
        }
        compose.onNodeWithTag("editCampsitePolicies").performScrollTo().assertTextContains("Old rules")
        compose.onNodeWithTag("editCampsitePolicies").performTextReplacement(policies)
        compose.onNodeWithTag("saveCampsiteEdits").performScrollTo().performClick()
        compose.runOnIdle {
            verify(exactly = 1) {
                repository.updateCampsiteDetails("Pine", CampsiteLocation("Existing address"), "Forest", 5, tags, policies)
            }
            assertEquals(1, backCount)
        }
    }

    /** The admin editor can load and persist a change to a site with a different owner. */
    @Test fun adminCanOpenAndSaveEditsToAnotherOwnersCampsite() {
        val location = CampsiteLocation("Existing address")
        val campsite = Campsite(
            name = "Pine", location = location, description = "Old description",
            occupancy = 5, ownerID = "owner"
        )
        val admin = User(userType = "admin", deviceID = "admin")
        val repository = mockk<CampsiteRepository>()
        val snapshots = MutableStateFlow(CampsiteRepository.Snapshot(mapOf(campsite.name to campsite)))
        every { repository.snapshots } returns snapshots
        every { repository.findCampsite(campsite.name) } answers { snapshots.value.campsitesMap[campsite.name] }
        every {
            repository.updateCampsiteDetails(campsite.name, location, "Updated amenities", 5, emptyList(), "No fires.")
        } answers {
            val savedCampsite = Campsite(
                name = campsite.name, location = location, description = "Updated amenities",
                occupancy = 5, ownerID = campsite.ownerID, termsAndConditions = "No fires."
            )
            snapshots.value = CampsiteRepository.Snapshot(mapOf(campsite.name to savedCampsite))
            Tasks.forResult(null)
        }
        val controller = CampsiteController(campsiteRepository = repository, geocoder = mockk())
        val editing = mutableStateOf(false)
        compose.setContent {
            if (editing.value) {
                EditCampsiteStep(campsite.name, admin, controller, onBack = { editing.value = false })
            } else {
                CampsiteDetailsStep(campsite.name, admin, controller, onBack = {}, onEditCampsite = { editing.value = true })
            }
        }

        compose.onNodeWithTag("choosePhoto").assertExists()
        compose.onNodeWithTag("editCampsiteButton").assertIsDisplayed().performClick()
        compose.onNodeWithTag("editCampsiteDescription").performScrollTo().performTextReplacement("Updated amenities")
        compose.onNodeWithTag("editCampsitePolicies").performScrollTo().performTextReplacement("No fires.")
        compose.onNodeWithTag("saveCampsiteEdits").performScrollTo().performClick()
        compose.onNodeWithTag("campsiteDetailsDescription").assertTextEquals("Updated amenities")
        compose.runOnIdle {
            verify(exactly = 1) {
                repository.updateCampsiteDetails(campsite.name, location, "Updated amenities", 5, emptyList(), "No fires.")
            }
        }
    }
}
