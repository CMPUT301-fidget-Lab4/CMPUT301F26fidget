/*
 * OpenAI Codex generated most of the campsite search and map UI tests.
 * https://openai.com/codex/
 */

package com.example.myapplication.campsite

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import com.example.myapplication.features.campsite.Campsite
import com.example.myapplication.features.campsite.CampsiteLocation
import com.example.myapplication.frontEnd.screens.campsiteViews.CampsiteListScreen
import com.example.myapplication.frontEnd.theme.MyApplicationTheme
import com.google.firebase.firestore.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Exercises campsite search interactions in the Compose list and map on Android. */
@OptIn(ExperimentalTestApi::class)
class CampsiteSearchUiTest {

    /** Hosts the campsite browsing screen and exposes its semantics to the tests. */
    @get:Rule val compose = createComposeRule()

    /** Supplies duplicate names, a smaller matching campsite, and a campsite without coordinates. */
    private val campsites = linkedMapOf(
        "pine-north" to Campsite(
            name = "Pine Lake",
            location = CampsiteLocation("North Shore, AB", GeoPoint(53.56, -113.51)),
            occupancy = 8
        ),
        "pine-south" to Campsite(
            name = "Pine Lake",
            location = CampsiteLocation("South Shore, AB", GeoPoint(53.20, -113.75)),
            occupancy = 8
        ),
        "pine-ridge" to Campsite(
            name = "Pine Ridge",
            location = CampsiteLocation("Pine Ridge, AB", GeoPoint(53.80, -113.70)),
            occupancy = 2
        ),
        "meadow" to Campsite(name = "Meadow Camp", occupancy = 10)
    )

    /** Locations distinguish duplicate suggestions, and clearing the selection retains the capacity filter. */
    @Test
    fun selectsTheRightDuplicateAndClearsOnlyTheQuery() {
        showSearch()
        setMinimumCapacity(8)
        node("campsiteSearchQuery").performTextInput("pInE")

        node("campsiteSuggestion_pine-north").assertExists()
        node("campsiteSuggestion_pine-south").assertExists()
        assertSuggestionAddress("pine-north", "North Shore, AB")
        assertSuggestionAddress("pine-south", "South Shore, AB")
        node("campsiteSuggestion_pine-ridge").assertDoesNotExist()
        node("campsiteRow_meadow").assertDoesNotExist()

        node("campsiteSuggestion_pine-south").performClick()
        scrollToRow("pine-south").assertExists()
        node("campsiteRow_pine-north").assertDoesNotExist()

        node("clearCampsiteSearch").performClick()
        scrollToRow("pine-north").assertExists()
        scrollToRow("pine-south").assertExists()
        scrollToRow("meadow").assertExists()
        node("campsiteRow_pine-ridge").assertDoesNotExist()
    }

    /** Both views retain the query and capacity, and the tapped pin opens its campsite ID. */
    @Test
    fun keepsTheQueryAndCapacityOnBothViewsAndOpensPinDetails() {
        var openedCampsite: String? = null
        showSearch(onOpen = { openedCampsite = it })
        setMinimumCapacity(8)
        node("campsiteSearchQuery").performTextInput("Pine")

        showMap()
        node("campsiteMapPin_pine-north").assertExists()
        node("campsiteMapPin_pine-south").assertExists()
        node("campsiteMapPin_pine-ridge").assertDoesNotExist()
        node("campsiteMapPin_meadow").assertDoesNotExist()
        node("campsiteMapPin_pine-south").performClick()
        compose.onNodeWithText("South Shore, AB").assertExists()
        node("campsiteMapOpenDetails").performClick()
        compose.runOnIdle { assertEquals("pine-south", openedCampsite) }

        node("campsiteSearchList").performClick()
        scrollToRow("pine-north").assertExists()
        scrollToRow("pine-south").assertExists()
        node("campsiteRow_pine-ridge").assertDoesNotExist()
        node("campsiteRow_meadow").assertDoesNotExist()
    }

    /** A permission denial shows feedback while suggestions and manual map browsing remain usable. */
    @Test
    fun deniedApproximateLocationLeavesSearchAndMapUsable() {
        showSearch(denyLocation = true)

        node("useCampsiteLocation").performClick()
        node("campsiteLocationStatus").assertExists()
        compose.onNodeWithText("Location permission wasn’t granted. You can still browse the map.")
            .assertExists()

        node("campsiteSearchQuery").performTextInput("Ridge")
        node("campsiteSuggestion_pine-ridge").assertExists()
        showMap()
        node("campsiteLocationStatus").assertExists()
        node("campsiteMapPin_pine-ridge").assertExists()
    }

