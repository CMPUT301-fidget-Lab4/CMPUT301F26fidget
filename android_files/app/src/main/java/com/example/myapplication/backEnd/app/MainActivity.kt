package com.example.myapplication.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.example.myapplication.frontEnd.theme.MyApplicationTheme
import com.example.myapplication.frontEnd.viewcontroller.CampsiteApp

/**
 * Entry point for the campsite app.
 *
 * Collects the user repository's snapshot flow as Compose state, so the
 * UI recomposes when the current user or user list changes.
 *
 * @param repositories the fully initialized repositories created by
 * [AppSetup] including the device's profile ID used to identify the
 * current user.
 *
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        AppSetup(this, savedInstanceState).start(::showApp)
    }

    private fun showApp(repositories: AppRepositories) {
        val userRepository = repositories.userRepository
        setContent {
            val profiles by userRepository.userSnapshots.collectAsState()
            MyApplicationTheme {
                CampsiteApp(
                    user = profiles.currentUser,
                    users = profiles.users,
                    onAddUser = userRepository::addUser,
                    onDeleteUser = userRepository::deleteUser,
                    onUpdateUser = userRepository::updateUser,
                    findUser = profiles::findUser,
                    userRepository = userRepository,
                    getAndroidId = { repositories.profileId },
                    authState = userRepository.authState,
                    campsiteRepository = repositories.campsiteRepository,
                    reservationRepository = repositories.reservationRepository,
                    scheduleRepository = repositories.scheduleRepository,
                    lotteryRepository = repositories.lotteryRepository,
                    notificationRepository = repositories.notificationRepository,
                    messageRepository = repositories.messageRepository,
                    feedbackRepository = repositories.feedbackRepository
                )
            }
        }
    }
}
