package com.example.myapplication.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings.Secure
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.myapplication.data.firebase.BookingScheduleRepository
import com.example.myapplication.data.firebase.CampsiteRepository
import com.example.myapplication.data.firebase.FeedbackRepository
import com.example.myapplication.data.firebase.LotteryRepository
import com.example.myapplication.data.firebase.MessageRepository
import com.example.myapplication.data.firebase.NotificationRepository
import com.example.myapplication.data.firebase.ReservationRepository
import com.example.myapplication.data.firebase.UserRepository
import com.example.myapplication.features.lottery.LotteryDrawOutcome
import com.example.myapplication.features.notification.AndroidLotteryNotificationPresenter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

private const val LOTTERY_RETRY_DELAY_MS = 30_000L
private const val NOTIFICATION_PERMISSION_STATE = "lotteryNotificationPermission"
private const val NOTIFICATION_PERMISSION_REQUESTED = "notificationPermissionRequested"

/** Creates the repositories and connects the ones that share data. */
@SuppressLint("HardwareIds")
internal fun setupRepositories(activity: ComponentActivity): AppRepositories {
    val deviceId: String = Secure.getString(activity.contentResolver, Secure.ANDROID_ID)
    val scheduleRepository = BookingScheduleRepository()
    val reservationRepository = ReservationRepository(scheduleRepository)
    val userRepository = UserRepository(deviceId)
    val notificationViewModel = ViewModelProvider(activity)[LotteryNotificationViewModel::class.java]
    val messageRepository = MessageRepository()
    val feedbackRepository = FeedbackRepository()

    // The lottery looks up campsites when it reads data. Both repositories are available by then.
    lateinit var campsiteRepository: CampsiteRepository
    val lotteryRepository = LotteryRepository(
        campsiteLookup = { campsiteId -> campsiteRepository.campsitesMap[campsiteId] },
        userLookup = userRepository::findUser
    )
    campsiteRepository = CampsiteRepository(
        sharedLotteryRepository = lotteryRepository,
        onOwnershipSnapshot = userRepository::updateCampsiteOwnership
    )

    return AppRepositories(
        scheduleRepository = scheduleRepository,
        reservationRepository = reservationRepository,
        userRepository = userRepository,
        notificationRepository = notificationViewModel.repository,
        messageRepository = messageRepository,
        feedbackRepository = feedbackRepository,
        lotteryRepository = lotteryRepository,
        campsiteRepository = campsiteRepository
    )
}

internal class AppRepositories(
    val scheduleRepository: BookingScheduleRepository,
    val reservationRepository: ReservationRepository,
    val userRepository: UserRepository,
    val notificationRepository: NotificationRepository,
    val messageRepository: MessageRepository,
    val feedbackRepository: FeedbackRepository,
    val lotteryRepository: LotteryRepository,
    val campsiteRepository: CampsiteRepository
)

/** Retains the notification repository and its inbox across activity recreation. */
internal class LotteryNotificationViewModel(
    val repository: NotificationRepository = NotificationRepository()
) : ViewModel()

