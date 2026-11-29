package com.example.myapplication.campsite

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.campsite.CampsiteLocation
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.viewcontroller.CampsiteController
import com.example.myapplication.frontEnd.viewcontroller.EditCampsiteStep
import com.google.android.gms.tasks.Tasks
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CampsitePolicyEditingTest {
    @get:Rule val compose = createComposeRule()

    @Test fun ownerCanEditRulesAndPolicyLinksWithoutChangingTheAddress() {
        val tags = listOf("Forest", "Quiet")
        val campsite = Campsite(name = "Pine", location = CampsiteLocation("Existing address"),
            description = "Forest", occupancy = 5, tags = tags, ownerID = "owner", termsAndConditions = "Old rules")
        var backCount = 0
        val policies = "No fires.\nhttps://example.com/rules"
        val repository = mockk<CampsiteRepository>()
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
}
