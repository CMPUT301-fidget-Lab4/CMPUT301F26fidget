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
 * Android launcher activity and host for the app's Compose navigation.
 *
 * Delegates Firebase session and repository setup to [AppSetup], which displays connection
 * progress and a retry action on failure. Once setup succeeds, the activity passes the prepared
 * repositories and current profile state to [CampsiteApp] inside [MyApplicationTheme].
 */
class MainActivity : ComponentActivity() {
    /**
     * Enables edge-to-edge display and starts Firebase setup before mounting the root graph.
     *
     * @param savedInstanceState Activity state used during permission prompt restoration.
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        AppSetup(this, savedInstanceState).start(::showApp)
    }

    /**
     * Mounts [CampsiteApp] with session repositories and the latest profile snapshot.
     *
     * The legacy ID callback supplies the resolved profile ID from [AppRepositories]. User
     * writes are forwarded to [com.example.myapplication.data.firebase.UserRepository].
     */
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