/** Runs foreground work and closes activity-owned listeners when the activity is destroyed. */
internal class RepositoryLifecycle(
    private val activity: ComponentActivity,
    private val repositories: AppRepositories,
    savedInstanceState: Bundle?
) {
    private var notificationPermissionRequested = false
    private val notificationPermissionGrants = MutableStateFlow(0)
    private val notificationPermissionLauncher = registerNotificationPermission(savedInstanceState)

    fun start() {
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                repositories.campsiteRepository.close()
                repositories.userRepository.close()
            }
        })
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { deliverLotteryNotifications() }
                launch { watchForDueLotteryDraws() }
            }
        }
    }

    /** Processes saved draw results and keeps the current profile's inbox up to date. */
    private suspend fun deliverLotteryNotifications(): Unit = coroutineScope {
        val notificationRepository = repositories.notificationRepository
        launch { notificationRepository.deliverLotteryResults() }

        val profileAlerts = snapshotFlow {
            repositories.userRepository.currentUser?.let { it.deviceID to it.lotteryAlertsEnabled }
        }
        // An Android permission grant lets the inbox observer retry unread alerts.
        profileAlerts.combine(notificationPermissionGrants) { profile, _ -> profile }
            .collectLatest { profile ->
                val userId = profile?.first
                val alertsEnabled = profile?.second == true
                val presenter = if (alertsEnabled) {
                    requestNotificationPermissionIfNeeded()
                    AndroidLotteryNotificationPresenter.create(activity.applicationContext)
                } else null
                notificationRepository.observeInbox(userId, presenter?.let { it::post })
            }
    }

    /** Schedules draw checks while the activity is started. LotteryRepository commits each draw. */
    private suspend fun watchForDueLotteryDraws(): Unit = coroutineScope {
        val lotteryRepository = repositories.lotteryRepository
        val activeCampsiteIds = {
            repositories.campsiteRepository.campsitesMap.filterValues { it.inLottery }.keys.toSet()
        }
        launch {
            snapshotFlow { repositories.userRepository.users.toList() }.collect {
                lotteryRepository.refreshReferences()
            }
        }

        // One pending wake-up is enough because each check reads the latest data.
        val drawScheduleChanges = Channel<Unit>(Channel.CONFLATED)
        val lotteryObserver = lotteryRepository.observeLotteries { drawScheduleChanges.trySend(Unit) }
        val campsiteObserver = launch {
            snapshotFlow { activeCampsiteIds() to lotteryRepository.listenerError }.collect {
                drawScheduleChanges.trySend(Unit)
            }
        }

        try {
            while (isActive) {
                // Reuses the Firestore listener or restarts it if an error closed it.
                lotteryRepository.startListening()
                val activeCampsites = activeCampsiteIds()
                val delayUntilDraw = lotteryRepository.timeUntilNextDrawMillis(activeCampsites)

                // Zero means a draw or campsite flag repair is due now.
                if (delayUntilDraw != 0L) {
                    val delayUntilListenerRetry = LOTTERY_RETRY_DELAY_MS.takeIf {
                        lotteryRepository.listenerError != null
                    }
                    val delayUntilNextCheck = listOfNotNull(delayUntilDraw, delayUntilListenerRetry).minOrNull()
                    if (delayUntilNextCheck == null) {
                        drawScheduleChanges.receive()
                    } else {
                        withTimeoutOrNull(delayUntilNextCheck) { drawScheduleChanges.receive() }
                    }
                    continue
                }

                // Discard the wake-up for data already checked and wait for fresh changes after the draw.
                drawScheduleChanges.tryReceive()
                val savedDrawOrRepair = attemptDueLotteryDraws(activeCampsites)
                if (savedDrawOrRepair) {
                    // A Firestore update can wake the next check early.
                    withTimeoutOrNull(LOTTERY_RETRY_DELAY_MS) { drawScheduleChanges.receive() }
                } else {
                    // A failed or skipped attempt can still look due locally. Pause before retrying.
                    delay(LOTTERY_RETRY_DELAY_MS)
                }
            }
        } finally {
            lotteryObserver.remove()
            campsiteObserver.cancel()
            drawScheduleChanges.close()
        }
    }

    /** Returns true if Firestore saves a draw or repairs a stale campsite flag. */
    private suspend fun attemptDueLotteryDraws(activeCampsiteIds: Set<String>): Boolean {
        return try {
            val outcomes = repositories.lotteryRepository.drawClosedLotteries(activeCampsiteIds).await()
            outcomes.forEach { outcome ->
                when (outcome) {
                    is LotteryDrawOutcome.Committed ->
                        Log.i("LotteryAutoDraw", "Drew lottery ${outcome.lotteryId}")
                    is LotteryDrawOutcome.Failed ->
                        Log.e("LotteryAutoDraw", "Could not draw lottery ${outcome.lotteryId}", outcome.error)
                    is LotteryDrawOutcome.Repaired, is LotteryDrawOutcome.Skipped -> Unit
                }
            }
            outcomes.any { it is LotteryDrawOutcome.Committed || it is LotteryDrawOutcome.Repaired }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e("LotteryAutoDraw", "Could not check closed lotteries", error)
            false
        }
    }

    private fun registerNotificationPermission(savedInstanceState: Bundle?): ActivityResultLauncher<String> {
        val savedState = activity.savedStateRegistry
        notificationPermissionRequested = savedState
            .consumeRestoredStateForKey(NOTIFICATION_PERMISSION_STATE)
            ?.getBoolean(NOTIFICATION_PERMISSION_REQUESTED)
            ?: savedInstanceState?.getBoolean(NOTIFICATION_PERMISSION_REQUESTED)
            ?: false
        savedState.registerSavedStateProvider(NOTIFICATION_PERMISSION_STATE) {
            Bundle().apply {
                putBoolean(NOTIFICATION_PERMISSION_REQUESTED, notificationPermissionRequested)
            }
        }
        return activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) notificationPermissionGrants.value++
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 && !notificationPermissionRequested &&
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionRequested = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
