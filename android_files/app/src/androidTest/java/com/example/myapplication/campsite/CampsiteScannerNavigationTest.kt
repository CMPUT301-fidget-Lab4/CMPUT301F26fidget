package com.example.myapplication.campsite

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.assertion.PositionAssertions.isCompletelyBelow
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isCompletelyDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplication.R
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.mainViews.MainScreen
import com.example.myapplication.frontEnd.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CampsiteScannerNavigationTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun scannerCanReopenAfterOnScreenBackAndReturnWithAndroidBack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val cameraManager = context.getSystemService(CameraManager::class.java)
        assumeTrue(
            "The real scanner requires a camera.",
            cameraManager?.cameraIdList?.isNotEmpty() == true
        )

        val permission = Manifest.permission.CAMERA
        val grant = instrumentation.uiAutomation.executeShellCommand(
            "pm grant ${context.packageName} $permission"
        )
        ParcelFileDescriptor.AutoCloseInputStream(grant).use { it.readBytes() }
        assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(permission))

        val entrant = User(name = "Alex Camper", userType = "entrant")
        compose.setContent {
            MyApplicationTheme {
                val nav = rememberNavController()
                NavHost(nav, startDestination = "dashboard") {
                    composable("dashboard") { MainScreen(nav, entrant) }
                }
            }
        }

        val scan = compose.onNodeWithTag("scanCampsiteButton")
        val scanError = compose.onNodeWithTag("scanCampsiteError")
        scan.performScrollTo().assertIsDisplayed().performClick()

        onView(withId(R.id.campsite_scan_title)).check(matches(isDisplayed()))
        onView(withId(R.id.campsite_scan_preview))
            .check(matches(isDisplayed()))
            .check(isCompletelyBelow(withId(R.id.campsite_scan_back)))
        onView(withId(R.id.campsite_scan_back))
            .check(matches(isCompletelyDisplayed()))
            .perform(click())

        scan.assertIsDisplayed()
        scanError.assertDoesNotExist()

        scan.performClick()
        onView(withId(R.id.campsite_scan_back)).check(matches(isDisplayed()))
        pressBack()

        scan.assertIsDisplayed()
        scanError.assertDoesNotExist()
    }
}
