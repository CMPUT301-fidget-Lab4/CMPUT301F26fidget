package com.example.myapplication.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.myapplication.frontEnd.theme.MyApplicationTheme
import com.example.myapplication.frontEnd.viewcontroller.CampsiteApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val repositories = setupRepositories(this)
        RepositoryLifecycle(this, repositories, savedInstanceState).start()

        val userRepository = repositories.userRepository
        setContent {
            MyApplicationTheme {
                CampsiteApp(
                    user = userRepository.currentUser,
                    users = userRepository.users,
                    onAddUser = userRepository::addUser,
                    onDeleteUser = userRepository::deleteUser,
                    onUpdateUser = userRepository::updateUser,
                    findUser = userRepository::findUser,
                    userRepository = userRepository,
                    getAndroidId = userRepository::getDeviceID,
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
