package com.example.myapplication.profile

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.myapplication.features.profile.User
import com.example.myapplication.frontEnd.screens.profileViews.ProfileScreen
import com.google.android.gms.tasks.Tasks
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises photo selection, persistence, replacement, and removal across all supported profile roles. */
@RunWith(AndroidJUnit4::class)
class ProfileImageTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun entrantCanAddReplaceAndRemoveProfileImage() = verifyProfileImageLifecycle("entrant")

    @Test
    fun campsiteOwnerCanAddReplaceAndRemoveProfileImage() =
        verifyProfileImageLifecycle("campsite owner")

    @Test
    fun adminCanAddReplaceAndRemoveProfileImage() = verifyProfileImageLifecycle("admin")

    /**
     * Runs the same image lifecycle for a role with real Compose rendering and a fake Android picker.
     *
     * @param role The account role to exercise.
     */
    private fun verifyProfileImageLifecycle(role: String) {
        var savedProfile by mutableStateOf(
            User(
                userType = role,
                name = "Test User",
                email = "user@example.test",
                phoneNumber = "1234567890",
                deviceID = "profile-image-test"
            )
        )
        val picker = PhotoResultRegistry()
        val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val firstPhoto = File.createTempFile("profile-first-", ".jpg", cache)
        val secondPhoto = File.createTempFile("profile-second-", ".jpg", cache)
        try {
            writePhoto(firstPhoto, Color.RED, width = 64, height = 32)
            ExifInterface(firstPhoto.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
                saveAttributes()
            }
            writePhoto(secondPhoto, Color.BLUE, width = 32, height = 32)
            compose.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                    val navigation = rememberNavController()
                    NavHost(navigation, startDestination = "dashboard") {
                        composable("dashboard") {
                            Button(onClick = { navigation.navigate("profile") }) { Text("Open Profile") }
                        }
                        composable("profile") {
                            ProfileScreen(
                                navController = navigation,
                                userProfile = savedProfile,
                                onUpdateUser = { updated, _ ->
                                    savedProfile = updated
                                    Tasks.forResult<Void>(null)
                                },
                                onDeleteUser = { Tasks.forResult<Void>(null) }
                            )
                        }
                    }
                }
            }

            compose.onNodeWithText("Open Profile").performClick()
            assertPhotoDisplayed("profileImagePlaceholder")
            click("editProfile")
            choosePhoto(picker, firstPhoto)
            assertDisplayedPhotoColor(Color.RED)
            compose.runOnIdle { assertEquals("", savedProfile.profileImage) }
            click("saveProfileEdits")
            val addedImage = compose.runOnIdle { savedProfile.profileImage }
            val encodedBytes = Base64.decode(addedImage, Base64.DEFAULT)
            val imageBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(encodedBytes, 0, encodedBytes.size, imageBounds)
            assertEquals(32, imageBounds.outWidth)
            assertEquals(64, imageBounds.outHeight)
            assertDisplayedPhotoColor(Color.RED)

            click("editProfile")
            choosePhoto(picker, secondPhoto)
            click("saveProfileEdits")
            val replacedImage = compose.runOnIdle { savedProfile.profileImage }
            assertTrue(replacedImage.isNotEmpty())
            assertNotEquals(addedImage, replacedImage)

            click("returnMainScreen")
            compose.onNodeWithText("Open Profile").performClick()
            assertDisplayedPhotoColor(Color.BLUE)
            click("editProfile")
            click("removeProfileImage")
            assertPhotoDisplayed("profileImagePlaceholder")
            click("cancelProfileChanges")
            assertDisplayedPhotoColor(Color.BLUE)
            compose.runOnIdle { assertEquals(replacedImage, savedProfile.profileImage) }

            click("editProfile")
            click("removeProfileImage")
            click("saveProfileEdits")
            compose.runOnIdle { assertEquals("", savedProfile.profileImage) }
            assertPhotoDisplayed("profileImagePlaceholder")
            compose.onNodeWithTag("profileImage").assertDoesNotExist()
        } finally {
            firstPhoto.delete()
            secondPhoto.delete()
        }
    }

    private fun click(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
    }

    private fun assertPhotoDisplayed(tag: String) {
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
    }

    /** Waits for async image decoding and compares the rendered center pixel with the expected fixture color. */
    private fun assertDisplayedPhotoColor(expectedColor: Int) {
        assertPhotoDisplayed("profileImage")
        val pixels = compose.onNodeWithTag("profileImage").captureToImage().toPixelMap()
        val center = pixels[pixels.width / 2, pixels.height / 2]
        assertEquals(Color.red(expectedColor) / 255f, center.red, 0.1f)
        assertEquals(Color.green(expectedColor) / 255f, center.green, 0.1f)
        assertEquals(Color.blue(expectedColor) / 255f, center.blue, 0.1f)
    }

    /** Queues the fixture file and waits for decoding to enable the profile save action. */
    private fun choosePhoto(picker: PhotoResultRegistry, file: File) {
        compose.runOnIdle { picker.nextPhoto = Uri.fromFile(file) }
        click("chooseProfileImage")
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodes(hasTestTag("saveProfileEdits") and isEnabled())
                .fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** Creates a solid-color JPEG of known dimensions for image content and aspect checks. */
    private fun writePhoto(file: File, color: Int, width: Int, height: Int) {
        val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(color)
            file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.JPEG, 100, it)) }
        } finally {
            image.recycle()
        }
    }

    /** Delivers the configured file URI to the real Compose Photo Picker callback and consumes it once. */
    private class PhotoResultRegistry : ActivityResultRegistry(), ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry get() = this
        var nextPhoto: Uri? = null

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?
        ) {
            assertEquals(ActivityResultContracts.PickVisualMedia::class.java, contract.javaClass)
            val photo = checkNotNull(nextPhoto)
            nextPhoto = null
            dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(photo))
        }
    }
}
