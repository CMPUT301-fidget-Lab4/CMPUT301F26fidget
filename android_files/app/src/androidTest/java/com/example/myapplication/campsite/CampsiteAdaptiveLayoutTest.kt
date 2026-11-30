package com.example.myapplication.campsite

import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.then
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.example.myapplication.frontEnd.screens.campsiteViews.RegisterCampsiteScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Exercises registration layout and action visibility across viewport widths and font scales. */
@OptIn(ExperimentalTestApi::class)
class CampsiteAdaptiveLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    /** A narrow form stacks address fields and retains a scrollable submit action. */
    @Test
    fun compactRegistrationStacksAddressAndKeepsSubmitReachable() {
        showRegistration(DpSize(320.dp, 480.dp), fontScale = 1f)
        assertAddressFieldsStack()
        compose.onNodeWithTag("registerCampsiteButton").performScrollTo().assertIsDisplayed()
    }

    /** Large text can trigger the stacked layout despite landscape width. */
    @Test
    fun largeFontStacksAddressEvenInLandscape() {
        showRegistration(DpSize(800.dp, 420.dp), fontScale = 2f)
        assertAddressFieldsStack()
        compose.onNodeWithTag("registerCampsiteButton").performScrollTo().assertIsDisplayed()
    }

    /** The row layout is detected through horizontal separation and vertical overlap of the fields. */
    @Test
    fun roomyRegistrationCanKeepAddressFieldsSideBySide() {
        showRegistration(DpSize(800.dp, 420.dp), fontScale = 1f)

        val number = compose.onNodeWithTag("registerCampsiteAddressNumber").getUnclippedBoundsInRoot()
        val street = compose.onNodeWithTag("registerCampsiteStreetName").getUnclippedBoundsInRoot()
        assertTrue(number.right < street.left)
        assertTrue(number.bottom > street.top)
    }

    private fun assertAddressFieldsStack() {
        val number = compose.onNodeWithTag("registerCampsiteAddressNumber").getUnclippedBoundsInRoot()
        val street = compose.onNodeWithTag("registerCampsiteStreetName").getUnclippedBoundsInRoot()
        assertTrue(number.bottom < street.top)
    }

    /**
     * Renders the registration step under test-provided viewport and text dimensions.
     *
     * @param size The forced Compose viewport size.
     * @param fontScale The font scaling factor applied inside the viewport.
     */
    private fun showRegistration(size: DpSize, fontScale: Float) {
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(size) then DeviceConfigurationOverride.FontScale(fontScale)
            ) {
                RegisterCampsiteScreen(
                    registrationUserId = "owner",
                    isSaving = false,
                    errorMessage = "",
                    onSave = {},
                    onBack = {}
                )
            }
        }
    }
}