    /** Zooming changes visible pins, and a campsite without coordinates stays discoverable in the list. */
    @Test
    fun zoomChangesVisiblePinsAndSitesWithoutCoordinatesRemainInTheList() {
        showSearch()
        showMap()

        node("campsiteMapPin_pine-south").assertExists()
        node("campsiteMapPin_meadow").assertDoesNotExist()
        repeat(3) { node("campsiteMapZoomIn").performClick() }
        node("campsiteMapPin_pine-south").assertDoesNotExist()
        repeat(3) { node("campsiteMapZoomOut").performClick() }
        node("campsiteMapPin_pine-south").assertExists()

        node("campsiteSearchList").performClick()
        scrollToRow("meadow").assertExists()
    }

    /** A pin shared by two campsites gives each its own details action. */
    @Test
    fun aSharedPinOffersDetailsForBothCampsitesAtTheSameCoordinates() {
        val point = GeoPoint(53.56, -113.51)
        val sharedSites = linkedMapOf(
            "juniper" to Campsite(name = "Juniper", location = CampsiteLocation("North Shore, AB", point)),
            "willow" to Campsite(name = "Willow", location = CampsiteLocation("North Shore, AB", point))
        )
        var openedCampsite: String? = null
        showSearch(sites = sharedSites, onOpen = { openedCampsite = it })
        showMap()

        node("campsiteMapPin_juniper").performClick()
        node("campsiteMapOpenDetails_juniper").assertExists()
        node("campsiteMapOpenDetails_willow").performClick()
        compose.runOnIdle { assertEquals("willow", openedCampsite) }
    }

    /** Mounts public browsing with fixture sites and an optional simulated permission denial. */
    private fun showSearch(
        denyLocation: Boolean = false,
        sites: Map<String, Campsite> = campsites,
        onOpen: (String) -> Unit = {}
    ) {
        compose.setContent {
            val context = LocalContext.current
            val permissionContext = remember(context) { DeniedLocationContext(context) }
            val registry = remember { DeniedPermissionRegistry() }
            val registryOwner = if (denyLocation) registry else checkNotNull(LocalActivityResultRegistryOwner.current)
            MyApplicationTheme {
                CompositionLocalProvider(
                    LocalContext provides if (denyLocation) permissionContext else context,
                    LocalActivityResultRegistryOwner provides registryOwner
                ) {
                    CampsiteListScreen(
                        campsites = sites,
                        onOpenCampsite = onOpen,
                        onBack = {},
                        currentLottery = { null },
                        enableSearch = true
                    )
                }
            }
        }
    }

    /** Enters and applies a minimum capacity through the filters dialog. */
    private fun setMinimumCapacity(capacity: Int) {
        node("searchFilters").performClick()
        node("searchMinimumCapacity").performTextInput(capacity.toString())
        node("applySearchFilters").performClick()
    }

    /** Selects the map and confirms that its viewport is present. */
    private fun showMap() {
        node("campsiteSearchMap").performClick()
        node("campsiteMapViewport").assertExists()
    }

    /** Checks the address within the suggestion for the given campsite ID. */
    private fun assertSuggestionAddress(id: String, address: String) {
        compose.onNode(
            hasText(address) and hasAnyAncestor(hasTestTag("campsiteSuggestion_$id")),
            useUnmergedTree = true
        ).assertExists()
    }

    /** Scrolls the list to a campsite ID and returns its row for assertions. */
    private fun scrollToRow(id: String): SemanticsNodeInteraction {
        val tag = "campsiteRow_$id"
        node("campsiteListScroll").performScrollToNode(hasTestTag(tag))
        return node(tag)
    }

    /** Finds the screen's semantics node with the given test tag. */
    private fun node(tag: String) = compose.onNodeWithTag(tag)

    /** Simulates denied coarse location permission while delegating other platform checks. */
    private class DeniedLocationContext(context: Context) : ContextWrapper(context) {
        /** Reports a denial for explicit coarse location permission checks. */
        override fun checkPermission(permission: String, pid: Int, uid: Int): Int =
            if (permission == Manifest.permission.ACCESS_COARSE_LOCATION) PackageManager.PERMISSION_DENIED
            else super.checkPermission(permission, pid, uid)

        /** Reports a denial when the app checks its own coarse location permission. */
        override fun checkSelfPermission(permission: String): Int =
            if (permission == Manifest.permission.ACCESS_COARSE_LOCATION) PackageManager.PERMISSION_DENIED
            else super.checkSelfPermission(permission)
    }

    /** Responds to the location permission launcher without opening a system dialog. */
    private class DeniedPermissionRegistry : ActivityResultRegistry(), ActivityResultRegistryOwner {
        /** Exposes this fake registry to the Compose activity-result owner. */
        override val activityResultRegistry: ActivityResultRegistry get() = this

        /** Validates the coarse location request and delivers a denied result. */
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?
        ) {
            assertEquals(ActivityResultContracts.RequestPermission::class.java, contract.javaClass)
            assertEquals(Manifest.permission.ACCESS_COARSE_LOCATION, input)
            dispatchResult(requestCode, false)
        }
    }
}
