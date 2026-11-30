package com.example.myapplication.app

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.pm.PackageManager
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.MemoryCacheSettings
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Exercises launcher startup, retry, and the runtime notification prompt against the local Firebase emulators. */
@RunWith(AndroidJUnit4::class)
class MainActivityStartupTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    /** The welcome action is visible on the resumed activity before and after Android recreates it. */
    @Test
    fun firebaseStartupReachesWelcomeAndSurvivesRecreation() {
        withLocalFirebase {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                assertWelcomeWhenResumed(scenario)
                scenario.recreate()
                assertWelcomeWhenResumed(scenario)
            }
        }
    }

    /** The activity remains resumed after a network error and its retry action reaches the welcome screen when networking returns. */
    @Test
    fun firebaseStartupCanRetryAfterConnectionFailure() {
        withLocalFirebase { firestore ->
            runBlocking { withTimeout(30_000) { firestore.disableNetwork().await() } }

            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val error = "Unable to connect to your account."
                compose.waitUntil(timeoutMillis = 30_000) {
                    compose.onAllNodesWithText(error).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText(error).assertIsDisplayed()
                assertEquals(Lifecycle.State.RESUMED, scenario.state)

                runBlocking { withTimeout(30_000) { firestore.enableNetwork().await() } }
                compose.onNodeWithText("Try again").performClick()
                assertWelcomeWhenResumed(scenario)
            }
        }
    }

    /** On Android 13 or later with permission ungranted, a confirmed profile triggers the OS prompt independently of the lottery alert setting. */
    @Test
    fun confirmedSignupPromptsForNotificationsEvenWithLotteryAlertsDisabled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        val permission = Manifest.permission.POST_NOTIFICATIONS
        assumeTrue(context.checkSelfPermission(permission) == PackageManager.PERMISSION_DENIED)

        withLocalFirebase { firestore ->
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                assertWelcomeWhenResumed(scenario)
                val profileId = checkNotNull(FirebaseAuth.getInstance().currentUser).uid
                runBlocking {
                    withTimeout(30_000) {
                        firestore.collection("users").document(profileId).set(mapOf(
                            "userType" to "entrant",
                            "name" to "Sam Camper",
                            "lotteryAlertsEnabled" to false
                        )).await()
                    }
                }

                val automation = instrumentation.uiAutomation
                val serviceInfo = automation.serviceInfo
                val previousFlags = serviceInfo.flags
                serviceInfo.flags = previousFlags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                automation.serviceInfo = serviceInfo
                try {
                    compose.waitUntil(timeoutMillis = 30_000) {
                        val windows = listOfNotNull(automation.rootInActiveWindow) +
                            automation.windows.mapNotNull { it.root }
                        windows.filter { it.packageName.toString().endsWith(".permissioncontroller") }.any { window ->
                            val controller = window.packageName.toString()
                            val allowButtons = window.findAccessibilityNodeInfosByViewId("$controller:id/permission_allow_button") +
                                window.findAccessibilityNodeInfosByViewId("com.android.permissioncontroller:id/permission_allow_button") +
                                window.findAccessibilityNodeInfosByText("Allow").filter { it.text?.toString() == "Allow" }
                            allowButtons.any { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                        }
                    }
                    compose.waitUntil(timeoutMillis = 10_000) {
                        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
                    }
                } finally {
                    serviceInfo.flags = previousFlags
                    automation.serviceInfo = serviceInfo
                }
            }
        }
    }

    /**
     * Installs a fresh default Firebase app for the test and restores the original configuration afterward.
     *
     * @param test The launcher scenario to run against the opted-in local Firestore emulator.
     */
    private fun withLocalFirebase(test: (FirebaseFirestore) -> Unit) {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("localWaitlistFirebase") == "true")
        val host = arguments.getString("localWaitlistHost") ?: "10.0.2.2"
        require(host == "10.0.2.2" || host == "127.0.0.1")

        // The launcher uses the default app. Install a fresh demo session before creating the Activity.
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val previousApp = FirebaseApp.getInstance()
        val previousOptions = previousApp.options
        val sessionId = UUID.randomUUID().toString().replace("-", "")
        val localOptions = FirebaseOptions.Builder()
            .setProjectId("demo-waitlist-notifications")
            .setApplicationId("1:1234567890:android:$sessionId")
            // Isolate the Auth emulator configuration from other Firebase clients in this process.
            .setApiKey("local-startup-$sessionId")
            .build()
        previousApp.delete()
        val localApp = FirebaseApp.initializeApp(context, localOptions)
        try {
            FirebaseAuth.getInstance(localApp).useEmulator(host, 9109)
            val firestore = FirebaseFirestore.getInstance(localApp)
            try {
                firestore.firestoreSettings = FirebaseFirestoreSettings.Builder()
                    .setLocalCacheSettings(MemoryCacheSettings.newBuilder().build())
                    .build()
                firestore.useEmulator(host, 8190)

                test(firestore)
            } finally {
                runBlocking { withTimeout(30_000) { firestore.terminate().await() } }
            }
        } finally {
            localApp.delete()
            FirebaseApp.initializeApp(context, previousOptions)
        }
    }

    private fun assertWelcomeWhenResumed(scenario: ActivityScenario<MainActivity>) {
        assertEquals(Lifecycle.State.RESUMED, scenario.state)
        compose.waitUntil(timeoutMillis = 30_000) {
            compose.onAllNodesWithTag("welcomeSignUpButton").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("welcomeSignUpButton").assertIsDisplayed()
        assertEquals(Lifecycle.State.RESUMED, scenario.state)
    }
}
